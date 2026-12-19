# Klefki relay

A small HTTP relay that holds end-to-end encrypted blobs. The channel routes
(`/v1/c/...`) keep them for a short time so two Klefki devices can hand data to
each other; they need nothing but Node.js. The vault routes (`/v1/vault/...`)
keep the encrypted cloud copy of a vault, with its last versions, in Postgres
(the only dependency is `pg`). The server only sees encrypted blobs: it never
logs bodies, tokens or full ids.

## Running

```bash
npm ci       # installs pg
npm test     # run the tests (node --test)
npm start    # start the server on PORT (default 8080)
```

The cloud tests need a Postgres and skip themselves (with a message) without one:

```bash
docker run --rm -d -p 55432:5432 -e POSTGRES_PASSWORD=t postgres:17
DATABASE_URL=postgres://postgres:t@localhost:55432/postgres npm test
```

With Docker:

```bash
docker build -t klefki-relay .
docker run -d --rm -p 127.0.0.1:18080:8080 --name klefki-relay klefki-relay
curl -s localhost:18080/healthz   # prints "ok"
```

The image runs as the non-root `node` user and has a health check on `/healthz`.

## Environment variables

| Variable | Default | Meaning |
|---|---|---|
| `PORT` | `8080` | Port the HTTP server listens on. |
| `DATABASE_URL` | unset | Postgres connection string. Without it the vault routes answer `503`; with it the tables are created or upgraded on start (additively, existing rows are kept; see Migration), retried every 30 s while the database is unreachable (the vault routes answer `503` until then; pairing keeps working). |
| `MAX_VAULTS` | `500` | Most vaults the server holds in total; a new one beyond that gets `507`. |
| `CLOUD_KEEP_VERSIONS` | `10` | Versions kept per vault, between `2` and `100` (out-of-range values are clamped, a non-number falls back to `10` with a warning). Older ones are deleted on each write. |
| `CLOUD_EXPIRE_DAYS` | `400` | A vault not read or written for this many days is deleted, with its versions. Checked hourly. Must be an integer of at least `30`; anything else logs a warning and uses `400`, so a typo never deletes vaults. |
| `MAX_ENTRIES_PER_IP` | `200` | Live pairing slots one IP may hold; more is `429`. |
| `MAX_WAITS_PER_IP` | `100` | Open long polls (`wait` > 0) one IP may hold; more is `429`. |
| `MAX_CONNECTIONS` | `2000` | `server.maxConnections`: sockets beyond it are closed at once, `/healthz` included (a health check is a new socket, so keep this above the real peak or the check fails when the relay is saturated; `/healthz` itself is exempt from the rate limit and per-IP caps). |
| `TRUST_PROXY` | unset (the Docker image sets `1`) | Set to `1` when the server sits behind a reverse proxy. The client IP is then taken from the **last** entry of `X-Forwarded-For` (the one the trusted proxy appends), which is used for rate limiting and the per-IP caps. Entries to its left are client-supplied and ignored. The proxy must append to, or replace, the header; if it passes the header through untouched, or the port is reachable without the proxy, a client can pick its own IP. |

## API

`channel` is 22 characters matching `^[A-Za-z0-9_-]{22}$` (128 random bits in
base64url). `slot` is `pair`, `req` or `res`.

| Route | Body | Responses |
|---|---|---|
| `PUT /v1/c/{channel}/{slot}` | `{"blob":"<base64url>"}`, ≤ 8192 bytes | `204`; `400` invalid channel/slot/body; `413` too large; `429`; `503` full |
| `GET /v1/c/{channel}/{slot}?wait={0..25}` | — | `200 {"blob":"…"}` as soon as there is a blob; `204` if nothing arrives in `wait` s |
| `DELETE /v1/c/{channel}/{slot}` | — | `204` |
| `GET /healthz` | — | `200 ok` |

### Vault routes

