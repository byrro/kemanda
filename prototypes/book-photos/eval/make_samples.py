"""Renders a few fake page photos with known text, to check the harness before the real photos arrive.

    python3 eval/make_samples.py OUT_DIR

Writes OUT_DIR/<name>.jpg and OUT_DIR/<name>.txt (the main text in reading order, no headers or
page numbers, footnotes last). The text is made up for this test.
"""
import math
import random
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter, ImageFont

SERIF = "/usr/share/fonts/truetype/dejavu/DejaVuSerif.ttf"
SERIF_BOLD = "/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf"

PT = [
    "Naquela manhã de março, a casa da rua do Ouvidor acordou mais cedo que de costume. "
    "A tia Benedita, que nunca perdia a missa das sete, já estava à janela, com o xale "
    "sobre os ombros e os olhos postos no fim da rua, onde a carroça do leiteiro costumava aparecer.",
    "Não era o leite que ela esperava. Esperava uma carta, e as cartas, naquele tempo, chegavam "
    "devagar, como chegam as notícias que ninguém quer ouvir. Eu tinha quinze anos e não sabia "
    "nada disso; sabia apenas que a casa estava diferente, que as vozes baixavam quando eu entrava "
    "na sala, e que o meu pai fumava mais do que o médico permitia.",
    "Foi assim que comecei a reparar nas coisas pequenas: a xícara esquecida sobre a mesa, o relógio "
    "que ninguém dava corda, a porta do escritório sempre fechada. Hoje, quando penso naquela semana, "
    "parece-me que a vida inteira cabia dentro dela, e que tudo o que veio depois foi apenas consequência.",
]
EN = [
    "The lighthouse keeper had kept a journal for thirty-one years, and in all that time he had never "
    "missed a day. Most entries were short: the weather, the ships that passed, the state of the lamp. "
    "A few were longer, and those were the ones his granddaughter read first when the box arrived.",
    "She found the entry for the winter of the great storm halfway down the third notebook. The ink "
    "had faded to brown, but the handwriting was steady, as if he had written it in calm weather "
    "long after the fact. He described the waves breaking over the gallery, the glass cracking in the "
    "lantern room, and the small boat that came in at dawn with four men and a dog.",
    "Nobody in the family had ever mentioned the boat. She read the page twice, then a third time, "
    "and then she went to look for the photograph that had always hung in the hallway, the one "
    "nobody could explain.",
]
FOOT_PT = "1. A rua do Ouvidor era, então, a mais elegante da cidade."
FOOT_EN = "* The journals are now kept at the county archive."


def wrap(draw, text, font, width):
    words, lines, cur = text.split(), [], ""
    for w in words:
        t = (cur + " " + w).strip()
        if draw.textlength(t, font=font) <= width:
            cur = t
        else:
            lines.append(cur)
            cur = w
    if cur:
        lines.append(cur)
    return lines


def render(paras, header, number, footnote=None, title=None, columns=1, W=1600, H=2400):
    """Returns (page image, truth text)."""
    img = Image.new("RGB", (W, H), (246, 242, 232))
    d = ImageDraw.Draw(img)
    body = ImageFont.truetype(SERIF, 34)
    small = ImageFont.truetype(SERIF, 26)
    m, gap = 150, 60
    d.text((W / 2, 90), header, font=small, fill=(60, 60, 60), anchor="mm")
    d.text((W / 2, H - 90), str(number), font=small, fill=(60, 60, 60), anchor="mm")
    y = 200
    truth = []
    if title:
        d.text((W / 2, y + 30), title, font=ImageFont.truetype(SERIF_BOLD, 48), fill=(20, 20, 20), anchor="mm")
        truth.append(title)
        y += 130
    colw = (W - 2 * m - (columns - 1) * gap) / columns
    lines = []
    for p in paras:
        ls = wrap(d, p, body, colw)
        lines += [("  " if i == 0 else "") + l for i, l in enumerate(ls)] + [None]
        truth.append(p)
    per_col = math.ceil(len(lines) / columns)
    for c in range(columns):
        yy = y
        for l in lines[c * per_col:(c + 1) * per_col]:
            if l is not None:
                d.text((m + c * (colw + gap), yy), l, font=body, fill=(25, 25, 25))
            yy += 50 if l is not None else 20
    if footnote:
        fy = H - 260
        d.line((m, fy, m + 300, fy), fill=(80, 80, 80), width=2)
        d.text((m, fy + 20), footnote, font=small, fill=(40, 40, 40))
        truth.append(footnote)
    return img, "\n\n".join(truth) + "\n"


