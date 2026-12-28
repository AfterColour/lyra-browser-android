# Third-party software

Lyra's own code is under the [PolyForm Shield License 1.0.0](LICENSE.md). The open-source software
below keeps its own licenses.

**The engine.** WebKit, under the LGPL 2.1 and BSD licenses, with Lyra's changes:
[AfterColour/lyra-webkit](https://github.com/AfterColour/lyra-webkit), branch `lyra-android-engine`.

**WPEView**, the Android view of the engine, by Igalia, under the LGPL 2.1, with Lyra's changes:
[AfterColour/wpe-android](https://github.com/AfterColour/wpe-android), branch `lyra`.

**Kotlin, AndroidX and Jetpack Compose**, under the Apache License 2.0.

**Readability**, by Arc90 and Mozilla, under the Apache License 2.0, finds the article for the reader
view: [mozilla/readability](https://github.com/mozilla/readability).

**ZXing**, by the ZXing authors, under the Apache License 2.0, reads and draws the QR codes of the synchronization:
[zxing/zxing](https://github.com/zxing/zxing).

**WireGuard**, by Jason A. Donenfeld and the WireGuard project, makes the connection of the VPN. Lyra has `libwg-go.so`
of [WireGuard for Android](https://git.zx2c4.com/wireguard-android) (Apache License 2.0), which is made of
[wireguard-go](https://git.zx2c4.com/wireguard-go) (MIT License) and [Go](https://go.dev) (BSD license).
WireGuard is a registered trademark of Jason A. Donenfeld.

**Filter lists.** Lyra downloads EasyList and EasyPrivacy (<https://easylist.to>) and RuAdList
(<https://forums.lanik.us>); they are not part of the app. Nor is the list of deceptive sites, which it
downloads from [Phishing.Database](https://github.com/Phishing-Database/Phishing.Database) (MIT License).

You may replace the LGPL libraries in your copy of Lyra with your own builds: they are separate
`.so` files, and [LICENSE.md](LICENSE.md) allows repackaging and signing the app for that.
The texts of all licenses are in the app, under Settings → Licenses, and in
[licenses.txt](app/src/main/assets/licenses.txt). The sources of
the LGPL and MPL libraries are published with every release. [BUILDING.md](BUILDING.md) tells how all of it is built.

## Libraries built with the engine

The versions and source addresses come from the recipes of
[Cerbero](https://github.com/Igalia/wpe-android-cerbero) at commit `48169609`.

| Library | Version | License |
|---|---|---|
| bzip2 | 1.0.8 | bzip2 License |
| ca-certificates | 2016-09-22 | MPL-2.0 |
| cairo | 1.18.4 | LGPL-2.1 or MPL-1.1 |
| curl | 8.12.1 | curl License |
| dav1d | 1.4.1 | BSD-2-Clause |
| expat | 2.7.1 | MIT |
| ffmpeg | 7.1 | LGPL-2.1+ |
| flac | 1.4.3 | BSD-3-Clause |
| fmt | 12.1.0 | MIT |
| fontconfig | 2.16.1 | MIT |
| freetype | 2.13.3 | FreeType License |
| fribidi | 1.0.16 | LGPL-2.1+ |
| gdk-pixbuf | 2.42.12 | LGPL-2.0+ |
| gettext | 0.21 | LGPL-2.1+ (libintl) |
| glib | 2.82.4 | LGPL-2.0+ |
| glib-networking | 2.90.0 | LGPL-2.1+ with OpenSSL exception |
| graphene | 1.10.8 | MIT |
| gst-editing-services-1.0 | 1.28.8 | LGPL-2.1+ |
| gst-libav-1.0 | 1.28.8 | LGPL-2.1+ |
| gst-plugins-bad-1.0 | 1.28.8 | LGPL-2.1+ |
| gst-plugins-base-1.0 | 1.28.8 | LGPL-2.1+ |
| gst-plugins-good-1.0 | 1.28.8 | LGPL-2.1+ |
| gst-plugins-ugly-1.0 | 1.28.8 | LGPL-2.1+ |
| gst-rtsp-server-1.0 | 1.28.8 | LGPL-2.1+ |
| gstreamer-1.0 | 1.28.8 | LGPL-2.1+ |
| harfbuzz | 10.4.0 | MIT |
| icu | 70.1 | ICU License |
| json-glib | 1.10.6 | LGPL-2.1+ |
| ladspa | 1.15 | LGPL-2.1+ |
| lame | 3.100 | LGPL-2.0+ |
| lcevcdec | 4.0.4 | BSD-3-Clause-Clear |
| libass | 0.17.3 | ISC |
| libdv | 1.0.0 | LGPL-2.1+ |
| libepoxy | 1.5.10 | MIT |
| libffi | 3.2.9999.5 | MIT |
| libjpeg-turbo | 3.1.0 | IJG, BSD-3-Clause, Zlib |
| libnice | 0.1.24 | LGPL-2.1 or MPL-1.1 |
| libogg | 1.3.5 | BSD-3-Clause |
| libpng | 1.6.56 | libpng License |
| libpsl | 0.21.5 | MIT |
| librtmp | 2.4_p20200229 | LGPL-2.1+, MIT |
| libsoup | 3.6.6 | LGPL-2.0+ |
| libsrtp | 2.8.0 | BSD-3-Clause |
| libtheora | 1.1.1 | BSD-3-Clause |
| libvorbis | 1.3.7 | BSD-3-Clause |
| libvpx | 1.14.1 | BSD-3-Clause |
| libwebp | 1.2.2 | BSD-3-Clause |
| libxml2 | 2.14.5 | MIT |
| libxslt | 1.1.42 | MIT |
| mpg123 | 1.32.7 | LGPL-2.1+ |
| nghttp2 | 1.64.0 | MIT |
| opencore-amr | 0.1.6 | Apache-2.0 |
| openh264 | 2.6.0 | BSD-2-Clause |
| openjpeg | 2.5.3 | BSD-2-Clause |
| openssl | 3.5.9 | Apache-2.0 |
| openxr | 1.1.52 | Apache-2.0 |
| opus | 1.5.2 | BSD-3-Clause |
| orc | 0.4.42 | BSD-3-Clause |
| pango | 1.56.2 | LGPL-2.0+ |
| pcre2 | 10.42 | BSD-3-Clause |
| pixman | 0.46.4 | MIT |
| qrencode | 4.1.1 | LGPL-2.1+ |
| sbc | 2.0 | LGPL-2.1+ |
| soundtouch | 2.4.1 | LGPL-2.1+ |
| spandsp | 0.0.6 | LGPL-2.1+ |
| speex | 1.2.1 | BSD-3-Clause |
| sqlite3 | 3.49.1 | Public domain |
| srt | 1.5.6 | MPL-2.0 |
| svt-av1 | 2.1.2 | BSD-3-Clause |
| taglib | 1.13.1 | LGPL-2.1 or MPL-1.1 |
| tiff | 4.5.0 | libtiff License |
| tinyalsa | 2.0.0 | BSD-3-Clause |
| vo-aacenc | 0.1.3 | Apache-2.0 |
| vvdec | 3.1.0 | BSD-3-Clause-Clear |
| wavpack | 5.8.1 | BSD-3-Clause |
| webrtc-audio-processing | 2.1 | BSD-3-Clause |
| xkbcommon | 1.0.3 | MIT |
| zbar | 0.23.93 | LGPL-2.1+ |
| zlib | 1.3.1 | Zlib |
