# Como compilar e testar

O repositório tem três partes independentes: o app Android e o código compartilhado (Gradle), a extensão de navegador
(`extension/`, npm) e o relay (`relay/`, npm). Use sempre npm.

## Requisitos

- JDK 21.
- Android SDK com `platforms;android-37.2` e `build-tools;37.0.0`. O `compileSdk` é 37.2, que as imagens de CI ainda podem
  não trazer; o workflow instala os dois com `sdkmanager`. Localmente, aponte o SDK em `local.properties`
  (`sdk.dir=/caminho/do/Android/Sdk`, o arquivo não vai para o git) ou com `ANDROID_HOME`.
- Node.js 24.
- Docker, ou outro Postgres 17, para os testes de nuvem do relay.

## App Android e código compartilhado

```bash
./gradlew :shared:testAndroidHostTest      # testes (Robolectric, incluindo as capturas de tela)
./gradlew :androidApp:assembleDebug        # APK de depuração
./gradlew :androidApp:assembleRelease      # APKs de release, um por arquitetura
```

`assembleRelease` gera `arm64-v8a`, `armeabi-v7a` e `x86_64` em `androidApp/build/outputs/apk/release/`. O build de debug usa o `androidApp/debug.keystore` (versionado de propósito, senha `android`, sem valor secreto), tem `applicationId` `dev.sid.klefki.debug`, versão com sufixo `-debug` e o nome "Klefki Debug": instala ao lado do app de release e nunca compartilha o certificado dele. Sem
`KLEFKI_KEYSTORE_PATH` no ambiente, o build de release local é assinado com essa mesma chave de debug (só para teste; o CI da release exige a chave real). O número da versão vem de
`-PklefkiVersion=X.Y.Z` (o `versionCode` é `X*10000 + Y*100 + Z`); sem a propriedade o app fica em `0.1.0`.

## Extensão

```bash
cd extension
npm ci
npm test              # testes unitários (node --test)
npm run coverage      # os mesmos testes com cobertura (é o que o CI roda)
npm run typecheck     # tsc --noEmit
npm run build         # gera dist/chrome e dist/firefox
npx web-ext lint -s dist/firefox   # opcional; o web-ext não é dependência, o npx baixa
```

`KLEFKI_VERSION=X.Y.Z npm run build` define a versão do manifesto. O teste de ponta a ponta com um Chrome real está em
`extension/test/e2e/README.md` e roda no computador `sid`, que tem tela.

## Relay

```bash
cd relay
npm ci
npm test                                # as rotas de pareamento; as de nuvem pulam sem banco
docker run --rm -d -p 55432:5432 -e POSTGRES_PASSWORD=t postgres:17
DATABASE_URL=postgres://postgres:t@localhost:55432/postgres npm test    # inclui a nuvem
npm start                               # PORT, padrão 8080
```

As variáveis de ambiente e as rotas estão em [`relay/README.md`](../relay/README.md).

## O que o CI roda

`.github/workflows/ci.yml`: `:shared:testAndroidHostTest` com `koverHtmlReport` (cobertura, só informativa);
`:androidApp:assembleRelease` e `lintRelease`; a compilação do iOS (`ios`, em macOS, informativa: não bloqueia);
extensão com `npm ci`, `npm run coverage`, `npm run typecheck` e `npm run build`; relay com `npm ci` e `npm test` contra
um Postgres 17. O mesmo workflow é chamado pelo de release (`workflow_call`). O roteiro do que o CI não cobre está em
[validacao-em-aparelho.md](validacao-em-aparelho.md).
