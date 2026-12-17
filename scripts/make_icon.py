"""Desenha o ícone do Nínive: muralha em degraus (zigurate) sobre um livro aberto, em lápis-lazúli.
Uso: python scripts/make_icon.py   (gera art/, recurso do desktop e mipmaps do Android)"""
import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
BLUE = (31, 78, 158)
BLUE_DARK = (20, 49, 95)
STONE = (244, 238, 223)
GOLD = (224, 174, 78)
GOLD_DARK = (201, 143, 43)


def bezier(p0, p1, p2, p3, n=40):
    out = []
    for i in range(n + 1):
        t = i / n
        x = (1 - t) ** 3 * p0[0] + 3 * (1 - t) ** 2 * t * p1[0] + 3 * (1 - t) * t * t * p2[0] + t ** 3 * p3[0]
        y = (1 - t) ** 3 * p0[1] + 3 * (1 - t) ** 2 * t * p1[1] + 3 * (1 - t) * t * t * p2[1] + t ** 3 * p3[1]
        out.append((x, y))
    return out


def mark(d, s, ox=0, oy=0, scale=1.0):
    """Desenho em uma grade de 100 unidades."""
    u = s / 100 * scale
    c = s / 2
    def P(x, y):
        return (ox + c + (x - 50) * u, oy + c + (y - 50) * u)
    def rect(x, y, w, h, col):
        d.rectangle([P(x, y), P(x + w, y + h)], fill=col)
    rect(40, 18, 20, 13, STONE)
    rect(31, 31, 38, 13, STONE)
    rect(22, 44, 56, 13, STONE)
    rect(46, 44, 8, 13, BLUE)  # porta
    left = bezier((50, 70), (40, 61), (26, 61), (14, 65)) + [(14, 80)] + bezier((14, 80), (26, 76), (40, 76), (50, 85))
    right = bezier((50, 70), (60, 61), (74, 61), (86, 65)) + [(86, 80)] + bezier((86, 80), (74, 76), (60, 76), (50, 85))
    d.polygon([P(*p) for p in left], fill=GOLD)
    d.polygon([P(*p) for p in right], fill=GOLD_DARK)


def tile(size, radius=0.22, pad=0.0):
    big = size * 4
    im = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    p = big * pad
    # Fundo com leve degradê vertical.
    grad = Image.new("RGBA", (big, big))
    gd = ImageDraw.Draw(grad)
    for y in range(big):
        t = y / big
        gd.line([(0, y), (big, y)], fill=tuple(int(BLUE[i] * (1 - t) + BLUE_DARK[i] * t * 0.9 + BLUE[i] * t * 0.1) for i in range(3)) + (255,))
    maskim = Image.new("L", (big, big), 0)
    ImageDraw.Draw(maskim).rounded_rectangle([p, p, big - p, big - p], radius=(big - 2 * p) * radius, fill=255)
    im.paste(grad, (0, 0), maskim)
    mark(ImageDraw.Draw(im), big, scale=0.92 * (1 - 2 * pad))
    return im.resize((size, size), Image.LANCZOS)


def foreground(size):
    big = size * 4
    im = Image.new("RGBA", (big, big), (0, 0, 0, 0))
    mark(ImageDraw.Draw(im), big, scale=0.56)  # zona segura do ícone adaptável
    return im.resize((size, size), Image.LANCZOS)


def main():
    art = os.path.join(ROOT, "art")
    os.makedirs(art, exist_ok=True)
    master = tile(1024)
    master.save(os.path.join(art, "ninive.png"))
    tile(256).save(os.path.join(ROOT, "desktop", "src", "main", "resources", "ninive.png"))
    sizes = [16, 20, 24, 32, 40, 48, 64, 128, 256]
    imgs = [tile(s) for s in sizes]
    imgs[-1].save(os.path.join(art, "ninive.ico"), sizes=[(s, s) for s in sizes], append_images=imgs[:-1])
    res = os.path.join(ROOT, "android", "src", "main", "res")
    for name, s in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
        d = os.path.join(res, "mipmap-" + name)
        os.makedirs(d, exist_ok=True)
        tile(s, pad=0.04).save(os.path.join(d, "ic_launcher.png"))
        tile(s, radius=0.5, pad=0.04).save(os.path.join(d, "ic_launcher_round.png"))
        fs = s * 108 // 48
        foreground(fs).save(os.path.join(d, "ic_launcher_foreground.png"))
        bg = Image.new("RGBA", (fs, fs), BLUE + (255,))
        bg.save(os.path.join(d, "ic_launcher_background.png"))
    print("ícones gerados")


if __name__ == "__main__":
    main()
