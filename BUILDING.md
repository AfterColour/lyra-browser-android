# Building Lyra for Android

Lyra consists of three parts, each in a repository of its own:

| Part | Repository |
|---|---|
| The app | this one |
| WPEView, the Android view of the engine | [AfterColour/wpe-android](https://github.com/AfterColour/wpe-android), branch `lyra` |
| The WebKit engine | [AfterColour/lyra-webkit](https://github.com/AfterColour/lyra-webkit), branch `lyra-android-engine` |

You need Linux (Ubuntu 24.04 in WSL works), JDK 17, the Android SDK and the NDK version that
`gradle/libs.versions.toml` of wpe-android names. Building the engine takes several hours and tens
of gigabytes of disk space.

## 1. WPEView

```bash
git clone -b lyra https://github.com/AfterColour/wpe-android.git ~/src/wpe-android
```

Its README lists the packages to install and has a script that installs the NDK.

## 2. The engine

The engine and its libraries are built by Igalia's fork of Cerbero. `engine/cerbero.patch` makes it
take WebKit from lyra-webkit.

```bash
git clone https://github.com/Igalia/wpe-android-cerbero.git ~/src/cerbero-lyra
cd ~/src/cerbero-lyra
git checkout 481696098dea2b1610bd105e98b4787399a5d833
git apply <lyra-browser-android>/engine/cerbero.patch
./cerbero-uninstalled -c config/cross-android-arm64 bootstrap
./cerbero-uninstalled -c config/cross-android-arm64 package -f wpewebkit
```

Then hand the packages to WPEView:

```bash
cd ~/src/wpe-android
tools/scripts/bootstrap.py --arch=arm64 --cerbero ~/src/cerbero-lyra
```

For the emulator, do the same with `cross-android-x86-64` and `--arch=x86_64`.

## 3. The app

```bash
cd <lyra-browser-android>
export ANDROID_HOME=$HOME/Android/Sdk
./gradlew :app:assembleRelease -Pabi=arm64-v8a
```

The APK is in `app/build/outputs/apk/release`.

| Option | Meaning |
|---|---|
| `-PwpeAndroidDir=<path>` | where wpe-android is, if not in `~/src/wpe-android` |
| `-Pabi=arm64-v8a` | build for one processor: `arm64-v8a` for phones, `x86_64` for the emulator. Without it both APKs carry the media plugins of both |
| `-PlyraGoogle=<file>` | the JSON file of an OAuth client of the type "Desktop app" from a Google Cloud project with the Drive API; without it Lyra does not offer Google Drive for the sync, only a WebDAV server. A build with `-PlyraSigning` needs it |
| `-PlyraSigning=<file>` | a properties file with `storeFile`, `storePassword`, `keyAlias` and `keyPassword` |
| `-PsyncServer=http://127.0.0.1:8795` | for tests of the synchronization with `tests/sync/drive.py` of Lyra for Windows instead of Google Drive; adds the checks in [SyncChecks.kt](app/src/synctest/java/io/github/aftercolour/lyra/SyncChecks.kt), which says how to run them |

Without `-PlyraSigning` the APK gets the debug key of your computer. Android installs it, but not
over a Lyra that was signed with another key: that one has to be removed first, and its data goes
with it.

When a library changes, update its line in `THIRD_PARTY_NOTICES.md` and run
`tools/licenses.py ~/src/cerbero-lyra`, which writes the texts for Settings → Licenses.

The GPL decoders for AC-3 and DTS that Cerbero builds are left out of the APK, because the GPL does
not go together with Lyra's license.
