"""Splits the owner's transcription into one truth file per photo, and copies the photos with a
language prefix for the app.

    python -I eval/split_truth.py DATA_DIR

DATA_DIR (~/Dropbox/kemanda-data/book-photos) has transcribed.md ("# <photo>.jpg" sections) and
photos-original/. Writes DATA_DIR/truth/<lang>-<photo>.txt and DATA_DIR/photos/<lang>-<photo>.jpg.

The truth is the main text only: the running header / page number line at the top of each section
is dropped, Markdown marks are removed, and the " — " the transcription uses between a contents
entry and its page number becomes a space. Photos without a section are still copied, for timing.
"""
import re
import shutil
import sys
from pathlib import Path

# Photos of the Portuguese book (Odisseia). The rest are English (Descartes' Error).
PT = {"20261229_080638", "20261229_080646", "20261229_080702", "20261229_080718", "20261229_080737"}
# Sections the owner only partly transcribed: scored for words found, not for extra words.
PARTIAL = {"20261229_081104"}

HEADER = re.compile(r"^\s*([0-9]+|[ivxlc]+)\s+—\s+.+$|^.+\s+—\s+([0-9]+|[ivxlc]+)\s*$", re.I)


def main(data):
    data = Path(data)
    sections = re.split(r"^# (\S+)\.jpg\s*$", (data / "transcribed.md").read_text(encoding="utf-8"), flags=re.M)
    truth = data / "truth"
    photos = data / "photos"
    truth.mkdir(exist_ok=True)
    photos.mkdir(exist_ok=True)
    for name, body in zip(sections[1::2], sections[2::2]):
        lines = body.strip().splitlines()
        if lines and HEADER.match(lines[0]) and not lines[0].startswith("#"):
            lines = lines[1:]
        out = []
        for l in lines:
            l = re.sub(r"^#+\s*", "", l)
            l = l.replace("**", "").replace("*", "")
            l = l.replace("[ilegível]", "")
            l = re.sub(r"\s+—\s+(?=([0-9]+|[ivxlc]+)\s*$)", " ", l)  # contents: title — page
            l = re.sub(r"^(Chapter \d+)\s+—\s+", r"\1 ", l)
            out.append(l)
        lang = "pt" if name in PT else "en"
        suffix = ".partial" if name in PARTIAL else ""
        (truth / f"{lang}-{name}{suffix}.txt").write_text("\n".join(out).strip() + "\n", encoding="utf-8")
        print(f"{lang}-{name}{suffix}")
    for p in sorted((data / "photos-original").glob("*.jpg")):
        lang = "pt" if p.stem in PT else "en"
        shutil.copy2(p, photos / f"{lang}-{p.name}")


if __name__ == "__main__":
    main(sys.argv[1])
