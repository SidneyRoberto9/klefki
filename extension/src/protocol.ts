// Klefki protocol v1 (see protocol/README.md). WebCrypto only: runs in the browser and Node.
export type Slot = "pair" | "req" | "res";
export type PairInfo = { relay: string; channel: string; pub: string; name: string };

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

const aad = (channel: string, slot: Slot) => enc.encode(`klefki/v1|${channel}|${slot}`);

export const seal = async (
  key: CryptoKey,
  channel: string,
  slot: Slot,
  plaintext: unknown,
  iv: Uint8Array = globalThis.crypto.getRandomValues(new Uint8Array(12)),
): Promise<string> => {
  const params = { name: "AES-GCM", iv, additionalData: aad(channel, slot), tagLength: 128 } as AesGcmParams;
  const ct = new Uint8Array(await subtle.encrypt(params, key, enc.encode(JSON.stringify(plaintext))));
  const out = new Uint8Array(iv.length + ct.length);
  out.set(iv);
  out.set(ct, iv.length);
  return b64uEncode(out);
};

export const open = async <T = unknown>(key: CryptoKey, channel: string, slot: Slot, blob: string): Promise<T> => {
  const raw = b64uDecode(blob);
  if (raw.length < 12 + 16) throw new Error("blob too short");
  const params = { name: "AES-GCM", iv: raw.slice(0, 12), additionalData: aad(channel, slot), tagLength: 128 };
  const pt = await subtle.decrypt(params as AesGcmParams, key, raw.slice(12));
  return JSON.parse(new TextDecoder().decode(pt)) as T;
};

export const pairUri = (p: PairInfo): string =>
  `klefki://pair?v=1&r=${encodeURIComponent(p.relay)}&c=${p.channel}&k=${p.pub}&n=${encodeURIComponent(p.name)}`;

export const parsePairUri = (uri: string): PairInfo => {
  const u = new URL(uri);
  const q = u.searchParams;
  if (u.protocol !== "klefki:" || u.host !== "pair" || q.get("v") !== "1") throw new Error("not a klefki v1 pair uri");
  const relay = q.get("r");
  const channel = q.get("c");
  const pub = q.get("k");
  const name = q.get("n");
  if (!relay || !pub || name === null || !channel || !CHANNEL_RE.test(channel)) throw new Error("invalid pair uri");
  return { relay, channel, pub, name };
};
