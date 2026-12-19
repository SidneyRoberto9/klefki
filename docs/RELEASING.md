# Como publicar uma versão

Uma versão é uma tag `vX.Y.Z` na `main`. O workflow `.github/workflows/release.yml` faz o resto.

## Antes da tag

1. A `main` está verde no CI (app, extensão e relay). O release chama o mesmo CI e só segue se ele passar.
2. Mova as entradas de "Unreleased" do [CHANGELOG.md](../CHANGELOG.md) para a nova versão, com a data. Essa seção
   vira o texto da release (`tools/release-notes.sh X.Y.Z` mostra como fica); sem ela o workflow falha.
3. **Se a versão muda o relay** (rotas, retenção, limites), faça o deploy do relay primeiro e confira `/healthz`
   (deve responder `ok`). Os clientes novos podem depender do relay novo; o relay novo sempre atende os clientes antigos. O relay
   publicado roda no Coolify, construído do `relay/Dockerfile`, com `DATABASE_URL` do Postgres do mesmo projeto.

## Cortar a versão

```bash
git tag -a vX.Y.Z -m "vX.Y.Z"
git push origin vX.Y.Z
```

Uma regra do repositório impede mover ou apagar uma tag `v*` já enviada: se a versão saiu errada, publique outra.

O workflow `release.yml`, ao ver a tag, tem três etapas:

1. `ci`: chama o `ci.yml` (`workflow_call`) com todos os testes (app com Kover, `assembleRelease` e `lintRelease`,
   extensão, relay com Postgres). Falha aqui bloqueia a release. O job `ios` é informativo e não bloqueia.
2. `build`: deriva a versão da tag (precisa ser `X.Y.Z`, senão falha), decodifica o keystore, gera os APKs assinados
   (`arm64-v8a`, `armeabi-v7a`, `x86_64`) com `KLEFKI_REQUIRE_RELEASE_KEY=true` (sem chave de release o build falha) e
   confere o certificado SHA-256 contra `EXPECTED_CERT_SHA256`. Gera as extensões de Chrome e Firefox com a versão no
   manifesto, junta o `mapping.txt` do R8 como `klefki-X-mapping.txt` e gera `SHA256SUMS.txt`. Tudo sai como artefato
   `klefki-X`.
3. `publish` (só com tag): baixa os artefatos `klefki-*`, gera a atestação de proveniência
   (`actions/attest-build-provenance`) e cria a release no GitHub com a seção do CHANGELOG seguida
   da lista de PRs (`--generate-notes`).

Para só testar o build sem publicar, rode o workflow à mão (`workflow_dispatch`) informando a versão, sem o `v`: os
arquivos ficam como artefato e nenhuma release é criada. Se o `dispatch` for feito com uma tag como ref, o `publish`
roda e a release é criada.

## Segredos do repositório

Só os nomes; os valores ficam em `Settings > Secrets and variables > Actions` e nunca entram no repositório.

| Nome | Para quê |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | O keystore de release (PKCS12), em base64. |
| `ANDROID_KEYSTORE_PASSWORD` | Senha do keystore. |
| `ANDROID_KEY_ALIAS` | Alias da chave de assinatura. |
| `ANDROID_KEY_PASSWORD` | Senha da chave. |

O certificado esperado está em `EXPECTED_CERT_SHA256` no workflow. Trocar o keystore muda o certificado e impede que os
aparelhos atualizem o app por cima: só faça com decisão explícita e atualize essa constante.

## Depois

- Confira na página da release os 3 APKs, os 2 zips, `klefki-X-mapping.txt` e `SHA256SUMS.txt`, e baixe um APK para ver
  a assinatura (`apksigner verify --print-certs`) e a atestação (`gh attestation verify <arquivo> --repo SidneyRoberto9/klefki`).
- Guarde o `klefki-X-mapping.txt`: é ele que desofusca os relatórios de falha dessa versão.
- Instale a versão num aparelho real e siga os itens que a mudança toca em
  [validacao-em-aparelho.md](validacao-em-aparelho.md).
- A distribuição hoje é só pelo GitHub Releases. Antes de enviar a qualquer loja, revise o [PRIVACY.md](../PRIVACY.md).
