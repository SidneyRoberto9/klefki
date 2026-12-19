import { test } from "node:test";
import assert from "node:assert/strict";
import { createBackground } from "../src/background.ts";
import type { Snapshot, RequestReply } from "../src/messages.ts";
import { memoryStore } from "../src/store.ts";
import {
  b64uEncode,
  deriveSessionKey,
  exportPublic,
  generateKeyPair,
  importPublic,
  open,
  parsePairUri,
  requestChannel,
  seal,
  v2Keys,
  v2Secrets,
} from "../src/protocol.ts";

const RELAY = "https://relay.test";
const ACCENT = "#A970FF";
const OK = "#5FC98A";

const until = async (cond: () => boolean, what = "condition") => {
  for (let i = 0; i < 400; i++) {
    if (cond()) return;
    await new Promise((r) => setTimeout(r, 5));
  }
  assert.fail(`timed out waiting for ${what}`);
};

const makeClock = () => {
  let t = 1_700_000_000_000;
  let n = 0;
  const timers = new Map<number, { at: number; fn: () => void }>();
  return {
    now: () => t,
    setTimeout: (fn: () => void, ms: number) => {
      timers.set(++n, { at: t + ms, fn });
      return n;
    },
    clearTimeout: (id: unknown) => void timers.delete(id as number),
    advance(ms: number) {
      const end = t + ms;
      for (;;) {
        const due = [...timers.entries()].filter(([, x]) => x.at <= end).sort((a, b) => a[1].at - b[1].at)[0];
        if (!due) break;
        timers.delete(due[0]);
        t = Math.max(t, due[1].at);
        due[1].fn();
      }
      t = end;
    },
  };
};

const makeRelay = () => {
  const slots = new Map<string, string>();
  const waiters = new Map<string, Set<(blob: string) => void>>();
  const log: { method: string; channel: string; slot: string; wait: string | null }[] = [];
  const r = {
    down: false,
    hangPut: false,
    failDelete: false,
    hangDelete: false,
    slots,
    log,
    put(channel: string, slot: string, blob: string) {
      const key = `${channel}/${slot}`;
      slots.set(key, blob);
      for (const w of waiters.get(key) ?? []) w(blob);
      waiters.delete(key);
    },
    count: (method: string, slot: string) => log.filter((l) => l.method === method && l.slot === slot).length,
    fetch: async (url: string | URL, init: RequestInit = {}): Promise<Response> => {
      if (r.down) throw new TypeError("fetch failed");
      const u = new URL(url);
      const m = u.pathname.match(/^\/v1\/c\/([^/]+)\/(pair|req|res)$/);
      assert.ok(m, `unexpected url ${url}`);
      const [, channel, slot] = m;
      const method = init.method ?? "GET";
      const key = `${channel}/${slot}`;
      log.push({ method, channel, slot, wait: u.searchParams.get("wait") });
      if (method === "PUT") {
        if (r.hangPut) return new Promise<Response>((_, fail) => init.signal?.addEventListener("abort", () => fail(new DOMException("aborted", "AbortError"))));
        r.put(channel, slot, JSON.parse(String(init.body)).blob);
        return new Response(null, { status: 204 });
      }
      if (method === "DELETE") {
        if (r.failDelete) return new Response(null, { status: 500 });
        if (r.hangDelete) return new Promise<Response>((_, fail) => init.signal?.addEventListener("abort", () => fail(new DOMException("aborted", "AbortError"))));
        slots.delete(key);
        return new Response(null, { status: 204 });
      }
      const blob = slots.get(key);
      if (blob) return Response.json({ blob });
      if (u.searchParams.get("wait") === "0") return new Response(null, { status: 204 });
      return new Promise<Response>((ok, fail) => {
        const w = (b: string) => ok(Response.json({ blob: b }));
        const set = waiters.get(key) ?? new Set();
        set.add(w);
        waiters.set(key, set);
        init.signal?.addEventListener("abort", () => {
          set.delete(w);
          fail(new DOMException("aborted", "AbortError"));
        });
      });
    },
  };
  return r;
};

const makeBg = (env: { clock: ReturnType<typeof makeClock>; relay: ReturnType<typeof makeRelay>; store: ReturnType<typeof memoryStore>; urls: Map<number, string | undefined>; sent: { tabId: number; msg: any }[]; sentOpts: unknown[]; armed: { tabId: number; nonce: string }[]; badges: [string, string | undefined][]; fillReply: { filled: boolean }; probed: number[]; probeReply: { found: boolean } | null; gateCancelled?: Promise<void>; pokes?: number }) =>
  createBackground({
    store: env.store,
    fetch: env.relay.fetch as typeof fetch,
    now: env.clock.now,
    setTimeout: env.clock.setTimeout,
    clearTimeout: env.clock.clearTimeout,
    tabs: {
      get: async (id) => {
        if (!env.urls.has(id)) throw new Error("no tab");
        return { url: env.urls.get(id) };
      },
      sendMessage: async (tabId, msg, opts) => {
        if (msg.type === "probe") {
          env.probed.push(tabId);
          if (!env.probeReply) throw new Error("no content script");
          return env.probeReply;
        }
        if (msg.type === "arm") {
          env.armed.push({ tabId, nonce: msg.nonce });
          return undefined;
        }
        if (msg.type === "cancelled" && env.gateCancelled) await env.gateCancelled;
        env.sent.push({ tabId, msg });
        env.sentOpts.push(opts);
        return msg.type === "fill" ? env.fillReply : undefined;
      },
    },
    badge: (text, color) => void env.badges.push([text, color]),
    deviceName: () => "Chrome · Linux",
    defaultRelay: RELAY,
    keepAlive: () => void (env.pokes = (env.pokes ?? 0) + 1),
  });

const setup = () => {
  const env = {
    clock: makeClock(),
    relay: makeRelay(),
    store: memoryStore(),
    urls: new Map<number, string | undefined>(),
    sent: [] as { tabId: number; msg: any }[],
    sentOpts: [] as unknown[],
    armed: [] as { tabId: number; nonce: string }[],
    badges: [] as [string, string | undefined][],
    fillReply: { filled: true } as { filled: boolean },
    probed: [] as number[],
    probeReply: null as { found: boolean } | null,
    gateCancelled: undefined as Promise<void> | undefined,
    pokes: 0,
    changes: 0,
  };
  return Object.assign(env, { bg: makeBg(env) });
};
type Env = ReturnType<typeof setup>;

const state = (e: Env, tabId?: number) => e.bg.handle({ type: "state", tabId }) as Promise<Snapshot>;

