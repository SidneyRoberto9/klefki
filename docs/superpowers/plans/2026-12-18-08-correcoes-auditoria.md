# Correções da auditoria Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Corrigir os achados da auditoria de 2026-12-18 (64 achados + 8 melhorias) no app, na extensão, no relay, no CI e na documentação, e publicar a v0.4.0.

**Architecture:** Quatro frentes com arquivos disjuntos: núcleo Kotlin (`shared/`, `androidApp/`, em série), extensão (`extension/`), relay (`relay/`) e CI/documentação (`.github/`, raiz, `docs/`). O relay sobe antes dos clientes. Mudanças de formato só depois do portão de versão (Task K1).

**Tech Stack:** Kotlin Multiplatform + Compose, TypeScript MV3, Node + Postgres, GitHub Actions.

**Spec:** o relatório da auditoria, copiado para `.superpowers/sdd/2026-12-18-08-correcoes-auditoria/RELATORIO.md` (git-ignored, não publicado). Cada achado tem seção própria (busque pelo ID, por exemplo `AUTH-001`), com evidência, recomendação e critério de aceite. O DOCUMENTO 17 é a matriz achado → critério → teste; o DOCUMENTO 15 é o roteiro.

## Global Constraints

- npm, nunca pnpm/yarn/bun.
- Commits só pela skill `auto-commit` (Conventional Commits, em inglês, sem `Co-Authored-By`, nunca `--no-verify`).
- Textos de interface em pt-BR, no tom dos textos já existentes; nenhum segredo, rótulo ou issuer em log ou diagnóstico.
- Nenhuma quebra de leitura: cofre, `.totp`, envelope da nuvem e protocolo de pareamento gravados pela v0.3.1 continuam abrindo.
- Extensão v0.3.1 instalada continua funcionando com o app novo e vice-versa (protocolo de pareamento sem mudança de formato).
- Relay novo compatível com clientes v0.3.1 (mesmas rotas e respostas).
- Usar só componentes e tokens existentes do app (`ui/components`, `Tokens.kt`); nada de cor solta.
- Testes: Kotlin `./gradlew :shared:testAndroidHostTest`; extensão `cd extension && npm test && npm run typecheck && npm run build`; relay `cd relay && DATABASE_URL=... npm test` (Postgres descartável).

## Fora do escopo (decisões registradas)

- Onda 6 (protocolo de pareamento v2 com SAS e revogação selada, lixeira de 90 dias, fixar contas, ampliar dígitos/períodos, cabeçalho do cofre, canal por pedido, catálogo de strings, `iosMain`, importar QR da galeria, NFC da senha): decisão de produto, cada uma muda formato ou protocolo. As partes XS de SEC-001/SEC-008 entram na Task K12/E2.
- ARCH-002 (dividir `AppState`/`CloudSync`/`BackupState`) e PERF-001 PR 2: refatoração sem efeito para o usuário e otimização que exige medição em aparelho.
- AND-002, parte "keystore de debug separado": o certificado de debug igual ao de release foi decisão do mantenedor; entra só "release falha sem keystore no CI".
- Medições e validações em aparelho (TalkBack, biometria por fabricante, tráfego do ML Kit, Keystore real): ficam no roteiro `docs/validacao-em-aparelho.md` (Task D1).

## Review Focus

- Cofre v0.3.1 real lido pelo app novo: nenhum campo some, nenhuma conta é perdida (golden de K1).
- Dois aparelhos, um v0.3.1 e um v0.4.0, na mesma nuvem: o antigo não reintroduz contas apagadas nem perde ajustes (K6).
- Desativar e reativar a nuvem não mostra as 12 palavras sem biometria (K3).
- Relay atrás do proxy com `X-Forwarded-For` forjado pelo cliente: o limite por IP continua valendo (R1).
- Service worker da extensão reiniciado no meio de um pedido: o pedido não some em silêncio (E1).

---

