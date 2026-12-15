# Klefki (antes sid-totp) · Preencher no PC + versão iOS

Aprovado pelo usuário em 2026-12-14 (conversa). Escopo deste documento: o desenho no Doop
(canvas `ifKNX9ge_D`) e as regras que o código vai seguir depois. Nada de código ainda.

## Intenção
O app de TOTP passa a ter Android e iOS e um complemento no computador (GNOME e Windows).
Uma página no PC pede o código, o usuário abre o app no celular, autentica, e o código
aparece no campo da página, sem outro passo. Motivo: parar de digitar 6 dígitos olhando o celular.

## Objetivos
- Extensão de navegador (Chrome, Edge, Firefox; igual no GNOME e no Windows) que detecta o campo
  de TOTP, mostra o QR de pareamento e preenche o código.
- No app: atender o pedido do PC logo depois do desbloqueio; parear e remover computadores nos Ajustes.
- Versão iOS de cada tela Android, ao lado dela, para validar, com as limitações do iOS.

## Não objetivos
- Notificação no celular (push FCM/APNs). Decisão do usuário: o gatilho é abrir o app.
- App de sistema no GNOME/Windows e preenchimento fora do navegador (apps nativos).
- Detectar qual conta a página quer além do domínio.

## Antiobjetivos
- Preencher código em site diferente do que pediu (golpe). O código só entra se a aba continua
  na mesma origem do pedido.
- Servidor que consiga ler código, segredo ou site pedido.

## Abordagens consideradas
- **(a) Extensão de navegador — escolhida pelo usuário.** Única que vê o campo e sabe quando ele
  aparece; preenche sem passo extra. Cobre só páginas web.
- (b) App de sistema (extensão do GNOME + bandeja do Windows): cobre apps nativos, mas o pedido é
  disparado na mão e o GNOME/Wayland pede permissão do sistema para digitar.
- (c) As duas: dobro de superfícies para desenhar e manter.

## Como funciona (decidido)
1. **Pareamento.** A extensão gera um par de chaves (X25519) e mostra um QR com a chave pública,
   um id de canal e o endereço do repasse. O app lê o QR (Viewfinder já existente), deriva a chave
   compartilhada e guarda o computador com nome ("Notebook · Chrome").
2. **Repasse.** Extensão não recebe conexões e o celular não é chamado sem push, então os dois se
   encontram num servidor de repasse mínimo, hospedado pelo usuário. Ele só guarda blobs cifrados
   de ponta a ponta, por canal, com validade de 60 s.
3. **Pedido.** A extensão detecta o campo (`autocomplete="one-time-code"` e heurística de nome,
   tamanho e rótulo). Publica no repasse um pedido cifrado com a origem da aba e a hora. O popup
   mostra "Abra o Klefki no celular". Se não detectar, o popup tem o botão "Pedir código".
4. **Atender.** Ao abrir (e depois da biometria), o app busca pedidos pendentes dos computadores
   pareados.
   - Uma conta com o domínio do pedido: envia sozinho, mostra "Enviado" e volta para a lista.
   - Várias (ex.: 5 contas Google): o usuário escolhe; o app lembra a última por site.
   - Nenhuma: aviso "Nenhuma conta para <site>" e escolha manual.
   - Pedido com mais de 60 s: "Pedido expirou", nada é enviado.
5. **Preencher.** A extensão recebe o código cifrado, confere que a aba ainda está na origem do
   pedido, preenche o campo (eventos `input` e `change`) e mostra "Preenchido". Não envia o
   formulário.

## Telas no Doop (escopo confirmado)
- **Extensão (popup do navegador):** não pareada (QR), pareada e ociosa, aguardando o celular,
  preenchida, expirou, site sem conta.
- **App, pedido do PC:** envio automático, escolher entre várias contas, site sem conta, pedido
  expirado.
- **App, Ajustes › Computadores pareados:** lista, parear por QR, remover.
- **iOS:** versão de cada tela Android ao lado dela. Muda só o que o sistema impõe; o app (cores,
  fonte JetBrains Mono, componentes) é o mesmo.

## Limites do iOS (o que muda no desenho)
- Face ID/Touch ID (`LocalAuthentication`) é UI do sistema: o app define só o texto de motivo
  (`localizedReason`) e o de `NSFaceIDUsageDescription`. Falhas caem no código do aparelho.
- Alerta de permissão da câmera é do sistema, com o texto de `NSCameraUsageDescription`.
- Toque longo continua abrindo a folha do app (o iOS não obriga `UIContextMenu`).
- Sem equivalente a `currentNetworkTimeClock()`: o aviso de relógio fora de sincronia não existe no iOS.
- Barra de status com a ilha/entalhe e home indicator no lugar da barra de gestos; fonte do sistema
  (SF Pro) na UI do sistema.
- O iOS não mostra confirmação própria ao copiar: o estado "copiado" da linha continua.
- `UIPasteboard` aceita `expirationDate` e `localOnly`: a limpeza da área de transferência funciona
  mesmo com o app fechado (no Android não).
- Sem `FLAG_SECURE`: o iOS não bloqueia captura de tela; o ajuste equivalente é esconder o conteúdo no seletor de apps.

## Fica para quem construir
- Protocolo exato do repasse (WebSocket ou long-polling), formato do blob e rotação de chave.
- Heurística de detecção do campo e lista de sites testados.
- Mecanismo de Kotlin Multiplatform/Compose Multiplatform ou app iOS nativo.
