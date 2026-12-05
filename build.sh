#!/bin/bash
# FastDrop 构建脚本：在本机（aarch64 Ubuntu）直接产出可安装 APK
set -euo pipefail
export PATH="/usr/lib/android-sdk/build-tools/debian:$PATH"
cd "$(dirname "$0")"

AJ=/usr/lib/android-sdk/platforms/android-23/android.jar
OUT=out
PORT_TO_CHECK=${1:-}

[ -f "$AJ" ] || { echo "缺少 android.jar: $AJ"; exit 1; }

rm -rf "$OUT"
mkdir -p "$OUT/classes" "$OUT/gen"

echo "[1/6] 生成图标"
python3 gen-icons.py

echo "[2/6] 编译资源 (R.java)"
aapt package -f -m -J "$OUT/gen" -M AndroidManifest.xml -S res -A assets -I "$AJ"

echo "[3/6] javac (Java 7 风格)"
javac -source 8 -target 8 -encoding UTF-8 -bootclasspath "$AJ" \
  -d "$OUT/classes" $(find src "$OUT/gen" -name '*.java')

echo "[4/6] dx -> dex"
dx --dex --output="$OUT/classes.dex" "$OUT/classes"

echo "[5/6] 打包 + 对齐 + 签名"
aapt package -f -M AndroidManifest.xml -S res -A assets -I "$AJ" -F "$OUT/base.apk"
( cd "$OUT" && aapt add base.apk classes.dex > /dev/null )
zipalign -f 4 "$OUT/base.apk" "$OUT/aligned.apk"

KS=keystore/fastdrop.jks
if [ ! -f "$KS" ]; then
  mkdir -p keystore
  keytool -genkeypair -keystore "$KS" -storepass fastdrop -keypass fastdrop \
    -alias fastdrop -keyalg RSA -keysize 2048 -validity 20000 \
    -dname "CN=FastDrop, O=DSH, C=CN" > /dev/null 2>&1
fi
apksigner sign --ks "$KS" --ks-pass pass:fastdrop --key-pass pass:fastdrop \
  --min-sdk-version 19 --out "$OUT/FastDrop.apk" "$OUT/aligned.apk"

echo "[6/6] 校验"
apksigner verify --min-sdk-version 19 "$OUT/FastDrop.apk"
aapt dump badging "$OUT/FastDrop.apk" | grep -E "package:|sdkVersion|targetSdk|launchable-activity|application-label" | head -6
ls -lh "$OUT/FastDrop.apk"
