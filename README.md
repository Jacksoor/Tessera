# Tessera

*Built with AI, made with and for humans.*

> Hey, thanks for checking out my Android Launcher. I was a long time user of Nova and loved its
> customizability. I wasn't satisfied with any open source offerings and none worked the way I want to
> customize my launcher. I built this fully with AI and I know this is controversial but I truly
> believe there's a difference between the usual slop and thoroughly designed and tested apps. I wouldn't
> have been able to create this app in my free time in this fidelity and I don't think I could've done
> a better job anyway. The rest of the description is fully AI generated.
>
> — Jacksoor

<p align="center">
  <img src="docs/media/tessera.webp" width="280"
    alt="Tessera in motion: swiping between home pages, opening a folder, then the app drawer and its tabs">
</p>

A home screen app (launcher) for Android 11 and newer, built with Jetpack Compose and Material You.
Tessera keeps things where you put them: folders that never reshuffle, a home screen and app drawer
that share one grid, and drawer tabs you can sort your apps into.

<p>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="200"
    alt="Home screen with a clock widget, folders and the dock in Material You colours">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="200"
    alt="Open folder lined up with the home screen grid, over a blurred home screen">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="200"
    alt="App drawer with the tabs All, Work, Media and Travel, and search at the bottom">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="200"
    alt="Pulling past the last drawer tab asks for a fingerprint before hidden tabs appear">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="200"
    alt="Resizing a clock widget with handles, padding and scale">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="200"
    alt="Per-page grid editor with a live preview of 6 columns and 7 rows">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/7.png" width="200"
    alt="Introduction page Make it yours, with the colour and icon choices">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/8.png" width="200"
    alt="Second home page in Tessera's own colours, with an analog clock widget">
</p>

## Features

- **One grid everywhere.** Home pages and the app drawer use the same grid. Each home page has its own
  rows and columns, with a live preview while you change them.
- **Dock** across all pages; it can hold folders too.
- **Wallpaper scrolls with your pages** (can be turned off). A still image that's cropped to the
  screen has nothing to scroll; live wallpapers and wider images move.
- **App drawer with tabs.** Sort apps into tabs such as Games or Work; a tab remembers an app you
  uninstall and takes it back when you reinstall it. New apps get a dot and a suggested tab; "Sort
  apps into tabs" goes through the unsorted ones quickly. Search sits at the bottom, within thumb
  reach. Drag an app upwards out of the drawer to drop it on a home page.
- **Hidden tabs.** Tabs you don't want on show stay hidden until you pull past the first tab (or
  past the last home page). Optionally they ask for your fingerprint or screen lock first.
- **Folders that stay put.** A folder opens as a small popup where you tapped it, over a blurred
  home screen. Adding an app never moves the ones already there, so your muscle memory keeps working.
- **Widgets at any size.** Resize widgets freely in grid cells, regardless of the size their app asks for.
- **Themed icons for every app.** Material You tinted icons, also for apps that don't ship a
  monochrome icon, with a per-icon editor. Custom icons and names per app.
- **Clean look.** Hide app names and folder names separately.
- **Backup:** export your whole setup (pages, dock, folders, widgets' places, drawer tabs, custom names
  and icons, settings) to one file and restore it later or on a new phone.
- **Import** your layout from NeoLauncher or Nova Launcher backups: pages, dock, folders, drawer tabs
  and hidden apps.
- **Shake to report** a problem: a report with a screenshot stays on your phone until you decide to
  share it (see Privacy).

## Languages

English, German, French, Spanish, Portuguese (Brazil), Russian, Japanese, Chinese (Simplified) and
Indonesian. Tessera follows the phone's language; to pick another one for Tessera alone, open
Tessera's **Settings › About › Language** (it opens Android's per-app language screen; Android 13
and newer).

