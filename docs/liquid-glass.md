# DualTube 液态玻璃 UI 技术与设计调研

调研日期为 2026 年 12 月 27 日。本文基于 [DualTube v1.0.4 的源码快照](https://github.com/GwenMaxineStacy/DualTube/tree/d87288a9e00036a4adbfb428b92adcf9c0a2a17e)，文中的行号和界面描述对应这一版本。

本文面向 DualTube 的电视端和移动端，涵盖现有应用界面、播放器、字幕、弹层、平板布局和系统交互边界。文中的实现方案、设计数值、性能预算和发布计划均为建议，尚未实施或经过实机测试。

主要章节包括[液态玻璃的视觉设计规格](#三液态玻璃的视觉设计规格) · [完整页面及组件覆盖清单](#四完整页面及组件覆盖清单) · [播放器及视频表面的技术边界](#五播放器及视频表面的技术边界) · [字幕](#六字幕双语翻译评论及覆盖层) · [跨 Android API 与 GPU 的实现策略](#八跨-android-api-与-gpu-的实现策略) · [建议代码改动路径与示例](#九建议代码改动路径与示例) · [性能预算及验证方法](#十一性能预算及验证方法) · [实施路线与回滚策略](#十二实施路线与回滚策略) · [验收矩阵](#十三验收矩阵) · [需要产品方决定的权衡](#十四需要产品方决定的权衡)。

## 一、结论与推荐方案

建议优先把**导航、焦点、播放控制和弹层**做成液态玻璃。视频、封面、字幕和长文本保持清晰。通过统一的色彩、圆角、光照、间距和交互反馈，让这些内容也属于同一套设计。

两端可以沿用 Android View、XML、Leanback、Material Components 和当前播放引擎。建议第一阶段保留现有界面框架、视频输出方式和最低 Android 版本。

最值得优先解决的六件事如下。

1. **统一两端视觉语言**。电视强调远距离可读性和遥控器焦点，手机强调触摸反馈与空间利用，平板沿用现有双栏能力。统一材质和状态规则，保留各端原生交互。
2. **让玻璃有真实的背景**。电视端现有 `UriBackgroundManager.setBackgroundFrom(Video)` 是空实现。移动端信息流受约束，默认停在底部导航上方。直接增加透明度往往只能看到纯色背景。两端都需要先处理背景与内容层次。依据见 `T/ui/common/UriBackgroundManager.java:63-65` 和 `MR/layout/activity_mobile_browse.xml:101-107`。
3. **播放器先做高质量模拟玻璃**。电视存在 `SurfaceView`、`TextureView` 和动态切换路径，手机存在持久纹理、迷你播放器交接及 HDR 专用输出路径。视频区域的实时采样必须作为单独的可关闭实验。依据见第五节。
4. **把 API 37 和 37.2 分开处理**。Android API 37 已提供 `SurfaceView.setBlurRegions()`，可对视频表面指定区域做模糊。SDK 37.2 新增 `View.setBackdropRenderEffect()`，可处理普通视图后方的绘制内容。两者能力、编译条件和适用场景不同。[SurfaceView API 37 差异](https://developer.android.com/sdk/api_diff/37/changes/android.view.SurfaceView) · [View SDK 37.2 差异](https://developer.android.com/sdk/api_diff/37.2/changes/android.view.View)
5. **保护字幕的现有语义**。项目已有双语字幕、译文遮蔽、遥控器揭示、触摸揭示、字幕样式编辑等独立逻辑。装饰性玻璃不得改变这些功能。依据见第六节。
6. **提供一键恢复经典界面**。把外观、效果强度和播放表面设置分开。低端电视、节能模式、高温状态和高对比度需求可以独立降级。

Apple 的材料规范将 Liquid Glass 定位于浮在内容之上的操作与导航层，建议避免在内容列表中反复堆叠多层玻璃。Android TV 则把焦点作为遥控器交互的核心。这两条原则适合共同指导 DualTube 的改造。[Apple HIG Materials](https://developer.apple.com/design/human-interface-guidelines/materials) · [Apple WWDC25 Meet Liquid Glass](https://developer.apple.com/videos/play/wwdc2025/219/) · [Android TV Focus system](https://developer.android.com/design/ui/tv/guides/styles/focus-system)

## 二、源码基线及现有架构

### 2.1 查阅边界与路径约定

本次通过只读 Git 对象查询核对提交、源码及子模块指针，未使用工作区中可能存在的未提交代码作为产品事实。

以下缩写均表示相对于 DualTube 仓库根目录的真实路径。后续行号对应上述 Git 基线，子模块文件对应基线记录的子模块提交。

```text
T   = tv/smarttubetv/src/main/java/com/liskovsoft/smartyoutubetv2/tv
TR  = tv/smarttubetv/src/main/res
TC  = tv/common/src/main/java/com/liskovsoft/smartyoutubetv2/common
TL  = tv/leanback-1.0.0/src/main/java/androidx/leanback
TLR = tv/leanback-1.0.0/src/main/res

M   = mobile/smarttubetv/src/stmobile/java/com/newtube/mobile
MR  = mobile/smarttubetv/src/stmobile/res
MC  = mobile/common/src/main/java/com/liskovsoft/smartyoutubetv2/common
MT  = mobile/smarttubetv/src/test/java/com/newtube/mobile/ui

C   = core/src/main/java/com/liskovsoft/smartyoutubetv2/common/captions
```

已核对的重要 Git 子模块指针如下。

- `core` 对应 `b53d275f6ba88cf595eb73c0fb6012409d0a46fd`。
- `tv/SharedModules` 对应 `3ba376dd50714984705314680d9a28a24c06a96d`。
- `mobile/SharedModules` 对应 `252138054d130b19de9826e45592cfb893f44f86`。

两端的 `settings.gradle` 都包含优先读取上级目录共享模块的逻辑，实际构建还可能受到外部模块路径影响。本文报告的是所核对 Git 对象的声明配置，未运行 Gradle 获取最终生效配置。依据见 `tv/settings.gradle:6-18`、`mobile/settings.gradle:8-15`、`tv/common/build.gradle:4`、`mobile/common/build.gradle:3` 和 `core/core.gradle:1-3`。

### 2.2 电视端现状

- 应用采用 Activity、Fragment、Presenter、XML 和本地修改的 Leanback，播放依赖本地 ExoPlayer 工程。见 `tv/build.gradle:60-68`、`tv/smarttubetv/build.gradle:186-205,228`。
- 基线共享常量声明 `minSdkVersion = 17`、`compileSdkVersion = 34`。`stfdroid` 将最低版本单独设为 21，三个产品变体的目标 SDK 在应用构建文件中设为编译 SDK。见 `tv/SharedModules/constants.gradle:5,22-23`、`tv/smarttubetv/build.gradle:50-59,161-180`。
- 页面注册集中在 `T/ui/main/MainApplication.java:109-121`。应用 Manifest 覆盖浏览、播放器、频道、搜索、登录、添加设备、网页及多种启动入口。见 `tv/smarttubetv/src/main/AndroidManifest.xml:156-231,238-318`。
- 基础主题分为浏览、播放、设置及引导，并有多种颜色和 OLED 派生主题。见 `TR/values/styles.xml:28-103,108-207`。
- 主题由 `MainUIData.ColorScheme` 等现有偏好控制。见 `TC/prefs/MainUIData.java:204-214,376-418,434,479-497`、`TC/app/presenters/settings/MainUISettingsPresenter.java:52,91-107`。

电视端需要同时处理资源主题、运行时 `setBackgroundColor()`、Leanback 内部创建的视图、Presenter 绑定和各类焦点状态。只改 `colors.xml` 会遗漏运行时设置的背景。

### 2.3 移动端现状

- 移动应用实际触摸界面位于 `src/stmobile`，主模块包名与原工程存在历史关系。页面映射见 `M/MobileMainApplication.java:972-1007`。
- 采用 Material Components DayNight 主题、Android View、RecyclerView、BottomSheetDialog 和自定义播放器界面。见 `MR/values/styles_mobile.xml:26-81,139-176,233-276`、`mobile/smarttubetv/build.gradle:338-350,375-393`。
- 基线共享常量声明最低 API 24、编译和目标 API 37、Material Components 1.14.0、Media3 1.10.1。见 `mobile/SharedModules/constants.gradle:4,22-23,53,57` 和 `mobile/smarttubetv/build.gradle:154-162,288-289`。
- 存在系统、浅色、深色和纯黑相关设置，以及部分页面的原地换色机制。见 `M/ui/settings/AppPages.java:59-68`、`M/ui/common/ThemeMode.java:159-186,206-222,282-301`。
- 移动界面已具备导航轨道、响应式网格、设置双栏、播放列表侧栏和播放器分栏。见 `M/ui/common/MobileGrid.java:33-52`、`M/ui/browse/MobileBrowseActivity.java:946-949`、`M/ui/settings/MobileSettingsActivity.java:83-88`、`M/ui/channel/MobileChannelUploadsActivity.java:177-192`、`M/ui/playback/MobilePlaybackActivity.java:1107-1146`。

建议在已有触摸界面、主题和响应式布局上统一材质，保留换色、播放器交接和多窗口适配。

### 2.4 建议保留的架构边界

建议两端共享设计规格、颜色语义、材质算法、能力判定规则和测试样例，各自保留界面适配代码。

```text
共同设计规范
    ├─ 颜色、透明度、边缘光、间距、圆角与动效
    ├─ 可读性和性能降级规则
    └─ 同一组视觉验收场景
             │
    ┌────────┴─────────┐
电视 View 适配层        移动 View 适配层
    │                    │
Leanback Presenter       Material / RecyclerView
播放器控制行              BottomSheet / Popup
遥控器焦点                触摸 / 平板 / 迷你播放器
    │                    │
    └────稳定播放和字幕接口────┘
```

首轮建议在两个应用模块内分别实现轻量适配器。若后续需要抽出公共绘制算法，再建立独立的 Android UI 库。当前 `core` 主要接入字幕、媒体策略等代码，见 `core/core.gradle:1-3` 和第六节中的源码，不建议直接把主题资源和高版本图形 API 混入该模块。

### 2.5 从历史截图提取的验收场景

以下四组场景来自 800 × 500 的历史截图，可用于复现布局和焦点问题。仅历史版本弹窗显示了 “DualTube MOD 1.0.0”，其余截图的版本未知。验证 1.0.4 的布局时仍需重新采集画面。

1. **电视导航与设置网格**。打开侧栏，把焦点移到“设置”，再向右进入网格并移动到最后一行。侧栏展开时整列共用一块玻璃。收起时搜索和账户按钮要给放大的首行卡片留出空间。栏目选中标记可以保留，明亮的焦点外框只跟随当前操作。
2. **电视多层弹窗**。从设置网格进入“关于”，再打开历史版本列表。截图中网格、右侧面板和中央弹窗同时可见。建议仅让最上层弹窗保留高光，下面的面板压暗并暂停动画，避免两层背景模糊。连续按两次返回，检查焦点依次回到触发选项和“关于”卡片。
3. **移动端宽屏首页**。历史截图中，左侧是导航轨，右侧是三列封面，顶部有投屏与搜索。先试一条共享玻璃导航轨和一组右上角操作按钮。快速滚动时封面仍然清晰，首列标题、菜单和选中指示不能被遮挡。切换窄屏后，再检查底部导航与迷你播放器的间距。
4. **无画面的播放器**。历史截图包含需要登录的播放失败状态。用同样的空白或暗色画面检查提示、字幕入口、进度条与重试键。背景不可采样时，依靠深色底板和清晰轮廓保证可读性，不再叠加整屏暗化。

当前代码中的页面入口见第四节，播放表面和错误状态处理见第五节与第十三节。

## 三、液态玻璃的视觉设计规格

以下设计参数用于首轮试验，取值可根据设备实测结果调整。

### 3.1 视觉目标

推荐先用同一个场景检验两端的设计。电视端的焦点从侧栏进入视频卡片，背景在焦点稳定后取自已加载的封面，卡片出现一圈清晰的亮边。手机上滑动同一批封面，内容从底部悬浮导航后方经过，切换栏目时选中底板短距离滑动。两端打开画质菜单后，玻璃加厚，选中项和正在操作的项目分别可辨。菜单收起后，视频和字幕立即回到原本的显示状态。

这组场景可以同时暴露三类问题。底板透明却没有可见背景、发亮的选中态掩盖焦点，以及为了模糊视频而干扰播放。试点应先排除这些问题，再决定是否投入实时折射。

采用克制的中性玻璃，保持视频和封面颜色具有主导地位。玻璃的存在感主要来自边缘光、背景深浅变化、层间距离和交互响应。

建议建立五种材质角色。

| 材质角色 | 使用场景 | 初始建议 |
|---|---|---|
| 内容底面 | 信息流、长列表、设置正文、视频说明 | 稳定纯色或弱渐变，允许封面原色完整显示 |
| 常规玻璃 | 侧导航、底导航、工具栏、一般选项面板 | 中高不透明度，细边缘光，背景有条件模糊 |
| 媒体玻璃 | 视频播放按钮、音量与亮度提示、临时操作 | 深色局部遮罩、白色高对比符号，减少占屏 |
| 厚玻璃 | 登录、设置、编辑、更新、评论与确认弹层 | 更高不透明度，限制背景干扰，长文本区接近实色 |
| 焦点和触摸反馈 | 遥控器焦点、手指按下、选中标签、滑块 | 随交互改变边框、表面亮度及局部高光 |

Apple 对 Regular 和 Clear 两种玻璃提出了不同使用条件。Clear 适合富媒体背景、可以局部压暗内容且前景足够醒目的场景。建议完整面板使用常规玻璃，播放器局部控制使用媒体玻璃，同一区域避免多层透明材质相互叠加。[Apple WWDC25 材质与可读性说明](https://developer.apple.com/videos/play/wwdc2025/219/?time=544)

### 3.2 颜色和材质参数

| 设计变量 | 深色 | 浅色 | 纯黑与 OLED |
|---|---|---|---|
| 页面底色 | `#0B1019` | `#F2F5FA` | `#000000` |
| 常规玻璃基色 | `#101722`，78% 不透明 | `#F4F8FF`，82% 不透明 | `#090B0F`，92% 不透明 |
| 厚玻璃基色 | `#101722`，92% 至 97% | `#F4F8FF`，94% 至 98% | `#090B0F`，96% 至 100% |
| 主文字 | `#F7FAFF` | `#101722` | `#FAFAFA` |
| 次文字 | `#D4DFEF` | `#344253` | `#D6D6D6` |
| 辅助强调色 | `#84E5FF` | `#00677A` | `#84E5FF` |
| 媒体玻璃 | `#090F19`，70% 起，白色文字 | 同深色 | 同深色 |
| 上缘光 | 白色 22% 至 38% | 白色 60% 至 80% | 白色 15% 至 28% |
| 下缘线 | 白色 6% 至 12% | 黑色 8% 至 14% | 白色 8% 至 14% |
| 外部阴影 | 黑色 20% 至 32% | 黑色 10% 至 18% | 尽量减少 |

建议把品牌强调色留给播放进度、重要状态和主操作。玻璃整体保持中性，减少大面积高饱和彩色覆盖。

**可读性预估**

使用 WCAG 2.2 的 sRGB 相对亮度公式，以普通 8 位 RGB 通道进行简单透明度合成，再计算对比度，获得下列设计初筛结果。这里没有模拟 HDR、实际 GPU 混合色域、动态高光或视频内容。

| 测试组合 | 简单合成后背景 | 估算对比度 |
|---|---|---:|
| 深色玻璃覆盖白色，主文字 | `#454A53` | 8.51∶1 |
| 深色玻璃覆盖白色，次文字 | `#454A53` | 6.62∶1 |
| 浅色玻璃覆盖黑色，主文字 | `#C8CBD1` | 11.06∶1 |
| 浅色玻璃覆盖黑色，次文字 | `#C8CBD1` | 6.30∶1 |
| 媒体玻璃覆盖白色，白色文字 | `#53575E` | 7.26∶1 |
| 深色玻璃覆盖白色，辅助强调色 | `#454A53` | 6.21∶1 |
| 浅色玻璃覆盖黑色，辅助强调色 | `#C8CBD1` | 4.01∶1 |

浅色强调色的最后一项不满足小号正文 4.5∶1 的建议目标，因此应限定在图标、大号标签或轮廓上，正文继续使用主文字色。公式依据见 [WCAG 2.2 相对亮度与对比度定义](https://www.w3.org/TR/WCAG22/#dfn-relative-luminance) 和 [Android 无障碍设计指南](https://developer.android.com/guide/topics/ui/accessibility/apps)。

### 3.3 尺寸和动效

| 项目 | 电视建议 | 手机建议 | 平板建议 |
|---|---|---|---|
| 主导航圆角 | 20–28dp | 24–32dp | 24–32dp |
| 视频封面圆角 | 10–14dp | 12–16dp | 14–18dp |
| 厚面板圆角 | 18–24dp | 24–32dp | 24–32dp |
| 玻璃边缘线 | 1–1.5dp | 0.75–1dp | 1dp |
| 焦点外框 | 2–3dp，必要时双层 | 键盘及辅助焦点 2dp | 键盘及辅助焦点 2dp |
| 组件间距 | 12–20dp | 8–16dp | 12–20dp |
| 文字 | 主标题 22–28sp，内容 16–20sp | 标题 20–24sp，正文 14–16sp | 标题 22–26sp，正文 15–17sp |
| 局部背景模糊 | 8–16dp 起 | 10–20dp 起 | 12–20dp 起 |
| 边缘折射偏移 | 1–3dp | 1–2.5dp | 1–3dp |
| 按下响应 | 65–100ms | 60–90ms | 60–100ms |
| 焦点或选中移动 | 110–160ms | 140–200ms | 140–200ms |
| 弹层进出 | 160–220ms | 180–260ms | 180–260ms |

这些参数适合作为第一轮视觉试验范围。电视需要根据用户当前 UI 缩放和卡片缩放设置重新核对实际占用。玻璃效果的图形 API 参数通常采用像素，应用时应从 dp 按当前显示密度换算。

**动效原则**。

- 焦点改变时更新轮廓和亮度，允许边缘高光短暂位移。
- 触摸按下时让高光靠近触点，松手后回到稳定状态。
- 面板展开时通过圆角、厚度和透明度变化表达层次。
- 避免持续漂移、自动闪光、整屏光流和随视频每帧变色。
- 控件完全隐藏后停止所有玻璃绘制动画。
- 动画缩放被关闭或应用内启用减少动态效果后，直接切换清晰的静态状态。

Android 的 `ValueAnimator.areAnimatorsEnabled()` 从 API 26 可用于读取系统动画是否启用。更低版本仍需应用自己的可关闭策略。[ValueAnimator 官方参考](https://developer.android.com/reference/android/animation/ValueAnimator#areAnimatorsEnabled())

### 3.4 电视首页示意

```text
┌─────────────────────────────────────────────────────────────────┐
│                 低对比度背景与封面色彩                           │
│                                                                 │
│  ╭────────────╮        推荐                 ╭────────────────╮  │
│  │   账户      │                             │ 搜索  账户  时间 │  │
│  │             │        ┏━━━━━━━━━━┓         ╰────────────────╯  │
│  │  ● 首页     │        ┃  焦点封面  ┃  [视频封面]  [视频封面]    │
│  │    订阅     │        ┗━━━━━━━━━━┛                              │
│  │    Shorts   │        标题与作者       标题        标题          │
│  │    历史     │                                                  │
│  │    播放列表 │        继续观看                                    │
│  │    设置     │        [视频封面]  [视频封面]  [视频封面]          │
│  ╰────────────╯                                                  │
│                                                                 │
└─────────────────────────────────────────────────────────────────┘
```

左侧导航和上方工具栏为主要玻璃区域。封面本体保持原图，进入焦点时出现清晰边框和轻微放大。卡片下方可使用稳定底面，避免所有缩略图各自申请独立模糊层。

### 3.5 手机首页示意

```text
╭────────────────────────────────╮
│ 状态栏安全区域                   │
│ ╭────────────────────────────╮ │
│ │ DualTube       投屏   搜索  │ │
│ ╰────────────────────────────╯ │
│                                │
│ ┌────────────────────────────┐ │
│ │                            │ │
│ │          视频封面           │ │
│ │                   12:35    │ │
│ └────────────────────────────┘ │
│ 头像  视频标题                 ⋮ │
│       作者与观看信息             │
│                                │
│ ┌────────────────────────────┐ │
│ │          下一条封面         │ │
│ └────────────────────────────┘ │
│           ╭──────────────────╮ │
│           │ 迷你画面  播放  × │ │
│           ╰──────────────────╯ │
│ ╭────────────────────────────╮ │
│ │ 首页   订阅   历史   下载  我的 │ │
│ ╰────────────────────────────╯ │
│ 手势导航安全区域                 │
╰────────────────────────────────╯
```

底部导航可采用浮动圆角轮廓。建议让列表在视觉上延伸到导航背后，同时通过列表底部内边距保证最后一项可以完整滚动到可见区。迷你播放器与底导航之间保持独立的触摸边界。

导航具体项目仍按现有动态选择机制生成。图中展示的是 `MobileBrowseActivity` 的优先项目和个人入口，见 `M/ui/browse/MobileBrowseActivity.java:132-143,1701-1739,1817-1837`。

### 3.6 平板与播放示意

```text
╭────────────────────────────────────────────────────────────────╮
│ ╭──────╮  ╭────────────────────────────╮ ╭───────────────────╮ │
│ │ 首页 │  │                            │ │ 标题与频道         │ │
│ │ 订阅 │  │          视频区域           │ │                   │ │
│ │ 历史 │  │                            │ │ 操作与简介         │ │
│ │ 下载 │  │      字幕安全区域           │ │ 评论 / 队列 / 推荐 │ │
│ │ 我的 │  │ ╭────────────────────────╮ │ │                   │ │
│ │      │  │ │ 播放  进度  音轨  全屏 │ │ │ 可独立滚动         │ │
│ ╰──────╯  │ ╰────────────────────────╯ │ ╰───────────────────╯ │
│           ╰────────────────────────────╯                       │
╰────────────────────────────────────────────────────────────────╯
```

这是建议的设计语言示意。当前播放页已实现视频与详情分栏，浏览页导航轨和播放页导航轨是否同时保留属于后续产品决策。本轮推荐保留现有页面导航结构，先完成播放器与详情区的材质统一。

## 四、完整页面及组件覆盖清单

下列每项的源码位置表示已核查的现有入口。改造列均为建议。

### 4.1 电视端

| 页面或组件 | 已核查入口 | 建议改动 |
|---|---|---|
| 启动、外部入口、快捷启动 | `T/ui/main/SplashActivity.java:15-22`，`T/ui/main/MainApplication.java:109-121`，`tv/smarttubetv/src/main/AndroidManifest.xml:238-318` | 保持启动路由，统一应用启动背景、图标和首屏底色，避免增加独立等待动画 |
| 主浏览容器 | `T/ui/browse/BrowseActivity.java:14-29`，`T/ui/browse/BrowseFragment.java:94-122,154-161,188-213` | 在根容器建立内容底面、导航玻璃与焦点层，保存头部选择及崩溃恢复逻辑 |
| 左侧导航栏 | `T/ui/mod/leanback/headers/ExtendedHeadersSupportFragment.java:26-76`，`T/presenter/IconHeaderItemPresenter.java:40-89`，`TR/layout/icon_header_item.xml:9-15` | 整列共享一块玻璃，焦点或当前栏目用单独实色强调，保留长按与菜单键 |
| 顶部标题、搜索、账户、语言、画中画入口 | `TR/layout/lb_browse_title.xml:17-21`，`TR/layout/lb_title_view.xml:26-91`，`TR/layout-ldrtl/lb_title_view.xml:20-81`，`TL/widget/TitleView.java:106` | 把相关操作组合成玻璃工具组，保留 RTL 对应布局和各自焦点 |
| 首页及分类行 | `TC/app/presenters/BrowsePresenter.java:189-211`，`T/ui/browse/BrowseSectionFragmentFactory.java:64-80`，`T/ui/browse/video/MultipleRowsFragment.java:61-98` | 用一套行标题、间距、卡片与焦点规范覆盖全部行类型 |
| 普通网格与 Shorts | `T/ui/browse/video/VideoGridFragment.java:57,92,282`，`T/ui/browse/video/ShortsGridFragment.java:3` | 保持横竖封面差异，玻璃集中于角标、操作和焦点，不改变封面宽高比 |
| 双网格、频道列表、搜索入口 | `T/ui/browse/video/MultiVideoGridFragment.java:63-64,217-233`，`TR/layout/fragment_multi_grid.xml:9-27` | 左栏为稳定导航底面，右栏为内容面，明确两栏间的水平焦点返回路径 |
| 视频卡片 | `T/presenter/VideoCardPresenter.java:48-106,120-187`，`T/ui/widgets/complexcardview/ComplexImageCardView.java:15,94-128`，`TL/widget/ImageCardView.java:170-214` | 统一封面圆角、标题、进度、角标和选中轮廓，替换绑定时直接写入的背景色 |
| 卡片动态预览 | `T/ui/widgets/complexcardview/ComplexImageView.java:134-189,201-215` | 预览播放和封面加载期间关闭卡片局部采样，不把预览播放器再复制为玻璃输入 |
| 频道卡片和设置卡片 | `T/presenter/ChannelCardPresenter.java:40-124`，`T/presenter/SettingsCardPresenter.java:26-55` | 统一卡片状态，区分新内容标记、当前选中与实际焦点 |
| 频道主页 | `T/ui/channel/ChannelFragment.java:19,97`，`TR/layout/fragment_channel.xml:4` | 沿用多行组件，频道标题和操作区使用较厚玻璃 |
| 频道上传和列表内容 | `T/ui/channeluploads/ChannelUploadsFragment.java:15,35,62-63`，`TR/layout/fragment_channel_uploads.xml:4` | 沿用普通网格的焦点、加载、错误和返回规则 |
| 搜索、搜索标签和语音 | `T/ui/search/tags/SearchTagsFragment.java:60-61,321`，`T/ui/search/tags/vineyard/SearchTagsFragmentBase.java:67,312`，`T/ui/mod/leanback/search/SearchSupportFragment.java:310-313,762-768`，`TR/layout/lb_search_bar.xml:21-99` | 搜索框为厚玻璃，标签为轻量实色胶囊，输入、录音、无结果和错误有明确区别 |
| 设置首页 | `TC/misc/AppDataSourceManager.java:41-76`，`T/ui/browse/settings/SettingsGridFragment.java:71-80,101-134` | 一套卡片覆盖账户、遥控、语言、通用、界面、播放器、自动刷新率、字幕、搜索、内容过滤、DeArrow、备份和关于入口 |
| 通用设置与操作菜单 | `T/ui/dialogs/AppDialogActivity.java:29-43`，`T/ui/dialogs/AppDialogFragment.java:297-335`，`TR/layout/leanback_preference_fragment.xml:23-41`，`TR/layout/leanback_preference.xml:19-66` | 使用统一厚玻璃面板，保留 Preference 的文字、摘要、复选、单选和状态说明 |
| 多选、单选列表 | `T/ui/dialogs/other/RadioListPreferenceDialogFragment.java:39-44`，`T/ui/dialogs/other/StringListPreferenceDialogFragment.java:37-60` | 仅对面板使用玻璃，条目采用明确的选中标记、焦点和禁用状态 |
| 评论与聊天弹层 | `T/ui/dialogs/other/CommentsPreferenceDialogFragment.java:74-75,172-174`，`T/ui/dialogs/other/ChatPreferenceDialogFragment.java:50-51,74`，`TR/layout/chat_preference_fragment.xml:5-54` | 长文本背景接近实色，保留滚动、链接焦点、输入和关闭操作 |
| 登录及设备配对 | `T/ui/signin/SignInFragment.java:56-105`，`T/ui/adddevice/AddDeviceFragment.java:43-64`，`TR/values/styles.xml:72-82` | 引导面板使用厚玻璃，验证码、二维码和链接区域使用稳定高对比底色 |
| 内嵌网页 | `T/ui/webbrowser/WebBrowserFragment.java:31-64` | 允许修改外部容器和应用控制区，保持网页内容自身样式与可操作性 |
| 空页面、错误与重试 | `T/ui/browse/dialog/ErrorDialogFragment.java:20`，`T/ui/mod/fragments/ErrorSupportFragment.java:128-170`，`T/ui/browse/BrowseFragment.java:252-257` | 单一说明面板，焦点优先落在重试或返回，避免错误状态仍显示高强度动态光效 |
| 加载项和搜索标签卡 | `T/ui/widgets/vineyard/LoadingCardView.java:40`，`T/ui/widgets/vineyard/TagCardView.java:36`，`T/adapter/vineyard/PaginationAdapter.java:38` | 轻量加载状态，禁止每个占位项独立实时模糊 |
| 播放器、控制行、进度、预览、聊天及调试 | `T/ui/playback/PlaybackActivity.java:40-54`，`T/ui/playback/PlaybackFragment.java:189-193,515-565,940`，`TR/layout/lb_playback_fragment.xml:8-117` | 详见第五节 |
| 工具提示 | `T/ui/mod/leanback/playerglue/tooltips/TooltipPopup.java:61-62`，`TR/layout/abc_tooltip.xml` | 采用小尺寸厚玻璃或实色底面，保证文字对比度，不捕获焦点 |
| 画中画切换 | `T/ui/playback/PlaybackActivity.java:139-148,250-253`，`T/ui/playback/PlaybackFragment.java:1633-1658` | 进入 PiP 清理玻璃、聊天和普通控制层，退出后按原状态恢复 |
| 字幕首次引导、字幕设置及编辑 | `T/ui/browse/BrowseActivity.java:18`，`TC/app/presenters/settings/SubtitleSettingsPresenter.java:26`，`tv/common/src/main/AndroidManifest.xml:36` | 单独覆盖共享字幕页面，详见第六节 |

电视栏目映射中还包括热门、儿童、体育、直播、我的视频、游戏、新闻、音乐、频道上传、订阅、历史、屏蔽频道、播放列表、通知及播放队列等。上述清单按实际渲染组件归并，栏目是否出现仍由应用的现有设置、账号和数据决定。依据见 `TC/app/presenters/BrowsePresenter.java:189-211`。

### 4.2 电视端特别需要解决的运行时覆盖

**导航背景**

`BrowseFragment` 调用 `setBrandColor()`，本地 Leanback 会继续对 Header 列表调用 `setBackgroundColor()`。因此调色资源可能被后续运行时代码覆盖。见 `T/ui/browse/BrowseFragment.java:191-205`、`TL/app/BrowseSupportFragment.java:779-784,1289-1308`、`TL/app/HeadersSupportFragment.java:162-173,244-249`。

建议优先在 `ExtendedHeadersSupportFragment` 或应用层的导航容器完成材质安装，让列表自身透明。检查主题重设与 Fragment 重建时的执行顺序，必要时为本地 Leanback 增加兼容的背景设置入口。

**焦点缩放**

项目现有 `FOCUS_ZOOM_FACTOR` 使用 `ZOOM_FACTOR_SMALL`，本地 Leanback 中该值对应 `110%`，现有 dimmer 为关闭状态。见 `T/util/ViewUtil.java:35-40`、`TL/widget/FocusHighlightHelper.java:46-47`、`TLR/values/values.xml:866`。

新材质不应在已有 1.10 倍缩放之上再叠加一次 1.10 倍。建议第一轮复用系统现有缩放，只增加描边与亮度反馈。若试验发现裁切或相邻卡片遮挡，再分别比较 1.025、1.05 和 1.10 三档。

**弹层透明度**

`ViewUtil.enableTransparentDialog()` 会在运行时改写背景、条目和标题可见性，并跳过 API 19 及以下。`MainApplication` 对指定 API 26 设备选择不透明 Activity。见 `T/util/ViewUtil.java:181-212`、`T/ui/dialogs/AppDialogFragment.java:318-325`、`T/ui/main/MainApplication.java:127-144`。

这些兼容路径必须保留。建议不透明兼容 Activity 使用视觉相同的实色厚板，继续保留可见边缘光与操作反馈。

### 4.3 移动端

| 页面或组件 | 已核查入口 | 建议改动 |
|---|---|---|
| 启动与外部链接路由 | `mobile/smarttubetv/src/main/java/com/liskovsoft/smartyoutubetv2/tv/ui/main/SplashActivity.java:15-29`，同目录 `IntentRouterActivity.java:9` | 保留现有路由，统一启动和下一页面之间的底色 |
| 应用主题及系统栏 | `M/ui/common/MobileActivity.java:60-87,147-214,404-448`，`M/ui/common/ThemeMode.java:159-222` | 安装统一材质能力与主题读取，维持 WindowInsets、状态栏图标和导航栏规则 |
| 首页顶部栏、搜索及投屏 | `M/ui/browse/BrowseTopBar.java:26-44`，`MR/layout/activity_mobile_browse.xml:41-110` | 将标题和操作合成视觉上的工具组，保留返回按钮和标题动态变化 |
| 底部导航及平板导航轨 | `M/ui/browse/MobileBrowseActivity.java:946-961,1701-1774,1817-1837`，`MR/layout/activity_mobile_browse.xml:15-29,369-384` | 让底导航与轨道共享玻璃材质和选中指示，保留动态重建和重选逻辑 |
| 首页、订阅、历史、下载及其他内容栏目 | `MC/app/presenters/BrowsePresenter.java:320-344`，`M/ui/browse/MobileBrowseActivity.java:132-143,1099-1128` | 统一内容间距、栏目标题、封面圆角、刷新及页面过渡，保留现有栏目映射 |
| 个人页面与账户 | `MR/layout/activity_mobile_browse.xml:183-269`，`M/ui/browse/MobileBrowseActivity.java:1011-1012,1128-1254`，`M/ui/browse/AccountsSheet.java:67-68,154-176` | 账户区域使用厚玻璃分组，列表行使用稳定底面，账户切换及删除确认保持清晰 |
| 视频和频道卡片 | `M/ui/browse/VideoCardAdapter.java:139-159,200-210,255-332,563`，`MR/layout/item_video_card.xml:11-130` | 保留封面、头像、进度与菜单的相对位置，处理复用、长按、下载和直播标识 |
| 加载、空页面、离线、重试 | `M/ui/browse/MobileBrowseActivity.java:352-381,1678-1691,2640-2657,2735-2750`，`M/ui/channel/PageLoadState.java:28`，`M/ui/channel/LoadMoreFailureAdapter.java:56-63` | 骨架屏使用轻量透明度动画，失败后明确重试和缓存状态 |
| 搜索及建议 | `M/ui/search/MobileSearchActivity.java:143-175,237,675-689,961-963`，`MR/layout/activity_mobile_search.xml:21-122` | 厚玻璃输入框，建议菜单与结果区分层，保留语音、清除、键盘和返回行为 |
| 频道主页 | `M/ui/channel/MobileChannelActivity.java:119,179,264,526`，`MR/layout/activity_mobile_channel.xml:13-103` | 频道工具栏和 Tab 使用统一常规玻璃，内容列表保持稳定 |
| 上传与播放列表 | `M/ui/channel/MobileChannelUploadsActivity.java:109,173-201,227`，`MR/layout/activity_mobile_channel_uploads.xml:22-129` | 保留普通列表头与宽屏侧栏切换，玻璃工具栏随已有标题淡入规则变化 |
| 应用通用弹窗 | `M/ui/dialog/MobileAppDialogActivity.java:207-213,348,395-419`，`M/ui/dialog/DialogRowAdapter.java:212-293`，`MR/layout/activity_mobile_app_dialog.xml:19-83` | 修改真实面板背景和遮罩，统一手柄、分隔、返回和选择状态 |
| Material BottomSheet | `MR/values/styles_mobile.xml:150-176,246-257`，`M/ui/common/MobileSheets.java:48-104,136-193,287-324` | 统一弹层形状和底色，保留高度上限、滚动预览、全屏系统栏和面板覆盖监听 |
| 设置主页及分类 | `M/ui/settings/MobileSettingsActivity.java:51,69-88,135`，`M/ui/settings/SettingsPages.java:38-53,75-95` | 分类和详情使用同一套底面，宽屏双栏中只给外层或选中项增加玻璃 |
| 设置条目、搜索、选择弹窗 | `M/ui/settings/SettingsAdapter.java:85-91`，`M/ui/settings/SettingsPageFragment.java:85,206-287`，`M/ui/settings/SettingsSearchFragment.java:62,237` | 覆盖开关、摘要、分隔线、说明、搜索结果和单选弹窗 |
| 登录和设备配对 | `MR/layout/activity_mobile_signin.xml:22-448`，`MR/layout/activity_mobile_adddevice.xml:14-117` | 登录码、等待、成功、重试和配对完成状态均使用高对比底面，避免换色重启流程 |
| 网页跳转 | `M/ui/webbrowser/MobileWebBrowserActivity.java:72-74` | 保留外部 `ACTION_VIEW` 路由，只统一跳转前的应用页面 |
| 更新及安装准备 | `M/ui/update/MobileUpdateActivity.java:162-175,351`，`MR/layout/sheet_mobile_update.xml:47-167` | 更新说明、进度和按钮使用厚玻璃，系统安装授权保持原生 |
| 下载选项和下载管理 | `M/downloads/DownloadPicker.java:130,159`，`M/ui/browse/MobileBrowseActivity.java:1397,1487`，`M/downloads/MobileDownloadService.java:169-230` | 下载选项复用应用菜单材质，进度区使用可读底面，系统通知单独适配 |
| 投屏选择、配对及音量 | `M/casting/CastPickerSheet.java:76-88,222-266`，`M/casting/CastVolumeOverlay.java:62`，`MR/layout/sheet_mobile_cast.xml:33-190` | 搜索设备、无结果、连接、替代路由和验证码有明确状态，音量反馈用小型媒体玻璃 |
| 播放器主体 | `M/ui/playback/MobilePlaybackActivity.java:472-500,683-696,3546-3576`，`MR/layout/activity_mobile_playback.xml:27-610` | 详见第五节 |
| 视频详情、频道、分享、下载及保存 | `MR/layout/activity_mobile_playback.xml:629-964`，`M/ui/playback/MobilePlaybackActivity.java:1050,8399-8410` | 统一操作胶囊，长描述使用稳定底色，分享调用仍交给系统 |
| 评论、回复及编辑 | `MR/layout/mobile_comments_panel.xml:16-190`，`M/ui/playback/CommentsPanel.java:1019-1033,1883-1890,1959`，`M/ui/playback/CommentComposer.java:81` | 面板与菜单采用同一厚玻璃，输入框和长评论增强不透明度，避免键盘遮挡 |
| 直播聊天 | `M/ui/playback/LiveChatSheet.java:78`，`MR/layout/sheet_mobile_live_chat.xml:33-71` | 列表底面保持稳定，聊天持续刷新时不重复生成模糊背景 |
| 章节 | `M/ui/playback/ChaptersSheet.java:53-54,90,127` | 统一面板，当前章节保留明确选中状态 |
| 画质、音轨、字幕、速度 | `M/ui/playback/MobilePlaybackActivity.java:7334-7343,7421-7431,7611-7635,7700-7711` | 复用选择列表规范，保留音轨与画质复用同一布局的实际路径 |
| 投屏远端控制 | `M/ui/playback/MobilePlaybackActivity.java:3294-3319,3348-3403`，`MR/layout/activity_mobile_playback.xml:476-596` | 远端播放状态面板与本地播放器共用操作语言，清晰标识正在控制的目标 |
| 播放队列、相关推荐 | `MR/layout/activity_mobile_playback.xml:1091-1197`，`M/ui/playback/RelatedVideoAdapter.java:130-197` | 内容列表与首页卡片一致，当前播放项目使用独立文字、图标和底面 |
| 迷你播放器 | `MR/layout/mobile_mini_player_overlay.xml:7-67`，`M/ui/playback/MobileMiniPlayerController.java:64,313,355-357`，`M/ui/playback/MiniCardSwipe.java:32-64` | 只装饰外框、关闭和播放按钮，保留画面交接、横向滑走及内容避让 |
| Snackbar 与短消息 | `M/ui/common/MobileSnackbar.java:70-122,177-214,239-245` | 在应用持有的提示条中采用厚玻璃，确保操作按钮与无障碍提示正常 |
| AI 字幕设置与字幕工具 | `M/ui/settings/SettingsPages.java:47,75,132`，`mobile/smarttubetv/src/stmobile/java/com/liskovsoft/smartyoutubetv2/common/captions/MobileCaptionPages.java:62-66,93-137` | 与共享字幕界面一起覆盖，详见第六节 |

移动端的设置页面还定义了通用、信息流、标签管理、隐藏项目、菜单、隐私、播放、画质、AI 字幕、SponsorBlock、标记、DeArrow、备份、高级和关于等页面标识。适合通过 `SettingsPages`、`SettingsAdapter` 和 `SettingsPageFragment` 统一覆盖。见 `M/ui/settings/SettingsPages.java:38-53`。

### 4.4 两端公共和辅助界面

以下组件容易在主页面改造中遗漏。

| 组件 | 已核查入口 | 处理建议 |
|---|---|---|
| 普通文本输入弹窗 | `TC/utils/SimpleEditDialog.java:40-42`，`MC/utils/SimpleEditDialog.java:40-42` | 应用自己的标题、输入框、按钮和面板统一材质，键盘由系统控制 |
| 代理设置弹窗 | `TC/proxy/WebProxyDialog.java:169-171`，`MC/proxy/WebProxyDialog.java:173-175` | 使用高可读性厚面板，不采集输入内容作为玻璃纹理 |
| 应用内文件选择器 | `TC/utils/AppDialogUtil.java:967-988`，`MC/utils/AppDialogUtil.java:998-1019`，两端 `filepicker-lib/src/main/java/arte/programar/materialfile/ui/FilePickerActivity.java:60` 和同目录 `DirectoryFragment.java:64` | 应用内选择器可改工具栏、目录、条目和按钮，系统文件选择器另行处理 |
| 备份接收与恢复路由 | `TC/misc/BackupReceiverActivity.java:19-53`，`MC/misc/BackupReceiverActivity.java:19-53`，两端 `misc/BackupAndRestoreHelper.java:123` | 保留接收、跳转和结束逻辑，应用内确认面板统一材质 |
| 屏幕变暗 | `TC/misc/ScreensaverManager.java:69`，`MC/misc/ScreensaverManager.java:66` | 维持原有遮罩层级，进入变暗状态后停止装饰动画。移动端还应核查 `M/ui/common/MobileActivity.java:276` 的覆盖行为 |
| 统计与调试信息 | `TC/exoplayer/other/DebugInfoManager.java:98,289-294`，`M/player/Media3DebugInfoManager.java:75-80` | 采用稳定、接近实色的单一底板，保留原始统计字段和可读性 |

## 五、播放器及视频表面的技术边界

这是整个项目中风险最高、最需要单独验收的部分。

### 5.1 必须区分的五种效果

| 效果 | 实际处理内容 | 能否看到真实动态背景 | DualTube 推荐用途 |
|---|---|---|---|
| 模拟玻璃 | 渐变、透明度、描边、阴影和高光 | 背景可以透出，材质本身不重采样背景 | 所有版本的稳定基础层 |
| 背景图模糊 | 应用持有的封面、缓存缩略图或预生成背景 | 可以反映所提供的图像 | 首页、频道、导航和非视频弹层 |
| View 内容模糊 | 当前 View 或 RenderNode 的绘制结果 | 仅处理提供给该节点的内容 | 壁纸副本、专用背景层、受控的局部效果 |
| 系统窗口或表面模糊 | 系统管理的跨窗口背景，或特定 `SurfaceView` 区域 | 取决于 API、设备与系统状态 | 支持设备上的弹层和视频控制区域实验 |
| 实时折射 | 在可采样图像上改变采样坐标，并结合边缘光、色彩与模糊 | 取决于是否拥有正确的背景输入 | 高性能设备上的局部导航与浮动操作试验 |

从 API 31 起，`RenderEffect.createBlurEffect()` 可作用于目标 RenderNode 的内容。从 API 33 起，可使用 `RuntimeShader` 和 AGSL 处理传入着色器的内容。它们都要求明确正确的输入来源。[RenderEffect 官方参考](https://developer.android.com/reference/android/graphics/RenderEffect) · [RuntimeShader 官方参考](https://developer.android.com/reference/android/graphics/RuntimeShader) · [AGSL 在 Android 应用中的使用](https://developer.android.com/develop/ui/views/graphics/agsl/using-agsl)

### 5.2 电视端真实输出路径

电视播放器入口如下。

```text
PlaybackActivity
  └─ fragment_playback.xml
      └─ PlaybackFragment
          └─ SurfacePlaybackFragment
              ├─ SurfaceViewWrapper
              └─ TextureViewWrapper
```

具体条件见 `T/ui/playback/mod/surface/SurfacePlaybackFragment.java:36-50`。

- `PlayerTweaksData.isTextureViewEnabled()` 为真，或者已有视频旋转角度不为零时，创建 `TextureViewWrapper`。
- 其他情况创建 `SurfaceViewWrapper`。
- `TC/prefs/PlayerTweaksData.java:729-730` 的现有默认值还考虑 API 19 及更低版本。
- 在运行时旋转或翻转，如果原来使用 `SurfaceViewWrapper`，代码会移除原视图、创建 `TextureViewWrapper` 并调用 `restartEngine()`。见 `T/ui/playback/mod/surface/SurfacePlaybackFragment.java:105-138`。

因此，不建议通过切换视频表面来开关玻璃效果。当前代码已经证明某些表面切换会进入播放器重启路径。

实际播放布局需要重点处理以下区域。

- `TR/layout/lb_playback_fragment.xml:18-28` 的 `surface_root` 与 `leanback_subtitles`。
- 同文件 `35-58` 的直播聊天与播放器覆盖层。
- 同文件 `67-105` 的时间、结束时间、调试及双击操作层。
- 同文件 `111-117` 的背景和控制区。
- `TR/layout/lb_playback_transport_controls_row.xml:20-195` 的描述、预览缩略图、控制行、附加信息、进度条与时间。
- `T/ui/mod/leanback/playerglue/tweaks/PlaybackTransportRowPresenter.java:432-462,554-564,1040-1060` 的控件绑定及焦点处理。
- `T/ui/playback/other/VideoPlayerGlue.java:158-246` 的主副按钮、画质、字幕、播放队列等操作。
- `T/ui/playback/PlaybackFragment.java:189-193` 按建议列表和播放控制状态切换现有背景。
- `TR/drawable/player_background_controls.xml:5-11` 已经存在深色渐变遮罩。

**建议实现**。

第一阶段保留原有底部渐变作为可读性保障，在 `controls_dock`、`secondary_controls_dock`、时间和进度区域外增加少量局部媒体玻璃。把焦点反馈放在当前控件之上，保持进度条、预览和长按行为。

第二阶段让完整控制行与缩略图预览形成有层次的两块面板。显示建议列表时使用更厚背景，体现状态切换。

第三阶段才在 API 37 以上且电视编译工具链支持的设备上试验 `SurfaceView.setBlurRegions()`。初始只处理控制行覆盖区域，禁止整屏模糊。

### 5.3 移动端真实输出路径

移动端存在一个重要的历史注释与实现差异。

`MR/layout/activity_mobile_playback.xml:53-68` 描述了由应用管理的纹理与播放器容器。实际 `DoubleTapPlayerViewImpl` 从 `FrameLayout` 派生，内部创建 `AspectRatioFrameLayout` 和 `SubtitleView`，并不直接继承标准 Media3 `PlayerView`。见 `mobile/doubletapplayerview-media3/src/main/java/com/github/vkay94/dtpv3/DoubleTapPlayerViewImpl.kt:20-33,69-109`。

实际视频路径分为两类。

**常规视频路径**。

- `M/ui/playback/MobilePlaybackActivity.java:500,4879-4918` 创建应用管理的 `TextureView`、会话纹理及静帧容器。
- 同文件 `4922-4970` 负责纹理可用、复用、销毁和画面更新处理。
- `M/ui/playback/MobileMiniPlayerController.java:313,355-357` 处理迷你播放器中的静帧和纹理。
- `M/ui/playback/MiniPlayerBridge.java:224-234` 涉及纹理可用性及交接状态。

**HDR 与高动态范围路径**。

- `M/ui/playback/MobilePlaybackActivity.java:4710-4728,4750-4751` 监听轨道变化，通过 `RangePolicy.detect()` 判断选中视频轨道的范围。
- 同文件 `4731-4744` 创建 `mHdrSurface`，将原 `TextureView` 的透明度设为零，并将视频输出绑定到新 `SurfaceView`。退出该路径时恢复 `mSessionSurface`。
- `C/RangePolicy.java:9-10,33-59` 定义 SDR、Dolby Vision、PQ、HLG 及部分未知 HDR 的识别。

这意味着即使手机一般播放使用 TextureView，玻璃方案也必须支持实际使用 `SurfaceView` 的情况。

**建议接入位置**。

- `MR/layout/activity_mobile_playback.xml:80-98` 的 `mobile_controls_root`、顶部及底部遮罩。
- 同文件 `106-182` 的返回、标题、画质相关操作、投屏、字幕和更多。
- 同文件 `198-343` 的主播放按钮、时间行、全屏与进度条。
- 同文件 `351-461` 的章节、亮度音量、缓冲提示、消息和调试。
- 同文件 `476-610` 的投屏远端控制。
- `M/ui/playback/MobilePlaybackActivity.java:683-696,3546-3576` 的控件绑定与显示隐藏。
- `M/ui/playback/PlayerTimeBar.java:430,596` 的自绘进度和触摸。
- `M/ui/playback/WatchBackdropDrawable.java:35-49` 的页面和状态栏背景绘制。

建议播放器玻璃随现有 `showControlsInternal()`、`hideControls()` 变化。不要额外增加一套自动隐藏定时器。

### 5.4 为什么不能简单给播放器套一层模糊

Android 官方说明指出 `SurfaceView` 有独立的绘制表面，默认通过窗口的透明区域显示。对普通上层控件应用 `setRenderEffect()` 处理的是该控件自身的绘制结果。

`TextureView` 则把纹理纳入应用 UI 的 GPU 合成。它支持灵活的透明度和变换，但相对 `SurfaceView` 可能增加合成工作和其他视图重绘。[SurfaceView 官方参考](https://developer.android.com/reference/android/view/SurfaceView) · [AOSP TextureView 架构](https://source.android.com/docs/core/graphics/arch-tv) · [AOSP SurfaceView 架构](https://source.android.com/docs/core/graphics/arch-sv-glsv)

Media3 官方还列出 `SurfaceView` 在许多设备上的功耗、帧时序、HDR 输出和安全输出优势。部分 Android TV 设备的 UI 合成层分辨率小于显示分辨率，播放完整分辨率视频需要保留 `SurfaceView`。[Media3 Surface types](https://developer.android.com/media/media3/ui/surface)

由此得到以下工程建议。

- 不要对整个播放器根节点直接调用普通内容模糊，否则可能连按钮、字幕和文字一起被模糊。
- 不要对每个播放器按钮分别请求整张视频帧。
- 不要为液态玻璃强制把电视、HDR 视频或安全视频迁移到 TextureView。
- 不要以每帧 `PixelCopy` 或 `TextureView.getBitmap()` 作为常规背景来源。
- 已存在的迷你播放器静帧过渡可保留，其生命周期与持续玻璃采样需要严格分开。
- 对受硬件保护或已销毁的源，`PixelCopy` 官方规定可能返回 `ERROR_SOURCE_INVALID`。播放期间应始终存在完全不依赖复制的视觉路径。[PixelCopy 官方参考](https://developer.android.com/reference/android/view/PixelCopy#ERROR_SOURCE_INVALID)

### 5.5 视频复制的理论成本

以 `ARGB_8888` 每像素 4 字节计算，不含 GPU 对齐、额外中间缓冲、读取同步、色域转换和二次合成。[Bitmap.Config 官方参考](https://developer.android.com/reference/android/graphics/Bitmap.Config#ARGB_8888)

| 分辨率 | 单帧原始数据 | 每秒 30 次复制 | 每秒 60 次复制 |
|---|---:|---:|---:|
| 1920 × 1080 | 7.91 MiB | 237.3 MiB/s | 474.6 MiB/s |
| 3840 × 2160 | 31.64 MiB | 949.2 MiB/s | 1,898.4 MiB/s |

上述数字是像素量计算，代表潜在数据规模，不能直接等同于设备实测带宽或功耗。

如果仅为控制条提供一小块模糊背景，整帧读取的成本与视觉收益很难匹配。推荐优先使用局部绘制、已有封面图、系统表面区域能力和模拟玻璃。

## 六、字幕、双语翻译、评论及覆盖层

### 6.1 现有字幕机制需要分别保留

电视原生字幕入口见 `TC/exoplayer/other/SubtitleManager.java:30-31,75-89,143-191`。移动原生字幕入口见 `M/player/Media3SubtitleManager.java:36-42,56-70,114-174`。

两端都接入共享字幕翻译代码。`C/CaptionTranslator.java:357,397-401` 会附加自定义字幕层，并根据播放器提供的 `captionsUnobstructed()` 判断当前是否存在遮挡。

现有自定义字幕可见性有明确限制。

- 电视 `T/ui/playback/PlaybackFragment.java:1217-1224` 要求恢复状态、窗口焦点、普通控制层隐藏，并排除系统画中画状态。
- 移动 `M/ui/playback/MobilePlaybackActivity.java:6422-6429` 还检查横屏或宽屏、画中画准备、控件、播放器面板和全屏滑动状态。
- `C/CaptionOverlay.java:32-46,65-73` 将字幕浮层插入原字幕宿主之后，并处理遮挡和待翻译状态。
- `C/CaptionStyle.java:116-144` 管理原文、译文、字体、待处理、虚线和被遮蔽译文等表现。
- `C/CaptionOverlay.java:117-164` 处理悬停、触摸和遥控器中央确认键揭示。
- `T/ui/playback/PlaybackActivity.java:60-80` 与 `M/ui/playback/MobilePlaybackActivity.java:3063-3069` 分别转发相关输入。

首次改造应保留双语字幕在竖屏、控制层显示期间和 PiP 中原有的显示条件。

### 6.2 字幕与玻璃的层叠规则

建议采用以下顺序，具体 View 插入位置需沿用两端实际结构。

```text
最上方    菜单、确认弹层、输入与无障碍焦点
          手势提示、音量、亮度、拖动预览
          播放按钮、时间和进度条
          控制区域的玻璃背景与可读性遮罩
          原生字幕和自定义双语字幕
          视频画面、封面或播放器静帧
最下方    页面底色
```

这是逻辑层次，不能把所有 View 直接重新排序。移动端 `M/ui/playback/WatchRootLayout.java:42,50-59` 已改变子视图绘制顺序，首个视频子视图会最后绘制。另有 `CaptionOverlay.attach()` 的动态插入行为，应先检查实际宿主和层级。

建议规则如下。

- 字幕正文不接受装饰性的玻璃模糊、折射、反光或颜色动画。
- 保留字幕自身的文字颜色、描边、底框、字号、缩放和上下位置。
- 译文遮蔽仍由字幕功能控制，避免将其误判为玻璃效果进行统一清除。
- 播放按钮显示时延续当前字幕遮挡策略。若后续用户希望两者同时可见，再单独设计布局避让。
- `C/CaptionStyle.java:164-172` 已有 `controlReserve()` 和支持控制区预留的 `position()`，但 `C/CaptionOverlay.java:106-107` 当前调用传入的控制区预留为零。后续可作为独立避让试验入口，不能声称已经完成了该能力。
- 进入 PiP、背景播放、最小化、投屏、全屏方向切换和多窗口时，暂停玻璃输入更新并重新确定字幕宿主。
- 评论和直播聊天使用更厚的面板，让正文对比度稳定，实时消息更新不触发整屏背景重新采样。

### 6.3 字幕设置和辅助页面

共享代码中还存在若干脱离普通 Leanback 或 Material 页面体系的界面。

| 页面 | 源码入口 | 建议处理 |
|---|---|---|
| 电视字幕 Activity | `C/CaptionActivity.java:20-34,49-78,106-128,142-154` | 将硬编码底色、文字、焦点和操作栏转为可注入的 UI 色值，保留现有页面栈 |
| 首次引导和配置 | `C/CaptionSettings.java:110-115,193-220,246-305` | 电视 Activity 与其他 AlertDialog 路径分别覆盖，保留配置检查与确认 |
| 配置编辑、术语及模板 | `C/CaptionEditors.java:14-39,107-145,171-184` | 编辑内容使用高不透明度，保持所有键盘输入、保存和错误反馈 |
| 字幕样式预览 | `C/CaptionStyle.java:180-216,228-245,286-320` | 装饰外部编辑面板，保留真实预览画面的对照效果和拖动行为 |
| 字幕列表与视频总结 | `C/Transcript.java:24-84,106-143` | 长文本与工具栏分层，保证滚动、跳转、取消和结果展示 |
| SRT 导出与确认 | `C/CaptionExport.java:36-63` | 统一选择和进度面板，清楚保留费用提示、取消及确认操作 |

`C/CaptionActivity.java:30` 和 `C/CaptionSettings.java:302` 已主动设置 `FLAG_SECURE`。Android 将该标志用于防止安全窗口出现在截图或非安全显示器上。这些页面应使用独立绘制的模拟材质，保留安全标记，并避免任何用于玻璃的内容截取。[WindowManager.LayoutParams.FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE)

建议由共享字幕模块定义小型外观接口，例如传入背景色、文字色、焦点描边和圆角。电视及移动各自提供实现，避免让 `core` 直接依赖某一端的 `R` 类型或 Material Components 版本。

## 七、遥控器、触摸、平板及无障碍

### 7.1 电视焦点

Android TV 官方将默认、聚焦、按下作为三种主要状态，并要求考虑选中、启用和禁用等附加维度。焦点可以通过尺寸、轮廓、发光和颜色区别。[Android TV 焦点系统](https://developer.android.com/design/ui/tv/guides/styles/focus-system)

建议状态矩阵如下。

| 状态 | 推荐视觉 | 交互约束 |
|---|---|---|
| 默认 | 稳定底面，弱边缘线 | 不持续播放动画 |
| 聚焦 | 高对比外框、表面提亮、复用现有缩放 | 同一时刻只有一个主要焦点 |
| 按下 | 保留焦点框，适度压缩或降低亮度 | 按键释放恢复聚焦状态 |
| 已选中 | 持久标记、实色指示条或图标 | 与当前键盘焦点可同时存在 |
| 已选中且聚焦 | 选中标识与清晰外框并存 | 不用同一种颜色同时表达两个状态 |
| 禁用 | 降低强调度，保留原因说明 | 避免用户误认为可执行操作 |
| 加载 | 稳定轮廓和小型进度标记 | 明确阻止重复提交 |
| 错误 | 明确说明和重试按钮 | 焦点可回到触发位置 |

电视焦点的验收必须覆盖四向键、确认、长按、菜单键、返回键、快速重复输入和列表边缘。官方建议确保所有可操作元素能够通过 D-pad 到达。[Android TV 导航指南](https://developer.android.com/design/ui/tv/guides/foundations/navigation-on-tv)

具体工程要求建议如下。

- 保留 `ExtendedHeadersSupportFragment.java:37-76` 现有的点击、长按与菜单处理。
- 保留 `T/ui/mod/leanback/playerglue/tweaks/PlaybackTransportRowPresenter.java:432-462` 的共享焦点及进度条键盘逻辑。
- 背景玻璃 View 设为不可点击、不可聚焦，不进入无障碍遍历。
- 优先通过 `Drawable` 和状态选择器获取焦点状态，避免替换现有 `OnFocusChangeListener`。
- 焦点切换时取消上一张卡片未完成的高光动画和背景请求，防止快速移动后旧背景覆盖新焦点。
- 卡片边缘留出放大空间，检查列表首尾、顶部和最外侧卡片是否裁切。

### 7.2 手机触摸

移动播放器已有多种手势通道。

- `M/ui/playback/PlayerContainerLayout.java:112,160,221` 包含拖动起点、系统手势边缘及触摸拦截相关逻辑。
- `M/ui/playback/WatchRootLayout.java:45-65` 有触摸路由和绘制顺序机制。
- `M/ui/playback/PinchZoomLayout.java:125-153` 处理缩放。
- `M/ui/playback/PlayerTimeBar.java:596` 处理进度触摸。
- `M/ui/playback/MobilePlaybackActivity.java:884` 将控制层触摸转交播放器。
- `M/ui/playback/PlayerGesturePrefs.java:19-38` 定义亮度、音量和横向拖动相关偏好。
- `M/ui/playback/MiniCardSwipe.java:32-64` 处理迷你卡片滑动。

建议所有玻璃背景保持触摸穿透。在原有可操作控件的按压状态里改变高光，不增加新的全屏触摸捕获层。

按钮视觉尺寸可以小于触摸区域，但建议每个交互目标至少提供 48dp × 48dp 的有效触摸面积。[Android 无障碍触摸目标建议](https://developer.android.com/guide/topics/ui/accessibility/apps)

重点验收双击跳转、滑动调亮度和音量、横向拖动、缩放、全屏退出、下滑最小化、迷你播放器关闭，以及系统侧滑返回。

### 7.3 平板、折叠屏与多窗口

Android 官方宽度分类包含小于 600dp、600–839dp、840–1199dp、1200–1599dp 及更大的窗口区间，建议以当前窗口可用空间适配布局。[Window size classes](https://developer.android.com/develop/ui/views/layout/use-window-size-classes)

项目自己的 `MobileGrid.wide()` 有更具体的条件。

```java
configuration.smallestScreenWidthDp >= 600
    && configuration.screenWidthDp >= 840
    && configuration.screenHeightDp >= 480
```

见 `M/ui/common/MobileGrid.java:41-43`。网格在满足平板宽度条件后，按照 600、840 和 1200dp 阈值选择列数，见同文件 `46-52`。

建议首轮保持现有规则。

| 尺寸和模式 | 推荐玻璃布局 |
|---|---|
| 手机窄屏 | 顶部工具组，底部浮动导航，单列内容 |
| 600–839dp 的中等窗口 | 内容网格按现有列数扩展，继续保留底部导航 |
| 满足 `MobileGrid.wide()` | 导航轨道、设置分类侧栏、可分栏播放列表 |
| 宽屏横向播放 | 保留视频和详情分栏，控制玻璃跟随视频区域 |
| 全屏视频 | 隐藏详情和普通导航，保留局部媒体玻璃 |
| 分屏与折叠状态变化 | 按新窗口重新计算材质边界、列表 inset 和控制区域 |
| 大字号或空间不足 | 允许按钮重排、标签换行、面板增高，保留全部交互目标 |

播放器的 `widePlayer()` 还要求横向配置。`MobilePlaybackActivity.java:1108-1137,3907-3910` 已区分分栏和全屏行为。不要只根据设备物理尺寸直接决定播放器布局。

### 7.4 系统栏与安全区域

Android 15 及以上设备上，目标 SDK 35 及以上应用会进入强制 edge-to-edge 的适用范围。布局需要正确处理系统栏和显示缺口。[Android Edge-to-edge 官方指南](https://developer.android.com/develop/ui/views/layout/edge-to-edge)

移动端已经有以下处理。

- `M/ui/common/MobileActivity.java:192-223,404-448` 负责内容 Insets 及系统栏外观。
- `MR/layout/activity_mobile_browse.xml:369-384` 的底部导航自行吸收导航栏底部 Insets。
- `M/ui/playback/MobilePlaybackActivity.java:813,2179-2184,2446-2453` 负责播放器安全区域和全屏系统栏。
- `M/ui/playback/MiniPlayerListInset.java:29-50` 负责迷你播放器的列表避让。
- `M/ui/common/MobileSheets.java:136-179` 负责弹层系统栏显示和隐藏。

改造时应避免同一条底部 inset 被父容器、底导航和玻璃宿主重复加三次。建议保留现有 inset 所有者，并在布局完成后读取导航及迷你播放器的真实边界。

### 7.5 无障碍

建议设立独立、可访问的“减少透明度”和“减少动态效果”设置，并允许用户单独启用高对比度视觉。

建议最低验收规则如下。

- 小号文字目标对比度至少 4.5∶1，较大文字至少 3∶1。依据为 [Android 无障碍页面](https://developer.android.com/guide/topics/ui/accessibility/apps)。
- 重要轮廓、图标、选中和焦点指示建议达到与相邻颜色至少 3∶1 的对比，参考 [W3C 非文字对比度说明](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html)。
- 焦点、选中、禁用、错误及下载状态不能只依赖颜色。
- 保留 TalkBack 描述、标题、操作名称、状态说明和阅读顺序。
- 装饰性高光和背景不进入无障碍节点。
- 提供浅色、深色、纯黑、减少透明度及动画关闭的完整路径。
- 在中英文长标题、阿拉伯语 RTL、字体放大和系统字幕样式下检查裁切。
- 高亮视频、白色字幕和白色控制按钮同时出现时，局部遮罩必须独立保证可读性。
- HDR 和动态视频的可读性需要真实设备或可靠的显示测量手段验证，不能只凭静态配色公式判断。

## 八、跨 Android API 与 GPU 的实现策略

### 8.1 能力分级

建议应用提供四个效果档位和一个完整回退选项。档位描述的是实现能力，视觉设计应尽量保持连续。

| 档位 | 使用能力 | 适用条件 |
|---|---|---|
| 经典界面 | 原有主题和现有绘制 | 用户主动选择、紧急回滚 |
| 实色玻璃 | 圆角、实色表面、轮廓、高光 | 减少透明度、高对比度、极低性能设备 |
| 模拟玻璃 | 渐变、半透明、边缘光、状态动画、可选缓存背景图 | 所有受支持 Android 版本的默认基础实现 |
| 背景模糊 | 预处理背景图、受控 RenderEffect、支持的系统窗口或表面区域模糊 | 版本和设备能力允许，且通过性能测试 |
| 动态折射 | AGSL 采样偏移、局部模糊、边缘光与受控动态响应 | 明确可采样背景、高性能设备，用户可关闭 |

### 8.2 Android 版本矩阵

| Android 版本 | 已核查平台能力 | 推荐实现 |
|---|---|---|
| API 17–18 | 属于本次核对的部分电视变体声明范围 | 基础 Drawable、渐变、圆角、状态选择器，避免直接引用高版本图形类型 |
| API 19–20 | `ActivityManager.isLowRamDevice()` 可用 | 低内存设备优先实色，关闭额外动态背景 |
| API 21–23 | 可读取省电模式，电视部分变体最低版本为 21 | 模拟材质和轻量动画，保留现有播放表面兼容逻辑 |
| API 24–25 | 移动端声明最低版本为 24 | 原生 View、Drawable、已有缓存图片及模拟玻璃 |
| API 26–28 | 可读取 `ValueAnimator.areAnimatorsEnabled()` | 依据动画设置切换静态状态 |
| API 29–30 | 可读取当前热状态 | 增加温控降级和受控背景缓存 |
| API 31–32 | `RenderEffect`、系统窗口背景模糊 | 仅为受控背景层或符合条件的窗口启用，不模糊整个前景 |
| API 33–36 | `RuntimeShader`、AGSL | 有明确输入时试验局部采样折射 |
| API 37 | `SurfaceView.setBlurRegions()`、`RoundedRectBlurRegion` | 单独试验视频控制区域模糊，需有真实 SurfaceView |
| SDK 37.2 及以上 | `View.setBackdropRenderEffect()`、`RenderNode.setBackdropRenderEffect()` | 普通 UI 真实背景模糊和着色器的优先验证路径 |

能力参考包括 [ActivityManager.isLowRamDevice](https://developer.android.com/reference/android/app/ActivityManager#isLowRamDevice())、[PowerManager](https://developer.android.com/reference/android/os/PowerManager)、[RenderEffect](https://developer.android.com/reference/android/graphics/RenderEffect)、[RuntimeShader](https://developer.android.com/reference/android/graphics/RuntimeShader)、[SurfaceView](https://developer.android.com/reference/android/view/SurfaceView)、[View](https://developer.android.com/reference/android/view/View) 和 [Android 17 QPR2 官方发布说明](https://developer.android.com/blog/posts/android-17-qpr-2-is-live-in-aosp)。

### 8.3 SDK 37 与 37.2 的重要差异

本次检索发现 Android 17 QPR2 官方发布文章将 `SurfaceView.setBlurRegions()` 与新背景效果一起介绍，但 Android API 参考和版本差异报告给出了更精确的版本归属。

- [API 36 至 37 的 SurfaceView 差异](https://developer.android.com/sdk/api_diff/37/changes/android.view.SurfaceView) 明确列出新增 `getBlurRegions()` 与 `setBlurRegions()`。
- [API 37.1 至 37.2 的 SurfaceView 差异](https://developer.android.com/sdk/api_diff/37.2/changes/android.view.SurfaceView) 列出的新增方法是 `registerOnJankDataListener()`。
- [API 37.1 至 37.2 的 View 差异](https://developer.android.com/sdk/api_diff/37.2/changes/android.view.View) 明确列出 `setBackdropRenderEffect()`。

本文以 API 参考和版本差异报告作为调用门槛的依据。

当前电视基线的编译 SDK 声明为 34，不能在现有编译条件下直接引用 37 或 37.2 的新增接口。移动端声明为 37。本次用 `javap` 检查 Android SDK 中的 `platforms/android-37.0/android.jar`，确认 `android.view.SurfaceView` 包含 `setBlurRegions(Collection<BlurRegion>)`，`android.view.View` 尚无 `setBackdropRenderEffect()`。

官方建议在使用次版本 API 时结合 `Build.VERSION.SDK_INT_FULL` 和 `Build.VERSION_CODES_FULL` 判断。[Build.VERSION](https://developer.android.com/reference/android/os/Build.VERSION#SDK_INT_FULL) · [Build.VERSION_CODES_FULL](https://developer.android.com/reference/android/os/Build.VERSION_CODES_FULL) · [Android 17 QPR2 调用示例](https://developer.android.com/blog/posts/android-17-qpr-2-is-live-in-aosp)

建议把 37.2 作为单独工具链试点。第一版不依赖它完成全套视觉改造。

### 8.4 模糊和折射的输入来源

建议按照下列顺序选择背景数据。

1. 可直接绘制的纯色、渐变和几何高光。
2. 用户已经看到、已经加载的封面图或对应的小尺寸背景图。
3. 应用控制的、与玻璃区域对齐的独立背景副本。
4. API 31 及以上的窗口模糊，适用于实际 Window。
5. API 37 的 `SurfaceView` 区域模糊，适用于真实视频表面。
6. SDK 37.2 的 View backdrop，适用于同一绘制环境中的普通 UI。
7. 经专项验证后使用 AGSL 进行坐标偏移和动态折射。

不推荐默认通过屏幕捕获、MediaProjection、持续 PixelCopy 或额外视频解码器生成材质背景。

### 8.5 GPU 与运行时降级

建议使用能力检查、设备实测和当前运行状态共同决定效果。

Android 官方提供 `View.isHardwareAccelerated()`、`Canvas.isHardwareAccelerated()` 等检查方式。自定义绘制应在真实硬件上验证兼容性。[Android View 硬件加速指南](https://developer.android.com/develop/ui/views/graphics/hardware-accel)

推荐条件如下，具体阈值需要测试后调整。

- 用户关闭玻璃时直接恢复经典主题。
- 用户减少透明度时使用实色玻璃。
- 软件绘制、低内存或省电状态时只保留实色或模拟材质。
- 当前处于严重热状态时，停止 AGSL、动态模糊与高光动画。
- 电视进入卡片视频预览、播放控制器显示、HDR 或多层合成压力明显时，优先降低效果强度。
- 正在高速滚动、连续切换遥控器焦点或拖动进度条时，冻结背景输入，保持前景操作流畅。
- 进入 PiP、背景播放或不可见状态时释放不需要的材质资源。
- 系统关闭窗口模糊能力时，立即提高面板不透明度。
- 相同效果反复触发帧预算超限时，当前页面会话锁定到较低档位，避免持续跳档。

AOSP 文档明确指出窗口模糊可能因为 GPU 性能、节能模式、视频播放或系统策略暂时关闭。应用应处理运行时状态变化，并监听能力恢复。[AOSP Window blurs](https://source.android.com/docs/core/display/window-blurs) · [WindowManager 模糊能力接口](https://developer.android.com/reference/android/view/WindowManager#isCrossWindowBlurEnabled())

## 九、建议代码改动路径与示例

本节所有新建类、资源、接口、配置键和代码均为**拟议实现**，未写入仓库，未编译。示例说明如何接入现有工程，不应直接视作可以发布的补丁。

### 9.1 建议新增文件

```text
tv/smarttubetv/src/main/java/com/liskovsoft/smartyoutubetv2/tv/ui/glass/
    GlassStyle.java
    GlassPolicy.java
    GlassDrawable.java
    GlassBinding.java
    TvGlassFocus.java
    GlassEffects31.java
    GlassEffects33.java

tv/smarttubetv/src/main/res/
    values/glass_colors.xml
    values/glass_dimens.xml
    values/glass_styles.xml
    drawable/glass_focus_selector.xml
    drawable/glass_media_panel.xml

mobile/smarttubetv/src/stmobile/java/com/newtube/mobile/ui/glass/
    GlassStyle.java
    GlassPolicy.java
    GlassDrawable.java
    GlassBinding.java
    MobileGlassSheets.java
    GlassEffects31.java
    GlassEffects33.java
    SurfaceGlass37.java

mobile/smarttubetv/src/stmobile/res/
    values/glass_colors.xml
    values/glass_dimens.xml
    values/glass_styles.xml
    values-night/glass_colors.xml
    drawable/bg_glass_navigation.xml
    drawable/bg_glass_sheet.xml
    drawable/bg_glass_media.xml
    raw/glass_refraction.agsl
```

`SurfaceGlass37.java` 仅在确认移动端 API 37 构建条件有效后接入。SDK 37.2 的实现应另建独立文件或模块，在工具链试点完成后才加入对应源码集。

### 9.2 材质数据结构

建议使用与业务和组件无关的语义角色。

```java
public enum GlassRole {
    NAVIGATION,
    TOOLBAR,
    CARD_FOCUS,
    MEDIA_CONTROLS,
    SHEET,
    DIALOG,
    FEEDBACK,
    CONTENT
}

public enum GlassTier {
    CLASSIC,
    SOLID,
    SIMULATED,
    BLURRED,
    REFRACTED
}
```

每个角色建议持有如下参数。

```text
baseColor
baseOpacity
strokeColor
strokeWidthDp
highlightColor
cornerRadiusDp
shadowColor
blurRadiusDp
refractionDistanceDp
minimumContentContrast
pressedDurationMs
focusDurationMs
```

这些参数可写入各端资源，并由 `GlassStyle` 读取主题值和用户偏好。建议让角色与主题颜色分开，避免把浅色、深色、OLED 和玻璃等级组合成大量互相继承的独立主题。

### 9.3 能力判断示例

下方示例中的 `GlassEnvironment` 是建议新增的数据对象。它应由宿主在生命周期变化时更新。

```java
static GlassTier resolveTier(
        GlassEnvironment env,
        GlassRole role
) {
    if (!env.glassEnabled) {
        return GlassTier.CLASSIC;
    }

    if (env.reduceTransparency || env.highContrast) {
        return GlassTier.SOLID;
    }

    if (!env.hardwareAccelerated
            || env.lowRam
            || env.powerSave
            || env.thermalLimited) {
        return GlassTier.SIMULATED;
    }

    if (role == GlassRole.CONTENT) {
        return GlassTier.SOLID;
    }

    if (env.inPip || env.backgroundPlayback || env.secureWindow) {
        return GlassTier.SIMULATED;
    }

    if (env.videoPlaying && !env.validatedVideoEffects) {
        return GlassTier.SIMULATED;
    }

    if (env.sdk >= 33
            && env.refractionEnabled
            && env.hasSampleableBackground
            && env.refractionValidated) {
        return GlassTier.REFRACTED;
    }

    if (env.sdk >= 31
            && env.blurEnabled
            && env.hasValidatedBlurSource) {
        return GlassTier.BLURRED;
    }

    return GlassTier.SIMULATED;
}
```

实际实现还需要区分普通 View、专用背景副本、窗口以及视频表面。`hasValidatedBlurSource` 不应仅凭 API 版本返回真。

低版本分支应隔离引用较新 Android 类的实现文件，并在调用处先做版本判断。电视 API 17 和 19 需要专项验证类加载与资源兼容。

### 9.4 模拟玻璃示例

可以先使用 `GradientDrawable` 或自定义 `Drawable` 构造兼容性较高的基础材质。

```java
static Drawable createSimulatedGlass(
        float density,
        boolean light,
        float cornerDp
) {
    int[] colors = light
            ? new int[] {
                0xEBFFFFFF,
                0xD1F4F8FF,
                0xD9E8EDF6
            }
            : new int[] {
                0xDB263447,
                0xC7101722,
                0xD90C111C
            };

    GradientDrawable drawable = new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            colors
    );

    drawable.setCornerRadius(cornerDp * density);
    drawable.setStroke(
            Math.max(1, Math.round(density)),
            light ? 0x55FFFFFF : 0x42FFFFFF
    );

    return drawable;
}
```

后续可将高光和描边分为两个绘制步骤，并在按下和聚焦时更改高光位置。自定义版本应复用 `Paint`、`RectF` 和 Shader，避免在每次 `draw()` 里重新分配对象。

此例只提供视觉上的玻璃基础层，不包含背景模糊或折射。

### 9.5 API 31 普通 View 模糊

```java
@androidx.annotation.RequiresApi(31)
final class GlassEffects31 {
    static void applyToBackgroundSource(
            View source,
            float radiusPx
    ) {
        if (radiusPx <= 0f || !source.isHardwareAccelerated()) {
            source.setRenderEffect(null);
            return;
        }

        source.setRenderEffect(
                android.graphics.RenderEffect.createBlurEffect(
                        radiusPx,
                        radiusPx,
                        android.graphics.Shader.TileMode.CLAMP
                )
        );
    }

    static void clear(View source) {
        source.setRenderEffect(null);
    }
}
```

该方法的 `source` 必须是专门提供背景的视图。建议布局结构如下。

```text
玻璃宿主 FrameLayout
    ├─ 背景副本 ImageView          ← 只作用于这一层
    ├─ 材质渐变和边缘光 Drawable
    └─ 实际按钮、文字和图标         ← 保持清晰
```

原始内容与背景副本必须对齐。可以从已经加载的低分辨率封面创建专用背景，按玻璃区域进行裁剪。若无法获得对应背景，就回退到模拟材质。

`RenderEffect.createBlurEffect()` 的官方定义明确作用于目标节点的内容。[RenderEffect.createBlurEffect](https://developer.android.com/reference/android/graphics/RenderEffect#createBlurEffect(float,float,android.graphics.Shader.TileMode))

### 9.6 API 33 AGSL 折射示例

以下示例展示如何在**显式提供的背景图像**上产生局部胶囊式边缘位移。完整版本还需要处理裁剪、圆角、输入图像范围和缓存。

```glsl
uniform shader source;
uniform float2 size;
uniform float strength;
uniform float edgeWidth;

half4 main(float2 p) {
    float2 halfSize = size * 0.5;
    float2 q = p - halfSize;

    float radius = min(halfSize.x, halfSize.y);
    float2 axis = max(halfSize - float2(radius), float2(0.0));

    float2 nearest = clamp(q, -axis, axis);
    float2 delta = q - nearest;
    float distanceToAxis = length(delta);

    float inside = max(0.0, radius - distanceToAxis);
    float edge = 1.0 - smoothstep(0.0, edgeWidth, inside);

    float2 normal = delta / max(distanceToAxis, 0.001);
    float2 offset = normal * strength * edge * edge;

    float2 samplePoint = clamp(
        p - offset,
        float2(0.5),
        size - float2(0.5)
    );

    return source.eval(samplePoint);
}
```

配套初始化示意如下。

```java
@androidx.annotation.RequiresApi(33)
static android.graphics.RenderEffect createRefraction(
        String agsl,
        int width,
        int height,
        float strengthPx,
        float edgeWidthPx
) {
    android.graphics.RuntimeShader shader =
            new android.graphics.RuntimeShader(agsl);

    shader.setFloatUniform("size", (float) width, (float) height);
    shader.setFloatUniform("strength", strengthPx);
    shader.setFloatUniform("edgeWidth", edgeWidthPx);

    return android.graphics.RenderEffect.createRuntimeShaderEffect(
            shader,
            "source"
    );
}
```

建议首个样例只应用于宽度和高度均已确定的单个胶囊按钮或导航选中项。该着色器没有完整的任意圆角矩形光学模型，也没有处理复杂色差、HDR 颜色映射和真实介质厚度。

若需要串联模糊与折射，可研究 `RenderEffect.createChainEffect(outer, inner)`，官方定义为 `outer(inner(source))`。具体先后顺序应参加视觉与性能对比。[Android AGSL 指南](https://developer.android.com/develop/ui/views/graphics/agsl/using-agsl) · [RenderEffect.createChainEffect](https://developer.android.com/reference/android/graphics/RenderEffect#createChainEffect(android.graphics.RenderEffect,android.graphics.RenderEffect))

建议着色器编译和尺寸相关的效果对象按宿主缓存，只在尺寸变化或必要的参数变化时更新。发生初始化失败应立即回到普通模糊或模拟玻璃。

### 9.7 API 37 视频表面区域模糊

Android API 37 增加的 `SurfaceView.setBlurRegions()` 接收一组相对视频表面边界的区域。设置新列表会替换原区域，传入空集合或 `null` 可清除。表面尺寸变化时需要更新坐标。[SurfaceView.setBlurRegions](https://developer.android.com/reference/android/view/SurfaceView#setBlurRegions(java.util.Collection)) · [RoundedRectBlurRegion](https://developer.android.com/reference/android/view/RoundedRectBlurRegion)

示例仅用于满足 API 37 编译及运行条件的专项试验。

```java
@androidx.annotation.RequiresApi(37)
static void setControlRegion(
        android.view.SurfaceView surface,
        android.graphics.RectF boundsInSurface,
        float cornerPx,
        float blurPx
) {
    if (boundsInSurface == null
            || boundsInSurface.isEmpty()
            || blurPx <= 0f) {
        surface.setBlurRegions(null);
        return;
    }

    android.view.RoundedRectBlurRegion region =
            new android.view.RoundedRectBlurRegion();

    region.setBounds(
            new android.graphics.RectF(boundsInSurface)
    );
    region.setCornerRadii(cornerPx);
    region.setBlurRadius(blurPx);
    region.setAlpha(1f);

    surface.setBlurRegions(
            java.util.Collections.singletonList(region)
    );
}
```

真正的接入需要额外完成以下工作。

1. 获取 `SurfaceView` 和控制条的实际窗口坐标，转换到表面自身的坐标空间。
2. 处理视频黑边、裁切、缩放、旋转、宽屏分栏和显示缺口。
3. 将有效区域限制在视频表面内部。
4. 控件隐藏、表面销毁或切换为 TextureView 时立即清除模糊区域。
5. 验证 HDR、受保护视频、硬件合成与播放功耗。
6. 不具备可靠能力时保持模拟材质。

该接口提供局部模糊，不能据此推断已能对视频做任意 AGSL 光学折射。

### 9.8 SDK 37.2 的普通 UI 背景实时效果

`View.setBackdropRenderEffect()` 能在目标 View 绘制前对其后方已绘制的内容施加效果。[View 官方参考](https://developer.android.com/reference/android/view/View#setBackdropRenderEffect(android.graphics.RenderEffect)) · [RenderNode 官方参考](https://developer.android.com/reference/android/graphics/RenderNode#setBackdropRenderEffect(android.graphics.RenderEffect))

满足次版本编译条件后，可试验如下调用。

```java
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA
        && Build.VERSION.SDK_INT_FULL
            >= Build.VERSION_CODES_FULL.CINNAMON_BUN_2) {
    navigationGlass.setBackdropRenderEffect(
            RenderEffect.createBlurEffect(
                    radiusPx,
                    radiusPx,
                    Shader.TileMode.CLAMP
            )
    );
}
```

代码应放在匹配的新 SDK 源码环境中。旧版编译 SDK 仍会因为找不到符号而无法编译，运行时判断无法解决该问题。

推荐首先验证普通信息流后的底导航、频道顶部工具栏和设置侧栏。对于独立 `SurfaceView` 视频输出，应优先使用其自身的区域模糊能力或模拟材质，避免把普通 View backdrop 的效果直接推广到所有视频合成路径。

### 9.9 弹层系统窗口模糊

Android 12 起的跨窗口模糊包括两类。

- `Window.setBackgroundBlurRadius()` 用于窗口自身背景区域的模糊。
- `FLAG_BLUR_BEHIND` 与 `WindowManager.LayoutParams.setBlurBehindRadius()` 用于模糊窗口后面的屏幕内容。

窗口背景模糊需要适当的透明窗口和背景形状。相同 API 版本的设备也可能因硬件或当前系统状态关闭能力。[AOSP Window blurs](https://source.android.com/docs/core/display/window-blurs)

建议为真实 Dialog 或独立透明 Activity 使用以下流程。

```text
窗口创建
  → 判断 API 31 及以上
  → 检查 isCrossWindowBlurEnabled()
  → 读取当前玻璃和无障碍偏好
  → 选择窗口模糊或实色厚面板
  → 注册能力变化监听
  → 能力关闭时提高面板不透明度
  → 窗口销毁时解除监听并清理效果
```

不要直接把跨窗口模糊应用于占满屏幕的透明底板，否则可能导致实际模糊区域远大于希望装饰的小面板。

对于 `MobileAppDialogActivity`，`M/ui/dialog/MobileAppDialogActivity.java:403-406` 会主动调用 `setBackgroundResource(R.drawable.bg_mobile_sheet)`，因此需要同时修改实际的 `MR/drawable/bg_mobile_sheet.xml:4-5` 和运行时装配逻辑。

对于普通 BottomSheet，`MR/values/styles_mobile.xml:150-176` 的 `bottomSheetStyle`、`backgroundTint` 和圆角形状会影响最终结果。还需检查各布局内部是否存在第二层实色背景。

### 9.10 主题切换及 RecyclerView 复用

移动端 `ThemeRefresh.copyColors()` 会递归比较新旧界面的子节点，遇到数量不一致时不能继续按原方式复制。见 `M/ui/common/ThemeRefresh.java:48-67,90-107`。

建议采取以下规则。

- 优先使用替换背景 `Drawable` 的方式改造已有 View。
- 新增容器时同步更新进行主题比较的两个布局树，避免只给运行中的视图动态塞入子节点。
- `M/ui/playback/MobilePlaybackActivity.java:1898-1927` 当前的换色逻辑会处理观看详情及列表，需额外通知玻璃宿主重新读取主题。
- `M/ui/common/MobileActivity.java:164-178` 原地换色路径需要重新核对玻璃的 `Drawable`、背景 tint 和内边距。
- 卡片绑定时根据新项目显式写入全部状态，回收时取消背景加载、高光动画及旧焦点状态。
- 对应电视 `T/presenter/VideoCardPresenter.java:177-187` 和移动 `M/ui/browse/VideoCardAdapter.java:148-159,200-210` 的现有回收逻辑增加清理步骤。
- 对主题敏感的数据应使用含主题版本、尺寸和图片身份的缓存键，避免深色背景被复用到浅色模式。

## 十、系统 UI 与应用可控范围

全套 UI 改造需要明确控制权。下表中“系统控制”表示应用可以通过官方接口提供内容和配置，但无法保证把系统绘制的整个界面改为 DualTube 自定义玻璃。

| 组件 | 可控范围 | 源码及官方依据 |
|---|---|---|
| 应用内导航、按钮、菜单、设置、评论、进度提示 | 完整控制界面绘制与交互状态 | 第四节所列 View、XML 和 Presenter |
| 应用自建 AlertDialog、BottomSheet 和 PopupWindow | 可控制内容、形状、背景及部分窗口效果 | `M/ui/playback/CommentsPanel.java:1019-1033,1883-1890`，[Android Dialogs](https://developer.android.com/develop/ui/views/components/dialogs) |
| 状态栏、导航栏与显示缺口 | 可提供背景延伸、图标明暗、Insets 和全屏行为 | `M/ui/common/MobileActivity.java:404-448`，[Android Edge-to-edge](https://developer.android.com/develop/ui/views/layout/edge-to-edge) |
| Android 启动画面 | 可设置支持的启动背景、图标及部分退出过渡，系统负责启动阶段的窗口与进入动画 | [Android Splash screens](https://developer.android.com/develop/ui/views/launch/splash-screen) |
| 系统 PiP | 应用控制进入条件、展示内容与可提供的操作，系统管理外部窗口和标准控制 | `M/ui/playback/MobilePlaybackActivity.java:2545,2807-2808`，`T/ui/playback/PlaybackActivity.java:139-148`，[Android PiP](https://developer.android.com/develop/ui/views/picture-in-picture) |
| 应用内迷你播放器 | 可以完整控制外框、按钮、摆放和滑动反馈 | `M/ui/playback/MobileMiniPlayerController.java:313-357`、`MR/layout/mobile_mini_player_overlay.xml:7-67` |
| 播放、投屏、下载、更新和登录服务通知 | 可改图标、封面、标题、动作、进度及受支持的布局，不保证修改系统通知面板材质 | `M/ui/playback/MobilePlaybackService.java:373`、`M/casting/CastSessionService.java:169-183`、`M/downloads/MobileDownloadService.java:200-230`、`M/update/UpdateDownloadService.java:67,191`、`M/ui/signin/MobileSignInKeepaliveService.java:82`、`TC/misc/BackgroundPlaybackService.java:34-38`，[Android 自定义通知](https://developer.android.com/develop/ui/views/notifications/custom-notification) |
| TV 系统桌面推荐和频道 | 可提供频道、节目、图片、标题和媒体元数据，系统桌面负责外观及部分排序 | `tv/leanbackassistant/src/main/java/com/liskovsoft/leanbackassistant/channels/UpdateChannelsTask.java:30-50,76-83`，[Android TV Home screen channels](https://developer.android.com/training/tv/discovery/recommendations-channel) |
| 系统分享面板 | 应用提供分享内容和官方支持的预览，系统生成目标列表 | `M/ui/playback/MobilePlaybackActivity.java:8399-8410`，[Android Sharesheet](https://developer.android.com/training/sharing/send) |
| 系统语音识别 | 可定制应用内麦克风按钮、提示和结果页，外部识别 Activity 由接收应用负责 | `M/ui/search/MobileSearchActivity.java:961-963`、`T/ui/search/tags/vineyard/SearchTagsFragmentBase.java:312`，[RecognizerIntent](https://developer.android.com/reference/android/speech/RecognizerIntent#ACTION_RECOGNIZE_SPEECH) |
| 输入法 | 可控制输入框、焦点和键盘避让，输入法本身由系统选定的 IME 绘制 | [Android 键盘可见性](https://developer.android.com/develop/ui/views/touch-and-input/keyboard-input/visibility) |
| 权限和安装授权 | 应用自己的解释界面可以改造，系统权限和授权窗口保持原生 | `M/ui/update/MobileUpdateActivity.java:351`，[Android 权限请求](https://developer.android.com/training/permissions/requesting) |
| 系统文件选择器 | 应用提供 Intent、类型和相关参数，系统文件选择器保持原生 | `TC/misc/BackupAndRestoreHelper.java:123`、`MC/misc/BackupAndRestoreHelper.java:123`，[Android Storage Access Framework](https://developer.android.com/training/data-storage/shared/documents-files) |
| 系统 Toast | 文本等支持的内容可配置，外观及展示限制由系统版本决定 | `T/ui/browse/video/VideoGridFragment.java:259,272`，[Android Toasts](https://developer.android.com/guide/topics/ui/notifiers/toasts) |
| 外部浏览器和接收设备界面 | 应用负责跳转、投屏选择和发送数据，外部应用或设备的界面不在当前绘制范围 | `M/ui/webbrowser/MobileWebBrowserActivity.java:72-74`、`M/casting/CastPickerSheet.java:76-88` |

建议将完整设计覆盖率定义为应用自有界面统一材质和状态，系统入口协调过渡、内容和回退策略。

## 十一、性能预算及验证方法

### 11.1 建议的性能原则

1. 单个主要导航区域共享一次背景处理。
2. 卡片列表禁止逐项创建连续运行的模糊效果。
3. 背景图片按实际显示尺寸解码，生成独立低分辨率输入时优先尝试长宽各缩小至原来的四分之一。
4. 对低分辨率背景进行视觉检查，防止文字和封面边缘产生明显重影。
5. 使用局部裁剪，玻璃可见区域以外不进行额外处理。
6. 背景未改变时复用结果，避免每帧重新采集。
7. 频繁焦点变更和高速滚动时暂停重采样。
8. 播放时先保证解码、视频合成、字幕和输入响应的预算。
9. 玻璃状态变化不能触发播放器重建、额外网络请求或额外解码器创建。
10. 退出页面、切换主题、切换纹理和停止播放时释放材质资源。

### 11.2 需要分别统计的指标

Android 官方对渲染性能的说明指出，60、90 和 120Hz 下的每帧时间预算分别约为 16.7、11.1 和 8.3ms。应用只占其中一部分，还需要给系统合成留出余量。[Android Slow rendering](https://developer.android.com/topic/performance/issues/render)

建议将测试分为三个独立维度。

**界面渲染**。

- `FrameTimingMetric`。
- `frameDurationCpuMs` 的 P50、P90、P95、P99。
- API 31 及以上的 `frameOverrunMs` 和超时帧比例。
- 遥控器焦点输入至画面响应的延迟。
- 弹窗出现及消失时的长帧。
- 滚动期间 GPU 与 RenderThread 工作量。

[Macrobenchmark Metrics 官方指南](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-metrics) 明确说明 `frameOverrunMs` 的适用版本及正负值含义。

**视频播放**。

- 首帧时间和 ready 时间。
- `droppedBufferCount` 与 `renderedOutputBufferCount` 的增量。
- 控制栏显示期间的连续丢帧。
- 画质和音轨切换期间的黑屏与冻结。
- 全屏、迷你播放器及 PiP 交接过程中是否产生新重启或长时间静帧。
- HDR 亮度、色彩和视频输出分辨率是否发生变化。

两端已经能读取播放器 DecoderCounters。见 `TC/exoplayer/other/DebugInfoManager.java:289-294`、`M/player/Media3DebugInfoManager.java:75-80` 和 [Media3 DecoderCounters](https://developer.android.com/reference/androidx/media3/exoplayer/DecoderCounters)。

**资源及功耗**。

- Java、Native、Graphics 与进程总内存变化。
- 动态效果开启后的 GPU 负载和综合帧时间。
- 同一片源、亮度、音量、刷新率、网络条件下的功耗差异。
- 常温至持续播放 30 分钟后的热状态和帧稳定性。
- 多次打开和关闭弹层后是否存在纹理、位图和监听器滞留。

### 11.3 可复用的工程测试入口

移动端已有 `mobile/macrobenchmark/src/main/java/com/newtube/benchmark/PlaybackStartupBenchmark.kt:22-53`，其中使用 `StartupTimingMetric` 和 `TraceSectionMetric` 记录首帧及 ready 相关区间。

建议增加独立 UI 测试工作负载，并复用现有第一帧基准，避免只关注滚动动画而漏掉播放器启动退化。

现有移动测试入口包括以下文件，这些是已核查存在的测试位置，不代表已经执行通过。

- `MT/common/MobileGridTest.java:7-9`
- `MT/common/MobileThemeTest.java:37-41`
- `MT/common/SheetPeekTest.java:29-35`
- `MT/playback/MenuPipRestoreTest.java:29-32`
- `MT/playback/RoutedInPipTest.java:24-27`
- `MT/playback/SwipeLevelsTest.java:33-41`
- `MT/playback/WatchRootLayoutTest.java:31-37`

建议增加 `GlassPolicyTest`、`GlassThemeTest`、`GlassFocusTest`、`GlassPlaybackOverlayTest` 和 `GlassSurfaceRegionTest` 等独立测试，覆盖能力降级、主题、输入、表面切换和资源释放。

### 11.4 建议的初始验收门槛

以下是**建议目标**，尚无本项目实测结果。首先在经典模式建立可重复基线，再用相同设备及操作执行配对比较。

| 指标 | 初始建议门槛 |
|---|---|
| 导航和滚动 P95 CPU 帧时间 | 相对经典模式增加不超过 10%，同时检查绝对刷新预算 |
| 超时帧比例 | 相对经典模式增加不超过 1 个百分点 |
| 遥控器焦点响应 | P95 不超过 100ms，快速连续切换无焦点丢失 |
| 首帧时间 | 相对经典模式增加不超过 5%，同时核查绝对时间增量 |
| 播放丢帧比例 | 在稳定播放区间相对经典模式增加不超过 0.1 个百分点 |
| 播放器额外重启 | 玻璃开启、关停和普通控件显隐引起的额外重启为零 |
| 新增黑屏、冻结和错误绑定 | 测试场景中为零 |
| 内存 | 低端电视额外稳定占用先以不超过 12MiB 试验，普通移动设备先以不超过 24MiB 试验 |
| 持续播放功耗 | 同设备相同环境下，模拟玻璃先以增幅不超过 5% 为目标 |
| 泄漏 | 连续 50 次打开和关闭面板、切换页面后无持续单向增长 |
| 无障碍 | 正文、焦点、触摸目标和减少透明度路径全部通过 |
| 回滚 | 关闭后恢复原主题和主要交互，播放会话状态不因外观回滚而丢失 |

对于经典模式本身已经超出预算的设备，需要另外评估绝对表现。相对退化很小也不意味着可以启用高成本效果。

建议每个主要场景至少运行 5 轮，并固定片源、窗口、显示刷新率、亮度和初始热状态。性能差异接近测量波动时，应扩大样本再做发布判断。

## 十二、实施路线与回滚策略

### 阶段 0　建立可比较的基线

建议先完成以下只读记录和测试准备。

- 两端主要页面的浅色、深色、纯黑及现有电视主题截图。
- 电视焦点移动、设置弹窗、搜索、播放器和字幕的录屏。
- 手机首页、弹层、播放、迷你播放器、PiP 及平板分栏的录屏。
- 现有启动、滚动、切换和持续播放指标。
- 各版本和设备的真实输出表面记录。

交付标准为后续每项视觉和性能变化都能与相同条件下的经典模式比较。

### 阶段 1　双端最小视觉试点

建议首批试做以下四个界面，便于比较效果和回滚。

1. 电视首页的左侧导航、顶部操作组和焦点卡片。
2. 手机首页的工具栏、底部导航和一个视频卡片。
3. 电视通用设置弹层。
4. 手机画质选择或账户 BottomSheet。

此阶段只使用模拟玻璃和可控的缓存背景。通过截图、视频和真实交互确定轮廓、透明度、层次、焦点及触摸反馈。

建议保留一个设置入口，便于同一设备动态比较经典、实色玻璃和模拟玻璃。

### 阶段 2　覆盖非播放界面

按实际组件复用关系扩展。

- 电视行、网格、Shorts、频道、搜索、设置、登录、配对、错误及加载。
- 手机个人、频道、搜索、播放列表、下载、设置、更新、投屏、账户和编辑弹窗。
- 两端文件选择器、文本输入和辅助界面。
- 适配全部主题、RTL、长标题、字体缩放和宽屏。

重点检查所有运行时设置背景的逻辑，避免部分页面在切换主题、滚动或重新绑定后恢复旧材质。

### 阶段 3　播放器和字幕

- 首先覆盖电视控制行及手机播放操作。
- 增加进度条、章节、音量、亮度、缓冲、提示、聊天、评论与推荐的统一设计。
- 保留普通字幕和双语字幕原有显示及揭示行为。
- 完成 SDR、HDR、迷你播放器、PiP、方向变化和投屏完整回归。
- 只启用模拟材质，直到视频性能指标通过。

### 阶段 4　局部真实背景效果

按风险逐级开放。

1. API 31 的非视频背景副本模糊。
2. API 31 的独立窗口背景模糊。
3. API 33 的背景图片 AGSL 折射。
4. API 37 的视频表面局部模糊。
5. SDK 37.2 普通界面实时 backdrop。
6. 经单独验证的高端设备动态折射。

每种能力独立开关、独立测试、独立回滚。较高版本能力不应成为旧版完成 UI 改造的依赖。

### 阶段 5　稳定发布

建议采用以下外观设置结构。

```text
外观
  主题
    跟随系统 / 浅色 / 深色 / 纯黑
    电视端保留现有主题选择

  界面风格
    经典
    液态玻璃

  玻璃效果
    自动
    轻量
    增强

  辅助显示
    减少透明度
    减少动态效果
    高对比度

  高级试验
    播放器区域模糊
    动态折射
```

试点期间沿用用户已有主题，液态玻璃由用户主动开启。试点达标后再考虑把轻量或自动档设为新用户默认值，高级播放器效果仍默认关闭。

### 回滚规则

- 经典风格优先于所有玻璃能力开关。
- 原有颜色方案、主题偏好和播放器表面设置保持独立。
- 单个页面失败时回退该页面的材质，其他页面继续使用通过验证的能力。
- AGSL 初始化失败后不反复重试，当前会话使用低一级材质。
- 布局或系统状态变化时清理 `RenderEffect`、背景监听器和视频模糊区域。
- 核心播放路径不依赖玻璃对象的初始化成功。
- 关闭玻璃模式后恢复原始 Drawable、背景 tint、内边距及焦点状态。
- 不因回滚删除账号、播放记录、字幕配置、下载记录或原有主题偏好。
- 建议按功能拆分提交，以便分别回滚设计资源、电视适配、移动适配和播放器增强。

## 十三、验收矩阵

### 13.1 环境矩阵

以下均为建议覆盖的测试类别，未确认当前实际拥有这些设备。

| 环境 | 必测能力 |
|---|---|
| API 17–20 旧电视或等效测试环境 | 应用加载、Drawable 兼容、无高版本类加载崩溃、焦点 |
| API 21–23 电视 | 低端模拟材质、透明弹层和播放 |
| API 24–28 电视 | SurfaceView 和 TextureView 现有路径、PiP 支持条件、遥控器 |
| 指定 API 26 兼容设备 | 原有不透明弹层兼容分支 |
| API 29–30 手机及电视 | 热状态变化、主题和基本图形效果 |
| API 31–32 | 窗口模糊开关、系统能力变化和回退 |
| API 33–36 | AGSL、局部背景模糊、HDR 和高刷新率 |
| API 37 | SurfaceView 区域模糊、播放和字幕 |
| SDK 37.2 设备或匹配模拟器 | 普通 UI backdrop、动画及能力回退 |
| 低内存电视盒子 | 快速焦点、列表预览、持续播放、内存 |
| 高分辨率电视 | UI 与视频分辨率差异、4K 视频、HDR、字幕和清晰度 |
| 手机窄屏 | 单手操作、底栏、键盘、导航手势和迷你播放器 |
| 平板及可调整窗口 | 600、840、1200dp 附近的布局切换，双栏、横竖屏及分屏 |

### 13.2 界面与交互验收矩阵

| 编号 | 场景 | 通过条件 |
|---|---|---|
| UI-01 | 电视首页连续移动焦点 | 每次只有一个明确焦点，首末项不裁切，无错误封面或高光残留 |
| UI-02 | 电视从栏目进入视频再返回 | 回到合理的原栏目和卡片位置，导航展开状态正确 |
| UI-03 | 电视长按、菜单键与返回 | 原有菜单和长按行为完整，不因玻璃宿主拦截输入 |
| UI-04 | 电视网格、Shorts、频道、双网格 | 各种封面比例、标题、焦点和加载状态一致 |
| UI-05 | 手机首页切换栏目、下拉刷新及快速滚动 | 无底栏遮挡、卡片复用错色、骨架残留 |
| UI-06 | 手机搜索、建议、语音与键盘 | 输入和清除正常，建议列表可见，键盘收起后布局恢复 |
| UI-07 | 两端账户、登录和设备配对 | 验证码、二维码和 URL 清晰，换色不会重复启动配对流程 |
| UI-08 | 浅色、深色、纯黑及电视现有主题 | 已显示页面、弹层与新打开页面颜色一致，无局部旧主题 |
| UI-09 | 普通设置、单选、多选和长列表 | 选中与焦点可区分，选项摘要可读，保存与取消正常 |
| UI-10 | 账户、画质、音轨、速度及字幕面板 | 所有项目可触达，面板高度与滚动边界正确 |
| UI-11 | 观看详情、评论、回复、编辑和直播聊天 | 长文本和输入框清楚，内容更新不导致材质闪烁 |
| UI-12 | 播放列表、相关推荐与队列 | 当前项和普通项清晰可区分，列表返回位置准确 |
| UI-13 | 下载、更新、投屏、连接失败及外部跳转 | 进度、取消、重试和远端状态可见，系统交接正常 |
| UI-14 | 平板双栏及窗口尺寸变化 | 无重叠或空栏，导航与分栏切换不丢失页面状态 |
| UI-15 | 屏幕旋转和 RTL | 返回、拖动、标题、焦点和系统栏位置正确 |
| UI-16 | 减少透明度与动画关闭 | 无持续动效，文字和焦点清晰，全部功能仍可访问 |

### 13.3 播放与字幕验收矩阵

| 编号 | 场景 | 通过条件 |
|---|---|---|
| PLAY-01 | 电视普通 SurfaceView 播放 | 控件显示隐藏不导致视频黑屏、额外重启或分辨率变化 |
| PLAY-02 | 电视 TextureView 偏好、旋转和翻转 | 延续原有功能路径，玻璃本身不触发额外表面切换 |
| PLAY-03 | 手机 SDR 播放 | 纹理交接正常，控制层不会模糊原生字幕和按钮 |
| PLAY-04 | 手机 HDR 轨道与 SDR 轨道切换 | 原有 `mHdrSurface` 和会话纹理恢复正确，无残留模糊区域 |
| PLAY-05 | 快速显示和隐藏控制层 | 进度、预览、长按和自动隐藏时序正确 |
| PLAY-06 | 拖动进度、双击、缩放、亮度和音量 | 原有手势优先级不变，焦点和触摸无冲突 |
| PLAY-07 | 双语字幕翻译中、完成及遮蔽 | 原文、译文、等待状态、揭示和重新遮蔽均按原逻辑执行 |
| PLAY-08 | 电视遥控器中央确认键揭示译文 | 字幕遮蔽且控件隐藏时保持原功能，其他状态正常控制播放器 |
| PLAY-09 | 手机字幕触摸和悬停 | 仅在原有允许条件下揭示，玻璃不抢事件 |
| PLAY-10 | 手机最小化、恢复和快速重复操作 | 无额外解码器重建、持续冻结或旧帧残留 |
| PLAY-11 | 系统 PiP 进入及退出 | 应用额外控件和效果清理正确，退出后正常恢复 |
| PLAY-12 | 后台播放、投屏及返回 | 不可见材质停止更新，不干扰现有播放会话 |
| PLAY-13 | 1080p、4K、直播及高动态场景 | 保持画质和字幕清晰，性能满足配对测试门槛 |
| PLAY-14 | 实时效果能力被系统关闭 | 自动转为可读模拟玻璃，无透明空板或控件消失 |
| PLAY-15 | 安全窗口与受限制内容 | 不依赖捕获，不移除安全限制，失去采样能力后正常呈现 |
| PLAY-16 | 连续播放及重复弹窗 | 无持续内存增长、明显额外发热或不断增加的丢帧 |

## 十四、需要产品方决定的权衡

| 决策 | 选项 | 推荐 |
|---|---|---|
| 玻璃覆盖程度 | 每个列表项使用独立玻璃，或主要用于操作与导航 | 推荐主要用于操作与导航，全套内容统一配色、圆角和状态 |
| 视觉基调 | 强烈透明和高饱和，或中性、克制、强调视频 | 推荐中性玻璃，焦点和按压时提高存在感 |
| 电视背景 | 持续跟随每个焦点变化，或延迟选择并缓存 | 推荐焦点稳定后更新，快速移动期间保持上一张背景 |
| 手机底部导航 | 贴边整条，或圆角浮动 | 推荐圆角浮动版本先做试点，保留现有动态菜单和安全区域 |
| 播放器 | 强制实时视频折射，或默认模拟玻璃 | 推荐默认模拟玻璃，区域模糊和折射逐级试验 |
| 低端设备 | 强制相同图形算法，或保留相同视觉层次并降低计算 | 推荐后者，低端仍保留边缘、焦点和统一材质 |
| 纯黑模式 | 大面积发光和半透明，或保留黑底 | 推荐保留黑底，玻璃局限于小面积操作区 |
| 代码路线 | 重写 UI 框架，或沿用现有 View 架构 | 推荐先沿用现有架构，降低播放器与焦点回归风险 |
| API 37.2 | 全工程立即升级，或独立试点 | 推荐独立试点，不让新 SDK 阻塞其他界面 |
| 既有用户默认外观 | 自动切换，或先保留原选择 | 推荐试点期间保留原选择，新默认值等视觉和性能验收后再决定 |

## 十五、最终建议

最有价值的第一轮成果应当是可以直接比较的双端应用内视觉样例。建议首先展示以下五个组合。

1. 电视首页导航、焦点卡片和背景切换。
2. 电视播放器控制行、进度预览及设置弹层。
3. 手机首页顶部栏、浮动底导航、视频卡片和迷你播放器。
4. 手机播放器、字幕、画质面板和评论。
5. 平板导航轨、播放分栏及双栏设置。

如果这五个组合的材质层次、焦点、文字和播放体验成立，再扩展到完整页面清单。这样能够尽早判断用户最关心的 UI 是否达到预期，同时避免在尚未确定视觉方向之前大范围修改播放器和底层图形代码。

综合现有源码及平台能力，可以保留两端现有基座，按设备能力提供不同层级的玻璃效果。普通界面可以在高版本 Android 上进一步实现真实背景模糊和局部折射。视频区域能否使用实时效果，需依据实际输出表面、SDK、设备合成能力及实测成本分别决定。

不建议把所有设备、所有页面、所有视频都运行相同的实时折射算法作为成功条件。更适合的目标是所有应用自有界面达到统一视觉质量，保证焦点、字幕、视频和触摸始终可靠，并让具备能力的设备获得更丰富的效果。

---

## 调研记录与验证边界

**基线**

已通过 Git 核对 `DualTube` 仓库、分支 `main` 和提交 `d87288a9e00036a4adbfb428b92adcf9c0a2a17e`。核对了共享代码和两端 `SharedModules` 的基线指针及与任务直接相关的配置声明。

**源码范围**

查阅了电视端应用模块、通用模块、本地 Leanback、播放器和桌面推荐相关源码，移动端 `stmobile` 应用、通用模块、Media3 播放器容器、现有测试及基准入口，两端文件选择器，以及必要的 `core` 字幕、样式、设置和视频范围识别代码。页面清单依据页面注册、Manifest、资源布局及实际创建和绑定路径整理。未逐个审阅所有第三方文件、全部语言资源和所有业务分支。

**资料范围**

采用 Apple 官方设计指南及 WWDC、Android Developers API 参考与版本差异、AOSP 图形及窗口文档、W3C 可访问性标准等一手资料。API 37 区域模糊和 SDK 37.2 backdrop 已交叉核对版本差异，相关链接已在正文对应位置列出。

本次只核对了第 2.5 节所列历史截图，没有采集 1.0.4 的新截图。调研中的样例代码尚未编译，玻璃效果未在真机或模拟器上运行。GPU 开销、HDR 合成、播放功耗、帧时间与无障碍服务需要在原型阶段验证。公式估算的颜色对比度仍需用实际背景和显示设备复核。
