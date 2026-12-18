# Política de segurança

## Como reportar uma vulnerabilidade

Não abra uma issue pública. Use um relatório privado do GitHub: na página do repositório, vá em `Security` e clique em `Report a vulnerability` (Security Advisory privado). Descreva o problema, os passos para reproduzir e o impacto que você enxerga.

## Escopo

Estão no escopo:

- o app Android (`androidApp/` e `shared/`);
- a extensão de navegador (`extension/`);
- o relay (`relay/`), inclusive a instância publicada;
- o protocolo (`protocol/`): criptografia, pareamento e troca de mensagens.

Fora do escopo: vulnerabilidades em dependências de terceiros sem impacto demonstrável no Klefki, e ataques que exigem um dispositivo já totalmente comprometido.

## Modelo de ameaças

Resumo curto do que o Klefki protege e do que não protege. Não é uma garantia formal.

### Ativos

Segredos TOTP, o `vault.bin` e a chave `klefki_vault` do Android Keystore, as chaves de sessão de cada computador pareado,
a raiz da nuvem e as 12 palavras de recuperação (que derivam as chaves e os tokens de escrita e de apagar), os arquivos de
backup `.totp` e a senha deles, e os códigos gerados (tela, área de transferência, mensagem selada).

### Fronteiras de confiança

1. App e sistema operacional: Keystore, biometria, área de transferência, capturas de tela e Recentes.
2. Celular, relay e extensão: tráfego por HTTPS mais conteúdo selado de ponta a ponta (ECDH P-256, HKDF, AES-256-GCM).
3. Extensão e página: a origem vem do `sender` da mensagem, não do que a página diz.
4. App e servidor da nuvem: o servidor recebe só um blob selado e hashes dos tokens.
5. App e arquivos externos: `.totp`, importações (Aegis, 2FAS, Google), links `otpauth` e o `.txt` do código de recuperação.

### O que o bloqueio protege e o que não protege

O bloqueio (biometria ou credencial do aparelho, com rebloqueio por tempo) é um **controle de acesso da interface, não uma
proteção criptográfica**. A chave do cofre no Keystore não exige autenticação do usuário e a biometria não usa
`CryptoObject`. Por isso:

- Protege quem pega o celular desbloqueado com o Klefki aberto em segundo plano, e mostra de novo a tela de bloqueio antes
  de "Mostrar segredo" e "Ver código".
- O cofre em repouso fica cifrado com AES-256-GCM e uma chave que não sai do Keystore; isso protege contra quem lê o arquivo
  fora do app, não contra quem executa código dentro do app.
- **Não protege** contra root, contra hooking, contra um build depurável assinado com o mesmo certificado, nem contra
  alguém que consiga ler a memória do processo: depois do bloqueio, o cofre e os códigos já calculados ainda podem estar
  na memória. Enquanto um fluxo externo (por exemplo, o seletor de arquivos) está aberto, o bloqueio é adiado por até 5
  minutos.

Dispositivo totalmente comprometido está fora do escopo (veja acima).

### O relay

- O relay é tratado como **honesto apenas quanto à disponibilidade** durante o pareamento: um relay malicioso pode negar
  serviço, mas sem a chave que só existe no QR não consegue sequestrar o pareamento nem ler as mensagens.
- Ele **vê metadados**: o canal, o espaço (`pair`, `req`, `res`), o tamanho e o horário de cada blob e o IP de quem chama.
  Como o canal é fixo por computador pareado, o relay (ou o log de acesso de um proxy na frente dele) consegue ligar o IP do
  computador ao do celular e os horários dos pedidos. Ele não vê site, código nem nome de conta. Veja
  [PRIVACY.md](PRIVACY.md).
- Quem hospeda o próprio relay controla esses metadados; o canal por pedido, que os reduziria, exigiria mudar o protocolo.

### Pareamento e o QR

O QR de pareamento carrega a chave que autentica o pareamento e vale por 2 minutos. A extensão aceita o primeiro
pareamento que abre com essa chave: **quem consegue ver o QR** (compartilhamento de tela, foto) e grava antes do celular
pode parear no lugar dele. Isso não vaza nenhum segredo TOTP; o celular legítimo mostra "Expirou". Não mostre o QR para
quem você não conhece e desfaça o pareamento de um computador que você não reconhece. Uma confirmação por código
compartilhado entre os dois lados depende de uma nova versão do protocolo.

### Nuvem, 12 palavras e backups

- As 12 palavras abrem o cofre na nuvem, restauram todos os códigos e permitem apagar a nuvem. Guarde-as fora do celular e
  fora do cofre de senhas que você protege com o próprio Klefki.
- O arquivo `.totp` é protegido por uma senha de, no mínimo, 12 caracteres (PBKDF2-SHA256, 600 mil iterações): quem obtém o
  arquivo pode tentar adivinhar a senha offline.
- Com a nuvem ligada, os ajustes de segurança (como o tempo de bloqueio) sincronizam entre os aparelhos do mesmo cofre.

### Área de transferência

Os códigos copiados são marcados como sensíveis e apagados depois de 15, 30 ou 60 segundos (30 por padrão), mas só se a
área de transferência ainda tiver aquele código. Outros apps com acesso à área de transferência, teclados e ferramentas de
sincronização podem ler o código nesse intervalo.

### O que a extensão faz e não faz

Ela preenche o campo, nunca envia o formulário, só pede código de abas visíveis e confere de novo a origem da página antes
de preencher. Pede acesso a todos os sites para detectar o campo de código.
