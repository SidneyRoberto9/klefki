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

test('parallel creations from one IP cannot exceed the daily quota', { skip }, async (t) => {
  const { base } = await start(t)
  const vaults = Array.from({ length: 8 }, () => newVault(t))
  const statuses = (await Promise.all(vaults.map((v) => put(base, v, 0)))).map((r) => r.status)
  assert.equal(statuses.filter((s) => s === 200).length, 5)
  assert.equal(statuses.filter((s) => s === 429).length, 3)
})

test('a creation that fails gives its quota slot back', { skip }, async (t) => {
  const { rows } = await pool.query('SELECT count(*)::int AS n FROM vaults')
  const { base } = await start(t, { maxVaults: rows[0].n })
  for (let i = 0; i < 6; i++) assert.equal((await put(base, newVault(t), 0)).status, 507)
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

test('retention keeps the last 10 versions by default and the previous one stays reachable', { skip }, async (t) => {
  const { base } = await start(t)
  const v = newVault(t)
  assert.equal((await put(base, v, 0)).status, 200)
  assert.deepEqual(await versionsOf(base, v), [1])
  assert.equal((await put(base, v, 1)).status, 200)
  assert.deepEqual(await versionsOf(base, v), [2, 1])
  for (let i = 2; i < 12; i++) assert.equal((await put(base, v, i, `blob${i + 1}`)).status, 200)
  assert.deepEqual(await versionsOf(base, v), [12, 11, 10, 9, 8, 7, 6, 5, 4, 3])
  const previous = await (await get(base, v, '/versions/11')).json()
  assert.equal(previous.blob, 'blob11')
  assert.equal((await get(base, v, '/versions/2')).status, 404)
})

test('keepVersions sets how many versions are kept, never fewer than two', { skip }, async (t) => {
  const v = newVault(t)
  const three = await start(t, { keepVersions: 3 })
  for (let i = 0; i < 5; i++) assert.equal((await put(three.base, v, i)).status, 200)
  assert.deepEqual(await versionsOf(three.base, v), [5, 4, 3])
  const one = await start(t, { keepVersions: 1 })
  assert.equal((await put(one.base, v, 5)).status, 200)
  assert.deepEqual(await versionsOf(one.base, v), [6, 5])
})

test('migrate adds the access column to a live table and keeps its rows', { skip }, async (t) => {
  const pg = (await import('pg')).default
  const c = new pg.Client({ connectionString: url, options: '-c search_path=klefki_mig_test' })
  await pool.query('DROP SCHEMA IF EXISTS klefki_mig_test CASCADE')
  await pool.query('CREATE SCHEMA klefki_mig_test')
  await c.connect()
  t.after(async () => {
    await c.end()
    await pool.query('DROP SCHEMA klefki_mig_test CASCADE')
  })
  await c.query(`
    CREATE TABLE vaults (id text PRIMARY KEY, token_hash bytea NOT NULL, delete_hash bytea NOT NULL, version int NOT NULL, created_at timestamptz NOT NULL);
    CREATE TABLE versions (vault_id text REFERENCES vaults ON DELETE CASCADE, version int, blob text NOT NULL, created_at timestamptz NOT NULL, PRIMARY KEY (vault_id, version));
    INSERT INTO vaults VALUES ('old', '\\x01', '\\x02', 2, '2025-01-01');
    INSERT INTO versions VALUES ('old', 1, 'one', '2025-01-01'), ('old', 2, 'two', '2025-01-02')`)
  await migrate(c)
  await migrate(c)
  const { rows } = await c.query('SELECT version, last_access_at FROM vaults WHERE id = $1', ['old'])
  assert.equal(rows[0].version, 2)
  assert.ok(Math.abs(rows[0].last_access_at.getTime() - Date.now()) < 60_000, 'existing vaults start their expiry clock at migration')
  assert.equal((await c.query('SELECT 1 FROM versions')).rowCount, 2)
})

test('a vault not accessed for the expiry period is swept; an accessed one stays', { skip }, async (t) => {
  const { base, clock } = await start(t, { expireDays: 400, sweepMs: 20 })
  const idle = newVault(t)
  const used = newVault(t)
  assert.equal((await put(base, idle, 0)).status, 200)
  assert.equal((await put(base, used, 0)).status, 200)
  clock.t += 300 * DAY
  assert.equal((await get(base, used)).status, 200)
  clock.t += 101 * DAY
  const gone = async (v) => (await pool.query('SELECT 1 FROM vaults WHERE id = $1', [v.id])).rowCount === 0
  for (let i = 0; i < 50 && !(await gone(idle)); i++) await new Promise((r) => setTimeout(r, 20))
  assert.ok(await gone(idle))
  assert.equal((await pool.query('SELECT 1 FROM versions WHERE vault_id = $1', [idle.id])).rowCount, 0)
  assert.ok(!(await gone(used)))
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

test('with the database down at start the server answers, vault routes are 503 until the migration succeeds', async (t) => {
  let down = true
  const db = {
    query: async () => {
      if (down) throw Object.assign(new Error('connect ECONNREFUSED'), { code: 'ECONNREFUSED' })
      return { rows: [] }
    },
  }
  const { base } = await start(t, { db, migrateOnStart: true, retryMs: 20 })
  const id = b64u()
  const vault = () => fetch(`${base}/v1/vault/${id}`, { headers: auth(b64u()) })
  assert.equal((await fetch(`${base}/healthz`)).status, 200)
  assert.equal((await vault()).status, 503)
  const ch = 'A'.repeat(22)
  assert.equal((await fetch(`${base}/v1/c/${ch}/req`, { method: 'PUT', body: '{"blob":"abc"}' })).status, 204)

  down = false
  for (let i = 0; i < 50 && (await vault()).status === 503; i++) await new Promise((r) => setTimeout(r, 20))
  assert.equal((await vault()).status, 404)
})

const gone = async (v) => (await pool.query('SELECT 1 FROM vaults WHERE id = $1', [v.id])).rowCount === 0

test('a bad CLOUD_EXPIRE_DAYS warns and falls back to 400 days instead of deleting vaults', { skip }, async (t) => {
  const warn = t.mock.method(console, 'warn', () => {})
  for (const bad of [-1, 0.001, 1, 29, NaN, Infinity, '7']) {
    const { base, clock } = await start(t, { expireDays: bad, sweepMs: 20 })
    const v = newVault(t)
    assert.equal((await put(base, v, 0)).status, 200)
    clock.t += 60 * DAY
    await new Promise((r) => setTimeout(r, 120))
    assert.ok(!(await gone(v)), `expireDays ${bad}`)
  }
  assert.equal(warn.mock.callCount(), 7)
})

test('CLOUD_KEEP_VERSIONS is a finite integer between 2 and 100', { skip }, async (t) => {
  t.mock.method(console, 'warn', () => {})
  const v = newVault(t)
  const inf = await start(t, { keepVersions: Infinity })
  for (let i = 0; i < 12; i++) assert.equal((await put(inf.base, v, i)).status, 200)
  assert.equal((await versionsOf(inf.base, v)).length, 10)
  const huge = await start(t, { keepVersions: 5000 })
  for (let i = 12; i < 112; i++) {
    if (i % 50 === 0) huge.clock.t += HOUR + 1 // 60 writes an hour per vault
    assert.equal((await put(huge.base, v, i)).status, 200)
  }
  assert.equal((await versionsOf(huge.base, v)).length, 100)
})

test('migrate does not lock the table when the column already exists', { skip, timeout: 4000 }, async (t) => {
  const holder = await pool.connect()
  t.after(async () => {
    await holder.query('ROLLBACK').catch(() => {})
    holder.release()
  })
  await holder.query('BEGIN')
  await holder.query('SELECT count(*) FROM vaults')
  const started = Date.now()
  await migrate(pool)
  assert.ok(Date.now() - started < 1500, 'migrate waited for an open transaction')
  await holder.query('ROLLBACK')
})

test('migrate gives up fast instead of queueing an ALTER behind a busy table', { skip }, async (t) => {
  const pg = (await import('pg')).default
  const opts = { connectionString: url, options: '-c search_path=klefki_lock_test' }
  await pool.query('DROP SCHEMA IF EXISTS klefki_lock_test CASCADE')
  await pool.query('CREATE SCHEMA klefki_lock_test')
  const a = new pg.Client(opts)
  const b = new pg.Client(opts)
  await a.connect()
  await b.connect()
  t.after(async () => {
    await a.end()
    await b.end()
    await pool.query('DROP SCHEMA klefki_lock_test CASCADE')
  })
  await a.query(`
    CREATE TABLE vaults (id text PRIMARY KEY, token_hash bytea NOT NULL, delete_hash bytea NOT NULL, version int NOT NULL, created_at timestamptz NOT NULL);
    CREATE TABLE versions (vault_id text REFERENCES vaults ON DELETE CASCADE, version int, blob text NOT NULL, created_at timestamptz NOT NULL, PRIMARY KEY (vault_id, version))`)
  await a.query('BEGIN')
  await a.query('SELECT count(*) FROM vaults')
  const started = Date.now()
  await assert.rejects(migrate(b, { lockTimeout: '200ms' }), { code: '55P03' })
  assert.ok(Date.now() - started < 3000)
  await a.query('ROLLBACK')
  await migrate(b)
  assert.equal((await b.query('SELECT last_access_at FROM vaults')).rowCount, 0)
})

test('a failing access update does not fail a read', { skip }, async (t) => {
  const failing = {
    query: (sql, params) =>
      /SET last_access_at = \$2 WHERE id = \$1 AND/.test(sql) ? Promise.reject(new Error('boom')) : pool.query(sql, params),
    connect: () => pool.connect(),
  }
  const err = t.mock.method(console, 'error', () => {})
  const { base } = await start(t, { db: failing })
  const v = newVault(t)
  assert.equal((await put(base, v, 0)).status, 200)
  assert.equal((await get(base, v)).status, 200)
  assert.equal((await get(base, v, '/versions')).status, 200)
  assert.ok(err.mock.callCount() >= 2)
})

test('concurrent PUTs with the same If-Match: exactly one wins, the other is 409', { skip }, async (t) => {
  const { base } = await start(t)
  const v = newVault(t)
  await put(base, v, 0)
  const res = await Promise.all([put(base, v, 1, 'a'), put(base, v, 1, 'b'), put(base, v, 1, 'c')])
  assert.deepEqual(res.map((r) => r.status).sort(), [200, 409, 409])
  assert.equal((await (await get(base, v)).json()).version, 2)
})

test('concurrent migrate calls all succeed and leave the schema usable', { skip }, async () => {
  await Promise.all(Array.from({ length: 5 }, () => migrate(pool)))
  assert.equal((await pool.query('SELECT 1 FROM vaults LIMIT 1')).rowCount >= 0, true)
})
