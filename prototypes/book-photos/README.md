# Prototype: reading text from book photos

A throwaway harness for the [book-photos research item](../../.plans/research/book-photos/README.md). "Kemanda OCR" (`dev.kemanda.ocr`) reads every photo in its `pages` folder with each reader and writes the text, line boxes and time per page as JSON. `eval/score.py` compares the text with the real text.

Results go in [findings.md](../../.plans/research/book-photos/findings.md).

## Readers

| Name | What | License |
|---|---|---|
| `mlkit` | ML Kit text recognition, Latin, bundled model | closed (Google) |
| `tess-fast` | Tesseract 5 (Tesseract4Android), `tessdata_fast` | Apache 2.0 |
| `tess-best` | Same, `tessdata_best` | Apache 2.0 |
| `tess-fast-sauvola`, `tess-best-sauvola` | Same, with Sauvola (local) thresholding | Apache 2.0 |
| `paddle` | PaddleOCR PP-OCRv5 mobile (detector + Latin recognizer) on ONNX Runtime, ported to Kotlin in `PaddleEngine.kt` | Apache 2.0 (models), MIT (runtime) |
| `nano` | Gemini Nano through ML Kit GenAI (AICore) | closed (Google) |

## Photos and text stay out of git

They're copyrighted and large. Everything lives outside the repo, in a private Dropbox folder next to it (`~/Dropbox/kemanda-data/`) so it's backed up:

- `~/Dropbox/kemanda-data/book-photos/photos-original/` and `transcribed.md`: the owner's photos and transcription.
- `~/Dropbox/kemanda-data/book-photos/photos/`: the same photos, renamed `pt-…` (read as Portuguese) or `en-…`.
- `~/Dropbox/kemanda-data/book-photos/truth/`: the real text per photo, `<photo name>.txt`.
- `~/Dropbox/kemanda-data/book-photos/results/<run>/`: pulled runs.
- `~/.cache/kemanda/book-photos/`: models, Python venv.

## Build and run

```
./build.sh       # downloads and checks the models once, APK in ~/.cache/kemanda/out/kemanda-ocr.apk
adb install -r ~/.cache/kemanda/out/kemanda-ocr.apk
D=/sdcard/Android/data/dev.kemanda.ocr/files
adb shell mkdir -p $D/pages && adb push ~/Dropbox/kemanda-data/book-photos/photos/* $D/pages/
adb shell am start -n dev.kemanda.ocr/.MainActivity --es engines mlkit,tess-fast,tess-best,paddle,nano --es run r1
# wait for $D/results/r1/done, then
adb pull $D/results/r1 ~/Dropbox/kemanda-data/book-photos/results/
```

Options: `--ei maxside N` scales photos down first, `--ei detmax N` caps the PaddleOCR detector's input (default 1600), `--es only TEXT` reads only matching photos, `--ez nanodownload true` lets Gemini Nano download its model.

## Score

```
V=~/.cache/kemanda/book-photos/venv   # uv venv $V && VIRTUAL_ENV=$V uv pip install numpy pillow rapidfuzz
$V/bin/python -I eval/score.py ~/Dropbox/kemanda-data/book-photos/truth ~/Dropbox/kemanda-data/book-photos/results/r1
```

- `eval/split_truth.py` turns the owner's `transcribed.md` into one truth file per photo and copies the photos with a language prefix.
- `eval/tinfoil_run.py` sends the photos to a Tinfoil vision model and records text, time to first word, total time, tokens and cost. It needs `TINFOIL_API_KEY` in the environment (`set -a; . ../../.env; set +a`) and `uv pip install 'tinfoil[openai]'` in the venv.
- `eval/rapid_check.py` runs the same PaddleOCR models through RapidOCR, the reference Python pipeline, on the computer, to check the Kotlin port.
- `eval/make_samples.py` renders fake page photos with known text, to check the harness without real photos.

Large installs over adb on the tailnet can stall. If one does, reconnect and retry, or use USB.
