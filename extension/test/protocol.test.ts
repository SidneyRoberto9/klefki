import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import {
  b64uDecode,
  b64uEncode,
  deriveSessionKey,
  exportPublic,
  generateKeyPair,
  importPublic,
  newChannel,
  open,
  pairUri,
  parsePairUri,
  seal,
  sessionKeyBytes,
} from "../src/protocol.ts";

const v = JSON.parse(readFileSync(new URL("../../protocol/vectors.json", import.meta.url), "utf8"));
const hex = (b: Uint8Array) => Buffer.from(b).toString("hex");
const iv = new Uint8Array(Buffer.from(v.ivHex, "hex"));

const importPriv = (pkcs8: string) =>
  crypto.subtle.importKey("pkcs8", b64uDecode(pkcs8), { name: "ECDH", namedCurve: "P-256" }, false, ["deriveBits"]);

test("session key matches the vector from both sides", async () => {
  const ext = await importPriv(v.extensionPrivPkcs8);
  const app = await importPriv(v.appPrivPkcs8);
  const a = await sessionKeyBytes(ext, await importPublic(v.appPub), v.channel);
  const b = await sessionKeyBytes(app, await importPublic(v.extensionPub), v.channel);
  assert.equal(hex(a), v.sessionKeyHex);
  assert.equal(hex(b), v.sessionKeyHex);
});

test("seal with the fixed IV reproduces the vector blobs", async () => {
  const key = await deriveSessionKey(
    await importPriv(v.extensionPrivPkcs8),
    await importPublic(v.appPub),
    v.channel,
  );
  assert.equal(await seal(key, v.channel, "req", JSON.parse(v.reqJson), iv), v.reqBlob);
  assert.equal(await seal(key, v.channel, "res", JSON.parse(v.resJson), iv), v.resBlob);
  assert.equal(await seal(key, v.channel, "pair", JSON.parse(v.pairPlain), iv), v.pairM);
});

test("open returns the vector objects; pairBlob carries a valid m", async () => {
  const key = await deriveSessionKey(
    await importPriv(v.appPrivPkcs8),
    await importPublic(v.extensionPub),
    v.channel,
  );
  assert.deepEqual(await open(key, v.channel, "req", v.reqBlob), JSON.parse(v.reqJson));
  assert.deepEqual(await open(key, v.channel, "res", v.resBlob), JSON.parse(v.resJson));
  const pair = JSON.parse(new TextDecoder().decode(b64uDecode(v.pairBlob)));
  assert.equal(pair.v, 1);
  assert.equal(pair.k, v.appPub);
  assert.equal(new TextDecoder().decode(b64uDecode(v.pairBlob)), v.pairJson);
  assert.equal(pair.n, undefined);
  assert.deepEqual(await open(key, v.channel, "pair", pair.m), { t: "pair", n: v.deviceName });
});

test("open throws with another slot, channel, or tampered blob", async () => {
  const key = await deriveSessionKey(
    await importPriv(v.appPrivPkcs8),
    await importPublic(v.extensionPub),
    v.channel,
  );
  await assert.rejects(open(key, v.channel, "res", v.reqBlob));
  await assert.rejects(open(key, newChannel(), "req", v.reqBlob));
  await assert.rejects(open(key, v.channel, "req", "AAAA"));
  const raw = b64uDecode(v.reqBlob);
  raw[20] ^= 1;
  await assert.rejects(open(key, v.channel, "req", b64uEncode(raw)));
});

test("fresh key pairs agree, private key is not extractable, IV is random", async () => {
  const a = await generateKeyPair();
  const b = await generateKeyPair();
  assert.equal(a.privateKey.extractable, false);
  const channel = newChannel();
  const ka = await deriveSessionKey(a.privateKey, await importPublic(await exportPublic(b.publicKey)), channel);
  const kb = await deriveSessionKey(b.privateKey, await importPublic(await exportPublic(a.publicKey)), channel);
  const s1 = await seal(ka, channel, "req", { x: "é" });
  assert.notEqual(s1, await seal(ka, channel, "req", { x: "é" }));
  assert.deepEqual(await open(kb, channel, "req", s1), { x: "é" });
  assert.equal(b64uDecode(await exportPublic(a.publicKey)).length, 65);
});

test("pairUri round-trips with a non-ASCII name", async () => {
  const p = { relay: v.relay, channel: v.channel, pub: v.extensionPub, name: v.name };
  const uri = pairUri(p);
  assert.equal(uri, v.pairUri);
  assert.deepEqual(parsePairUri(uri), p);
  assert.throws(() => parsePairUri(uri.replace("v=1", "v=2")));
  assert.throws(() => parsePairUri("https://x.com/?v=1"));
  assert.throws(() => parsePairUri(uri.replace(v.channel, v.channel.slice(1))));
  assert.throws(() => parsePairUri(uri.replace(/&k=[^&]*/, "")));
  await assert.rejects(importPublic("AAAA"));
});

test("channel is 22 base64url chars of 16 bytes", () => {
  const c = newChannel();
  assert.match(c, /^[A-Za-z0-9_-]{22}$/);
  assert.equal(b64uDecode(c).length, 16);
  assert.equal(b64uEncode(new Uint8Array([251, 255])), "-_8");
});
