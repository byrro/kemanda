# Reading text from book photos: findings

Tested on 2026-12-29 with the [prototype](../../../prototypes/book-photos/README.md). First the readers that run on the phone, then open models in the cloud through [Tinfoil](https://tinfoil.sh), whose models run in sealed enclaves (see [private backend](../private-backend/README.md)).

## Decision

The owner chose the cloud (2026-12-29): pages are read by an open vision model on Tinfoil, or a similar provider that runs open models.
- The phone readers below are kept for reference. None is planned.
- Reading plans need an AI for the quizzes anyway, so the same provider can read the pages.

For the real app:
- **Model:** DeepSeek V4.1 Flash, with Gemma 4 31B as the backup. Both can be swapped, since the prompt worked unchanged on all four models tested.
- **Photos:** scale them to 1024 px on the long side, about 100 KB as JPEG.
- **Request:** use the prompt in `prototypes/book-photos/eval/tinfoil_run.py`, at temperature 0 with the least reasoning the model allows.
- **Flow:** read pages in the background, a few at a time, and retry slow or failed requests. Most pages take 2 to 5 s, but a few took up to 36 s.
- **Keep the photo until its text is saved,** so a failed page can be read again.

## Recommendation (before the decision)

- **When the user has AI (Kemanda's hosted plan on Tinfoil, or their own key): read every page in the cloud.**
  - Use DeepSeek V4.1 Flash, with photos scaled to 1024 px on the long side.
  - Results:
    - 99% of the words, and 0.4–0.7% wrong characters, most of them margin verse numbers it leaves out. ML Kit gets 96% and 9%.
    - It ignores the facing page and the running header by itself.
    - About 2 s per page, $0.0007 per page (about $0.20 for a 300-page book).
  - Backup: Gemma 4 31B, which is a little less exact (1–2% wrong characters) and costs $0.0004 per page.
  - With 6 pages in flight at once, 12 pages took 8.5–19 s, so a 300-page book takes about 4–8 minutes.
- **Phone only, without AI: ML Kit text recognition, on the phone.**
  - It found 96% of the words on real photos, including curved pages, shadows and pen underlines.
  - It takes 0.3 s per page on the S24 FE, works offline, costs nothing, and adds about 13 MB to the app.
  - It's closed source and sends usage stats to Google (not the text or photos). The privacy note has to say so.
  - It can also give an instant check while the user takes the photos, even when the cloud reads the final text.
- **Open-source build (F-Droid): Tesseract with local thresholding ("Sauvola"), `tessdata_fast` language files.**
  - It's the phone-only reader in that build.
  - On flat, evenly lit pages it's as good as ML Kit. On curved pages it loses a lot.
  - It takes about 1.3 s per page and adds about 8 MB plus 2 to 4 MB per language, which can be downloaded only for the languages the user reads.
- **On the phone, ask for a retake when the reader isn't confident.**
  - The readers' own confidence tracks their errors well (rank correlation −0.63 to −0.93 for ML Kit and Tesseract).
  - A page below a threshold gets "This page is hard to read. Flatten it and try again." That fixes the cause (curve, shadow, fingers, the facing page) instead of guessing at the text.
- **Mixed (phone first, cloud only for unclear pages): not worth it when the cloud is available.**
  - Sending ML Kit's low-confidence pages (3–4 of 9) to the cloud gave 2.7–4.5% wrong characters, against 0.6% for all-cloud.
  - All-cloud costs only about $0.20 per book.
- **Gemini Nano: skip.** It isn't available on the S24 FE, and Google's list of supported phones is short.
- **PaddleOCR: not worth it for now.**
  - It's only slightly better than Tesseract with Sauvola, and worse than ML Kit.
  - Its runtime adds about 50 MB.
  - It drops lines on curved and underlined pages.

## Test set

- 12 photos taken by the owner with the S24 FE (1848 × 4000).
- 10 were transcribed by hand (one of them partly). The other 2 were used only for timing.
- Books:
  - Portuguese, 3 pages: *Odisseia*, a verse translation with line numbers in the margin.
  - English, 7 pages: *Descartes' Error*, 4 contents pages and 3 prose pages.
- Real conditions: a shadow of the phone on the page, pages curving near the spine, a thumb on the page, part of the facing page in the frame, text showing through from the back, and blue pen underlines on two pages.
- The real text leaves out the running header and page number. Footnotes would go last, but none of the photos had any, and none had columns.

The set is small and covers two books, so the numbers show the ranking and the size of the gaps, not exact rates.

## Accuracy

Each reader's text was cleaned up the same way: running header and page number dropped, lines put in column order, words hyphenated across lines joined. See `eval/score.py`.

- **CER:** wrong characters per character of real text.
- **WER:** the same for words. It also counts words in the wrong order or text that isn't part of the page.
- **Words found:** the share of the page's real words that appear anywhere in the output. It matters most for quizzes.

| Reader | CER | WER | Words found |
|---|---|---|---|
| ML Kit | 9% | 15% | 96% |
| Tesseract fast + Sauvola | 20% | 28% | 83% |
| Tesseract best + Sauvola | 20% | 28% | 83% |
| Tesseract fast (default settings) | 39% | 49% | 68% |
| Tesseract best (default settings) | 39% | 49% | 68% |
| PaddleOCR (prototype port) | 19% | 24% | 86% |
| PaddleOCR (reference pipeline, desktop) | 13–15% | 19–20% | 89% |

CER by kind of page:

| Pages | ML Kit | Tesseract + Sauvola | PaddleOCR |
|---|---|---|---|
| Flat, even light (4) | 0.9–3.6% | 1.3–8.5% | 0.8–9.8% |
| Contents pages with a shadow (2) | 10–15% | 8–12% | 15–30% |
| Underlined in pen (1) | 16% | 18% | 39% |
| Curved, thumb, facing page (2) | 7–23% | 57–70% | 31–37% |

What's behind the errors:

- **ML Kit:**
  - Most of its error is extra text, not misread words: the edge of the facing page, the verse line numbers, and the order of right-aligned verse endings.
  - Even its worst page has 94% of the words.
  - That worst page (curve, thumb, facing page in the frame): of 310 real words, 2 are missing and about 15 are misread or out of place, several of them verse numbers. 84 extra word fragments from the cut-off facing page are mixed in between the lines.
  - The other hard page (strong curve) is cleaner: of 251 words, about 9 are misread or misplaced, 7 missing and 7 extra, mostly verse numbers and verse endings out of order.
  - Whether text like this is good enough to quiz on wasn't tested.
- **Tesseract:**
  - With its default binarization, one threshold for the whole page, a shadow wipes out whole areas. On contents pages it found under 20% of the words.
  - Sauvola thresholding (`thresholding_method=2`, one line of setup) fixes that and halves its error, at no cost in time.
  - Curved lines still break it.
  - `best` language files gave no gain over `fast` and are 50–75% slower.
- **PaddleOCR:**
  - Its detector boxes each line in a straight rectangle, so curved lines and underlines merge with their neighbors and get dropped.
  - The prototype's Kotlin port is a little worse than the reference Python pipeline (RapidOCR, same models), mostly from reading text that shows through from the back of the page. Even the reference pipeline trails ML Kit.
- **Verse line numbers** (115, 120…) are in the real text, since they're printed on the page. They cost every reader some points on the Portuguese pages.

## Time per page and size

Median over the 12 photos. The S24 FE was plugged in and not hot (thermal status 0 → 1).

| Reader | S24 FE | Emulator | Added to the app (arm64) |
|---|---|---|---|
| ML Kit | 0.3 s | 1.5 s | 11 MB code + 2 MB models |
| Tesseract fast | 1.4 s | 0.8 s | 8 MB code + 6 MB (EN + PT) |
| Tesseract best | 2.4 s | 1.5 s | 8 MB code + 24 MB (EN + PT) |
| Tesseract fast + Sauvola | ~1.3 s (est.) | 0.8 s | same as fast |
| Tesseract best + Sauvola | ~1.9 s (est.) | 1.2 s | same as best |
| PaddleOCR | 2.8 s | 1.6 s | 36 MB runtime + 13 MB models |

- The Sauvola runs on the phone failed when adb over the tailnet dropped during the APK install. Their phone times are the emulator times × 1.63, the ratio measured for the same Tesseract builds.
- A 300-page book takes about 1.5 minutes with ML Kit and about 7 minutes with Tesseract. Both are fine for a one-time import while the user takes photos.
- The ONNX Runtime library used for PaddleOCR is the full build. A trimmed build or Paddle Lite would be smaller.

### Emulator vs phone

- **Tesseract and PaddleOCR:** they give exactly the same text on the emulator (x86_64) and the phone (arm64), 12 of 12 pages. The phone is 1.6–1.7× slower than this computer's emulator. Accuracy can be measured on the emulator; time can't.
- **ML Kit:**
  - It's 5× faster on the phone than on the emulator, because it uses the phone's graphics or AI hardware.
  - Its text differs slightly between the two (0 of 12 pages identical), with similar accuracy: CER 10.9% on the phone, 9.2% on the emulator.

## Cost

All local options are free per page. Cloud costs are in the Tinfoil section below.

## Cloud: open models on Tinfoil

- **Setup:**
  - The same 12 photos were sent to each of Tinfoil's four vision models through its Python SDK, which checks the enclave once when the client starts (about 1.4 s).
  - One prompt for all models: transcribe the page as printed, leave out the running header and page number, ignore any other page at the edge, output only the text.
  - Temperature 0, and the least reasoning each model allows: `reasoning_effort` "none", or "low" for Kimi, which always reasons.
  - Photos scaled to 2048 px on the long side (about 380 KB as JPEG), then to 1024 px (about 100 KB).
  - Three passes of 12 photos per model, one request at a time, plus a fourth pass with 6 in flight at once. 181 requests in all, costing about $1.01 in tokens.
  - `eval/tinfoil_run.py` holds the script.
- **The $0.05 "Doc Upload" fee doesn't apply to images sent in chat requests.** The balance went from $10.00 to $8.99, the same as the $1.01 the token counts add up to. With the fee, the 181 requests would have cost about $10.06.

### Accuracy

Same scoring as above, 10 transcribed pages.

| Model | CER | WER | Words found |
|---|---|---|---|
| DeepSeek V4.1 Flash, 2048 px | 0.4–0.6% | 0.6–0.9% | 99.3–99.5% |
| DeepSeek V4.1 Flash, 1024 px | 0.7% | 1.1% | 99.1% |
| Kimi K3.1 Pro, 2048 px | 0.5–0.6% | 0.7–0.8% | 99.4% |
| Kimi K3.1 Pro, 1024 px | 0.5% | 0.8% | 99.2% |
| Inkling 2 Small, 2048 px | 0.7–0.8% | 1.4–2.0% | 98.8–99.1% |
| Inkling 2 Small, 1024 px | 1.7% | 2.4% | 98.0% |
| Gemma 4 31B, 2048 px | 1.6–1.9% | 2.6–3.0% | 98.8% |
| Gemma 4 31B, 1024 px | 1.1% | 1.9% | 98.8% |
| ML Kit, on the phone (for comparison) | 9.2% | 14.9% | 96.0% |

- All four ignored the facing page, the thumb and the show-through, and dropped the running header and page number as asked.
- **Worst page:** DeepSeek and Kimi never went above 2.7% CER, and their worst was the curved page with the thumb and the facing page. Gemma (any size) and Inkling (at 1024 px) reached 6–9% on one contents page, mostly from order and a kept header.
- **DeepSeek:** what's left is the verse line numbers in the margin, which it leaves out (they're in the hand transcription, and leaving them out is better for quizzes), plus one or two accents.
- **Gemma 4:**
  - It sometimes keeps a "CONTENTS" header.
  - It misread a few words on the curved Portuguese page.
  - Its image always costs 356 tokens, whatever the photo size (Gemma's default image budget; Tinfoil documents no way to raise it). So 1024 px loses nothing.

### Time per page and cost

Whole request, from sending the photo to the last word, measured from this computer. Medians over 12 photos, one request at a time.

| Model | 2048 px | 1024 px | Cost per page (2048 / 1024 px) |
|---|---|---|---|
| Inkling 2 Small | 2.6 s | 3.0 s | $0.0007 / $0.0004 |
| DeepSeek V4.1 Flash | 3.1–3.2 s | 2.0 s | $0.0011 / $0.0007 |
| Gemma 4 31B | 4.4–4.9 s | 2.5 s | $0.0004 / $0.0004 |
| Kimi K3.1 Pro | 7.1–9.4 s | 7.1 s | $0.027 / $0.022 |

- **First word arrives:** 1.3–2.8 s after sending (medians).
- **Slow outliers:** the first pass had a few: up to 36 s (DeepSeek), 26 s (Kimi) and 23 s (Gemma). Later one-at-a-time passes stayed under 14 s. Likely cold starts or queueing, so the app should run pages in the background and retry slow ones, not make the user wait on each.
- **Several at once (6 in flight, 2048 px):** 12 pages in 8.5 s (Inkling), 10 s (Gemma) and 19 s (DeepSeek, with one slow request of 16.5 s). That's 0.6–1.4 pages per second, or about 4–8 minutes for a 300-page book.
- **Tokens per page:**
  - Output: about 280–320 for the transcription.
  - Image, at 2048 / 1024 px: Gemma 356 / 356, DeepSeek 1,075 / 410, Inkling 1,346 / 410, Kimi 2,694 / 807.
  - Kimi also spends about 450 tokens reasoning even on "low", which is most of its cost.
- **Per 300-page book:** Gemma about $0.13, Inkling at 1024 px about $0.13, DeepSeek at 1024 px about $0.21, Kimi about $6.6–8.

### Models

| Model | Notes |
|---|---|
| DeepSeek V4.1 Flash | Most exact of the cheap ones, fast at 1024 px. Some slow outliers |
| Gemma 4 31B | Cheapest, steady, slightly less exact. Small enough to also run on a user's own computer |
| Inkling 2 Small | Fastest at 2048 px, but Tinfoil marks it experimental: "can be deprecated at any time with minimal notice" |
| Kimi K3.1 Pro | As exact as DeepSeek, but 25–60× the price and the slowest, because it always reasons |

The prompt in `eval/tinfoil_run.py` worked unchanged for all four, in Portuguese and English.


## Licenses and open source

| Reader | License | Fits Apache 2.0 | F-Droid main repo |
|---|---|---|---|
| ML Kit | Google's terms, closed source, no reverse engineering | Yes, it can be used | No, needs a build without it |
| Tesseract + Tesseract4Android | Apache 2.0 | Yes | Yes |
| PaddleOCR models + ONNX Runtime | Apache 2.0 + MIT | Yes | Yes |
| Gemini Nano (ML Kit GenAI) | Google's terms, closed source | Yes, it can be used | No |

- **What ML Kit sends to Google:** "metrics about the performance and utilization of the APIs".
  - That covers device details, app version, a per-install ID, timings and error codes.
  - It doesn't send the images or the text.
  - Google documents no switch to turn it off, and its terms make the app responsible for telling users.
  - Its `common` dependency brings Google's logging transport (`transport-backend-cct`), registered in the merged manifest.
- **F-Droid's inclusion policy:** it forbids proprietary analytics libraries and asks for "a build flavour that does not require these dependencies".
  - So the F-Droid build swaps ML Kit for Tesseract.
  - Without the swap, the app would at least get the "Tracking" anti-feature.
- **Bundled vs Play services:** the bundled ML Kit model ships inside the app, so nothing is downloaded through Play services. Whether it runs on phones without Play services wasn't tested. The Play-services version would save about 13 MB but needs them.

## Gemini Nano

**Not available on the S24 FE.**

- `checkStatus()` returns `UNAVAILABLE`.
- The phone has AICore (`com.google.android.aicore` 26.11.12, Samsung Exynos build), but it rejects the request. The log says: "AICore failed with error type 3-PREPARATION_ERROR and error code 606-FEATURE_NOT_FOUND: Feature 636 is not available."
- The emulator also returns `UNAVAILABLE`.

How it works, for a later implementation (ML Kit GenAI Prompt API, `com.google.mlkit:genai-prompt:1.0.0`, minSdk 26):

- **Finding out if the phone supports it:**
  - Call `Generation.getClient().checkStatus()`. It returns `UNAVAILABLE`, `DOWNLOADABLE`, `DOWNLOADING` or `AVAILABLE`.
  - AICore decides, based on phone model, RAM, Android version and AICore version. The app can't tell in advance, and AICore being installed isn't enough.
  - Google's list (December 2026) includes Samsung's S25/S26, Z Fold7/8 and Z Flip7/8 families, among other recent phones. The S24 FE isn't on it.
  - It doesn't work on phones with an unlocked bootloader.
- **Download:**
  - When the status is `DOWNLOADABLE`, `download()` returns a stream of events: `DownloadStarted(bytesToDownload)`, `DownloadProgress(totalBytesDownloaded)`, `DownloadCompleted`, `DownloadFailed(e)`.
  - The size is known only from `DownloadStarted`, so it couldn't be measured here.
- **Storage:** AICore downloads and keeps the model in its own system storage, shared by all apps. The app doesn't ship it, choose where it goes, or delete it.
- **Use:**
  - Call `generateContent(generateContentRequest(ImagePart(bitmap), TextPart(prompt)) { temperature; topK; maxOutputTokens })` and read `candidates[0].text`.
  - Optional calls: `getBaseModelName()`, `getTokenLimit()` and `warmup()`.
- **Limits:**
  - About 4,000 tokens per request, input and output together. A dense page is roughly 500–800 tokens (estimate).
  - Foreground only (`BACKGROUND_USE_BLOCKED`).
  - A per-app battery quota (`PER_APP_BATTERY_USE_QUOTA_EXCEEDED`, wait about an hour).
  - When busy, retry with backoff (`BUSY`).

The prototype's `NanoEngine.kt` has the whole flow, behind `--ez nanodownload true`.

## Mixed approach

- **Choosing per page by confidence doesn't work across different readers.**
  - PaddleOCR reports 0.90–0.99 even on pages it reads badly, so it always "wins".
  - Picking whichever of Tesseract and PaddleOCR is more confident gave 17% CER, no better than either alone.
- **A fixed rule helps a little.**
  - Rule: Tesseract first, then PaddleOCR only for pages where Tesseract's confidence is under 0.85.
  - Result: 13.5% CER against 20% for Tesseract alone. That's still behind ML Kit's 9%, and it ships both engines.
- **Better use of the confidence:** ask the user to retake the page (see Recommendation).
- **Cloud fallback for unclear pages:** ML Kit first, then DeepSeek V4.1 Flash only for pages under ML Kit's confidence threshold.
  - Threshold 0.85: 3 of 9 pages go to the cloud, 4.5% CER.
  - Threshold 0.86: 4 of 9 pages, 2.7% CER.
  - All-cloud gets 0.6% for about $0.20 a book, so the mixed approach only makes sense where cloud use is limited.

## Open questions and next steps

- Crop to the page before reading.
  - Most of ML Kit's remaining error is the facing page and the page edges.
  - Options: a crop screen in Kemanda's camera, or ML Kit's document scanner (closed source, needs Play services).
- Retake threshold: pick it from more photos. On this set, ML Kit pages under 0.85 and Tesseract pages under 0.85–0.9 were the bad ones.
- More photos would firm up the numbers: about 20 more pages, including footnotes and two columns.
- Cloud: measure from the phone on mobile data. Uploading 100 KB per page at 1024 px should add little.
- Cloud: check whether Gemma 4's image budget can be raised through Tinfoil, and whether that brings it level with DeepSeek.