### Task K1: Portão de versão do esquema e testes de caracterização

**Achados:** DATA-002, QA-001 (parte T0.2). **Modelo:** opus/high.
**Files:** `shared/.../vault/VaultCodec.kt`, `shared/.../backup/BackupFile.kt`, `shared/.../cloud/CloudSync.kt` (`isNewer`), testes em `shared/src/commonTest` (`VaultCodecTest`, `BackupFileTest`, novo `FakeSecureStore`).

**Interfaces — Produces:**
- `LoadResult.UnsupportedVersion` (cofre com `version` maior que a suportada); `BackupError.UnsupportedVersion`.
- `FakeSecureStore` em `commonTest` que pode lançar exceção na leitura/escrita.
- Constante da versão atual do esquema do cofre, lida antes do decode.

- [ ] Teste golden: o conjunto de chaves serializadas do cofre e do backup fica fixado; campo novo sem subir a versão faz o teste falhar.
- [ ] Teste: `version` 2 com campo desconhecido → `UnsupportedVersion` (cofre e backup); cofre v0.3.1 abre igual.
- [ ] Implementar o portão; tela de `UnsupportedVersion` com texto "Atualize o app" reaproveitando o componente de erro da tela de bloqueio.
- [ ] Regra de compatibilidade escrita em `docs/compatibilidade.md` (curta).
- [ ] Suíte verde; commit.

### Task K2: Cofre ilegível com saída (DATA-001)

**Achados:** DATA-001. **Modelo:** opus/high. **Depende de:** K1.
**Files:** `VaultRepository.kt`, `SecureStore.kt`, `AndroidSecureStore.kt`, `data_extraction_rules.xml` (+ `backup_rules` se existir), `LockState.kt`, `LockScreen.kt`, `ImportScreen.kt` (`SourcesBody`), `AppState.allows`.

- [ ] Testes com `FakeSecureStore` que lança: IO passageiro → `LoadResult.Unavailable` (não `Corrupt`) e "Tentar de novo" relê.
- [ ] Teste: restaurar a partir de `Corrupt` guarda os bytes ilegíveis em `vault.bin.unreadable-<epochMillis>` antes de sobrescrever; o arquivo fica fora do backup do Android.
- [ ] Teste: em `Corrupt`, a tela de importação mostra "Restaurar da nuvem" (12 palavras) além do `.totp`.
- [ ] Implementar; suíte verde; commit.

### Task K3: Reautenticação em ações sensíveis (AUTH-001)

**Achados:** AUTH-001. **Modelo:** sonnet/high.
**Files:** `BackupState.kt` (`ExportState`), `ActivateCloudScreen.kt`, `CloudSync.kt` (`prepare`), `RecoveryCodeScreen.kt`.

- [ ] Teste de estado com biometria falsa: sem `Success`, exportar não grava nada.
- [ ] Teste: ativar a nuvem (inclusive com raiz guardada depois de desativar) não expõe as palavras sem `Success`.
- [ ] Implementar com `app.platform.biometric.authenticate` (mesmo padrão de `RecoveryCodeScreen.kt:32`); quando o bloqueio está desligado, seguir a regra já usada em `RecoveryCodeScreen`.
- [ ] Suíte verde; commit.

### Task K4: Importação sem perda silenciosa (BACKUP-002/003)

**Achados:** BACKUP-002, BACKUP-003. **Modelo:** sonnet/high. **Depende de:** K2, K3.
**Files:** `Importers.kt`, `GoogleMigration.kt`, `BackupState.kt` (`ImportState`), `ImportScreen.kt`, `ScanQrScreen.kt`.

**Interfaces — Produces:** `ImportReport(accounts, skipped: List<Skipped(label, reason)>, batch: Batch?(index, size))`.

