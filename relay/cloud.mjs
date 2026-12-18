import crypto from 'node:crypto'

const ID = /^[A-Za-z0-9_-]{43}$/
const BEARER = /^Bearer ([A-Za-z0-9_-]{43})$/
const ROUTE = /^\/v1\/vault\/([^/]+)(?:\/versions(?:\/(\d{1,9}))?)?$/
const MAX_BLOB = 256 * 1024
const MAX_RAW = 2 * MAX_BLOB + 1024 // JSON escaping can inflate the blob; the blob itself is checked after parsing
const HOUR = 3_600_000
const DAY = 24 * HOUR
const WRITES_PER_HOUR = 60
const NEW_VAULTS_PER_IP = 5

const hash = (token) => crypto.createHash('sha256').update(token).digest()
const same = (a, b) => crypto.timingSafeEqual(a, b)

// Additive and idempotent: it only creates what is missing and never rewrites rows. One multi-statement
// query is one transaction, and the advisory lock makes two instances starting together run it one after the other.
// ALTER TABLE takes ACCESS EXCLUSIVE even when the column exists, so it only runs when the column is missing, and
// lock_timeout makes it fail (the server retries) instead of queueing every vault query behind a busy transaction.
export const migrate = (db, { lockTimeout = '5s' } = {}) =>
  db.query(`
    SET LOCAL lock_timeout = '${lockTimeout}';
    SELECT pg_advisory_xact_lock(7210001);
    CREATE TABLE IF NOT EXISTS vaults (
      id text PRIMARY KEY,
      token_hash bytea NOT NULL,
      delete_hash bytea NOT NULL,
      version int NOT NULL,
      created_at timestamptz NOT NULL
    );
    CREATE TABLE IF NOT EXISTS versions (
      vault_id text REFERENCES vaults ON DELETE CASCADE,
      version int,
      blob text NOT NULL,
      created_at timestamptz NOT NULL,
      PRIMARY KEY (vault_id, version)
    );
    DO $$ BEGIN
      IF NOT EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = current_schema() AND table_name = 'vaults' AND column_name = 'last_access_at'
      ) THEN
        ALTER TABLE vaults ADD COLUMN last_access_at timestamptz NOT NULL DEFAULT now();
      END IF;
    END $$`)

// Settings from the environment: a bad value must never make the relay delete data or fail every write.
export const expireDaysOf = (v) => {
  if (v === undefined) return 400
  if (Number.isInteger(v) && v >= 30) return v
  console.warn('CLOUD_EXPIRE_DAYS must be an integer of at least 30; using 400')
  return 400
}
export const keepVersionsOf = (v) => {
  if (v === undefined) return 10
  if (!Number.isFinite(v)) {
    console.warn('CLOUD_KEEP_VERSIONS must be a number; using 10')
    return 10
  }
  return Math.min(100, Math.max(2, Math.floor(v))) // two at least: the "previous version" must exist
}

// Keep the newest `keep` versions (versions are written as current + 1, so they are contiguous).
const prune = (c, id, newest, keep) =>
  c.query('DELETE FROM versions WHERE vault_id = $1 AND version <= $2', [id, newest - keep])

// Vaults nobody wrote or read for `days` days (the cascade removes their versions).
export const expireVaults = async (db, days, t) =>
  (await db.query('DELETE FROM vaults WHERE last_access_at < $1', [new Date(t - days * DAY)])).rowCount

