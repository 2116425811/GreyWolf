#!/usr/bin/env bash
# X 解析自测：离线 fixture（真实抓取的 fxtwitter / vxtwitter JSON），验证链接提取、清晰度分档与错误文案
# 依赖 kotlinc + JDK17，不需要 Android 设备、不消耗网络
set -e
cd "$(dirname "$0")"
OUT=build
mkdir -p "$OUT"
APP=../../app/src/main/java/com/example/pachong/data
kotlinc src/*.kt ../api/src/org_json.kt ../api/src/compose_runtime.kt "$APP/XApi.kt" "$APP/Models.kt" -include-runtime -d "$OUT/x.jar"
java -cp "$OUT/x.jar" MainKt "$(pwd)/fixtures"