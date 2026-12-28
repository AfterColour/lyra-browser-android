#!/usr/bin/env python3
"""Writes app/src/main/assets/licenses.txt, the license texts that Settings > Licenses shows.

Usage: tools/licenses.py <cerbero with the engine built for arm64> [<folder with cerbero's downloaded sources>]

Every library of THIRD_PARTY_NOTICES.md gets a section with its own texts. The long texts that many of
them share are sections of their own at the end.
"""
import os
import re
import sys
import tarfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
CERBERO = sys.argv[1]
SOURCES = sys.argv[2] if len(sys.argv) > 2 else os.path.expanduser("~/.cache/cerbero-sources")
DIST = os.path.join(CERBERO, "build/dist/android_arm64/share/licenses")
WEBKIT = os.path.join(CERBERO, "build/sources/android_arm64/wpewebkit-git/Source")
SHARED = {"LGPL-2.1-or-later.txt": "GNU Lesser General Public License 2.1",
          "LGPL-2.0-or-later.txt": "GNU Library General Public License 2",
          "Apache-2.0.txt": "Apache License 2.0",
          "MPL-2.0.txt": "Mozilla Public License 2.0"}
LGPL21 = "Licensed under the GNU Lesser General Public License 2.1 or later. The text is at the end of this list."
IN_WEBKIT = [("WebKit", ["WebCore/LICENSE-APPLE"]), ("ANGLE", ["ThirdParty/ANGLE/LICENSE"]),
             ("Skia", ["ThirdParty/skia/LICENSE", "ThirdParty/skia/modules/skcms/LICENSE"]),
             ("WebRTC", ["ThirdParty/libwebrtc/Source/webrtc/LICENSE", "ThirdParty/libwebrtc/Source/LICENSE_THIRD_PARTY"]),
             ("PDF.js", ["ThirdParty/pdfjs/LICENSE", "ThirdParty/pdfjs/web/cmaps/LICENSE", "ThirdParty/pdfjs/web/standard_fonts/LICENSE_FOXIT",
                         "ThirdParty/pdfjs/web/standard_fonts/LICENSE_LIBERATION", "ThirdParty/pdfjs/web/wasm/LICENSE_OPENJPEG",
                         "ThirdParty/pdfjs/web/wasm/LICENSE_QCMS", "ThirdParty/pdfjs/web/wasm/LICENSE_JBIG2", "ThirdParty/pdfjs/web/iccs/LICENSE"]),
             ("dtoa", ["WTF/wtf/dtoa/LICENSE"]), ("fast_float", ["WTF/wtf/fast_float/LICENSE"]), ("simdutf", ["WTF/wtf/simdutf/LICENSE-simdutf.txt"]),
             ("simde", ["WTF/LICENSE-simde.txt"]), ("zmij", ["WTF/LICENSE-zmij.txt"]), ("LLVM and libc++", ["WTF/LICENSE-LLVM.txt", "WTF/LICENSE-libc++.txt"]),
             ("icu4x", ["JavaScriptCore/runtime/temporal/core/LICENSE-icu4x.txt"]),
             ("temporal_rs", ["JavaScriptCore/runtime/temporal/core/LICENSE-temporal_rs.txt"])]


def read(path):
    return open(path, encoding="utf-8", errors="replace").read()


def from_tarball(folder, files=r"(LICENSE|COPYING|COPYRIGHT|Copyright)(\.(txt|md|LIB))?"):
    """The license files at the top of a library's source archive."""
    for name in sorted(os.listdir(folder)):
        if re.search(r"\.(tar\.\w+|tgz)$", name):
            with tarfile.open(os.path.join(folder, name)) as tar:
                texts = []
                for member in tar:
                    if member.isfile() and re.fullmatch(r"(\./)?[^/]+/(" + files + ")", member.name):
                        texts.append(tar.extractfile(member).read().decode("utf-8", "replace"))
                return texts
        if name == "LICENSE":  # a git checkout
            return [read(os.path.join(folder, name))]
    return []


def main():
    sections, shared = [], {SHARED["LGPL-2.1-or-later.txt"], SHARED["Apache-2.0.txt"]}
    for name, files in IN_WEBKIT:
        texts = [read(os.path.join(WEBKIT, f)) for f in files]
        if name == "WebKit":
            texts.insert(0, "Parts are under the license below, parts under the GNU Lesser General Public License 2.1 or later.\n"
                         "Source code: https://github.com/AfterColour/lyra-webkit")
        sections.append((name, texts))
    sections.append(("WPE Android", [LGPL21 + "\nSource code: https://github.com/AfterColour/wpe-android"]))
    sections.append(("Kotlin, AndroidX, Jetpack Compose, ZXing", ["Licensed under the Apache License 2.0. The text is at the end of this list."]))
    sections.append(("WireGuard", [read(os.path.join(ROOT, "tools/wireguard-license.txt"))]))
    sections.append(("Readability", ["Copyright (c) 2010 Arc90 Inc\nLicensed under the Apache License 2.0. The text is at the end of this list."]))

    table = re.findall(r"^\| (\S+) \| (\S+) \| (.+?) \|$", read(os.path.join(ROOT, "THIRD_PARTY_NOTICES.md")), re.M)
    for name, version, license in table:
        if name == "Library":
            continue
        texts, folder = ["License: " + license], os.path.join(DIST, name)
        for f in sorted(os.listdir(folder)) if os.path.isdir(folder) else []:
            if f == "README-LICENSE-INFO.txt" or f.startswith("GPL-2.0") or not os.path.isfile(os.path.join(folder, f)):
                continue
            if f in SHARED:
                shared.add(SHARED[f])
                texts.append(SHARED[f] + " or later: the text is at the end of this list." if "GPL" in f else SHARED[f] + ": the text is at the end of this list.")
            else:
                texts.append(read(os.path.join(folder, f)))
        if len(texts) == 1:
            folders = [d for d in os.listdir(SOURCES) if re.fullmatch(re.escape(name) + r"-v?\d.*", d)] + [name] * os.path.isdir(os.path.join(SOURCES, name))
            own = from_tarball(os.path.join(SOURCES, folders[0])) if folders else []
            if "LGPL" in license:
                texts.append(SHARED["LGPL-2.1-or-later.txt"] + " or later: the text is at the end of this list.")
            elif license != "Public domain":
                texts += own or sys.exit("no license text for " + name)
        if name == "freetype":  # its LICENSE.TXT only names the other files
            texts += from_tarball(os.path.join(SOURCES, "freetype-" + version), r"docs/FTL\.TXT")
        sections.append((name + " " + version, texts))

    for f, title in SHARED.items():
        if title in shared:
            source = next(os.path.join(DIST, d, f) for d in sorted(os.listdir(DIST)) if os.path.exists(os.path.join(DIST, d, f)))
            sections.append((title, [read(source)]))
    with open(os.path.join(ROOT, "app/src/main/assets/licenses.txt"), "w", encoding="utf-8", newline="\n") as out:
        for name, texts in sections:
            text = "\n\n".join(t.replace("\r", "").replace("\f", "\n").strip("\n") for t in texts)
            out.write("==== " + name + "\n" + re.sub(r"^==== ", "=== ", text, flags=re.M) + "\n")
    print(len(sections), "sections")


main()