export function createCloud({ db, maxVaults = 500, keepVersions = 10, now = Date.now }) {
  const keep = keepVersionsOf(keepVersions)

  // Reads count as access, but at most one write a day per vault.
  const touch = (id) =>
    db
      .query('UPDATE vaults SET last_access_at = $2 WHERE id = $1 AND last_access_at < $3', [
        id,
        new Date(now()),
        new Date(now() - DAY),
      ])
      .catch((err) => console.error('touch error', err?.code ?? err?.name)) // best effort: the read still succeeds

  // ponytail: in memory, resets on restart; move to a table if restarts become a way around the quotas.
  const created = new Map() // ip -> creation times (ms)
  const writes = new Map() // vault id -> write times (ms), last hour

  const overIpQuota = (ip) => {
    const t = now()
    const recent = (created.get(ip) ?? []).filter((x) => t - x < DAY)
    created.set(ip, recent)
    if (recent.length >= NEW_VAULTS_PER_IP) return true
    recent.push(t) // reserve the slot in the same step as the check, so parallel creations cannot all pass
    return false
  }

  const release = (ip, t) => {
    const list = created.get(ip) ?? []
    const i = list.indexOf(t)
    if (i >= 0) list.splice(i, 1)
  }

  const readBody = (req, res, send) =>
    new Promise((resolve) => {
      const chunks = []
      let size = 0
      let over = false
      req.on('data', (c) => {
        if (over) return
        size += c.length
        if (size > MAX_RAW) {
          over = true
          res.setHeader('connection', 'close')
          send(res, 413)
          resolve(null)
          return
        }
        chunks.push(c)
      })
      req.on('end', () => resolve(over ? null : Buffer.concat(chunks).toString('utf8')))
      req.on('close', () => resolve(null))
    })

  const json = (send, res, status, body) => send(res, status, JSON.stringify(body))

  const write = async (req, res, send, ip, id, token) => {
    const ifMatch = req.headers['if-match']
    if (!/^\d{1,9}$/.test(ifMatch ?? '')) return send(res, 400)
    const expected = Number(ifMatch)
    const raw = await readBody(req, res, send)
    if (raw === null) return

    let body
    try {
      body = JSON.parse(raw)
    } catch {
      return send(res, 400)
    }
    const blob = body?.blob
    if (typeof blob !== 'string') return send(res, 400)
    if (Buffer.byteLength(blob) > MAX_BLOB) return send(res, 413)
    const deleteToken = body.deleteToken
    if (expected === 0 && !(typeof deleteToken === 'string' && ID.test(deleteToken))) return send(res, 400)

    const t = now()
    const at = new Date(t)
    const c = await db.connect()
    let finished = false
    let reserved = false
    let succeeded = false
    const finish = async (sql, status, out) => {
      await c.query(sql)
      finished = true
      return out === undefined ? send(res, status) : json(send, res, status, out)
    }
    try {
      await c.query('BEGIN')
      const lock = async () =>
        (await c.query('SELECT token_hash, version FROM vaults WHERE id = $1 FOR UPDATE', [id])).rows[0]
      let v = await lock()
      if (!v) {
        if (expected !== 0) return await finish('ROLLBACK', 404)
        if (overIpQuota(ip)) return await finish('ROLLBACK', 429)
        reserved = true
        // ponytail: count-then-insert can overshoot MAX_VAULTS by the number of concurrent creations.
        const { rows } = await c.query('SELECT count(*)::int AS n FROM vaults')
        if (rows[0].n >= maxVaults) return await finish('ROLLBACK', 507)
        await c.query(
          'INSERT INTO vaults (id, token_hash, delete_hash, version, created_at) VALUES ($1, $2, $3, 0, $4) ON CONFLICT DO NOTHING',
          [id, hash(token), hash(deleteToken), at],
        )
        v = await lock()
      }
      if (!same(hash(token), v.token_hash)) return await finish('ROLLBACK', 401)
      if (v.version !== expected) return await finish('ROLLBACK', 409, { version: v.version })

      const recent = (writes.get(id) ?? []).filter((x) => t - x < HOUR)
      writes.set(id, recent)
      if (recent.length >= WRITES_PER_HOUR) return await finish('ROLLBACK', 429)

      const next = v.version + 1
      await c.query('INSERT INTO versions (vault_id, version, blob, created_at) VALUES ($1, $2, $3, $4)', [id, next, blob, at])
      await c.query('UPDATE vaults SET version = $2, last_access_at = $3 WHERE id = $1', [id, next, at])
      await prune(c, id, next, keep)

      await finish('COMMIT', 200, { version: next })
      recent.push(t)
      succeeded = true
    } catch (err) {
      if (!finished) await c.query('ROLLBACK').catch(() => {})
      throw err
    } finally {
      if (reserved && !succeeded) release(ip, t)
      c.release()
    }
  }

  const read = async (res, send, id, token, n) => {
    const { rows } = await db.query('SELECT token_hash, version FROM vaults WHERE id = $1', [id])
    if (!rows[0]) return send(res, 404)
    if (!same(hash(token), rows[0].token_hash)) return send(res, 401)
    await touch(id)
    const found = await db.query(
      'SELECT version, blob, created_at FROM versions WHERE vault_id = $1 AND version = $2',
      [id, n ?? rows[0].version],
    )
    const r = found.rows[0]
    if (!r) return send(res, 404)
    json(send, res, 200, { version: r.version, blob: r.blob, createdAt: r.created_at.getTime() })
  }

  const list = async (res, send, id, token) => {
    const { rows } = await db.query('SELECT token_hash FROM vaults WHERE id = $1', [id])
    if (!rows[0]) return send(res, 404)
    if (!same(hash(token), rows[0].token_hash)) return send(res, 401)
    await touch(id)
    const found = await db.query('SELECT version, created_at FROM versions WHERE vault_id = $1 ORDER BY version DESC', [id])
    json(send, res, 200, { versions: found.rows.map((r) => ({ version: r.version, createdAt: r.created_at.getTime() })) })
  }

  const remove = async (res, send, id, token) => {
    const { rows } = await db.query('SELECT delete_hash FROM vaults WHERE id = $1', [id])
    if (!rows[0]) return send(res, 404)
    if (!same(hash(token), rows[0].delete_hash)) return send(res, 401)
    await db.query('DELETE FROM vaults WHERE id = $1', [id])
    send(res, 204)
  }

  return async (req, res, send, ip, pathname) => {
    try {
      const m = ROUTE.exec(pathname)
      if (!m || !ID.test(m[1])) return send(res, 400)
      const token = BEARER.exec(req.headers.authorization ?? '')?.[1]
      if (!token) return send(res, 401)
      const id = m[1]
      const sub = pathname.slice(`/v1/vault/${id}`.length)
      if (sub === '' && req.method === 'PUT') return await write(req, res, send, ip, id, token)
      if (sub === '' && req.method === 'GET') return await read(res, send, id, token)
      if (sub === '' && req.method === 'DELETE') return await remove(res, send, id, token)
      if (sub === '/versions' && req.method === 'GET') return await list(res, send, id, token)
      if (m[2] && req.method === 'GET') return await read(res, send, id, token, Number(m[2]))
      send(res, 400)
    } catch (err) {
      console.error('vault error', err?.code ?? err?.name)
      if (!res.headersSent) send(res, 500)
      else res.destroy()
    }
  }
}
