#!/usr/bin/env bash
# 构建 ETS100 答案离线版 APK。
# 全部工具都在 .toolchain/ 内：Termux 版 OpenJDK 17（aarch64）、Android 34 的
# android.jar、d8、apksigner、aapt2（aarch64 版）。
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$HERE"

TC="$HERE/.toolchain"
PREFIX="$TC/termux"
export JAVA_HOME="$PREFIX/lib/jvm/java-17-openjdk"
export PATH="$JAVA_HOME/bin:$PREFIX/bin:$PATH"
TMUX_LIBS="$PREFIX/lib"
# 只给 termux 系二进制注入 bionic 库路径，避免影响系统的 glibc 程序
run_tc() { env LD_LIBRARY_PATH="$TMUX_LIBS" "$@"; }

ANDROID_JAR="$TC/sdk/platform/android.jar"
D8_JAR="$TC/sdk/lib/d8.jar"
APKSIGNER_JAR="$TC/sdk/lib/apksigner.jar"
AAPT2="$PREFIX/bin/aapt2"
ZIPALIGN="$PREFIX/bin/zipalign"

BUILD="$HERE/build"
GEN="$BUILD/gen"
CLASSES="$BUILD/classes"
DEXDIR="$BUILD/dex"
OUT="$HERE/dist"
APK_UNSIGNED="$BUILD/app-unsigned.apk"
APK_ALIGNED="$BUILD/app-aligned.apk"
APK_FINAL="$OUT/ETS100-answer-offline-1.3.0.apk"
KEYSTORE="$HERE/keystore.jks"
KS_PASS="ets100offline"
KEY_ALIAS="ets100"

rm -rf "$BUILD"
mkdir -p "$GEN" "$CLASSES" "$DEXDIR" "$OUT"

echo "==> 1/6 编译资源 (aapt2 compile)"
run_tc "$AAPT2" compile --dir res -o "$BUILD/res.zip"

echo "==> 2/6 链接资源 + 生成 R.java (aapt2 link)"
run_tc "$AAPT2" link \
  -o "$APK_UNSIGNED" \
  -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml \
  --java "$GEN" \
  --min-sdk-version 26 \
  --target-sdk-version 34 \
  --version-code 17 \
  --version-name 1.3.0 \
  -R "$BUILD/res.zip" \
  --auto-add-overlay

echo "==> 3/6 编译 Java (javac)"
SRC_LIST="$BUILD/sources.txt"
find src "$GEN" -name '*.java' > "$SRC_LIST"
run_tc javac -source 8 -target 8 -encoding UTF-8 -nowarn \
  -bootclasspath "$ANDROID_JAR" \
  -classpath "$ANDROID_JAR:$(ls libs/*.jar | tr '\n' ':')" \
  -d "$CLASSES" @"$SRC_LIST"

echo "==> 4/6 转 dex (d8)"
find "$CLASSES" -name '*.class' > "$BUILD/classes.txt"
run_tc java -cp "$D8_JAR" com.android.tools.r8.D8 \
  --min-api 26 \
  --lib "$ANDROID_JAR" \
  --output "$DEXDIR" \
  $(cat "$BUILD/classes.txt") \
  libs/shizuku-api-13.1.5.jar libs/shizuku-aidl-13.1.5.jar \
  libs/shizuku-shared-13.1.5.jar libs/shizuku-provider-13.1.5.jar \
  libs/zip4j-2.11.5.jar

echo "==> 5/6 打包 + 对齐"
(cd "$DEXDIR" && zip -q "$APK_UNSIGNED" classes.dex)
run_tc "$ZIPALIGN" -f 4 "$APK_UNSIGNED" "$APK_ALIGNED"

echo "==> 6/6 签名 (apksigner)"
if [ ! -f "$KEYSTORE" ]; then
  run_tc keytool -genkeypair -v -keystore "$KEYSTORE" -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=ETS100 Offline, OU=Local, O=Local, L=Local, S=Local, C=CN" >/dev/null
fi
run_tc java -jar "$APKSIGNER_JAR" sign \
  --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "$APK_FINAL" "$APK_ALIGNED"

run_tc java -jar "$APKSIGNER_JAR" verify --print-certs "$APK_FINAL" | head -5
ls -lh "$APK_FINAL"
echo "完成：$APK_FINAL"
