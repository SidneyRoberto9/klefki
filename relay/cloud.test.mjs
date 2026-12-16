import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import crypto from 'node:crypto'
import { createRelay } from './server.mjs'
import { migrate } from './cloud.mjs'

const url = process.env.DATABASE_URL
const skip = url ? false : 'DATABASE_URL is not set: cloud tests skipped (see relay/README.md)'
const T0 = Date.UTC(2026, 0, 1, 8, 0)
const HOUR = 3_600_000
const DAY = 24 * HOUR
const KIB = 1024

let pool
if (url) {
  const pg = (await import('pg')).default
  pool = new pg.Pool({ connectionString: url })
  await migrate(pool)
  after(() => pool.end())
}

const b64u = () => crypto.randomBytes(32).toString('base64url')

async function start(t, opts = {}) {
  const clock = { t: T0 }
  const server = createRelay({ db: pool, now: () => clock.t, ...opts })
  await new Promise((r) => server.listen(0, '127.0.0.1', r))
  t.after(() => new Promise((r) => server.close(r)))
  return { base: `http://127.0.0.1:${server.address().port}`, clock }
}

function newVault(t) {
  const v = { id: b64u(), token: b64u(), del: b64u() }
  t.after(() => pool.query('DELETE FROM vaults WHERE id = $1', [v.id]))
  return v
}

const auth = (token) => (token ? { authorization: `Bearer ${token}` } : {})

const put = (base, v, ifMatch, blob = 'x', { token = v.token, body } = {}) =>
  fetch(`${base}/v1/vault/${v.id}`, {
    method: 'PUT',
    headers: { ...auth(token), 'if-match': String(ifMatch) },
    body: body ?? JSON.stringify({ blob, ...(ifMatch === 0 ? { deleteToken: v.del } : {}) }),
  })

const get = (base, v, path = '', token = v.token) =>
  fetch(`${base}/v1/vault/${v.id}${path}`, { headers: auth(token) })

const del = (base, v, token) =>
  fetch(`${base}/v1/vault/${v.id}`, { method: 'DELETE', headers: auth(token) })

const versionsOf = async (base, v) =>
  (await (await get(base, v, '/versions')).json()).versions.map((x) => x.version)

test('create, read and update a vault', { skip }, async (t) => {
  const { base } = await start(t)
  const v = newVault(t)
  const envelope = JSON.stringify({ v: 1, iv: 'a', ct: 'b' })

  const created = await put(base, v, 0, envelope)
  assert.equal(created.status, 200)
  assert.deepEqual(await created.json(), { version: 1 })

  const read = await get(base, v)
  assert.equal(read.status, 200)
  assert.deepEqual(await read.json(), { version: 1, blob: envelope, createdAt: T0 })

  const updated = await put(base, v, 1, 'second')
  assert.deepEqual(await updated.json(), { version: 2 })
  assert.equal((await (await get(base, v)).json()).blob, 'second')

  const list = await (await get(base, v, '/versions')).json()
  assert.deepEqual(list, {
    versions: [
      { version: 2, createdAt: T0 },
      { version: 1, createdAt: T0 },
    ],
  })
  const old = await get(base, v, '/versions/1')
  assert.deepEqual(await old.json(), { version: 1, blob: envelope, createdAt: T0 })
  assert.equal((await get(base, v, '/versions/9')).status, 404)
})

test('stale If-Match is 409 with the current version', { skip }, async (t) => {
  const { base } = await start(t)
  const v = newVault(t)
  await put(base, v, 0)
  const again = await put(base, v, 0)
  assert.equal(again.status, 409)
  assert.deepEqual(await again.json(), { version: 1 })
  const stale = await put(base, v, 5)
  assert.equal(stale.status, 409)
  assert.deepEqual(await stale.json(), { version: 1 })
  assert.equal((await (await get(base, v)).json()).version, 1)
})

test('wrong token is 401, unknown vault is 404', { skip }, async (t) => {
  const { base } = await start(t)
  const v = newVault(t)
  const other = b64u()
  assert.equal((await get(base, v)).status, 404)
  assert.equal((await put(base, v, 3)).status, 404)

  await put(base, v, 0)
  assert.equal((await get(base, v, '', other)).status, 401)
  assert.equal((await get(base, v, '/versions', other)).status, 401)
  assert.equal((await put(base, v, 1, 'x', { token: other })).status, 401)
  assert.equal((await put(base, v, 0, 'x', { token: other })).status, 401)
  assert.equal((await get(base, v, '', null)).status, 401)
  assert.equal((await get(base, v, '', 'short')).status, 401)
  assert.equal((await fetch(`${base}/v1/vault/short`, { headers: auth(v.token) })).status, 400)
  assert.equal((await put(base, v, 1, 'x', { body: 'not json' })).status, 400)
  assert.equal((await put(base, v, 1, 'x', { body: '{"blob":1}' })).status, 400)
  assert.equal((await put(base, newVault(t), 0, 'x', { body: '{"blob":"x"}' })).status, 400)
  assert.equal((await get(base, v)).status, 200)
})

