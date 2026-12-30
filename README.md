<p align="center"><img src="docs/icon.png" width="128" alt=""></p>

<h1 align="center">Lyra for Android</h1>
<p align="center">A calm web browser for Android, built on its own WebKit engine.<br>
Спокойный браузер для Android на собственном движке WebKit.</p>

<p align="center"><a href="https://github.com/AfterColour/lyra-browser-android/releases">Releases</a>
 &nbsp;·&nbsp; <a href="https://github.com/AfterColour/lyra-browser">Lyra for Windows</a>
 &nbsp;·&nbsp; <a href="https://aftercolour.github.io/lyra-browser/">Website</a></p>

<p align="center">
<img src="docs/shots/start.webp" width="24%" alt="The start page: a night sky, the clock and favorites">
<img src="docs/shots/page.webp" width="24%" alt="A page with the address bar at the bottom">
<img src="docs/shots/tabs.webp" width="24%" alt="The overview of open tabs">
<img src="docs/shots/menu.webp" width="24%" alt="The menu over a page">
</p>

Most browsers on Android run on Chromium or on the WebView that comes with the phone. Lyra brings
its own WebKit, the engine of [Lyra for Windows](https://github.com/AfterColour/lyra-browser).

> **Lyra for Android is young.** It opens everyday sites, but some things are
> [still missing](#what-is-missing), and you may run into bugs. If you do, please
> [tell us](https://github.com/AfterColour/lyra-browser-android/issues).
>
> **Lyra для Android ещё молода.** Обычные сайты она открывает, но
> [умеет пока не всё](#what-is-missing), и ошибки возможны. Если что-то не работает,
> [напишите нам](https://github.com/AfterColour/lyra-browser-android/issues).

## Install

1. Download the `.apk` file of the newest version from
   [Releases](https://github.com/AfterColour/lyra-browser-android/releases) on your phone.
2. Open it. Android asks once whether your browser may install apps: allow it.

From version 0.0.2 on, Lyra looks for updates once a day, downloads them over Wi-Fi and offers to
install them. The first time, Android asks whether Lyra may install apps. To update from 0.0.1,
install the newer file over the old one. Your tabs, history and settings stay either way. You can
also [build Lyra yourself](BUILDING.md).

## What works

**Getting around**
- The address bar floats at the bottom of the screen, or at the top if you prefer, and shrinks
  while you scroll down. Swipe it sideways to change tabs, or up to see them all
- In the overview, swipe a tab to the side to close it; a closed tab can be brought back
- Suggestions from your history and bookmarks, a calculator, and search shortcuts that you can change:
  "yt cats" searches YouTube.
  Suggestions are made on the phone: nothing is sent while you type
- On a wide screen, such as an unfolded phone, the tabs stand in a column on the left; drag the
  handle on its border to make it wider or narrower
- Two sites side by side there: drag a tab from the column to one half of the page. The border between
  them moves, and pushes a site away at the end
- Pictures, links and selected text can be dragged to another page, and text and files from other apps too
- Groups of tabs, with a name and a color
- A site on the home screen, as an app: its own icon and a window without the bars of Lyra. Links to
  other sites open in Lyra. Extensions do not run in such a window

**Privacy**
- Ads and trackers are blocked with EasyList, EasyPrivacy and RuAdList; you can allow them on a
  single site
- Protection from tracking: sites do not learn the model of your phone, what they read back from a canvas
  or from audio to recognize it differs from site to site, and content of other sites in a page gets no
  cookies. Lyra asks sites not to sell or share your data, too (Global Privacy Control)
- A warning before a site opens that is known to steal passwords or card numbers. Addresses are checked
  on the phone
- A VPN for the browser alone: add the WireGuard file of your VPN service, such as Proton VPN, and pages go through its server.
  If the connection drops, Lyra stops the pages instead of loading them from your own address
- Another location for sites, with its time zone and, if you like, its language: the one of the VPN server, or a city you pick
- Tracking tags are removed from links, and Lyra asks before it opens a site without encryption
- Passwords, encrypted and kept on the phone unless you sync them. Lyra offers to save them as you sign in and fills
  them in when you pick one, after a fingerprint if you like. They come and go in .csv files, or you
  leave them to the password service of your phone
- A panel about the site you are on: whether the connection is encrypted, how much was blocked, what
  the site may do, and a button that deletes its data
- Pages run in a sandbox: a page that breaks into its own process does not get to your files, history
  or cookies, cannot connect to the network by itself and cannot start programs
- Private tabs, which leave no history or cookies once they are closed. Your fingerprint, face or screen lock
  can guard them when you come back to Lyra
- No account and no telemetry: [PRIVACY.md](PRIVACY.md)

**Pages**
- Translation of whole pages by Google, or by DeepL with a key of your own. The text of a page goes
  there only when you ask for a translation
- Video in a small window over other apps, sound that goes on in the background, buttons for both in
  the notifications, and the playback speed
- Calls with the camera and the microphone, on the sites you allow them. They go on in the background,
  and a notification shows which site has them, with a button to turn them off
- Select text to copy, share or look it up, or to make a link that leads right to those words
- Reader view: the article without the rest of the page, in the size, font and colors you choose
- Dark version of any site, desktop site, text size, find in page
- A look of its own for any site: its colors, font and text size, remembered for that site
- Articles read aloud, with the voices of your phone
- Bookmarks in folders, which you can take to other browsers and bring from them in an .html file
- Notifications from the sites you allow them, each with a button to block its site. Messages of chats and mail come
  while Lyra is closed, too, on phones with Google Play services
- Print a page or save it as a PDF file
- Volume of its own for any site, up to three times as loud
- Search by voice, with the speech app of your phone
- Downloads that go on in the background, file uploads, history

**Between devices**
- Bookmarks and open tabs on all your devices, and a page sent from one to another, if you turn it on;
  history, settings and passwords too, each with a switch of its own.
  They are kept in your own Google Drive or on your own WebDAV server, encrypted: the key stays on your
  devices. A new device joins by a QR code and your password for the sync.
  [Lyra for Windows](https://github.com/AfterColour/lyra-browser) takes part as well

**Extensions**
- Add them from the Chrome Web Store and Firefox Add-ons, or from a .crx, .xpi or .zip file. Lyra
  first shows what an extension will be able to do
- Those that block or change requests while they are made work too
- Their buttons are in the menu. Hold one for its settings or to remove it
- They do not run in private tabs

**Your look**
- The address bar the way you are used to: seven ready-made layouts, among them ones like Safari,
  Samsung Internet, Chrome and Firefox. Or put one together yourself: at the top or the bottom,
  floating or edge to edge, with the height, corners and buttons you want, clear or frosted, with a
  neon line while a page loads
- A start page with a night sky or other wallpaper, the Bing picture of the day or a photo of
  yours, and widgets: clock, search field, favorites, frequently visited sites, notes, a to-do
  list and the weather in a city you choose. Hold an empty place on it to move the widgets on their grid and to change their size
- A search field with a microphone for the home screen of the phone
- Light and dark colors, color sets and accents, or colors of your own
- Themes in .zip files from [themes.vivaldi.net](https://themes.vivaldi.net), the same ones that
  Lyra for Windows takes. Lyra is not affiliated with Vivaldi Technologies
- Twelve languages: English, Chinese, French, German, Italian, Japanese, Polish, Portuguese, Russian,
  Spanish, Turkish and Ukrainian

## What is missing

- Some of what extensions can ask of a browser: they cannot manage downloads or cookies
- Notifications of a closed site on phones without Google Play services

When Lyra starts for the first time, it downloads and prepares the ad filters while you go through the
welcome. Until that is done, pages still show ads.

## Requirements

Android 12 or newer, on a phone with a 64-bit ARM processor. Lyra has been tried on a Samsung
Galaxy Z Fold4 and in the Android emulator so far.

## Source and license

Lyra for Android is written in Kotlin with Jetpack Compose. Its own code is in this repository
under the [PolyForm Shield License 1.0.0](LICENSE.md): you may use it for any purpose, read it,
change it and share it, but not to make a product that competes with Lyra.

The engine is open source: WebKit with Lyra's changes is at
[AfterColour/lyra-webkit](https://github.com/AfterColour/lyra-webkit), and the part that connects it
to Android, based on Igalia's [WPE Android](https://github.com/Igalia/wpe-android), is at
[AfterColour/wpe-android](https://github.com/AfterColour/wpe-android). Other libraries are listed in
[THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

The name "Lyra" and the logo have their own rules: [TRADEMARKS.md](TRADEMARKS.md). Contributions
come with the terms in [CONTRIBUTING.md](CONTRIBUTING.md); how we talk to each other is in
[CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md). Vulnerabilities: [SECURITY.md](SECURITY.md).

If you like Lyra, you can support it on [GitHub Sponsors](https://github.com/sponsors/AfterColour).
