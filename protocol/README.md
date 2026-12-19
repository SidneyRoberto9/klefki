# Protocolo Klefki (v1 e v2)

Implementação de referência: `extension/src/protocol.ts`. Vetores comuns (TypeScript e Kotlin devem reproduzir byte a byte): `protocol/vectors.json`, gerado uma vez por `extension/scripts/make-vectors.mjs` (rodar de novo não muda nada: chaves, canal e IV são lidos do arquivo).

- **Chaves:** ECDH P-256 (não X25519; ver roteiro). Chave pública em formato não comprimido (65 bytes), base64url sem padding.
- **QR de pareamento:** `klefki://pair?v=1&r=<URL do repasse, percent-encoded>&c=<canal, 22 chars>&k=<chave pública da extensão>&n=<nome, ex. "Chrome · Linux">`.
- **Chave de sessão:** `HKDF-SHA256(ikm = ECDH(priv, pubOutro), salt = base64url-decode(canal) (16 bytes), info = "klefki/v1", 32 bytes)` → AES-256-GCM, tag de 128 bits.
- **Selar:** `blob = base64url(iv(12 aleatórios) ‖ ciphertext‖tag)`, `AAD = UTF-8("klefki/v1|" + canal + "|" + slot)`. Texto claro = JSON UTF-8.
- **Slot `pair`** (app → extensão): `blob = base64url(JSON {"v":1,"k":<pub do app>,"m":<selado({"t":"pair","n":<nome do aparelho>}) com slot "pair">})`. O nome do aparelho só aparece dentro de `m`. A extensão deriva a chave, abre `m`, exige `t === "pair"` e `n` string, e só então considera pareado, com `n` como nome do aparelho.
- **Slot `req`** (extensão → app): selado de `{"t":"req","id":<uuid v4>,"o":<origin da aba, ex. "https://github.com">,"ts":<epoch ms>}`.
- **Slot `res`** (app → extensão): selado de `{"t":"code","id":<id do pedido>,"c":"482913","ts":<epoch ms>}` ou `{"t":"reject","id":…,"r":"nomatch"|"expired"|"ignored","ts":…}`.
- **Consumo:** quem lê um slot o apaga (`DELETE`) depois de processar. Se faltam ≤ 3 s para o código expirar, o app espera o próximo período e envia o novo ("Enviando…").

## Esclarecimentos

- O texto claro de `m` é a string JSON exata de `pairPlain` em `vectors.json` (`{"t":"pair","n":"Pixel 8"}`), sem espaços, nessa ordem de chaves. `seal` aceita qualquer valor serializável em JSON.
- O canal é de 16 bytes aleatórios em base64url (22 caracteres), e é usado como salt do HKDF depois de decodificado.
- O texto claro de `req` e `res` é a string JSON exata de `reqJson` e `resJson` em `vectors.json`, sem espaços, na ordem de chaves mostrada.
- `vectors.json` traz também `pairPlain` e `pairM` (o selo de `pairPlain` no slot `pair` com o IV fixo) e o `pairBlob` completo, além de `sessionKeyHex`, `reqBlob`, `resBlob` e `pairUri`. Todos os selos do arquivo usam o mesmo IV fixo (`ivHex`); isso só vale para vetores de teste, nunca em uso real.
- Chaves privadas dos vetores são PKCS#8 em base64url; as públicas são os 65 bytes não comprimidos em base64url.
- O JSON do slot `pair` é serializado sem espaços, com as chaves nesta ordem: `{"v","k","m"}`; `pairJson` em `vectors.json` é o texto exato dentro de `pairBlob`.

## Protocolo v2

Negociado no pareamento; app e extensão novos falam v1 e v2, e uma sessão v1 já gravada continua v1 dos dois lados.

- **QR:** o mesmo da v1 com `&p=2` no fim (`pairUri` de `v2` em `vectors.json`). `p` é a versão mais alta que a extensão fala;
  ausente = 1. O `v` continua `1`: a v0.3.1 e a v0.4.0 do app recusam outro valor e ignoram parâmetros desconhecidos, então
  um app antigo lê o QR novo e pareia em v1. Um app novo responde v2 quando vê `p >= 2` e v1 sem ele.
- **Segredos:** do mesmo `ikm = ECDH(priv, pubOutro)` e `salt = canal`, com HKDF-SHA256 e rótulos separados:
  `key = HKDF(info = "klefki/v2/key", 32 bytes)` (AES-256-GCM), `route = HKDF(info = "klefki/v2/route", 32 bytes)` e
  `sas = HKDF(info = "klefki/v2/sas|" + pubExtensão + "|" + pubApp, 4 bytes)` lido como inteiro de 32 bits big-endian,
  `mod 1 000 000`, com zeros à esquerda (6 dígitos; as telas mostram `123 456`). As chaves públicas entram como as strings
  base64url do QR e do blob.
