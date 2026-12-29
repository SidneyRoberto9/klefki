# Changelog

Formato baseado em [Keep a Changelog](https://keepachangelog.com/pt-BR/1.1.0/). As versões seguem `vX.Y.Z`; a tag
dispara o workflow de release (veja [docs/RELEASING.md](docs/RELEASING.md)).

## [Unreleased]

## [0.5.1] - 2026-12-29

Atualização de dependências, sem função nova. O formato do cofre, o pareamento e o relay não mudaram: a v0.5.1 funciona
junto com a v0.5.0 em qualquer combinação de app e extensão.

### App
- Ktor 3.6.3 (conexão com a nuvem e com o relay) e AndroidX Fragment 1.9.2.

### Desenvolvimento
- `domutils` 4.1.2 nos testes da extensão, que corrige os avisos de segurança da versão 3.2.2. O pacote só é usado nos
  testes e nunca fez parte da extensão publicada.
- TypeScript 7.1.2 e Roborazzi 1.83.0.

## [0.5.0] - 2026-12-18

O que ficou fora da v0.4.0. O cofre passa ao esquema 2 e o pareamento ganha o protocolo v2; os dois continuam lendo o
formato antigo. Um aparelho com a v0.4.0 na mesma nuvem vê "versão mais nova" e não sobrescreve nada: atualize todos os
aparelhos. O relay não mudou.

Atenção ao misturar versões:
- Um backup `.totp` feito na v0.5.0 não abre na v0.4.0 nem na v0.3.1, e o arquivo do cofre da v0.5.0 não abre num app
  mais antigo.
- Os pareamentos existentes continuam no protocolo v1 (sem código de confirmação) até você parear de novo.

### Pareamento
- Protocolo v2: o celular e a extensão mostram o mesmo código de 6 dígitos, e o pareamento só termina depois que você
  confirma nos dois lados.
- Cada pedido usa um canal próprio, e remover o computador no celular avisa a extensão.
- Extensão e app da v0.4.0 continuam funcionando com a v0.5.0. Uma extensão nova pareando com um app antigo mostra um
  aviso e pede um clique a mais; um app novo pareando com uma extensão antiga usa o v1, sem código de confirmação.

### Contas
- Fixar contas no topo da lista de códigos.
- Excluir manda a conta para a Lixeira, que permite restaurar ou apagar de vez. Ela some sozinha depois de 90 dias em
  todos os aparelhos.
- Códigos de 6 a 10 dígitos e períodos de 15 a 120 segundos.
- Ler o QR de uma imagem da galeria.
- O QR de exportação do Google em várias partes é juntado antes de importar ("QR 2 de 3 lido").
- "Gerar código novo" pede a biometria uma vez só, e "Editar" não pede para descartar uma mudança vinda da nuvem.
- O tempo do "Desfazer" fica maior com o TalkBack ligado.

### Dados e backup
- O arquivo do cofre e o backup `.totp` têm um cabeçalho autenticado. Os arquivos das versões anteriores continuam
  abrindo.
- A senha do backup é gravada normalizada (NFC): uma senha com acento abre o arquivo em qualquer aparelho.
- Senhas fáceis de adivinhar são recusadas no backup.
- Um backup que falha na conferência é apagado, e a cópia guardada de um cofre ilegível pode ser recuperada pelo app.
- JSON com BOM é importado.
- Ajustes › Sobre lista as falhas recentes (só o tipo e a hora, nunca dados do cofre).

### Nuvem
- As mudanças pendentes são enviadas assim que a conexão volta. Para isso o app passa a declarar a permissão `ACCESS_NETWORK_STATE`
  (que antes já vinha do ML Kit).
- Bloquear o app no meio de uma restauração da nuvem não aplica nada pela metade.
- O desempate entre mudanças com o mesmo carimbo compara os campos, e não mais o texto.

### Extensão
- Correções de foco no popup, do `z-index` do chip e da ordem de cancelamento de um pedido.

### Build
- Builds de debug usam outra chave e outro id (`dev.sid.klefki.debug`, "Klefki Debug") e convivem com o app de
  release.
- O workflow de release falha se o upload do artefato vier vazio.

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

[Unreleased]: https://github.com/SidneyRoberto9/klefki/compare/v0.5.1...HEAD
[0.5.1]: https://github.com/SidneyRoberto9/klefki/compare/v0.5.0...v0.5.1
[0.5.0]: https://github.com/SidneyRoberto9/klefki/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/SidneyRoberto9/klefki/compare/v0.3.1...v0.4.0
[0.3.1]: https://github.com/SidneyRoberto9/klefki/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/SidneyRoberto9/klefki/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/SidneyRoberto9/klefki/releases/tag/v0.2.0
