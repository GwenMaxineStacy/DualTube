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

### 长视频字幕

两端将当前字幕轨道分页写入应用私有目录。每页最多覆盖 60 秒内开始的 256 条原文，合计不超过 32,768 个 UTF-16 码元。播放窗口保留上一页、当前页及后续最多四页。跳转时按时间索引定位，字幕列表可查看窗口外的原文。切换轨道或结束字幕会话时释放临时文件，翻译缓存另行保留。

这些上限针对播放窗口中的原文。时间索引、正在处理的翻译和读缓存另外占用内存。首次解析轨道和生成完整语境摘要时仍会短暂加载全文。SRT 导出按批次写入临时文件，完成后再保存到下载目录。

## 通过 ADB 设置 AI

在仓库根目录用 PowerShell 执行一条命令，替换设备、接口和模型。`-App` 支持 `tv`、`tv.beta`、`mobile` 和 `mobile.debug`。需要安装包含该接口的版本。

```powershell
.\tools\Set-DualTubeAI.ps1 -Device '设备序列号' -App tv.beta -Protocol chat -Base 'https://example.org/v1' -Model '模型名' -Key $env:DUALTUBE_AI_KEY -Target '简体中文' -Timeout 20 -Headers @{'X-Project'='example'}
```

`-Protocol` 可选 `chat`（默认 OpenAI Chat Completions）、`responses`（OpenAI Responses）、`claude`（Anthropic Messages）、`gemini`（Google Gemini）。基址应含版本路径，如 `/v1` 或 Gemini 的 `/v1beta`。应用按协议自动添加鉴权和请求路径。`-Headers` 可增加自定义请求头，省略时清除旧请求头。`-Target` 和 `-Timeout` 可省略以保留原值，基础超时范围为 5 到 180 秒。

未设置环境变量时请省略 `-Key`，按提示隐藏输入。无鉴权服务可显式传 `-Key ''`。避免把真实密钥直接写入命令历史。脚本通过标准输入传输 JSON，覆盖服务配置，保留字幕开关。仅允许已授权的 ADB shell 写入。保存成功不代表服务已通过联网验证。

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
