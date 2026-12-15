# DualTube

两个客户端共用的 Android 字幕和更新源码，由宿主的 `common` 模块编译。仅使用用户自行配置的 AI 接口。

两个客户端默认使用仓库内的 `core`。构建前在仓库根目录执行 `git submodule update --init --recursive` 获取播放器依赖。

在 `mobile` 运行 `./gradlew clean :common:testDebugUnitTest --tests "*captions.*"`，在 `tv` 运行 `./gradlew clean :common:testStbetaDebugUnitTest --tests "*captions.*"`。

以 Read Frog `644251777889cc420af61805ca099463427df293` 的字幕行为为对照，使用独立的 Android 实现。未完成的测试不能作为行为等价的证据。
