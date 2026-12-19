// Service worker: pairing with the phone and code requests through the relay (protocols v1 and v2, protocol/README.md).
import type { FillReply, Message, PopupState, ProbeReply, RelayReply, RequestReply, Snapshot, ToContent } from "./messages.ts";
import {
  b64uDecode,
  deriveSessionKey,
  exportPublic,
  generateKeyPair,
  importPublic,
  newChannel,
  open,
  pairUri,
  PROTOCOL_MAX,
  requestChannel,
  seal,
  v2Keys,
  v2Secrets,
} from "./protocol.ts";
import { DEFAULT_RELAY, idbStore, normalizeRelay, type Pending, type Session, type Store, type Stored } from "./store.ts";

const PAIR_TTL = 2 * 60_000; // QR lifetime
const REQ_TTL = 60_000; // a request is valid for 60 s from its ts
const RESET_AFTER = 60_000; // finished states fall back to idle
const POLL_WAIT = 20; // relay long-poll, seconds
const BACKOFF = 1_000; // before looking at a slot again after a blob we did not accept; doubles while it is the same blob
const BACKOFF_MAX = 12_000;
const RETRY = 3_000; // relay errors while pairing
const WRITE_TIMEOUT = 5_000; // PUT / DELETE
const POLL_TIMEOUT = 27_000; // Chrome ends a worker whose fetch has been waiting 30 s: stay under it
const BURN_TRIES = 3; // DELETE of the pair slot, one second apart, before the session is saved
const BURN_BUDGET = 8_000; // the phone gives up on a full slot after 10 s: all tries must end well before that
const CONFIRM_TTL = 60_000; // how long a held reply (v2 code, or v1 "Parear mesmo assim") waits for the click
const ACK_BUDGET = 8_000; // v2: how long the phone has to take the extension's ack before nothing is stored
const KEEP_AWAKE = 20_000; // Chrome ends an idle worker after 30 s: poke it while a held reply waits for the click

export const ACCENT = "#A970FF";
export const OK = "#5FC98A";

export type Deps = {
  store: Store;
  fetch: typeof fetch;
  now: () => number;
  setTimeout: (fn: () => void, ms: number) => unknown;
  clearTimeout: (handle: unknown) => void;
  tabs: {
    get(id: number): Promise<{ url?: string }>; sendMessage(id: number, msg: ToContent, opts?: { frameId?: number }): Promise<unknown>;
  };
  badge: (text: string, color?: string) => void;
  deviceName: () => string;
  defaultRelay?: string;
  keepAlive?: () => void; // pokes an extension API so the service worker is not suspended mid-poll
};

type Res = { t?: string; id?: string; c?: unknown; r?: unknown };
type Version = 1 | 2;

type Req = {
  id: string;
  tabId: number;
  origin: string;
  ts: number;
  nonce: string; // the tab's content script holds the same one; a fill without it writes nothing
  state: PopupState;
  moved?: boolean; // the tab left the origin before the code arrived
  ch: string; // relay channel: the pairing one (v1) or this request's own (v2)
  idx: number; // v2 request number; -1 in v1
  ctl: AbortController;
  timer?: unknown; // 60 s deadline
  reset?: unknown; // back to idle
};

const within = (signal: AbortSignal, ms: number) => AbortSignal.any([signal, AbortSignal.timeout(ms)]);
type Sender = { tab?: { id?: number }; url?: string; origin?: string };
const host = (origin: string) => new URL(origin).host;
const cleanName = (n: string) => n.replace(/[\u0000-\u001f\u007f]/g, "").trim().slice(0, 64) || "Celular";

