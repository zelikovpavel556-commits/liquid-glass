#!/bin/sh
# «Стеклянная клавиатура»: aapt2 → javac → d8 → apksigner, без Gradle.
# Собирает APK и кладёт его в Download.
set -e
cd "$(dirname "$0")"

SDK=/data/data/cat.narezany.margycode/files/sdk
BT=$SDK/bt/android-16
JAR=$SDK/android-35/android.jar
OUT=build

# движок лежит либо рядом (как в репозитории), либо в соседней папке проекта
ENGINE=../liquid-glass/src
[ -d ../src/com/zerkinl/glass ] && ENGINE=../src

AAPT2=/root/adt/aapt2
AAPT2_LIBS=/root/adt/root/data/data/com.termux/files/usr/lib
if [ -x "$AAPT2" ] && [ -d "$AAPT2_LIBS" ]; then
  aapt2() { LD_LIBRARY_PATH=$AAPT2_LIBS "$AAPT2" "$@"; }
else
  AAPT2=$BT/aapt2
  aapt2() { "$AAPT2" "$@"; }
fi

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/dex"

echo "== aapt2 compile"
if [ -d res ]; then
  aapt2 compile --dir res -o "$OUT/res.zip"
  RES="$OUT/res.zip"
else
  RES=""
fi

echo "== aapt2 link"
aapt2 link -o "$OUT/base.apk" \
  -I "$JAR" \
  --manifest AndroidManifest.xml \
  --min-sdk-version 26 \
  --target-sdk-version 35 \
  $RES

echo "== javac"
javac -source 8 -target 8 -nowarn -bootclasspath "$JAR" \
  -d "$OUT/classes" \
  $(find "$ENGINE" src -name '*.java')

echo "== d8"
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --lib "$JAR" --min-api 26 --release \
  --output "$OUT/dex" \
  $(find "$OUT/classes" -name '*.class')

cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/dex" && zip -q -X ../unsigned.apk classes*.dex)

echo "== подпись"
if [ ! -f board-keystore.jks ]; then
  keytool -genkeypair -keystore board-keystore.jks -alias board \
    -keyalg RSA -keysize 2048 -validity 12000 \
    -storepass board12345 -keypass board12345 \
    -dname "CN=Glass Board, O=Board, C=RU" >/dev/null 2>&1
fi
java -jar "$BT/lib/apksigner.jar" sign \
  --ks board-keystore.jks --ks-pass pass:board12345 --key-pass pass:board12345 \
  --min-sdk-version 26 \
  --out GlassBoard.apk "$OUT/unsigned.apk"

mkdir -p /storage/emulated/0/Download
cp GlassBoard.apk /storage/emulated/0/Download/GlassBoard.apk

ls -la GlassBoard.apk
echo "== проверка"
aapt2 dump badging GlassBoard.apk 2>/dev/null | head -3
echo
echo "Ставьте /storage/emulated/0/Download/GlassBoard.apk как обычное приложение,"
echo "затем откройте его и включите клавиатуру в настройках."