// Plays the phone: scans the pair URI and uploads a pairing blob. Returns the shared session key.
const phonePairs = async (e: Env, opts: { device?: string; m?: unknown; plain?: unknown; forgedChannel?: boolean } = {}) => {
  const snap = await state(e);
  const p = parsePairUri(snap.pairUri!);
  const kp = await generateKeyPair();
  const key = await deriveSessionKey(kp.privateKey, await importPublic(p.pub), p.channel);
  const m = opts.m ?? (await seal(key, p.channel, "pair", opts.plain ?? { t: "pair", n: opts.device ?? "Pixel 8" }));
  const json = JSON.stringify({ v: 1, k: await exportPublic(kp.publicKey), m });
  e.relay.put(p.channel, "pair", b64uEncode(new TextEncoder().encode(json)));
  return { key, channel: p.channel };
};

const pair = async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairs(e);
  await waitState(e, "confirm");
  await e.bg.handle({ type: "pair:confirm" });
  let s: Snapshot | undefined;
  for (let i = 0; i < 400 && s?.state !== "idle"; i++) {
    s = await state(e);
    await new Promise((r) => setTimeout(r, 5));
  }
  assert.equal(s?.state, "idle");
  return { e, phone };
};

type Phone = Awaited<ReturnType<typeof pair>>["phone"];

const request = async (e: Env, tabId: number, origin: string) => {
  e.urls.set(tabId, `${origin}/two-factor`);
  const reply = (await e.bg.handle({ type: "request", tabId, origin })) as RequestReply;
  assert.equal(reply.ok, true);
  return reply.ok ? reply.id : "";
};

const readReq = async (e: Env, phone: Phone) => {
  const key = `${phone.channel}/req`;
  await until(() => e.relay.slots.has(key), "req blob");
  return open<{ t: string; id: string; o: string; ts: number }>(phone.key, phone.channel, "req", e.relay.slots.get(key)!);
};

const phoneAnswers = async (e: Env, phone: Phone, body: Record<string, unknown>) =>
  e.relay.put(phone.channel, "res", await seal(phone.key, phone.channel, "res", { ...body, ts: e.clock.now() }));

const waitState = async (e: Env, want: Snapshot["state"], tabId?: number) => {
  let last = "";
  for (let i = 0; i < 400; i++) {
    last = (await state(e, tabId)).state;
    if (last === want) return;
    await new Promise((r) => setTimeout(r, 5));
  }
  assert.fail(`state is ${last}, wanted ${want}`);
};

// ---------- pairing ----------

test("pair:start makes a 22-char channel and long-polls the pair slot", async () => {
  const e = setup();
  const snap = (await e.bg.handle({ type: "pair:start" })) as Snapshot;
  assert.equal(snap.state, "pairing");
  const p = parsePairUri(snap.pairUri!);
  assert.equal(p.channel.length, 22);
  assert.equal(p.relay, RELAY);
  assert.equal(p.name, "Chrome · Linux");
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  assert.deepEqual(e.relay.log[0], { method: "GET", channel: p.channel, slot: "pair", wait: "20" });
  assert.equal(snap.pairExpiresAt, e.clock.now() + 2 * 60_000);
});

test("a valid pairing blob stores the session, deletes the slot and goes idle with the device name", async () => {
  const { e } = await pair();
  const s = await state(e);
  assert.equal(s.device, "Pixel 8");
  assert.equal(s.pairUri, null);
  await until(() => e.relay.count("DELETE", "pair") === 1, "delete pair");
  assert.ok(await e.store.get("session"));
  assert.equal(await e.store.get("pending"), undefined);
});

test("a blob whose m does not open keeps the extension in pairing and does not touch the slot", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  await phonePairs(e, { m: "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA" });
  await new Promise((r) => setTimeout(r, 50));
  e.clock.advance(1000); // backs off instead of hammering the relay with the same bad blob
  await until(() => e.relay.count("GET", "pair") > 1, "second poll after the bad blob");
  assert.equal((await state(e)).state, "pairing");
  assert.equal(await e.store.get("session"), undefined);
  assert.equal(e.relay.count("DELETE", "pair"), 0);
});

for (const [what, plain] of [
  ["a wrong type", { t: "req", n: "Pixel 8" }],
  ["no device name", { t: "pair" }],
  ["a non-string device name", { t: "pair", n: 8 }],
]) {
  test(`a blob that opens but has ${what} is ignored`, async () => {
    const e = setup();
    await e.bg.handle({ type: "pair:start" });
    await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
    await phonePairs(e, { plain });
    await new Promise((r) => setTimeout(r, 50));
    e.clock.advance(1000);
    await until(() => e.relay.count("GET", "pair") > 1, "second poll");
    assert.equal((await state(e)).state, "pairing");
  });
}

test("the QR is replaced after 2 minutes while the popup is open, and dropped when it is not", async () => {
  const open1 = setup();
  const unsub = open1.bg.subscribe(() => {});
  const first = (await open1.bg.handle({ type: "pair:start" })) as Snapshot;
  await until(() => open1.relay.count("GET", "pair") > 0, "poll");
  open1.clock.advance(2 * 60_000);
  await until(() => open1.relay.log.filter((l) => l.slot === "pair").some((l) => l.channel !== parsePairUri(first.pairUri!).channel), "new channel polled");
  const second = await state(open1);
  assert.equal(second.state, "pairing");
  assert.notEqual(parsePairUri(second.pairUri!).channel, parsePairUri(first.pairUri!).channel);
  assert.notEqual(parsePairUri(second.pairUri!).pub, parsePairUri(first.pairUri!).pub);
  unsub();

  const closed = setup();
  await closed.bg.handle({ type: "pair:start" });
  closed.clock.advance(2 * 60_000);
  await waitState(closed, "unpaired");
});

// ---------- requests ----------

test("request while unpaired is refused", async () => {
  const e = setup();
  e.urls.set(1, "https://github.com/x");
  const r = (await e.bg.handle({ type: "request", tabId: 1, origin: "https://github.com" })) as RequestReply;
  assert.deepEqual(r, { ok: false, error: "unpaired" });
});

test("request with the relay down shows offline, and retry re-sends the same request", async () => {
  const { e, phone } = await pair();
  e.relay.down = true;
  e.urls.set(1, "https://github.com/x");
  await e.bg.handle({ type: "request", tabId: 1, origin: "https://github.com" });
  await waitState(e, "offline");
  e.relay.down = false;
  e.clock.advance(10_000);
  await e.bg.handle({ type: "retry" });
  const req = await readReq(e, phone);
  assert.equal(req.o, "https://github.com");
  await waitState(e, "waiting");
  assert.equal((await state(e)).deadline, req.ts + 60_000);
});

