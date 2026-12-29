"""Runs the same PP-OCRv5 models through RapidOCR (the reference Python pipeline) on this computer, to
check the Kotlin port in PaddleEngine.kt. Writes the app's JSON format so score.py can read it.

    python -I eval/rapid_check.py PHOTOS_DIR OUT_RUN_DIR [--det-max N]

--det-max 0 (default) uses RapidOCR's own sizing (full resolution for phone photos);
N caps the detector's long side like the app's detmax.
"""
import argparse
import json
import time
from pathlib import Path

from PIL import Image, ImageOps
import numpy as np
from rapidocr import RapidOCR

MODELS = Path.home() / ".cache/kemanda/book-photos/models-dl"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("photos")
    ap.add_argument("out")
    ap.add_argument("--det-max", type=int, default=0)
    a = ap.parse_args()
    params = {
        "Det.model_path": str(MODELS / "ch_PP-OCRv5_det_mobile.onnx"),
        "Rec.model_path": str(MODELS / "latin_PP-OCRv5_rec_mobile.onnx"),
        "Rec.rec_keys_path": str(MODELS / "ppocrv5_latin_dict.txt"),
        "Global.use_cls": False,
    }
    if a.det_max:
        params.update({"Det.limit_type": "max", "Det.limit_side_len": a.det_max})
    engine = RapidOCR(params=params)
    name = "rapid" + (f"-{a.det_max}" if a.det_max else "")
    out = Path(a.out) / name
    out.mkdir(parents=True, exist_ok=True)
    for p in sorted(Path(a.photos).glob("*.jpg")):
        img = np.array(ImageOps.exif_transpose(Image.open(p)).convert("RGB"))[:, :, ::-1].copy()  # BGR
        t = time.time()
        r = engine(img)
        ms = int((time.time() - t) * 1000)
        lines = []
        for txt, box, sc in zip(r.txts or [], r.boxes if r.boxes is not None else [], r.scores or []):
            xs, ys = [float(x) for x, _ in box], [float(y) for _, y in box]
            lines.append({"t": txt, "k": 0, "c": float(sc), "b": [int(min(xs)), int(min(ys)), int(max(xs)), int(max(ys))]})
        d = {"engine": name, "page": p.name, "ms": ms, "w": img.shape[1], "h": img.shape[0], "note": "",
             "text": "\n".join(l["t"] for l in lines), "lines": lines}
        (out / (p.stem + ".json")).write_text(json.dumps(d, ensure_ascii=False, indent=1), encoding="utf-8")
        print(p.name, ms, "ms", len(lines), "lines")


if __name__ == "__main__":
    main()
