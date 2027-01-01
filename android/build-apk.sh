#!/bin/sh
set -e
cd "$(dirname "$0")"
TOOLS="$PWD/../../nexiremote-band10/tools-cache"
JAVA_HOME="${JAVA_HOME:-$TOOLS/jdk}"; SDK="${ANDROID_SDK:-$TOOLS/sdk}"
BT="$SDK/build-tools/android-15"; ANDROID_JAR="$SDK/platforms/android-35/android.jar"
KEYSTORE="${KEYSTORE:-$PWD/../../hyperos4-launcher-android/signing.p12}"
# password solo da variabile d'ambiente, mai nel repo
: "${KS_PASS:?Imposta KS_PASS}"
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"
OUT="${OUT:-$PWD/dist/NexiCarte-1.8.1-Android.apk}"
mkdir -p dist build/gen build/classes build/dex build/compiled
"$BT/aapt2" compile --dir res -o build/compiled/res.zip
"$BT/aapt2" link -o build/unsigned.apk -I "$ANDROID_JAR" --manifest AndroidManifest.xml \
  --java build/gen -A assets --min-sdk-version 26 --target-sdk-version 35 \
  --version-code 12 --version-name 1.8.1 build/compiled/res.zip
"$JAVA_HOME/bin/javac" -encoding UTF-8 -source 17 -target 17 \
  -cp "$ANDROID_JAR:libs/core-3.5.3.jar:libs/tesseract4android-classes.jar" \
  -d build/classes $(find src build/gen -name '*.java')
"$BT/d8" --lib "$ANDROID_JAR" --min-api 26 --output build/dex \
  $(find build/classes -name '*.class') libs/core-3.5.3.jar \
  libs/tesseract4android-classes.jar
python3 - <<'PY'
import zipfile,shutil,glob,os
shutil.copy('build/unsigned.apk','build/with-dex.apk')
with zipfile.ZipFile('build/with-dex.apk','a',zipfile.ZIP_DEFLATED) as z:
    z.write('build/dex/classes.dex','classes.dex')
    # librerie native OCR locale (Tesseract4Android): arm64 + armv7
    for so in sorted(glob.glob('libs/jni/*/*.so')):
        abi = so.split('/')[2]
        z.write(so, 'lib/%s/%s' % (abi, os.path.basename(so)))
PY
"$BT/zipalign" -f -p 4 build/with-dex.apk build/aligned.apk
JAVA_HOME="$JAVA_HOME" "$BT/apksigner" sign --ks "$KEYSTORE" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" --out "$OUT" build/aligned.apk
JAVA_HOME="$JAVA_HOME" "$BT/apksigner" verify --verbose "$OUT" | head -4
"$BT/aapt2" dump badging "$OUT" | head -6
sha256sum "$OUT"; ls -lh "$OUT"; echo "APK pronto: $OUT"
