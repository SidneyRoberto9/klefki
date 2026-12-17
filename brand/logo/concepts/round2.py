"""Conceitos do logo Klefki, rodada 2 (fora do "campo"). Preto primeiro.
Rode: uv run --with fonttools --with cairosvg --with pillow python brand/logo/concepts/round2.py
"""
import math
from pathlib import Path
import cairosvg
from PIL import Image
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

OUT = Path(__file__).parent
FONT = "/usr/share/fonts/truetype/jetbrains-mono-zorin-os/JetBrainsMonoNL-SemiBold.ttf"


def rrect(x, y, w, h, r):
    return (f"M{x+r} {y}H{x+w-r}A{r} {r} 0 0 1 {x+w} {y+r}V{y+h-r}A{r} {r} 0 0 1 {x+w-r} {y+h}"
            f"H{x+r}A{r} {r} 0 0 1 {x} {y+h-r}V{y+r}A{r} {r} 0 0 1 {x+r} {y}Z")


def ring(x, y, w, h, t, R):
    return rrect(x, y, w, h, R) + rrect(x + t, y + t, w - 2 * t, h - 2 * t, max(R - t, 4))


def arc_band(cx, cy, rm, t, a0, a1):
    """Faixa de arco (raio médio rm, espessura t) de a0 a a1 graus, horário, com pontas redondas."""
    ro, ri, c = rm + t / 2, rm - t / 2, t / 2
    p = lambda r, a: (cx + r * math.cos(math.radians(a)), cy + r * math.sin(math.radians(a)))
    large = 1 if (a1 - a0) % 360 > 180 else 0
    (ox0, oy0), (ox1, oy1), (ix1, iy1), (ix0, iy0) = p(ro, a0), p(ro, a1), p(ri, a1), p(ri, a0)
    f = lambda v: f"{v:.2f}"
    return (f"M{f(ox0)} {f(oy0)}A{ro} {ro} 0 {large} 1 {f(ox1)} {f(oy1)}A{c} {c} 0 0 1 {f(ix1)} {f(iy1)}"
            f"A{ri} {ri} 0 {large} 0 {f(ix0)} {f(iy0)}A{c} {c} 0 0 1 {f(ox0)} {f(oy0)}Z")


def circle(cx, cy, r):
    return f"M{cx} {cy-r}A{r} {r} 0 1 1 {cx} {cy+r}A{r} {r} 0 1 1 {cx} {cy-r}Z"


# Cada conceito: lista de caminhos (cada um com evenodd próprio), no grid 256.
CONCEPTS = {
    # D Tempo: os 30 s do TOTP como arco que se fecha; o ponto é o código.
    "d-tempo": [arc_band(128, 130, 86, 30, -30, 270), circle(128, 130, 24)],
    # E Chave: o olho da chave é o campo, a haste é o cursor, dois dentes.
    "e-chave": [ring(40, 24, 168, 112, 34, 40), "M102 136H140V166H192V196H140V204H178V232H102Z"],
    # F Cursor-k: o cursor | e o < formam um k mono; o < aponta para o campo à esquerda.
    "f-cursor-k": ["M42 32H82V224H42Z", "M98 164L158 104H214L154 164L214 224H158Z"],
}


def svg(vb, body):
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}">{body}</svg>\n'


def paths(ds, fill):
    return "".join(f'<path fill="{fill}" fill-rule="evenodd" d="{d}"/>' for d in ds)


def wordmark(size, x0, base):
    font = TTFont(FONT)
    gs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm
    pen, x, s = SVGPathPen(gs), 0, size / upm
    for ch in "klefki":
        g = cmap[ord(ch)]
        gs[g].draw(TransformPen(pen, (s, 0, 0, -s, x0 + x * s, base)))
        x += gs[g].width
    return pen.getCommands(), x * s


word, ww = wordmark(108, 272, 166)
R = OUT / "renders"
R.mkdir(exist_ok=True)
sheet = Image.new("RGB", (3 * 560, 1000), "white")
for i, (name, ds) in enumerate(CONCEPTS.items()):
    sym = OUT / f"{name}-v1.svg"
    sym.write_text(svg("0 0 256 256", paths(ds, "#000")))
    (OUT / f"{name}-lockup.svg").write_text(svg(f"0 0 {round(272 + ww + 24)} 256", paths(ds, "#000") + f'<path fill="#000" d="{word}"/>'))
    # Ícone no bloco escuro, em cor, para julgar como ícone de app
    tile = OUT / f"{name}-tile.svg"
    tile.write_text(svg("0 0 128 128", '<rect x="4" y="4" width="120" height="120" rx="26" fill="#1F2125"/>'
                        f'<g transform="translate(24 24) scale(0.3125)">{paths(ds, "#A970FF")}</g>'))
    x = i * 560
    cairosvg.svg2png(url=str(sym), write_to=str(R / f"{name}.png"), output_width=512, output_height=512, background_color="white")
    sheet.paste(Image.open(R / f"{name}.png").convert("RGB").resize((400, 400)), (x + 80, 0))
    for j, s in enumerate([64, 32, 24, 16]):
        cairosvg.svg2png(url=str(sym), write_to=str(R / "t.png"), output_width=s, output_height=s, background_color="white")
        sheet.paste(Image.open(R / "t.png").convert("RGB"), (x + 40 + j * 110, 430))
    cairosvg.svg2png(url=str(tile), write_to=str(R / "t.png"), output_width=192, output_height=192)
    dark = Image.new("RGB", (520, 260), (15, 16, 17))
    t = Image.open(R / "t.png").convert("RGBA"); dark.paste(t, (20, 34), t)
    for j, s in enumerate([64, 32, 16]):
        cairosvg.svg2png(url=str(tile), write_to=str(R / "t.png"), output_width=s, output_height=s)
        t = Image.open(R / "t.png").convert("RGBA"); dark.paste(t, (250 + j * 90, 100), t)
    sheet.paste(dark, (x + 20, 520))
    cairosvg.svg2png(url=str(OUT / f"{name}-lockup.svg"), write_to=str(R / "t.png"), output_height=96, background_color="white")
    sheet.paste(Image.open(R / "t.png").convert("RGB"), (x + 24, 820))
(R / "t.png").unlink()
sheet.save(R / "overview-r2-v1.png")
print("ok")
