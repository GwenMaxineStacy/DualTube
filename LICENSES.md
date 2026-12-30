# DualTube 许可与分发

## 应用与字幕核心

电视端和触屏端均将 [AISubtitleCore 源码](https://github.com/GwenMaxineStacy/AISubtitleCore/tree/54e7caa478ca5820c81c948db5aa5f51d1f081d4)
直接编入应用。包含该核心的 DualTube 组合应用整体按
[GNU AGPL 第 3 版，仅此版本](https://github.com/GwenMaxineStacy/AISubtitleCore/blob/54e7caa478ca5820c81c948db5aa5f51d1f081d4/LICENSE)
（`AGPL-3.0-only`）分发，适用下述有限例外。分开存放源码或更换应用名称不改变这些义务。

[第 7 条附加许可](https://github.com/GwenMaxineStacy/AISubtitleCore/blob/54e7caa478ca5820c81c948db5aa5f51d1f081d4/ADDITIONAL-PERMISSIONS.md)
仅允许 DualTube 及其修改版与指定的 J2V8 6.2.1 组合时，J2V8 自身继续采用 EPL-1.0。
该例外不允许闭源分发字幕核心、核心修改版或受 AGPL 覆盖的组合应用。
独立程序仅因与核心一同分发不会自动适用 AGPL。分发核心二进制本身仍须遵守 AGPL。

## 发布 APK 时

- 随附适用的许可文本、版权、修改说明和免责声明。保留核心的 `LICENSE` 和适用的
  `ADDITIONAL-PERMISSIONS.md`。修改版还须遵守 AGPL 第 5 条的相关要求。
- 通过网络提供 APK 时，可按 AGPL 第 6(d) 条在下载处同时提供免费、等同可访问的对应源码，
  或明确指向提供该源码的位置。使用与该 APK 匹配的提交，包含所有需要的子模块源码、
  修改及构建和安装脚本。单独下载不含子模块内容的主仓库 ZIP 不够。
- 保留 J2V8 的 EPL-1.0 声明，并按其第 3 条说明如何从分发者取得对应源码。
  修改版支持用户远程网络交互时，按 AGPL 第 13 条提供对应源码。

## 上游与独立组件

原有文件和组件各自的授权继续有效。单独使用这些上游材料时，可按各自的许可行使权利。

- [电视端 MIT](tv/LICENSE) 和 [触屏端 MIT](mobile/LICENSE)，以及各子目录的许可和版权声明。
- [第三方声明与社区数据使用条件](mobile/THIRD_PARTY_NOTICES.md)。数据授权与代码许可分开适用。
- [电视端 J2V8](https://github.com/yuliskov/SharedModules/blob/3ba376dd50714984705314680d9a28a24c06a96d/j2v8/LICENSE.txt)
  和 [触屏端 J2V8](https://github.com/aleixrodriala/SharedModules/blob/252138054d130b19de9826e45592cfb893f44f86/j2v8/LICENSE.txt)
  均采用 Eclipse Public License 1.0。
