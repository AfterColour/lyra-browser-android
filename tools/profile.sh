#!/bin/sh
# Writes app/src/main/baseline-prof.txt, the code that Android compiles ahead of the first start of Lyra:
#   ./gradlew :app:assembleRelease -Pprofiling -Pabi=x86_64    and install it in an emulator
#   adb shell cmd package compile --reset io.github.aftercolour.lyra
#   start Lyra, open a page, the menu, the settings, the tabs and the address field
#   tools/profile.sh
set -e
app=io.github.aftercolour.lyra
adb shell cmd package dump-profiles --dump-classes-and-methods $app
# The libraries bring profiles of their own, and the names of generated classes change with each build.
adb exec-out cat /data/misc/profman/$app-primary.prof.txt | tr -d '\r' | grep -E 'L(io/github/aftercolour|org/wpewebkit)' |
    grep -vE 'ExternalSynthetic|\$\$Nest|r8\$|\$\$inlined' | LC_ALL=C sort > "$(dirname "$0")/../app/src/main/baseline-prof.txt"
