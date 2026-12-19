# Privacidade / Privacy

**Summary (English).** Klefki has no accounts, ads or analytics of its own. Your TOTP secrets never leave your phone in
plaintext. Three things do cross the network: (1) end-to-end encrypted pairing messages through a relay, kept in memory
for 60 seconds; (2) an optional end-to-end encrypted copy of your vault, which the relay keeps in a database (the last 10
versions, deleted after 400 days without use); (3) the QR scanner of the Android app uses Google ML Kit, whose bundled
library ships Google's metrics transport. The relay sees IP addresses, channel ids, timings and message sizes, but never
a code, a site or an account name. Details below, in Portuguese.

Este documento descreve o que o Klefki envia pela rede, o que nunca sai do aparelho e por quanto tempo cada coisa é
guardada. Vale para o app Android, a extensão de navegador e o relay publicado em
`https://relay.naofoibugfoifeature.com.br`.

## O que nunca sai do aparelho em texto claro

- Os segredos TOTP (chaves Base32) e o `vault.bin`, que fica cifrado no aparelho com AES-256-GCM e uma chave do Android
  Keystore.
- Os códigos gerados, a não ser dentro de uma mensagem selada de ponta a ponta para o computador que você pareou.
- A senha do backup e as 12 palavras de recuperação da nuvem.

O Klefki não tem conta de usuário, anúncios nem telemetria própria.

## O que sai do aparelho

### Pareamento e pedidos de código (relay)

- O QR de pareamento leva um endereço do relay, um canal aleatório de 128 bits e a chave pública da extensão.
- Cada mensagem entre o computador e o celular (pareamento, pedido, código) é selada com AES-256-GCM antes de sair. O
  relay guarda só esse blob selado, na memória, por **60 segundos**, e o apaga quando o consumidor termina. Nada disso vai
  para disco.
- O que o relay enxerga: o canal, o nome do espaço (`pair`, `req` ou `res`), o tamanho e o horário de cada blob e o
  **endereço IP** de quem fez a chamada. Ele não vê o site, o código nem o nome da conta, que estão dentro do blob selado.
- Com app e extensão a partir da v0.5.0 (protocolo v2), cada pedido usa um canal próprio, derivado do segredo da sessão;
  o canal do QR só serve ao pareamento. Isso esconde pouco: o celular consulta de uma vez os canais do pedido anterior, do
  atual e do seguinte, então o relay liga todos os canais de um par, e ainda vê o IP do computador e o do celular no mesmo
  canal a cada pedido, e os horários. Até dois pedidos seguidos sem resposta reaproveitam um canal.
  Num pareamento antigo (v1) o canal é fixo por computador, e o relay (ou o log de acesso de um proxy na frente dele)
  consegue ligar o IP do computador ao do celular e os horários dos pedidos. O relay não registra pedidos nem corpos; só erros internos, sem
  conteúdo. Os logs de acesso do proxy do servidor publicado não são controlados por este repositório. Quem quiser evitar
  isso pode hospedar o próprio relay (veja `relay/README.md`) e apontar a extensão para ele.

### Cópia na nuvem (opcional, desligada por padrão)

- O app sela o cofre antes de enviar. As chaves de cifra e os tokens são derivados de uma raiz que existe só no aparelho e
  nas 12 palavras de recuperação. O servidor nunca recebe a raiz.
- O que o servidor guarda por cofre: um identificador derivado, o hash SHA-256 dos tokens de escrita e de apagar, a versão,
  a data de criação, o horário do último acesso (`last_access_at`, atualizado no máximo uma vez por dia e usado só para
  a expiração abaixo) e o blob selado. Não guarda o IP.
- **Retenção:** as últimas 10 versões cifradas de cada cofre; um cofre sem acesso por 400 dias é apagado. "Desativar
  nuvem" no app só para de enviar: a cópia cifrada continua no servidor. "Gerar código novo" cria um cofre novo e apaga o
  antigo.
- Quem tem as 12 palavras abre o cofre, restaura todos os códigos e apaga a nuvem. Guarde-as fora do celular.
- **Lixeira:** uma conta excluída vai para a Lixeira e o segredo dela continua no cofre do aparelho, nas cópias da nuvem
  e nos backups `.totp` feitos nesse tempo, até ser apagada de vez ou completar 90 dias. Para tirar um segredo vazado
  de circulação, use "Apagar de vez" na Lixeira.

### Leitor de QR do app (Google ML Kit)

O app lê QR (contas e pareamento) com `com.google.mlkit:barcode-scanning`, a variante com o modelo **empacotado** no APK.
A leitura da imagem acontece no aparelho, mas a biblioteca traz o transporte de métricas do Google (Firebase
Datatransport, `TransportBackendDiscovery` e `CctBackendFactory` no manifesto mesclado, mais a permissão
`ACCESS_NETWORK_STATE`, que o app também declara por conta própria para saber quando a rede volta e reenviar à nuvem o que ficou pendente; ele só lê se há rede, não o que passa por ela). Segundo a divulgação de dados do ML Kit, o SDK pode enviar ao Google, por HTTPS, métricas de
desempenho e uso, configuração da API, versão do SDK, códigos de erro e identificadores por instalação. O ML Kit não
documenta uma forma de desligar isso. O que o SDK de fato envia a partir deste APK **ainda não foi medido**; o roteiro
está em [docs/validacao-em-aparelho.md](docs/validacao-em-aparelho.md). A divulgação do Google não lista o conteúdo dos QR
lidos como dado enviado, mas isso também não foi verificado.

### Extensão de navegador

A extensão pede acesso a todos os sites (`<all_urls>`) para detectar o campo de código e ler a origem da aba. Ela só
envia ao relay a origem da aba, dentro de uma mensagem selada. No Firefox, a extensão declara
`data_collection_permissions: none`: a extensão em si não coleta dados; o tráfego com o relay é o descrito acima.

## Servidor padrão

O app (cópia na nuvem) e a extensão (pareamento) usam por padrão `https://relay.naofoibugfoifeature.com.br`, mantido
pelo autor. A extensão permite trocar o relay nas opções, e o app usa o relay que vem no QR de pareamento. O código do
relay está em `relay/` e pode ser hospedado por qualquer pessoa.

## Contato

Dúvidas e pedidos relacionados a privacidade: abra um relatório privado, como descrito em [SECURITY.md](SECURITY.md).
