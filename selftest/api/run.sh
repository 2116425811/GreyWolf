#!/usr/bin/env bash
# 接口自测：直接请求 B站 线上接口，验证搜索、清晰度、DASH、多线路等解析
# 依赖 kotlinc + JDK17，不需要 Android 设备
set -e
cd "$(dirname "$0")"
OUT=build
mkdir -p "$OUT"
APP=../../app/src/main/java/com/example/pachong/data
kotlinc src/*.kt "$APP/BiliApi.kt" "$APP/Models.kt" -include-runtime -d "$OUT/api.jar"
java -jar "$OUT/api.jar"
