# Klefki · Nuvem com criptografia ponta a ponta

Data: 2026-12-16. Pedido do usuário: salvar os códigos na nuvem, cifrados ponta a ponta, no relay dele no Coolify, em
armazenamento persistente, com "a garantia de que isso não será perdido de todo modo".

## Por que
Hoje o cofre existe só no celular, e a única cópia é o backup que o usuário exporta à mão. Se o celular for perdido,
quebrar ou o app for desinstalado sem backup recente, os códigos somem, e com eles o acesso às contas. O usuário quer
uma cópia automática e sempre atualizada fora do celular, que ele controla, sem que ninguém, nem o servidor, consiga
ler.

## Metas
- Cópia automática do cofre a cada mudança, sem o usuário lembrar de fazer backup.
- Restaurar tudo num celular novo (ou reinstalado) só com o código de recuperação.
- Três cópias independentes:
  1. o celular;
  2. o banco Postgres no Coolify, com a última versão e a anterior;
  3. o backup diário desse banco no Cloudflare R2, fora do servidor.
- O servidor, o R2 e quem tiver acesso a eles não conseguem ler nada: só blobs cifrados no celular.

## Não metas
- Conta de usuário com e-mail, ou login com senha num site.
- Compartilhar contas entre pessoas.
- Sincronizar computadores pareados e escolhas por computador (`computers`, `siteChoices`). Ficam fora, como no
  backup: pareamento é por aparelho.
- iOS (plano 5). O formato e o protocolo já servem para ele.

## Anti-metas (falha mesmo que "funcione")
- Qualquer dado legível (segredo, código, emissor, rótulo, site, nome de grupo) chega ao servidor ou ao R2.
- Uma sincronização apaga ou sobrescreve contas sem deixar como voltar. Toda escrita deixa a versão anterior no
  histórico.
- A sincronização falha em silêncio: o usuário acha que está salvo e não está.
- Quem rouba só o token de escrita (sem o código de recuperação) consegue apagar o histórico.
- A cópia local para de funcionar ou fica mais lenta por causa da nuvem: o app nunca espera a rede para mostrar códigos.

## Decisões do usuário
- Ponta a ponta, guardado no relay do Coolify, em armazenamento persistente (Postgres), com backup diário no R2 e a
  cópia do celular: "os 3".
- Código de recuperação: 12 palavras, mostrado na ativação (era 24; trocado em 2026-12-16: 128 bits já bastam para
  uma chave aleatória, e é metade para anotar e digitar).
- Versões guardadas: só a última e a anterior (decisão do usuário, 2026-12-16, para não acumular espaço). A anterior
  é o único "voltar um passo" se um envio apagar contas por engano.
- Bucket R2 dedicado: `klefki-backup`, já criado e cadastrado no Coolify como armazenamento de backup "Klefki Backup
  (R2)" (uuid `yayep0owl3uwum6kzcgbd1pb`, conexão validada).

## Abordagens consideradas
- **Código de recuperação como única chave (escolhida).** Um segredo aleatório de 128 bits, mostrado como 12
  palavras. Dele saem, por HKDF, o id do cofre na nuvem, o token de escrita e a chave de cifra.
  - Ganho: não há senha fraca para adivinhar, e um vazamento do banco ou do R2 não permite ataque de dicionário.
  - Custo: perder o código e o celular ao mesmo tempo é perder a nuvem. Mitigação: o app mostra o código de novo a
    qualquer momento, atrás da biometria, e lembra o usuário de guardá-lo.
- **Senha escolhida pelo usuário + nome de usuário.** É mais fácil de lembrar, mas a chave sai da senha: quem obtiver o
  banco ou o R2 pode tentar senhas offline. Descartada, porque contraria "ninguém consegue ler".
- **Arquivo num Google Drive do usuário.** Não é o relay dele no Coolify, que é o que ele pediu. Descartada.

## O desenho

### Chaves
- **Raiz:** `root`, 16 bytes aleatórios gerados no celular ao ativar a nuvem. As 12 palavras são `root` codificado
  com a lista BIP-39 em português (128 bits + 4 de checksum = 12 palavras). O checksum detecta palavra errada na
  digitação.