The translations are AI-generated. Corrections are very welcome as pull requests, and new languages
from native speakers: see [Translations](CONTRIBUTING.md#translations).

## Install

- **GitHub Releases:** download the APK from the
  [latest release](https://github.com/Jacksoor/Tessera/releases/latest). Each release lists the APK's
  SHA-256 checksum.
- **Obtainium:** [add Tessera to Obtainium](https://apps.obtainium.imranr.dev/redirect?r=obtainium://add/https://github.com/Jacksoor/Tessera)
  (or add `https://github.com/Jacksoor/Tessera` by hand) to get updates from GitHub Releases.
- **jStore:** my own F-Droid repository with the same APKs. Open
  [jacksoor.github.io/jStore](https://jacksoor.github.io/jStore/) on your phone and tap
  **Add to F-Droid** (works with F-Droid, Droid-ify and Neo Store).
- **F-Droid:** coming later (F-Droid takes new apps once they're six months old).

Every source ships the same APK, signed with the Tessera key: F-Droid will build Tessera itself and
publish our signed APK only if its build is identical (see
[Reproducible builds](CONTRIBUTING.md#reproducible-builds)). So you can switch between GitHub,
Obtainium, jStore and F-Droid without reinstalling.

After installing, open Tessera and choose **Settings › Default home app**.

## Privacy

Tessera has no internet permission and no analytics. Everything stays on your phone.

Problem reports are saved on the phone only. **Report on GitHub** first shows you exactly what will
be posted (GitHub issues are public), then opens a prefilled issue in your browser; nothing is sent
until you press Submit there. Names of apps and tabs in hidden tabs are always left out of reports.

Tessera asks for these permissions:

| Permission | Why |
|---|---|
| See all apps (`QUERY_ALL_PACKAGES`) | A launcher has to list every app you can open. |
| Expand status bar | Swipe down on the home screen to open notifications. |
| Request uninstall | Uninstall an app from its long-press menu (Android asks you to confirm). |
| Vibrate | Haptic feedback for drags and the shake report. |
| Wallpaper hints | Wallpaper effects behind open folders and the drawer. |

## Android 11 and 12

Tessera runs on Android 11 and newer. Some things depend on newer Android versions and are reduced there:

- **Colours (Android 11):** no Material You. Tessera uses its own fixed colours, taken from its icon,
  and the Material You switch is hidden.
- **No blur (Android 11):** an open folder dims the home screen instead of blurring it and the wallpaper.
- **Themed icons (Android 11 and 12):** every app gets Tessera's generated themed icon, because apps'
  own monochrome icons come with Android 13.
- **No per-app language (Android 11 and 12):** Tessera follows the phone's language, and
  Settings › About › Language is hidden.
- **Widgets (Android 11):** a new widget's size is estimated from its minimum size, since widgets
  name their size in cells only from Android 12 on.

## Known limitations

These apply to every home screen app other than the one built into the phone:

- **Predictive back to home.** With gesture navigation, swiping back out of an app normally shows the
  app shrinking towards the home screen while you hold the swipe. Android plays that preview only for
  the phone's built-in launcher; with Tessera the app simply closes when you let go.
- **Recents and quick switch.** The recent apps screen (swipe up and hold) and switching apps along
  the bottom edge are provided by the phone's built-in launcher, so they keep its look.

## Build

Build requirements:

- JDK 21 (the Gradle toolchain asks for 21; the release builds use 21 too)
- Android SDK Platform 37 (`platforms;android-37.0`) and Build-Tools 36.0.0, the version Android
  Gradle Plugin 9.2 uses (Gradle downloads both if the SDK licences are accepted)
- nothing else: Gradle 9.4.1 comes through the wrapper (its checksum is pinned in
  `gradle/wrapper/gradle-wrapper.properties`), and there's no NDK, no native code and no extra tooling.
  On Linux, `./gradlew :app:assembleRelease` gives the unsigned release APK.

Then:

```sh
./gradlew :app:assembleDebug          # debug build
./gradlew :logic:test :app:testDebugUnitTest   # unit tests
./gradlew :app:assembleRelease        # release build (unsigned without a keystore)
```

`app/build/outputs/apk/` holds the APKs.

### Signing release builds

Release builds are signed when a keystore is configured; otherwise they come out unsigned (that's
what F-Droid wants). Create `keystore.properties` in the repository root (it is git-ignored):

```properties
storeFile=/path/to/tessera.jks
storePassword=…
keyAlias=tessera
keyPassword=…
```

`storeFile` may be absolute or relative to the repository root. The GitHub releases are built
unsigned and signed afterwards with `apksigner`, so they are reproducible: see
[Reproducible builds](CONTRIBUTING.md#reproducible-builds).

### Releasing

`tools/release.sh 1.0.1` raises the version, writes the changelog for F-Droid, commits and tags
`v1.0.1`. Pushing the tag starts the release workflow, which builds and signs the APK and publishes
the GitHub release. See [CONTRIBUTING.md](CONTRIBUTING.md#releases).

## Built with AI

Tessera is developed with AI assistance. Most of the code was written by Claude (Anthropic) agents,
directed, tested and reviewed by the maintainer on real devices; that is why Claude shows up in the
contributors list. Design decisions, priorities and releases are the maintainer's.

## Contributing

Bug reports, ideas and pull requests are welcome, including AI-assisted ones (see
[AI-assisted contributions](CONTRIBUTING.md#ai-assisted-contributions)). See
[CONTRIBUTING.md](CONTRIBUTING.md) and [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for a tour of the
code.

## License

Copyright © 2026 Jacksoor

Tessera is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License](LICENSE) as published by the Free Software Foundation, either version 3
of the License, or (at your option) any later version.
