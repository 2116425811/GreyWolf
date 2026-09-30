# 灰狼 APP

仿 B站 + 抖音 的安卓原生应用，支持视频搜索、播放、下载。

## 功能

### B站
- 热门视频列表
- 扫码登录（保存 SESSDATA）
- WBI 签名搜索（视频 / 番剧 / 电影）
- 清晰度切换
- 视频下载（可选清晰度，保存到相册）
- 下载管理页
- 番剧播放与选集
- 竖屏沉浸全屏播放

### 抖音
- 粘贴分享链接，WebView 加载视频页
- 提取并下载视频

## 技术栈

- 语言：Kotlin
- 最低 SDK：API 24（Android 7.0）
- 目标 SDK：API 34
- 视频播放：Media3 1.4.1
- 图片加载：Coil 2.6.0
- 扫码：ZXing 3.5.3
- UI：Jetpack Compose + Material 3

## 构建

`ash
# Debug APK
./gradlew assembleDebug

# Release APK（需要配置签名）
./gradlew assembleRelease
`

## 项目结构

`
app/src/main/java/com/example/pachong/
├── MainActivity.kt       # 主入口
└── ui/theme/             # Compose 主题
`

## 说明

- 抖音下载当前为有水印版本，无水印方案尚在验证中
- 项目仅供学习研究使用
