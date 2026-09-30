# 灰狼 APP

仿 B站 + 抖音 的安卓原生应用，支持视频搜索、播放、下载。UI 采用简约实用风格（中性蓝灰配色、卡片式列表、高信息密度）。

## 功能

### B站
- 热门视频列表
- 扫码登录（保存 SESSDATA）
- WBI 签名搜索（视频 / 番剧 / 电影）
- 清晰度切换（登录后可达高清）
- 视频下载（可选清晰度，断点续传，完成后自动保存到相册）
- 下载管理页（进度显示、暂停 / 继续 / 删除 / 打开文件）
- 番剧播放与选集
- 竖屏沉浸全屏播放

### 抖音
- 粘贴分享文本，批量解析视频（自动识别 v.douyin.com 短链 / modal_id / /video/ / /note/ 链接；短链自动跟随重定向解析真实视频 ID，兼容分享口令中的版本号、标题、中文与乱码后缀）
- 视频流列表浏览（封面、标题、作者）
- 无水印视频播放与下载（网络接口失效时自动降级 WebView 取流，现状见「说明」）
- 一键下载（复用下载管理，支持断点续传 / 暂停 / 删除）
- 下载完成自动保存到系统相册

## 技术栈

- 语言：Kotlin
- 最低 SDK：API 24（Android 7.0）
- 目标 SDK：API 37
- 视频播放：Media3 1.4.1
- 图片加载：Coil 2.6.0（含 B站 / 抖音防盗链 Referer 加载器）
- 网络：OkHttp 4.12.0（显式声明）+ 标准 HttpURLConnection
- 扫码：ZXing 3.5.3
- UI：Jetpack Compose + Material 3

## 构建

```bash
# Debug APK
./gradlew assembleDebug

# Release APK（需要配置签名）
./gradlew assembleRelease
```

## 项目结构

```
app/src/main/java/com/example/pachong/
├── MainActivity.kt          # 主入口（路由：B站 / 抖音 / 登录 / 搜索 / 下载 / 播放）
├── data/
│   ├── Models.kt            # 数据模型（VideoItem / DouyinItem / DownloadTask 等）
│   ├── BiliApi.kt           # B站 API（热门 / 播放 / 搜索 / 扫码登录 / WBI 签名）
│   ├── DouyinApi.kt         # 抖音分享解析（短链跳转 / ID 提取 / RENDER_DATA 尽力解析）
│   ├── DouyinWebResolver.kt # 抖音 WebView 取流（加载 www.douyin.com/video/{id} 抓取播放地址）
│   ├── DownloadManager.kt   # 全局下载管理（断点续传 / 暂停 / 删除 / 相册保存）
│   └── ImageLoaders.kt      # 防盗链图片加载器（B站 / 抖音）
└── ui/
    ├── theme/               # Compose 主题（统一精简配色）
    ├── components/          # 公共组件（Loading / Message）
    └── screens/             # 页面（BiliList / Login / Search / Player / Download / Douyin）
```

## 说明

- 抖音短链解析：`v.douyin.com` 短链通过逐跳跟随重定向（读取 Location）解析出真实视频 ID，兼容分享口令中的版本号、标题、中文与乱码后缀
- 播放地址获取：`www.iesdouyin.com` 分享页已不再注入 RENDER_DATA（2026-09 实测），`www.douyin.com/aweme/v1/web/aweme/detail/` 等接口需 a_bogus/X-Bogus 签名（无签名直连 403，ttwid cookie 无法绕过）；现采用 **WebView 取流兜底**：解析 ID 后加载 `www.douyin.com/video/{id}`，注入 JS 轮询页面 `<video>` 播放地址与 .mp4 CDN 资源，由页面自带 JS 完成签名取流后回调返回播放地址（`data/DouyinWebResolver.kt`）。网络路径失败时 UI 自动降级到该方案
- 下载文件先写入应用外部私有目录，完成后通过 MediaStore 复制到相册 `Movies/Bili`（无需存储权限）
- 项目仅供学习研究使用