test("request puts a sealed req on the relay and shows waiting with the accent badge", async () => {
  const { e, phone } = await pair();
  const id = await request(e, 1, "https://github.com");
  const req = await readReq(e, phone);
  assert.equal(req.t, "req");
  assert.equal(req.id, id);
  assert.equal(req.o, "https://github.com");
  assert.equal(req.ts, e.clock.now());
  const s = await state(e);
  assert.equal(s.state, "waiting");
  assert.equal(s.site, "github.com");
  assert.equal(s.deadline, e.clock.now() + 60_000);
  assert.deepEqual(e.badges.at(-1), [" ", ACCENT]);
  await until(() => e.relay.count("GET", "res") > 0, "res long-poll");
});

test("reject nomatch shows nomatch and deletes the res slot", async () => {
  const { e, phone } = await pair();
  const id = await request(e, 1, "https://github-login.co");
  await readReq(e, phone);
  await phoneAnswers(e, phone, { t: "reject", id, r: "nomatch" });
  await waitState(e, "nomatch");
  assert.equal((await state(e)).site, "github-login.co");
  await until(() => e.relay.count("DELETE", "res") === 2, "delete res"); // one clears the slot before the request, one consumes the answer
  assert.equal(e.sent.length, 0);
  assert.equal(e.badges.at(-1)?.[0], "");
});

test("reject expired shows expired, reject ignored goes back to idle", async () => {
  const { e, phone } = await pair();
  let id = await request(e, 1, "https://github.com");
  await readReq(e, phone);
  await phoneAnswers(e, phone, { t: "reject", id, r: "expired" });
  await waitState(e, "expired");
  await e.bg.handle({ type: "request:cancel" });
  e.relay.slots.delete(`${phone.channel}/req`);
  id = await request(e, 1, "https://github.com");
  await readReq(e, phone);
  await phoneAnswers(e, phone, { t: "reject", id, r: "ignored" });
  await waitState(e, "idle");
  assert.deepEqual(e.sent, [{ tabId: 1, msg: { type: "cancelled" } }]);
});

test("60 s without an answer shows expired and stops polling", async () => {
  const { e, phone } = await pair();
  await request(e, 1, "https://github.com");
  await readReq(e, phone);
  await until(() => e.relay.count("GET", "res") > 0, "res long-poll");
  e.clock.advance(60_000);
  await waitState(e, "expired");
  assert.equal(e.badges.at(-1)?.[0], "");
  assert.equal(e.sent.length, 0);
});

test("a code is filled only through the tab on the same origin and shows filled with the ok badge", async () => {
  const { e, phone } = await pair();
  const id = await request(e, 7, "https://github.com");
  await readReq(e, phone);
  await phoneAnswers(e, phone, { t: "code", id, c: "482913" });
  await waitState(e, "filled");
  assert.deepEqual(e.sent, [{ tabId: 7, msg: { type: "fill", code: "482913", origin: "https://github.com", nonce: e.armed[0].nonce } }]);
  assert.deepEqual(e.sentOpts, [{ frameId: 0 }]); // top frame only
  assert.deepEqual(e.badges.at(-1), [" ", OK]);
  await until(() => e.relay.count("DELETE", "res") === 2, "delete res"); // one clears the slot before the request, one consumes the answer
  // the filled state fades back to idle
  e.clock.advance(60_000);
  await waitState(e, "idle");
  assert.equal(e.badges.at(-1)?.[0], "");
});

test("if the content script could not fill, the popup says notfilled", async () => {
  const { e, phone } = await pair();
  e.fillReply = { filled: false };
  const id = await request(e, 7, "https://github.com");
  await readReq(e, phone);
  await phoneAnswers(e, phone, { t: "code", id, c: "482913" });
  await waitState(e, "notfilled");
  assert.equal((await state(e)).moved, false);
});

test("tab left the origin before the code arrived: notfilled and no fill message", async () => {
  const { e, phone } = await pair();
  const id = await request(e, 7, "https://github.com");
  await readReq(e, phone);
  e.urls.set(7, "https://github-login.co/two-factor");
  await phoneAnswers(e, phone, { t: "code", id, c: "482913" });
  await waitState(e, "notfilled");
  assert.equal((await state(e)).site, "github.com");
  assert.equal((await state(e)).moved, true);
  assert.equal(e.sent.filter((s) => s.msg.type === "fill").length, 0);
});

test("a closed tab also means notfilled", async () => {
  const { e, phone } = await pair();
  const id = await request(e, 7, "https://github.com");
  await readReq(e, phone);
  e.urls.delete(7);
  await phoneAnswers(e, phone, { t: "code", id, c: "482913" });
  await waitState(e, "notfilled");
  assert.equal(e.sent.length, 0);
});

test("a second request cancels the first: only the newest counts", async () => {
  const { e, phone } = await pair();
  const first = await request(e, 1, "https://github.com");
  await readReq(e, phone);
  await until(() => e.relay.count("GET", "res") > 0, "first res poll");
  const second = await request(e, 2, "https://gitlab.com");
  assert.notEqual(first, second);
  assert.deepEqual(e.sent, [{ tabId: 1, msg: { type: "cancelled" } }]);
  for (let i = 0; i < 400 && (await readReq(e, phone)).id !== second; i++) await new Promise((r) => setTimeout(r, 5));
  // a late answer for the first request is ignored
  await phoneAnswers(e, phone, { t: "code", id: first, c: "111111" });
  await new Promise((r) => setTimeout(r, 50));
  assert.equal((await state(e)).state, "waiting");
  assert.equal((await state(e)).site, "gitlab.com");
  assert.equal(e.sent.filter((s) => s.msg.type === "fill").length, 0);
  // the answer for the second one fills tab 2 only
  await phoneAnswers(e, phone, { t: "code", id: second, c: "222222" });
  e.clock.advance(1000); // end of the back-off after the stale blob
  await waitState(e, "filled");
  assert.deepEqual(e.sent.at(-1), { tabId: 2, msg: { type: "fill", code: "222222", origin: "https://gitlab.com", nonce: e.armed.at(-1)!.nonce } });
});

test("a response with a foreign id is ignored and the request keeps waiting", async () => {
  const { e, phone } = await pair();
  const id = await request(e, 1, "https://github.com");
  await readReq(e, phone);
  await phoneAnswers(e, phone, { t: "code", id: "00000000-0000-4000-8000-000000000000", c: "999999" });
  await new Promise((r) => setTimeout(r, 50));
  assert.equal((await state(e)).state, "waiting");
  assert.equal(e.sent.length, 0);
  assert.equal(e.relay.count("DELETE", "res"), 1, "only the clearing before the request");
  await phoneAnswers(e, phone, { t: "code", id, c: "482913" });
  e.clock.advance(1000); // end of the back-off
  await waitState(e, "filled");
});

