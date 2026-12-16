# Protocolo Klefki v1

Implementação de referência: `extension/src/protocol.ts`. Vetores comuns (TypeScript e Kotlin devem reproduzir byte a byte): `protocol/vectors.json`, gerado uma vez por `extension/scripts/make-vectors.mjs` (rodar de novo não muda nada: chaves, canal e IV são lidos do arquivo).

- **Chaves:** ECDH P-256 (não X25519; ver roteiro). Chave pública em formato não comprimido (65 bytes), base64url sem padding.
- **QR de pareamento:** `klefki://pair?v=1&r=<URL do repasse, percent-encoded>&c=<canal, 22 chars>&k=<chave pública da extensão>&n=<nome, ex. "Chrome · Linux">`.
- **Chave de sessão:** `HKDF-SHA256(ikm = ECDH(priv, pubOutro), salt = base64url-decode(canal) (16 bytes), info = "klefki/v1", 32 bytes)` → AES-256-GCM, tag de 128 bits.
- **Selar:** `blob = base64url(iv(12 aleatórios) ‖ ciphertext‖tag)`, `AAD = UTF-8("klefki/v1|" + canal + "|" + slot)`. Texto claro = JSON UTF-8.
- **Slot `pair`** (app → extensão, não selado por fora): `blob = base64url(JSON {"v":1,"k":<pub do app>,"n":<nome do aparelho>,"m":<selado("klefki-pair") com slot "pair">})`. A extensão deriva a chave, abre `m` e só então considera pareado.
- **Slot `req`** (extensão → app): selado de `{"t":"req","id":<uuid v4>,"o":<origin da aba, ex. "https://github.com">,"ts":<epoch ms>}`.
- **Slot `res`** (app → extensão): selado de `{"t":"code","id":<id do pedido>,"c":"482913","ts":<epoch ms>}` ou `{"t":"reject","id":…,"r":"nomatch"|"expired"|"ignored","ts":…}`.
- **Consumo:** quem lê um slot o apaga (`DELETE`) depois de processar. Se faltam ≤ 3 s para o código expirar, o app espera o próximo período e envia o novo ("Enviando…").

## Esclarecimentos

- O texto claro de `m` é o valor JSON string `"klefki-pair"`, ou seja, os 13 bytes UTF-8 de `JSON.stringify("klefki-pair")` (com aspas). `seal` aceita qualquer valor serializável em JSON.
- O canal é de 16 bytes aleatórios em base64url (22 caracteres), e é usado como salt do HKDF depois de decodificado.
- O texto claro de `req` e `res` é a string JSON exata de `reqJson` e `resJson` em `vectors.json`, sem espaços, na ordem de chaves mostrada.
- `vectors.json` traz também `pairM` (o selo de `"klefki-pair"` no slot `pair` com o IV fixo) e o `pairBlob` completo, além de `sessionKeyHex`, `reqBlob`, `resBlob` e `pairUri`. Todos os selos do arquivo usam o mesmo IV fixo (`ivHex`); isso só vale para vetores de teste, nunca em uso real.
- Chaves privadas dos vetores são PKCS#8 em base64url; as públicas são os 65 bytes não comprimidos em base64url.
- O JSON do slot `pair` é serializado sem espaços, com as chaves nesta ordem: `{"v","k","n","m"}`; `pairJson` em `vectors.json` é o texto exato dentro de `pairBlob`.
