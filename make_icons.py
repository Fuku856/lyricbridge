"""Генерация иконок для двух сборок LyricBridge."""
from PIL import Image, ImageDraw, ImageFont
import os

OUT = os.path.dirname(os.path.abspath(__file__))
S = 512
FONT = r"C:\Windows\Fonts\arialbd.ttf"


def rounded(bg_color):
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, S - 1, S - 1], radius=110, fill=bg_color)
    return img, d


def diamond(d, cx, cy, r, fill):
    d.polygon([(cx, cy - r), (cx + r, cy), (cx, cy + r), (cx - r, cy)], fill=fill)


def badge(img, text, color):
    d = ImageDraw.Draw(img)
    bx, by, br = 395, 395, 78
    d.ellipse([bx - br, by - br, bx + br, by + br], fill=color)
    try:
        f = ImageFont.truetype(FONT, 62)
    except Exception:
        f = ImageFont.load_default()
    bb = d.textbbox((0, 0), text, font=f)
    w, h = bb[2] - bb[0], bb[3] - bb[1]
    d.text((bx - w / 2 - bb[0], by - h / 2 - bb[1]), text, font=f, fill="white")


# --- 1. Tidal edition: три ромба, как в логотипе -------------------------
img, d = rounded((8, 8, 10, 255))
diamond(d, 256 - 105, 320, 78, (255, 255, 255, 255))
diamond(d, 256 + 105, 320, 78, (255, 255, 255, 255))
diamond(d, 256, 200, 96, (120, 230, 255, 255))
badge(img, "LB", (229, 57, 53, 255))
img.save(os.path.join(OUT, "ic_tidal.png"))

# --- 2. Universal: нота + три точки, бирюзовый градиент -----------------
img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
grad = Image.new("RGB", (1, S))
for y in range(S):
    t = y / (S - 1)
    grad.putpixel((0, y), (int(18 + 40 * t), int(26 + 60 * t), int(64 + 110 * t)))
grad = grad.resize((S, S))
mask = Image.new("L", (S, S), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=110, fill=255)
img.paste(grad, (0, 0), mask)
d = ImageDraw.Draw(img)

# нота: два кружка + ножки + перекладина
d.ellipse([120, 300, 210, 370], fill="white")
d.ellipse([250, 270, 340, 340], fill="white")
d.rectangle([196, 175, 214, 340], fill="white")
d.rectangle([326, 145, 344, 312], fill="white")
d.polygon([(196, 175), (344, 145), (344, 185), (196, 215)], fill="white")

# три точки "много плееров"
for i, c in enumerate([(0, 200, 255, 255), (120, 230, 255, 255), (255, 255, 255, 255)]):
    d.ellipse([150 + i * 70, 400, 190 + i * 70, 440], fill=c)
badge(img, "LB", (0, 150, 136, 255))
img.save(os.path.join(OUT, "ic_all.png"))

print("icons written:", os.listdir(OUT))
