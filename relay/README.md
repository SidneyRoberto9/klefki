# Klefki relay

A small HTTP relay that holds end-to-end encrypted blobs for a short time so two
Klefki devices can hand data to each other. It has no dependencies and runs on
plain Node.js. The server only sees encrypted blobs: it never logs bodies or
channel ids.

## Running

```bash
npm test     # run the unit tests (node --test)
npm start    # start the server on PORT (default 8080)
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
| `TRUST_PROXY` | unset (the Docker image sets `1`) | Set to `1` when the server sits behind a reverse proxy. The client IP is then taken from the first entry of `X-Forwarded-For`, which is used for rate limiting. |

## API

`channel` is 22 characters matching `^[A-Za-z0-9_-]{22}$` (128 random bits in
base64url). `slot` is `pair`, `req` or `res`.

| Route | Body | Responses |
|---|---|---|
| `PUT /v1/c/{channel}/{slot}` | `{"blob":"<base64url>"}`, ≤ 8192 bytes | `204`; `400` invalid channel/slot/body; `413` too large; `429`; `503` full |
| `GET /v1/c/{channel}/{slot}?wait={0..25}` | — | `200 {"blob":"…"}` as soon as there is a blob; `204` if nothing arrives in `wait` s |
| `DELETE /v1/c/{channel}/{slot}` | — | `204` |
| `GET /healthz` | — | `200 ok` |

Behaviour to know:

- The 8192-byte limit applies to the raw request body, so the blob string is at most 8181 base64url characters.
- Any other method on a valid route returns `400`. Error responses have an empty body.
- The rate limit is a fixed 60 s window per IP. `429` has no `Retry-After` header: back off and retry later.
- Clients should DELETE a blob after reading it.
- A blob is valid for 60 s from the last PUT.
- A GET does not delete the blob. The consumer calls DELETE when it is done.
- `wait` is capped at 25 seconds.
- Limits: 10 000 live entries, and 120 requests per minute per IP.
- CORS is open: `Access-Control-Allow-Origin: *`, methods `GET, PUT, DELETE, OPTIONS`, header `content-type`.

## Deployment

The production relay runs on Coolify at `https://relay.naofoibugfoifeature.com.br`, built from this
folder's Dockerfile, behind Coolify's proxy (so `TRUST_PROXY=1`).
