"""Gera o kit da marca Klefki (conceito "Campo": o campo do código com o cursor esperando).
Rode: uv run --with fonttools --with cairosvg --with pillow python brand/logo/build.py
"""
import os, re
from pathlib import Path
import cairosvg
from PIL import Image
from fontTools.ttLib import TTFont
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen

OUT = Path(__file__).parent / "final"
ACCENT, SURFACE2, LINE_HOVER, GROUND, INK = "#A970FF", "#1F2125", "#41454C", "#0F1011", "#E8E9EB"

def rrect(x, y, w, h, r):
    return (f"M{x+r} {y}H{x+w-r}A{r} {r} 0 0 1 {x+w} {y+r}V{y+h-r}A{r} {r} 0 0 1 {x+w-r} {y+h}"
            f"H{x+r}A{r} {r} 0 0 1 {x} {y+h-r}V{y+r}A{r} {r} 0 0 1 {x+r} {y}Z")

# Glifo no grid 128 (centro óptico da face do bloco = 64,60). Moldura de 10, cursor 10x16.
GLYPH = rrect(24, 37, 80, 46, 16) + rrect(34, 47, 60, 26, 6) + rrect(42, 52, 10, 16, 5)
GLYPH_BOX = (24, 37, 80, 46)
# Corte pequeno (<= 24 px): moldura de 14, cursor 12x12, folgas maiores.
SMALL = rrect(16, 34, 96, 52, 20) + rrect(30, 48, 68, 24, 6) + rrect(42, 54, 12, 12, 6)
SMALL_BOX = (16, 34, 96, 52)

def glyph(d, fill, tx=0, ty=0, s=1):
    return f'<path fill="{fill}" fill-rule="evenodd" transform="translate({tx} {ty}) scale({s})" d="{d}"/>'

TILE = (f'<rect x="12" y="20" width="104" height="96" rx="22" fill="{GROUND}"/>'
        f'<rect x="13" y="13" width="102" height="94" rx="21" fill="{SURFACE2}" stroke="{LINE_HOVER}" stroke-width="2"/>')
FLAT_TILE = f'<rect x="4" y="4" width="120" height="120" rx="26" fill="{SURFACE2}"/>'

def svg(vb, body, w=None, h=None):
    size = f' width="{w}" height="{h}"' if w else ""
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{vb}"{size}>{body}</svg>\n'

def write(rel, text):
    p = OUT / rel; p.parent.mkdir(parents=True, exist_ok=True); p.write_text(text); return p

def png(svg_path, out_rel, size, bg=None):
    p = OUT / out_rel; p.parent.mkdir(parents=True, exist_ok=True)
    cairosvg.svg2png(url=str(svg_path), write_to=str(p), output_width=size, output_height=size, background_color=bg)
    if bg:  # iOS/Android legado: sem alfa
        Image.open(p).convert("RGB").save(p)
    return p

def wordmark(text, size, x0, base, fill):
    font = TTFont("/usr/share/fonts/truetype/jetbrains-mono-zorin-os/JetBrainsMonoNL-SemiBold.ttf")
    gs, cmap, upm = font.getGlyphSet(), font.getBestCmap(), font["head"].unitsPerEm
    pen, x, s = SVGPathPen(gs), 0, size / upm
    for ch in text:
        g = cmap[ord(ch)]; gs[g].draw(TransformPen(pen, (s, 0, 0, -s, x0 + x * s, base))); x += gs[g].width
    return f'<path fill="{fill}" d="{pen.getCommands()}"/>', x * s

bx, by, bw, bh = GLYPH_BOX
sx, sy, sw, sh = SMALL_BOX

# 1. Símbolo solto (sem bloco) e versões de uma cor
sym = write("svg/klefki-symbol.svg", svg(f"{bx} {by} {bw} {bh}", glyph(GLYPH, ACCENT)))
write("svg/klefki-symbol-black.svg", svg(f"{bx} {by} {bw} {bh}", glyph(GLYPH, "#000000")))
write("svg/klefki-symbol-white.svg", svg(f"{bx} {by} {bw} {bh}", glyph(GLYPH, "#FFFFFF")))
small = write("svg/klefki-symbol-small.svg", svg(f"{sx} {sy} {sw} {sh}", glyph(SMALL, ACCENT)))

