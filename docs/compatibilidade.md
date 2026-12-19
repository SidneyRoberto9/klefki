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
5. O envelope do `.totp` tem a própria versão (`v`) e chaves fixadas em `BackupFileTest`. Campo novo opcional no
   envelope é tolerado pelas versões antigas (`ignoreUnknownKeys`); qualquer outra mudança sobe `v`.

## Limite

Na mesma nuvem, um aparelho na v0.4.0 (ou v0.3.1) para de sincronizar assim que um aparelho na v0.5.0 envia o esquema
2: mostra "versão mais nova" e não sobrescreve nada até ser atualizado. A v0.5.0 só envia quando há mudança; abrir um
cofre do esquema 1 não envia nada.

A v0.3.1 e anteriores não têm o portão no bloqueio nem no `.totp`: diante de um cofre de esquema 2, mostram "Não foi
possível abrir" (bloqueio) ou "Formatos aceitos: .totp e .json" (importação) em vez de "Atualize o app". Na nuvem a
v0.3.1 já dizia "versão mais nova". Só as versões a partir desta ficam protegidas.