test('the write token cannot delete; the delete token can', { skip }, async (t) => {
  const { base } = await start(t)
  const v = newVault(t)
  await put(base, v, 0)
  await put(base, v, 1)
  assert.equal((await del(base, v, v.token)).status, 401)
  assert.equal((await del(base, v)).status, 401)
  assert.equal((await get(base, v)).status, 200)
  assert.equal((await del(base, v, v.del)).status, 204)
  assert.equal((await get(base, v)).status, 404)
  const left = await pool.query('SELECT 1 FROM versions WHERE vault_id = $1', [v.id])
  assert.equal(left.rowCount, 0)
})

test('blob over 256 KiB is 413', { skip }, async (t) => {
  const { base } = await start(t)
  const v = newVault(t)
  const over = await put(base, v, 0, 'x'.repeat(256 * KIB + 1))
  assert.equal(over.status, 413)
  assert.equal((await get(base, v)).status, 404)
  assert.equal((await put(base, v, 0, 'x'.repeat(256 * KIB))).status, 200)
})

test('61st write in an hour is 429', { skip }, async (t) => {
  const { base, clock } = await start(t)
  const v = newVault(t)
  for (let i = 0; i < 60; i++) assert.equal((await put(base, v, i)).status, 200, `write ${i + 1}`)
  const res = await put(base, v, 60)
  assert.equal(res.status, 429)
  clock.t += HOUR + 1
  assert.equal((await put(base, v, 60)).status, 200)
})

test('6th new vault from one IP in 24 h is 429', { skip }, async (t) => {
  const { base, clock } = await start(t)
  for (let i = 0; i < 5; i++) assert.equal((await put(base, newVault(t), 0)).status, 200)
  const sixth = newVault(t)
  assert.equal((await put(base, sixth, 0)).status, 429)
  assert.equal((await get(base, sixth)).status, 404)
  clock.t += DAY + 1
  assert.equal((await put(base, sixth, 0)).status, 200)
})

test('MAX_VAULTS reached is 507', { skip }, async (t) => {
  const { rows } = await pool.query('SELECT count(*)::int AS n FROM vaults')
  const { base } = await start(t, { maxVaults: rows[0].n + 1 })
  const a = newVault(t)
  const b = newVault(t)
  assert.equal((await put(base, a, 0)).status, 200)
  assert.equal((await put(base, b, 0)).status, 507)
  assert.equal((await put(base, a, 1)).status, 200)
})

test('over 64 MiB per vault is 507', { skip }, async (t) => {
  const { base } = await start(t, { maxVaultBytes: 1000 })
  const v = newVault(t)
  const blob = 'x'.repeat(400)
  assert.equal((await put(base, v, 0, blob)).status, 200)
  assert.equal((await put(base, v, 1, blob)).status, 200)
  assert.equal((await put(base, v, 2, blob)).status, 507)
  assert.equal((await (await get(base, v)).json()).version, 2)
  assert.equal((await put(base, newVault(t), 0, 'x'.repeat(1001))).status, 507)
})

test('retention keeps 24 h, then the last of each day for 90 days, and always the newest', { skip }, async (t) => {
  const { base, clock } = await start(t)
  const v = newVault(t)
  let version = 0
  const write = async (iso) => {
    clock.t = Date.parse(iso)
    assert.equal((await put(base, v, version)).status, 200)
    version++
  }

  await write('2026-01-01T08:00:00Z') // 1
  await write('2026-01-01T20:00:00Z') // 2
  await write('2026-01-02T09:00:00Z') // 3: 1 is >24 h old and not the last of its day
  assert.deepEqual(await versionsOf(base, v), [3, 2])
  await write('2026-01-02T10:00:00Z') // 4
  assert.deepEqual(await versionsOf(base, v), [4, 3, 2])
  await write('2026-01-04T10:00:00Z') // 5: 3 is not the last of 01-02; 2 and 4 are the last of their days
  assert.deepEqual(await versionsOf(base, v), [5, 4, 2])
  await write('2026-01-04T10:30:00Z') // 6
  await write('2026-01-04T11:00:00Z') // 7
  assert.deepEqual(await versionsOf(base, v), [7, 6, 5, 4, 2])
  await write('2026-04-03T11:00:00Z') // 8: 89 days later; only the last of 01-04 survives from that day
  assert.deepEqual(await versionsOf(base, v), [8, 7])
  await write('2026-04-10T11:00:00Z') // 9: 7 is now older than 90 days
  assert.deepEqual(await versionsOf(base, v), [9, 8])
  await write('2027-01-01T00:00:00Z') // 10: everything else is old; the newest is always kept
  assert.deepEqual(await versionsOf(base, v), [10])
})

test('without a database the vault routes answer 503 and the channel routes still work', async (t) => {
  const { base } = await start(t, { db: undefined })
  const id = b64u()
  assert.equal((await fetch(`${base}/v1/vault/${id}`, { headers: auth(b64u()) })).status, 503)
  assert.equal((await fetch(`${base}/v1/vault/${id}/versions`, { headers: auth(b64u()) })).status, 503)
  const ch = 'A'.repeat(22)
  const put = await fetch(`${base}/v1/c/${ch}/req`, { method: 'PUT', body: '{"blob":"abc"}' })
  assert.equal(put.status, 204)
  const got = await fetch(`${base}/v1/c/${ch}/req`)
  assert.deepEqual(await got.json(), { blob: 'abc' })
})
