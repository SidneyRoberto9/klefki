# Compatibilidade de formatos

O cofre (`vault.bin`), o backup `.totp` e a cópia da nuvem guardam o mesmo JSON do cofre (`VaultCodec`). O número
`version` desse JSON diz qual esquema o gravou; hoje é `1` (`VaultCodec.CURRENT_VERSION`).

## Regra

1. **Todo campo novo no cofre sobe `VaultCodec.CURRENT_VERSION`**, mesmo com valor padrão. O decode é estrito: um app
   antigo que encontra um campo que não conhece não consegue abrir o cofre.
2. Junto com a versão nova, sobe o padrão de `Vault.version` e o decode passa a promover cofres antigos para ela, para
   que a regravação não saia com o número velho.
3. O app lê `version` **antes** do decode. Versão maior que a suportada vira "Atualize o app" (bloqueio, importação de
   `.totp` e nuvem), nunca "arquivo corrompido", e o arquivo não é tocado.
4. Tudo o que uma versão publicada gravou continua abrindo nas versões seguintes. O teste golden de `VaultCodecTest`
   guarda um cofre da v0.3.1 (esquema 1) byte a byte; ao subir a versão, acrescente um golden novo e mantenha o antigo.
5. O envelope do `.totp` tem a própria versão (`v`) e chaves fixadas em `BackupFileTest`. Campo novo opcional no
   envelope é tolerado pelas versões antigas (`ignoreUnknownKeys`); qualquer outra mudança sobe `v`.

## Limite

A v0.3.1 e anteriores não têm o portão no bloqueio nem no `.totp`: diante de um cofre de esquema 2, mostram "Não foi
possível abrir" (bloqueio) ou "Formatos aceitos: .totp e .json" (importação) em vez de "Atualize o app". Na nuvem a
v0.3.1 já dizia "versão mais nova". Só as versões a partir desta ficam protegidas.