- [ ] Testes: Aegis/2FAS/otpauth com entradas mistas (HOTP, Steam, `digits=7`) → válidas importadas, ignoradas contadas com motivo; lista otpauth mista não falha inteira.
- [ ] Teste: payload de migração do Google com `batch_size=3, batch_index=0` → `batch = Batch(1, 3)`.
- [ ] Prévia e tela final mostram "N ignoradas" com motivos e "QR 1 de 3".
- [ ] Suíte verde; commit.

### Task K5: Ajustes normalizados e restauração que vence a fusão (SEC-003, BACKUP-001)

**Modelo:** sonnet/high. **Depende de:** K1.
**Files:** `Vault.kt`, `VaultCodec.kt`, `VaultRepository.kt` (`restore`), `VaultMerge.kt`, `ImportState`.

- [ ] Teste: ajustes fora das opções (decode, restore, merge) voltam ao padrão.
- [ ] Teste com 2 repositórios e nuvem ativa: conta X restaurada de `.totp` em A existe em A e B depois da sincronização (recarimbo das contas restauradas com o relógio atual).
- [ ] Implementar; suíte verde; commit.

### Task K6: Fusão da nuvem coerente (SYNC-002, SYNC-003, SYNC-001 b, adiado D#5)

**Modelo:** opus/high, revisão independente obrigatória. **Depende de:** K5, R1.
**Files:** `VaultMerge.kt`, `VaultRepository.kt`, `CloudSync.kt`, `protocol/cloud-vectors.json`, `tools/cloud-vectors.mjs`.

- [ ] Teste: carimbo remoto no futuro (> agora + 5 min) é limitado; relógio adiantado não vence conflito para sempre.
- [ ] Teste: ajustes mesclados campo a campo; `lastBackupAt` e estado de expansão fora da fusão.
- [ ] Teste: envio sem mudança real não consome a versão anterior do relay.
- [ ] Teste de compatibilidade: envelope gravado pela v0.3.1 abre; envelope novo lido por código v0.3.1 (vetor fixo) não reintroduz apagados.
- [ ] Propriedades: fusão idempotente e comutativa.
- [ ] Suíte verde; vetores regenerados; commit.

### Task K7: Backup verificado, rede gentil e recursos fechados

**Achados:** BACKUP-005, BAT-001, MEM-001. **Modelo:** sonnet/medium. **Depende de:** K6.
**Files:** `AndroidFiles.kt`, `BackupState.kt`, `BackupFile.kt`, `CloudSync.kt`, `AppState.kt`, `AndroidPlatform.kt`, `MainActivity.kt`.

- [ ] Teste: provedor que trunca → `EXPORT_FAILED` (releitura e decifra depois de gravar).
- [ ] Teste: duas voltas ao app dentro de 60 s → 1 GET.
- [ ] `HttpClient` e escopo de `AndroidFiles` fechados no `onDestroy`.
- [ ] Suíte verde; commit.

### Task K8: Mutações sob lock, falhas tipadas, código morto

**Achados:** ARCH-001, CODE-001, CODE-002. **Modelo:** sonnet/high. **Depende de:** K7.
- [ ] `updateAccount(id) { }` / `updateGroupMembers(id) { }` no `VaultRepository` sob o mutex; estados usam isso. Teste concorrente.
- [ ] `catch` que perdem a causa passam a distinguir falhas (arquivo grande, formato, IO) com mensagem certa em `BackupState.choose()`; teste de arquivo grande.
- [ ] Remover `CloudSync.enable()` sem chamadores e o `else` não exaustivo de `App.kt`. Suíte verde; commit.

### Task K9: Endurecimentos Android

**Achados:** AUTH-003, AND-003, AND-004, TOTP-003, AND-001, PERF-001 (PR 1). **Modelo:** sonnet/medium.
- [ ] Ao bloquear, `codes.items` esvazia; hold do fluxo externo solto no resultado (teste em `AppStateTest`).
- [ ] `setRecentsScreenshotEnabled(false)` (API 33+) na `MainActivity`.
- [ ] Nome do computador vindo do QR limitado a 64 caracteres (teste do parser).
- [ ] Base32 com `Locale.ROOT`, remove ZWSP/BOM; `ı`/`ſ` rejeitados (teste); JSON com BOM aceito.
- [ ] Limpeza pendente da área de transferência roda no `onResume`; aviso ao copiar segredo.
- [ ] Tick dos códigos com `WhileSubscribed(5_000)`. Suíte verde; commit.

