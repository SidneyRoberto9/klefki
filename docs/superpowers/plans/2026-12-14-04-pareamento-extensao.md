# Klefki · Plano 4: pareamento, extensão do navegador e pedido no app

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A extensão (Chrome, Edge, Firefox) detecta o campo de TOTP, pareia com o app por QR e preenche o código que o app envia ao ser aberto, pelo repasse, cifrado de ponta a ponta.

**Architecture:** Protocolo único implementado duas vezes (TypeScript na extensão, Kotlin em `shared/`), amarrado por vetores de teste comuns em `protocol/vectors.json`. Extensão MV3 em TypeScript compilada com esbuild para `extension/dist/chrome` e `extension/dist/firefox`. No app, `RelayClient` (Ktor) + `RequestHandler` rodam logo depois do desbloqueio.

**Tech Stack:** TypeScript, esbuild, WebCrypto, `node:test` + linkedom (testes de DOM), Playwright (Chrome real na máquina `sid`), Ktor client (OkHttp no Android, Darwin no iOS), cryptography-kotlin.

**Spec:** `docs/superpowers/specs/2026-12-14-pc-autofill-ios-design.md`; `DESIGN.md` (decisão 2026-12-14 sobre envio automático e domínio inteiro); guia `ios-e-extensao`; frames 6.7, 6.8, 6.10, 7.1–7.5, 8.1–8.5 do roteiro. Depende dos planos 1, 2 e 3 (endereço do repasse).

## Global Constraints

- npm. Commits via `auto-commit`. Playwright só na máquina `sid` (`ssh sid`, Chrome de lá, ambiente gráfico `XDG_RUNTIME_DIR=/run/user/1000 WAYLAND_DISPLAY=wayland-0 DISPLAY=:0 XDG_SESSION_TYPE=wayland`, node em `~/.nvm/versions/node/v24.13.0/bin/node`); repasse local exposto com `ssh -o ExitOnForwardFailure=yes -R 18080:localhost:18080 sid …` (nunca a porta 5173).
- Antiobjetivos: o código só entra se a aba continua na mesma origem do pedido; o repasse nunca vê nada legível; a extensão nunca envia o formulário.
- Pedido vale 60 s a partir de `ts` da extensão; aceitar até 30 s de `ts` no futuro (relógios diferentes); fora disso, "Pedido expirou".
- O domínio do pedido aparece sempre inteiro no app (quebra linha, nunca reticências).
- Envio automático só quando exatamente uma conta corresponde ao site; várias → escolher (lembra a última por site); nenhuma → aviso neutro + "Ignorar pedido" como ação primária.

## Protocolo v1 (decidido aqui)

- **Chaves:** ECDH P-256 (não X25519; ver roteiro). Chave pública em formato não comprimido (65 bytes), base64url sem padding.
- **QR de pareamento:** `klefki://pair?v=1&r=<URL do repasse, percent-encoded>&c=<canal, 22 chars>&k=<chave pública da extensão>&n=<nome, ex. "Chrome · Linux">`.
- **Chave de sessão:** `HKDF-SHA256(ikm = ECDH(priv, pubOutro), salt = base64url-decode(canal) (16 bytes), info = "klefki/v1", 32 bytes)` → AES-256-GCM, tag de 128 bits.
- **Selar:** `blob = base64url(iv(12 aleatórios) ‖ ciphertext‖tag)`, `AAD = UTF-8("klefki/v1|" + canal + "|" + slot)`. Texto claro = JSON UTF-8.
- **Slot `pair`** (app → extensão, não selado por fora): `blob = base64url(JSON {"v":1,"k":<pub do app>,"n":<nome do aparelho>,"m":<selado("klefki-pair") com slot "pair">})`. A extensão deriva a chave, abre `m` e só então considera pareado.
- **Slot `req`** (extensão → app): selado de `{"t":"req","id":<uuid v4>,"o":<origin da aba, ex. "https://github.com">,"ts":<epoch ms>}`.
- **Slot `res`** (app → extensão): selado de `{"t":"code","id":<id do pedido>,"c":"482913","ts":<epoch ms>}` ou `{"t":"reject","id":…,"r":"nomatch"|"expired"|"ignored","ts":…}`.
- **Consumo:** quem lê um slot o apaga (`DELETE`) depois de processar. Se faltam ≤ 3 s para o código expirar, o app espera o próximo período e envia o novo ("Enviando…").
- **Correspondência conta × site:** domínio registrável da origem (eTLD+1 com tabela curta de sufixos de duas partes: `com.br, net.br, org.br, gov.br, co.uk, org.uk, ac.uk, com.au, co.jp, com.mx, com.ar`) → primeiro rótulo (`github.com` → `github`). Uma conta corresponde se a escolha lembrada para esse domínio for ela, ou se o emissor normalizado (minúsculo, sem acentos, espaços e pontuação) for igual ao rótulo ou a um apelido da tabela `aliases` (`aws → amazon`, `microsoft → live, microsoftonline, outlook`, `google → youtube`, `x → twitter`). `// ponytail: tabela curta; trocar pela Public Suffix List se aparecer site errado.`

