"""Gera amostras de todos os formatos para os testes e para as capturas do README.

Uso: python scripts/make_samples.py PASTA
Textos em domínio público (Machado de Assis); capas desenhadas aqui mesmo.
Precisa de Pillow e PyMuPDF. DOC, DOCX, RTF, ODT e XPS vêm do Word (scripts/make_office_samples.ps1).
"""
import base64, io, math, os, random, struct, subprocess, sys, tarfile, zipfile, zlib
from PIL import Image, ImageDraw, ImageFont, ImageFilter

OUT = os.path.abspath(sys.argv[1])
FONTS = "C:/Windows/Fonts/"

def font(name, size):
    return ImageFont.truetype(FONTS + name, size)

def path(*p):
    f = os.path.join(OUT, *p)
    os.makedirs(os.path.dirname(f), exist_ok=True)
    return f

def jpg(im, q=88):
    b = io.BytesIO()
    im.convert("RGB").save(b, "JPEG", quality=q)
    return b.getvalue()

def fit(d, text, fname, width, size):
    while size > 10 and d.textlength(text, font=font(fname, size)) > width:
        size -= 2
    return font(fname, size)

# ------------------------------------------------------------------ desenho

def gradient(w, h, top, bottom):
    im = Image.new("RGB", (1, h))
    for y in range(h):
        t = y / h
        im.putpixel((0, y), tuple(int(a + (b - a) * t) for a, b in zip(top, bottom)))
    return im.resize((w, h))

