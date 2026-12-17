"""Gera o kit da marca Klefki (conceito "Tempo": os 30 s do TOTP num arco que se fecha; o ponto é o código).
Rode: uv run --with fonttools --with cairosvg --with pillow python brand/logo/build.py
"""
import math
from pathlib import Path
import cairosvg
from PIL import Image
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

OUT = Path(__file__).parent / "final"
FONT = "/usr/share/fonts/truetype/jetbrains-mono-zorin-os/JetBrainsMonoNL-SemiBold.ttf"
ACCENT, SURFACE2, GROUND, INK = "#A970FF", "#1F2125", "#0F1011", "#E8E9EB"


def rrect(x, y, w, h, r):
    return (f"M{x+r} {y}H{x+w-r}A{r} {r} 0 0 1 {x+w} {y+r}V{y+h-r}A{r} {r} 0 0 1 {x+w-r} {y+h}"
            f"H{x+r}A{r} {r} 0 0 1 {x} {y+h-r}V{y+r}A{r} {r} 0 0 1 {x+r} {y}Z")


def arc_band(cx, cy, rm, t, a0, a1):
    """Faixa de arco (raio médio rm, espessura t) de a0 a a1 graus, sentido horário, pontas redondas."""
    ro, ri, c = rm + t / 2, rm - t / 2, t / 2
    p = lambda r, a: (round(cx + r * math.cos(math.radians(a)), 2), round(cy + r * math.sin(math.radians(a)), 2))
    large = 1 if (a1 - a0) % 360 > 180 else 0
    (ox0, oy0), (ox1, oy1), (ix1, iy1), (ix0, iy0) = p(ro, a0), p(ro, a1), p(ri, a1), p(ri, a0)
    return (f"M{ox0} {oy0}A{ro} {ro} 0 {large} 1 {ox1} {oy1}A{c} {c} 0 0 1 {ix1} {iy1}"
            f"A{ri} {ri} 0 {large} 0 {ix0} {iy0}A{c} {c} 0 0 1 {ox0} {oy0}Z")


def circle(cx, cy, r):
    return f"M{cx} {cy-r}A{r} {r} 0 1 1 {cx} {cy+r}A{r} {r} 0 1 1 {cx} {cy-r}Z"


# Grid 256, centro 128,128. Padrão: arco de 300° (raio médio 86, traço 30), aberto do meio-dia às 2 h,
# como o tempo do TOTP correndo; ponto de raio 24 no centro (o código).
GLYPH = arc_band(128, 128, 86, 30, -30, 270) + circle(128, 128, 24)
GLYPH_BOX = (27, 27, 202, 202)
# Corte pequeno (<= 24 px): traço 40, ponto 30, abertura de 70° para não fechar com as pontas redondas.
SMALL = arc_band(128, 128, 84, 40, -20, 270) + circle(128, 128, 30)
SMALL_BOX = (24, 24, 208, 208)


def glyph(d, fill, tx=0, ty=0, s=1):
    return f'<path fill="{fill}" fill-rule="evenodd" transform="translate({tx:.3f} {ty:.3f}) scale({s:.5f})" d="{d}"/>'


def fit(box, cx, cy, width):
    """Escala e deslocamento que põem o centro de `box` em (cx, cy) com a largura `width`."""
    bx, by, bw, bh = box
    s = width / bw
    return cx - (bx + bw / 2) * s, cy - (by + bh / 2) * s, s


# Bloco chapado (sem sombra nem borda), raio 26/128, como no resto da família.
TILE = f'<rect x="4" y="4" width="120" height="120" rx="26" fill="{SURFACE2}"/>'


def svg(vb, body, w=None, h=None):
    size = f' width="{w}" height="{h}"' if w else ""
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}"{size}>{body}</svg>\n'


def write(rel, text):
    p = OUT / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text)
    return p


def png(svg_path, out_rel, size, bg=None):
    p = OUT / out_rel
    p.parent.mkdir(parents=True, exist_ok=True)
    cairosvg.svg2png(url=str(svg_path), write_to=str(p), output_width=size, output_height=size, background_color=bg)
    if bg:  # iOS e Android legado: sem alfa
        Image.open(p).convert("RGB").save(p)
    return p


def wordmark(size, x0, base, fill):
    font = TTFont(FONT)
    gs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm
    pen, x, s = SVGPathPen(gs), 0, size / upm
    for ch in "klefki":
        g = cmap[ord(ch)]
        gs[g].draw(TransformPen(pen, (s, 0, 0, -s, x0 + x * s, base)))
        x += gs[g].width
    return f'<path fill="{fill}" d="{pen.getCommands()}"/>', x * s


bx, by, bw, bh = GLYPH_BOX
sx, sy, sw, sh = SMALL_BOX

# 1. Símbolo solto e versões de uma cor (o branco é o reverso: mesma geometria, fundo escuro)
sym = write("svg/klefki-symbol.svg", svg(f"{bx} {by} {bw} {bh}", glyph(GLYPH, ACCENT)))
for name, fill in (("black", "#000000"), ("white", "#FFFFFF"), ("ink", INK)):
    write(f"svg/klefki-symbol-{name}.svg", svg(f"{bx} {by} {bw} {bh}", glyph(GLYPH, fill)))
small = write("svg/klefki-symbol-small.svg", svg(f"{sx} {sy} {sw} {sh}", glyph(SMALL, ACCENT)))

# 2. Ícone no bloco (círculo no centro 64,64) e corte pequeno no bloco
icon = write("svg/klefki-icon.svg", svg("0 0 128 128", TILE + glyph(GLYPH, ACCENT, *fit(GLYPH_BOX, 64, 64, 80)), 128, 128))
icon_small = write("svg/klefki-icon-small.svg",
                   svg("0 0 128 128", TILE + glyph(SMALL, ACCENT, *fit(SMALL_BOX, 64, 64, 88)), 128, 128))

