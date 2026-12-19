import { test } from 'node:test'
import assert from 'node:assert/strict'
import net from 'node:net'
import { createRelay } from './server.mjs'

const CH = 'A'.repeat(22)
const CH2 = 'B'.repeat(22)

async function start(t, opts = {}) {
  const clock = { t: 1_000_000 }
  const server = createRelay({ now: () => clock.t, ...opts })
  await new Promise((r) => server.listen(0, '127.0.0.1', r))
  t.after(() => new Promise((r) => server.close(r)))
  const base = `http://127.0.0.1:${server.address().port}`
  return { server, base, clock }
}

const put = (base, ch, slot, body, headers = {}) =>
  fetch(`${base}/v1/c/${ch}/${slot}`, {
    method: 'PUT',
    body: typeof body === 'string' ? body : JSON.stringify(body),
    headers,
  })
const get = (base, ch, slot, wait = 0, init) =>
  fetch(`${base}/v1/c/${ch}/${slot}?wait=${wait}`, init)

test('PUT then GET returns the blob; DELETE then GET is 204', async (t) => {
  const { base } = await start(t)
  assert.equal((await put(base, CH, 'req', { blob: 'abc_-' })).status, 204)
  const res = await get(base, CH, 'req')
  assert.equal(res.status, 200)
  assert.deepEqual(await res.json(), { blob: 'abc_-' })
  assert.equal((await get(base, CH, 'req')).status, 200)
  assert.equal((await fetch(`${base}/v1/c/${CH}/req`, { method: 'DELETE' })).status, 204)
  assert.equal((await get(base, CH, 'req')).status, 204)
})

test('a waiting GET receives a later PUT quickly', async (t) => {
  const { base } = await start(t)
  const started = Date.now()
  const pending = get(base, CH, 'res', 2)
  setTimeout(() => put(base, CH, 'res', { blob: 'late' }), 100)
  const res = await pending
  assert.equal(res.status, 200)
  assert.deepEqual(await res.json(), { blob: 'late' })
  assert.ok(Date.now() - started < 1000)
})

test('two simultaneous waiters get the same blob', async (t) => {
  const { base } = await start(t)
  const a = get(base, CH, 'pair', 2)
  const b = get(base, CH, 'pair', 2)
  setTimeout(() => put(base, CH, 'pair', { blob: 'same' }), 100)
  const [ra, rb] = await Promise.all([a, b])
  assert.deepEqual(await ra.json(), { blob: 'same' })
  assert.deepEqual(await rb.json(), { blob: 'same' })
})

test('blob expires after the TTL', async (t) => {
  const { base, clock } = await start(t)
  await put(base, CH, 'req', { blob: 'x' })
  clock.t += 61_000
  assert.equal((await get(base, CH, 'req')).status, 204)
})

test('validation: channel, slot, body, size', async (t) => {
  const { base } = await start(t)
  assert.equal((await put(base, 'A'.repeat(21), 'req', { blob: 'x' })).status, 400)
  assert.equal((await put(base, CH, 'foo', { blob: 'x' })).status, 400)
  assert.equal((await put(base, CH, 'req', '{"blob":"a+b"}')).status, 400)
  assert.equal((await put(base, CH, 'req', 'not json')).status, 400)
  const big = JSON.stringify({ blob: 'a'.repeat(9 * 1024) })
  assert.equal((await put(base, CH, 'req', big)).status, 413)
})

test('rate limit per IP, bypassed per forwarded IP when trusted', async (t) => {
  const a = await start(t, { ratePerMin: 3 })
  for (let i = 0; i < 3; i++) assert.equal((await get(a.base, CH, 'req')).status, 204)
  assert.equal((await get(a.base, CH, 'req')).status, 429)

  const b = await start(t, { ratePerMin: 3, trustProxy: true })
  for (let i = 0; i < 6; i++) {
    const res = await get(b.base, CH, 'req', 0, { headers: { 'x-forwarded-for': `1.1.1.${i}` } })
    assert.equal(res.status, 204)
  }
})

test('behind a trusted proxy the rightmost forwarded entry is the client; the forged left side changes nothing', async (t) => {
  const { base } = await start(t, { ratePerMin: 3, trustProxy: true })
  const statuses = []
  for (let i = 0; i < 6; i++) {
    const res = await get(base, CH, 'req', 0, { headers: { 'x-forwarded-for': `10.0.0.${i}, 1.1.1.1` } })
    statuses.push(res.status)
  }
  assert.deepEqual(statuses, [204, 204, 204, 429, 429, 429])
  const other = await get(base, CH, 'req', 0, { headers: { 'x-forwarded-for': '10.0.0.0, 2.2.2.2' } })
  assert.equal(other.status, 204)
})

test('maxEntries: a second channel gets 503', async (t) => {
  const { base } = await start(t, { maxEntries: 1 })
  assert.equal((await put(base, CH, 'req', { blob: 'x' })).status, 204)
  assert.equal((await put(base, CH2, 'req', { blob: 'x' })).status, 503)
  assert.equal((await put(base, CH, 'req', { blob: 'y' })).status, 204)
})

test('OPTIONS returns CORS headers; healthz is ok', async (t) => {
  const { base } = await start(t)
  const res = await fetch(`${base}/v1/c/${CH}/req`, { method: 'OPTIONS' })
  assert.equal(res.status, 204)
  assert.equal(res.headers.get('access-control-allow-origin'), '*')
  assert.equal(res.headers.get('access-control-allow-methods'), 'GET, PUT, DELETE, OPTIONS')
  assert.equal(res.headers.get('access-control-allow-headers'), 'content-type')
  const h = await fetch(`${base}/healthz`)
  assert.equal(h.status, 200)
  assert.equal(await h.text(), 'ok')
})

