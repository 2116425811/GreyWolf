#!/usr/bin/env bash
# 下载引擎自测：本地模拟 CDN（支持 / 忽略 Range），验证分段、暂停续传、DASH 分流合并、线路切换
# 依赖 kotlinc + JDK17 + python3，不需要 Android 设备
set -e
cd "$(dirname "$0")"
OUT=build
mkdir -p "$OUT" data
[ -f data/media.bin ] || head -c 31457280 /dev/urandom > data/media.bin
[ -f data/v.m4s ] || head -c 6291456 /dev/urandom > data/v.m4s
[ -f data/a.m4s ] || head -c 3145728 /dev/urandom > data/a.m4s
printf '\xff\xd8\xff\xe0JFIF-test-image-1-%.0s' {1..200} > data/s1.jpg
printf '\xff\xd8\xff\xe0JFIF-test-image-2-%.0s' {1..150} > data/s2.jpg
[ -f data/s2.mp4 ] || head -c 1048576 /dev/urandom > data/s2.mp4

python3 server.py data 18090 range  > /dev/null 2>&1 &
python3 server.py data 19001 ignore > /dev/null 2>&1 &
sleep 1
trap 'kill %1 %2 2>/dev/null || true' EXIT

APP=../../app/src/main/java/com/example/pachong/data
kotlinc src/*.kt "$APP/DownloadManager.kt" "$APP/Models.kt" "$APP/DownloadPrefs.kt" "$APP/DouyinApi.kt" "$APP/XApi.kt" "$APP/XNet.kt" \
  -include-runtime -d "$OUT/test.jar"

run() { echo "=== $1 ==="; shift; java "$@" || true; }

rm -rf build/rN build/rP build/rI build/rD build/rF build/rXS build/rXP build/rXF build/rXG build/rXProxy build/galleryX
mkdir -p build/rN build/rP build/rI build/rD build/rF build/rXS build/rXP build/rXF build/rXG build/rXProxy build/galleryX

run "MP4 正常分段" -Dtest.appdir=build/rN -Dtest.url=http://127.0.0.1:18090/media.bin \
  -Dtest.src=data/media.bin -jar "$OUT/test.jar" normal
run "MP4 暂停续传" -Dtest.appdir=build/rP -Dtest.url=http://127.0.0.1:18090/media.bin \
  -Dtest.src=data/media.bin -jar "$OUT/test.jar" pause
run "服务器忽略 Range" -Dtest.appdir=build/rI -Dtest.url=http://127.0.0.1:19001/media.bin \
  -Dtest.src=data/media.bin -jar "$OUT/test.jar" normal
run "DASH 视频+音频" -Dtest.appdir=build/rD -Dtest.dash=1 -Dtest.cap=64 \
  -Dtest.vurl=http://127.0.0.1:18090/v.m4s -Dtest.aurl=http://127.0.0.1:18090/a.m4s \
  -Dtest.vsrc=data/v.m4s -Dtest.asrc=data/a.m4s -Dtest.src=data/media.bin \
  -jar "$OUT/test.jar" dash
run "首线不通换线" -Dtest.appdir=build/rF -Dtest.url=http://127.0.0.1:18090/media.bin \
  -Dtest.deadurl=http://127.0.0.1:1/x -Dtest.src=data/media.bin -jar "$OUT/test.jar" normal

rm -rf build/rS build/rG build/gallery
mkdir -p build/rS build/rG build/gallery
run "图文作品（应用私有目录）" -Dtest.appdir=build/rS -Dtest.base=http://127.0.0.1:18090 \
  -jar "$OUT/test.jar" slides
echo "--- 重开列表（应恢复为已完成） ---"
java -Dtest.appdir=build/rS -jar "$OUT/test.jar" list
run "图文作品（相册，图片进 Pictures / 实况进 Movies）" -Dtest.appdir=build/rG \
  -Dtest.gallerydir=build/gallery -Dtest.base=http://127.0.0.1:18090 -jar "$OUT/test.jar" slidesgallery

run "X 单视频（应用私有目录）" -Dtest.appdir=build/rXS -Dtest.base=http://127.0.0.1:18090 \
  -jar "$OUT/test.jar" xsingle
run "X 单视频暂停续传" -Dtest.appdir=build/rXP -Dtest.base=http://127.0.0.1:18090 \
  -jar "$OUT/test.jar" xsinglepause
run "X 整组（应用私有目录）" -Dtest.appdir=build/rXF -Dtest.base=http://127.0.0.1:18090 \
  -jar "$OUT/test.jar" xfolder
run "X 整组（相册）" -Dtest.appdir=build/rXG -Dtest.gallerydir=build/galleryX -Dtest.base=http://127.0.0.1:18090 \
  -jar "$OUT/test.jar" xfolderGallery
run "X 手动代理设置与 ProxySelector" -Dtest.appdir=build/rXProxy \
  -jar "$OUT/test.jar" xproxy
