# TrackFerry 安卓原生端

[文档首页](../docs/README.md) · [上一篇 · 使用](../docs/usage.md) · [下一篇 · Windows](../windows-native/README.md)

在网页「设置 → 关于 → 下载客户端」下载 `trackferry-android-<版本>.apk`。[连接与更新](../docs/usage.md#安装与更新原生客户端)

<img src="../docs/images/poster-android.webp" alt="安卓手机的「此刻」播放《葡萄成熟时》，后面是曲库专辑墙" width="100%">

手机播放或连接出错时，到「更多 → 诊断日志」导出本机记录。检查并去掉个人信息后，再到 [Issues](https://github.com/madrays/trackferry/issues) 反馈。

安卓原生客户端使用 Jetpack Compose。支持 Android 8.0（API 26）及以上，一个安装包同时带 64 位和 32 位 ARM 原生库。包名沿用旧的手机应用 `com.trackferry.app`，覆盖安装后保留原来填的服务器地址，重新登录一次即可。

## 能做什么

- 曲库、搜索、榜单、歌单、收藏、热评，和网页同一套数据。
- 本机播放：Media3 后台播放，通知栏、锁屏和耳机都能控制；也能推到音箱、电视、DLNA、Chromecast，并双向接力。
- 离线播放时，如果手机上没有当前音质的文件，会用同一首歌已下载完整的其他音质。联网后再点歌，仍按选好的音质播放。
- 局域网自动发现服务端（`_trackferry._tcp`），断网时本机曲库照样能翻。
- 家庭成员各自登录，管理员能看到的设置更多。
- 「设置 → 版本与更新」里更新这台手机，管理员还能顺手更新服务端。安装包先核对发布签名，再交给系统安装。

<p align="center">
  <img src="../docs/images/frame-a-now.webp" alt="「此刻」里的《葡萄成熟时》歌词和播放控制" width="32%">
  <img src="../docs/images/frame-a-library.webp" alt="曲库的搜索框、按文件夹浏览入口和专辑墙" width="32%">
  <img src="../docs/images/frame-a-charts.webp" alt="热歌榜首是《葡萄成熟时》，可选「只看曲库有的」" width="32%">
</p>

## 技术栈

| 部分 | 用的是 |
| --- | --- |
| 界面 | Kotlin、Jetpack Compose，液态玻璃用 Haze 模糊 |
| 播放 | AndroidX Media3（ExoPlayer、MediaSession） |
| 网络、曲库同步、播放策略 | Rust [`tf-core`](../native-core)，经 JNI 调用，与 Windows 端共用 |
| 设计令牌 | `design/tokens.json` 生成的 `DesignTokens.kt`，不手改 |

## 构建与测试

需要 JDK 17、Android SDK 36、Rust 与 `cargo-ndk`。版本号读自仓库根目录的 `VERSION`，versionCode 取 `(主×10000 + 次×100 + 修订)×10`，比旧的网页壳应用大，可以直接覆盖。

```sh
./gradlew testDebugUnitTest      # 单元测试、布局与设计一致性
./gradlew assembleRelease        # 自动编译两种 ARM 架构的 tf-core
```

在仓库根目录执行 `scripts/verify.sh native android` 验证 JNI 与桌面端的共享行为和单元测试。安卓的 `buildReleaseCore` 任务依赖 Rust 源码、锁文件、字表和验签公钥。更换 SDK 或 NDK 后可用 `./gradlew buildReleaseCore --rerun-tasks` 强制重编。

分发和实测一律用 Release 包，Debug 包没开 R8，帧率和启动耗时不代表正式版。正式包用 `../.private/trackferry-app.properties` 指向的密钥签名，密钥不进 Git；发版由 `scripts/publish.sh` 构建、核对签名并上传。

改界面前先读 [AGENTS.md](AGENTS.md)：颜色、尺寸、字号一律引用设计令牌，提交时 `design/parity/literals.mjs` 会拦新增的写死数值。测试只连本地假服务。
