# Changelog

Formato baseado em [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/). As versões seguem `vX.Y.Z`; a tag
dispara o workflow de release (veja [docs/RELEASING.md](docs/RELEASING.md)).

## [Unreleased]

## [0.4.0] - 2026-12-18

Correções da auditoria de segurança e qualidade. Se você hospeda o relay, atualize-o antes (veja "Relay").

### Segurança
- Exportar o backup e mostrar as 12 palavras da nuvem agora pedem biometria ou o bloqueio do aparelho.
- O aviso de que o aparelho não tem bloqueio de tela aparece só quando isso é verdade.
- A tela de recentes do Android 13+ não mostra mais as contas.
- O domínio do pedido ignora nomes genéricos e hospedagens compartilhadas (`github.io`, `vercel.app`, `com.br`...), e o
  cabeçalho destaca o domínio registrável.
- O nome do computador vindo do QR de pareamento é limitado a 64 caracteres.
- Chaves com caracteres parecidos com letras ASCII (como `ı` e `ſ`) são rejeitadas, e caracteres invisíveis são
  removidos.
- Ajustes fora das opções da tela (bloqueio e limpeza da área de transferência) voltam ao padrão.
- Os códigos somem da memória ao bloquear, e o segredo copiado avisa quando a área de transferência será limpa.

### Dados e backup
- Um cofre salvo por uma versão mais nova do Klefki não é mais tratado como corrompido nem sobrescrito: o app pede para
  atualizar.
- Se o cofre não puder ser lido, há "Tentar de novo", restauração pela nuvem e uma cópia de segurança do arquivo antes de
  qualquer restauração.
- A importação conta e lista o que ficou de fora (HOTP, Steam, parâmetros não suportados, chaves inválidas) e avisa
  quando o QR do Google é parte de um lote.
- O backup exportado é relido e conferido antes de ser dado como feito.
- Uma conta restaurada de arquivo com a nuvem ligada não é mais apagada por uma exclusão antiga de outro aparelho.
- Aviso na lista de códigos quando não há nuvem nem backup recente.
- Aviso quando o relógio do aparelho está errado, e copiar com poucos segundos sobrando espera o próximo código.
- Confirmação antes de descartar um formulário editado, e desfazer várias exclusões seguidas.
- O medidor de senha do backup passa a avaliar só o tamanho ("Tamanho ok").

### Nuvem
- O servidor guarda as últimas 10 versões cifradas de cada cofre (antes eram 2), e um cofre sem acesso por 400 dias é
  apagado.
- A mesclagem entre aparelhos ficou coerente com relógios adiantados ou atrasados: uma edição nova sempre vence a anterior,
  e uma edição vence uma exclusão simultânea.
- O estado de grupos expandidos e do último backup fica só no aparelho; envios sem mudança real são evitados.
- A nuvem consulta o servidor no máximo uma vez por minuto ao voltar ao app.
- Aviso antes de copiar ou salvar as 12 palavras.
- Trocar o código da nuvem exige confirmação do aparelho.

### Extensão
- Um pedido de código sobrevive à reinicialização do service worker do navegador.
- Só a primeira aba com pedido em andamento é atendida; as outras tentam depois.
- O preenchimento só vale para o pedido que o próprio navegador iniciou (nonce de uso único).
- A extensão só entra em páginas `http` e `https`, com uma política de segurança de conteúdo explícita.
- Desparear pede confirmação, e a extensão mostra com quem está pareada e a versão instalada.
- Os textos mudam de estado de forma anunciada para leitores de tela, e a pesquisa de campos consome menos.
- A extensão ficou menor (fontes em WOFF2).

### Acessibilidade e interface
- Botões para mover contas para cima e para baixo, além de arrastar.
- Rótulos dos campos lidos pelo leitor de tela; contraste mínimo de 3:1 em chaves, caixas de seleção e campos.
- O estado do pedido é anunciado como região ao vivo, e a preferência de reduzir movimento é relida ao voltar ao app.
- Botões e segmentos quebram linha em telas e fontes grandes, e o conteúdo tem largura máxima de 560 dp.
- "Configurações" passa a se chamar "Ajustes" e ganha o ícone correspondente.
- Mensagens de erro mais claras: parâmetro de QR não suportado, arquivo grande demais.

### Relay
- Guarda 10 versões por cofre (`CLOUD_KEEP_VERSIONS`) e expira cofres sem acesso após 400 dias
  (`CLOUD_EXPIRE_DAYS`). A migração adiciona `vaults.last_access_at` e dá aos cofres existentes 400 dias de prazo a
  partir do deploy.
- Limites por IP de entradas (200) e esperas (100), e de conexões simultâneas (2000); o IP vem da última entrada de
  `X-Forwarded-For`.

### Interno
- A release só sai se o CI inteiro passar, usa a chave de release obrigatória, ações fixadas por hash e atestação de
  proveniência, e publica o `mapping.txt` para desofuscar falhas.
- O APK inclui só os idiomas en, pt e pt-BR.
- Cobertura de testes informativa (Kover e `npm run coverage`) e compilação do iOS no CI.
- Mais testes: vetores do RFC 4226, contadores acima de 2^32 e falhas do relay.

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

[Unreleased]: https://github.com/SidneyRoberto9/klefki/compare/v0.4.0...HEAD
[0.4.0]: https://github.com/SidneyRoberto9/klefki/compare/v0.3.1...v0.4.0
[0.3.1]: https://github.com/SidneyRoberto9/klefki/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/SidneyRoberto9/klefki/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/SidneyRoberto9/klefki/releases/tag/v0.2.0
