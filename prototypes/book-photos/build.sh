#!/usr/bin/env bash
# Builds the book-photos OCR prototype APK outside Dropbox.
#
#   ./build.sh    # debug APK in ~/.cache/kemanda/out/kemanda-ocr.apk
#
# Needs: Android SDK (ANDROID_HOME, platform 37), JDK 17, network on the first run.
# Models (PaddleOCR ONNX, Tesseract language files) are downloaded once into
# ~/.cache/kemanda/book-photos/models-dl, checked, and packed as assets. They never go in git.
set -euo pipefail

here=$(cd "$(dirname "$0")" && pwd)
build=${KEMANDA_BUILD_DIR:-$HOME/.cache/kemanda/ocr-build}
out=${KEMANDA_OUT_DIR:-$HOME/.cache/kemanda/out}
models=$HOME/.cache/kemanda/book-photos/models-dl
export ANDROID_HOME=${ANDROID_HOME:-$HOME/android-sdk}

fetch() { # url dest sha256
  if [ ! -f "$2" ]; then mkdir -p "$(dirname "$2")"; curl -sSfL -o "$2.part" "$1"; mv "$2.part" "$2"; fi
  echo "$3  $2" | sha256sum -c --quiet
}
rapid=https://www.modelscope.cn/models/RapidAI/RapidOCR/resolve/v3.10.0
fetch $rapid/onnx/PP-OCRv5/det/ch_PP-OCRv5_det_mobile.onnx "$models/ch_PP-OCRv5_det_mobile.onnx" \
  4d97c44a20d30a81aad087d6a396b08f786c4635742afc391f6621f5c6ae78ae
fetch $rapid/onnx/PP-OCRv5/rec/latin_PP-OCRv5_rec_mobile.onnx "$models/latin_PP-OCRv5_rec_mobile.onnx" \
  b20bd37c168a570f583afbc8cd7925603890efbcdc000a59e22c269d160b5f5a
fetch $rapid/paddle/PP-OCRv5/rec/latin_PP-OCRv5_rec_mobile/ppocrv5_latin_dict.txt "$models/ppocrv5_latin_dict.txt" \
  3c0a8a79b612653c25f765271714f71281e4e955962c153e272b7b8c1d2b13ff
for v in fast best; do
  for l in eng por; do
    sum=$(grep " $v/$l$" "$here/tessdata.sha256" | cut -d' ' -f1)
    fetch https://github.com/tesseract-ocr/tessdata_$v/raw/main/$l.traineddata "$models/tess-$v/$l.traineddata" "$sum"
  done
done

mkdir -p "$build" "$out"
rsync -a --delete --exclude=build --exclude=.gradle --exclude=local.properties "$here/app/" "$build/"
echo "sdk.dir=$ANDROID_HOME" > "$build/local.properties"
assets=$build/src/main/assets
mkdir -p "$assets/paddle" "$assets/tess-fast/tessdata" "$assets/tess-best/tessdata"
cp "$models/ch_PP-OCRv5_det_mobile.onnx" "$assets/paddle/det.onnx"
cp "$models/latin_PP-OCRv5_rec_mobile.onnx" "$assets/paddle/rec-latin.onnx"
cp "$models/ppocrv5_latin_dict.txt" "$assets/paddle/latin_dict.txt"
for v in fast best; do cp "$models/tess-$v/"*.traineddata "$assets/tess-$v/tessdata/"; done

cd "$build"
./gradlew --quiet assembleDebug
cp build/outputs/apk/debug/*-debug.apk "$out/kemanda-ocr.apk"
echo "APK: $out/kemanda-ocr.apk"
