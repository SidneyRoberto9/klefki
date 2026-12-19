// Klefki protocol v1 and v2 (see protocol/README.md). WebCrypto only: runs in the browser and Node.
export type Slot = "pair" | "req" | "res";
export type Version = 1 | 2;
// `max`: the highest protocol the extension speaks (QR `p`); absent = 1. `v` stays 1 in the QR: v0.3.1/v0.4.0 refuse anything else.
export type PairInfo = { relay: string; channel: string; pub: string; name: string; max?: number };
export const PROTOCOL_MAX = 2;

const subtle = globalThis.crypto.subtle;
const ECDH = { name: "ECDH", namedCurve: "P-256" } as const;
const enc = new TextEncoder();
const CHANNEL_RE = /^[A-Za-z0-9_-]{22}$/;

export const b64uEncode = (b: Uint8Array): string => {
  let s = "";
  for (const x of b) s += String.fromCharCode(x);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
};

export const b64uDecode = (s: string): Uint8Array<ArrayBuffer> => {
  if (!/^[A-Za-z0-9_-]*$/.test(s)) throw new Error("invalid base64url");
  const bin = atob(s.replace(/-/g, "+").replace(/_/g, "/"));
  return Uint8Array.from(bin, (c) => c.charCodeAt(0));
};

export const newChannel = (): string => b64uEncode(globalThis.crypto.getRandomValues(new Uint8Array(16)));

export const generateKeyPair = (): Promise<CryptoKeyPair> => subtle.generateKey(ECDH, false, ["deriveBits"]);

export const exportPublic = async (k: CryptoKey): Promise<string> =>
  b64uEncode(new Uint8Array(await subtle.exportKey("raw", k)));

export const importPublic = async (b64: string): Promise<CryptoKey> => {
  const raw = b64uDecode(b64);
  if (raw.length !== 65 || raw[0] !== 4) throw new Error("public key must be uncompressed P-256");
  return subtle.importKey("raw", raw, ECDH, true, []);
};

// HKDF-SHA256(ikm = ECDH, salt = channel bytes, info = "klefki/v1") -> 32 bytes
export const sessionKeyBytes = async (priv: CryptoKey, peerPub: CryptoKey, channel: string): Promise<Uint8Array> => {
  const ikm = await subtle.deriveBits({ name: "ECDH", public: peerPub }, priv, 256);
  const hkdf = await subtle.importKey("raw", ikm, "HKDF", false, ["deriveBits"]);
  const salt = b64uDecode(channel);
  const info = enc.encode("klefki/v1");
  return new Uint8Array(await subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt, info }, hkdf, 256));
};

export const deriveSessionKey = async (priv: CryptoKey, peerPub: CryptoKey, channel: string): Promise<CryptoKey> =>
  subtle.importKey("raw", (await sessionKeyBytes(priv, peerPub, channel)) as BufferSource, "AES-GCM", false, [
    "encrypt",
    "decrypt",
  ]);

// v2: everything from the same ECDH secret, salted with the pairing channel, under separate labels. `key` seals,
// `route` names the per-request channels, `sas` is the 6-digit code both screens show (it also binds both public keys).
export type V2Secrets = { key: Uint8Array; route: Uint8Array; sas: string };

export const v2Secrets = async (
  priv: CryptoKey,
  peerPub: CryptoKey,
  channel: string,
  extPub: string,
  appPub: string,
): Promise<V2Secrets> => {
  const ikm = await subtle.deriveBits({ name: "ECDH", public: peerPub }, priv, 256);
  const hkdf = await subtle.importKey("raw", ikm, "HKDF", false, ["deriveBits"]);
  const salt = b64uDecode(channel);
  const derive = async (info: string, bits: number) =>
    new Uint8Array(await subtle.deriveBits({ name: "HKDF", hash: "SHA-256", salt, info: enc.encode(info) }, hkdf, bits));
  const n = new DataView((await derive(`klefki/v2/sas|${extPub}|${appPub}`, 32)).buffer).getUint32(0);
  return {
    key: await derive("klefki/v2/key", 256),
    route: await derive("klefki/v2/route", 256),
    sas: String(n % 1_000_000).padStart(6, "0"),
  };
};

export const v2Keys = async (s: V2Secrets) => ({
  key: await subtle.importKey("raw", s.key as BufferSource, "AES-GCM", false, ["encrypt", "decrypt"]),
  route: await subtle.importKey("raw", s.route as BufferSource, { name: "HMAC", hash: "SHA-256" }, false, ["sign"]),
});

// Channel of request number `i`: base64url of the first 16 bytes of HMAC-SHA256(route, "klefki/v2/ch|<i>").
export const requestChannel = async (route: CryptoKey, i: number): Promise<string> =>
  b64uEncode(new Uint8Array(await subtle.sign("HMAC", route, enc.encode(`klefki/v2/ch|${i}`))).slice(0, 16));

const aad = (channel: string, slot: Slot, v: Version) => enc.encode(`klefki/v${v}|${channel}|${slot}`);

export const seal = async (
  key: CryptoKey,
  channel: string,
  slot: Slot,
  plaintext: unknown,
  iv: Uint8Array = globalThis.crypto.getRandomValues(new Uint8Array(12)),
  v: Version = 1,
): Promise<string> => {
  const params = { name: "AES-GCM", iv, additionalData: aad(channel, slot, v), tagLength: 128 } as AesGcmParams;
  const ct = new Uint8Array(await subtle.encrypt(params, key, enc.encode(JSON.stringify(plaintext))));
  const out = new Uint8Array(iv.length + ct.length);
  out.set(iv);
  out.set(ct, iv.length);
  return b64uEncode(out);
};

export const open = async <T = unknown>(key: CryptoKey, channel: string, slot: Slot, blob: string, v: Version = 1): Promise<T> => {
  const raw = b64uDecode(blob);
  if (raw.length < 12 + 16) throw new Error("blob too short");
  const params = { name: "AES-GCM", iv: raw.slice(0, 12), additionalData: aad(channel, slot, v), tagLength: 128 };
  const pt = await subtle.decrypt(params as AesGcmParams, key, raw.slice(12));
  return JSON.parse(new TextDecoder().decode(pt)) as T;
};

export const pairUri = (p: PairInfo): string =>
  `klefki://pair?v=1&r=${encodeURIComponent(p.relay)}&c=${p.channel}&k=${p.pub}&n=${encodeURIComponent(p.name)}` +
  (p.max && p.max > 1 ? `&p=${p.max}` : "");

export const parsePairUri = (uri: string): PairInfo => {
  const u = new URL(uri);
  const q = u.searchParams;
  if (u.protocol !== "klefki:" || u.host !== "pair" || q.get("v") !== "1") throw new Error("not a klefki v1 pair uri");
  const relay = q.get("r");
  const channel = q.get("c");
  const pub = q.get("k");
  const name = q.get("n");
  if (!relay || !pub || name === null || !channel || !CHANNEL_RE.test(channel)) throw new Error("invalid pair uri");
  const max = Number(q.get("p"));
  return { relay, channel, pub, name, ...(Number.isInteger(max) && max > 1 ? { max } : {}) };
};
