// Plays the Klefki app against the relay: pairs from the popup's URI, reads sealed requests, answers them.
// Runs on the machine that can reach the relay URL inside the pairing URI (sid, through the reverse tunnel).
import * as P from "../../src/protocol.ts";

const json = { "content-type": "application/json" };

export const pairPhone = async (uri, name = "Pixel 8") => {
  const info = P.parsePairUri(uri);
  const kp = await P.generateKeyPair();
  const key = await P.deriveSessionKey(kp.privateKey, await P.importPublic(info.pub), info.channel);
  const url = (slot, q = "") => `${info.relay}/v1/c/${info.channel}/${slot}${q}`;
  const put = async (slot, blob) => {
    const r = await fetch(url(slot), { method: "PUT", headers: json, body: JSON.stringify({ blob }) });
    if (r.status !== 204) throw new Error(`PUT ${slot} -> ${r.status}`);
  };
  const m = await P.seal(key, info.channel, "pair", { t: "pair", n: name });
  const body = JSON.stringify({ v: 1, k: await P.exportPublic(kp.publicKey), m });
  await put("pair", P.b64uEncode(new TextEncoder().encode(body)));

  const seen = new Set();
  // Next request (optionally for one origin). Every blob read is DELETEd, as the protocol asks.
  const waitRequest = async (origin, timeoutMs = 20_000) => {
    const end = Date.now() + timeoutMs;
    while (Date.now() < end) {
      const r = await fetch(url("req", "?wait=3"));
      if (r.status === 204) continue;
      if (r.status !== 200) {
        await new Promise((res) => setTimeout(res, 500)); // relay trouble (429, 5xx): back off
        continue;
      }
      const { blob } = await r.json();
      await fetch(url("req"), { method: "DELETE" });
      const req = await P.open(key, info.channel, "req", blob);
      if (seen.has(req.id) || (origin && req.o !== origin)) continue;
      seen.add(req.id);
      return req;
    }
    throw new Error(`no request${origin ? ` for ${origin}` : ""} within ${timeoutMs} ms`);
  };
  // answer: {code: "482913"} or {reject: "nomatch"|"expired"|"ignored"}
  const respond = async (req, answer) => {
    const msg = answer.code
      ? { t: "code", id: req.id, c: answer.code, ts: Date.now() }
      : { t: "reject", id: req.id, r: answer.reject, ts: Date.now() };
    await put("res", await P.seal(key, info.channel, "res", msg));
  };
  return { info, name, waitRequest, respond };
};

// Protocol v2: answers the QR with a v2 blob and shows `sas`; `confirm()` is the person tapping "Confirmar" (sends the
// sealed ack and waits for the extension's). Requests then come on their own channels, next - 1 .. next + 1.
export const pairPhoneV2 = async (uri, name = "Pixel 9") => {
  const info = P.parsePairUri(uri);
  if (info.max !== 2) throw new Error(`QR does not offer v2: ${uri}`);
  const kp = await P.generateKeyPair();
  const appPub = await P.exportPublic(kp.publicKey);
  const sec = await P.v2Secrets(kp.privateKey, await P.importPublic(info.pub), info.channel, info.pub, appPub);
  const { key, route } = await P.v2Keys(sec);
  const url = (ch, slot, q = "") => `${info.relay}/v1/c/${ch}/${slot}${q}`;
  const put = async (ch, slot, blob) => {
    const r = await fetch(url(ch, slot), { method: "PUT", headers: json, body: JSON.stringify({ blob }) });
    if (r.status !== 204) throw new Error(`PUT ${slot} -> ${r.status}`);
  };
  const m = await P.seal(key, info.channel, "pair", { t: "pair", n: name }, undefined, 2);
  await put(info.channel, "pair", P.b64uEncode(new TextEncoder().encode(JSON.stringify({ v: 2, k: appPub, m }))));

  const confirm = async (timeoutMs = 15_000) => {
    await put(info.channel, "res", await P.seal(key, info.channel, "res", { t: "ack" }, undefined, 2));
    const end = Date.now() + timeoutMs;
    while (Date.now() < end) {
      const r = await fetch(url(info.channel, "req", "?wait=3"));
      if (r.status !== 200) continue;
      const { blob } = await r.json();
      const ack = await P.open(key, info.channel, "req", blob, 2).catch(() => null);
      if (ack?.t === "ack") return void (await fetch(url(info.channel, "req"), { method: "DELETE" }));
    }
    throw new Error("no ack from the extension");
  };

  let next = 0;
  const seen = new Set();
  const channelsUsed = new Set();
  // Next message on a request channel: a request ({t:"req"}) or the extension's {t:"revoked"}.
  const waitMessage = async (origin, timeoutMs = 20_000) => {
    const end = Date.now() + timeoutMs;
    while (Date.now() < end) {
      for (let i = Math.max(0, next - 1); i <= next + 1; i++) {
        const ch = await P.requestChannel(route, i);
        const r = await fetch(url(ch, "req"));
        if (r.status !== 200) continue;
        const { blob } = await r.json();
        await fetch(url(ch, "req"), { method: "DELETE" });
        const msg = await P.open(key, ch, "req", blob, 2).catch(() => null);
        if (!msg || (msg.t === "req" && (seen.has(msg.id) || (origin && msg.o !== origin)))) continue;
        if (msg.t === "req") seen.add(msg.id);
        channelsUsed.add(ch);
        return { ...msg, ch, i };
      }
      await new Promise((res) => setTimeout(res, 300));
    }
    throw new Error(`no message${origin ? ` for ${origin}` : ""} within ${timeoutMs} ms`);
  };
  // answer: {code}, {reject} or {revoked: true} (this phone removed the computer)
  const respond = async (req, answer) => {
    const msg = answer.code
      ? { t: "code", id: req.id, c: answer.code, ts: Date.now() }
      : answer.revoked
        ? { t: "revoked", id: req.id, ts: Date.now() }
        : { t: "reject", id: req.id, r: answer.reject, ts: Date.now() };
    await put(req.ch, "res", await P.seal(key, req.ch, "res", msg, undefined, 2));
    next = Math.max(next, req.i + 1);
  };
  return { info, name, sas: sec.sas, confirm, waitRequest: waitMessage, respond, channelsUsed };
};
