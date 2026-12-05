#!/bin/bash
# 二维码编码器与 Python qrcode 参考实现逐位比对
set -euo pipefail
export PATH="/usr/lib/android-sdk/build-tools/debian:$PATH"
cd "$(dirname "$0")/.."
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar

mkdir -p out/core out/test
javac -source 8 -target 8 -encoding UTF-8 -bootclasspath "$AJ" \
  -d out/core src/com/dsh/fastdrop/QrCode.java
javac -encoding UTF-8 -cp out/core -d out/test test/TestQr.java

python3 test/qr_verify.py
