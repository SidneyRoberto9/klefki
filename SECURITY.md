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
  Ele não vê site, código nem nome de conta. Veja [PRIVACY.md](PRIVACY.md).
- No pareamento v2 cada pedido usa um canal próprio, derivado do segredo da sessão, mas isso esconde pouco do relay. O
  celular consulta de uma vez os canais do pedido anterior, do atual e do seguinte, então o relay liga todos os canais de
  um mesmo par, mesmo se os IPs mudarem. O IP do computador e o do celular também se encontram em cada canal. O ganho real
  é só não haver um identificador fixo guardado no relay. Numa sessão v1 (app ou extensão anteriores à v0.5.0) o canal é
  fixo por computador.
- Quem hospeda o próprio relay controla esses metadados.

### Pareamento e o QR

O QR de pareamento carrega a chave que autentica o pareamento e vale por 2 minutos. A extensão aceita o primeiro
pareamento que abre com essa chave: **quem consegue ver o QR** (compartilhamento de tela, foto) e grava antes do celular
pode parear no lugar dele. Isso não vaza nenhum segredo TOTP; o celular legítimo mostra "Expirou". Não mostre o QR para
quem você não conhece e desfaça o pareamento de um computador que você não reconhece.

Com app e extensão a partir da v0.5.0 (protocolo v2), as duas telas mostram o mesmo código de 6 dígitos, e o pareamento
só conclui depois de "Confirmar" no celular **e** "Os códigos são iguais" no popup. O celular grava primeiro, só depois de
receber e apagar o ack da extensão; a extensão grava só depois de ver que o celular apagou esse ack. Quem vê o QR e
responde antes do celular faz o popup mostrar um código diferente do celular, e o usuário cancela. Contra um QR trocado
(de outra extensão), o código só protege se você o comparar com o popup do **seu** navegador: quem mostra o QR trocado é
a outra ponta e pode mostrar o mesmo código. Cancelar de um lado avisa o outro, que para de esperar.

Limite: a extensão ainda aceita a resposta v1 de apps antigos, que não tem código. Nesse caso o popup pergunta "Parear
com <nome do celular>?", avisa que o pareamento não tem código de confirmação e só grava depois de "Parear mesmo assim";
as opções mostram o pareamento como "sem código de confirmação". Quem vê o QR pode usar essa resposta v1, então a defesa
continua sendo não mostrar o QR e conferir o nome antes de clicar. O app antigo já se considera pareado quando o popup
pergunta; se você cancelar, remova o computador no celular.

Desparear: no v2, remover o computador no celular avisa a extensão no pedido seguinte ("O pareamento foi removido no
celular"); desparear na extensão avisa o celular se o app for aberto no minuto seguinte. Fora disso, remova também do outro
lado. Um computador v2 removido no celular fica guardado, escondido da lista, até o próximo pedido dele ou por no máximo 30
dias: nesse tempo o celular continua consultando os canais dele, mas nunca manda código para ele.

### Nuvem, 12 palavras e backups

- As 12 palavras abrem o cofre na nuvem, restauram todos os códigos e permitem apagar a nuvem. Guarde-as fora do celular e
  fora do cofre de senhas que você protege com o próprio Klefki.
- O arquivo `.totp` é protegido por uma senha de, no mínimo, 12 caracteres (PBKDF2-SHA256, 600 mil iterações): quem obtém o
  arquivo pode tentar adivinhar a senha offline.
- Uma conta excluída fica 90 dias na Lixeira, com o segredo, no cofre, na nuvem e nos backups feitos nesse tempo. "Apagar
  de vez" na Lixeira tira o segredo do cofre; versões antigas da nuvem e backups antigos continuam com ele.
- Com a nuvem ligada, os ajustes de segurança (como o tempo de bloqueio) sincronizam entre os aparelhos do mesmo cofre.

### Área de transferência

Os códigos copiados são marcados como sensíveis e apagados depois de 15, 30 ou 60 segundos (30 por padrão), mas só se a
área de transferência ainda tiver aquele código. Outros apps com acesso à área de transferência, teclados e ferramentas de
sincronização podem ler o código nesse intervalo.

### O que a extensão faz e não faz

Ela preenche o campo, nunca envia o formulário, só pede código de abas visíveis e confere de novo a origem da página antes
de preencher. Pede acesso a todos os sites para detectar o campo de código.
