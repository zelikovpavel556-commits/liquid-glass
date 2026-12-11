#!/bin/sh
# «Погода»: приложение и движок стекла одним конвейером aapt2 → javac → d8 →
# apksigner, без Gradle. Собирает APK и кладёт его в Download.
set -e
cd "$(dirname "$0")"

SDK=/data/data/cat.narezany.margycode/files/sdk
BT=$SDK/bt/android-16
JAR=$SDK/android-35/android.jar
OUT=build

# движок лежит либо рядом (как в репозитории), либо в соседней папке проекта
ENGINE=../liquid-glass/src
[ -d ../src/com/zerkinl/glass ] && ENGINE=../src

# aapt2 собран под Android arm64 и берёт библиотеки из Termux-набора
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
if [ ! -f weather-keystore.jks ]; then
  keytool -genkeypair -keystore weather-keystore.jks -alias weather \
    -keyalg RSA -keysize 2048 -validity 12000 \
    -storepass weather12345 -keypass weather12345 \
    -dname "CN=Liquid Weather, O=Weather, C=RU" >/dev/null 2>&1
fi
java -jar "$BT/lib/apksigner.jar" sign \
  --ks weather-keystore.jks --ks-pass pass:weather12345 --key-pass pass:weather12345 \
  --min-sdk-version 26 \
  --out Weather.apk "$OUT/unsigned.apk"

mkdir -p /storage/emulated/0/Download
cp Weather.apk /storage/emulated/0/Download/Weather.apk

ls -la Weather.apk
echo "== проверка"
aapt2 dump badging Weather.apk 2>/dev/null | head -3
echo
echo "Ставьте /storage/emulated/0/Download/Weather.apk как обычное приложение."
