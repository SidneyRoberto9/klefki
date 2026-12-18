# DESIGN.md · Klefki (antes sid-totp)

> Se este arquivo e o código discordarem, o código vale até a pessoa decidir. Anote o conflito em Perguntas abertas.

## Produto
App Android de autenticação em dois fatores (TOTP, RFC 6238), feito em Kotlin com Jetpack Compose.
Guarda contas (serviço + usuário + segredo) e mostra o código de 6 dígitos de cada uma, renovado a cada 30 s.
Trabalho principal: abrir, achar a conta e copiar o código antes que ele expire, sem errar.
Escopo (pedido do usuário, 2026-12-14): app completo — lista de códigos, bloqueio por biometria, adicionar
(QR, chave manual, importar), detalhe/editar, excluir, reordenar, ajustes e backup (exportar/importar).
O design vive no Doop; o código Compose vem depois, a partir dele.
Escopo ampliado (pedido do usuário, 2026-12-14): Android **e iOS**, mais uma **extensão de navegador** (Chrome/Edge/
Firefox, no GNOME e no Windows) que preenche o código no campo da página depois que o usuário abre o app no celular
(sem notificação). Especificação: `docs/superpowers/specs/2026-12-14-pc-autofill-ios-design.md`.

## Público e voz
Um usuário técnico (o dono), no próprio celular. Rótulos em pt-BR, curtos e diretos, como no
Whismur e no Pawmi. Termos técnicos mantidos (TOTP, QR, segredo, Base32). Erros impessoais:
"Não foi possível <ação>." (assumido, segue o glossário do Whismur).

## Clima
Palavras: escuro, preciso, de terminal — mesma família visual do Whismur e do Pawmi.
Nunca como: cor por conta ou por seção, gradientes, brilho, glassmorphism, skeuomorfismo de cofre ou
cadeado 3D, ícones genéricos no lugar do logo do serviço, texto pequeno, sair da paleta. (assumido, herdado dos dois)

## Marca
Fonte do design system: tokens do Whismur (`/home/sid/www/linux/whismur/src/tokens.json`, espelhados
nos canvases Doop `VMfOKaN7Bp` e `Mj1Tmb-fT6` do Pawmi). Nenhuma cor nova fora dessa lista (única exceção: o contorno de controle, abaixo). Regra 60-30-10:
- 60% fundo: `#0F1011` (ground), `#16171A` (surface).
- 30% estrutura: `#1F2125` (surface-2), `#2B2E33` (linhas), `#41454C` (linha em hover), `#6F747B` (contorno de controle: campo, chave desligada, caixa, rádio e segmentos; ≥ 3:1 sobre ground, surface e surface-2, WCAG 1.4.11; testado em `ControlBorderContrastTest`), `#A2A6AD` (texto secundário),
  `#8A8F97` (texto apagado: placeholder e desabilitado; valor atual de `whismur/src/tokens.json`), `#E8E9EB` (tinta).
- 10% acento: `#A970FF` só em estado ativo (ação primária, foco, seleção, código copiado); `#2A2142` como fundo suave;
  `#BC8FFF` em hover/pressionado; `#0F1011` sobre o acento.
- Semânticas com o mesmo significado dos irmãos: `#5FC98A` ok, `#E6D05C` aviso, `#EE6A5F` perigo.
- JetBrains Mono em tudo, pesos 400 e 600. Raios 6px controles, 12px cartões/folhas/diálogos, 3px trilhos.
  Espaçamento 4/8/12/16/24/32.

## Referências
- Popover do Whismur/sid-mixer (canvas `VMfOKaN7Bp`) — pegar: título mono, rótulo de seção minúsculo, linha =
  ícone à esquerda + nome + detalhe cinza + valor à direita, rodapé com resumo; evitar: nada, é a mesma família.
- Linha do Pawmi (canvas `Mj1Tmb-fT6`) — pegar: ícone em quadrado 36px surface-2, barra fina de 4px embaixo com
  trilho sempre presente (altura da linha não muda entre estados), cor do estado com significado; evitar: nada.