- **Derivação:** HKDF-SHA256 de `root`, sem salt. Cada `info` dá um valor de 32 bytes:
  - `vaultId`: `info "klefki/cloud/id"`, base64url;
  - `writeToken`: `info "klefki/cloud/write"`, base64url. O servidor guarda só `SHA-256(writeToken)`;
  - `encKey`: `info "klefki/cloud/enc"`, AES-256-GCM.
- `root` fica guardado dentro do cofre local, que já é cifrado no aparelho.

### Blob
- **Conteúdo:** `AES-256-GCM(encKey, iv aleatório de 12 bytes, json do cofre sem computers e siteChoices)`, com AAD
  `"klefki/cloud|<vaultId>|<version>"`. O AAD impede trocar blobs entre versões e cofres.
- **Envelope:** `{"v":1,"iv":…,"ct":…}`, que o servidor guarda opaco.
- **Limite:** 256 KiB por blob, folgado para milhares de contas (um cofre de 100 contas tem cerca de 30 KiB).

### Servidor (relay, mesmo app no Coolify)
- Banco Postgres novo no mesmo projeto do Coolify, com o volume persistente do Coolify.
- Backup agendado diário para "Klefki Backup (R2)", com retenção de 30 dias.
- Tabelas:
  - `vaults(id text pk, token_hash bytea, version int, updated_at)`;
  - `versions(vault_id, version, blob bytea, created_at)`, com pk `(vault_id, version)`.
- **Retenção (decisão do usuário, 2026-12-16):**
  - O servidor guarda só a versão mais recente e a anterior; cada envio apaga as demais.
  - Limite de 60 escritas por hora por cofre.
  - Custo aceito: dois envios ruins seguidos (bug ou token roubado) empurram a última versão boa para fora. Sobram a
    cópia do celular e o backup diário do banco no R2.
- Endpoints, todos com `Authorization: Bearer <writeToken>` (o servidor compara hashes; o id sozinho não abre nada):
  - `PUT /v1/vault/{id}` com `If-Match: <version>`. Grava `version + 1`.
    - Versão diferente da atual: `409` com a versão atual.
    - Cofre novo: `If-Match: 0` cria o cofre e grava os hashes do token de escrita e do `deleteToken` (enviado no corpo da criação).
  - `GET /v1/vault/{id}`: última versão (blob e número).
  - `GET /v1/vault/{id}/versions`: lista de números e datas (no máximo duas).
  - `GET /v1/vault/{id}/versions/{n}`: a versão anterior.
  - `DELETE /v1/vault/{id}` com `Authorization: Bearer <deleteToken>`: só para "Gerar código novo" (ver Casos de borda).
    O token de escrita não apaga nada.
- **Acesso aberto, com cotas (decisão do usuário, 2026-12-16):** qualquer instalação do app pode criar um cofre, sem
  convite. As cotas protegem o servidor:
  - no máximo 5 cofres novos por IP a cada 24 h (`429` além disso);
  - no máximo `MAX_VAULTS` cofres no total (variável de ambiente, padrão 500; `507` além disso);
  - o `507` aparece na linha "Nuvem" do app (nunca falha calada). Não há cota de bytes por cofre: com duas versões
    de no máximo 256 KiB, um cofre não passa de 512 KiB.
- Limite de taxa por IP e por cofre. Os logs não registram corpo, token nem id inteiro.
- Os endpoints de repasse atuais (`/v1/c/...`) não mudam.

### Casos de borda (decisões de quem desenhou, depois da revisão; regra: nunca perder)
- **Restaurar da nuvem num celular que já tem contas:**
  - funde o local com a nuvem (união por id, a edição mais recente vence) e envia o resultado;
  - nunca substitui o local.
  - Se o celular já sincronizava com outro código, o app avisa que vai trocar de cofre, funde e passa a usar o novo.
    O cofre antigo fica no servidor.
- **"Restaurar esta versão" traz de volta, não substitui:**
  - contas e grupos que existiam naquela versão e foram apagados ou alterados depois voltam com `updatedAt` atual;
  - o que foi criado depois continua.
  - Isso evita que uma restauração apague contas novas.
