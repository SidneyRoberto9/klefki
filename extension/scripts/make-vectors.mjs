// Generates protocol/vectors.json. Deterministic: keys are reused from the existing file once created.
import { existsSync, readFileSync, writeFileSync } from "node:fs";
import {
  b64uDecode, b64uEncode, deriveSessionKey, exportPublic, importPublic, pairUri, requestChannel, seal, sessionKeyBytes,
  v2Keys, v2Secrets,
} from "../src/protocol.ts";

const out = new URL("../../protocol/vectors.json", import.meta.url);
const old = existsSync(out) ? JSON.parse(readFileSync(out, "utf8")) : {};
const subtle = globalThis.crypto.subtle;
const ECDH = { name: "ECDH", namedCurve: "P-256" };

const newKeys = async () => {
  const kp = await subtle.generateKey(ECDH, true, ["deriveBits"]);
  return {
    priv: b64uEncode(new Uint8Array(await subtle.exportKey("pkcs8", kp.privateKey))),
    pub: await exportPublic(kp.publicKey),
  };
};
const ext = old.extensionPrivPkcs8 ? { priv: old.extensionPrivPkcs8, pub: old.extensionPub } : await newKeys();
const app = old.appPrivPkcs8 ? { priv: old.appPrivPkcs8, pub: old.appPub } : await newKeys();
const channel = old.channel ?? b64uEncode(globalThis.crypto.getRandomValues(new Uint8Array(16)));
const ivHex = old.ivHex ?? Buffer.from(globalThis.crypto.getRandomValues(new Uint8Array(12))).toString("hex");
const iv = new Uint8Array(Buffer.from(ivHex, "hex"));
const relay = "https://relay.naofoibugfoifeature.com.br";
const name = "Chrome · Linux";
const reqJson = '{"t":"req","id":"3f1c2a9e-7b4d-4c8e-9a51-0d6e8b2f4a17","o":"https://github.com","ts":1765720000000}';
const resJson = '{"t":"code","id":"3f1c2a9e-7b4d-4c8e-9a51-0d6e8b2f4a17","c":"482913","ts":1765720004000}';

const priv = (p) => subtle.importKey("pkcs8", b64uDecode(p), ECDH, false, ["deriveBits"]);
const extPriv = await priv(ext.priv);
const appPub = await importPublic(app.pub);
const key = await deriveSessionKey(extPriv, appPub, channel);
const deviceName = "Pixel 8";
const pairPlain = JSON.stringify({ t: "pair", n: deviceName });
const pairM = await seal(key, channel, "pair", JSON.parse(pairPlain), iv);
const pairJson = JSON.stringify({ v: 1, k: app.pub, m: pairM });

// v2 (same keys, channel and IV). Request channels 0..2; the revocations use channel 1.
const s2 = await v2Secrets(extPriv, appPub, channel, ext.pub, app.pub);
const k2 = await v2Keys(s2);
const channels = [await requestChannel(k2.route, 0), await requestChannel(k2.route, 1), await requestChannel(k2.route, 2)];
const ackJson = '{"t":"ack"}';
const revokedReqJson = '{"t":"revoked","ts":1765720008000}';
const revokedResJson = '{"t":"revoked","id":"3f1c2a9e-7b4d-4c8e-9a51-0d6e8b2f4a17","ts":1765720009000}';
const seal2 = (ch, slot, json) => seal(k2.key, ch, slot, JSON.parse(json), iv, 2);
const pairM2 = await seal2(channel, "pair", pairPlain);
const pairJson2 = JSON.stringify({ v: 2, k: app.pub, m: pairM2 });
const v2 = {
  keyHex: Buffer.from(s2.key).toString("hex"),
  routeHex: Buffer.from(s2.route).toString("hex"),
  sas: s2.sas,
  pairUri: pairUri({ relay, channel, pub: ext.pub, name, max: 2 }),
  pairM: pairM2,
  pairJson: pairJson2,
  pairBlob: b64uEncode(new TextEncoder().encode(pairJson2)),
  ackJson,
  ackRes: await seal2(channel, "res", ackJson),
  ackReq: await seal2(channel, "req", ackJson),
  channels,
  reqBlob: await seal2(channels[0], "req", reqJson),
  resBlob: await seal2(channels[0], "res", resJson),
  revokedReqJson,
  revokedReqBlob: await seal2(channels[1], "req", revokedReqJson),
  revokedResJson,
  revokedResBlob: await seal2(channels[1], "res", revokedResJson),
};

const vectors = {
  relay, name, channel, ivHex,
  extensionPrivPkcs8: ext.priv, extensionPub: ext.pub,
  appPrivPkcs8: app.priv, appPub: app.pub,
  sessionKeyHex: Buffer.from(await sessionKeyBytes(extPriv, appPub, channel)).toString("hex"),
  reqJson, resJson,
  reqBlob: await seal(key, channel, "req", JSON.parse(reqJson), iv),
  resBlob: await seal(key, channel, "res", JSON.parse(resJson), iv),
  deviceName,
  pairPlain,
  pairM,
  pairJson,
  pairBlob: b64uEncode(new TextEncoder().encode(pairJson)),
  pairUri: pairUri({ relay, channel, pub: ext.pub, name }),
  v2,
};
writeFileSync(out, JSON.stringify(vectors, null, 2) + "\n");