def dots(d, w, h, color, step=14, y0=0):
    for y in range(y0, h, step):
        r = 1 + 4.5 * (y - y0) / max(1, h - y0)
        for x in range((y // step % 2) * step // 2, w, step):
            d.ellipse((x - r, y - r, x + r, y + r), fill=color)

def skyline(d, w, base, rnd, color, win):
    x = 0
    while x < w:
        bw = rnd.randint(60, 130)
        bh = rnd.randint(150, 430)
        d.rectangle((x, base - bh, x + bw, base), fill=color)
        for wy in range(base - bh + 16, base - 10, 30):
            for wx in range(x + 10, x + bw - 12, 22):
                if rnd.random() < .45:
                    d.rectangle((wx, wy, wx + 9, wy + 14), fill=win)
        x += bw + rnd.randint(0, 8)

def hero(d, cx, cy, s, suit, cape):
    def p(*pts):
        return [(cx + x * s, cy + y * s) for x, y in pts]
    d.polygon(p((-1, -2), (-5, 5), (-2, 4), (0, 6), (2.4, 4), (5.4, 4.6), (1, -2)), fill=cape)
    d.polygon(p((-1.3, -2), (1.3, -2), (.9, 1.2), (-.9, 1.2)), fill=suit)
    d.line(p((-1.1, -1.6), (-3, .2), (-1.2, 1)), fill=suit, width=int(.7 * s), joint="curve")
    d.line(p((1.1, -1.6), (3, -4)), fill=suit, width=int(.7 * s))
    d.line(p((-.5, 1), (-1, 5)), fill=suit, width=int(.85 * s))
    d.line(p((.5, 1), (1.6, 2.8), (.6, 4.6)), fill=suit, width=int(.85 * s), joint="curve")
    d.ellipse([c for q in p((-.75, -3.7), (.75, -2.1)) for c in q], fill=(236, 190, 150))
    d.pieslice([c for q in p((-.8, -3.8), (.8, -2.1)) for c in q], 180, 360, fill=suit)
    d.polygon(p((0, -1.6), (.55, -.9), (0, -.1), (-.55, -.9)), fill=(250, 204, 70))

def comic_cover(title, number, colors, seed, kind="hero", year="2026"):
    w, h = 800, 1230
    rnd = random.Random(seed)
    im = gradient(w, h, colors[0], colors[1])
    d = ImageDraw.Draw(im)
    light = tuple(min(255, c + 28) for c in colors[1])
    dots(d, w, h, light, 18, 260)
    if kind == "hero":
        sx, sy = rnd.randint(200, 600), rnd.randint(420, 560)
        d.ellipse((sx - 230, sy - 230, sx + 230, sy + 230), fill=colors[2])
        skyline(d, w, h - 120, rnd, tuple(c // 3 for c in colors[0]), colors[2])
        hero(d, 400 + rnd.randint(-60, 60), 660 + rnd.randint(-50, 60), 58, colors[3], colors[4])
    elif kind == "sertao":
        d.ellipse((470, 330, 700, 560), fill=colors[2])
        d.polygon([(0, 900), (180, 780), (360, 880), (560, 720), (800, 880), (800, h), (0, h)], fill=tuple(c // 2 for c in colors[1]))
        for cx, cy, s in ((150, 1020, 1.2), (620, 980, 1.5), (420, 1080, .8)):
            g = (34, 70, 50)
            d.rounded_rectangle((cx - 20 * s, cy - 230 * s, cx + 20 * s, cy + 60), 20 * s, fill=g)
            d.line([(cx, cy - 60 * s), (cx - 70 * s, cy - 60 * s), (cx - 70 * s, cy - 150 * s)], fill=g, width=int(28 * s), joint="curve")
            d.line([(cx, cy - 20 * s), (cx + 66 * s, cy - 20 * s), (cx + 66 * s, cy - 110 * s)], fill=g, width=int(28 * s), joint="curve")
        d.ellipse((300, 640, 400, 690), fill=(60, 38, 24)); d.rectangle((325, 600, 375, 665), fill=(60, 38, 24))
    else:
        for i in range(60):
            a = i / 60 * math.tau
            d.line((400, 640, 400 + 1200 * math.cos(a), 640 + 1200 * math.sin(a)), fill=colors[2], width=rnd.randint(2, 12))
        d.ellipse((190, 420, 610, 860), fill=(250, 246, 240))
        d.polygon([(150, 660), (230, 330), (330, 480), (400, 280), (480, 470), (590, 330), (650, 660), (560, 560), (470, 600), (390, 540), (300, 610)], fill=(24, 24, 30))
        for ex in (310, 470):
            d.ellipse((ex - 34, 640, ex + 34, 740), fill=(24, 24, 30)); d.ellipse((ex - 14, 655, ex + 10, 690), fill="white")
        d.arc((350, 740, 450, 800), 20, 160, fill=(24, 24, 30), width=6)
    f = fit(d, title.upper(), "impact.ttf", w - 90, 150)
    tw = d.textlength(title.upper(), font=f)
    for o, c in ((7, (15, 18, 30)), (0, (255, 247, 225))):
        d.text(((w - tw) / 2 + o, 60 + o), title.upper(), font=f, fill=c, stroke_width=5, stroke_fill=(15, 18, 30))
    d.rectangle((36, h - 150, 190, h - 36), fill=(250, 247, 238), outline=(15, 18, 30), width=5)
    n = f"#{number}"
    nf = font("impact.ttf", 72)
    d.text((113 - d.textlength(n, font=nf) / 2, h - 142), n, font=nf, fill=(15, 18, 30))
    d.text((w - 210, h - 78), year, font=font("arialbd.ttf", 34), fill=(250, 247, 238))
    return im

def comic_page(i, colors, seed):
    w, h = 800, 1230
    rnd = random.Random(seed * 100 + i)
    im = Image.new("RGB", (w, h), (252, 250, 244))
    d = ImageDraw.Draw(im)
    rows = rnd.choice([(2, 1, 2), (1, 2, 1), (2, 2, 1), (1, 3)])
    y, rh = 36, (h - 72 - 16 * (len(rows) - 1)) // len(rows)
    speech = ["Nínive nunca dorme.", "Você ouviu isso?", "Depressa, pela muralha!", "A biblioteca guarda tudo.", "Ainda não acabou...", "Siga a luz!", "Quem está aí?"]
    for n in rows:
        x, cw = 36, (w - 72 - 14 * (n - 1)) // n
        for _ in range(n):
            panel = gradient(cw, rh, rnd.choice(colors[:3]), rnd.choice(colors[:3]))
            pd = ImageDraw.Draw(panel)
            dots(pd, cw, rh, tuple(min(255, c + 20) for c in colors[1]), 14, rh // 3)
            if rnd.random() < .5:
                skyline(pd, cw, rh, rnd, tuple(c // 3 for c in colors[0]), colors[2])
            hero(pd, cw * rnd.uniform(.35, .65), rh * .58, min(cw, rh) / 13, colors[3], colors[4])
            im.paste(panel, (x, y))
            d.rectangle((x, y, x + cw, y + rh), outline=(15, 18, 30), width=5)
            t = rnd.choice(speech)
            f = fit(d, t, "comicbd.ttf", cw - 70, 26)
            tw = d.textlength(t, font=f)
            d.rounded_rectangle((x + 16, y + 16, x + 46 + tw, y + 68), 22, fill="white", outline=(15, 18, 30), width=3)
            d.text((x + 31, y + 26), t, font=f, fill=(15, 18, 30))
            x += cw + 14
        y += rh + 16
    d.text((w / 2 - 8, h - 32), str(i), font=font("arial.ttf", 20), fill=(90, 90, 90))
    return im

def book_cover(title, author, bg, fg, seed):
    w, h = 800, 1200
    im = gradient(w, h, bg, tuple(int(c * .72) for c in bg))
    d = ImageDraw.Draw(im)
    rnd = random.Random(seed)
    for k in range(7):
        y = 700 + k * 44
        pts = [(x, y + 34 * math.sin(x / 90 + k * .8 + seed)) for x in range(0, w + 20, 20)]
        d.line(pts, fill=tuple(int(a + (b - a) * (.25 + k * .08)) for a, b in zip(bg, fg)), width=5)
    d.rectangle((44, 44, w - 44, h - 44), outline=fg, width=3)
    words, lines = title.split(), [""]
    f = font("georgiab.ttf", 84)
    for word in words:
        t = (lines[-1] + " " + word).strip()
        if d.textlength(t, font=f) > w - 180:
            lines.append(word)
        else:
            lines[-1] = t
    for i, l in enumerate(lines):
        d.text(((w - d.textlength(l, font=f)) / 2, 190 + i * 104), l, font=f, fill=fg)
    af = font("georgia.ttf", 40)
    d.text(((w - d.textlength(author, font=af)) / 2, h - 150), author, font=af, fill=fg)
    return im

# ------------------------------------------------------------------ textos

CASMURRO = [
    ("Do título", ["Uma noite destas, vindo da cidade para o Engenho Novo, encontrei no trem da Central um rapaz aqui do bairro, que eu conheço de vista e de chapéu. Cumprimentou-me, sentou-se ao pé de mim, falou da lua e dos ministros, e acabou recitando-me versos.",
        "A viagem era curta, e os versos pode ser que não fossem inteiramente maus. Sucedeu, porém, que, como eu estava cansado, fechei os olhos três ou quatro vezes; tanto bastou para que ele interrompesse a leitura e metesse os versos no bolso.",
        "— Continue, disse eu acordando.", "— Já acabei, murmurou ele.", "— São muito bonitos.",
        "Vi-lhe fazer um gesto para tirá-los outra vez do bolso, mas não passou do gesto; estava amuado. No dia seguinte entrou a dizer de mim nomes feios, e acabou alcunhando-me Dom Casmurro."]),
    ("Do livro", ["Agora que expliquei o título, passo a escrever o livro. Antes disso, porém, digamos os motivos que me põem a pena na mão.",
        "Vivo só, com um criado. A casa em que moro é própria; fi-la construir de propósito, levado de um desejo tão particular que me vexa imprimi-lo, mas vá lá.",
        "Um dia, há bastantes anos, lembrou-me reproduzir no Engenho Novo a casa em que me criei na antiga Rua de Mata-cavalos, dando-lhe o mesmo aspecto e economia daquela outra, que desapareceu."]),
    ("A denúncia", ["Ia a entrar na sala de visitas, quando ouvi proferir o meu nome e escondi-me atrás da porta. A casa era a da Rua de Mata-cavalos, o mês novembro, o ano é que é um tanto remoto, mas eu não hei de trocar as datas à minha vida só para agradar às pessoas que não amam histórias velhas; o ano era de 1857."]),
]
ALIENISTA = [
    ("De como Itaguaí ganhou uma casa de Orates", ["As crônicas da vila de Itaguaí dizem que em tempos remotos vivera ali um certo médico, o Dr. Simão Bacamarte, filho da nobreza da terra e o maior dos médicos do Brasil, de Portugal e das Espanhas.",
        "Estudara em Coimbra e Pádua. Aos trinta e quatro anos regressou ao Brasil, não podendo el-rei alcançar dele que ficasse em Coimbra, regendo a universidade, ou em Lisboa, expedindo os negócios da monarquia.",
        "— A ciência, disse ele a Sua Majestade, é o meu emprego único; Itaguaí é o meu universo."]),
    ("Torrente de loucos", ["Três dias depois, numa expansão íntima com o boticário Crispim Soares, desvendou o alienista o mistério do seu coração.",
        "— A caridade, Sr. Soares, entra decerto no meu procedimento, mas entra como tempero, como o sal das coisas."]),
]

def esc(s):
    return s.replace("&", "&amp;").replace("<", "&lt;")

def body(chapters, repeat=6):
    for i in range(repeat):
        for t, ps in chapters:
            yield (t if i == 0 else f"{t} ({i + 1})"), ps

# ------------------------------------------------------------------ contêineres

def make_zip(f, items, stored_first=False):
    with zipfile.ZipFile(f, "w", zipfile.ZIP_DEFLATED) as z:
        for i, (n, d) in enumerate(items):
            z.writestr(zipfile.ZipInfo(n) if stored_first and i == 0 else n, d)

def epub(f, title, author, chapters, cover, series=None, index=None):
    items = [("mimetype", "application/epub+zip"),
        ("META-INF/container.xml", '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')]
    chs = list(body(chapters))
    meta = f'<meta name="cover" content="cover-img"/>' + (f'<meta name="calibre:series" content="{series}"/><meta name="calibre:series_index" content="{index}"/>' if series else "")
    man = "".join(f'<item id="c{i}" href="c{i}.xhtml" media-type="application/xhtml+xml"/>' for i in range(len(chs)))
    spine = "".join(f'<itemref idref="c{i}"/>' for i in range(len(chs)))
    nav = "".join(f'<navPoint id="n{i}" playOrder="{i + 1}"><navLabel><text>{esc(t)}</text></navLabel><content src="c{i}.xhtml"/></navPoint>' for i, (t, _) in enumerate(chs))
    items.append(("OEBPS/content.opf", f'<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">x</dc:identifier><dc:title>{esc(title)}</dc:title><dc:creator>{esc(author)}</dc:creator>{meta}</metadata><manifest><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/><item id="cover-img" href="cover.jpg" media-type="image/jpeg"/>{man}</manifest><spine toc="ncx">{spine}</spine></package>'))
    items.append(("OEBPS/toc.ncx", f'<?xml version="1.0"?><ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1"><head/><docTitle><text>{esc(title)}</text></docTitle><navMap>{nav}</navMap></ncx>'))
    items.append(("OEBPS/cover.jpg", jpg(cover)))
    for i, (t, ps) in enumerate(chs):
        items.append((f"OEBPS/c{i}.xhtml", f'<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>{esc(t)}</title><style>h2{{text-align:center}}p{{text-indent:1.2em;margin:0}}</style></head><body><h2>{esc(t)}</h2>' + "".join(f"<p>{esc(p)}</p>" for p in ps) + "</body></html>"))
    make_zip(f, items, True)

def fixed_epub(f, title, pages):
    items = [("mimetype", "application/epub+zip"), ("META-INF/container.xml", '<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')]
    man = "".join(f'<item id="p{i}" href="p{i}.xhtml" media-type="application/xhtml+xml"/><item id="i{i}" href="img/{i}.jpg" media-type="image/jpeg"/>' for i in range(len(pages)))
    items.append(("content.opf", f'<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">y</dc:identifier><dc:title>{title}</dc:title><meta property="rendition:layout">pre-paginated</meta></metadata><manifest>{man}</manifest><spine>{"".join(f"<itemref idref=%sp{i}%s/>" % (chr(34), chr(34)) for i in range(len(pages)))}</spine></package>'))
    for i, p in enumerate(pages):
        items.append((f"p{i}.xhtml", f'<html xmlns="http://www.w3.org/1999/xhtml"><head><title>{i}</title></head><body><img src="img/{i}.jpg"/></body></html>'))
        items.append((f"img/{i}.jpg", jpg(p)))
    make_zip(f, items, True)

# ------------------------------------------------------------------ Kindle

def palmdoc_compress(b):
    out, i = bytearray(), 0
    while i < len(b):
        best = 0
        if i + 3 <= len(b):
            for l in range(10, 2, -1):
                j = b.rfind(b[i:i + l], max(0, i - 2047), i) if i + l <= len(b) else -1
                if j >= 0:
                    best, dist = l, i - j
                    break
        if best:
            v = 0x8000 | dist << 3 | best - 3
            out += struct.pack(">H", v)
            i += best
        elif b[i] == 32 and i + 1 < len(b) and 0x40 <= b[i + 1] < 0x80:
            out.append(b[i + 1] ^ 0x80)
            i += 2
        elif b[i] == 0 or 9 <= b[i] < 0x80:
            out.append(b[i])
            i += 1
        else:
            out += bytes([1, b[i]])
            i += 1
    return bytes(out)

def exth(pairs):
    b = b"".join(struct.pack(">II", t, 8 + len(v)) + v for t, v in pairs)
    pad = (4 - len(b) % 4) % 4
    return b"EXTH" + struct.pack(">II", 12 + len(b), len(pairs)) + b + b"\0" * pad

def palmdb(f, name, records):
    off = 78 + 8 * len(records) + 2
    head = name.encode("ascii", "replace")[:31].ljust(32, b"\0") + struct.pack(">HHIIIIII", 0, 0, 0, 0, 0, 0, 0, 0) + b"BOOKMOBI" + struct.pack(">IIH", 0, 0, len(records))
    for i, r in enumerate(records):
        head += struct.pack(">II", off, i)
        off += len(r)
    open(f, "wb").write(head + b"\0\0" + b"".join(records))

def mobi_header(text_len, n_text, title, version, comp, first_res, ex, extra=None):
    h = bytearray(16 + 264)
    struct.pack_into(">HHIHHHH", h, 0, comp, 0, text_len, n_text, 4096, 0, 0)
    h[16:20] = b"MOBI"
    struct.pack_into(">IIII", h, 20, 264, 2, 65001, 1)
    struct.pack_into(">I", h, 36, version)
    for o in range(40, 80, 4):
        struct.pack_into(">I", h, o, 0xFFFFFFFF)
    struct.pack_into(">I", h, 108, first_res)
    struct.pack_into(">I", h, 128, 0x40)
    for o in (192, 244, 248, 252):
        struct.pack_into(">I", h, o, 0xFFFFFFFF)
    for o, v in (extra or {}).items():
        struct.pack_into(">I", h, o, v)
    t = title.encode()
    struct.pack_into(">II", h, 84, len(h) + len(ex), len(t))
    return bytes(h) + ex + t + b"\0\0"

def chunks(b, n=4096):
    return [b[i:i + n] for i in range(0, len(b), n)]

def mobi6(f, title, author, chapters, cover, huff=False):
    parts, marks = "", []
    chs = list(body(chapters, 2))
    toc = "<p>Sumário</p>" + "".join(f'<p><a filepos=@{i:09d}@>{esc(t)}</a></p>' for i, (t, _) in enumerate(chs)) + "<mbp:pagebreak/>"
    data = ("<html><head><guide></guide></head><body><p align=\"center\"><img recindex=\"00001\"/></p><mbp:pagebreak/>" + toc).encode()
    pos = []
    for t, ps in chs:
        pos.append(len(data))
        data += (f'<h2 align="center">{esc(t)}</h2>' + "".join(f'<p width="18">{esc(p)}</p>' for p in ps) + "<mbp:pagebreak/>").encode()
    data += b"</body></html>"
    for i, p in enumerate(pos):
        data = data.replace(b"@%09d@" % i, b"00%09d" % p)
    if huff:
        # Dicionário de 256 entradas de 1 byte, com códigos de 8 bits: código = 255 - índice.
        d1 = b"".join(struct.pack(">I", (255 << 8) | 0x80 | 8) for _ in range(256))
        d2 = b"".join(struct.pack(">II", 0, 0) for _ in range(32))
        hr = b"HUFF" + struct.pack(">IIIII", 24, 24, 24 + len(d1), 0, 0) + d1 + d2
        offs, sl = b"", b""
        for i in range(256):
            offs += struct.pack(">H", 512 + len(sl))
            sl += struct.pack(">H", 0x8001) + bytes([i])
        cd = b"CDIC" + struct.pack(">III", 16, 256, 8) + offs + sl
        text = [bytes(255 - c for c in x) for x in chunks(data)]
        extra_recs, comp = [hr, cd], 17480
    else:
        text, extra_recs, comp = [palmdoc_compress(x) for x in chunks(data)], [], 2
    first = 1 + len(text) + len(extra_recs)
    ex = exth([(100, author.encode()), (503, title.encode()), (201, struct.pack(">I", 0))])
    extra = {112: 1 + len(text), 116: 2} if huff else {}
    palmdb(f, title, [mobi_header(len(data), len(text), title, 6, comp, first, ex, extra)] + text + extra_recs + [jpg(cover), b"\xe9\x8e\x0d\x0a"])

def varint(n):
    out = [n & 0x7F | 0x80]
    n >>= 7
    while n:
        out.insert(0, n & 0x7F)
        n >>= 7
    return bytes(out)

def indx(entries, tags, cncx=b""):
    """entries: [(nome, [[valores por tag]...])]; tags: [(tag, valores por entrada, máscara)]."""
    tagx_rows = b"".join(struct.pack("4B", t, n, m, 0) for t, n, m in tags) + b"\0\0\0\1"
    tagx = b"TAGX" + struct.pack(">II", 12 + len(tagx_rows), 1) + tagx_rows
    head = bytearray(192)
    head[0:4] = b"INDX"
    struct.pack_into(">I", head, 4, 192)
    struct.pack_into(">I", head, 24, 1)
    struct.pack_into(">I", head, 28, 65001)
    struct.pack_into(">I", head, 36, len(entries))
    struct.pack_into(">I", head, 52, 1 if cncx else 0)
    data, offs = b"", []
    for name, vals in entries:
        offs.append(192 + len(data))
        ctrl = sum(m for _, _, m in tags)
        data += bytes([len(name)]) + name + bytes([ctrl]) + b"".join(varint(v) for vs in vals for v in vs)
    rec = bytearray(192)
    rec[0:4] = b"INDX"
    struct.pack_into(">I", rec, 4, 192)
    struct.pack_into(">I", rec, 20, 192 + len(data))
    struct.pack_into(">I", rec, 24, len(entries))
    return [bytes(head) + tagx, bytes(rec) + data + b"IDXT" + b"".join(struct.pack(">H", o) for o in offs)] + ([cncx] if cncx else [])

def kf8(f, title, author, chapters, cover):
    chs = list(body(chapters, 2))
    text, skels, frags, n, labels, nav = b"", [], [], 0, b"", []
    for i, (t, ps) in enumerate(chs):
        link = ' <a href="kindle:pos:fid:0000:off:0000000000">Voltar ao início</a>' if i else ' <img src="kindle:embed:0001?mime=image/jpeg"/>'
        head = f'<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>x</title><link rel="stylesheet" type="text/css" href="kindle:flow:0001?mime=text/css"/></head><body aid="{i}">'.encode()
        tail = b"</body></html>"
        frag = (f'<h2 class="t">{esc(t)}</h2>' + "".join(f"<p>{esc(p)}</p>" for p in ps) + f"<p>{link}</p>").encode()
        start = len(text)
        skels.append((b"SKEL%010d" % i, [[1], [start, len(head) + len(tail)]]))
        frags.append((b"%010d" % (start + len(head)), [[0], [i], [n], [0, len(frag)]]))
        nav.append((b"%03d" % i, [[len(labels)], [0], [i, 0]]))
        lb = t.encode()
        labels += varint(len(lb)) + lb
        text += head + tail + frag
        n += 1
    css = b"h2.t{text-align:center;color:#203a70} p{text-indent:1.2em;margin:0}"
    raw = text + css
    recs = [palmdoc_compress(x) for x in chunks(raw)]
    pos = 1 + len(recs)
    img = [jpg(cover)]
    sk = indx(skels, [(1, 1, 1), (6, 2, 2)])
    fr = indx(frags, [(2, 1, 1), (3, 1, 2), (4, 1, 4), (6, 2, 8)])
    nc = indx(nav, [(3, 1, 1), (4, 1, 2), (6, 2, 4)], labels)
    fdst = b"FDST" + struct.pack(">II", 12, 2) + struct.pack(">IIII", 0, len(text), len(text), len(raw))
    extra = {252: pos, 248: pos + len(sk), 244: pos + len(sk) + len(fr), 192: pos + len(sk) + len(fr) + len(nc)}
    first = pos + len(sk) + len(fr) + len(nc) + 1
    ex = exth([(100, author.encode()), (503, title.encode()), (201, struct.pack(">I", 0))])
    palmdb(f, title, [mobi_header(len(raw), len(recs), title, 8, 2, first, ex, extra)] + recs + sk + fr + nc + [fdst] + img + [b"\xe9\x8e\x0d\x0a"])

# ------------------------------------------------------------------ KFX (Ion)

class Sym(str):
    pass

def ion(v, sid):
    def uint(n):
        b = b""
        while n:
            b = bytes([n & 255]) + b
            n >>= 8
        return b
    def vu(n):
        return varint(n)
    def tl(t, b):
        return bytes([t << 4 | (len(b) if len(b) < 14 else 14)]) + (vu(len(b)) if len(b) >= 14 else b"") + b
    if isinstance(v, bool):
        return bytes([0x11 if v else 0x10])
    if isinstance(v, int):
        return tl(2, uint(v))
    if isinstance(v, Sym):
        return tl(7, uint(sid(v)))
    if isinstance(v, str):
        return tl(8, v.encode())
    if isinstance(v, (list, tuple)):
        return tl(11, b"".join(ion(x, sid) for x in v))
    b = b"".join(vu(sid(k)) + ion(x, sid) for k, x in v.items())
    if len(b) == 1:
        raise ValueError
    return tl(13, b)

def kfx(f, title, author, chapters, cover):
    locals_, base = [], 10 + 900
    def sid(s):
        if s[0] == "$":
            return int(s[1:])
        if s not in locals_:
            locals_.append(s)
        return base + locals_.index(s)
    S, bvm = Sym, b"\xe0\x01\x00\xea"
    ents = []
    def add(i, t, v, raw=False):
        ents.append((sid(i), int(t[1:]), v if raw else bvm + ion(v, sid)))
    chs = list(body(chapters, 2))
    eid, secs, nav = 100, [], []
    add("capa", "$164", {"$165": S("capa_bin"), "$175": S("capa")})
    add("capa_bin", "$417", jpg(cover), True)
    add("negrito", "$157", {"$13": S("$361")})
    for i, (t, ps) in enumerate(chs):
        nodes = [{"$155": eid, "$159": S("$269"), "$790": 2, "$145": {"name": S(f"t{i}"), "$403": 0}}]
        if i == 0:
            nodes.insert(0, {"$155": 99, "$159": S("$271"), "$175": S("capa")})
        nav.append({"$241": {"$244": t}, "$246": {"$155": eid, "$143": 0}})
        eid += 1
        for k, _ in enumerate(ps):
            node = {"$155": eid, "$159": S("$269"), "$145": {"name": S(f"t{i}"), "$403": k + 1}}
            if k == 0:
                node["$142"] = [{"$143": 0, "$144": 9, "$157": S("negrito")}]
            nodes.append(node)
            eid += 1
        add(f"t{i}", "$145", {"name": S(f"t{i}"), "$146": [t] + ps})
        add(f"s{i}", "$259", {"$176": S(f"s{i}"), "$146": nodes})
        add(f"sec{i}", "$260", {"$174": S(f"sec{i}"), "$141": [{"$155": 5000 + i, "$176": S(f"s{i}"), "$159": S("$270")}]})
        secs.append(S(f"sec{i}"))
    add("$538", "$538", {"$169": [{"$178": S("$351"), "$170": secs}]})
    add("$389", "$389", [{"$178": S("$351"), "$392": [{"$235": S("$212"), "$247": nav}]}])
    add("$490", "$490", {"$491": [{"$495": "kindle_title_metadata", "$258": [{"$492": "title", "$307": title}, {"$492": "author", "$307": author}, {"$492": "cover_image", "$307": "capa"}]}]})
    blobs, index = b"", b""
    eh = bvm + ion({"$410": 0, "$411": 0}, sid)
    for i, t, d in ents:
        e = b"ENTY" + struct.pack("<HI", 1, 10 + len(eh)) + eh + d
        index += struct.pack("<IIQQ", i, t, len(blobs), len(e))
        blobs += e
    tab = {"$6": [{"$4": "YJ_symbols", "$5": 10, "$8": 900}], "$7": locals_}
    syms = bvm + bytes([0xEE]) + (lambda b: varint(len(b) + 2) + b"\x81\x83" + b)(ion(tab, sid))
    at = 18
    info = {"$409": "x", "$410": 0, "$411": 0, "$412": 4096, "$413": at, "$414": len(index), "$415": at + len(index), "$416": len(syms)}
    ib = bvm + ion(info, sid)
    header = at + len(index) + len(syms) + len(ib)
    open(f, "wb").write(b"CONT" + struct.pack("<HIII", 2, header, at + len(index) + len(syms), len(ib)) + index + syms + ib + blobs)

# ------------------------------------------------------------------ Apple

def pb(fields):
    def v(n):
        out = b""
        while True:
            b = n & 0x7F
            n >>= 7
            out += bytes([b | (0x80 if n else 0)])
            if not n:
                return out
    r = b""
    for k, x in fields:
        r += v(k << 3) + v(x) if isinstance(x, int) else v(k << 3 | 2) + v(len(x)) + x
    return r

def pages(f, title, chapters, cover):
    text, styles = "", []
    for t, ps in body(chapters, 2):
        styles.append((len(text), 11))
        text += t + "\n"
        styles.append((len(text), 13))
        text += "\n".join(ps) + "\n"
    table = pb([(1, pb([(1, at), (2, pb([(1, s)]))])) for at, s in styles])
    objs = [(10, 2001, pb([(1, 0), (3, text.encode()), (5, table)])), (11, 2022, pb([(1, pb([(3, pb([(1, 12)]))]))])),
        (12, 2022, pb([(1, pb([(1, b"Heading"), (2, b"x")]))])), (13, 2022, pb([(1, pb([(1, b"Body")]))]))]
    raw = b""
    for i, t, d in objs:
        info = pb([(1, i), (2, pb([(1, t), (3, len(d))]))])
        raw += pb([(0, len(info))])[1:] + info + d
    def snappy(b):
        out, n = b"", len(b)
        while True:
            c = n & 0x7F
            n >>= 7
            out += bytes([c | (0x80 if n else 0)])
            if not n:
                break
        for c in chunks(b, 60000):
            out += bytes([61 << 2]) + struct.pack("<H", len(c) - 1) + c
        return out
    iwa = b""
    for c in chunks(raw, 60000):
        s = snappy(c)
        iwa += b"\0" + struct.pack("<I", len(s))[:3] + s
    make_zip(f, [("Index/Document.iwa", iwa), ("preview.jpg", jpg(cover)), ("Metadata/Properties.plist", "")])

def iba(f, title, chapters, cover):
    x = '<?xml version="1.0"?><sl:document xmlns:sl="sl" xmlns:sf="sf" xmlns:sfa="sfa"><sf:paragraphstyle sfa:ID="s1" sf:name="Heading 1"/><sf:paragraphstyle sfa:ID="s2" sf:name="Body"/><sf:text-storage><sf:text-body>'
    for t, ps in body(chapters, 2):
        x += f'<sf:p sf:style="s1">{esc(t)}<sf:br/></sf:p>' + "".join(f'<sf:p sf:style="s2">{esc(p)}<sf:br/></sf:p>' for p in ps)
    make_zip(f, [("index.xml", x + "</sf:text-body></sf:text-storage></sl:document>"), ("QuickLook/Thumbnail.jpg", jpg(cover))])

# ------------------------------------------------------------------ PDF

def pdfs():
    import pymupdf as fitz
    d = fitz.open()
    d.set_metadata({"title": "Manual da Biblioteca", "author": "A&R Software"})
    toc = []
    for i, (t, ps) in enumerate(body(ALIENISTA + CASMURRO, 2)):
        p = d.new_page(width=595, height=842)
        p.draw_rect(fitz.Rect(0, 0, 595, 70), color=None, fill=(.12, .23, .44))
        p.insert_text((50, 46), t, fontsize=20, fontname="hebo", color=(1, 1, 1))
        p.insert_textbox(fitz.Rect(50, 100, 545, 760), "\n\n".join(ps), fontsize=12, fontname="tiro", lineheight=1.4)
        p.insert_text((290, 810), str(i + 1), fontsize=10)
        toc.append([1, t, i + 1])
    d.set_toc(toc)
    d[0].insert_link({"kind": fitz.LINK_GOTO, "from": fitz.Rect(50, 700, 200, 720), "page": 3, "to": fitz.Point(0, 0)})
    d[0].insert_text((50, 715), "Ir para a página 4", fontsize=12, color=(.1, .3, .8))
    d.save(path("Documentos", "Manual da Biblioteca.pdf"))
    d.save(path("Documentos", "Contrato com senha.pdf"), encryption=fitz.PDF_ENCRYPT_AES_256, user_pw="1234", owner_pw="1234")
    f = fitz.open()
    p = f.new_page(width=595, height=842)
    p.insert_text((50, 70), "Ficha de empréstimo", fontsize=22, fontname="hebo")
    for i, (l, k) in enumerate([("Nome do leitor", "nome"), ("Título da obra", "obra"), ("Observações", "obs")]):
        y = 130 + i * 70
        p.insert_text((50, y), l, fontsize=12)
        w = fitz.Widget()
        w.field_name, w.field_type, w.rect, w.text_fontsize = k, fitz.PDF_WIDGET_TYPE_TEXT, fitz.Rect(50, y + 8, 400, y + 34), 12
        w.border_color, w.border_width = (.4, .4, .4), 1
        p.add_widget(w)
    w = fitz.Widget()
    w.field_name, w.field_type, w.rect, w.field_value = "aceito", fitz.PDF_WIDGET_TYPE_CHECKBOX, fitz.Rect(50, 350, 66, 366), False
    w.border_color, w.border_width = (.4, .4, .4), 1
    p.add_widget(w)
    p.insert_text((74, 363), "Li e aceito as regras da biblioteca", fontsize=12)
    w = fitz.Widget()
    w.field_name, w.field_type, w.rect, w.choice_values, w.field_value = "prazo", fitz.PDF_WIDGET_TYPE_COMBOBOX, fitz.Rect(50, 400, 200, 424), ["7 dias", "14 dias", "30 dias"], "7 dias"
    p.add_widget(w)
    f.save(path("Documentos", "Ficha de empréstimo (formulário).pdf"))
    return d

# ------------------------------------------------------------------ montagem

ZENITE = ((24, 44, 96), (224, 120, 70), (250, 205, 110), (28, 58, 150), (196, 40, 48))
SERTAO = ((244, 170, 80), (190, 80, 50), (255, 226, 140), (120, 50, 30), (40, 60, 90))
KUMO = ((210, 54, 60), (236, 120, 110), (250, 214, 200), (30, 30, 40), (90, 90, 110))
GUARDIA = ((20, 80, 80), (90, 180, 150), (240, 236, 190), (90, 30, 90), (230, 160, 40))

def comic_files(title, n, colors, seed, kind="hero", count=8):
    ps = [comic_cover(title, n, colors, seed, kind)] + [comic_page(i, colors, seed) for i in range(1, count)]
    # "pagina10" depois de "pagina2": testa a ordem natural.
    return [(f"pagina{i}.jpg", jpg(p)) for i, p in enumerate(ps)]

def main():
    for n in range(1, 7):
        make_zip(path("HQs", "Capitão Zênite", f"Capitão Zênite #{n:02d} (2026).cbz"), comic_files("Capitão Zênite", n, (ZENITE, GUARDIA)[n % 2] if n > 3 else ZENITE, n, count=12))
    for n in range(1, 4):
        make_zip(path("HQs", f"Lendas do Sertão - Edição {n}.cbz"), comic_files("Lendas do Sertão", n, SERTAO, 20 + n, "sertao"))
    info = '<?xml version="1.0"?><ComicInfo><Series>Kumo</Series><Number>{0}</Number><Title>A teia, parte {0}</Title><Writer>R. Noronha</Writer><Year>2025</Year><Manga>YesAndRightToLeft</Manga></ComicInfo>'
    for n in range(1, 3):
        files = comic_files("Kumo", n, KUMO, 40 + n, "manga") + [("ComicInfo.xml", info.format(n).encode())]
        if n == 1:
            t = tarfile.open(path("HQs", "kumo_v01.cbt"), "w")
            for a, b in files:
                ti = tarfile.TarInfo(a)
                ti.size = len(b)
                t.addfile(ti, io.BytesIO(b))
            t.close()
        else:
            tmp = path("tmp7z", "x")
            tmp = os.path.dirname(tmp)
            for a, b in files:
                open(os.path.join(tmp, a), "wb").write(b)
            out = path("HQs", "kumo_v02.cb7")
            if os.path.exists(out):
                os.remove(out)
            subprocess.run(["C:/Program Files/7-Zip/7z.exe", "a", "-t7z", out, "."], cwd=tmp, check=True, stdout=subprocess.DEVNULL)
            for a, _ in files:
                os.remove(os.path.join(tmp, a))
            os.rmdir(tmp)
    # Extensão trocada: um ZIP chamado .cbr, caso muito comum.
    make_zip(path("HQs", "A Guardiã das Marés.cbr"), comic_files("A Guardiã das Marés", 1, GUARDIA, 60))
    fixed_epub(path("Livros", "O Farol (layout fixo).epub"), "O Farol", [book_cover("O Farol", "Antônio Rafael", (20, 70, 90), (240, 220, 170), 9)] + [comic_page(i, GUARDIA, 77) for i in range(1, 5)])

    m = "Machado de Assis"
    epub(path("Livros", "Dom Casmurro.epub"), "Dom Casmurro", m, CASMURRO, book_cover("Dom Casmurro", m, (30, 58, 112), (238, 214, 160), 1))
    epub(path("Livros", "O Alienista.epub"), "O Alienista", m, ALIENISTA, book_cover("O Alienista", m, (112, 44, 40), (245, 226, 190), 2))
    mobi6(path("Livros", "Helena.mobi"), "Helena", m, CASMURRO, book_cover("Helena", m, (64, 84, 60), (240, 232, 200), 3))
    mobi6(path("Livros", "Iaiá Garcia.azw"), "Iaiá Garcia", m, ALIENISTA, book_cover("Iaiá Garcia", m, (96, 72, 110), (240, 228, 214), 4), huff=True)
    kf8(path("Livros", "Quincas Borba.azw3"), "Quincas Borba", m, CASMURRO, book_cover("Quincas Borba", m, (186, 120, 40), (32, 30, 40), 5))
    kfx(path("Livros", "Esaú e Jacó.kfx"), "Esaú e Jacó", m, ALIENISTA, book_cover("Esaú e Jacó", m, (40, 100, 110), (246, 236, 210), 6))
    cov = book_cover("Memorial de Aires", m, (70, 70, 78), (236, 220, 180), 7)
    fb = f'<?xml version="1.0" encoding="utf-8"?><FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0" xmlns:l="http://www.w3.org/1999/xlink"><description><title-info><author><first-name>Machado</first-name><last-name>de Assis</last-name></author><book-title>Memorial de Aires</book-title><coverpage><image l:href="#capa.jpg"/></coverpage></title-info></description><body>'
    for t, ps in body(CASMURRO, 2):
        fb += f"<section><title><p>{esc(t)}</p></title>" + "".join(f"<p>{esc(p)}</p>" for p in ps) + "</section>"
    fb += f'</body><binary id="capa.jpg" content-type="image/jpeg">{base64.b64encode(jpg(cov)).decode()}</binary></FictionBook>'
    open(path("Livros", "Memorial de Aires.fb2"), "w", encoding="utf-8").write(fb)
    make_zip(path("Livros", "Memorial de Aires (compactado).fb2.zip"), [("livro.fb2", fb)])
    iba(path("Livros", "Contos Fluminenses.iba"), "Contos Fluminenses", ALIENISTA, book_cover("Contos Fluminenses", m, (150, 60, 80), (250, 236, 220), 8))
    pages(path("Documentos", "Relatório anual.pages"), "Relatório anual", ALIENISTA, book_cover("Relatório anual", "A&R Software", (236, 238, 242), (40, 60, 100), 10))

    txt = "\r\n\r\n".join("CAPÍTULO " + str(i + 1) + "\r\n\r\n" + "\r\n".join(ps) for i, (t, ps) in enumerate(body(CASMURRO, 3)))
    open(path("Textos", "Dom Casmurro (texto).txt"), "wb").write(txt.encode("cp1252"))
    open(path("Textos", "Notas de leitura.md"), "w", encoding="utf-8").write(
        "# Notas de leitura\n\nLista do **clube do livro**, com *três* obras de Machado de Assis.\n\n## Para dezembro\n\n- [Dom Casmurro](https://pt.wikipedia.org/wiki/Dom_Casmurro)\n- O Alienista\n- Quincas Borba\n\n"
        "> Ao vencedor, as batatas.\n\n| Obra | Ano |\n|---|---|\n| O Alienista | 1882 |\n| Dom Casmurro | 1899 |\n\n```\npáginas = 256\n```\n")
    open(path("Textos", "servidor.log"), "w", encoding="utf-8").write("".join(f"2026-12-{1 + i // 60:02d} 10:{i % 60:02d}:07 INFO  [biblioteca] varredura {i} concluída em {i * 7 % 93} ms\n" for i in range(400)))
    nfo = ["╔" + "═" * 58 + "╗", "║" + "N I N I V E".center(58) + "║", "╠" + "═" * 58 + "╣", "║" + " ░▒▓█ acervo digital █▓▒░".ljust(58) + "║", "║" + " Formato: CBZ    Páginas: 12".ljust(58) + "║", "╚" + "═" * 58 + "╝"]
    open(path("Textos", "leia-me.nfo"), "wb").write("\r\n".join(nfo).encode("cp437"))
    d = pdfs()
    print("amostras em", OUT)

main()