`id` and every token are base64url without padding, exactly 43 characters
(`^[A-Za-z0-9_-]{43}$`), else `400`. The server stores only `SHA-256` of the token
string (UTF-8 bytes) and compares in constant time. Every request carries
`Authorization: Bearer <token>`; missing or malformed is `401`. An unknown vault is
`404`; an existing vault with the wrong token is `401`.

| Route | Auth | Body | Responses |
|---|---|---|---|
| `PUT /v1/vault/{id}` + `If-Match: <n>` | write token | `{"blob":"<string>"}`; creation (`If-Match: 0`) also needs `"deleteToken":"<b64u>"` | `200 {"version":n+1}`; `409 {"version":current}` (stale, or `If-Match: 0` on an existing vault); `404` unknown vault with `If-Match` ≠ 0; `413` blob over 256 KiB; `429`; `507` |
| `GET /v1/vault/{id}` | write token | — | `200 {"version","blob","createdAt"}` (ms), or `404` |
| `GET /v1/vault/{id}/versions` | write token | — | `200 {"versions":[{"version","createdAt"}]}`, newest first (at most `CLOUD_KEEP_VERSIONS`) |
| `GET /v1/vault/{id}/versions/{n}` | write token | — | like `GET`, or `404` |
| `DELETE /v1/vault/{id}` | delete token | — | `204` (vault and all versions), `401`, `404`. The write token never deletes. |

Limits and retention:

- 256 KiB per blob (`413`), 60 writes per hour per vault and 5 new vaults per IP per 24 h (`429`; both kept in memory, so they reset on restart), `MAX_VAULTS` vaults (`507`).
- Retention runs on every write: the newest `CLOUD_KEEP_VERSIONS` versions are kept (default 10, so 2.5 MiB per vault at most). The app's "previous version" is the most recent one before the current.
- Expiry: a vault nobody reads or writes for `CLOUD_EXPIRE_DAYS` days is deleted. A read counts as access (recorded at most once a day per vault). Vaults that existed before the upgrade start their clock at the migration.
- The vault routes are not CORS-enabled: only the app calls them.

Channel routes:

Behaviour to know:

- The 8192-byte limit applies to the raw request body, so the blob string is at most 8181 base64url characters.
- Any other method on a valid route returns `400`. Error responses have an empty body.
- The rate limit is a fixed 60 s window per IP. `429` has no `Retry-After` header: back off and retry later.
- Clients should DELETE a blob after reading it.
- A blob is valid for 60 s from the last PUT.
- A GET does not delete the blob. The consumer calls DELETE when it is done.
- `wait` is capped at 25 seconds.
- Limits: 10 000 live entries in total, `MAX_ENTRIES_PER_IP` per IP, `MAX_WAITS_PER_IP` open long polls per IP (both `429`), and 120 requests per minute per IP. Many users behind one NAT share these per-IP numbers.
- CORS is open: `Access-Control-Allow-Origin: *`, methods `GET, PUT, DELETE, OPTIONS`, header `content-type`.

## Migration

On start the relay runs one idempotent transaction (guarded by a Postgres advisory lock, so two
instances starting together do not collide): `CREATE TABLE IF NOT EXISTS` for `vaults` and `versions`, then
`ALTER TABLE vaults ADD COLUMN IF NOT EXISTS last_access_at timestamptz NOT NULL DEFAULT now()`.
The `ALTER` runs only when the column is missing (it takes an exclusive table lock), and the migration sets `lock_timeout = 5s`, so a busy table makes it fail and retry (every 30 s) instead of stalling the running relay. It never rewrites or deletes rows; existing vaults get the migration time as their last access.
An older relay can still run against the upgraded table (the column has a default). Lowering
`CLOUD_KEEP_VERSIONS` prunes surplus versions at the next write of each vault.

## Deployment

The production relay runs on Coolify at `https://relay.naofoibugfoifeature.com.br`, built from this
folder's Dockerfile, behind Coolify's proxy (so `TRUST_PROXY=1`). Set `DATABASE_URL` to the
Postgres in the same Coolify project to turn the vault routes on.