### Task K10: Lembrete de backup, relógio e lista de códigos

**Achados:** BACKUP-004, TOTP-002, UX-001, UX-002, UX-003, UX-004. **Modelo:** sonnet/medium.
- [ ] Banner dispensável na lista quando não há nuvem nem backup há 30 dias ou mais; dispensa vale 30 dias (teste de estado).
- [ ] Banner de relógio na lista quando o desvio passa de 30 s; `AUTO_TIME` em API < 33 (teste com desvio falso de 40 s).
- [ ] Copiar com < 3 s restantes espera a virada e copia o próximo código (teste com relógio a 27 s).
- [ ] Linha mostra o rótulo como subtítulo quando dois issuers repetem; rótulo "Ajustes" consistente.
- [ ] Voltar com formulário alterado pede confirmação; Desfazer cobre exclusões seguidas. Suíte verde; commit.

### Task K11: Acessibilidade e layout no app

**Achados:** A11Y-001, A11Y-002 (app), A11Y-004, UI-001, UI-002. **Modelo:** sonnet/medium.
- [ ] Rótulo do campo na semântica do próprio campo (`TextField`, `SearchField`).
- [ ] Token de contorno com contraste ≥ 3:1 sobre o fundo (teste de razão dos tokens); `DESIGN.md` atualizado.
- [ ] Região viva na folha do pedido; reordenar com botões subir/descer visíveis; `reduceMotion` relido no `onResume`.
- [ ] Botões e escolha segmentada com `heightIn` + `maxLines = 2`; conteúdo limitado a 560 dp de largura. Suíte verde; commit.

### Task K12: Textos e regras pequenas no app

**Achados:** SEC-002, AUTH-002, BACKUP-006, TOTP-001, SEC-004, SEC-001 (aviso "Pareado com X" no app, se aplicável). **Modelo:** sonnet/medium.
- [ ] Aviso antes de salvar/copiar as 12 palavras.
- [ ] `isDeviceSecure` decide "Continuar sem bloqueio" e o texto.
- [ ] "Tamanho ok" no lugar de "Senha forte".
- [ ] QR com parâmetro não suportado cita o parâmetro (teste com `digits=7` e `period=15`).
- [ ] `DomainMatch` sem rótulos genéricos e sem sufixos de hospedagem (`com.tr`, `github.io` → sem sugestão); domínio registrável em destaque. Suíte verde; commit.

### Task K13: Testes restantes

**Achados:** QA-001 (T7.1), TOTP-004 (doc). **Modelo:** sonnet/medium.
- [ ] RFC 4226 completa, fronteiras 3000/3001 ms, ignoradas da importação, `RelayIntegrationTest` com falhas. Suíte verde; commit.

### Task R1: Relay

**Achados:** SYNC-001 (a), SEC-005, SEC-006. **Modelo:** sonnet/high.
**Files:** `relay/cloud.mjs`, `relay/server.mjs`, testes, `relay/README.md`.
- [ ] Teste com Postgres: guarda as últimas 10 versões (`CLOUD_KEEP_VERSIONS`, padrão 10); a rota da versão anterior continua respondendo como antes.
- [ ] Teste: XFF com entrada esquerda variável → mesmo bucket (usa a entrada mais à direita, a que o proxy confiável acrescenta).
- [ ] Limite de entradas e long-polls por IP; `server.maxConnections`; cofres sem acesso há 400 dias expiram (`CLOUD_EXPIRE_DAYS`).
- [ ] `npm test` verde com Postgres; commit.