export const createBackground = (deps: Deps) => {
  const { store, now } = deps;
  const listeners = new Set<() => void>();
  const fields = new Map<number, boolean>(); // tabId -> the content script found an OTP field
  // A reply held for the click: `peer` is the phone's name, `sas` its code (v2 only); `confirm` is the click
  // ("Os códigos são iguais" / "Parear mesmo assim"); `tellCancel` lets a v2 phone stop waiting.
  let pairing: {
    pending: Pending;
    ctl: AbortController;
    timer: unknown;
    peer?: string;
    sas?: string;
    confirm?: () => void;
    confirmed?: boolean;
    tellCancel?: () => void;
  } | null = null;
  let starting: Promise<void> | null = null;
  let cur: Req | null = null;
  let seq = 0;

  const notify = () => listeners.forEach((f) => f());
  const relayUrl = async () => (await store.get("relay")) ?? deps.defaultRelay ?? DEFAULT_RELAY;
  const sleep = (ms: number, signal: AbortSignal) =>
    new Promise<void>((done) => {
      const h = deps.setTimeout(done, ms);
      signal.addEventListener("abort", () => (deps.clearTimeout(h), done()), { once: true });
    });

  // After a blob we did not accept: look again after 1, 2, 4, 8, 12 s while the slot holds the same blob, 1 s when it changes.
  const backoff = () => {
    let seen: string | undefined;
    let wait = BACKOFF / 2;
    return (blob: string, signal: AbortSignal) => {
      wait = blob === seen ? Math.min(wait * 2, BACKOFF_MAX) : BACKOFF;
      seen = blob;
      return sleep(wait, signal);
    };
  };

  // ---------- pairing ----------

  const stopPairing = () => {
    if (!pairing) return;
    pairing.ctl.abort();
    deps.clearTimeout(pairing.timer);
    pairing = null;
  };

  // The phone gives up on a slot that is still full after 10 s, so the extension must not call itself paired before the
  // slot is really empty.
  const burnPairSlot = async (p: Pending, signal: AbortSignal) => {
    const end = now() + BURN_BUDGET;
    for (let i = 0; i < BURN_TRIES && !signal.aborted; i++) {
      if (i) await sleep(BACKOFF, signal);
      const left = end - now();
      if (left <= 0) break;
      const cut = new AbortController(); // the injected clock, so that the budget can be tested
      const timer = deps.setTimeout(() => cut.abort(), Math.min(WRITE_TIMEOUT, left));
      try {
        const r = await deps.fetch(`${p.relay}/v1/c/${p.channel}/pair`, { method: "DELETE", signal: AbortSignal.any([signal, cut.signal]) });
        if (r.ok) return true;
      } catch {
      } finally {
        deps.clearTimeout(timer);
      }
    }
    return false;
  };

  const acceptPairing = async (p: Pending, blob: string, signal: AbortSignal): Promise<boolean> => {
    try {
      const j = JSON.parse(new TextDecoder().decode(b64uDecode(blob)));
      if (typeof j?.k !== "string" || typeof j.m !== "string") return false;
      if (j.v === 2) return await acceptV2(p, j.k, j.m, signal);
      if (j.v !== 1) return false;
      const key = await deriveSessionKey(p.priv, await importPublic(j.k), p.channel);
      const m = await open<{ t?: unknown; n?: unknown }>(key, p.channel, "pair", j.m);
      if (m?.t !== "pair" || typeof m.n !== "string") return false;
      if (pairing?.pending !== p) return false;
      if (!(await burnPairSlot(p, signal))) {
        // Too late: the phone has given up on this QR (and removes the blob itself), so a later DELETE must not turn it
        // into a session. Same as an expired QR: a new one while the popup is open.
        if (pairing?.pending === p) onPairExpired();
        return false;
      }
      if (pairing?.pending !== p) return false;
      // The extension offered v2: a v1 reply is an app before v0.5.0, or someone who saw the QR. The old app already
      // counts as paired (its slot is empty); here nothing is stored until "Parear mesmo assim".
      if (!(await holdForClick(p, cleanName(m.n), undefined, signal))) return false;
      if (pairing?.pending !== p) return false;
      await store.set("session", { key, channel: p.channel, relay: p.relay, device: cleanName(m.n), pairedAt: now() });
      await store.del("pending");
      stopPairing();
      notify();
      return true;
    } catch {
      return false;
    }
  };

  // Puts a reply on screen for the click, for at most CONFIRM_TTL. Resolves true on the click, false if the pairing ends.
  // The pending record is marked `held`: a worker that restarts meanwhile starts over instead of showing the burned QR.
  const holdForClick = (p: Pending, peer: string, sas: string | undefined, signal: AbortSignal): Promise<boolean> => {
    const here = pairing!;
    here.peer = peer;
    here.sas = sas;
    deps.clearTimeout(here.timer);
    here.timer = deps.setTimeout(onPairExpired, CONFIRM_TTL);
    void store.set("pending", { ...p, held: true }).catch(() => {});
    const awake = () => {
      if (signal.aborted || pairing !== here) return;
      deps.keepAlive?.();
      deps.setTimeout(awake, KEEP_AWAKE);
    };
    awake();
    notify();
    return new Promise<boolean>((done) => {
      here.confirm = () => {
        here.confirmed = true;
        notify();
        done(true);
      };
      signal.addEventListener("abort", () => done(false), { once: true });
    });
  };

  // v2: the phone's code goes on screen and nothing is stored until both the click here and the phone's sealed ack (sent
  // once the code was confirmed there) in the `res` slot. Then the extension acks in `req`, and stores the session only
  // once the phone has taken that ack (the slot is empty again): the phone stores first, so the extension never ends up
  // paired with a phone that is not. Either side's cancel is sealed into the other's slot.
  const acceptV2 = async (p: Pending, appPub: string, m: string, signal: AbortSignal): Promise<boolean> => {
    const sec = await v2Secrets(p.priv, await importPublic(appPub), p.channel, p.pub, appPub);
    const { key, route } = await v2Keys(sec);
    const plain = await open<{ t?: unknown; n?: unknown }>(key, p.channel, "pair", m, 2);
    if (plain?.t !== "pair" || typeof plain.n !== "string" || pairing?.pending !== p) return false;
    const base = `${p.relay}/v1/c/${p.channel}`;
    const put = async (t: string) => {
      const blob = await seal(key, p.channel, "req", { t }, undefined, 2);
      const r = await deps.fetch(`${base}/req`, {
        method: "PUT",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ blob }),
        signal: AbortSignal.timeout(WRITE_TIMEOUT),
      });
      if (!r.ok) throw new Error(String(r.status));
    };
    pairing.tellCancel = () => void put("cancel").catch(() => {});
    const device = cleanName(plain.n);
    const clicked = holdForClick(p, device, sec.sas, signal);
    // Consumed; the v2 phone does not watch this slot, so one try is enough.
    void deps.fetch(`${base}/pair`, { method: "DELETE", signal: within(signal, WRITE_TIMEOUT) }).catch(() => {});
    const later = backoff();
    while (!signal.aborted) {
      deps.keepAlive?.();
      try {
        const r = await deps.fetch(`${base}/res?wait=${POLL_WAIT}`, { signal: within(signal, POLL_TIMEOUT) });
        if (r.status === 204) continue;
        if (!r.ok) throw new Error(String(r.status));
        const { blob } = await r.json();
        const msg = typeof blob === "string" ? await open<{ t?: unknown }>(key, p.channel, "res", blob, 2).catch(() => null) : null;
        if (msg?.t === "cancel") {
          if (pairing?.pending === p) {
            pairing.tellCancel = undefined; // it was the phone
            onPairExpired();
          }
          return false;
        }
        if (msg?.t !== "ack") {
          await later(String(blob), signal);
          continue;
        }
        if (!(await clicked) || signal.aborted) return false;
        await put("ack");
        if (!(await phoneTook(`${base}/req`, signal))) {
          // The phone never took it: withdraw it, so a late phone does not store a pairing this side drops.
          await deps.fetch(`${base}/req`, { method: "DELETE", signal: AbortSignal.timeout(WRITE_TIMEOUT) }).catch(() => {});
          if (pairing?.pending === p) onPairExpired();
          return false;
        }
        if (pairing?.pending !== p) return false;
        await store.set("session", { key, channel: p.channel, relay: p.relay, device, pairedAt: now(), v: 2, route, seq: 0, base: 0 });
        await store.del("pending");
        void deps.fetch(`${base}/res`, { method: "DELETE", signal: AbortSignal.timeout(WRITE_TIMEOUT) }).catch(() => {});
        pairing.tellCancel = undefined;
        stopPairing();
        notify();
        return true;
      } catch {
        await sleep(RETRY, signal); // relay trouble, or our ack did not go out: the phone's ack is still there
      }
    }
    return false;
  };

  // True once the slot is empty (the phone read and deleted our ack), looking once a second for ACK_BUDGET.
  const phoneTook = async (url: string, signal: AbortSignal) => {
    const end = now() + ACK_BUDGET;
    while (!signal.aborted && now() < end) {
      try {
        const r = await deps.fetch(`${url}?wait=0`, { signal: within(signal, WRITE_TIMEOUT) });
        if (r.status === 204) return true;
      } catch {}
      await sleep(BACKOFF, signal);
    }
    return false;
  };

  // A blob that does not open is left in the slot (deleting could eat the real one): back off and look again.
  const pollPairing = async (p: Pending, signal: AbortSignal) => {
    const url = `${p.relay}/v1/c/${p.channel}/pair`;
    const later = backoff();
    while (!signal.aborted) {
      deps.keepAlive?.();
      try {
        const r = await deps.fetch(`${url}?wait=${POLL_WAIT}`, { signal: within(signal, POLL_TIMEOUT) });
        if (r.status === 204) continue;
        if (!r.ok) throw new Error(String(r.status));
        const { blob } = await r.json();
        if (typeof blob === "string" && (await acceptPairing(p, blob, signal))) return;
        if (signal.aborted) return;
        await later(String(blob), signal);
      } catch {
        await sleep(RETRY, signal);
      }
    }
  };

  const runPairing = (p: Pending) => {
    const ctl = new AbortController();
    const timer = deps.setTimeout(onPairExpired, Math.max(0, p.expiresAt - now()));
    pairing = { pending: p, ctl, timer };
    void pollPairing(p, ctl.signal);
  };

  // New channel and key (= new QR) while a popup is open to show it; otherwise stop polling. A v2 phone waiting on the
  // code is told.
  const onPairExpired = () => {
    pairing?.tellCancel?.();
    stopPairing();
    if (listeners.size > 0) void startPairing();
    else void store.del("pending").then(notify);
  };

  const startPairing = (): Promise<void> => {
    starting ??= (async () => {
      stopPairing();
      await store.del("revoked");
      const kp = await generateKeyPair();
      const p: Pending = {
        priv: kp.privateKey,
        pub: await exportPublic(kp.publicKey),
        channel: newChannel(),
        relay: await relayUrl(),
        name: deps.deviceName(),
        expiresAt: now() + PAIR_TTL,
      };
      await store.set("pending", p);
      runPairing(p);
      notify();
    })().finally(() => (starting = null));
    return starting;
  };

  // After a service worker restart the memory is gone but the QR on screen is still valid.
  const resumePairing = async () => {
    if (pairing || starting || (await store.get("session"))) return;
    const p = await store.get("pending");
    if (!p) return;
    if (p.held) {
      // The worker restarted while a reply waited for the click: its QR is burned and the click is lost. Start over.
      await store.del("pending");
      if (listeners.size > 0) await startPairing();
      return;
    }
    if (p.expiresAt > now()) runPairing(p);
    else await store.del("pending");
  };

  // ---------- requests ----------

  const originOf = async (tabId: number): Promise<string | null> => {
    try {
      const u = new URL((await deps.tabs.get(tabId)).url ?? "");
      return u.protocol === "http:" || u.protocol === "https:" ? u.origin : null;
    } catch {
      return null;
    }
  };

  const paint = (r: Req | null) => {
    if (r?.state === "waiting") deps.badge(" ", ACCENT);
    else if (r?.state === "filled") deps.badge(" ", OK);
    else deps.badge("");
  };

  const clearTimers = (r: Req) => {
    deps.clearTimeout(r.timer);
    deps.clearTimeout(r.reset);
  };

  const drop = (r: Req) => {
    clearTimers(r);
    r.ctl.abort();
    if (cur === r) {
      cur = null;
      void store.del("request").catch(() => {});
    }
    paint(null);
    notify();
  };

  // Finished (or failed) states stay visible for a minute, then the popup is idle again.
  const settle = (r: Req, state: PopupState) => {
    if (cur !== r) return;
    clearTimers(r);
    r.ctl.abort();
    r.state = state;
    void store.del("request").catch(() => {}); // nothing left to resume
    r.reset = deps.setTimeout(() => cur === r && drop(r), RESET_AFTER);
    paint(r);
    notify();
  };

  const cancelCurrent = () => {
    const r = cur;
    if (!r) return Promise.resolve();
    const open = r.state === "waiting" || r.state === "offline";
    drop(r);
    return open ? deps.tabs.sendMessage(r.tabId, { type: "cancelled" }).then(() => {}, () => {}) : Promise.resolve();
  };

  const deliver = async (r: Req, code: string) => {
    const origin = await originOf(r.tabId);
    if (cur !== r) return;
    if (origin !== r.origin) {
      r.moved = true;
      return settle(r, "notfilled");
    }
    let filled = false;
    try {
      const reply = (await deps.tabs.sendMessage(r.tabId, { type: "fill", code, origin, nonce: r.nonce }, { frameId: 0 })) as FillReply | undefined;
      filled = reply?.filled === true;
    } catch {}
    settle(r, filled ? "filled" : "notfilled");
  };

  // v2: the next request number. Never more than two past the last answered one: the phone looks at next - 1 .. next + 1,
  // so a third unanswered request in a row reuses the second's channel.
  const nextIndex = (s: Session) => Math.min(s.seq ?? 0, (s.base ?? 0) + 1);

  const updateSession = async (channel: string, f: (s: Session) => Session) => {
    const s = await store.get("session");
    if (s?.channel === channel) await store.set("session", f(s));
  };

  // The phone removed this computer (v2): forget the session; the popup says so until the next pairing.
  const revokedByPhone = async (r: Req) => {
    await store.set("revoked", now());
    await store.del("session");
    if (cur === r) await cancelCurrent();
    notify();
  };

  // `sent`: the phone already has this request (the worker restarted), only wait for the answer.
  const run = async (s: Session, r: Req, sent = false) => {
    const { signal } = r.ctl;
    const v: Version = s.v === 2 ? 2 : 1;
    const base = `${s.relay}/v1/c/${r.ch}`;
    const live = () => cur === r && !signal.aborted;
    const offline = () => live() && settle(r, "offline");
    r.state = "waiting";
    paint(r);
    notify();
    // The 60 s start before the PUT: a relay that hangs cannot keep the request alive past its validity.
    r.timer = deps.setTimeout(() => settle(r, "expired"), Math.max(0, r.ts + REQ_TTL - now()));
    if (!sent) {
      // Recorded before the PUT, so a worker that dies in between resumes it (the 60 s still bound it); removed if the PUT fails.
      await store.set("request", { id: r.id, tabId: r.tabId, origin: r.origin, ts: r.ts, nonce: r.nonce, ch: r.ch, idx: r.idx }).catch(() => {});
      try {
        // Whatever an earlier request left in the answer slot goes first: the phone has not seen this request yet, so it
        // cannot be our answer, and it would otherwise put a back-off between the phone's real answer and us.
        await deps.fetch(`${base}/res`, { method: "DELETE", signal: within(signal, WRITE_TIMEOUT) }).catch(() => {});
        const blob = await seal(s.key, r.ch, "req", { t: "req", id: r.id, o: r.origin, ts: r.ts }, undefined, v);
        const put = await deps.fetch(`${base}/req`, {
          method: "PUT",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ blob }),
          signal: within(signal, WRITE_TIMEOUT),
        });
        if (!put.ok) throw new Error(String(put.status));
      } catch {
        if (cur === r) void store.del("request").catch(() => {});
        return offline();
      }
    }
    const later = backoff();
    while (live()) {
      deps.keepAlive?.();
      let msg = null as Res | null;
      let raw = "";
      try {
        const res = await deps.fetch(`${base}/res?wait=${POLL_WAIT}`, { signal: within(signal, POLL_TIMEOUT) });
        if (res.status === 204) continue;
        if (!res.ok) throw new Error(String(res.status));
        const { blob } = await res.json();
        raw = String(blob);
        msg = typeof blob === "string" ? await open<Res>(s.key, r.ch, "res", blob, v).catch(() => null) : null;
      } catch {
        return offline();
      }
      if (!live()) return;
      // Not ours (other id, unreadable, unknown type): leave it in the slot and look again after a pause (1, 2, 4, 8, 12 s).
      const known = msg?.t === "code" || msg?.t === "reject" || (v === 2 && msg?.t === "revoked");
      if (!msg || msg.id !== r.id || !known) {
        await later(raw, signal);
        continue;
      }
      if (v === 2) await updateSession(s.channel, (x) => ({ ...x, base: Math.max(x.base ?? 0, r.idx + 1) })).catch(() => {});
      if (msg.t === "revoked") {
        deps.fetch(`${base}/res`, { method: "DELETE", signal: AbortSignal.timeout(WRITE_TIMEOUT) }).catch(() => {});
        return revokedByPhone(r);
      }
      if (now() >= r.ts + REQ_TTL) return settle(r, "expired");
      if (msg.t === "code") {
        if (typeof msg.c === "string" && /^[0-9A-Za-z]{4,12}$/.test(msg.c)) await deliver(r, msg.c);
        else settle(r, "notfilled");
      } else if (msg.r === "nomatch" || msg.r === "expired") {
        settle(r, msg.r);
      } else {
        cancelCurrent(); // "ignored": dismissed on the phone, nothing to show; the tab is told like any cancellation
      }
      // Consumed. Not when a newer request took over meanwhile: the slot may already hold its answer.
      if (cur === r || cur === null) deps.fetch(`${base}/res`, { method: "DELETE", signal: AbortSignal.timeout(WRITE_TIMEOUT) }).catch(() => {});
      return;
    }
  };

  // After a service worker restart: the request the phone already has, if it is still within its 60 s.
  const resumeRequest = async () => {
    const saved = await store.get("request");
    const session = await store.get("session");
    if (!saved || !session || cur) return;
    if (now() >= saved.ts + REQ_TTL) return void (await store.del("request"));
    const r: Req = { ...saved, ch: saved.ch ?? session.channel, idx: saved.idx ?? -1, state: "waiting", ctl: new AbortController() };
    cur = r;
    void run(session, r, true);
  };
  const resumed = resumeRequest().catch(() => {});

  // `fromPage`: asked by a web page's content script. It cannot take the slot from a request that is waiting for
  // another tab or origin; only the popup (a person) can switch.
  const startRequest = async (tabId: number, origin: string, fromPage = false): Promise<RequestReply> => {
    const mine = ++seq;
    await resumed;
    const session = await store.get("session");
    if (!session) return { ok: false, error: "unpaired" };
    if ((await originOf(tabId)) !== origin) return { ok: false, error: "origin" };
    if (mine !== seq) return { ok: false, error: "superseded" };
    if (fromPage && cur?.state === "waiting" && cur.tabId !== tabId && (await originOf(cur.tabId)) === cur.origin) {
      return { ok: false, error: "busy" }; // its tab is still on the page that asked; a gone or moved tab holds nothing
    }
    if (mine !== seq) return { ok: false, error: "superseded" };
    const told = cancelCurrent(); // the old tab hears "cancelled" before any "arm", or the arm of a same-tab request is wiped
    const nonce = crypto.randomUUID();
    let ch = session.channel;
    let idx = -1;
    if (session.v === 2 && session.route) {
      idx = nextIndex(session);
      ch = await requestChannel(session.route, idx);
      await updateSession(session.channel, (x) => ({ ...x, seq: idx + 1 }));
      if (mine !== seq) return { ok: false, error: "superseded" }; // a newer request started during those awaits; `cur` is still empty, so it could not cancel this one
    }
    const r: Req = { id: crypto.randomUUID(), tabId, origin, ts: now(), nonce, ch, idx, state: "waiting", ctl: new AbortController() };
    cur = r;
    void told.then(() => deps.tabs.sendMessage(tabId, { type: "arm", nonce }, { frameId: 0 })).catch(() => {}); // no content script, no fill
    void run(session, r);
    return { ok: true, id: r.id };
  };

  const retry = async (): Promise<RequestReply> => {
    const r = cur;
    const session = await store.get("session");
    if (!r || !session) return { ok: false, error: "unpaired" };
    if (r.state !== "offline" || now() >= r.ts + REQ_TTL) return startRequest(r.tabId, r.origin);
    clearTimers(r);
    r.ctl = new AbortController();
    void run(session, r);
    return { ok: true, id: r.id };
  };

  // ---------- popup state ----------

  const probe = async (tabId: number) => {
    try {
      const r = (await deps.tabs.sendMessage(tabId, { type: "probe" }, { frameId: 0 })) as ProbeReply | undefined;
      if (typeof r?.found === "boolean") fields.set(tabId, r.found);
    } catch {} // no content script there
  };

  const snapshot = async (tabId?: number): Promise<Snapshot> => {
    await resumePairing();
    await resumed;
    const session = await store.get("session");
    const s: Snapshot = {
      state: "unpaired",
      device: session?.device ?? null,
      pairedAt: session?.pairedAt ?? null,
      site: null,
      deadline: null,
      pairUri: null,
      pairExpiresAt: null,
      sas: null,
      confirmed: false,
      peer: null,
      legacy: !!session && session.v !== 2,
      relay: await relayUrl(),
      tabId: null,
      moved: false,
    };
    if (!session) {
      if (!pairing) return (await store.get("revoked")) ? { ...s, state: "revoked" } : s;
      if (pairing.peer) {
        const { peer, sas = null, confirmed = false } = pairing;
        return { ...s, state: "confirm", peer, sas, confirmed, legacy: !sas };
      }
      const p = pairing.pending;
      return { ...s, state: "pairing", pairUri: pairUri({ ...p, max: PROTOCOL_MAX }), pairExpiresAt: p.expiresAt };
    }
    s.state = "idle";
    if (cur) {
      return {
        ...s,
        state: cur.state,
        site: host(cur.origin),
        deadline: cur.state === "waiting" ? cur.ts + REQ_TTL : null,
        tabId: cur.tabId,
        moved: cur.moved === true,
      };
    }
    if (tabId !== undefined) {
      const origin = await originOf(tabId);
      if (origin && !fields.has(tabId)) await probe(tabId); // this worker was restarted since the page last said
      if (origin && fields.get(tabId) === false) return { ...s, state: "nofield", site: host(origin), tabId };
    }
    return s;
  };

  const setRelay = async (url: string): Promise<RelayReply> => {
    const relay = normalizeRelay(String(url));
    if (!relay) return { ok: false, error: "invalid" };
    await store.set("relay", relay);
    if (pairing) await startPairing(); // the QR in front of the user must carry the new address
    notify();
    return { ok: true, relay };
  };

  // v2: a sealed "revoked" where the phone looks for the next request. Best effort: the relay keeps it for 60 s, so the
  // phone hears it only if the app is opened within that minute.
  const tellPhoneUnpaired = async () => {
    const s = await store.get("session");
    if (s?.v !== 2 || !s.route) return;
    try {
      const ch = await requestChannel(s.route, nextIndex(s));
      await deps.fetch(`${s.relay}/v1/c/${ch}/req`, {
        method: "PUT",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ blob: await seal(s.key, ch, "req", { t: "revoked", ts: now() }, undefined, 2) }),
        signal: AbortSignal.timeout(WRITE_TIMEOUT),
      });
    } catch {}
  };

  // A message from a web page's content script is taken at the sender, never at the payload; it may only
  // report a field, ask for a code for its own tab, or cancel its own tab's request. Everything else is for
  // the extension's own pages (popup, options), which includes those opened in a tab.
  const handle = async (msg: Message, sender?: Sender): Promise<unknown> => {
    const fromPage = !!sender?.tab && !/^(chrome|moz)-extension:/.test(sender.url ?? "");
    const forbidden = { ok: false, error: "forbidden" };
    if (fromPage) {
      const tabId = sender!.tab!.id;
      if (typeof tabId !== "number") return forbidden;
      switch (msg?.type) {
        case "field":
          fields.set(tabId, msg.found === true);
          notify();
          return { ok: true };
        case "request": {
          let origin: string;
          try {
            origin = new URL(sender!.url ?? sender!.origin ?? "").origin;
          } catch {
            return { ok: false, error: "origin" };
          }
          return startRequest(tabId, origin, true);
        }
        case "request:cancel":
          if (cur?.tabId !== tabId) return forbidden;
          cancelCurrent();
          return { ok: true };
        default:
          return forbidden;
      }
    }
    switch (msg?.type) {
      case "state":
        return snapshot(msg.tabId);
      case "pair:start":
        await resumePairing();
        if (!pairing && !(await store.get("session"))) await startPairing();
        return snapshot();
      case "pair:confirm":
        pairing?.confirm?.();
        notify();
        return snapshot();
      case "pair:cancel":
        if (pairing?.peer) {
          pairing.tellCancel?.();
          await startPairing(); // a new QR: this reply is never stored
        }
        return snapshot();
      case "unpair":
        stopPairing();
        cancelCurrent();
        await tellPhoneUnpaired();
        await store.del("session");
        await store.del("revoked");
        await store.del("pending");
        await store.del("request");
        notify();
        return snapshot();
      case "request":
        if (typeof msg.tabId !== "number" || typeof msg.origin !== "string") return { ok: false, error: "origin" };
        return startRequest(msg.tabId, msg.origin);
      case "retry":
        return retry();
      case "request:cancel":
        cancelCurrent();
        return snapshot();
      case "relay:set":
        return setRelay(msg.url);
    }
  };

  return {
    handle,
    subscribe(fn: () => void) {
      listeners.add(fn);
      return () => void listeners.delete(fn);
    },
    tabGone(tabId: number) {
      if (fields.delete(tabId)) notify();
    },
    // The tab is closed: whatever it was waiting for will never be filled.
    tabClosed(tabId: number) {
      if (cur?.tabId === tabId) cancelCurrent();
    },
  };
};