- **`root` não vai no backup em arquivo.** O arquivo é protegido só pela senha do backup, e levar `root` abriria um
  ataque de dicionário contra a nuvem.
  - Restaurar um arquivo não reconecta a nuvem: o app pergunta se a pessoa já tem um código ("Já tenho um código" ou
    "Criar nuvem nova").
- **"Desativar" e depois "Ativar" no mesmo celular reaproveitam o mesmo código.**
  - "Gerar código novo" (para código vazado) cria um cofre novo e apaga o antigo no servidor.
  - O apagamento usa um `deleteToken` derivado de `root` (`info "klefki/cloud/delete"`), diferente do token de
    escrita: só quem tem as 12 palavras apaga.
  - Esse é o único DELETE, e as cópias do R2 continuam pelos 30 dias delas.

### Sincronização no app
- **Envio:** depois de cada mudança no cofre (debounce de 2 s), sempre em segundo plano. Um envio que falha tenta de
  novo com espera crescente e na próxima abertura do app.
- **Leitura:** ao abrir/desbloquear o app, busca a versão da nuvem. Se ela for mais nova que a última que este
  aparelho viu (outro aparelho escreveu), funde e depois envia.
- **Fusão:**
  - Por id de conta e de grupo. Contas e grupos ganham `updatedAt`, e a edição mais recente vence.
  - Exclusão vira marca (`deletedAt`), guardada 90 dias para que outro aparelho não ressuscite a conta.
  - Ordem e configurações: vence a mais recente.
  - Num `409`: buscar, fundir, reenviar.
- **Status visível:**
  - Em Ajustes, a linha "Nuvem" mostra "Salvo há 2 min", "Enviando…" ou "Sem conexão desde <data>".
  - Se passar 3 dias sem envio com sucesso havendo mudanças pendentes, a lista de códigos mostra um aviso neutro.

### Telas (novas, desenhadas no Doop antes do código, pelo processo de design)
- **Ajustes → Nuvem, desligada:** explicação curta e "Ativar nuvem".
- **Ativar:**
  - mostra as 12 palavras;
  - pede para confirmar 3 delas, sorteadas;
  - oferece copiar e "Salvar como arquivo".
  - Só depois do primeiro envio com sucesso mostra "Nuvem ativa".
- **Ajustes → Nuvem, ligada:** status, "Ver código de recuperação" (biometria), "Versão anterior" (data e número de
  contas da versão anterior, com "Restaurar esta versão", que cria uma nova versão e não apaga nada) e "Desativar".
- **Primeira abertura (frame 1.3) e Importar (6.3):** "Restaurar da nuvem", onde a pessoa digita as 12 palavras e o
  app baixa, decifra e liga a nuvem com o mesmo código.

## Garantia, com honestidade
"Não perder de todo modo" vira três cópias em lugares diferentes, mais a versão anterior no banco e 30 dias de backups no R2. A perda só acontece se o celular, o servidor do Coolify e o R2 se perderem juntos, ou se o usuário perder o
celular **e** o código de recuperação. O código de recuperação é a peça que só o usuário pode guardar: o app vai
insistir nisso. O backup manual em arquivo continua existindo.

## Restrições
- O relay segue em Node, com o driver `pg` como dependência (a primeira dependência de produção do relay). Deploy no
  Coolify a partir do push na `main`, como hoje. Criar o Postgres e o agendamento de backup no Coolify faz parte do
  trabalho; o usuário já autorizou.
- A criptografia no app usa a mesma `cryptography-kotlin` do pareamento e do backup.
- Os vetores de teste (`protocol/vectors.json` ou um arquivo novo) fixam a derivação e o blob para o Android e o
  futuro iOS.
- Textos em pt-BR, no tom do app.

## Para quem constrói
Ficam a seu critério:
- nomes, estrutura dos arquivos e esquema exato das migrações;
- os números de debounce e retry, desde que dentro do que está escrito;
- de onde vem a lista BIP-39 em português (arquivo oficial do repositório `bitcoin/bips`, embutido como recurso).

Os frames do Doop vêm antes das telas.
