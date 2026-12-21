#!/usr/bin/env bash
# 抖音解析自测：离线 fixture（真实抓取的 aweme detail JSON），验证字段解析、清晰度分档、失败原因
# 依赖 kotlinc + JDK17，不需要 Android 设备、不消耗网络
set -e
cd "$(dirname "$0")"
OUT=build
mkdir -p "$OUT"
APP=../../app/src/main/java/com/example/pachong/data
kotlinc src/*.kt ../api/src/org_json.kt ../api/src/compose_runtime.kt "$APP/DouyinApi.kt" "$APP/Models.kt" -include-runtime -d "$OUT/douyin.jar"
java -cp "$OUT/douyin.jar" MainKt "$(pwd)/fixtures"