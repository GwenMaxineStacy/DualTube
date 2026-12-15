# DualTube

[下载正式版](https://github.com/GwenMaxineStacy/DualTube/releases/latest) · [全部版本](https://github.com/GwenMaxineStacy/DualTube/releases) · [电视设置](tv/CUSTOM_FEATURES.md) · [手机和平板设置](mobile/CUSTOM_FEATURES.md)

DualTube 是一款支持双语字幕的 Android YouTube 客户端。你可以用自己的 AI 服务翻译视频已有的字幕，按原声语言筛选视频。电视端用遥控器操作，手机和平板支持触控和宽屏分栏。

## 选包与迁移

不确定设备架构时，选择对应设备的通用版。电视测试版使用独立包名，可以和电视正式版同时安装。

| 设备 | 安装包 |
| --- | --- |
| 电视 | [通用版](https://github.com/GwenMaxineStacy/DualTube/releases/latest/download/io.github.gwenmaxinestacy.dualtube.tv.apk) |
| 手机和平板 | [通用版](https://github.com/GwenMaxineStacy/DualTube/releases/latest/download/io.github.gwenmaxinestacy.dualtube.mobile.apk) · [ARM64](https://github.com/GwenMaxineStacy/DualTube/releases/latest/download/io.github.gwenmaxinestacy.dualtube.mobile.arm64-v8a.apk) |
| 测试通道 | [电视测试版](https://github.com/GwenMaxineStacy/DualTube/releases/latest/download/io.github.gwenmaxinestacy.dualtube.tv.beta.apk) |

从 SmartTube 或 NewTube 迁移时，DualTube 会与旧应用并存。请在 DualTube 中重新登录并配置字幕，确认播放正常后再决定是否保留旧应用。

## 字幕上手与隐私

1. 首次打开时填写 AI 服务地址、模型和密钥。默认同时显示译文与原文。跳过配置可先看原文。
2. 播放时按 **CC** 只切换当前视频的字幕。要记住开关状态，请在设置中修改字幕默认值。
3. 在设置中选择双语、仅译文或仅原文，调整断句、上下文翻译和字幕位置，或导出 SRT。仅看原文时可以单独启用 AI 断句。

AI 断句和翻译会将字幕文本发送给你配置的服务。开启**语境摘要**还会发送完整字幕、标题和简介。建议使用 HTTPS。局域网 HTTP 会以明文传输密钥和文本。

## 主分支新增功能

以下字幕分页、ADB 配置和四协议支持未包含在 [v1.0.0](https://github.com/GwenMaxineStacy/DualTube/releases/tag/v1.0.0) 中。使用前请安装包含这些改动的构建。

### 长视频字幕

两端将当前字幕轨道分页写入应用私有目录。每页最多覆盖 60 秒内开始的 256 条原文，合计不超过 32,768 个 UTF-16 码元。播放窗口保留上一页、当前页及后续最多四页。跳转时按时间索引定位，字幕列表可查看窗口外的原文。切换轨道或结束字幕会话时释放临时文件，翻译缓存另行保留。

这些上限针对播放窗口中的原文。时间索引、正在处理的翻译和读缓存另外占用内存。首次解析轨道和生成完整语境摘要时仍会短暂加载全文。SRT 导出按批次写入临时文件，完成后再保存到下载目录。

### 通过 ADB 设置 AI

在仓库根目录用 PowerShell 执行一条命令，替换设备、接口和模型。`-App` 支持 `tv`、`tv.beta`、`mobile` 和 `mobile.debug`。需要安装包含该接口的版本。

```powershell
.\tools\Set-DualTubeAI.ps1 -Device '设备序列号' -App tv.beta -Protocol chat -Base 'https://example.org/v1' -Model '模型名' -Target '简体中文' -Timeout 20
```

`-Protocol` 可选 `chat`（默认 OpenAI Chat Completions）、`responses`（OpenAI Responses）、`claude`（Anthropic Messages）、`gemini`（Google Gemini）。基址应含版本路径，如 `/v1` 或 Gemini 的 `/v1beta`。应用按协议自动添加鉴权和请求路径。`-Headers` 可增加自定义请求头，省略时清除旧请求头。`-Target` 和 `-Timeout` 可省略以保留原值，基础超时范围为 5 到 180 秒。

未设置环境变量时请省略 `-Key`，按提示隐藏输入。无鉴权服务可显式传 `-Key ''`。避免把真实密钥直接写入命令历史。脚本通过标准输入传输 JSON，覆盖服务配置，保留字幕开关。仅允许已授权的 ADB shell 写入。保存成功不代表服务已通过联网验证。

## 更新与回装

在设置中选择“检查更新”，用方向键和确认键或触屏选择历史版本。列表只显示当前完整包名、Android `versionCode` 同为 `114514` 的版本。`versionName` 区分各次发布。旧版可能缺少安全修复，或无法读取新版数据，导致设置丢失和闪退。请先备份，确认风险后再回装。

开启自动检查后，应用只在后台下载更新的版本。优先访问 GitHub，失败后尝试 ghfast.top、gh-proxy.com。镜像可见公开文件地址及 IP。应用核验包名、版本和签名，下次打开时调用系统安装程序。系统可能要求授权。回装后如果仍启用自动检查，应用可能再次升级。

## 构建、测试与发布

电视端使用 JDK 17，手机和平板端使用 JDK 21。两端的 `common` 模块都编译 [core](core) 子模块锁定的同一份源码。请在对应的 JDK 环境下分别执行构建命令。已有克隆拉取更新后，在仓库根目录执行 `git submodule update --init --recursive` 获取字幕组件和播放器依赖。

```sh
git clone --recurse-submodules https://github.com/GwenMaxineStacy/DualTube.git
cd DualTube
(cd tv && ./gradlew clean :smarttubetv:assembleStstableRelease)
(cd mobile && ./gradlew clean :smarttubetv:assembleStmobileRelease)
```

在仓库根目录分别运行两端的共享字幕测试。

```sh
(cd tv && ./gradlew clean :common:testStbetaDebugUnitTest --tests "*captions.*")
(cd mobile && ./gradlew clean :common:testDebugUnitTest --tests "*captions.*")
```

发布时同步提高两个 `smarttubetv/build.gradle` 的三段式 `versionName`，保留 `versionCode`。向 [history.json](history.json) 追加每个包名记录，保留所有旧记录。手动运行 [签名工作流](.github/workflows/signed-release.yml)，验证 APK 后将四个文件、累计清单和 SHA256SUMS 附到对应的 `v主.次.补丁` Release 并设为 Latest。

## 致谢与许可

- [电视端](tv/README.md) 源自 [SmartTube](https://github.com/yuliskov/SmartTube)，保留[电视许可](tv/LICENSE)。
- [触屏端](mobile/README.md) 源自 [NewTube](https://github.com/aleixrodriala/newtube)，保留[触屏许可](mobile/LICENSE)和[第三方声明](mobile/THIRD_PARTY_NOTICES.md)。
- [共用字幕模块](https://github.com/GwenMaxineStacy/AISubtitleCore) 参考 Read Frog 的字幕行为，使用独立的 Android 实现。