test("request refuses an origin that is not the tab's origin", async () => {
  const { e } = await pair();
  e.urls.set(1, "https://evil.example/x");
  const r = (await e.bg.handle({ type: "request", tabId: 1, origin: "https://github.com" })) as RequestReply;
  assert.deepEqual(r, { ok: false, error: "origin" });
  assert.equal((await state(e)).state, "idle");
});

test("request:cancel returns to idle and aborts the poll", async () => {
  const { e, phone } = await pair();
  await request(e, 1, "https://github.com");
  await readReq(e, phone);
  await e.bg.handle({ type: "request:cancel" });
  await waitState(e, "idle");
  assert.equal(e.badges.at(-1)?.[0], "");
});

// ---------- field detection, unpair, options ----------

test("a tab without an OTP field shows nofield while idle", async () => {
  const { e } = await pair();
  e.urls.set(3, "https://github.com/settings");
  await e.bg.handle({ type: "field", found: false }, { tab: { id: 3 }, url: "https://github.com/settings" });
  const s = await state(e, 3);
  assert.equal(s.state, "nofield");
  assert.equal(s.site, "github.com");
  assert.equal((await state(e, 4)).state, "idle");
  await e.bg.handle({ type: "field", found: true }, { tab: { id: 3 }, url: "https://github.com/settings" });
  assert.equal((await state(e, 3)).state, "idle");
});

test("unpair forgets the session", async () => {
  const { e } = await pair();
  await e.bg.handle({ type: "unpair" });
  assert.equal((await state(e)).state, "unpaired");
  assert.equal(await e.store.get("session"), undefined);
});

test("relay:set accepts https and http://localhost, rejects the rest", async () => {
  const e = setup();
  assert.deepEqual(await e.bg.handle({ type: "relay:set", url: "https://r.example/" }), { ok: true, relay: "https://r.example" });
  assert.deepEqual(await e.bg.handle({ type: "relay:set", url: "http://localhost:18080" }), { ok: true, relay: "http://localhost:18080" });
  for (const bad of ["http://r.example", "ftp://x", "nope", "https://u:p@r.example", "https://r.example/?a=1"]) {
    assert.equal(((await e.bg.handle({ type: "relay:set", url: bad })) as { ok: boolean }).ok, false, bad);
  }
  assert.equal((await state(e)).relay, "http://localhost:18080");
});

// ---------- fail closed, sender policy, hanging relay ----------

test("a tab whose url is not readable fails closed: request refused, and no fill when the code arrives", async () => {
  const { e, phone } = await pair();
  e.urls.set(1, undefined); // tabs.get returns {} (no host access)
  const r = (await e.bg.handle({ type: "request", tabId: 1, origin: "https://github.com" })) as RequestReply;
  assert.deepEqual(r, { ok: false, error: "origin" });
  const id = await request(e, 7, "https://github.com");
  await readReq(e, phone);
  e.urls.set(7, undefined);
  await phoneAnswers(e, phone, { t: "code", id, c: "482913" });
  await waitState(e, "notfilled");
  assert.equal(e.sent.filter((s) => s.msg.type === "fill").length, 0);
});

const content = (tabId: number, url: string) => ({ tab: { id: tabId }, url, id: "ext" });

test("a content script is taken at its sender: tab and origin come from the sender, not the payload", async () => {
  const { e, phone } = await pair();
  e.urls.set(5, "https://github.com/two-factor");
  e.urls.set(9, "https://evil.example/");
  const r = (await e.bg.handle(
    { type: "request", tabId: 9, origin: "https://evil.example" },
    content(5, "https://github.com/two-factor"),
  )) as RequestReply;
  assert.equal(r.ok, true);
  assert.equal((await readReq(e, phone)).o, "https://github.com");
  const s = await state(e);
  assert.equal(s.tabId, 5);
  assert.equal(s.site, "github.com");
});

test("a content script cannot use privileged messages", async () => {
  const { e } = await pair();
  e.urls.set(5, "https://github.com/x");
  for (const msg of [
    { type: "unpair" },
    { type: "relay:set", url: "https://evil.example" },
    { type: "pair:start" },
    { type: "retry" },
    { type: "state" },
  ] as const) {
    assert.deepEqual(await e.bg.handle(msg, content(5, "https://github.com/x")), { ok: false, error: "forbidden" }, msg.type);
  }
  const s = await state(e);
  assert.equal(s.state, "idle");
  assert.equal(s.relay, RELAY);
});

test("a content script can cancel only its own tab's request; an extension page opened in a tab is still privileged", async () => {
  const { e, phone } = await pair();
  e.urls.set(5, "https://github.com/x");
  await e.bg.handle({ type: "request", origin: "https://github.com" }, content(5, "https://github.com/x"));
  await readReq(e, phone);
  assert.deepEqual(await e.bg.handle({ type: "request:cancel" }, content(6, "https://other.example/")), { ok: false, error: "forbidden" });
  assert.equal((await state(e)).state, "waiting");
  await e.bg.handle({ type: "request:cancel" }, content(5, "https://github.com/x"));
  assert.equal((await state(e)).state, "idle");
  const page = { tab: { id: 8 }, url: "chrome-extension://abc/popup/popup.html", id: "ext" };
  assert.equal(((await e.bg.handle({ type: "state" }, page)) as Snapshot).state, "idle");
});

test("a relay that hangs on the PUT still ends in expired after 60 s", async () => {
  const { e } = await pair();
  e.relay.hangPut = true;
  await request(e, 1, "https://github.com");
  await until(() => e.relay.count("PUT", "req") > 0, "PUT issued");
  assert.equal((await state(e)).state, "waiting");
  e.clock.advance(60_000);
  await waitState(e, "expired");
});

// ---------- MV3 lifecycle (EXT-001, EXT-002, SEC-007, PERF-003) ----------

const settle = (ms = 10) => new Promise((r) => setTimeout(r, ms));

test("no fetch outlives 28 s: long-polls wait 20 s with a 27 s timeout", async () => {
  const timeouts: number[] = [];
  const real = AbortSignal.timeout;
  AbortSignal.timeout = (ms: number) => (timeouts.push(ms), real.call(AbortSignal, ms));
  try {
    const { e, phone } = await pair();
    await request(e, 1, "https://github.com");
    await readReq(e, phone);
    await until(() => e.relay.count("GET", "res") > 0, "res long-poll");
    assert.ok(e.relay.log.filter((l) => l.method === "GET").every((l) => l.wait === "20"));
    assert.equal(Math.max(...timeouts), 27_000);
  } finally {
    AbortSignal.timeout = real;
  }
});

