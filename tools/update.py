#!/usr/bin/env python3
"""Writes update.json, from which the installed copies of Lyra learn of a new version.

Usage: tools/update.py <Lyra-x.y.z.apk>

Takes the version from app/build.gradle.kts. Commit and push update.json only once the release with
the APK is published: Lyra starts to download it soon after.
"""
import hashlib
import json
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
build = open(os.path.join(ROOT, "app/build.gradle.kts"), encoding="utf-8").read()
version = re.search(r'versionName = "(.+?)"', build)[1]
apk = open(sys.argv[1], "rb").read()
name = f"Lyra-{version}.apk"
if os.path.basename(sys.argv[1]) != name:
    sys.exit(f"the version is {version}, so the file has to be {name}")
release = {"versionCode": int(re.search(r"versionCode = (\d+)", build)[1]), "version": version, "apks": {"arm64-v8a": {
    "url": f"https://github.com/AfterColour/lyra-browser-android/releases/download/v{version}/{name}",
    "size": len(apk), "sha256": hashlib.sha256(apk).hexdigest()}}}
with open(os.path.join(ROOT, "update.json"), "w", encoding="utf-8", newline="\n") as out:
    out.write(json.dumps(release, indent=2) + "\n")
print(json.dumps(release, indent=2))