test('aborting a long poll releases the listener', async (t) => {
  const { base, server } = await start(t)
  const ac = new AbortController()
  const p = get(base, CH, 'req', 25, { signal: ac.signal }).catch(() => {})
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(server.stats().listeners, 1)
  ac.abort()
  await p
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(server.stats().listeners, 0)
})

test('malformed request targets get 400 and do not crash the server', async (t) => {
  const { server } = await start(t)
  const raw = (target) =>
    new Promise((resolve) => {
      const s = net.connect(server.address().port, '127.0.0.1', () =>
        s.write(`GET ${target} HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n`),
      )
      let out = ''
      s.on('data', (d) => (out += d))
      s.on('close', () => resolve(out))
    })
  assert.match(await raw('//'), /^HTTP\/1\.1 400/)
  assert.match(await raw('http://['), /^HTTP\/1\.1 400/)
  assert.equal((await fetch(`http://127.0.0.1:${server.address().port}/healthz`)).status, 200)
})

test('wait=1 on an empty slot returns 204 after about 1 s and leaves no listeners', async (t) => {
  const { server, base } = await start(t)
  const started = Date.now()
  const res = await get(base, CH, 'req', 1)
  const elapsed = Date.now() - started
  assert.equal(res.status, 204)
  assert.ok(elapsed >= 900 && elapsed < 1500)
  assert.equal(server.stats().listeners, 0)
})

test('one IP cannot hold more than maxEntriesPerIp slots; freeing one makes room', async (t) => {
  const { base } = await start(t, { maxEntriesPerIp: 2, maxEntries: 10 })
  assert.equal((await put(base, CH, 'req', { blob: 'a' })).status, 204)
  assert.equal((await put(base, CH, 'res', { blob: 'a' })).status, 204)
  assert.equal((await put(base, CH, 'res', { blob: 'b' })).status, 204)
  assert.equal((await put(base, CH, 'pair', { blob: 'a' })).status, 429)
  assert.equal((await fetch(`${base}/v1/c/${CH}/req`, { method: 'DELETE' })).status, 204)
  assert.equal((await put(base, CH, 'pair', { blob: 'a' })).status, 204)
})

test('expired slots stop counting against the IP', async (t) => {
  const { base, clock } = await start(t, { maxEntriesPerIp: 1 })
  assert.equal((await put(base, CH, 'req', { blob: 'a' })).status, 204)
  assert.equal((await put(base, CH2, 'req', { blob: 'a' })).status, 429)
  clock.t += 61_000
  assert.equal((await put(base, CH2, 'req', { blob: 'a' })).status, 204)
})

test('one IP cannot hold more than maxWaitsPerIp long polls; a finished one frees the place', async (t) => {
  const { base, server } = await start(t, { maxWaitsPerIp: 2 })
  const first = get(base, CH, 'req', 25)
  const second = get(base, CH, 'res', 25)
  await new Promise((r) => setTimeout(r, 100))
  assert.equal(server.stats().listeners, 2)
  assert.equal((await get(base, CH, 'pair', 25)).status, 429)
  await put(base, CH, 'req', { blob: 'x' })
  assert.equal((await first).status, 200)
  await new Promise((r) => setTimeout(r, 50))
  const third = get(base, CH, 'pair', 1)
  assert.equal((await third).status, 204)
  await put(base, CH, 'res', { blob: 'y' })
  assert.equal((await second).status, 200)
})

test('maxConnections caps open sockets', async (t) => {
  const { server } = await start(t, { maxConnections: 1 })
  assert.equal(server.maxConnections, 1)
  const port = server.address().port
  const open = () => new Promise((resolve) => {
    const s = net.connect(port, '127.0.0.1')
    s.on('connect', () => resolve(s))
  })
  const a = await open()
  t.after(() => a.destroy())
  const b = await open()
  const closed = await new Promise((resolve) => {
    b.on('close', () => resolve(true))
    setTimeout(() => resolve(false), 1000)
  })
  assert.ok(closed)
})

test('healthz is never rate limited or counted against the per-IP caps', async (t) => {
  const { base } = await start(t, { ratePerMin: 1 })
  for (let i = 0; i < 5; i++) assert.equal((await fetch(`${base}/healthz`)).status, 200)
  assert.equal((await get(base, CH, 'req')).status, 204)
  assert.equal((await get(base, CH, 'req')).status, 429)
  assert.equal((await fetch(`${base}/healthz`)).status, 200)
})

test('an aborted long poll gives its per-IP slot back', async (t) => {
  const { base } = await start(t, { maxWaitsPerIp: 1 })
  const ac = new AbortController()
  const p = get(base, CH, 'req', 25, { signal: ac.signal }).catch(() => {})
  await new Promise((r) => setTimeout(r, 100))
  assert.equal((await get(base, CH2, 'req', 1)).status, 429)
  ac.abort()
  await p
  await new Promise((r) => setTimeout(r, 100))
  assert.equal((await get(base, CH2, 'req', 1)).status, 204)
})

test('X-Forwarded-For edge cases: spaces trimmed, IPv6 kept whole, empty or trailing-comma falls back to the socket', async (t) => {
  const { base } = await start(t, { ratePerMin: 1, trustProxy: true })
  const hit = async (xff) => (await get(base, CH, 'req', 0, { headers: { 'x-forwarded-for': xff } })).status
  assert.equal(await hit(' 9.9.9.9 ,   2001:db8::1  '), 204)
  assert.equal(await hit('1.1.1.1,2001:db8::1'), 429)
  assert.equal(await hit('2001:db8::2'), 204)
  assert.equal(await hit('2001:db8::2'), 429)
  assert.equal(await hit('1.1.1.1,'), 204)
  assert.equal(await hit(''), 429)
})
