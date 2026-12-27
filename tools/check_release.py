"""Compare unsigned release APKs with the current DualTube update manifest."""

import argparse
import json
from pathlib import Path
import re
import subprocess

TV = "io.github.gwenmaxinestacy.dualtube.tv"
MOBILE = "io.github.gwenmaxinestacy.dualtube.mobile"
PACKAGES = {"tv": (TV, TV + ".beta"), "mobile": (MOBILE,)}
VERSION_CODE = 114514  # Constant across releases to allow installing older versions.


def release_version(history):
    latest = {}
    for record in history:
        package = record["package"]
        name = record["versionName"]
        if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", name):
            raise ValueError(f"{package}: invalid versionName {name!r}")
        if package in latest and tuple(map(int, name.split("."))) <= tuple(
            map(int, latest[package]["versionName"].split("."))
        ):
            raise ValueError(f"{package}: duplicate or out-of-order release {name}")
        latest[package] = record

    versions = set()
    for packages in PACKAGES.values():
        for package in packages:
            row = latest.get(package)
            if not row or row["versionCode"] != VERSION_CODE:
                raise ValueError(f"{package}: missing entry or incorrect versionCode")
            if package == MOBILE and row.get("arm64") is not True:
                raise ValueError(f"{package}: latest entry must declare arm64")
            versions.add(row["versionName"])
    if len(versions) != 1:
        raise ValueError(f"release versions disagree in history.json: {sorted(versions)}")
    return versions.pop()


def verify_badging(package, version, badging):
    expected = f"package: name='{package}' versionCode='{VERSION_CODE}' versionName='{version}'"
    lines = badging.splitlines()
    if "application-debuggable" in lines:
        raise ValueError(f"{package}: refusing a debuggable APK")
    identity = next((line for line in lines if line.startswith("package: ")), "")
    if not identity.startswith(expected):
        raise ValueError(f"expected {expected}, found {identity!r}")
    abi_line = next((line for line in lines if line.startswith("native-code: ")), "")
    abis = set(re.findall(r"'([^']+)'", abi_line))
    expected_abis = {"arm64-v8a"} if package == MOBILE else {"arm64-v8a", "armeabi-v7a"}
    if abis != expected_abis:
        raise ValueError(f"{package}: expected {sorted(expected_abis)}, found {sorted(abis)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("client", choices=PACKAGES)
    parser.add_argument("directory", type=Path, help="directory of release-named APKs")
    parser.add_argument("--aapt", default="aapt")
    args = parser.parse_args()
    manifest = Path(__file__).resolve().parents[1] / "history.json"
    version = release_version(json.loads(manifest.read_text(encoding="utf-8")))
    for package in PACKAGES[args.client]:
        suffix = ".arm64-v8a.apk" if package == MOBILE else ".apk"
        apk = args.directory / (package + suffix)
        badging = subprocess.check_output([args.aapt, "dump", "badging", str(apk)], encoding="utf-8")
        verify_badging(package, version, badging)
        print(f"Verified {apk.name} v{version} ({VERSION_CODE})")


if __name__ == "__main__":
    main()
