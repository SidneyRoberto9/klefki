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
