#!/usr/bin/env bash
set -euo pipefail

ANDROID_SDK="${ANDROID_HOME:-/opt/android-sdk}"
BT="${ANDROID_SDK}/build-tools/$(ls "${ANDROID_SDK}/build-tools" | sort -V | tail -n 1)"
PLAT="${ANDROID_SDK}/platforms/android-34/android.jar"

rm -rf build
mkdir -p build/res_compiled build/gen build/classes build/dex build/test_classes

"$BT/aapt2" compile --dir res -o build/res_compiled/res.zip
"$BT/aapt2" link -o build/base.apk \
  -I "$PLAT" \
  --manifest AndroidManifest.xml \
  --java build/gen \
  --min-sdk-version 30 \
  --target-sdk-version 34 \
  build/res_compiled/res.zip

javac --release 11 -cp "$PLAT" -d build/classes $(find src build/gen -name "*.java")

# Mandatory Spec-Kit Eval Gate before packaging APK
javac --release 11 -cp "$PLAT:build/classes" -d build/test_classes tests/vn/blockblast/assist/VerifyAll.java
java -cp "build/classes:build/test_classes" vn.blockblast.assist.VerifyAll

"$BT/d8" --release --min-api 30 --lib "$PLAT" --output build/dex $(find build/classes -name "*.class")
cp build/base.apk build/unsigned.apk
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -p -f 4 build/unsigned.apk build/aligned.apk

KEYSTORE="${KEYSTORE_PATH:-build/debug.keystore}"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -noprompt -keystore "$KEYSTORE" -alias blockblast \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass blockblast123 -keypass blockblast123 \
    -dname "CN=BlockBlastAssist, OU=Dev, O=BlockBlastAssist, L=VN, S=VN, C=VN"
fi

"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias blockblast \
  --ks-pass pass:blockblast123 --key-pass pass:blockblast123 \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out build/BlockBlastAssist_3.3_Grandmaster.apk build/aligned.apk

"$BT/apksigner" verify --verbose build/BlockBlastAssist_3.3_Grandmaster.apk
echo "Built & verified: build/BlockBlastAssist_3.3_Grandmaster.apk"