- **AAD:** `UTF-8("klefki/v2|" + canal + "|" + slot)`. Um blob v2 não abre como v1, e vice-versa.
- **Pareamento:**
  1. App → slot `pair` do canal do QR: `base64url(JSON {"v":2,"k":<pub do app>,"m":<selado v2 de {"t":"pair","n":<nome>}>})`.
     O app mostra o código e só segue depois de "Confirmar" ("Confira se o código no computador é o mesmo").
  2. A extensão abre `m`, mostra o mesmo código ("Confira se o código no celular é o mesmo", botões "Os códigos são
     iguais" e "Cancelar"), apaga o slot `pair` e espera, por até 60 s, o clique e o ack do celular no slot `res`. Nada é
     gravado ainda.
  3. Depois da confirmação, app → slot `res`: selado v2 de `{"t":"ack"}`. Ele espera o ack da extensão por até 60 s,
     contados pelo relógio.
  4. Com o clique e o ack do celular, extensão → slot `req`: selado v2 de `{"t":"ack"}`.
  5. O app lê o ack da extensão e o apaga do slot; só com o DELETE aceito ele grava o computador.
  6. A extensão olha o slot `req` (`wait=0`) uma vez por segundo, por até 8 s. Só quando ele está vazio (o celular levou o
     ack) ela grava a sessão. Senão ela apaga o próprio ack e mostra um QR novo, sem gravar nada.
  - **Cancelar:** qualquer lado avisa o outro com o selado v2 de `{"t":"cancel"}` no slot do outro: o app no `res` (no lugar
    do ack, também quando a espera do passo 3 acaba), a extensão no `req` ("Cancelar" ou fim dos 60 s do código). Quem lê
    um cancel para de esperar sem gravar nada; o app mostra "Pareamento cancelado." e a extensão, um QR novo. É melhor
    esforço: se o PUT falhar, o outro lado espera o próprio prazo.
  - **Tentar de novo:** depois de uma falha de rede, o app reusa o mesmo par de chaves para o mesmo QR, então o código não
    muda. Um QR novo gera chaves novas.
  - **Resposta v1 a um QR com `p=2`** (app anterior à v0.5.0): a extensão apaga o slot `pair` como na v1, mas só grava a
    sessão depois do clique em "Parear mesmo assim" ("Parear com <nome>?", com o aviso de que o pareamento não tem código
    de confirmação). "Cancelar" troca o QR. A sessão aparece no popup e nas opções como "sem código de confirmação".
  - **Reinício do service worker** com o código (ou a pergunta v1) na tela: o slot `pair` já foi apagado e o clique se
    perdeu, então a extensão começa um pareamento novo em vez de voltar ao QR antigo. Enquanto espera o clique ela mantém o
    worker acordado.
- **Canal por pedido:** o pedido número `i` (0, 1, 2…) usa o canal `base64url(HMAC-SHA256(route, "klefki/v2/ch|" + i)[0..16])`
  (22 caracteres), nos slots `req` e `res`, com o mesmo JSON da v1. O canal do QR não é mais usado depois do pareamento.
  A extensão guarda `seq` (próximo número) e `base` (o seguinte ao último respondido) e usa `min(seq, base + 1)`: um
  terceiro pedido seguido sem resposta reaproveita o canal do segundo. O app guarda `next` (o seguinte ao último que ele
  respondeu) e procura em `next - 1`, `next`, `next + 1`.
- **Revogação selada:**
  - Celular remove o computador: o app o esconde da lista e responde o próximo pedido dele com
    `{"t":"revoked","id":<id do pedido>,"ts":…}` no slot `res`; aí o apaga (ou depois de 30 dias sem pedido). A extensão
    apaga a sessão e mostra "O pareamento foi removido no celular".
  - Extensão desfaz o pareamento: manda `{"t":"revoked","ts":…}` no slot `req` do canal do próximo pedido e apaga a sessão.
    O app que abrir esse pedido apaga o computador e mostra "O pareamento foi removido no computador". O relay guarda o blob
    por 60 s: se o app não for aberto nesse minuto, o computador continua na lista dele até ser removido à mão.
- **Vetores:** o objeto `v2` de `vectors.json` (mesmas chaves, canal e IV da v1): `keyHex`, `routeHex`, `sas`, `pairUri`,
  `pairM`, `pairJson`, `pairBlob`, `ackJson`, `ackRes`/`ackReq` (no canal do QR), `channels` (pedidos 0, 1 e 2),
  `reqBlob`/`resBlob` (canal 0) e `revokedReqJson`/`revokedReqBlob`, `revokedResJson`/`revokedResBlob` (canal 1). Os
  campos da v1 não mudam.