test("a request from another tab or origin while one is waiting gets busy; the first keeps waiting with one PUT", async () => {
  const { e, phone } = await pair();
  e.urls.set(1, "https://github.com/x");
  e.urls.set(2, "https://gitlab.com/x");
  const a = (await e.bg.handle({ type: "request", origin: "https://github.com" }, content(1, "https://github.com/x"))) as RequestReply;
  assert.equal(a.ok, true);
  await readReq(e, phone);
  const b = await e.bg.handle({ type: "request", origin: "https://gitlab.com" }, content(2, "https://gitlab.com/x"));
  assert.deepEqual(b, { ok: false, error: "busy" });
  const s = await state(e);
  assert.equal(s.state, "waiting");
  assert.equal(s.tabId, 1);
  assert.equal(e.relay.count("PUT", "req"), 1);
  // the same tab asking again, or the popup choosing another tab, still replaces the request
  assert.equal(((await e.bg.handle({ type: "request", origin: "https://github.com" }, content(1, "https://github.com/x"))) as RequestReply).ok, true);
  assert.equal(((await e.bg.handle({ type: "request", tabId: 2, origin: "https://gitlab.com" })) as RequestReply).ok, true);
  assert.equal((await state(e)).tabId, 2);
});

test("a request from another tab is accepted once the first one has finished", async () => {
  const { e, phone } = await pair();
  e.urls.set(1, "https://github.com/x");
  e.urls.set(2, "https://gitlab.com/x");
  await e.bg.handle({ type: "request", origin: "https://github.com" }, content(1, "https://github.com/x"));
  await readReq(e, phone);
  e.clock.advance(60_000);
  await waitState(e, "expired");
  const b = (await e.bg.handle({ type: "request", origin: "https://gitlab.com" }, content(2, "https://gitlab.com/x"))) as RequestReply;
  assert.equal(b.ok, true);
});

test("a pair slot that cannot be emptied within the phone's 10 s window is not accepted late: a new QR replaces it", async () => {
  const e = setup();
  e.bg.subscribe(() => {}); // a popup is open
  const first = parsePairUri(((await e.bg.handle({ type: "pair:start" })) as Snapshot).pairUri!);
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  e.relay.hangDelete = true;
  await phonePairs(e);
  await until(() => e.relay.count("DELETE", "pair") === 1, "first delete");
  for (let i = 0; i < 12; i++) (e.clock.advance(1000), await settle());
  assert.ok(e.relay.count("DELETE", "pair") <= 3);
  assert.equal(await e.store.get("session"), undefined);
  const now = await state(e);
  assert.equal(now.state, "pairing");
  assert.notEqual(parsePairUri(now.pairUri!).channel, first.channel, "the QR that was burned is not reused");
  e.relay.hangDelete = false;
  e.relay.slots.delete(`${first.channel}/pair`);
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(await e.store.get("session"), undefined, "the old blob is not looked at again");
});

test("a DELETE of the pair slot that fails fast is retried within the window, and then the QR is replaced", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  e.relay.failDelete = true;
  await phonePairs(e);
  await until(() => e.relay.count("DELETE", "pair") === 1, "first delete");
  for (let i = 0; i < 2; i++) (e.clock.advance(1000), await settle());
  assert.equal(e.relay.count("DELETE", "pair"), 3, "three tries, one second apart");
  assert.equal(await e.store.get("session"), undefined);
  await waitState(e, "unpaired"); // no popup open: the burned QR is dropped
});

test("a request survives a service worker restart: the new worker resumes it without a second PUT", async () => {
  const { e, phone } = await pair();
  const id = await request(e, 7, "https://github.com");
  await readReq(e, phone);
  await until(() => e.relay.count("GET", "res") > 0, "res long-poll");
  const first = e.armed.length;
  const reborn = makeBg(e); // memory gone, store and relay survive
  const s = (await reborn.handle({ type: "state" })) as Snapshot;
  assert.equal(s.state, "waiting");
  assert.equal(s.tabId, 7);
  assert.equal(e.relay.count("PUT", "req"), 1);
  assert.equal(e.armed.length, first, "the tab still holds its nonce");
  await phoneAnswers(e, phone, { t: "code", id, c: "482913" });
  await until(() => e.sent.some((m) => m.msg.type === "fill"), "fill by the resumed worker");
  assert.equal(e.sent.at(-1)!.msg.nonce, e.armed[0].nonce);
});

test("a stored request past its 60 s, a settled one and an unpaired one are not resumed", async () => {
  const { e, phone } = await pair();
  await request(e, 7, "https://github.com");
  await readReq(e, phone);
  e.clock.advance(61_000);
  await waitState(e, "expired");
  assert.equal(await e.store.get("request"), undefined, "settled: nothing to resume");
  await e.store.set("request", { id: "x", tabId: 7, origin: "https://github.com", ts: e.clock.now() - 61_000, nonce: "n" });
  assert.equal(((await makeBg(e).handle({ type: "state" })) as Snapshot).state, "idle");
  await e.store.set("request", { id: "y", tabId: 7, origin: "https://github.com", ts: e.clock.now(), nonce: "n" });
  await e.bg.handle({ type: "unpair" });
  assert.equal(await e.store.get("request"), undefined);
  assert.equal(((await makeBg(e).handle({ type: "state" })) as Snapshot).state, "unpaired");
});

test("fill carries the nonce the tab was armed with, new for each request", async () => {
  const { e, phone } = await pair();
  const first = await request(e, 7, "https://github.com");
  await readReq(e, phone);
  assert.equal(e.armed.length, 1);
  assert.equal(e.armed[0].tabId, 7);
  assert.ok(e.armed[0].nonce.length >= 16);
  await phoneAnswers(e, phone, { t: "code", id: first, c: "482913" });
  await waitState(e, "filled");
  assert.equal(e.sent.at(-1)!.msg.nonce, e.armed[0].nonce);
  await e.bg.handle({ type: "request:cancel" });
  e.relay.slots.delete(`${phone.channel}/req`);
  await request(e, 7, "https://github.com");
  assert.notEqual(e.armed[1].nonce, e.armed[0].nonce);
});

test("a foreign blob that stays in the res slot is looked at no more than 8 times in 60 s", async () => {
  const { e, phone } = await pair();
  await request(e, 1, "https://github.com");
  await readReq(e, phone);
  await phoneAnswers(e, phone, { t: "code", id: "00000000-0000-4000-8000-000000000000", c: "999999" });
  for (let i = 0; i < 59; i++) (e.clock.advance(1000), await settle(4));
  const gets = e.relay.count("GET", "res");
  assert.ok(gets >= 5 && gets <= 8, `${gets} GETs`);
  assert.equal((await state(e)).state, "waiting");
});

