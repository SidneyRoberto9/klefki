// Gera protocol/cloud-vectors.json: node tools/cloud-vectors.mjs > protocol/cloud-vectors.json
// Independente do Kotlin: só node:crypto e a lista BIP-39 em português.
import { createCipheriv, createHash, hkdfSync } from 'node:crypto'
import { readFileSync } from 'node:fs'

const list = readFileSync(new URL('../protocol/bip39-portuguese.txt', import.meta.url), 'utf8').trim().split('\n')
if (list.length !== 2048) throw new Error('lista BIP-39 deve ter 2048 palavras')

const b64u = (buf) => Buffer.from(buf).toString('base64url')
const derive = (root, info) => Buffer.from(hkdfSync('sha256', root, Buffer.alloc(0), `klefki/cloud/${info}`, 32))

const words = (root) => {
  const bits = [...root, createHash('sha256').update(root).digest()[0]].map((b) => b.toString(2).padStart(8, '0')).join('')
  return Array.from({ length: 12 }, (_, i) => list[parseInt(bits.slice(i * 11, i * 11 + 11), 2)])
}

const keys = (root) => {
  const vaultId = b64u(derive(root, 'id'))
  return {
    rootHex: root.toString('hex'),
    words: words(root),
    vaultId,
    writeToken: b64u(derive(root, 'write')),
    deleteToken: b64u(derive(root, 'delete')),
    encKeyHex: derive(root, 'enc').toString('hex'),
  }
}

const roots = [
  Buffer.alloc(16, 0x00),
  Buffer.alloc(16, 0xff),
  createHash('sha256').update('klefki cloud vector').digest().subarray(0, 16),
]

const seal = (root, version, iv, plain) => {
  const { vaultId } = keys(root)
  const cipher = createCipheriv('aes-256-gcm', derive(root, 'enc'), iv)
  cipher.setAAD(Buffer.from(`klefki/cloud|${vaultId}|${version}`))
  const ct = Buffer.concat([cipher.update(plain, 'utf8'), cipher.final(), cipher.getAuthTag()])
  return JSON.stringify({ v: 1, iv: b64u(iv), ct: b64u(ct) })
}

const iv = Buffer.from('000102030405060708090a0b', 'hex')
const plain = '{"accounts":[{"issuer":"Klefki","name":"sid"}]}'
const version = 7

console.log(
  JSON.stringify(
    {
      cases: roots.map(keys),
      blob: { rootHex: roots[2].toString('hex'), version, ivHex: iv.toString('hex'), plain, envelope: seal(roots[2], version, iv, plain) },
    },
    null,
    2,
  ),
)
