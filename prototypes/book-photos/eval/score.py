"""Scores reader output against the real text.

    python -I eval/score.py TRUTH_DIR RUN_DIR [--csv pages.csv]

TRUTH_DIR has <page>.txt: the main text in reading order, without running headers or page numbers,
footnotes last. RUN_DIR is a pulled run: <engine>/<page>.json, as written by the app.

Each output is scored twice:
- raw: the text as the reader returned it.
- clean: the same post-processing for every reader that returns line boxes: drop the running header
  and page number, put lines in column order (XY-cut), join words hyphenated across lines.

Metrics (lower is better unless noted):
- CER: character edit distance / characters in the real text.
- WER: word edit distance / words in the real text. Penalizes wrong order too.
- BoW: share of real words found anywhere, ignoring order (higher is better). WER far above
  1 - BoW means the words are right but the order is wrong.
"""
import argparse
import json
import re
import statistics
import unicodedata
from collections import Counter
from pathlib import Path

from rapidfuzz.distance import Levenshtein

NUM = re.compile(r"^\W*(\d{1,4}|[ivxlcdm]{1,7})\W*$", re.I)


def norm(s):
    s = unicodedata.normalize("NFC", s)
    s = s.replace("\u00ad", "")
    s = re.sub(r"[‘’‚′`´]", "'", s)
    s = re.sub(r"[“”„″«»]", '"', s)
    s = re.sub(r"[‐‑‒–—―]", "-", s)
    s = re.sub(r"(\w)-\s*\n\s*(\w)", r"\1\2", s)  # hyphen at line end
    s = s.replace("…", "...").replace("ﬁ", "fi").replace("ﬂ", "fl")
    return re.sub(r"\s+", " ", s).strip()


def words(s):
    return re.findall(r"\w+", s.lower())


# ---- post-processing on line boxes ----