test("a stale answer left in the res slot is cleared before the request goes out, so the real answer is delivered at once", async () => {
  const { e, phone } = await pair();
  await phoneAnswers(e, phone, { t: "code", id: "00000000-0000-4000-8000-000000000000", c: "999999" });
  const id = await request(e, 1, "https://github.com");
  await readReq(e, phone);
  assert.equal(e.relay.slots.has(`${phone.channel}/res`), false);
  await phoneAnswers(e, phone, { t: "code", id, c: "482913" });
  await waitState(e, "filled"); // no clock advance: nothing is waiting in a back-off
});

test("the in-flight record is stored before the PUT and removed when the PUT fails", async () => {
  const { e } = await pair();
  e.relay.hangPut = true;
  e.urls.set(1, "https://github.com/x");
  const r = (await e.bg.handle({ type: "request", tabId: 1, origin: "https://github.com" })) as RequestReply;
  assert.equal(r.ok, true);
  await until(() => e.relay.count("PUT", "req") === 1, "PUT started");
  assert.equal((await e.store.get("request"))?.id, r.ok ? r.id : "");
  await e.bg.handle({ type: "request:cancel" }); // frees the hung PUT
  const down = await pair();
  down.e.relay.down = true;
  down.e.urls.set(1, "https://github.com/x");
  await down.e.bg.handle({ type: "request", tabId: 1, origin: "https://github.com" });
  await waitState(down.e, "offline");
  assert.equal(await down.e.store.get("request"), undefined, "a PUT that failed leaves no record to resume");
});

test("the cancelled for the old request of a tab reaches it before the arm of the new one", async () => {
  const { e, phone } = await pair();
  await request(e, 1, "https://github.com");
  await readReq(e, phone);
  let release!: () => void;
  e.gateCancelled = new Promise<void>((r) => (release = r));
  const armed = e.armed.length;
  e.urls.set(1, "https://github.com/other");
  await e.bg.handle({ type: "request", tabId: 1, origin: "https://github.com" });
  await settle(30);
  assert.equal(e.armed.length, armed, "arm waits for the cancelled to be delivered");
  release();
  await until(() => e.armed.length === armed + 1, "arm after cancelled");
  assert.equal(e.sent.at(-1)!.msg.type, "cancelled");
});

// ---------- fix round ----------

test("the same tab asking from a new origin replaces its own request instead of getting busy", async () => {
  const { e, phone } = await pair();
  e.urls.set(1, "https://sso.example/x");
  await e.bg.handle({ type: "request", origin: "https://sso.example" }, content(1, "https://sso.example/x"));
  await readReq(e, phone);
  e.urls.set(1, "https://github.com/two-factor"); // redirected
  const r = (await e.bg.handle({ type: "request", origin: "https://github.com" }, content(1, "https://github.com/two-factor"))) as RequestReply;
  assert.equal(r.ok, true);
  assert.equal((await state(e)).site, "github.com");
});

test("a request whose tab has left its origin or been closed no longer blocks other tabs", async () => {
  const { e, phone } = await pair();
  e.urls.set(1, "https://github.com/x");
  e.urls.set(2, "https://gitlab.com/x");
  await e.bg.handle({ type: "request", origin: "https://github.com" }, content(1, "https://github.com/x"));
  await readReq(e, phone);
  e.urls.set(1, "https://elsewhere.example/");
  const moved = (await e.bg.handle({ type: "request", origin: "https://gitlab.com" }, content(2, "https://gitlab.com/x"))) as RequestReply;
  assert.equal(moved.ok, true);
  e.urls.set(3, "https://bitbucket.org/x");
  const busy = await e.bg.handle({ type: "request", origin: "https://bitbucket.org" }, content(3, "https://bitbucket.org/x"));
  assert.deepEqual(busy, { error: "busy", ok: false }, "tab 2 is alive on its origin");
  e.urls.delete(2);
  const closed = (await e.bg.handle({ type: "request", origin: "https://bitbucket.org" }, content(3, "https://bitbucket.org/x"))) as RequestReply;
  assert.equal(closed.ok, true);
});

test("closing the tab that owns the open request cancels it", async () => {
  const { e, phone } = await pair();
  await request(e, 1, "https://github.com");
  await readReq(e, phone);
  e.bg.tabClosed(2);
  assert.equal((await state(e)).state, "waiting");
  e.bg.tabClosed(1);
  assert.equal((await state(e)).state, "idle");
  assert.equal(e.badges.at(-1)?.[0], "");
});

test("a popup opened after the worker restarted asks the tab whether it has a field", async () => {
  const { e } = await pair();
  e.urls.set(3, "https://github.com/settings");
  e.probeReply = { found: false };
  assert.equal((await state(e, 3)).state, "nofield");
  assert.deepEqual(e.probed, [3]);
  await state(e, 3);
  assert.deepEqual(e.probed, [3], "answered once, remembered");
  e.urls.set(4, "https://github.com/login");
  e.probeReply = { found: true };
  assert.equal((await state(e, 4)).state, "idle");
  e.urls.set(5, "https://github.com/other");
  e.probeReply = null; // no content script in that tab
  assert.equal((await state(e, 5)).state, "idle");
});

// ---------- protocol v2 ----------

// Plays a v2 phone: answers the QR with a v2 blob. Returns what the phone knows.
const phonePairsV2 = async (e: Env, device = "Pixel 8") => {
  const p = parsePairUri((await state(e)).pairUri!);
  const kp = await generateKeyPair();
  const appPub = await exportPublic(kp.publicKey);
  const sec = await v2Secrets(kp.privateKey, await importPublic(p.pub), p.channel, p.pub, appPub);
  const { key, route } = await v2Keys(sec);
  const m = await seal(key, p.channel, "pair", { t: "pair", n: device }, undefined, 2);
  e.relay.put(p.channel, "pair", b64uEncode(new TextEncoder().encode(JSON.stringify({ v: 2, k: appPub, m }))));
  return { key, route, channel: p.channel, sas: sec.sas };
};
type PhoneV2 = Awaited<ReturnType<typeof phonePairsV2>>;

const phoneAcks = async (e: Env, phone: PhoneV2) =>
  e.relay.put(phone.channel, "res", await seal(phone.key, phone.channel, "res", { t: "ack" }, undefined, 2));

// The phone reads the extension's ack and deletes it (that is how the extension knows the phone stored the pairing).
const phoneTakesAck = async (e: Env, phone: PhoneV2) => {
  const key = `${phone.channel}/req`;
  await until(() => e.relay.slots.has(key), "extension ack");
  assert.deepEqual(await open(phone.key, phone.channel, "req", e.relay.slots.get(key)!, 2), { t: "ack" });
  e.relay.slots.delete(key);
  e.clock.advance(1000); // the extension looks at the slot again after a second
};

