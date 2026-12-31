# Contributing to Tessera

Thanks for helping! Bug reports, ideas and pull requests are all welcome.

## Reporting a bug

The easiest way is from the app itself: shake the phone while Tessera is open (or go to
**Settings › Feedback reports › Report an issue…**), describe what happened, and tap
**Save & report on GitHub**. Tessera shows you exactly what will be posted, then opens a prefilled
issue in your browser. Screenshots and logs are never uploaded automatically; attach them yourself
if they help.

You can also [open an issue](https://github.com/Jacksoor/Tessera/issues/new/choose) directly.
Please include the Tessera version (Settings › About), your Android version and device.

GitHub issues are public. Don't post names of apps or anything else you'd rather keep private.

## Suggesting a feature

Open a [feature request](https://github.com/Jacksoor/Tessera/issues/new?template=feature_request.yml).
Describe the problem you want solved, not only the solution; it helps find the best fit for a launcher
that many people use differently.

## Translations

Tessera speaks English, German, French, Spanish, Portuguese (Brazil), Russian, Japanese, Chinese
(Simplified) and Indonesian. The translations were generated with AI, so they can sound stiff or be
plain wrong in places. There is no Crowdin or other translation platform: everything happens in
pull requests.

- **Improve a language:** edit `app/src/main/res/values-xx/strings.xml` (and, for the store
  listing, `fastlane/metadata/android/<locale>/`) and open a pull request. Small fixes are welcome.
- **Add a new language:** only as a native speaker of it, so that someone who really knows the
  language stands behind it. Translate the whole `values/strings.xml`.
- **AI-assisted translations** follow the [AI-assisted contributions](#ai-assisted-contributions)
  rules like any other change.
- **New or changed English strings:** update every existing language in the same pull request, or
  say in the pull request which strings still need a translation.
- **Screenshots:** a translation pull request shows the language on a device or emulator: the drag
  targets at the top while dragging an app, the drawer's tab menu and the folder settings dialog,
  where long words run out of room first.

[docs/TRANSLATING.md](docs/TRANSLATING.md) explains the files, the rules for plurals and format
arguments, and how to try a language with Android's per-app language setting.

## Working on the code

Requirements: JDK 21, Android SDK with compile SDK 37, an emulator or phone with Android 11 or newer.

```sh
./gradlew :app:installDebug                      # build and install a debug build
./gradlew :logic:test :app:testDebugUnitTest     # unit tests (run them before every PR)
```

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) explains how the code is organised. A few rules keep
Tessera reliable:

- **Never lose a layout.** The home screen layout lives in a Room database. Every schema change needs
  a new database version and a migration. `SchemaGuardTest` fails when a schema that has shipped
  (`app/schemas/released-schemas.txt`) changes or a migration is missing.
- **Logic goes into `:logic`.** Algorithms (folder layouts, import parsing, categorising, icon
  theming, reports) live in the plain Kotlin module `:logic`, with unit tests and no Android code.
- **No new permissions or network access** without discussing it in an issue first. Tessera has no
  internet permission, and that's a feature.
- **Dependencies:** only free and open source libraries (F-Droid builds Tessera from source), and as
  few as possible. No Google Play services.
- **Privacy in reports:** anything that ends up in a feedback report must go through the redaction of
  hidden tabs (`SensitiveNames`).

### Local overlay: private report targets

You can add private report targets in a local overlay, for example to send feedback reports straight
to a tool of your own, without changing the public code. Create the folder `local-overlay/` in the
repository root (it is git-ignored):

```
local-overlay/
  src/main/java/app/tessera/launcher/local/LocalOverlay.kt
  src/main/AndroidManifest.xml      # optional, merged into the app's manifest (e.g. <queries>)
```

`LocalOverlay` implements `ReportTargetProvider` (`features/feedback/ReportTarget.kt`) with a public
no-argument constructor and returns your `ReportTarget`s. When the folder exists, every build includes
it (`app/build.gradle.kts`) and Gradle prints "building with the local overlay". Each available target
appears as "Send to …" on saved reports and as "Save & send to …" on the report screen, and reports
it accepted are marked "Sent to … ✓". `FeedbackStore.imageIntent` gives you the report images as a
share intent to point at your app. Builds with the overlay are "Dev builds": their version name
names the commit, for example `1.0.0-dev.3+ba75e51` (3 commits after `v1.0.0`; `-dirty` means
uncommitted changes), so shared APKs and reports can be told apart. Builds without the folder (CI,
F-Droid, releases) don't change.

### Pull requests

- Start with **In your own words**, written by you, not generated (see
  [AI-assisted contributions](#ai-assisted-contributions)).
- One topic per pull request; describe what changes for users and how you tested it.
- Add or update unit tests for logic changes, and screenshots for visible changes.
- Keep the style of the surrounding code (Kotlin official style, Compose, Material 3).
- By contributing you agree that your contribution is licensed under GPL-3.0-or-later, like the rest
  of Tessera.

### AI-assisted contributions

Tessera itself is built with AI agents, and AI-assisted pull requests are welcome, on one condition:
**the change has already been reviewed by a second agent with fresh context** (a new session that
gets the diff and the goal, not the author's reasoning) before you open the pull request.

- The first section of the pull request, **In your own words**, is written by a human, not
  generated: why the change was necessary, or whatever you want to say about it. If you'd rather not
  write anything, paste the prompt you gave the AI that ultimately led to the pull request.
- Say in the pull request which tools or models you used, and that the fresh-context review happened.
- Include the review's findings and what you changed because of them (or why not).
- You are responsible for the change: you've read it, run the tests and tried it on a device or
  emulator.
- Mark AI-written commits with a `Co-Authored-By:` trailer, as this repository does.

## Releases

Maintainers release with `tools/release.sh`:

```sh
tools/release.sh 1.0.1          # next version; versionCode goes up by one
```

The script checks that the working tree is clean, raises `versionCode`/`versionName` in
`app/build.gradle.kts`, records the current database schema as shipped, writes
`fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` (from the commit subjects since the
last tag; edit it when your editor opens), commits and creates the tag `v1.0.1`. Then push:

```sh
git push origin main v1.0.1
```

The tag starts `.github/workflows/release.yml`: it runs the tests, builds the unsigned release APK
exactly as F-Droid does, signs it with `apksigner` and the Tessera key from the repository secrets,
checks that the signature fits the unsigned build, and publishes a GitHub release with the APK, its
SHA-256 checksum and the changelog. Tags with a suffix (`v1.1.0-rc1`) become pre-releases. F-Droid
picks up new tags by itself, builds the APK from source, and publishes our signed APK from the GitHub
release only if its own build is identical (see below). Don't replace or re-upload a release APK
after the fact: F-Droid would skip that version.

Repository secrets the release workflow needs:

| Secret | Content |
|---|---|
| `TESSERA_KEYSTORE_BASE64` | The keystore file, base64-encoded (`base64 -i tessera.jks`) |
| `TESSERA_KEYSTORE_PASSWORD` | Keystore password |
| `TESSERA_KEYSTORE_ALIAS` | Key alias |
| `TESSERA_KEYSTORE_KEY_PASSWORD` | Key password |

### Reproducible builds

Release APKs are reproducible: a build of the tagged commit is byte-identical to the GitHub release
APK, apart from the signature. F-Droid relies on this (`Binaries` and `AllowedAPKSigningKeys` in
[its recipe](docs/fdroid/app.tessera.launcher.yml)) and ships the APK signed with the Tessera key,
so updates between the GitHub and F-Droid versions work. To check a release yourself, with JDK 21,
the Android SDK and [apksigcopier](https://github.com/obfusk/apksigcopier) (`pip install
apksigcopier`, it needs `apksigner` on the `PATH`):

```sh
git clone --branch v1.1.0 https://github.com/Jacksoor/Tessera.git && cd Tessera
./gradlew --no-build-cache :app:assembleRelease
curl -LO https://github.com/Jacksoor/Tessera/releases/download/v1.1.0/tessera-v1.1.0.apk
apksigcopier compare tessera-v1.1.0.apk --unsigned app/build/outputs/apk/release/app-release-unsigned.apk
```

No output and exit code 0 means they match. Build from a fresh clone without `keystore.properties`
or `local-overlay/` (a local overlay makes a different app). What keeps it reproducible:

- the release workflow signs with `apksigner --alignment-preserved` (build-tools 35 and newer
  otherwise realign the APK), v2 signature only, and checks the result with `apksigcopier compare`;
- `dependenciesInfo` stays off, `vcsInfo` stays on (it names the tagged commit);
- JDK 21, the Gradle version (wrapper with a pinned checksum) and all dependency versions are fixed.

If a change makes the build depend on the machine (build paths, timestamps, the number of CPU cores,
file order), the check fails; compare two clean builds of your branch with `cmp` before releasing.