def drop_furniture(lines):
    """Drops a running header or page number at the top and a page number at the bottom."""
    if len(lines) < 3:
        return lines
    by_y = sorted(lines, key=lambda l: l["b"][1])
    hs = sorted(l["b"][3] - l["b"][1] for l in lines)
    lh = hs[len(hs) // 2]
    drop = set()
    for top, edge in ((True, by_y[:3]), (False, by_y[::-1][:2])):
        # Top: a lone number, or a short line set well apart from the text (running header).
        # Bottom: a lone number. At most two lines per edge.
        for i, l in enumerate(edge[:2]):
            gap = abs(edge[i + 1]["b"][1] - l["b"][1]) if i + 1 < len(edge) else 0
            short = len(l["t"].split()) <= 8
            if NUM.match(l["t"]) or (top and i == 0 and short and gap > 1.8 * lh):
                drop.add(id(l))
            else:
                break
    return [l for l in lines if id(l) not in drop]


def xycut(lines):
    """Recursive XY-cut on line boxes: split at the widest empty band, horizontal or vertical."""
    if len(lines) <= 1:
        return lines
    hs = sorted(l["b"][3] - l["b"][1] for l in lines)
    lh = max(1, hs[len(hs) // 2])

    def gaps(axis):
        lo, hi = (0, 2) if axis == "x" else (1, 3)
        iv = sorted((l["b"][lo], l["b"][hi]) for l in lines)
        best, end = None, iv[0][1]
        for a, b in iv[1:]:
            if a > end and (best is None or a - end > best[0]):
                best = (a - end, (a + end) / 2)
            end = max(end, b)
        return best

    gx, gy = gaps("x"), gaps("y")
    # Columns need a clear gutter; rows split at any gap.
    cand = []
    if gx and gx[0] > 1.0 * lh:
        cand.append((gx[0], "x", gx[1]))
    if gy and gy[0] > 0:
        cand.append((gy[0], "y", gy[1]))
    if not cand:
        return sorted(lines, key=lambda l: (l["b"][1], l["b"][0]))
    _, axis, at = max(cand)
    lo = 0 if axis == "x" else 1
    first = [l for l in lines if (l["b"][lo] + l["b"][lo + 2]) / 2 < at]
    second = [l for l in lines if (l["b"][lo] + l["b"][lo + 2]) / 2 >= at]
    if not first or not second:
        return sorted(lines, key=lambda l: (l["b"][1], l["b"][0]))
    return xycut(first) + xycut(second)


def clean(d):
    lines = [l for l in d.get("lines", []) if l["t"].strip()]
    if not lines:  # text-only readers (Gemini Nano): drop lone page numbers
        return "\n".join(l for l in d["text"].splitlines() if not NUM.match(l))
    return "\n".join(l["t"] for l in xycut(drop_furniture(lines)))


def score(truth, hyp):
    t, h = norm(truth), norm(hyp)
    tw, hw = words(truth), words(hyp)
    common = sum((Counter(tw) & Counter(hw)).values())
    return {
        "cer": Levenshtein.distance(t, h) / max(1, len(t)),
        "wer": Levenshtein.distance(tw, hw) / max(1, len(tw)),
        "bow": common / max(1, len(tw)),
    }


def page_conf(d):
    """The reader's own confidence for the page: line confidences weighted by length, or -1."""
    ls = [l for l in d.get("lines", []) if l.get("c", -1) >= 0 and l["t"].strip()]
    n = sum(len(l["t"]) for l in ls)
    return sum(l["c"] * len(l["t"]) for l in ls) / n if n else -1.0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("truth")
    ap.add_argument("run")
    ap.add_argument("--csv")
    a = ap.parse_args()
    # <page>.partial.txt: the transcription covers only part of the page; only BoW (words found) counts.
    truth, partial = {}, set()
    for p in Path(a.truth).glob("*.txt"):
        stem = p.name[:-4]
        if stem.endswith(".partial"):
            stem = stem[:-8]
            partial.add(stem)
        truth[stem] = p.read_text(encoding="utf-8")
    rows = []
    for edir in sorted(p for p in Path(a.run).iterdir() if p.is_dir()):
        for f in sorted(edir.glob("*.json")):
            if f.stem not in truth:
                continue
            d = json.loads(f.read_text(encoding="utf-8"))
            raw, cl = score(truth[f.stem], d["text"]), score(truth[f.stem], clean(d))
            if f.stem in partial:
                raw = {k: (v if k == "bow" else None) for k, v in raw.items()}
                cl = {k: (v if k == "bow" else None) for k, v in cl.items()}
            rows.append({"engine": edir.name, "page": f.stem, "ms": d["ms"], "conf": page_conf(d),
                         **{f"raw_{k}": v for k, v in raw.items()}, **{k: v for k, v in cl.items()}})
    if a.csv:
        with open(a.csv, "w") as out:
            keys = list(rows[0])
            out.write(",".join(keys) + "\n")
            for r in rows:
                out.write(",".join(f"{r[k]:.4f}" if isinstance(r[k], float) else str(r[k]) for k in keys) + "\n")
    engines = list(dict.fromkeys(r["engine"] for r in rows))
    print("| Reader | Pages | CER raw | CER | WER | BoW | ms (median) |")
    print("|---|---|---|---|---|---|---|")
    for e in engines:
        rs = [r for r in rows if r["engine"] == e]
        m = lambda k: statistics.mean(r[k] for r in rs if r[k] is not None)
        print(f"| {e} | {len(rs)} | {m('raw_cer'):.1%} | {m('cer'):.1%} | {m('wer'):.1%} | {m('bow'):.1%} "
              f"| {statistics.median(r['ms'] for r in rs):.0f} |")
    print()
    print("| Page | " + " | ".join(engines) + " |  (CER after cleanup; BoW for partial pages)")
    print("|---|" + "---|" * len(engines))
    for p in dict.fromkeys(r["page"] for r in rows):
        cells = {r["engine"]: r for r in rows if r["page"] == p}
        def cell(r):
            return f"{r['cer']:.1%}" if r["cer"] is not None else f"BoW {r['bow']:.0%}"
        print(f"| {p} | " + " | ".join(cell(cells[e]) if e in cells else "-" for e in engines) + " |")


if __name__ == "__main__":
    main()