def photo(page, dark=1.0, curve=0.0, tilt=0.02, blur=1.0, seed=0):
    """Puts the page on a table, adds curl near the left edge, perspective, shade, blur and noise."""
    rnd = random.Random(seed)
    W, H = page.size
    if curve:
        out = Image.new("RGB", (W, H + 120), (246, 242, 232))
        for x in range(0, W, 4):
            t = max(0.0, 1 - x / (W * 0.35))  # curl toward the spine on the left
            dy = int(curve * t * t * 100)
            strip = page.crop((x, 0, x + 4, H))
            out.paste(strip, (x, 60 - dy + int(curve * 40 * t)))
        page = out.resize((W, H))
    bg = Image.new("RGB", (4000, 3000), (70, 55, 40))
    pw, ph = 1900, int(1900 * H / W)
    page = page.resize((pw, ph), Image.LANCZOS)
    if pw > ph:
        pass
    # Portrait photo: rotate canvas so the page fits 3000x4000.
    bg = Image.new("RGB", (3000, 4000), (70, 55, 40))
    scale = 3400 / ph
    page = page.resize((int(pw * scale), int(ph * scale)), Image.LANCZOS)
    ox, oy = (3000 - page.width) // 2, (4000 - page.height) // 2
    bg.paste(page, (ox, oy))
    # Mild perspective.
    k = tilt * 3000
    coeffs = find_coeffs(
        [(0, 0), (3000, 0), (3000, 4000), (0, 4000)],
        [(k * rnd.random(), k * rnd.random()), (3000 - k * rnd.random(), k * rnd.random()),
         (3000 - k * rnd.random(), 4000 - k * rnd.random()), (k * rnd.random(), 4000 - k * rnd.random())])
    img = bg.transform((3000, 4000), Image.PERSPECTIVE, coeffs, Image.BICUBIC)
    # Uneven light: darker toward one corner.
    shade = Image.linear_gradient("L").resize((3000, 4000)).rotate(30, expand=False)
    shade = shade.point(lambda v: int(255 * dark * (0.75 + 0.25 * (1 - v / 255))))
    img = Image.composite(img, Image.new("RGB", img.size, (0, 0, 0)), shade)
    img = img.filter(ImageFilter.GaussianBlur(blur))
    noise = Image.effect_noise((3000, 4000), 12).convert("RGB")
    img = Image.blend(img, noise, 0.06)
    return img


def find_coeffs(dst, src):
    """Perspective coefficients mapping output points dst to input points src."""
    import numpy as np
    A = []
    for (x, y), (u, v) in zip(dst, src):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y])
        A.append([0, 0, 0, x, y, 1, -v * x, -v * y])
    b = [c for p in src for c in p]
    return list(np.linalg.solve(np.array(A, dtype=float), np.array(b, dtype=float)))


def main(out):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    samples = {
        "pt-s1-plain": (render(PT, "MEMÓRIAS DE UMA CASA", 37, title="CAPÍTULO III"), dict(dark=1.0)),
        "pt-s2-dim-curve": (render(PT, "MEMÓRIAS DE UMA CASA", 38, footnote=FOOT_PT), dict(dark=0.45, curve=1.0, blur=1.6, seed=1)),
        "en-s3-footnote": (render(EN, "THE KEEPER'S JOURNAL", 112, footnote=FOOT_EN), dict(dark=0.8, seed=2)),
        "en-s4-columns": (render(EN + EN[:1], "THE KEEPER'S JOURNAL", 113, columns=2), dict(dark=0.9, seed=3)),
    }
    for name, ((page, truth), kw) in samples.items():
        photo(page, **kw).save(out / f"{name}.jpg", quality=90)
        (out / f"{name}.txt").write_text(truth, encoding="utf-8")
        print(name)


if __name__ == "__main__":
    main(sys.argv[1])