## Restrições
- Superfície: telefone Android, desenhado a 390×844 (assumido), barra de status e navegação por gestos do sistema.
- Implementação em Jetpack Compose (Material 3 por baixo, tema próprio com estes tokens). Tamanho de toque mínimo 48dp.
- Conteúdo dinâmico: 0, 1 e ~30 contas; nomes longos de serviço e de usuário (e-mails compridos).
- Código de 6 dígitos (8 também possível), período de 30 s (60 s também possível).
- Tema escuro só (assumido). Contraste WCAG AA na tinta e no texto secundário. TalkBack lê o código dígito a dígito.
- Movimento só em mudança de estado e no contador do tempo; respeitar "remover animações" do Android.
- Limites da plataforma (verificados em developer.android.com, 2026-12-14):
  - BiometricPrompt é UI do sistema: o app define só título, subtítulo, descrição e (sem PIN liberado) o texto do
    botão negativo. Com `DEVICE_CREDENTIAL` o sistema oferece o PIN no lugar do botão negativo. Bloqueio por tentativas
    cai sozinho no PIN; o app não sabe o tempo restante. Sem accent, tremida ou contador dentro do prompt.
  - Diálogo de permissão da câmera, teclado (IME), barra de status e de gestos são do sistema.
  - Android 13+ mostra a própria confirmação de cópia; sem snackbar próprio de cópia. Códigos e segredos vão com
    `ClipDescription.EXTRA_IS_SENSITIVE`.
  - Android 10+: o app só mexe na área de transferência com foco; a limpeza após o prazo só funciona com o app aberto
    (ou ao voltar a ele).
  - Sincronia do relógio só no Android 13+ (`SystemClock.currentNetworkTimeClock()`), sem permissão de internet; é dica,
    não segurança.
  - `TextOverflow.MiddleEllipsis` (Compose 1.8+) só em uma linha.
- Limites do iOS (2026-12-14): Face ID é UI do sistema (o app define só `localizedReason`, fallback e cancelar);
  alerta de permissão da câmera é do sistema (texto de `NSCameraUsageDescription`); sem confirmação própria do
  sistema ao copiar (o estado "copiado" da linha fica); `UIPasteboard` com `expirationDate` limpa a área de
  transferência mesmo com o app fechado; sem hora de rede, então não há aviso de relógio fora de sincronia.
- Extensão: só vê páginas web; detecta `autocomplete="one-time-code"` + heurística; preenche só se a aba continua na
  origem do pedido; nunca envia o formulário. Sem push: o celular busca o pedido quando o app abre; os dois se
  encontram num repasse mínimo hospedado pelo usuário, com dados cifrados de ponta a ponta e validade de 60 s.

