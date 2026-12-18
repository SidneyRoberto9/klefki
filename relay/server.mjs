import http from 'node:http'
import { fileURLToPath } from 'node:url'
import { createCloud, expireDaysOf, expireVaults, keepVersionsOf, migrate } from './cloud.mjs'

const CHANNEL = /^[A-Za-z0-9_-]{22}$/
const SLOTS = new Set(['pair', 'req', 'res'])
const BLOB = /^[A-Za-z0-9_-]+$/
const MAX_BODY = 8192
const MAX_WAIT = 25
const CORS = {
  'access-control-allow-origin': '*',
  'access-control-allow-methods': 'GET, PUT, DELETE, OPTIONS',
  'access-control-allow-headers': 'content-type',
}

export function createRelay({
  ttlMs = 60_000,
  maxEntries = 10_000,
  maxEntriesPerIp = 200,
  maxWaitsPerIp = 100,
  maxConnections = 2000,
  ratePerMin = 120,
  trustProxy = false,
  now = Date.now,
  db,
  maxVaults,
  keepVersions: keepOpt,
  expireDays: expireOpt,
  sweepMs = 3_600_000,
  migrateOnStart = false,
  retryMs = 30_000,
} = {}) {
  const keepVersions = keepVersionsOf(keepOpt)
  const expireDays = expireDaysOf(expireOpt)
  // With migrateOnStart the vault routes answer 503 until the tables exist; a database that is down never stops pairing.
  let cloud = db && !migrateOnStart ? createCloud({ db, maxVaults, keepVersions, now }) : null
  let retry
  const prepare = () =>
    migrate(db).then(
      () => {
        cloud = createCloud({ db, maxVaults, keepVersions, now })
      },
      (err) => {
        console.error('migrate error', err?.code ?? err?.name)
        retry = setTimeout(prepare, retryMs)
      },
    )
  const entries = new Map() // "channel/slot" -> { blob, exp, ip }
  const entriesByIp = new Map() // ip -> live entries it owns (expired ones until they are noticed)
  const waitsByIp = new Map() // ip -> open long polls
  const waiters = new Map() // "channel/slot" -> Set<{ res, timer }>
  const hits = new Map() // ip -> { count, start }

  const count = (map, ip, by) => map.set(ip, (map.get(ip) ?? 0) + by)

  const drop = (key) => {
    const e = entries.get(key)
    if (!e) return
    entries.delete(key)
    count(entriesByIp, e.ip, -1)
  }

  // ponytail: full scan, only when a cap is hit or every 10 s; fine at 10k entries.
  const purge = () => {
    const t = now()
    for (const [k, e] of entries) if (e.exp <= t) drop(k)
  }

  const live = (key) => {
    const e = entries.get(key)
    if (e && e.exp <= now()) {
      drop(key)
      return undefined
    }
    return e
  }

  const send = (res, status, body, type = 'application/json') => {
    res.writeHead(status, { ...CORS, ...(body === undefined ? {} : { 'content-type': type }) })
    res.end(body)
  }
  const sendBlob = (res, blob) => send(res, 200, JSON.stringify({ blob }))

  const limited = (ip) => {
    const t = now()
    let h = hits.get(ip)
    if (!h || t - h.start >= 60_000) {
      h = { count: 0, start: t }
      hits.set(ip, h)
    }
    h.count++
    return h.count > ratePerMin
  }

  const readBody = (req, res, done) => {
    const chunks = []
    let size = 0
    let over = false
    req.on('data', (c) => {
      if (over) return
      size += c.length
      if (size > MAX_BODY) {
        over = true
        res.setHeader('connection', 'close')
        send(res, 413)
        return
      }
      chunks.push(c)
    })
    req.on('end', () => {
      if (!over) done(Buffer.concat(chunks).toString('utf8'))
    })
  }

  const handle = (req, res) => {
    const [pathname, query = ''] = req.url.split('?')
    if (req.method === 'OPTIONS') return send(res, 204)
    if (pathname === '/healthz') return send(res, 200, 'ok', 'text/plain')

    // The trusted proxy appends the address it saw; anything to the left is whatever the client sent.
    const fwd = trustProxy && req.headers['x-forwarded-for']?.split(',').at(-1).trim()
    const ip = fwd || req.socket.remoteAddress
    if (limited(ip)) return send(res, 429)

    if (pathname.startsWith('/v1/vault/')) {
      return cloud ? cloud(req, res, send, ip, pathname) : send(res, 503)
    }

    const m = /^\/v1\/c\/([^/]+)\/([^/]+)$/.exec(pathname)
    if (!m || !CHANNEL.test(m[1]) || !SLOTS.has(m[2])) return send(res, 400)
    const key = `${m[1]}/${m[2]}`

    if (req.method === 'DELETE') {
      drop(key)
      return send(res, 204)
    }

    if (req.method === 'PUT') {
      return readBody(req, res, (raw) => {
        let blob
        try {
          blob = JSON.parse(raw).blob
        } catch {
          return send(res, 400)
        }
        if (typeof blob !== 'string' || !BLOB.test(blob)) return send(res, 400)
        const own = live(key)?.ip === ip
        if (!own && (entriesByIp.get(ip) ?? 0) >= maxEntriesPerIp) {
          purge()
          if ((entriesByIp.get(ip) ?? 0) >= maxEntriesPerIp) return send(res, 429)
        }
        if (!live(key) && entries.size >= maxEntries) return send(res, 503)
        drop(key)
        entries.set(key, { blob, exp: now() + ttlMs, ip })
        count(entriesByIp, ip, 1)
        const set = waiters.get(key)
        if (set) {
          waiters.delete(key)
          for (const w of set) {
            clearTimeout(w.timer)
            sendBlob(w.res, blob)
          }
        }
        send(res, 204)
      })
    }

    if (req.method === 'GET') {
      const e = live(key)
      if (e) return sendBlob(res, e.blob)
      const wait = Math.min(MAX_WAIT, Math.max(0, Math.floor(Number(new URLSearchParams(query).get('wait')) || 0)))
      if (!wait) return send(res, 204)
      if ((waitsByIp.get(ip) ?? 0) >= maxWaitsPerIp) return send(res, 429)
      count(waitsByIp, ip, 1)
      const w = { res }
      const leave = () => {
        if (w.left) return
        w.left = true
        count(waitsByIp, ip, -1)
        clearTimeout(w.timer)
        const set = waiters.get(key)
        set?.delete(w)
        if (set?.size === 0) waiters.delete(key)
      }
      w.timer = setTimeout(() => {
        leave()
        send(res, 204)
      }, wait * 1000)
      res.on('close', leave)
      const set = waiters.get(key) ?? new Set()
      set.add(w)
      waiters.set(key, set)
      return
    }

    send(res, 400)
  }

  const server = http.createServer((req, res) => {
    try {
      handle(req, res)
    } catch {
      if (!res.headersSent) send(res, 500)
      else res.destroy()
    }
  })
  server.maxConnections = maxConnections

  const sweep = setInterval(() => {
    const t = now()
    purge()
    for (const [ip, h] of hits) if (t - h.start >= 60_000) hits.delete(ip)
    for (const [ip, n] of entriesByIp) if (n <= 0) entriesByIp.delete(ip)
    for (const [ip, n] of waitsByIp) if (n <= 0) waitsByIp.delete(ip)
  }, 10_000)
  sweep.unref()
  const expire = setInterval(() => {
    if (cloud) expireVaults(db, expireDays, now()).catch((err) => console.error('expire error', err?.code ?? err?.name))
  }, sweepMs)
  expire.unref()
  if (db && migrateOnStart) prepare()

  const close = server.close.bind(server)
  server.close = (cb) => {
    clearInterval(sweep)
    clearInterval(expire)
    clearTimeout(retry)
    for (const set of waiters.values()) {
      for (const w of set) {
        clearTimeout(w.timer)
        send(w.res, 204)
      }
    }
    waiters.clear()
    const r = close(cb)
    server.closeAllConnections()
    return r
  }

  server.stats = () => {
    let listeners = 0
    for (const set of waiters.values()) listeners += set.size
    return { listeners, entries: entries.size }
  }

  return server
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const port = Number(process.env.PORT) || 8080
  let db
  if (process.env.DATABASE_URL) {
    const pg = (await import('pg')).default
    db = new pg.Pool({ connectionString: process.env.DATABASE_URL })
    db.on('error', (err) => console.error('db error', err.code ?? err.name))
  }
  const num = (name) => Number(process.env[name]) || undefined
  const strict = (name) => (process.env[name] === undefined ? undefined : Number(process.env[name])) // bad values reach the validators and warn
  createRelay({
    trustProxy: process.env.TRUST_PROXY === '1',
    db,
    maxVaults: num('MAX_VAULTS'),
    keepVersions: strict('CLOUD_KEEP_VERSIONS'),
    expireDays: strict('CLOUD_EXPIRE_DAYS'),
    maxEntriesPerIp: num('MAX_ENTRIES_PER_IP'),
    maxWaitsPerIp: num('MAX_WAITS_PER_IP'),
    maxConnections: num('MAX_CONNECTIONS'),
    migrateOnStart: true,
  }).listen(port)
  process.on('SIGTERM', () => process.exit(0))
}
