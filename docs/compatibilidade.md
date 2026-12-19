# Compatibilidade de formatos

O cofre (`vault.bin`), o backup `.totp` e a cópia da nuvem guardam o mesmo JSON do cofre (`VaultCodec`). O número
`version` desse JSON diz qual esquema o gravou; hoje é `2` (`VaultCodec.CURRENT_VERSION`).

## Esquemas

| Esquema | Versões do app | O que mudou |
|---|---|---|
| 1 | até a v0.4.0 | — |
| 2 | v0.5.0 | `pinned` e `pinnedUpdatedAt` por conta (fixar no topo, com carimbo próprio na fusão); contas TOTP com 6 a 10 dígitos e período de 15 a 120 s; lixeira: `trash` no cofre e `trashUpdatedAt` por conta (entrar e sair dela tem carimbo próprio; some 90 dias depois, virando marca de apagado) |

**Esquema 2 = v0.5.0.** Até a v0.5.0 ser publicada, todo campo novo dessa versão (lixeira, cabeçalho) entra no esquema 2
e no golden dele; depois dela, campo novo é esquema 3.

As contas com dígitos ou período fora de 6/8 e 30/60 só existem a partir do esquema 2, então um app antigo nunca as
descarta em silêncio: ele recusa o cofre inteiro como "versão mais nova" (regra 3).

## Regra

1. **Todo campo novo no cofre sobe `VaultCodec.CURRENT_VERSION`**, mesmo com valor padrão. O decode é estrito: um app
   antigo que encontra um campo que não conhece não consegue abrir o cofre.
2. Junto com a versão nova, sobe o padrão de `Vault.version` e o decode passa a promover cofres antigos para ela, para
   que a regravação não saia com o número velho.
3. O app lê `version` **antes** do decode. Versão maior que a suportada vira "Atualize o app" (bloqueio, importação de
   `.totp` e nuvem), nunca "arquivo corrompido", e o arquivo não é tocado.
4. Tudo o que uma versão publicada gravou continua abrindo nas versões seguintes. Os testes golden de `VaultCodecTest`
   guardam um cofre de cada esquema byte a byte: o da v0.3.1 (esquema 1), que precisa abrir promovido ao esquema atual
   sem perder valor, e o da v0.5.0 (esquema 2), que precisa voltar aos mesmos bytes. Ao subir a versão, acrescente um
   golden novo e mantenha os antigos.
5. O envelope do `.totp` tem a própria versão (`v`) e as chaves dele ficam fixadas no golden de `BackupFileTest`. Chave
   nova no envelope, opcional ou não, sobe `v` e muda esse golden: uma versão antiga a ignoraria (`ignoreUnknownKeys`),
   mas a AAD só cobre `format|v|kdf|iter|salt`, então a chave nova não seria autenticada.

## Cifra dos arquivos

| Arquivo | Até a v0.4.0 | A partir da v0.5.0 |
|---|---|---|
| `vault.bin` | `IV(12) ‖ AES-256-GCM(json)`, sem AAD | `"KLFV" ‖ 0x01 ‖ IV(12) ‖ AES-256-GCM(json)`, com os 5 bytes do cabeçalho como AAD |
| `.totp` | envelope `"v":1`, sem AAD; senha nos bytes como foi digitada | envelope `"v":2`, com `klefki-backup\|2\|PBKDF2-SHA256\|600000\|<salt>` como AAD; senha em NFC |
| nuvem | envelope `"v":1`, AAD `klefki/cloud\|<vaultId>\|<versão>` | igual (não mudou) |

- A leitura abre os dois formatos. Um cabeçalho trocado ou cortado falha na autenticação (no `.totp`, aparece como
  "Senha incorreta"). Os testes guardam arquivos reais gravados pelo código da v0.4.0 (`AndroidSecureStoreTest`,
  `BackupFileTest`).
- Senha do `.totp`: a leitura tenta NFC, depois como foi digitada, depois NFD, então um arquivo antigo feito com "ç" ou
  "ã" decompostos por outro teclado continua abrindo. Senha só com ASCII custa uma tentativa só.
- O envelope da nuvem ficou em `"v":1`: a AAD dele já amarra o cofre e a versão no servidor, e os aparelhos na v0.4.0 e
  na v0.3.1 tratam um `"v"` maior como "versão mais nova" (`NewerEnvelope` → `CloudFormatTooNew`), o mesmo aviso que o
  esquema 2 já dá. Fica para quando o envelope precisar mudar por outro motivo.

## Limite

Na mesma nuvem, um aparelho na v0.4.0 (ou v0.3.1) para de sincronizar assim que um aparelho na v0.5.0 envia o esquema
2: mostra "versão mais nova" e não sobrescreve nada até ser atualizado. A v0.5.0 só envia quando há mudança; abrir um
cofre do esquema 1 não envia nada.

A v0.3.1 e anteriores não têm o portão no bloqueio nem no `.totp`: diante de um cofre de esquema 2, mostram "Não foi
possível abrir" (bloqueio) ou "Formatos aceitos: .totp e .json" (importação) em vez de "Atualize o app". Na nuvem a
v0.3.1 já dizia "versão mais nova". Só as versões a partir desta ficam protegidas.

Um `.totp` da v0.5.0 (`"v":2`) aberto na v0.4.0 ou na v0.3.1 mostra "versão mais nova". Já o `vault.bin` da v0.5.0 não
abre num app mais velho instalado por cima (só com `adb install -d`; o Android não volta versão sem apagar os dados): o
cabeçalho faz a v0.4.0 tratá-lo como cofre ilegível, e o arquivo só vai para a quarentena se o usuário restaurar por
cima.
