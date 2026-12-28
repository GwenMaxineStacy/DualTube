# DASH 点播的动态多 CDN 加载

电视端和触屏端共用同一套选路逻辑。播放器照常请求视频。当前播放地址给出多个候选节点、服务器支持安全分段且视频段足够大时，主节点从这一段的开头开始传输，另一个节点同时取回尾段。解码器始终按字节顺序读到一个连续的视频段。

两条线路如果共用同一个带宽瓶颈，多开连接可能没有收益。播放器用实际视频数据评估是否继续并发，无需配置节点，也不会额外发起测速请求。失败后重取数据可能增加网络流量。

## 哪些请求可以并发

- [电视端](../tv/common/src/main/java/com/liskovsoft/smartyoutubetv2/common/exoplayer/ExoMediaSourceFactory.java)和[触屏端](../mobile/smarttubetv/src/stmobile/java/com/newtube/mobile/player/Media3SourceFactory.java)只在静态 DASH 点播路径接入。直播、SABR、HLS、普通文件直连、音频和字幕沿用原有逻辑。
- [CdnRoutes](src/main/java/io/github/dualtube/media/CdnRoutes.java) 从当前 HTTPS 视频地址的 `mn` 和 `fvip` 读取线路信息。主机必须与首个网络标识匹配，备用主机只能属于 `googlevideo.com` 且来自本次地址公布的网络。原查询串逐字保留，备用请求追加 `fallback_count`。地址变化时重新建立候选和统计，不保存跨视频的节点名单。
- 只拆分长度已知、不带自定义请求头或请求体的 GET 视频范围。已有 `range`、`sq` 或直播标记的地址直接走单路。首次请求通常是初始化段或索引，按原路径读取。只有它或后续请求证实支持范围读取，下一次至少 512 KiB 的合格请求才会尝试并发。
- 触屏端先检查媒体缓存，缓存命中不触发第二路下载。原有的启动回退、播放地址刷新和就绪等待仍然生效。

## 如何调整分工

[RouteWindow](src/main/java/io/github/dualtube/media/RouteWindow.java) 先试当前地址中未测过的候选，之后比较实测吞吐量。每次只选一个备用节点。

1. 备用节点第一次承担约三分之一的字节。之后用两路单位时间内传输的字节数修正比例，新样本权重为 40%。备用占比限制在八分之一到三分之二之间，并且最多缓存 1 MiB 尾段。
2. 如果开始只读过小索引，成功并发两段后，下一段用单路做对照。已有完整对照段时，每成功并发八段再测一次。耗时低于 20 毫秒的单路样本不参与速度比较。
3. 对同一候选，若 90 秒内最近两次并发的吞吐量都比单路提高不到 5%，暂停使用它 30 秒。传输失败按连续失败次数冷却 15、30、60、120 秒，之后可以重新尝试。
4. 备用节点返回 HTTP 429 或 503 时，当前播放地址的所有备用请求都暂停。支持 [Retry-After 的秒数和 HTTP 日期](https://www.rfc-editor.org/rfc/rfc9110.html#section-10.2.3)，最少等待 15 秒，缺失或无效时默认等待 60 秒。

## 出错时怎样保住已有进度

[ParallelRange](src/main/java/io/github/dualtube/media/ParallelRange.java) 让播放器直接读取主节点返回的内容。整个进程最多同时运行两个辅助任务，不排队积压旧视频请求。切视频或中断加载时取消仍在运行的下载。

- **备用节点慢或失败**。主段读完后，根据已收到的字节和主路速度决定是否等待，最多再等 150 毫秒。需要回退时，主节点只补尚未交付的尾段。
- **主节点中途断流**。如果尾段已通过校验，允许同一备用节点补一次前段的缺口。补齐失败就交回播放器原有错误处理。取消操作不会触发补取。
- **内容不一致**。[RangeHttp](src/main/java/io/github/dualtube/media/http/RangeHttp.java) 使用 `Range` 和 `If-Range`，要求备用节点返回 206，不跟随重定向。[RangeProof](src/main/java/io/github/dualtube/media/RangeProof.java) 核对起止位置、文件总长、编码、声明长度和版本标识。优先使用强 ETag。无 ETag 时，仅当服务端的 `Date` 比 `Last-Modified` 至少晚 60 秒才采用后者。异常或版本不一致的尾段会丢弃。参见 [HTTP 分段合并](https://www.rfc-editor.org/rfc/rfc9110.html#section-15.3.7.3)和[修改时间作为校验标识的条件](https://www.rfc-editor.org/rfc/rfc9110.html#section-8.8.2.2)。

## 验证

在仓库根目录按[构建说明](../README.md)为电视端选择 JDK 17，为触屏端选择 JDK 21。以下命令只运行相关用例。

```sh
(cd tv && ./gradlew :common:testStbetaDebugUnitTest \
  --tests 'io.github.dualtube.media.*' --tests '*DashCdnDataSourceTest')
(cd mobile && ./gradlew :common:testDebugUnitTest \
  --tests 'io.github.dualtube.media.*' \
  :smarttubetv:testStmobileDebugUnitTest --tests '*DashCdnDataSourceTest')
```

[共享测试](src/test/java/io/github/dualtube/media/) 用合成地址和可控数据源验证字节顺序、错误回退、冷却和取消。[电视端适配测试](../tv/common/src/test/java/com/liskovsoft/smartyoutubetv2/common/exoplayer/DashCdnDataSourceTest.java)与[触屏端适配测试](../mobile/smarttubetv/src/test/java/com/newtube/mobile/player/DashCdnDataSourceTest.java)核对请求偏移、缓存键和带宽统计。触屏端还会用实际媒体缓存验证重复读取时不再联网。

要衡量真实收益，请在同一设备和网络下固定视频、清晰度和缓存状态，对比首帧时间、缓冲次数与时长、实际传输字节数。两个主机名可能指向共享链路。合成测试的耗时变化不能直接换算成真实播放的卡顿降幅。
