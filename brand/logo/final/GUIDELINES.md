# Klefki · Guia da marca

## Ideia

**Tempo**: os 30 segundos do TOTP num arco que se fecha, aberto do meio-dia às 2 horas; o ponto no centro é o
código. Fala a língua de autenticador (o tempo do código) sem cadeado nem escudo, numa forma só, redonda e simétrica,
que preenche o ícone. O arco aberto e o ponto são as duas partes fixas: sem a abertura vira um alvo, sem o ponto vira
um indicador de carregamento.

**Nome**: Klefki, o Pokémon que guarda chaves, como o app guarda os segredos TOTP no celular. Segue a linha de nomes
dos outros projetos (Whismur, Pawmi).

## Partes

| Peça | Arquivo | Uso |
|---|---|---|
| Símbolo | `svg/klefki-symbol.svg` | Padrão, a partir de 32 px |
| Símbolo pequeno | `svg/klefki-symbol-small.svg` | 16 a 24 px: traço e ponto mais grossos, abertura maior |
| Ícone (bloco) | `svg/klefki-icon.svg` / `-icon-small.svg` | Avatar, cabeçalho da extensão, docs |
| Horizontal | `svg/klefki-horizontal-dark.svg` | README, site, cabeçalhos |
| Empilhada | `svg/klefki-stacked-dark.svg` | Telas de abertura, capas |
| Wordmark | `svg/klefki-wordmark-dark.svg` | Só quando o símbolo já aparece por perto |
| Uma cor | `svg/klefki-*-black.svg` / `-white.svg` / `klefki-symbol-ink.svg` | Impressão, carimbo, foto escura |

Wordmark: "klefki" em minúsculas, JetBrains Mono NL SemiBold convertida em contornos (licença SIL OFL 1.1, que
permite uso em logotipo). Em texto corrido o nome é "Klefki". Não redigite o nome com a fonte: use os arquivos.

## Cores

A marca só existe no escuro. Não há versão clara: em papel ou fundo claro, use a versão preta de uma cor.

| Nome | HEX | RGB | Papel |
|---|---|---|---|
| Acento | `#A970FF` | 169 112 255 | Símbolo |
| Tinta | `#E8E9EB` | 232 233 235 | Wordmark |
| Superfície 2 | `#1F2125` | 31 33 37 | Bloco do ícone |
| Fundo | `#0F1011` | 15 16 17 | Fundo das assinaturas |
| Superfície | `#16171A` | 22 23 26 | Cabeçalhos e cartões onde a assinatura aparece |

O acento sobre a superfície 2 tem contraste de 4,95:1 (5,85:1 sobre o fundo). No app, o roxo continua só em estado
ativo; o símbolo é a única peça fixa em acento. Sem gradiente, brilho ou sombra.

## Área de proteção e tamanhos

- Área livre em volta: a espessura do arco (cerca de 1/7 da largura do símbolo) em todos os lados.
- Na horizontal, o espaço entre símbolo e wordmark é fixo (o dos arquivos); não aproxime nem afaste.
- Símbolo padrão: mínimo 32 px. Entre 16 e 24 px, use o corte pequeno. Abaixo de 16 px, não use.
- Horizontal: mínimo 96 px de largura. Empilhada: mínimo 64 px de largura.

## Fundos

- **Sim:** `#0F1011`, `#16171A`, `#1F2125`; foto escura e calma só com a versão branca.
- **Não:** sobre o roxo, sobre fotos movimentadas, sobre gradientes, sobre fundo claro (exceto a versão preta).

## Não faça

- Fechar o arco, mudar o tamanho ou a posição da abertura, ou animar o arco como carregamento infinito.
- Tirar o ponto do centro ou trocá-lo por número, letra ou ícone.
- Usar o corte pequeno acima de 24 px, ou o padrão abaixo de 32 px.
- Esticar, girar, inclinar ou espelhar o símbolo (a abertura sempre do meio-dia às 2 horas).
- Recolorir fora da tabela, dar uma cor por conta, adicionar sombra, brilho, gradiente ou volume.
- Contornar o símbolo ou colocá-lo dentro de outro círculo.

## Plataformas

| Destino | Pasta | Observação |
|---|---|---|
| Android | `android/` | Ícone adaptativo (frente, fundo e monocromático para Material You) + mipmaps legados + `play-store-512.png`. Copie `android/res/` para `androidApp/src/main/res/`. |
| iOS | `ios/AppIcon-1024.png` | Opaco e sangrado: o iOS aplica a máscara. |
| Extensão | `extension/` | 16 e 32 usam o corte pequeno; 48 e 128, o símbolo padrão no bloco. Copie para `extension/icons/`. |
| Web | `web/` | `favicon.ico` e `favicon.svg` (corte pequeno), PNGs 192/512/apple-touch (símbolo padrão), `site.webmanifest`; cole `head-snippet.html` no `<head>`. |
| Apresentação | `board/klefki-board.html`, `board/slides/` | Marca em uso: ícone, README, terminal, aba, site, adesivo. |

## Origem

Tudo em `svg/`, `android/`, `ios/` e `extension/` sai de `brand/logo/build.py`:

```bash
uv run --with fonttools --with cairosvg --with pillow python brand/logo/build.py
```

`web/` sai do `export_variants.py` da skill logo-design: os favicons com `--favicon-source svg/klefki-symbol-small.svg`
e os PNGs 192/512/apple-touch sem ele, para usar o símbolo padrão. Mude a geometria no `build.py` e gere de novo; não edite os
arquivos finais à mão.

## Marca registrada

"Klefki" é marca da Nintendo / The Pokémon Company: em uso pessoal ou open source o risco é baixo, mas publicar em loja
(Play Store, App Store, Chrome Web Store) com esse nome pode gerar pedido de remoção. O desenho não passou por busca de
anterioridade: antes de registrar ou usar comercialmente, faça busca no INPI e no USPTO/EUIPO e uma busca reversa de
imagem.
