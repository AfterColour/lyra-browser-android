#!/usr/bin/env python3
"""Writes update.json, from which the installed copies of Lyra learn of a new version.

Usage: tools/update.py <Lyra-x.y.z.apk>

Takes the version from app/build.gradle.kts. Commit and push update.json only once the release with
the APK is published: Lyra starts to download it soon after. The APK has to have the key of the
releases, or Android does not install it over the older versions. Needs ANDROID_HOME and Java.
"""
import glob
import hashlib
import json
import os
import re
import subprocess
import sys

CERTIFICATE = "2bc5d1bfd4e4e4c8eb6f1d80d7f5096b6eab39c0ede6f4aaa795eb550c51f69d"
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
build = open(os.path.join(ROOT, "app/build.gradle.kts"), encoding="utf-8").read()
version = re.search(r'versionName = "(.+?)"', build)[1]
apk = open(sys.argv[1], "rb").read()
name = f"Lyra-{version}.apk"
if os.path.basename(sys.argv[1]) != name:
    sys.exit(f"the version is {version}, so the file has to be {name}")
signers = glob.glob(os.path.join(os.environ["ANDROID_HOME"], "build-tools", "*", "lib", "apksigner.jar"))
certificates = subprocess.run(["java", "-jar", sorted(signers)[-1], "verify", "--min-sdk-version", "31", "--print-certs", sys.argv[1]],
                              capture_output=True, text=True, check=True).stdout
if CERTIFICATE not in certificates:
    sys.exit("the APK does not have the key of the releases")
release = {"versionCode": int(re.search(r"versionCode = (\d+)", build)[1]), "version": version, "apks": {"arm64-v8a": {
    "url": f"https://github.com/AfterColour/lyra-browser-android/releases/download/v{version}/{name}",
    "size": len(apk), "sha256": hashlib.sha256(apk).hexdigest()}}}
with open(os.path.join(ROOT, "update.json"), "w", encoding="utf-8", newline="\n") as out:
    out.write(json.dumps(release, indent=2) + "\n")
print(json.dumps(release, indent=2))
