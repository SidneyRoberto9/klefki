# Pós-auditoria (v0.5.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Entregar o que ficou fora da v0.4.0 (Onda 6 da auditoria, refatorações e pendências menores), exceto iOS, troca do leitor de QR e catálogo de strings, e publicar a v0.5.0.

**Architecture:** Duas mudanças de formato saem juntas e uma única vez: o protocolo de pareamento v2 e o esquema 2 do cofre. As duas mantêm a leitura do formato antigo. Depois vêm as pendências menores e, por último, as refatorações, para não disputar arquivo.

**Tech Stack:** Kotlin Multiplatform + Compose, TypeScript MV3, Node + Postgres, GitHub Actions.

**Spec:** relatório da auditoria (`RELATORIO.md` no workspace do plano, git-ignored), DOCUMENTO 15 Onda 6 e as seções de cada ID; pendências registradas no ledger da v0.4.0 (copiado para o workspace como `ledger-v040.md`); `docs/compatibilidade.md`.

## Global Constraints

- npm; commits pela skill `auto-commit` (inglês, sem `Co-Authored-By`, sem `--no-verify`); sem push pelos agentes.
- Textos pt-BR no código (sem catálogo de strings), só componentes e tokens existentes.
- Fora: iOS, troca do ML Kit, catálogo de strings (decisão do usuário em 2026-12-18).
- Esquema do cofre sobe para 2 uma única vez nesta versão, seguindo `docs/compatibilidade.md` (golden novo, golden antigo mantido, cofres v1 promovidos).
- Protocolo de pareamento v2 negociado: app e extensão novos falam v1 e v2; sessão v1 existente continua funcionando; pareamento novo entre lados novos usa v2.
- Relay continua compatível com clientes v0.3.1 e v0.4.0.
- TDD: cada teste falha numa asserção antes da implementação.

## Review Focus

- Cofre v1 (v0.3.1/v0.4.0) abre na v0.5.0 e é promovido sem perda; `.totp` v1 abre.
- Aparelho v0.4.0 e v0.5.0 na mesma nuvem: o v0.4.0 vê "versão mais nova" e não sobrescreve nada.
- Extensão v0.4.0 pareada com app v0.5.0 (e o inverso) continua pedindo e recebendo códigos.
- Conta na lixeira não gera código, não aparece em sugestão da extensão e some depois de 90 dias em todos os aparelhos.
- Senha de backup com acento (NFC/NFD) abre o arquivo em qualquer aparelho.

---

### Task P1: Protocolo de pareamento v2

**Achados:** SEC-001 (SAS), SEC-008 (revogação selada), SEC-007 (ack), PRIV-004 (canal por pedido). **Modelo:** opus/high.
- [ ] Campo `v` no QR e no blob `pair`; vetores novos em `protocol/vectors.json` (os v1 continuam).
- [ ] SAS: código curto derivado do segredo ECDH mostrado nas duas telas; pareamento só conclui depois da confirmação no celular.
- [ ] Revogação selada: desparear de um lado manda mensagem cifrada que o outro lado reconhece e mostra.
- [ ] Ack do pareamento antes de gravar a sessão nos dois lados.
- [ ] Canal por pedido derivado do segredo da sessão e de um contador/nonce.
- [ ] Testes de compatibilidade v1×v2 nos dois lados; e2e da extensão no `sid`.

### Task S1: Esquema 2 do cofre — fixar contas e TOTP ampliado

**Achados:** UX-002 (fixar), TOTP-004. **Modelo:** opus/high.
- [ ] `CURRENT_VERSION = 2`; golden v2 novo; golden v1 mantido; v1 promovido.
- [ ] `pinned` por conta com carimbo; fixadas no topo da lista; fusão por carimbo.
- [ ] Períodos 15–120 s e dígitos 6–10 aceitos (importadores, QR, entrada manual) com vetores.

### Task S2: Lixeira de 90 dias

**Achados:** SYNC-001 (c). **Modelo:** opus/high. **Depende de:** S1.
- [ ] Excluir move para a lixeira (carimbo `trashedAt`), sem código e sem sugestão; restaurar e esvaziar; purga após 90 dias.
- [ ] Fusão: lixeira sincroniza; v0.4.0 nunca vê esquema 2 (portão).

### Task S3: Cabeçalho e AAD no cofre e no backup; senha NFC

**Achados:** CRYPTO-001, CRYPTO-002. **Modelo:** opus/high. **Depende de:** S2.
- [ ] Cofre e `.totp` novos com cabeçalho de versão autenticado como AAD; arquivos antigos continuam abrindo.
- [ ] Senha do backup normalizada em NFC ao gravar; na leitura tenta NFC e a forma digitada.

### Task G1: Importar QR da galeria

**Achados:** FEAT-001. **Modelo:** sonnet/high.
- [ ] Botão na tela de adicionar que abre o seletor de imagem e lê o QR com o ML Kit; mesma prévia do leitor; ≤ 4 toques.

### Task B1: Build, relay e CI menores

**Achados:** AND-002 (keystore de debug separado + `applicationIdSuffix ".debug"`), relay M3–M8, CI `if-no-files-found`. **Modelo:** sonnet/medium.

### Task E1: Pendências menores da extensão

Corrida `cancelled`/`arm`, back-off que atrasa o código, foco depois de "Voltar", chip detectável pelo `z-index`, registro do pedido antes do PUT, margem do PERF-003. **Modelo:** sonnet/medium. Antes de P1.

### Task M1: Pendências menores do app

JSON com BOM; acumular QRs do mesmo lote do Google; apagar o arquivo quando a verificação do backup falha; reenvio quando a conexão volta; recuperar a cópia de quarentena pelo app; "Importar backup" a partir de `Unavailable` com confirmação; prompt duplo em "Gerar código novo"; testes do caminho `Error`; `VaultFailure` + `Diagnostics` e os `catch` genéricos; `CloudSync` com despachante único; desempate canônico na fusão; "Editar" sem pedir descarte por mudança em segundo plano; limpeza da área de transferência agendada que sobrevive à Activity; rejeitar senha trivial; mensagem para falha permanente da cópia; bloqueio no meio da restauração da nuvem; texto da regra 5 da compatibilidade; tempo do Desfazer acessível. **Modelo:** sonnet/high. **Depende de:** S3, G1.

### Task R1: Refatorações

ARCH-002 (dividir `AppState`, `CloudSync`, `BackupState`) e PERF-001 PR 2 (lista estável, cache da chave HMAC). **Modelo:** sonnet/high. **Depende de:** M1, P1.

### Task Z: Release v0.5.0

Revisão final (opus), docs/CHANGELOG/PRIVACY/compatibilidade atualizados, merge, push, deploy do relay se mudou, tag `v0.5.0`.