const pairV2 = async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  await e.bg.handle({ type: "pair:confirm" });
  await phoneAcks(e, phone);
  await phoneTakesAck(e, phone);
  await waitState(e, "idle");
  return { e, phone };
};

// The request the extension put on channel `i` (v2).
const readReqV2 = async (e: Env, phone: PhoneV2, i: number) => {
  const ch = await requestChannel(phone.route, i);
  await until(() => e.relay.slots.has(`${ch}/req`), `req blob on channel ${i}`);
  return { ch, msg: await open<{ t: string; id: string; o: string; ts: number }>(phone.key, ch, "req", e.relay.slots.get(`${ch}/req`)!, 2) };
};

const answerV2 = async (e: Env, phone: PhoneV2, ch: string, body: Record<string, unknown>) =>
  e.relay.put(ch, "res", await seal(phone.key, ch, "res", { ...body, ts: e.clock.now() }, undefined, 2));

test("the QR offers protocol 2 and keeps v=1 for older apps", async () => {
  const e = setup();
  const snap = (await e.bg.handle({ type: "pair:start" })) as Snapshot;
  assert.match(snap.pairUri!, /^klefki:\/\/pair\?v=1&/);
  assert.equal(parsePairUri(snap.pairUri!).max, 2);
});

test("v2: the popup shows the phone's code and nothing is stored until the phone's ack, then the extension acks back", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  const s = await state(e);
  assert.equal(s.sas, phone.sas);
  assert.equal(s.pairUri, null, "the QR is gone while the code is shown");
  assert.equal(await e.store.get("session"), undefined);
  await until(() => !e.relay.slots.has(`${phone.channel}/pair`), "pair slot emptied");
  await phoneAcks(e, phone);
  await settle(30);
  assert.equal((await state(e)).state, "confirm", "the phone's ack alone does not pair");
  assert.equal(await e.store.get("session"), undefined);
  assert.equal(e.relay.slots.has(`${phone.channel}/req`), false, "no ack from the extension before its own click");
  assert.equal((await state(e)).confirmed, false);
  await e.bg.handle({ type: "pair:confirm" });
  await until(() => e.relay.slots.has(`${phone.channel}/req`), "extension ack");
  await settle(30);
  assert.equal(await e.store.get("session"), undefined, "not stored before the phone takes the ack");
  await phoneTakesAck(e, phone);
  await waitState(e, "idle");
  assert.equal((await state(e)).device, "Pixel 8");
  assert.equal((await e.store.get("session"))?.v, 2);
});

test("v2: without the phone's ack nothing is stored and a new QR replaces the code after 60 s", async () => {
  const e = setup();
  e.bg.subscribe(() => {}); // a popup is open
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  e.clock.advance(60_000);
  await waitState(e, "pairing");
  assert.notEqual(parsePairUri((await state(e)).pairUri!).channel, phone.channel);
  await phoneAcks(e, phone); // too late
  await settle(30);
  assert.equal(await e.store.get("session"), undefined);
});

test("v2: a phone ack that does not open is ignored", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  e.relay.put(phone.channel, "res", await seal(phone.key, phone.channel, "res", { t: "ack" })); // v1 AAD
  await settle(30);
  assert.equal((await state(e)).state, "confirm");
  assert.equal(await e.store.get("session"), undefined);
});

test("a v1 phone answering the v2 QR still pairs, as v1", async () => {
  const { e } = await pair();
  assert.equal((await e.store.get("session"))?.v, undefined);
});

test("v2: each request goes on its own channel, never the pairing one; the answer comes back on it", async () => {
  const { e, phone } = await pairV2();
  const id = await request(e, 7, "https://github.com");
  const first = await readReqV2(e, phone, 0);
  assert.deepEqual({ t: first.msg.t, id: first.msg.id, o: first.msg.o }, { t: "req", id, o: "https://github.com" });
  await answerV2(e, phone, first.ch, { t: "code", id, c: "482913" });
  await waitState(e, "filled");
  const id2 = await request(e, 7, "https://github.com");
  const second = await readReqV2(e, phone, 1);
  assert.equal(second.msg.id, id2);
  assert.notEqual(second.ch, first.ch);
  const used = new Set(e.relay.log.filter((l) => l.slot === "req" || l.slot === "res").map((l) => l.channel));
  assert.equal(used.has(phone.channel), true, "only the pairing acks used the pairing channel");
  assert.deepEqual([...used].filter((c) => c !== phone.channel).sort(), [first.ch, second.ch].sort());
});

test("v2: unanswered requests use at most two channels ahead of the last answer", async () => {
  const { e, phone } = await pairV2();
  const chs: string[] = [];
  for (let i = 0; i < 4; i++) {
    await request(e, 7, "https://github.com");
    await until(() => e.relay.count("PUT", "req") === i + 2, "put"); // + the pairing ack
    chs.push(e.relay.log.filter((l) => l.method === "PUT" && l.slot === "req").at(-1)!.channel);
  }
  const c0 = await requestChannel(phone.route, 0);
  const c1 = await requestChannel(phone.route, 1);
  assert.deepEqual(chs, [c0, c1, c1, c1]);
});

test("v2: a request superseded while it reserves its channel never reaches the phone", async () => {
  const { e, phone } = await pairV2();
  e.urls.set(1, "https://github.com/x");
  e.urls.set(2, "https://gitlab.com/x");
  const set = e.store.set.bind(e.store);
  let release!: () => void;
  const held = new Promise<void>((ok) => (release = ok));
  let reserving = false;
  e.store.set = async (k, v) => {
    if (k === "session" && !reserving) {
      reserving = true;
      await held;
    }
    return set(k, v);
  };
  const base = e.relay.count("PUT", "req");
  const first = e.bg.handle({ type: "request", tabId: 1, origin: "https://github.com" });
  await until(() => reserving, "first request reserving its channel");
  const second = (await e.bg.handle({ type: "request", tabId: 2, origin: "https://gitlab.com" })) as RequestReply;
  assert.equal(second.ok, true);
  await until(() => e.relay.count("PUT", "req") === base + 1, "second request on the relay");
  release();
  assert.deepEqual(await first, { ok: false, error: "superseded" });
  await new Promise((r) => setTimeout(r, 30));
  assert.equal(e.relay.count("PUT", "req"), base + 1, "the superseded request put nothing on the relay");
  await readReqV2(e, phone, 0);
});

