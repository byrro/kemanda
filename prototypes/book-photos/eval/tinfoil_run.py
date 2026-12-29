"""Transcribes the page photos with Tinfoil's vision models and records text, latency, tokens and cost.

    set -a; . ../../.env; set +a       # TINFOIL_API_KEY, never printed or written
    python -I eval/tinfoil_run.py PHOTOS_DIR OUT_RUN_DIR --model gemma4-31b [--effort none] [--max-side 2048]

Writes OUT_RUN_DIR/<label>/<page>.json in the app's format (text only, no line boxes), plus
"ttft_ms" (time to the first token), "usage", "cost" and "reasoning_chars". "ms" is the whole
request, from sending the photo to the last token. Requests go one at a time (or --concurrency N at
once), through the Tinfoil SDK, which checks the enclave's attestation once when the client is created ("attest_ms").
"""
import argparse
import base64
import io
import json
import os
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

from PIL import Image, ImageOps
from tinfoil import create_client

# USD per 1M tokens (input, output), tinfoil.sh/models, 2026-12-29.
PRICES = {
    "gemma4-31b": (0.40, 1.00),
    "deepseek-v4-1-flash": (0.60, 1.45),
    "inkling-2-small": (0.30, 1.00),
    "kimi-k3-1-pro": (4.00, 20.00),
}

PROMPT = (
    "This is a photo of a book page. Transcribe the text of the page exactly as printed, in reading order. "
    "Leave out the running header and the page number. If part of another page shows at the edge of the photo, "
    "ignore it. Keep footnotes, at the end. Separate paragraphs with a blank line. "
    "Output only the transcribed text, with no comments and no Markdown."
)


def jpeg_b64(path, max_side):
    img = ImageOps.exif_transpose(Image.open(path)).convert("RGB")
    if max_side and max(img.size) > max_side:
        s = max_side / max(img.size)
        img = img.resize((round(img.width * s), round(img.height * s)), Image.LANCZOS)
    buf = io.BytesIO()
    img.save(buf, "JPEG", quality=90)
    return base64.b64encode(buf.getvalue()).decode(), img.size, buf.tell()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("photos")
    ap.add_argument("out")
    ap.add_argument("--model", required=True)
    ap.add_argument("--effort", default=None, help="reasoning_effort; omit for the model's default")
    ap.add_argument("--max-side", type=int, default=2048)
    ap.add_argument("--label", default=None)
    ap.add_argument("--only", default=None)
    ap.add_argument("--concurrency", type=int, default=1, help="requests in flight at once")
    a = ap.parse_args()
    label = a.label or f"{a.model}-{a.effort or 'default'}-{a.max_side}"
    out = Path(a.out) / label
    out.mkdir(parents=True, exist_ok=True)

    t = time.time()
    client = create_client(api_key=os.environ["TINFOIL_API_KEY"])
    attest_ms = int((time.time() - t) * 1000)
    print(f"{label}: client ready in {attest_ms} ms")
    pin, pout = PRICES[a.model]
    def one(p):
        b64, size, nbytes = jpeg_b64(p, a.max_side)
        kw = {}
        if a.effort:
            kw["reasoning_effort"] = a.effort
        t0 = time.time()
        ttft = None
        content, reasoning, usage, finish, err = [], [], None, None, ""
        try:
            stream = client.chat.completions.create(
                model=a.model,
                messages=[{"role": "user", "content": [
                    {"type": "text", "text": PROMPT},
                    {"type": "image_url", "image_url": {"url": f"data:image/jpeg;base64,{b64}"}},
                ]}],
                temperature=0,
                max_tokens=8000,
                stream=True,
                stream_options={"include_usage": True},
                **kw,
            )
            for chunk in stream:
                if chunk.usage:
                    usage = chunk.usage.model_dump()
                for ch in chunk.choices or []:
                    d = ch.delta
                    piece = d.content or ""
                    rpiece = getattr(d, "reasoning", None) or getattr(d, "reasoning_content", None) or ""
                    if (piece or rpiece) and ttft is None:
                        ttft = time.time() - t0
                    content.append(piece)
                    reasoning.append(rpiece)
                    if ch.finish_reason:
                        finish = ch.finish_reason
        except Exception as e:  # keep going; record the failure
            err = f"error: {type(e).__name__}: {str(e)[:300]}"
        ms = int((time.time() - t0) * 1000)
        cost = 0.0
        if usage:
            cost = usage.get("prompt_tokens", 0) * pin / 1e6 + usage.get("completion_tokens", 0) * pout / 1e6
        text = "".join(content).strip()
        d = {"engine": label, "page": p.name, "ms": ms, "ttft_ms": int(ttft * 1000) if ttft else None,
             "attest_ms": attest_ms, "concurrency": a.concurrency, "w": size[0], "h": size[1], "jpeg_bytes": nbytes,
             "usage": usage, "cost": cost, "finish": finish, "reasoning_chars": len("".join(reasoning)),
             "note": err, "text": text, "lines": []}
        (out / (p.stem + ".json")).write_text(json.dumps(d, ensure_ascii=False, indent=1), encoding="utf-8")
        u = usage or {}
        print(f"{p.name}: {ms} ms (first token {d['ttft_ms']} ms), in {u.get('prompt_tokens')} "
              f"out {u.get('completion_tokens')} tok, ${cost:.4f}, {len(text)} chars {finish or ''} {err}", flush=True)
        return cost

    pages = [p for p in sorted(Path(a.photos).glob("*.jpg")) if not a.only or a.only in p.name]
    t_all = time.time()
    with ThreadPoolExecutor(a.concurrency) as pool:
        total = sum(pool.map(one, pages))
    print(f"{label}: {len(pages)} pages in {time.time() - t_all:.1f} s wall time")
    print(f"{label}: total ${total:.4f}")


if __name__ == "__main__":
    main()
