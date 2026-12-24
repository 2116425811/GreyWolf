# 灰狼 GreyWolf

Kotlin + Jetpack Compose 写的安卓视频客户端，B站 与 抖音 两条独立链路：搜索、播放、下载、内置播放器。

> 仅个人学习与自用。下载能力只针对你自己账号有权观看的内容，不提供任何绕过付费或版权保护的手段。

## 功能

**B站**

- 热门列表、扫码登录（本地保存 SESSDATA）
- WBI 签名搜索：视频 / 番剧 / 影视，带搜索历史
- 多分P 选集、清晰度切换
- 下载：1080P / 4K 走 DASH（视频流 + 音频流分别下，MediaMuxer 无损合并），其余走 MP4 单文件
- 清晰度列表 = MP4 通道上限 ∪ DASH 实际存在的档位，列出来的都能真下到
- 多线程分段（2MB × 6 连接）、连续水位断点续传、跨进程恢复
- 播放地址多线路：主地址 + `backup_url`，官方 CDN 优先、PCDN 兜底，失败自动换线
- 保存位置可选：相册 `Movies/GreyWolf` / 应用私有目录 / 自定义文件夹（SAF），交付后只留一份

**抖音**

- 分享链接 / 作品 ID 解析：用隐藏 WebView 以桌面 UA 打开网页版作品页。视频页钩子截获页面自身带签名的 `aweme/detail` 请求，取 `play_addr` 无水印地址；图文页改从页面流式数据（`__pace_f`）提取，按 `awemeId` 校验归属
- **解析前需先「抖音登录」**：App 内网页版验证码 / 密码 / 扫码登录，Cookie 持久保存，解析与下载共用（真机实测：匿名时页面会被风控拦住、拿不到 detail 数据，登录后才正常返回）
- 清晰度分档：4K / 2K / 1080P / 720P / 540P，按 H.264 / HEVC 区分，默认 1080P H.264，可在播放页切换、按档下载
- 图文作品（含实况）：解析出全部原图与实况视频地址，卡片显示「图文 N 张 · 含 M 段实况」，点「下载全部」整组保存；图片命名为 `01.jpg`、`02.jpg`…，实况另存 `02_实况.mp4`，统一放进以标题命名的文件夹
- 图文同样支持三种保存位置：相册 `Pictures/GreyWolf/<文件夹>`（实况进 `Movies/GreyWolf/<文件夹>`）/ 应用私有目录 / 自定义文件夹（SAF）
- 播放 / 下载自动带 `Referer: https://www.douyin.com/`；已下架、未过审会给出具体失败原因

**播放器**

- 内置 ExoPlayer：手势调进度、左右分屏调亮度与音量、双击暂停、倍速、适应/铺满、横竖屏
- 按文件记忆播放进度

## 结构

```
app/src/main/java/com/example/pachong/
├── data/
│   ├── BiliApi.kt           接口层：风控(buvid3)、WBI 签名、清晰度、DASH、多线路
│   ├── DouyinApi.kt         抖音：短链跳转、detail JSON 解析、清晰度分档
│   ├── DouyinWebResolver.kt 抖音：隐藏 WebView 桌面页 + fetch/XHR 钩子抓包
│   ├── DouyinSession.kt     抖音：登录态（WebView Cookie）
│   ├── DownloadManager.kt   下载引擎：队列、分段、续传、持久化、交付
│   ├── DashMuxer.kt         DASH 音视频无损封装
│   ├── DownloadPrefs.kt     保存位置设置
│   └── ...
├── ui/screens/              列表、搜索、播放、下载管理、登录
└── MainActivity.kt          路由
selftest/                    不需要设备的自测（接口 / 引擎 / 抖音解析）
```

## 构建

需要 JDK17 与 Android SDK（compileSdk 37）。

```bash
./gradlew :app:assembleDebug
```

Release 产物需自行 `zipalign` + `apksigner`，仓库不含任何签名文件。

## 自测

三套 JVM 自测，不依赖设备，也能在没有 Android Studio 的机器上跑：

```bash
# 接口层：真实请求 B站，验证搜索 / 清晰度 / DASH / 多线路（会消耗网络）
bash selftest/api/run.sh

# 下载引擎：本地起模拟 CDN，验证分段、续传、忽略 Range、DASH、换线、图文多文件与相册交付
bash selftest/engine/run.sh

# 抖音解析：离线 fixture（真实抓取的视频 detail JSON、图文 SSR / 接口 JSON），验证字段解析、清晰度分档、图文与实况地址、失败原因
bash selftest/douyin/run.sh
```

依赖 `kotlinc`、JDK17、python3。引擎自测靠随机数据跑字节比对；DASH 的合并用替身替代 MediaMuxer，真机行为仍需装包验证。抖音自测只覆盖解析层，WebView 抓包与真机播放仍需装包验证。

## 已知限制

- 大会员 1080P / 4K 依赖登录态；番剧匿名只有 480P
- 相册写入在 Android 9 及以下会被跳过，文件留在应用目录并加备注
- 搜索无分页
- 抖音解析依赖 WebView 加载网页版：单条通常需要几秒，且需先登录抖音账号（匿名拿不到数据）；4K / 2K 档多为 HEVC，能否硬解取决于设备；图文作品整组下载，暂不支持挑选单张
- `DownloadManager` 仍是单文件大对象，计划拆成队列 / 单任务 / 交付 / 存储四块

## 免责声明

本项目与哔哩哔哩、抖音无任何关联。接口行为随时可能变化，因使用本工具产生的任何后果由使用者自行承担。请勿用于批量抓取、二次分发或任何商业用途。

## 协议

[MIT](LICENSE)