## Registro de decisões
- 2026-12-14 — Paleta, fonte e raios iguais aos do Whismur e do Pawmi, sem cor nova — pedido do usuário.
- 2026-12-14 — Design no Doop, em canvas próprio, com os tokens copiados do Whismur — pedido do usuário.
- 2026-12-14 — Escopo: app completo (lista, bloqueio, adicionar, detalhe, excluir, reordenar, ajustes, backup) — escolha do usuário.
- 2026-12-14 — Passadas de unslop repetidas sobre as telas antes de entregar — pedido do usuário.
- 2026-12-14 — Canvas Doop `ifKNX9ge_D` (sid-totp · Autenticador Android): tokens copiados do Whismur; página "Telas" (1.x códigos, 2.1 bloqueio, 3.x adicionar, 4.x conta, 6.x ajustes/backup) e página "Estados e movimento" (folhas de estado 3 colunas, frames de movimento ao vivo 1.5 e 4.6, folha de componentes 0.0).
- 2026-12-14 — Contador do período: trilho de 3px sob a linha + "18 s", não anel — numa lista longa os trilhos alinham e leem num relance (como a barra do Pawmi). Nos últimos 5 s só o trilho e o número ficam warn; os dígitos ficam tinta.
- 2026-12-14 — Toque na linha copia; toque longo abre o menu da conta. Copiado = fundo accent-soft, dígitos accent e check por 1,2 s + snackbar "Código copiado".
- 2026-12-14 — Logos de serviço monocromáticos (tinta) com inicial como reserva — logo colorido daria uma cor por conta, que o clima proíbe.
- 2026-12-14 — Ação principal sempre embaixo (BottomActionBar acima do teclado/gestos) e seta de voltar em toda tela abaixo da raiz.
- 2026-12-14 — warn só para código expirando e relógio fora de sincronia; aviso de segurança (mostrar segredo) é neutro.
- 2026-12-14 — E-mail longo corta no meio (Compose `TextOverflow.MiddleEllipsis`); no design a parte local mantém ao menos 6 caracteres e o domínio corta depois.
- 2026-12-14 — Componentes com entrada animada (BottomSheet, Dialog, Snackbar, BiometricPrompt) têm `motion=frozen` por padrão nas folhas estáticas; `live` só nos frames de movimento.
- 2026-12-14 — Três rodadas de unslop: por grupo de telas, entre telas por página, e final nos componentes.
- 2026-12-14 — Grupos de contas: manuais (o usuário cria, nomeia e escolhe as contas; grupo pode misturar serviços) + sugestão única "5 contas do Google estão soltas na lista" com Agrupar e X — escolha do usuário.
- 2026-12-14 — GroupHeader: linha de 56px inteira é o toggle, chevron gira 200 ms; aberto ganha fundo surface; fio fecha cada grupo; logo do serviço se o grupo é de um serviço só, pasta se misto. Abrir 200 ms com cascata de 20 ms, fechar 160 ms; estado aberto/fechado é lembrado.
- 2026-12-14 — Código expirando dentro de grupo fechado não muda o cabeçalho: todas as contas de 30 s expiram juntas e o cabeçalho ficaria amarelo a cada 30 s.
- 2026-12-14 — Dentro de grupo de um serviço só, a linha mostra a conta (parte local) como título e o domínio embaixo; serviço e logo já estão no cabeçalho.
- 2026-12-14 — Menu do grupo: Renomear, Escolher contas, Excluir grupo (as contas continuam na lista). Sem "Desagrupar" separado: teria o mesmo efeito. Criar grupo é tela cheia (lista longa + teclado).
- 2026-12-14 — Apelido opcional por conta: título da linha dentro de grupo de um serviço só; fora, "apelido · e-mail" na segunda linha. Resolve e-mails que começam igual.
- 2026-12-14 — Desenho ajustado aos limites do Android (ver Restrições): prompt de biometria e diálogo de permissão como UI do sistema, sem snackbar de cópia, limpeza da área de transferência só com o app aberto, relógio só no 13+.
- 2026-12-14 — Animações de 1.5, 1.10 e 4.6 verificadas no Chrome real (Playwright na máquina sid): rodam em laço, sem erro de script. 4.6 passou o "Concluir" para a barra inferior, como o 4.4.
- 2026-12-14 — UI do sistema (barra de status, BiometricPrompt, PIN, diálogo de permissão, teclado) usa `--font-system` (Roboto) e `--radius-system` (28px), para ler como Android; a UI do app continua JetBrains Mono — pedido do usuário. Ícone `camera` no Icon; TextField ganhou `state=copied` (segredo copiado).
- 2026-12-14 — Preencher no PC por extensão de navegador, não app de sistema no GNOME/Windows: é a única que vê o campo e sabe quando ele aparece — escolha do usuário.
- 2026-12-14 — Sem notificação push: o gatilho é abrir o app — decisão do usuário. Por isso existe um repasse mínimo (a extensão não recebe conexões).
- 2026-12-14 — Envio automático só quando uma única conta tem o domínio do site; várias → escolher (lembra a última); nenhuma → aviso neutro + "Ignorar pedido" como ação primária. O domínio aparece sempre inteiro (RequestHeader quebra linha em vez de cortar) — defesa contra golpe.
- 2026-12-14 — iOS: as telas do app são as mesmas do Android (pedido do usuário); só o sistema muda: PhoneChrome platform=ios, FaceIdPrompt, IosAlert, Keyboard platform=ios. Telas lado a lado na página "Telas · Android | iOS" (iOS 430px à direita de cada Android); folhas de estado iOS só onde o sistema muda algo (2.2, 3.4, 3.5, 6.6).
- 2026-12-14 — Botões do IosAlert na cor de tinta do app (accent): no iOS o alerta usa o tintColor do app.
- 2026-12-14 — iOS não bloqueia captura de tela (sem FLAG_SECURE): o ajuste vira "Esconder no seletor de apps".
- 2026-12-14 — Novos frames: Telas 6.7/6.8 (computadores pareados, parear) e 8.1–8.5 (pedido do computador), cada um com o par iOS; Estados 6.10 e folhas iOS 2.2/3.4/3.5/6.6 (x 8000); página "Extensão do navegador" 7.1–7.5.
- 2026-12-14 — Logo "Campo" (escolha do usuário entre 6 conceitos): contorno de campo de texto com o cursor esperando, em accent sobre placa grafite, na família do ícone do Whismur. Diz o que o produto faz (o código chega no campo) sem letra nem cadeado. Corte pequeno (cursor vira ponto) para ≤ 24 px. Kit em `brand/logo/final/` (guia em `GUIDELINES.md`, gerado por `brand/logo/build.py`). No Doop: componente BrandMark, usado no AppMark, no cabeçalho do ExtPopup e no ícone da extensão no BrowserWindow.
- 2026-12-14 — Nome do app: **Klefki** (escolha do usuário), o Pokémon que guarda chaves — como o app guarda os segredos TOTP. Segue a linha Whismur/Pawmi. Na UI e em texto "Klefki"; o wordmark é minúsculo ("klefki", JetBrains Mono SemiBold) para manter o tom mono. Arquivos do kit renomeados `klefki-*`. Pasta do repositório renomeada para `klefki/` e pacote de código para `dev.sid.klefki` (caminhos `code` dos componentes no Doop atualizados); nomes de classe com prefixo `Totp` (TotpIcon, TotpBottomSheet) ficam, porque descrevem o domínio, não o app. Risco: nome é marca da Nintendo; publicar em loja pode exigir outro nome.
- 2026-12-15 — Repasse publicado no Coolify (projeto SidApps, app `klefki-relay`) em `https://relay.naofoibugfoifeature.com.br`, construído do Dockerfile em `relay/` do repositório privado `klefki` no GitHub. A extensão e o app usam esse endereço por padrão.
- 2026-12-16 — Ícone sem bloco elevado: o bloco da família Whismur (sombra embaixo + borda clara) parecia 3D e o usuário não gostou. Ícone, PNGs legados do Android, ícones 128/48 da extensão e assinaturas escuras usam o bloco chapado (surface-2, raio 26/128, sem borda); glifo 3/128 abaixo do centro do bloco. O ícone adaptativo já era chapado.
- 2026-12-16 — Frame 4.2 ganha a seção "Sites" depois do banner TOTP: uma linha por origem ligada à conta (ícone globe, botão X "Remover <host>"), com uma nota curta em ink-dim. O host aparece inteiro e quebra linha, nunca reticências (R16), porque é o que o usuário confere contra phishing. Sem seção quando a lista está vazia e sem "adicionar à mão": a ligação nasce do envio do código. Pedido do usuário: ligar conta e site de forma explícita.
- 2026-12-16 — Logo trocado de "Campo" para "Tempo" (escolha do usuário; antes ele recusou o "Furo", uma variação do campo, por não parecer profissional nem de autenticador): arco de 300° com pontas redondas, aberto do meio-dia às 2 h, como os 30 s do TOTP, e ponto no centro (o código). Campo desenhado lia como pedaço de interface; forma única, redonda e simétrica preenche o ícone e lê a 16 px. Corte pequeno (16–24 px) com traço e ponto mais grossos. Só escuro, sem versão clara. Kit em `brand/logo/final/` (guia em `GUIDELINES.md`, gerado por `brand/logo/build.py`). Ícones copiados para `androidApp/src/main/res` e `extension/icons/`; componente BrandMark no Doop atualizado (rev 3).
- 2026-12-16 — Nuvem (telas 6.11–6.18 no Doop): uma linha "Nuvem" própria em Ajustes, logo abaixo de segurança, com o status em texto ("Salvo há 2 min", "Sem conexão desde 14/12 · tenta de novo sozinho"); o status é sempre neutro e só a falha é dita como falha, com a próxima tentativa. Ativar exige ver as 24 palavras e confirmar 3 delas (4, 11, 19); "Nuvem ativa" só aparece depois do primeiro envio. Ver o código pede biometria e bloqueia captura de tela. "Gerar código novo" é a única ação danger (apaga o cofre antigo); "Desativar" não apaga nada e reativar reusa o mesmo código. Restaurar sempre junta, nunca substitui; "Restaurar esta versão" só traz contas de volta.
- 2026-12-16 — Código de recuperação é um campo só, multilinha (TextField `variant=words`), com colar e contagem "N de 24 palavras"; erros dizem a posição ("A palavra 7 não está na lista") e são checados no celular antes da rede. Mais leve que 24 caixas e aceita colar o arquivo inteiro. Sem par iOS: só a biometria muda (FaceIdPrompt).
- 2026-12-16 — Aviso "Mudanças não salvas na nuvem desde …" na lista de códigos só depois de 3 dias sem envio, como Banner info com "Ver" (abre Ajustes › Nuvem); some no próximo envio. Depois de restaurar de arquivo com a nuvem desligada, um diálogo oferece "Criar nuvem" ou "Tenho código"; voltar conta como "agora não" e não pergunta de novo. Entradas "Restaurar da nuvem" em 1.3 (botão ghost) e 6.3 (primeira origem).
- 2026-12-16 — Pedido do usuário depois de ver as telas: a nuvem guarda só a última versão e a anterior (para não acumular espaço), e o código de recuperação passa a 12 palavras (128 bits: na prática a mesma segurança, metade do trabalho). Sai a lista de versões (6.15 vira "Versão anterior", aberta direto da linha em 6.14, que fica desabilitada até o segundo envio); a confirmação pede as palavras 3, 7 e 10; o campo conta "N de 12 palavras". Substitui as menções a 24 palavras e às posições 4, 11, 19 nas duas entradas acima.
- 2026-12-18 — Auditoria (A11Y-002, UI-001/002): token `control-border` `#6F747B` (única cor nova; `line` 1,2:1 não serve de contorno de controle), conteúdo limitado a 560 dp de largura e centralizado, botões e segmentos com altura mínima de 48 dp e até 2 linhas, Reordenar com botões visíveis "Mover para cima/baixo" além da alça.

## Perguntas abertas
- AccountRow sem código e com ícone de envio foi montado com overrides nas folhas do pedido (8.x): virar variante `state=request` do componente se for usado de novo.
- Logo do serviço em cada conta (Google, GitHub…) ou só a inicial num quadrado? (assumido: logo real quando houver, inicial como fallback)
- Tema claro algum dia? (assumido não)
