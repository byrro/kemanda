# Reading text from book photos: findings

Tested on 2026-12-29 with the [prototype](../../../prototypes/book-photos/README.md). Only readers that run on the phone were tested: the owner chose to try local options before any cloud AI.

## Recommendation

- **Default: ML Kit text recognition, on the phone.**
  - It found 96% of the words on real photos, including curved pages, shadows and pen underlines.
  - It takes 0.3 s per page on the S24 FE, works offline, costs nothing, and adds about 13 MB to the app.
  - It's closed source and sends usage stats to Google (not the text or photos). The privacy note has to say so.
- **Open-source build (F-Droid): Tesseract with local thresholding ("Sauvola"), `tessdata_fast` language files.**
  - On flat, evenly lit pages it's as good as ML Kit. On curved pages it loses a lot.
  - It takes about 1.3 s per page and adds about 8 MB plus 2 to 4 MB per language, which can be downloaded only for the languages the user reads.
- **In both builds, ask for a retake when the reader isn't confident.**
  - The readers' own confidence tracks their errors well (rank correlation −0.63 to −0.93 for ML Kit and Tesseract).
  - A page below a threshold gets "This page is hard to read. Flatten it and try again." That fixes the cause (curve, shadow, fingers, the facing page) instead of guessing at the text.
- **Gemini Nano: skip.** It isn't available on the S24 FE, and Google's list of supported phones is short.
- **PaddleOCR: not worth it for now.**
  - It's only slightly better than Tesseract with Sauvola, and worse than ML Kit.
  - Its runtime adds about 50 MB.
  - It drops lines on curved and underlined pages.
- **A cloud reader stays an option** for later, for users who already pick an AI provider for the quizzes. Not tested yet.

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

All local options are free per page.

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
- **Cloud fallback:** sending only low-confidence pages to a cloud reader is still the natural "mixed" option. It wasn't tested, since the owner chose local options first.

## Open questions and next steps

- Crop to the page before reading.
  - Most of ML Kit's remaining error is the facing page and the page edges.
  - Options: a crop screen in Kemanda's camera, or ML Kit's document scanner (closed source, needs Play services).
- Retake threshold: pick it from more photos. On this set, ML Kit pages under 0.85 and Tesseract pages under 0.85–0.9 were the bad ones.
- More photos would firm up the numbers: about 20 more pages, including footnotes and two columns.
- Cloud reader: test it when the provider settings exist, mainly for the hard pages.