test("v2: the phone's revoked answer forgets the session and the popup says so until a new pairing", async () => {
  const { e, phone } = await pairV2();
  const id = await request(e, 7, "https://github.com");
  const { ch } = await readReqV2(e, phone, 0);
  await answerV2(e, phone, ch, { t: "revoked", id });
  await waitState(e, "revoked");
  assert.equal(await e.store.get("session"), undefined);
  assert.deepEqual(e.sent.at(-1), { tabId: 7, msg: { type: "cancelled" } });
  assert.equal(((await e.bg.handle({ type: "request", tabId: 7, origin: "https://github.com" })) as RequestReply).ok, false);
  await e.bg.handle({ type: "pair:start" });
  assert.equal((await state(e)).state, "pairing");
});

test("v2: unpairing tells the phone with a sealed revoked on the next request channel", async () => {
  const { e, phone } = await pairV2();
  await e.bg.handle({ type: "unpair" });
  assert.equal((await state(e)).state, "unpaired");
  const { msg } = await readReqV2(e, phone, 0);
  assert.equal(msg.t, "revoked");
  assert.equal(await e.store.get("session"), undefined);
});

test("v2: a request survives a worker restart on its own channel", async () => {
  const { e, phone } = await pairV2();
  const id = await request(e, 7, "https://github.com");
  const { ch } = await readReqV2(e, phone, 0);
  const bg2 = makeBg(e);
  assert.equal(((await bg2.handle({ type: "state" })) as Snapshot).state, "waiting");
  const puts = e.relay.count("PUT", "req");
  await answerV2(e, phone, ch, { t: "code", id, c: "482913" });
  await until(() => e.sent.some((x) => x.msg.type === "fill"), "fill");
  assert.equal(e.relay.count("PUT", "req"), puts);
});

test("v2: confirming in the popup first still waits for the phone's ack", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  await e.bg.handle({ type: "pair:confirm" });
  assert.equal((await state(e)).confirmed, true);
  await settle(30);
  assert.equal(await e.store.get("session"), undefined);
  await phoneAcks(e, phone);
  await phoneTakesAck(e, phone);
  await waitState(e, "idle");
});

test("v2: Cancelar in the popup stores nothing, sends no ack and shows a new QR", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  await phoneAcks(e, phone);
  const s = (await e.bg.handle({ type: "pair:cancel" })) as Snapshot;
  assert.equal(s.state, "pairing");
  assert.notEqual(parsePairUri(s.pairUri!).channel, phone.channel);
  await settle(30);
  assert.equal(await e.store.get("session"), undefined);
  const told = e.relay.slots.get(`${phone.channel}/req`);
  assert.ok(told, "the phone is told");
  assert.deepEqual(await open(phone.key, phone.channel, "req", told!, 2), { t: "cancel" }, "a cancel, never an ack");
});

test("a v1 pairing is flagged as having no confirmation code; a v2 one is not", async () => {
  const { e } = await pair();
  assert.equal((await state(e)).legacy, true);
  const v2 = await pairV2();
  assert.equal((await state(v2.e)).legacy, false);
});

// ---------- fix round (P1 review) ----------

test("v1: the reply is held until Parear mesmo assim, with the phone's name and no code", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  await phonePairs(e, { device: "Galaxy" });
  await waitState(e, "confirm");
  const s = await state(e);
  assert.equal(s.sas, null);
  assert.equal(s.peer, "Galaxy");
  assert.equal(s.legacy, true);
  await until(() => e.relay.count("DELETE", "pair") === 1, "the old app still sees its slot emptied");
  await settle(30);
  assert.equal(await e.store.get("session"), undefined, "nothing stored without the click");
  await e.bg.handle({ type: "pair:confirm" });
  await waitState(e, "idle");
  assert.equal((await state(e)).device, "Galaxy");
});

test("v1: Cancelar on the held reply stores nothing and shows a new QR", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  await phonePairs(e);
  await waitState(e, "confirm");
  assert.equal(((await e.bg.handle({ type: "pair:cancel" })) as Snapshot).state, "pairing");
  assert.equal(await e.store.get("session"), undefined);
});

test("v2: if the phone never takes the extension's ack, nothing is stored, the ack is withdrawn and a new QR shows", async () => {
  const e = setup();
  e.bg.subscribe(() => {}); // a popup is open
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  await e.bg.handle({ type: "pair:confirm" });
  await phoneAcks(e, phone);
  await until(() => e.relay.slots.has(`${phone.channel}/req`), "extension ack");
  for (let i = 0; i < 10; i++) (e.clock.advance(1000), await settle());
  await waitState(e, "pairing");
  assert.equal(await e.store.get("session"), undefined);
  const left = e.relay.slots.get(`${phone.channel}/req`);
  if (left) assert.deepEqual(await open(phone.key, phone.channel, "req", left, 2), { t: "cancel" }, "the unread ack is withdrawn");
});

test("v2: a cancel from the phone ends the code screen with a new QR", async () => {
  const e = setup();
  e.bg.subscribe(() => {});
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  e.relay.put(phone.channel, "res", await seal(phone.key, phone.channel, "res", { t: "cancel" }, undefined, 2));
  await waitState(e, "pairing");
  assert.notEqual(parsePairUri((await state(e)).pairUri!).channel, phone.channel);
  assert.equal(await e.store.get("session"), undefined);
});

test("v2: the code screen running out tells the phone", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  e.clock.advance(60_000);
  await until(() => e.relay.slots.has(`${phone.channel}/req`), "cancel to the phone");
  assert.deepEqual(await open(phone.key, phone.channel, "req", e.relay.slots.get(`${phone.channel}/req`)!, 2), { t: "cancel" });
});

test("the worker is kept awake while the code waits for the click", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  await phoneAcks(e, phone);
  await settle(30);
  const before = e.pokes;
  for (let i = 0; i < 2; i++) (e.clock.advance(20_000), await settle());
  assert.ok(e.pokes >= before + 2, `pokes ${before} -> ${e.pokes}`);
});

test("a worker restart while the code is on screen starts a clean new pairing, never the burned QR", async () => {
  const e = setup();
  await e.bg.handle({ type: "pair:start" });
  await until(() => e.relay.count("GET", "pair") > 0, "pair long-poll");
  const phone = await phonePairsV2(e);
  await waitState(e, "confirm");
  const bg2 = makeBg(e);
  bg2.subscribe(() => {}); // the popup reconnects
  const s = (await bg2.handle({ type: "state" })) as Snapshot;
  assert.notEqual(s.state, "confirm");
  if (s.pairUri) assert.notEqual(parsePairUri(s.pairUri).channel, phone.channel);
  assert.equal(await e.store.get("session"), undefined);
});

