"""Monta a imagem principal do README (navegador + celular) a partir das capturas.

Entradas em docs/screenshots/: browser-request.png (frame 7.1 do Doop, 2x) e app-request.png (Roborazzi).
Rode: uv run --with pillow python docs/screenshots/compose.py
"""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

HERE = Path(__file__).parent
GROUND, LINE = (15, 16, 17), (52, 56, 62)
W, H = 1760, 1000


def rounded(im, r):
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, *im.size), r, fill=255)
    out = Image.new("RGBA", im.size)
    out.paste(im.convert("RGBA"), mask=mask)
    return out


def shadow(canvas, box, r, blur=40, alpha=150):
    layer = Image.new("RGBA", canvas.size, (0, 0, 0, 0))
    ImageDraw.Draw(layer).rounded_rectangle(box, r, fill=(0, 0, 0, alpha))
    canvas.alpha_composite(layer.filter(ImageFilter.GaussianBlur(blur)))


def place(canvas, im, xy, r, border):
    x, y = xy
    shadow(canvas, (x, y + 16, x + im.width, y + im.height + 16), r)
    canvas.alpha_composite(rounded(im, r), (x, y))
    ImageDraw.Draw(canvas).rounded_rectangle((x, y, x + im.width - 1, y + im.height - 1), r, outline=border, width=2)


canvas = Image.new("RGBA", (W, H), GROUND + (255,))
browser = Image.open(HERE / "browser-request.png")
browser = browser.resize((1200, round(browser.height * 1200 / browser.width)), Image.LANCZOS)
place(canvas, browser, (50, (H - browser.height) // 2), 18, LINE)

phone = Image.open(HERE / "app-request.png")
phone = phone.resize((round(phone.width * 860 / phone.height), 860), Image.LANCZOS)
bezel = Image.new("RGBA", (phone.width + 24, phone.height + 24), (8, 8, 9, 255))
bezel.alpha_composite(rounded(phone, 40), (12, 12))
place(canvas, bezel, (W - bezel.width - 60, (H - bezel.height) // 2), 52, LINE)

canvas.convert("RGB").save(HERE / "hero.png", optimize=True)
print("ok", HERE / "hero.png")
