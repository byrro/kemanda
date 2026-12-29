# Reading text from book photos

## Why

Paper books are turned into text once, from photos of the pages. The quality of that text decides the quality of the quizzes. Doing it on the phone is free and private. A cloud AI costs money but may read pages better.

## Options

- ML Kit text recognition: Google's on-device text reader. It runs on any Android phone, offline and for free.
- Gemini Nano: Google's on-device AI. Google's list of supported phones starts at the Galaxy S25, so it's likely missing on the test phone (Galaxy S24 FE). We'll check on the device. Most users won't have it either.
- A cloud AI that reads images, from the provider the user picked.

## Questions

1. How accurate is each option on real pages: plain text, two columns, footnotes, pages curving near the spine, poor light, Portuguese and English?
2. Does ML Kit keep the reading order, and can headers and page numbers be dropped?
3. Is ML Kit followed by a cheap cloud model to clean up the text as good as reading the photo with a cloud AI directly?
4. Time per page on the phone, and cost per page in the cloud.
5. Mixed approach: read on the phone first, and send only unclear pages to the cloud?

## How to test

Photograph 20 to 30 pages from two or three real books with the S24 FE. Compare each option's text with a typed copy, and check whether quizzes built from each version come out different.

## Done when

A default approach (phone, cloud or mixed), backed by accuracy, time and cost numbers.

## Results

Local readers tested in [findings.md](findings.md): ML Kit is the default, with Tesseract (Sauvola thresholding) for an open-source build; Gemini Nano isn't available on the S24 FE. Cloud not tested yet.