## Review Focus

- Aba muda de site (ou recarrega em outra origem) entre o pedido e a resposta: nada é preenchido e o popup mostra "Código não preenchido" (7.4).
- Duas abas pedindo código ao mesmo tempo: só o pedido mais recente vale; o anterior é cancelado no popup.
- Site com 6 campos de um dígito cada (OTP dividido): a extensão preenche dígito a dígito disparando `input` em cada um.
- Celular abre o app 70 s depois do pedido: app mostra 8.5 "Pedido expirou" e não envia; extensão mostra "Pedido expirou".
- Repasse fora do ar: popup mostra "Sem conexão com o repasse" com "Tentar de novo"; o app não trava a lista esperando o repasse (timeout de 5 s no pedido pendente).

---

### Task 1: Protocolo em TypeScript + vetores comuns

**Files:**
- Create: `extension/package.json` (dev: `typescript`, `esbuild`, `linkedom`, biblioteca de QR pequena sem dependências — escolher via Context7, ex. `uqr`), `extension/tsconfig.json`, `extension/src/protocol.ts`, `extension/test/protocol.test.ts`, `extension/scripts/make-vectors.mjs`, `protocol/vectors.json`, `protocol/README.md` (o protocolo acima, copiado)

**Interfaces:**
- Produces (`protocol.ts`): `generateKeyPair(): Promise<CryptoKeyPair>`; `exportPublic(k: CryptoKey): Promise<string>`; `importPublic(b64: string): Promise<CryptoKey>`; `deriveSessionKey(priv: CryptoKey, peerPub: CryptoKey, channel: string): Promise<CryptoKey>`; `seal(key: CryptoKey, channel: string, slot: Slot, plaintext: object, iv?: Uint8Array): Promise<string>`; `open<T>(key: CryptoKey, channel: string, slot: Slot, blob: string): Promise<T>`; `newChannel(): string`; `pairUri(p: {relay: string, channel: string, pub: string, name: string}): string`; `parsePairUri(uri: string): PairInfo`; `type Slot = "pair" | "req" | "res"`.
- `vectors.json`: chaves privadas fixas (PKCS#8 base64) da extensão e do app, canal fixo, IV fixo, e os resultados esperados (`sessionKeyHex`, blobs selados de um `req` e de um `res`, `pairUri`).
- [ ] **Step 1:** Escrever `make-vectors.mjs` (gera `vectors.json` uma vez com WebCrypto do Node) e os testes: `seal` com o IV fixo reproduz o blob do vetor; `open` do vetor devolve o objeto; `open` com AAD de outro slot lança; `parsePairUri(pairUri(x))` devolve `x`; canal tem 22 caracteres base64url.
- [ ] **Step 2:** `cd extension && npm test` → FAIL. **Step 3:** Implementar. **Step 4:** PASS. **Step 5:** Commit.

### Task 2: Protocolo em Kotlin

**Files:**
- Create: `shared/src/commonMain/kotlin/dev/sid/klefki/pairing/{PairingCrypto.kt,PairUri.kt,Messages.kt}`
- Test: `shared/src/commonTest/kotlin/dev/sid/klefki/pairing/PairingCryptoTest.kt` (lê `protocol/vectors.json`)

**Interfaces:**
- Produces: `object PairingCrypto { suspend fun generateKeyPair(): EcKeyPair; suspend fun deriveSessionKey(priv, peerPubB64: String, channel: String): ByteArray; suspend fun seal(key: ByteArray, channel: String, slot: Slot, json: String, iv: ByteArray? = null): String; suspend fun open(key: ByteArray, channel: String, slot: Slot, blob: String): String }`; `data class PairInfo(relay: String, channel: String, extensionPub: String, name: String)` com `PairUri.parse(uri): Result<PairInfo>`; `@Serializable` `RequestMsg(t, id, o, ts)`, `ResponseMsg(t, id, c?, r?, ts)`, `PairMsg(v, k, n, m)`.
- [ ] **Step 1: Testes:** com as chaves do vetor (PKCS#8), `deriveSessionKey` dá `sessionKeyHex`; `open` dos blobs do vetor devolve os mesmos JSON; `seal` com o IV do vetor reproduz o blob; `PairUri.parse` do `pairUri` do vetor; URI sem `c` → falha.
- [ ] **Step 2:** FAIL. **Step 3:** Implementar. **Step 4:** PASS. **Step 5:** Commit.

### Task 3: Cliente do repasse, computadores e correspondência no app

**Files:**
- Create: `shared/src/commonMain/kotlin/dev/sid/klefki/pairing/{RelayClient.kt,DomainMatch.kt,RequestHandler.kt}`
- Modify: `model/Vault.kt` (`computers: List<Computer> = emptyList()`, `siteChoices: Map<String, String> = emptyMap()`), `backup/BackupFile.kt` (backup **não** leva `computers` nem `siteChoices`: parear de novo é exigido)
- Test: `shared/src/commonTest/.../pairing/DomainMatchTest.kt`, `.../pairing/RequestHandlerTest.kt` (repasse falso em memória), `shared/src/androidHostTest/.../pairing/RelayIntegrationTest.kt` (sobe `node relay/server.mjs` com `PORT` livre)

**Interfaces:**
- Produces:
  - `@Serializable data class Computer(val channel: String, val name: String, val relay: String, val sessionKeyB64: String, val pairedAt: Long, val lastRequestAt: Long? = null)`
  - `interface RelayClient { suspend fun put(relay: String, channel: String, slot: Slot, blob: String); suspend fun get(relay: String, channel: String, slot: Slot, waitSeconds: Int): String?; suspend fun delete(relay: String, channel: String, slot: Slot) }` e `KtorRelayClient(httpClient)`.
  - `object DomainMatch { fun registrableDomain(origin: String): String?; fun candidates(origin: String, accounts: List<Account>, siteChoices: Map<String, String>): List<Account> }`
  - `class RequestHandler(repo, relay: RelayClient, clock: () -> Long) { suspend fun pending(): List<PendingRequest>; suspend fun send(req: PendingRequest, account: Account): SendResult; suspend fun reject(req: PendingRequest, reason: String) ; suspend fun pair(info: PairInfo, deviceName: String): PairResult }` — `pair` faz `PUT pair` e consulta `get(pair, wait = 0)` a cada 1 s: slot sumiu (a extensão consumiu e apagou) → `PairResult.Paired(computer)` e grava no cofre; ainda lá depois de 10 s → `delete` e `PairResult.Expired` — `pending()` busca `req` de cada computador com `wait = 0` e timeout total de 5 s; `PendingRequest(computer, msg, site: String, expired: Boolean, candidates: List<Account>)`.
- [ ] **Step 1: Testes:**
  - `registrableDomain("https://accounts.google.com") == "google.com"`, `("https://login.itau.com.br") == "itau.com.br"`, `("http://localhost:8000") == "localhost"`.
  - Contas `GitHub/sid` e `Google/a`, `Google/b`: origem `https://github.com` → 1 candidata; `https://accounts.google.com` → 2; com `siteChoices["google.com"] = b.id` → só `b`; `https://signin.aws.amazon.com` com conta `AWS` → 1.
  - `pending()` com `ts` 61 s atrás → `expired = true`; com `ts` 31 s no futuro → expirado também.
  - `send` com 2 s restantes no período espera o próximo período (relógio falso) e envia o código novo; apaga o `req`.
  - Integração: `pair()` contra o repasse real local + um "pareamento de extensão" simulado com `PairingCrypto` que lê e apaga `pair` → `Paired` e as duas pontas chegam à mesma chave; sem ninguém lendo → `Expired` em 10 s (relógio do teste acelerado).
- [ ] **Step 2:** FAIL. **Step 3:** Implementar. **Step 4:** PASS. **Step 5:** Commit.

### Task 4: Telas do app — computadores e parear (6.7, 6.8, 6.10)

**Files:**
- Create: `shared/src/commonMain/kotlin/dev/sid/klefki/ui/screens/computers/{ComputersScreen.kt,PairScreen.kt,ComputersState.kt}`; Modify: `SettingsScreen.kt` (entrada "Computadores pareados"), `AppState.kt` (rotas `PairedComputers`, `PairComputer`)
- Test: `shared/src/commonTest/.../computers/ComputersStateTest.kt`, `shared/src/androidHostTest/.../computers/ComputersScreenTest.kt`

**Interfaces:**
- Consumes: `RequestHandler.pair`, `QrScannerView`, `CameraAccess`, `PairUri`.
- Produces: lista com nome, "Pareado em …" e último pedido; remover pede confirmação ("Remover Notebook · Chrome?") e apaga o computador (a extensão descobre no próximo pedido sem resposta); QR que não é `klefki://pair` → "Este QR não é de uma extensão Klefki"; `PairResult.Expired` (a extensão fechou o popup ou trocou o QR, que expira em 5 min) → "QR expirado. Abra o popup da extensão de novo." (usar o texto do frame 6.10 se for diferente).
- [ ] **Step 1: Testes:** cada estado de 6.10; capturas 6.7, 6.8 e colunas de 6.10.
- [ ] **Step 2:** FAIL. **Step 3:** Implementar. **Step 4:** PASS + comparar com `26kqmL_IX_`, `I_n2Uoydyt`, `oGjuVDxVAz`. **Step 5:** Commit.

### Task 5: Pedido do computador no app (8.1–8.5)

**Files:**
- Create: `shared/src/commonMain/kotlin/dev/sid/klefki/ui/screens/request/{RequestSheet.kt,RequestState.kt}`; Modify: `AppState.kt` (depois de `Success` no desbloqueio, chama `RequestHandler.pending()` em paralelo à lista; se houver pedido, abre a folha)
- Test: `shared/src/commonTest/.../request/RequestStateTest.kt`, `shared/src/androidHostTest/.../request/RequestSheetTest.kt`

**Interfaces:**
- Consumes: `RequestHandler`, `DomainMatch`, componente `RequestHeader` do Doop (`cmhgbm5v6m`).
- Produces: 1 candidata → "Enviando…" → "Enviado" e fecha em 1,2 s; várias → lista para escolher, a última usada marcada, e grava `siteChoices`; nenhuma → banner info neutro + "Ignorar pedido" primário e "Escolher conta" secundário; expirado → 8.5 e `reject("expired")`.
- [ ] **Step 1: Testes:** cada caminho acima com relógio e repasse falsos; o domínio longo quebra linha (nunca reticências) na captura; capturas 8.1–8.5.
- [ ] **Step 2:** FAIL. **Step 3:** Implementar. **Step 4:** PASS + comparar com `nfGWeCgwQB`, `jAauF6OFnu`, `X-hSc-8D6i`, `GPcsOOUF9w`, `291az1eSZ8`. **Step 5:** Commit.

### Task 6: Extensão — service worker, popup e pareamento (7.2, 7.4)

**Files:**
- Create: `extension/manifest.base.json`, `extension/scripts/build.mjs` (gera `dist/chrome` com `background.service_worker` e `dist/firefox` com `background.scripts` + `browser_specific_settings.gecko.id = "klefki@sid.dev"`), `extension/src/background.ts`, `extension/src/store.ts` (IndexedDB: par de chaves não extraível, chave de sessão, canal, nome do aparelho, endereço do repasse), `extension/src/popup/{popup.html,popup.ts,popup.css}`, `extension/src/options/{options.html,options.ts}`, `extension/icons/` (copiar de `brand/logo/final/extension/`)
- Test: `extension/test/background.test.ts` (estado do pareamento com `fetch` falso)

**Interfaces:**
- Consumes: `protocol.ts`.
- Produces: mensagens internas `{type:"pair:start"}`, `{type:"request", tabId, origin}`, `{type:"request:cancel"}`, `{type:"state"}` → `PopupState = "unpaired" | "pairing" | "idle" | "waiting" | "filled" | "expired" | "nomatch" | "notfilled" | "nofield" | "offline"` (um por estado do frame 7.4, textos literais de lá); ponto no ícone: `chrome.action.setBadgeText({text:" "})` com accent (`#A970FF`) em `waiting` e ok (`#5FC98A`) em `filled`. Popup e opções em JetBrains Mono e tokens do app (CSS com as mesmas variáveis de cor). QR de pareamento expira em 5 min (gera canal novo).
- [ ] **Step 1: Testes:** `pair:start` gera canal de 22 chars e começa long-poll em `pair`; blob de pareamento válido → estado `idle` com o nome do aparelho; `m` inválido → continua `pairing`; `request` com repasse fora → `offline`; resposta `reject nomatch` → `nomatch`; 60 s sem resposta → `expired`.
- [ ] **Step 2:** FAIL. **Step 3:** Implementar. **Step 4:** PASS e `npm run build` gera os dois `dist/` com manifest válido (`npx web-ext lint -s dist/firefox` sem erro). **Step 5:** Commit.

### Task 7: Extensão — detectar o campo, chip e preencher (7.1, 7.3, 7.5)

**Files:**
- Create: `extension/src/content/{detect.ts,chip.ts,fill.ts,content.ts}`
- Test: `extension/test/detect.test.ts`, `extension/test/fill.test.ts` (linkedom)

**Interfaces:**
- Produces: `findOtpField(doc: Document): HTMLInputElement | HTMLInputElement[] | null` — prioridade: `autocomplete="one-time-code"`; depois `name/id/placeholder/aria-label/label` contendo `otp|totp|2fa|mfa|code|código|token|verification|verificação` **e** (`maxlength` 6–8 ou `inputmode=numeric` ou `type=tel|number|text` curto); grupo de 6 ou 8 inputs de `maxlength=1` vizinhos → array. Ignora `type=password` de login e campos invisíveis. `fill(target, code)` define `value` (via setter nativo do protótipo, para React) e dispara `input` + `change` (dígito a dígito no array); nunca `submit`. Chip em shadow DOM ancorado ao campo, estados `detected | filled | other` (textos do frame 7.5).
- [ ] **Step 1: Testes:** página com `autocomplete=one-time-code` → acha; `name="otp" maxlength=6` → acha; campo de senha → não acha; 6 inputs de 1 dígito → array de 6; `fill` dispara 1 `input` e 1 `change` e nenhum `submit` no formulário; com array, cada caixa recebe 1 dígito.
- [ ] **Step 2:** FAIL. **Step 3:** Implementar; `content.ts` avisa o background ao detectar e só preenche se `location.origin` for igual à origem do pedido (checagem dupla: background confere `tabs.get(tabId).url` também). **Step 4:** PASS. **Step 5:** Commit.

### Task 8: Ponta a ponta no Chrome real

**Files:**
- Create: `extension/test/e2e/{fake-phone.mjs,otp-page.html,e2e.spec.mjs}`

- [ ] **Step 1:** Repasse local (`node relay/server.mjs`, `PORT=18080`) + túnel reverso para `sid`; copiar `extension/dist/chrome` e os arquivos de e2e para a máquina `sid` (diretório temporário); `fake-phone.mjs` usa `protocol.ts` compilado para fazer o papel do app (lê o `pairUri` exposto pelo popup em `data-pair-uri`, pareia, responde pedidos com um código fixo).
- [ ] **Step 2:** Cenários no Chrome de `sid` com a extensão carregada (`--load-extension`): pareia; página `otp-page.html` (servida por um servidor estático local tunelado) pede código → campo recebe `482913` e o popup mostra "Preenchido"; navegar para outra origem antes da resposta → campo vazio e "Código não preenchido"; resposta `nomatch` → popup "O celular não tem conta para …". Capturas do popup comparadas com `5sw_wNdGZc`.
- [ ] **Step 3:** Ajustar até passar; Commit.

### Task 9: Verificação do plano

- [ ] **Step 1:** `cd extension && npm test && npm run build`; `cd relay && npm test`; `./gradlew :shared:testAndroidHostTest :androidApp:assembleRelease` → tudo verde.
- [ ] **Step 2:** Revisor novo (modelo mais capaz) revisa o diff contra o protocolo, os antiobjetivos e o Review Focus (atenção especial a: origem conferida antes de preencher, nada legível no repasse, chave privada não extraível).
- [ ] **Step 3:** Commit das correções.
- [ ] **Step 4 (parada do loop):** usuário instala o APK novo e a extensão (`dist/chrome` como "carregar sem compactação"), pareia com o repasse do Coolify e testa num site real. Falhas viram tarefas de correção.
