# Changelog

Formato baseado em [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/). As versões seguem `vX.Y.Z`; a tag
dispara o workflow de release (veja [docs/RELEASING.md](docs/RELEASING.md)).

## [Unreleased]

- Correções da auditoria de 2026-12-18

## [0.3.1] - 2026-12-16

### Corrigido
- Nuvem: o aviso de que a cópia veio de uma versão mais nova do Klefki, o texto de "sem versão anterior" e a escolha da
  versão anterior por uma única regra.
- Nuvem: erros 401, 404 e 413 param as tentativas automáticas; o aviso de apagar só aparece depois de uma falha real; a
  tela de restauração mantém a barra superior e limpa avisos antigos; a falha de "cofre apagado" persiste depois de um
  envio sem mudanças.
- Nuvem: falha ao preparar a ativação e o texto "salvo há ..." agora são mostrados e atualizados a cada minuto.

## [0.3.0] - 2026-12-16

### Adicionado
- Cópia opcional do cofre na nuvem, cifrada de ponta a ponta: ativação, sincronização em segundo plano com mesclagem
  entre aparelhos, restauração a partir de 12 palavras e da versão anterior, e remoção do cofre.
- Relay com rotas de cofre em Postgres (`/v1/vault/...`): guarda a versão mais nova e a anterior, com limites por cofre e
  por IP.
- Contas ligadas a sites: o site confirmado fica na conta e pode ser visto e removido na edição.
- Novo logo ("tempo") nos ícones do app e da extensão.
- README com destaques e capturas de tela.

### Corrigido
- O relay continua atendendo o pareamento quando o banco está fora; a vaga por IP é reservada antes de criar o cofre.

## [0.2.0] - 2026-12-16

Primeira versão publicada.

### Adicionado
- App Android (Kotlin Multiplatform, Compose) com códigos TOTP, grupos, busca, bloqueio biométrico, importação do
  Google Authenticator, Aegis e 2FAS e backup cifrado.
- Extensão para Chrome, Edge e Firefox: detecta o campo de código, pede ao celular e preenche sem enviar o formulário.
- Pareamento por QR (ECDH P-256, AES-256-GCM) e relay que guarda só blobs selados por 60 segundos.
- Lembrança do site confirmado, com envio automático só para a origem exata, em HTTPS e no mesmo computador.
- Releases assinadas com APKs por arquitetura e zips da extensão; CI com testes a cada push.
- Licença AGPL-3.0-or-later e política de segurança.

[Unreleased]: https://github.com/SidneyRoberto9/klefki/compare/v0.3.1...HEAD
[0.3.1]: https://github.com/SidneyRoberto9/klefki/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/SidneyRoberto9/klefki/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/SidneyRoberto9/klefki/releases/tag/v0.2.0
