# DualTube

[下载正式版](https://github.com/GwenMaxineStacy/DualTube/releases/latest) · [全部版本](https://github.com/GwenMaxineStacy/DualTube/releases) · [字幕与网络设置](tv/CUSTOM_FEATURES.md)

DualTube 在 Android 电视、手机和平板上播放 YouTube 视频。两端共用字幕、原声筛选和更新逻辑。电视用遥控器操作，手机和平板支持触控和宽屏分栏。

| 设备 | 安装包 |
| --- | --- |
| 电视 | [通用版](https://github.com/GwenMaxineStacy/DualTube/releases/latest/download/io.github.gwenmaxinestacy.dualtube.tv.apk) |
| 手机和平板 | [通用版](https://github.com/GwenMaxineStacy/DualTube/releases/latest/download/io.github.gwenmaxinestacy.dualtube.mobile.apk) · [ARM64](https://github.com/GwenMaxineStacy/DualTube/releases/latest/download/io.github.gwenmaxinestacy.dualtube.mobile.arm64-v8a.apk) |
| 测试通道 | [电视测试版](https://github.com/GwenMaxineStacy/DualTube/releases/latest/download/io.github.gwenmaxinestacy.dualtube.tv.beta.apk) |

首次安装会与旧包名的应用并存，登录和设置需重新配置。确认新应用工作正常后再决定是否保留旧应用。

## 字幕

首次打开可配置自己的 AI 接口。默认双语，跳过配置时显示原文。CC 只切换当前视频的字幕，长期偏好、断句、上下文翻译、显示位置和 SRT 导出在设置中调整。开启语境摘要会向配置的服务发送完整字幕、标题和简介。仅在可信网络使用局域网 HTTP，密钥及文本会以明文传输。

## 更新与回装

在设置中选择“检查更新”，用方向键和确认键或触屏选择历史版本。列表只显示当前完整包名、Android `versionCode` 同为 `114514` 的版本。`versionName` 区分各次发布。旧版可能缺少安全修复，或无法读取新版数据，导致设置丢失和闪退。请先备份，确认风险后再回装。

开启自动检查后，应用只在后台下载更新的版本。优先访问 GitHub，失败后尝试 ghfast.top、gh-proxy.com。镜像可见公开文件地址及 IP。应用核验包名、版本和签名，下次打开时调用系统安装程序。系统可能要求授权。回装后如果仍启用自动检查，应用可能再次升级。

## 构建与发布

```sh
git clone --recurse-submodules https://github.com/GwenMaxineStacy/DualTube.git
cd DualTube
(cd tv && ./gradlew clean :smarttubetv:assembleStstableRelease)
(cd mobile && ./gradlew clean :smarttubetv:assembleStmobileRelease)
```

电视使用 JDK 17，触屏使用 JDK 21。发布时同步提高两个 `smarttubetv/build.gradle` 的三段式 `versionName`，保留 `versionCode`。向 [history.json](history.json) 追加每个包名记录，保留所有旧记录。手动运行 [签名工作流](.github/workflows/signed-release.yml)，验证 APK 后将四个文件、累计清单和 SHA256SUMS 附到对应的 `v主.次.补丁` Release 并设为 Latest。

[电视端](tv/README.md) 源自 [SmartTube](https://github.com/yuliskov/SmartTube)，[触屏端](mobile/README.md) 源自 [NewTube](https://github.com/aleixrodriala/newtube)。保留两端的 [电视许可](tv/LICENSE)、[触屏许可](mobile/LICENSE) 和 [第三方声明](mobile/THIRD_PARTY_NOTICES.md)。[共用字幕模块](core/README.md) 参考 Read Frog。