// ---------- wiring (browser only) ----------

const deviceName = () => {
  const ua = navigator.userAgent;
  const browser = /Firefox\//.test(ua) ? "Firefox" : /Edg\//.test(ua) ? "Edge" : "Chrome";
  const os = /Android/.test(ua)
    ? "Android"
    : /Windows/.test(ua)
      ? "Windows"
      : /Macintosh|Mac OS X/.test(ua)
        ? "macOS"
        : /CrOS/.test(ua)
          ? "ChromeOS"
          : /Linux|X11/.test(ua)
            ? "Linux"
            : "computador";
  return `${browser} · ${os}`;
};

if (typeof chrome !== "undefined" && chrome.runtime?.id) {
  const bg = createBackground({
    store: idbStore(),
    fetch: (url, init) => fetch(url, init),
    now: () => Date.now(),
    setTimeout: (fn, ms) => setTimeout(fn, ms),
    clearTimeout: (h) => clearTimeout(h as number),
    tabs: chrome.tabs,
    badge: (text, color) => {
      chrome.action.setBadgeText({ text });
      if (color) chrome.action.setBadgeBackgroundColor({ color });
    },
    deviceName,
    keepAlive: () => void chrome.runtime.getPlatformInfo(),
  });
  chrome.action.setBadgeText({ text: "" }); // a restarted worker has no request, so no stale dot
  chrome.runtime.onMessage.addListener((msg: Message, sender: Sender & { id?: string }, reply: (r: unknown) => void) => {
    if (sender.id !== chrome.runtime.id) return;
    bg.handle(msg, sender as Sender).then(reply, () => reply(undefined));
    return true;
  });
  // The popup holds a port while it is open: it gets told when to re-read the state.
  chrome.runtime.onConnect.addListener((port: any) => {
    if (port.name !== "popup") return;
    const off = bg.subscribe(() => port.postMessage("changed"));
    port.onDisconnect.addListener(off);
  });
  chrome.tabs.onRemoved.addListener((id: number) => (bg.tabGone(id), bg.tabClosed(id)));
  chrome.tabs.onUpdated.addListener((id: number, info: { status?: string }) => info.status === "loading" && bg.tabGone(id));
}
