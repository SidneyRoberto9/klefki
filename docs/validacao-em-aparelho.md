# Roteiro de validação em aparelho

O CI não cobre o que depende de aparelho, de fabricante ou de tráfego de rede reais. Este roteiro lista essas validações.
Rode os itens que a mudança toca antes de cada release e registre o resultado (aparelho, versão do Android, versão do
Klefki, passou ou falhou) no PR ou na release.

## 1. TalkBack nos campos

Aparelho com TalkBack ligado, app em pt-BR.

- [ ] Tela de bloqueio, lista de códigos, adicionar conta, editar conta, configurações e as telas da nuvem: cada campo de
  texto tem rótulo falado, e o erro de um campo é anunciado.
- [ ] Os botões só com ícone (copiar, mostrar segredo, mais opções) têm nome falado.
- [ ] Ao tocar duas vezes numa conta, o código é copiado e a leitura diz que foi copiado, sem ler o código em voz alta sem
  você pedir.
- [ ] A ordem de foco segue a ordem visual; os diálogos devolvem o foco ao fechar.
- [ ] Extensão: o chip do código e o popup são navegáveis por teclado e leitor de tela.

## 2. Biometria em fabricantes diferentes

Pelo menos um aparelho Pixel (Android puro), um Samsung e um Xiaomi ou Motorola.

- [ ] Desbloqueio por digital e por rosto, quando houver, abre o app.
- [ ] Cancelar o prompt ou errar várias vezes deixa o app bloqueado, sem travar nem fechar.
- [ ] "Usar PIN" (credencial do aparelho) abre o app, inclusive em Android 9 e 10.
- [ ] Sem biometria cadastrada, o app orienta a cadastrar em vez de abrir sem bloqueio.
- [ ] Depois de cadastrar uma nova digital, o app continua abrindo o cofre (a chave não exige autenticação).
- [ ] "Bloquear após" (imediatamente, 30 s, 1 min, 5 min) bloqueia no tempo certo; o seletor de arquivos aberto adia o
  bloqueio por, no máximo, 5 minutos.

## 3. Keystore perdido e cofre corrompido

- [ ] Restaurar o app de um backup do sistema ou transferir para outro aparelho: o `vault.bin` não vai junto (fora do Auto
  Backup) e o app abre vazio, com a opção de importar um `.totp` ou restaurar da nuvem.
- [ ] Remover todas as digitais ou o PIN do aparelho e abrir o app: o resultado é um bloqueio claro ou um cofre ilegível
  com saída (importar backup, restaurar da nuvem), nunca uma tela travada em branco.
- [ ] Cofre corrompido (com `adb run-as`, altere um byte do `vault.bin` num build de depuração): o app mostra a mensagem de
  cofre ilegível e oferece importar um backup, sem apagar o arquivo antes da escolha.
- [ ] Depois de importar o backup ou restaurar da nuvem, as contas voltam e os códigos conferem com os de outro app.
- [ ] Falha passageira na leitura (por exemplo, abrir o app logo depois de uma atualização do sistema): o app mostra "Não
  foi possível ler as contas agora" com "Tentar de novo", e o botão abre o cofre quando a leitura volta a funcionar.
  Anote no relatório a exceção que o Keystore lançou (logcat), para confirmar quais falhas são passageiras.
- [ ] Chave do Keystore ausente (num build de depuração, apague a entrada `klefki_vault` com `adb shell` ou reinstale
  mantendo os dados): a leitura não cria chave nova; o app mostra o cofre ilegível, e "Tentar de novo" continua lendo o
  mesmo arquivo.
- [ ] Byte alterado no `vault.bin`: a falha aparece como `AEADBadTagException` (cofre ilegível), não como falha
  passageira.
- [ ] Depois de restaurar a partir do cofre ilegível, existe `no_backup/vault.bin.unreadable-<hora>` com o tamanho do
  arquivo antigo (`adb shell run-as dev.sid.klefki ls -l no_backup`), e no máximo 3 cópias ficam guardadas.
- [ ] Transferência entre aparelhos (Android 12+) depois de uma restauração: as cópias `vault.bin.unreadable-*` não vão
  para o aparelho novo.

## 4. Limpeza da área de transferência

- [ ] Copiar um código e esperar o tempo escolhido (15, 30 ou 60 s): a área de transferência fica vazia.
- [ ] Copiar um código, copiar outro texto qualquer e esperar: o outro texto não é apagado.
- [ ] No Android 13 ou mais novo, o código copiado aparece mascarado na prévia do sistema (marcado como sensível).
- [ ] Fechar o app depois de copiar: a limpeza ainda acontece, ou o comportamento está documentado.

## 5. Tráfego de rede do ML Kit

Medição, não código. Objetivo: registrar o que o leitor de QR envia ao Google, para confirmar ou corrigir o
[PRIVACY.md](../PRIVACY.md).

- [ ] Instale o APK de release num aparelho com um proxy de captura (por exemplo, mitmproxy com o certificado do proxy
  instalado, ou `tcpdump` num ponto de acesso). Apps com `targetSdk` 24 ou mais (o Klefki usa 37) não confiam em certificados de
  usuário por padrão: use `tcpdump` e o SNI, ou um aparelho de teste com root.
- [ ] Capture com o app aberto sem abrir o leitor, depois abrindo o leitor, escaneando um QR e fechando.
- [ ] Anote os destinos (nomes de host), os tamanhos e a frequência; confira que nenhum payload contém o conteúdo do QR.
- [ ] Repita com o Wi-Fi sem internet para ver se o app falha ou acumula envios.
- [ ] Atualize a seção do ML Kit no PRIVACY.md com o resultado.

## 6. Extensão e celular de ponta a ponta (Playwright)

Roda no computador `sid`, que tem tela (veja `extension/test/e2e/README.md`).

- [ ] `npm run build` e `test/e2e/run.sh` passam: pareamento por QR, pedido de código e preenchimento do campo.
- [ ] Manualmente, com um celular real: parear, abrir um site com campo de código, aprovar no app, conferir que o código
  preenche e que o formulário não é enviado.
- [ ] Reiniciar o service worker da extensão no meio de um pedido (chrome://serviceworker-internals): o pedido não some em
  silêncio.
- [ ] Um relay falso com `X-Forwarded-For` forjado: o limite por IP continua valendo (relay atrás de proxy).

## 7. Teste de fumaça do build de release (R8)

O build de release usa R8 e remoção de recursos; só o APK de release mostra os problemas de reflexão.

- [ ] Instale o APK de release assinado (`arm64-v8a`) num aparelho real e abra o app.
- [ ] Abra o leitor de QR e escaneie um QR de conta (regra do ProGuard para o ML Kit).
- [ ] Adicione uma conta, gere um código e confira com outro app.
- [ ] Ative a nuvem, restaure e apague (rede e serialização).
- [ ] Exporte e importe um backup `.totp` (criptografia e serialização).
- [ ] Faça um pareamento completo com a extensão.
- [ ] Atualize por cima de uma versão instalada, para conferir que o certificado é o mesmo (`apksigner verify
  --print-certs`).
