"""Conceitos do logo Klefki (variações do "Campo"). Preto primeiro.
Rode: uv run --with fonttools python brand/logo/concepts/build.py
"""
from pathlib import Path
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

OUT = Path(__file__).parent
FONT = "/usr/share/fonts/truetype/jetbrains-mono-zorin-os/JetBrainsMonoNL-SemiBold.ttf"

def rrect(x, y, w, h, r):
    return (f"M{x+r} {y}H{x+w-r}A{r} {r} 0 0 1 {x+w} {y+r}V{y+h-r}A{r} {r} 0 0 1 {x+w-r} {y+h}"
            f"H{x+r}A{r} {r} 0 0 1 {x} {y+h-r}V{y+r}A{r} {r} 0 0 1 {x+r} {y}Z")

# Campo no grid 256: moldura 216x144, traço 26, raio externo 38 / interno 12; centro óptico y=126.
RING = rrect(20, 54, 216, 144, 38) + rrect(46, 80, 164, 92, 12)

CONCEPTS = {
    # A: o campo e o cursor esperando.
    "a-campo": RING + rrect(72, 96, 26, 60, 4),
    # B: o cursor atravessa a borda do campo, como uma chave entrando.
    "b-furo": ("M58 54A38 38 0 0 0 20 92V160A38 38 0 0 0 58 198V172A12 12 0 0 1 46 160V92A12 12 0 0 1 58 80Z"
               "M112 54H198A38 38 0 0 1 236 92V160A38 38 0 0 1 198 198H112V172H198A12 12 0 0 0 210 160V92"
               "A12 12 0 0 0 198 80H112Z" + rrect(72, 34, 26, 184, 4)),
    # C: o cursor é também um buraco de fechadura (ponto + haste).
    "c-fechadura": RING + "M85 92A21 21 0 0 1 98 129.5V158H72V129.5A21 21 0 0 1 85 92Z",
}

def svg(vb, body):
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}">{body}</svg>\n'

def wordmark(text, size, x0, base):
    font = TTFont(FONT)
    gs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm
    pen, x, s = SVGPathPen(gs), 0, size / upm
    for ch in text:
        g = cmap[ord(ch)]
        gs[g].draw(TransformPen(pen, (s, 0, 0, -s, x0 + x * s, base)))
        x += gs[g].width
    return pen.getCommands(), x * s

word, ww = wordmark("klefki", 108, 272, 166)
for name, d in CONCEPTS.items():
    (OUT / f"{name}-v2.svg").write_text(svg("0 0 256 256", f'<path fill="#000" fill-rule="evenodd" d="{d}"/>'))
    (OUT / f"{name}-lockup.svg").write_text(svg(f"0 0 {round(272 + ww + 24)} 256",
        f'<path fill="#000" fill-rule="evenodd" d="{d}"/><path fill="#000" d="{word}"/>'))
print("ok", round(ww))
