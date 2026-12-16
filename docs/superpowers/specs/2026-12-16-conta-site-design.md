# Klefki · Ligar conta e site (design curto)

Data: 2026-12-16. Aprovado pelo usuário: "ligar conta e site de forma explícita, sem depender de adivinhar pelo nome".

## Por que
No portal `portaldeassinaturas.vivo.com.br`, o pedido de código não encontrou a conta, mesmo depois de o usuário
escolhê-la uma vez. A busca adivinha pelo nome do emissor ("Portal de Assinaturas Vivo"), e a escolha lembrada vale só
para o par computador + origem exata. Por isso basta o login cair noutro domínio, o pareamento ser refeito ou o formato da
escolha mudar para a ligação se perder. O usuário quer que, depois de ligar a conta ao site uma vez, ela seja encontrada
sempre.

## O que muda
- `Account` ganha `sites: List<String>`, com padrão vazio. Cada item é uma origem exata: esquema, host e porta, por
  exemplo `https://portaldeassinaturas.vivo.com.br`.
- Ao enviar um código pela folha de pedido, depois de "Enviado", a origem do pedido entra em `sites` daquela conta (sem
  repetir). Vale para todos os caminhos: Confirm, Pick e "Escolher conta mesmo assim".
- A busca (`DomainMatch.candidates`) devolve nesta ordem, sem repetição:
  1. a escolha lembrada do computador;
  2. as contas cujo `sites` contém a origem exata do pedido;
  3. as contas que casam pelo nome.
- **O envio automático continua exigindo a escolha lembrada daquele computador**, a regra R13/R15 e o achado I3 da revisão.
  - Uma conta ligada ao site faz a folha abrir direto nela, em Confirm, com um toque para enviar, em qualquer computador.
  - Só um computador em que o usuário já confirmou envia sem toque.
  - Motivo: um computador pareado por um QR hostil não pode receber códigos sem toque só porque a conta está ligada ao
    site.
- Em "Editar conta" (frame 4.2) entra a seção "Sites":
  - uma linha por origem, mostrando o host sem esquema, como na folha de pedido (R16);
  - um botão de remover em cada linha;
  - sem seção quando a lista está vazia.
  - Não há "adicionar à mão": a ligação nasce do uso (YAGNI; volta se o usuário pedir).
- `sites` vai no backup (é dado da conta) e na nuvem, quando ela existir.

## Fora do escopo
Correspondência por e-mail do rótulo, lista de sufixos públicos completa, adicionar site à mão.

## Abordagens consideradas
- **Ligação na conta (escolhida):** funciona em qualquer computador e sobrevive a um novo pareamento.
- **Só ampliar a escolha lembrada para valer em todo computador:** reabre o I3, porque daria envio sem toque para
  computador hostil. Descartada.
- **Adivinhar melhor pelo nome:** já foi feito em `717963b` e não basta quando o login acontece noutro domínio.

## Para quem constrói
Nomes, mensagens e testes ficam a seu critério, seguindo o código existente. Teste mínimo: uma conta com `sites`
contendo a origem é candidata mesmo com emissor sem relação; e o envio a partir de outro computador abre Confirm, não
Sending.
