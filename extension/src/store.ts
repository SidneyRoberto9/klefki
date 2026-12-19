// Persistent state for the service worker. IndexedDB because it can hold non-extractable CryptoKeys.
export const DEFAULT_RELAY = "https://relay.naofoibugfoifeature.com.br";

// `held`: a reply to this QR is on screen waiting for the click (its pair slot is already burned).
export type Pending = { priv: CryptoKey; pub: string; channel: string; relay: string; name: string; expiresAt: number; held?: boolean };
// v2 (`v: 2`): `route` names the per-request channels; `seq` is the number of the next request, `base` the one after the
// last answered. A v1 session (stored by v0.4.0) has none of them and keeps working unchanged.
export type Session = {
  key: CryptoKey;
  channel: string;
  relay: string;
  device: string;
  pairedAt: number;
  v?: 2;
  route?: CryptoKey;
  seq?: number;
  base?: number;
};
// The request in flight, so a restarted service worker can pick it up again (the phone already has it). `ch` and `idx`:
// the v2 request channel and its number (absent in v1, where the pairing channel is used).
export type Stored = { id: string; tabId: number; origin: string; ts: number; nonce: string; ch?: string; idx?: number };
// `revoked`: when the phone said it removed this computer (shown until the next pairing).
export type Values = { pending: Pending; session: Session; relay: string; request: Stored; revoked: number };

export interface Store {
  get<K extends keyof Values>(k: K): Promise<Values[K] | undefined>;
  set<K extends keyof Values>(k: K, v: Values[K]): Promise<void>;
  del(k: keyof Values): Promise<void>;
}

export const memoryStore = (): Store => {
  const m = new Map<string, unknown>();
  return {
    get: async (k) => m.get(k) as never,
    set: async (k, v) => void m.set(k, v),
    del: async (k) => void m.delete(k),
  };
};

export const idbStore = (): Store => {
  const db = new Promise<IDBDatabase>((ok, fail) => {
    const r = indexedDB.open("klefki", 1);
    r.onupgradeneeded = () => r.result.createObjectStore("kv");
    r.onsuccess = () => ok(r.result);
    r.onerror = () => fail(r.error);
  });
  const run = async <T>(mode: IDBTransactionMode, f: (s: IDBObjectStore) => IDBRequest<T>): Promise<T> => {
    const tx = (await db).transaction("kv", mode);
    const req = f(tx.objectStore("kv"));
    return new Promise((ok, fail) => {
      tx.oncomplete = () => ok(req.result);
      tx.onerror = tx.onabort = () => fail(tx.error);
    });
  };
  return {
    get: (k) => run("readonly", (s) => s.get(k)),
    set: async (k, v) => void (await run("readwrite", (s) => s.put(v, k))),
    del: async (k) => void (await run("readwrite", (s) => s.delete(k))),
  };
};

// https only, or http on localhost for development. Returns the URL without a trailing slash, or null.
export const normalizeRelay = (input: string): string | null => {
  let u: URL;
  try {
    u = new URL(input.trim());
  } catch {
    return null;
  }
  const ok = u.protocol === "https:" || (u.protocol === "http:" && u.hostname === "localhost");
  if (!ok || u.username || u.password || u.search || u.hash) return null;
  return (u.origin + u.pathname).replace(/\/+$/, "");
};
