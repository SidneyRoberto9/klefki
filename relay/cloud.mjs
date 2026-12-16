import crypto from 'node:crypto'

const ID = /^[A-Za-z0-9_-]{43}$/
const BEARER = /^Bearer ([A-Za-z0-9_-]{43})$/
const ROUTE = /^\/v1\/vault\/([^/]+)(?:\/versions(?:\/(\d{1,9}))?)?$/
const MAX_BLOB = 256 * 1024
const MAX_RAW = 2 * MAX_BLOB + 1024 // JSON escaping can inflate the blob; the blob itself is checked after parsing
const HOUR = 3_600_000
const DAY = 24 * HOUR
const KEEP_DAYS = 90
const WRITES_PER_HOUR = 60
const NEW_VAULTS_PER_IP = 5

const hash = (token) => crypto.createHash('sha256').update(token).digest()
const same = (a, b) => crypto.timingSafeEqual(a, b)

export const migrate = (db) =>
  db.query(`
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
    )`)

// Keep every version of the last 24 h; older, only the last of each UTC day for 90 days; never the newest.
const prune = async (c, id, t, newest) => {
  const { rows } = await c.query('SELECT version, created_at FROM versions WHERE vault_id = $1', [id])
  const day = (r) => Math.floor(r.created_at.getTime() / DAY)
  const lastOfDay = new Map()
  for (const r of rows) lastOfDay.set(day(r), Math.max(lastOfDay.get(day(r)) ?? 0, r.version))
  const drop = rows
    .filter((r) => {
      const age = t - r.created_at.getTime()
      if (r.version === newest || age < DAY) return false
      return age >= KEEP_DAYS * DAY || lastOfDay.get(day(r)) !== r.version
    })
    .map((r) => r.version)
  if (drop.length) await c.query('DELETE FROM versions WHERE vault_id = $1 AND version = ANY($2)', [id, drop])
}

export function createCloud({ db, maxVaults = 500, maxVaultBytes = 64 * 1024 * 1024, now = Date.now }) {
  // ponytail: in memory, resets on restart; move to a table if restarts become a way around the quota.
  const created = new Map() // ip -> creation times (ms)

  const overIpQuota = (ip) => {
    const t = now()
    const recent = (created.get(ip) ?? []).filter((x) => t - x < DAY)
    created.set(ip, recent)
    return recent.length >= NEW_VAULTS_PER_IP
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

      const recent = await c.query(
        'SELECT count(*)::int AS n FROM versions WHERE vault_id = $1 AND created_at > $2',
        [id, new Date(t - HOUR)],
      )
      if (recent.rows[0].n >= WRITES_PER_HOUR) return await finish('ROLLBACK', 429)

      const next = v.version + 1
      await c.query('INSERT INTO versions (vault_id, version, blob, created_at) VALUES ($1, $2, $3, $4)', [id, next, blob, at])
      await c.query('UPDATE vaults SET version = $2 WHERE id = $1', [id, next])
      await prune(c, id, t, next)
      const size = await c.query('SELECT coalesce(sum(octet_length(blob)), 0)::float8 AS n FROM versions WHERE vault_id = $1', [id])
      if (size.rows[0].n > maxVaultBytes) return await finish('ROLLBACK', 507)

      await finish('COMMIT', 200, { version: next })
      if (expected === 0) created.set(ip, [...(created.get(ip) ?? []), t])
    } catch (err) {
      if (!finished) await c.query('ROLLBACK').catch(() => {})
      throw err
    } finally {
      c.release()
    }
  }

  const read = async (res, send, id, token, n) => {
    const { rows } = await db.query('SELECT token_hash, version FROM vaults WHERE id = $1', [id])
    if (!rows[0]) return send(res, 404)
    if (!same(hash(token), rows[0].token_hash)) return send(res, 401)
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
