"""Offline regression tests for the release gate, using aapt dump badging samples."""

import unittest

from check_release import MOBILE, TV, release_version, verify_badging


def release(name):
    return [
        {"package": TV, "versionCode": 114514, "versionName": name},
        {"package": TV + ".beta", "versionCode": 114514, "versionName": name},
        {"package": MOBILE, "versionCode": 114514, "versionName": name, "arm64": True},
    ]


def badge(package, abis):
    return (
        f"package: name='{package}' versionCode='114514' versionName='1.0.4' compileSdkVersion='37'\n"
        "application-label:'DualTube'\n"
        f"native-code: {abis}\n"
    )


class HistoryTest(unittest.TestCase):
    def test_numeric_version_order_and_independent_packages(self):
        history = release("1.0.9") + list(reversed(release("1.0.10")))
        self.assertEqual("1.0.10", release_version(history))

    def test_missing_stale_or_repeated_release(self):
        previous = release("1.0.3")
        current = release("1.0.4")
        for reason, data in [
            ("missing package", current[:2]),
            ("incomplete update", previous + current[:2]),
            ("duplicate", current + [current[0]]),
            ("out of order", current + previous),
        ]:
            with self.subTest(reason=reason), self.assertRaises(ValueError):
                release_version(data)

    def test_inconsistent_metadata(self):
        for field, value in [
            ("arm64", False), ("versionCode", 1), ("versionName", "1.0.5"), ("versionName", "1.0")
        ]:
            history = release("1.0.4")
            history[-1][field] = value
            with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                release_version(history)


class ApkTest(unittest.TestCase):
    def test_release_variants_and_abi_order(self):
        verify_badging(TV, "1.0.4", badge(TV, "'armeabi-v7a' 'arm64-v8a'"))
        verify_badging(TV + ".beta", "1.0.4", badge(TV + ".beta", "'arm64-v8a' 'armeabi-v7a'"))
        verify_badging(MOBILE, "1.0.4", badge(MOBILE, "'arm64-v8a'"))

    def test_mispackaged_apks(self):
        tv = badge(TV, "'arm64-v8a' 'armeabi-v7a'")
        mobile = badge(MOBILE, "'arm64-v8a'")
        for reason, package, badging in [
            ("beta as stable", TV, tv.replace(TV, TV + ".beta")),
            ("wrong client", MOBILE, tv),
            ("extra ABI", MOBILE, badge(MOBILE, "'arm64-v8a' 'x86'")),
            ("debug suffix", MOBILE, mobile.replace(MOBILE, MOBILE + ".debug")),
            ("missing native payload", MOBILE, mobile.split("native-code:")[0]),
            ("single ABI on TV", TV, badge(TV, "'arm64-v8a'")),
            ("stale APK", TV, tv.replace("1.0.4", "1.0.3")),
            ("wrong code", TV, tv.replace("114514", "1")),
            ("missing identity", TV, ""),
        ]:
            with self.subTest(reason=reason), self.assertRaises(ValueError):
                verify_badging(package, "1.0.4", badging)

    def test_debuggable_build_with_release_identity(self):
        # Configuring a release keystore can also give debug the release package name.
        debug = badge(MOBILE, "'arm64-v8a'") + "application-debuggable\n"
        with self.assertRaises(ValueError):
            verify_badging(MOBILE, "1.0.4", debug)


if __name__ == "__main__":
    unittest.main()
