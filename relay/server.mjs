import http from 'node:http'
import { fileURLToPath } from 'node:url'
import { createCloud, migrate } from './cloud.mjs'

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
  ratePerMin = 120,
  trustProxy = false,
  now = Date.now,
  db,
  maxVaults,
  migrateOnStart = false,
  retryMs = 30_000,
} = {}) {
  // With migrateOnStart the vault routes answer 503 until the tables exist; a database that is down never stops pairing.
  let cloud = db && !migrateOnStart ? createCloud({ db, maxVaults, now }) : null
  let retry
  const prepare = () =>
    migrate(db).then(
      () => {
        cloud = createCloud({ db, maxVaults, now })
      },
      (err) => {
        console.error('migrate error', err?.code ?? err?.name)
        retry = setTimeout(prepare, retryMs)
      },
    )
  const entries = new Map() // "channel/slot" -> { blob, exp }
  const waiters = new Map() // "channel/slot" -> Set<{ res, timer }>
  const hits = new Map() // ip -> { count, start }

  const live = (key) => {
    const e = entries.get(key)
    if (e && e.exp <= now()) {
      entries.delete(key)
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

    const fwd = trustProxy && req.headers['x-forwarded-for']?.split(',')[0].trim()
    const ip = fwd || req.socket.remoteAddress
    if (limited(ip)) return send(res, 429)

    if (pathname.startsWith('/v1/vault/')) {
      return cloud ? cloud(req, res, send, ip, pathname) : send(res, 503)
    }

    const m = /^\/v1\/c\/([^/]+)\/([^/]+)$/.exec(pathname)
    if (!m || !CHANNEL.test(m[1]) || !SLOTS.has(m[2])) return send(res, 400)
    const key = `${m[1]}/${m[2]}`

    if (req.method === 'DELETE') {
      entries.delete(key)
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
        if (!live(key) && entries.size >= maxEntries) return send(res, 503)
        entries.set(key, { blob, exp: now() + ttlMs })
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
      const w = { res }
      const leave = () => {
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

  // ponytail: full scan every 10 s; fine at 10k entries.
  const sweep = setInterval(() => {
    const t = now()
    for (const [k, e] of entries) if (e.exp <= t) entries.delete(k)
    for (const [ip, h] of hits) if (t - h.start >= 60_000) hits.delete(ip)
  }, 10_000)
  sweep.unref()
  if (db && migrateOnStart) prepare()

  const close = server.close.bind(server)
  server.close = (cb) => {
    clearInterval(sweep)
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
  const maxVaults = Number(process.env.MAX_VAULTS) || undefined
  createRelay({ trustProxy: process.env.TRUST_PROXY === '1', db, maxVaults, migrateOnStart: true }).listen(port)
  process.on('SIGTERM', () => process.exit(0))
}
