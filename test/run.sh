#!/bin/bash
# 桌面端跑同一份服务端代码，验证 HTTP / multipart 行为
set -euo pipefail
export PATH="/usr/lib/android-sdk/build-tools/debian:$PATH"
cd "$(dirname "$0")/.."
AJ=/usr/lib/android-sdk/platforms/android-23/android.jar

rm -rf out/core out/test out/testdir
mkdir -p out/core out/test out/testdir

javac -source 8 -target 8 -encoding UTF-8 -bootclasspath "$AJ" -d out/core \
  src/com/dsh/fastdrop/HttpCore.java \
  src/com/dsh/fastdrop/MultipartReader.java \
  src/com/dsh/fastdrop/Status.java \
  src/com/dsh/fastdrop/UploadRouter.java

javac -encoding UTF-8 -cp out/core -d out/test test/TestMain.java

java -cp out/core:out/test TestMain out/testdir 18080 > out/server.log 2>&1 &
PID=$!
trap 'kill $PID 2>/dev/null || true' EXIT

for i in $(seq 1 40); do
  grep -q PORT out/server.log 2>/dev/null && break
  sleep 0.2
done
cat out/server.log
python3 test/upload_test.py 18080 out/testdir