# 2. Ícone (bloco da família Whismur) e corte pequeno em bloco plano
icon = write("svg/klefki-icon.svg", svg("0 0 128 128", TILE + glyph(GLYPH, ACCENT, 0, 0), 128, 128))
icon_small = write("svg/klefki-icon-small.svg", svg("0 0 128 128", FLAT_TILE + glyph(SMALL, ACCENT, 0, 4), 128, 128))

# 3. Assinaturas
d_dark, w = wordmark("klefki", 150, 300, 183, INK)
write("svg/klefki-horizontal-dark.svg", svg(f"0 0 {int(300 + w + 8)} 256",
      f'<g transform="scale(2)">{TILE}{glyph(GLYPH, ACCENT)}</g>' + d_dark))
d_light, w = wordmark("klefki", 150, 300, 183, GROUND)
write("svg/klefki-horizontal-light.svg", svg(f"0 0 {int(300 + w + 8)} 256",
      glyph(GLYPH, ACCENT, 24 - bx * 2.6, 140 - (by + bh / 2) * 2.6, 2.6) + d_light))
d_st, w = wordmark("klefki", 96, 0, 0, INK)
SW = max(w, 256) + 96
write("svg/klefki-stacked-dark.svg", svg(f"0 0 {int(SW)} 448",
      f'<g transform="translate({(SW-256)/2} 24) scale(2)">{TILE}{glyph(GLYPH, ACCENT)}</g>'
      + wordmark("klefki", 96, (SW-w)/2, 400, INK)[0]))

# 4. Android: ícone adaptativo (108 dp, zona segura 66 dp) + monocromático (ícones temáticos) + legado
s = 52 / bw; tx = 54 - (bx + bw / 2) * s; ty = 54 - (by + bh / 2) * s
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
png(OUT / "android/ic_launcher_foreground.svg", "android/play-store-512.png", 512, SURFACE2)

# 5. iOS: 1024 opaco, sangrado (o iOS aplica a máscara)
s_i = 560 / bw
ios = write("ios/AppIcon.svg", svg("0 0 1024 1024", f'<rect width="1024" height="1024" fill="{SURFACE2}"/>'
            + glyph(GLYPH, ACCENT, 512 - (bx + bw / 2) * s_i, 500 - (by + bh / 2) * s_i, s_i)))
png(ios, "ios/AppIcon-1024.png", 1024, SURFACE2)

# 6. Extensão do navegador (Chrome/Edge/Firefox): 128/48 com o bloco, 32/16 com o corte pequeno
for px in (128, 48):
    png(icon, f"extension/icon-{px}.png", px)
for px in (32, 16):
    png(icon_small, f"extension/icon-{px}.png", px)

# 7. Prévia para revisão
prev = Image.new("RGB", (1200, 520), (22, 23, 26))
def paste(p, xy, size):
    im = Image.open(p).convert("RGBA").resize((size, size), Image.LANCZOS); prev.paste(im, xy, im)
paste(png(icon, "_preview/icon.png", 256), (30, 30), 256)
paste(OUT / "ios/AppIcon-1024.png", (320, 30), 256)
paste(png(OUT / "android/ic_launcher_foreground.svg", "_preview/fg.png", 256), (610, 30), 256)
for i, px in enumerate((128, 48, 32, 16)):
    paste(OUT / f"extension/icon-{px}.png", (900 + sum((128, 48, 32, 16)[:i]) + i * 16, 100), px)
cairosvg.svg2png(url=str(OUT / "svg/klefki-horizontal-dark.svg"), write_to=str(OUT / "_preview/h.png"), output_height=160)
h = Image.open(OUT / "_preview/h.png").convert("RGBA"); prev.paste(h, (30, 330), h)
prev.save(OUT / "_preview/kit.png")
print("ok", OUT)
