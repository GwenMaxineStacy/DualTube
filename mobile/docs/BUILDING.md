# Building DualTube for phones and tablets

Use JDK 21 and the Android SDK platform `android-37.0` to match the
[DualTube workflow](../../.github/workflows/signed-release.yml). Set
`ANDROID_HOME` or put `sdk.dir` in `mobile/local.properties`.

```sh
git clone --recurse-submodules https://github.com/GwenMaxineStacy/DualTube.git
cd DualTube/mobile
./gradlew :smarttubetv:assembleStmobileDebug
```

The mobile app supports Android 7.0 (API 24) and later on **arm64-v8a**.
It builds a single ARM64 APK. Use an ARM64 device or compatible emulator.
The old NewTube `-PemulatorAbi` switch does not add an x86_64 variant here.

Install the debug build from the `mobile` directory after substituting the device serial.

```sh
adb -s DEVICE_SERIAL install -r smarttubetv/build/outputs/apk/stmobile/debug/smarttubetv-stmobile-debug.apk
```

Without `mobile/keystore.properties`, debug builds use the debug key and
`io.github.gwenmaxinestacy.dualtube.mobile.debug`. They can coexist with the
release app. With a release keystore configured, debug uses the release
identity. Check the installed package and signature before replacing an app.

## Tests and release builds

```sh
./gradlew :common:testDebugUnitTest \
  :smarttubetv:testStmobileDebugUnitTest \
  :sabr-media3:testDebugUnitTest \
  :slidableactivity:testDebugUnitTest
./gradlew :smarttubetv:assembleStmobileRelease
```

The four test tasks include the DASH manifest equivalence tests. The separate
`SourceBuildCpuBenchTest` is opt-in and skips when `NEWTUBE_BENCH_DIR` is unset.
To reproduce it without writing into a submodule, run the following in a POSIX
shell from `mobile/`. The benchmark reads local player responses and writes
timings and manifest dumps to the temporary directory. Keep these dumps local.

```sh
bench_dir="$(mktemp -d)" || exit 1
cp MediaServiceCore/youtubeapi/src/test/resources/video_info/player_2026_09/*.json "$bench_dir/" || exit 1
NEWTUBE_BENCH_DIR="$bench_dir" ./gradlew --rerun-tasks :smarttubetv:testStmobileDebugUnitTest
```

Gradle writes the release APK under `smarttubetv/build/outputs/apk/stmobile/release/`.
Without the private keystore, this APK is unsigned. The repository workflow
checks the unsigned APK against [history.json](../../history.json) and signs
it in a separate job. It uses NDK `21.0.6113669` and passes the path to
`profgen` from command-line tools 23.0 to embed the install-time ART profile.
Local builds can proceed without the embedded profile.

The convenience copies under `smarttubetv/build/outputs/renamed_apks/` retain
the upstream prefix, e.g. `stmobileDebug/NewTube_1.0.6_arm64-v8a.apk` for
version 1.0.6. The distributed file is
`io.github.gwenmaxinestacy.dualtube.mobile.arm64-v8a.apk`.
Follow the [repository release instructions](../../README.md#构建测试与发布).

## Source layout

- [stmobile](../smarttubetv/src/stmobile) contains the touch UI and Media3 player.
- [common](../common) contains presenters, settings and account code. Both clients compile the pinned [shared core](../../core).
- [Mobile port notes](mobile-port/HANDOFF.md) and [upstream release notes](releases/) describe NewTube history. For current DualTube package names, versions and build outputs use the [app build file](../smarttubetv/build.gradle) and the root workflow.
