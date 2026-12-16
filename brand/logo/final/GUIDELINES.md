# Klefki · Guia da marca

## Ideia

**Campo**: o contorno de um campo de texto com o cursor esperando. É exatamente o que o Klefki faz: o código chega
sozinho no campo que pede o TOTP. O desenho segue a família do Whismur: placa grafite e um único glifo de traço
grosso e cantos redondos, na cor de destaque.

**Nome**: Klefki, o Pokémon que guarda chaves e nunca as solta, como o app guarda os segredos TOTP no celular. Segue a
linha de nomes dos outros projetos (Whismur, Pawmi).

## Partes

| Peça | Arquivo | Uso |
|---|---|---|
| Símbolo | `svg/klefki-symbol.svg` | Padrão, ≥ 32 px |
| Símbolo pequeno | `svg/klefki-symbol-small.svg` | ≤ 24 px: traço mais grosso, cursor vira ponto |
| Ícone (placa) | `svg/klefki-icon.svg` | Avatar, cabeçalho da extensão, docs |
| Horizontal | `svg/klefki-horizontal-dark.svg` / `-light.svg` | README, site, cabeçalhos |
| Empilhada | `svg/klefki-stacked-dark.svg` | Telas de abertura, capas |
| Uma cor | `svg/klefki-symbol-black.svg` / `-white.svg` | Impressão, fundos de foto, carimbos |

Wordmark: JetBrains Mono SemiBold, convertida em contornos (licença SIL OFL 1.1, que permite uso em logotipo).
O wordmark é em minúsculas ("klefki"); em texto corrido o nome é "Klefki". Não redigite o nome com a fonte: use sempre os arquivos.

## Cores

| Nome | HEX | RGB | Papel |
|---|---|---|---|
| Destaque | `#A970FF` | 169 112 255 | Glifo |
| Superfície 2 | `#1F2125` | 31 33 37 | Placa do ícone |
| Linha | `#41454C` | 65 69 76 | Borda da placa |
| Fundo | `#0F1011` | 15 16 17 | Fundos escuros, wordmark na versão clara |
| Tinta | `#E8E9EB` | 232 233 235 | Wordmark no escuro |

O destaque sobre a superfície 2 tem contraste de 4,95:1 (5,85:1 sobre o fundo). Sobre branco cai para 3,26:1, ainda acima dos 3:1 de elementos gráficos; use a versão horizontal clara (glifo no
destaque, texto quase preto) ou a versão preta.

## Área de proteção e tamanhos

- Área livre em volta: a largura da barra do cursor (1/8 da largura do símbolo) em todos os lados. Nada entra nela.
- Mínimo do símbolo padrão: 32 px. Abaixo disso, troque para o corte pequeno (mínimo 16 px).
- Mínimo da horizontal: 96 px de largura.

## Fundos

- **Sim:** grafite (`#0F1011`, `#1F2125`), branco, cinzas claros; foto escura só com a versão branca.
- **Não:** sobre o próprio roxo, sobre fotos movimentadas, sobre gradientes.

## Não faça

- Esticar, girar ou inclinar o símbolo.
- Trocar o cursor por outro caractere ou mover sua posição.
- Recolorir com cores fora da tabela, adicionar sombra, brilho ou gradiente.
- Contornar o glifo (ele já é um contorno: duplicar a linha some com a ideia).
- Usar o símbolo padrão abaixo de 32 px.

## Plataformas

| Destino | Pasta | Observação |
|---|---|---|
| Android | `android/` | Ícone adaptativo (frente, fundo, monocromático para Material You) + mipmaps legados + 512 da Play Store. Copie `android/res/` para `app/src/main/res/`. |
| iOS | `ios/AppIcon-1024.png` | Opaco, sem cantos: o iOS aplica a máscara. Um único tamanho no catálogo do Xcode. |
| Extensão | `extension/` | 16 e 32 usam o corte pequeno; 48 e 128 usam a placa. Referencie no `manifest.json` em `icons` e `action.default_icon`. |
| Web | `web/` | `favicon.ico`, `favicon.svg`, PNGs, `site.webmanifest`; cole `head-snippet.html` no `<head>`. |

## Origem

Todos os arquivos saem de `brand/logo/build.py` (e `web/` de `export_variants.py`). Mude a geometria lá e gere de
novo; não edite os arquivos finais à mão.

## Marca registrada

"Klefki" é marca da Nintendo / The Pokémon Company: uso pessoal ou open source tem risco baixo, mas publicar em loja
(Play Store, App Store, Chrome Web Store) com esse nome pode gerar pedido de remoção. Este desenho também não passou por busca de anterioridade. Antes de registrar ou usar comercialmente, faça uma busca no INPI
e no USPTO/EUIPO e uma busca reversa de imagem: o motivo "campo com cursor" é simples e pode ter parentes.