# 3. Assinaturas. Só escuro: a marca não tem versão clara; papel claro usa a preta de uma cor.
# Horizontal: wordmark de 108 com as ascendentes centradas no símbolo; espaço = 48 (1,6 traço).
def horizontal(sym_fill, word_fill):
    d, w = wordmark(108, 277, 168, word_fill)
    return svg(f"{bx} {by} {round(277 + w - bx)} {bh}", glyph(GLYPH, sym_fill) + d)

def stacked(sym_fill, word_fill):
    # Wordmark de 72 (pouco mais largo que o símbolo); ascendentes de 54, 40 abaixo do símbolo.
    _, w = wordmark(72, 0, 0, word_fill)
    W, base = max(w, bw), bh + 40 + 54
    d, _ = wordmark(72, (W - w) / 2, base, word_fill)
    return svg(f"0 0 {round(W)} {base}", glyph(GLYPH, sym_fill, (W - bw) / 2 - bx, -by) + d)

for name, sf, wf in (("dark", ACCENT, INK), ("black", "#000000", "#000000"), ("white", "#FFFFFF", "#FFFFFF")):
    write(f"svg/klefki-horizontal-{name}.svg", horizontal(sf, wf))
    write(f"svg/klefki-stacked-{name}.svg", stacked(sf, wf))
write("svg/klefki-wordmark-dark.svg", (lambda d, w: svg(f"0 0 {round(w)} 82", d))(*wordmark(108, 0, 80, INK)))

# 4. Android: adaptativo (108 dp, zona segura 66 dp: círculo de 58) + monocromático + legado
tx, ty, s = fit(GLYPH_BOX, 54, 54, 58)
write("android/ic_launcher_foreground.svg", svg("0 0 108 108", glyph(GLYPH, ACCENT, tx, ty, s)))
write("android/ic_launcher_background.svg", svg("0 0 108 108", f'<rect width="108" height="108" fill="{SURFACE2}"/>'))
write("android/ic_launcher_monochrome.svg", svg("0 0 108 108", glyph(GLYPH, "#000000", tx, ty, s)))

def avd(fill):
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp"'
            f' android:viewportWidth="108" android:viewportHeight="108">\n'
            f'  <group android:translateX="{tx:.3f}" android:translateY="{ty:.3f}" android:scaleX="{s:.5f}" android:scaleY="{s:.5f}">\n'
            f'    <path android:fillColor="{fill}" android:fillType="evenOdd" android:pathData="{GLYPH}"/>\n  </group>\n</vector>\n')

write("android/res/drawable/ic_launcher_foreground.xml", avd(ACCENT))
write("android/res/drawable/ic_launcher_monochrome.xml", avd("#FF000000"))
write("android/res/values/ic_launcher_background.xml",
      f'<resources>\n  <color name="ic_launcher_background">{SURFACE2}</color>\n</resources>\n')
write("android/res/mipmap-anydpi-v26/ic_launcher.xml",
      '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
      '  <background android:drawable="@color/ic_launcher_background"/>\n'
      '  <foreground android:drawable="@drawable/ic_launcher_foreground"/>\n'
      '  <monochrome android:drawable="@drawable/ic_launcher_monochrome"/>\n</adaptive-icon>\n')
for dpi, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    png(icon, f"android/res/mipmap-{dpi}/ic_launcher.png", px)
play = write("android/play-store-512.svg", svg("0 0 512 512", f'<rect width="512" height="512" fill="{SURFACE2}"/>'
             + glyph(GLYPH, ACCENT, *fit(GLYPH_BOX, 256, 256, 290))))
png(play, "android/play-store-512.png", 512, SURFACE2)

# 5. iOS: 1024 opaco e sangrado (o iOS aplica a máscara)
ios = write("ios/AppIcon.svg", svg("0 0 1024 1024", f'<rect width="1024" height="1024" fill="{SURFACE2}"/>'
            + glyph(GLYPH, ACCENT, *fit(GLYPH_BOX, 512, 512, 580))))
png(ios, "ios/AppIcon-1024.png", 1024, SURFACE2)

# 6. Extensão (Chrome/Edge/Firefox): 128/48 com o símbolo padrão, 32/16 com o corte pequeno
for px in (128, 48):
    png(icon, f"extension/icon-{px}.png", px)
for px in (32, 16):
    png(icon_small, f"extension/icon-{px}.png", px)

# 7. Prévia para revisão, no fundo do app
prev = Image.new("RGB", (1200, 560), (15, 16, 17))

def paste(p, xy, size):
    im = Image.open(p).convert("RGBA").resize((size, size), Image.LANCZOS)
    prev.paste(im, xy, im)

paste(png(icon, "_preview/icon.png", 256), (30, 30), 256)
paste(OUT / "ios/AppIcon-1024.png", (320, 30), 256)
paste(png(OUT / "android/ic_launcher_foreground.svg", "_preview/fg.png", 256), (610, 30), 256)
x = 900
for px in (128, 48, 32, 16):
    prev.paste(Image.open(OUT / f"extension/icon-{px}.png").convert("RGBA"), (x, 100), Image.open(OUT / f"extension/icon-{px}.png").convert("RGBA"))
    x += px + 16
cairosvg.svg2png(url=str(OUT / "svg/klefki-horizontal-dark.svg"), write_to=str(OUT / "_preview/h.png"), output_height=160)
h = Image.open(OUT / "_preview/h.png").convert("RGBA")
prev.paste(h, (30, 350), h)
prev.save(OUT / "_preview/kit.png")
print("ok", OUT)