### Task E1: Extensão — ciclo MV3 e segurança

**Achados:** EXT-001, EXT-002, EXT-003, EXT-005, SEC-007, PERF-003. **Modelo:** sonnet/high.
- [ ] `POLL_WAIT` 20 s e timeout 27 s; pedido persistido em `chrome.storage.session` e retomado depois de reiniciar o worker.
- [ ] Pedido de outra aba/origem durante um pedido → `busy`.
- [ ] DELETE do slot `pair` antes de gravar a sessão; DELETE falho → sem sessão.
- [ ] Nonce no `fill`; `matches` só `http://*/*` e `https://*/*`; CSP explícita nas páginas da extensão.
- [ ] `scan` sai cedo (aba oculta, sem `input`); backoff com blob alheio (≤ 10 GETs em 60 s). Testes, typecheck e build verdes; commit.

### Task E2: Extensão — interface

**Achados:** EXT-004, SEC-008, SEC-001 (aviso "Pareado com X"), A11Y-002 (css), A11Y-003, PRIV-003, PERF-002 (fontes). **Modelo:** sonnet/medium. **Depende de:** E1.
- [ ] Textos corrigidos e versão do manifesto nas Opções.
- [ ] Desparear pede confirmação e explica como desparear no celular.
- [ ] Depois de parear, "Pareado com <nome>".
- [ ] `aria-live` no popup, foco, `aria-describedby` nas Opções, QR com texto alternativo; contorno ≥ 3:1.
- [ ] Chip sem tag fixa detectável (shadow root fechado num elemento sem nome próprio).
- [ ] Fontes em WOFF2 (ou subconjunto) no build. Testes, typecheck e build verdes; commit.

### Task C1: CI, build e cadeia de suprimentos

**Achados:** CICD-001, CICD-002, BUILD-001, BUILD-002, AND-002 (parte), ARCH-003, QA-002, PERF-002 (`localeFilters`). **Modelo:** sonnet/medium.
- [ ] `.gitignore` com `*.p12`, `*.pfx`, `*.pem`.
- [ ] `release.yml` chama o CI por `workflow_call` antes de publicar; typecheck e `assembleRelease` + `lintRelease` no CI; release falha sem keystore quando `CI=true`.
- [ ] Actions fixadas por SHA; Dependabot; jobs com `contents: read` e só o de publicação com `write`; attestation dos artefatos.
- [ ] `versionCode` com checagem de faixa (minor e patch < 100) e `mapping.txt` anexado ao release.
- [ ] Job `macos-latest` compilando o alvo iOS do `shared` (`continue-on-error` se o alvo não existir).
- [ ] Cobertura informativa (Kover no shared, c8 na extensão), sem meta.
- [ ] `localeFilters` só com pt-BR e en no Android. Commit.

### Task D1: Documentação e privacidade

**Achados:** PRIV-001 (divulgação), PRIV-002, PRIV-004, DOC-001, DOC-002, DEP-001, AUTH-003 (doc), TOTP-004, ARCH-004. **Modelo:** sonnet/medium.
- [ ] `PRIVACY.md` (o que sai do aparelho, ML Kit e suas métricas, relay e metadados); README sem "no analytics" incondicional, com link.
- [ ] `SECURITY.md` com modelo de ameaças; `CHANGELOG.md`; `docs/RELEASING.md`; `relay/README.md`; escopo TOTP (6/8 dígitos, 30/60 s).
- [ ] `NOTICE` com as licenças de terceiros e o aviso de marca do Simple Icons.
- [ ] `docs/validacao-em-aparelho.md` com o roteiro do que só se valida no aparelho.
- [ ] `DESIGN.md` coerente com o código. Commit.

### Task Z: Release v0.4.0

- [ ] Revisão final do branch inteiro (opus).
- [ ] Merge na `main`, push, deploy do relay no Coolify e conferência de `/health`, tag `v0.4.0`, conferir o workflow de release e os artefatos.
