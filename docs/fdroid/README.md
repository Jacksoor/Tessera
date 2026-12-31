# F-Droid submission checklist

Tessera's F-Droid listing comes from `fastlane/metadata/android/en-US/` in this repository; the build
recipe for fdroiddata is drafted in [app.tessera.launcher.yml](app.tessera.launcher.yml). It contains
no comments on purpose: `fdroid rewritemeta` strips them, and fdroiddata's CI fails when a file
changes.

Store listing:

- [x] `title.txt`, `short_description.txt` (at most 80 characters), `full_description.txt`
- [x] `changelogs/100.txt`, `101.txt` (one file per versionCode, at most 500 characters)
- [x] `images/phoneScreenshots/1.png` … (emulator, demo apps only)
- [x] `images/icon.png`: 512 × 512 PNG of the app icon
- [x] `images/featureGraphic.png`: 1024 × 500 PNG banner

Before the merge request:

- [x] The GitHub repository is public and the tag `v1.1.0` exists.
- [x] `commit:` is the tag's full commit hash.
- [x] `fdroid lint` and `fdroid rewritemeta` leave the recipe unchanged (fdroidserver 2.4.6, with
      fdroiddata's `config/`).
- [x] `fdroid build -v -l app.tessera.launcher` builds it and verifies it against the GitHub release
      APK (run locally on macOS, not on F-Droid's buildserver; the merge request's CI builds it there).
- [ ] Open the merge request at https://gitlab.com/fdroid/fdroiddata with the recipe as
      `metadata/app.tessera.launcher.yml`.

## Reproducible builds

F-Droid publishes **our** APK, signed with the Tessera key, instead of signing its own:

- `Binaries` points at the GitHub release APK of each version (`%v` is the versionName).
- `AllowedAPKSigningKeys` is the SHA-256 of the Tessera signing certificate.
- F-Droid builds the tagged commit unsigned (`gradle: yes` in `app/`, JDK 21), downloads our APK,
  copies its signature onto its own build with apksigcopier and checks that it verifies. Only then
  does it publish our APK; otherwise it skips that version.

So users can switch between the GitHub and F-Droid versions without uninstalling, and F-Droid users
get updates signed with the same key.

To check a version yourself, see "Reproducible builds" in [CONTRIBUTING.md](../../CONTRIBUTING.md#reproducible-builds)
(`apksigcopier compare <release APK> --unsigned <your unsigned build>`). Checked for 1.1.0 on
2026-12-31: two clean builds of the tag (different folders and Gradle worker counts) are
byte-identical, and the release APK built by GitHub Actions (Temurin 21, Ubuntu) matches a macOS
build (OpenJDK 21.0.2): with its signature copied over, the local build has the release APK's exact
SHA-256.

What could still break it, and what to look at then:

- The release workflow must keep building with `:app:assembleRelease` and no keystore, and sign with
  `apksigner --alignment-preserved` (it checks itself with `apksigcopier compare`).
- F-Droid installs SDK platform 37 itself; a different platform revision can change
  `platformBuildVersionName` in the manifest and break the match. Its JDK 21 is Debian's OpenJDK, ours is Temurin: not
  tried on Debian yet, but Temurin on Linux and OpenJDK on macOS gave identical APKs.
- New sources of nondeterminism: `assets/dexopt/baseline.prof`, build paths, timestamps; see
  https://f-droid.org/docs/Reproducible_Builds/.

Notes for reviewers:

- No internet permission, no tracking, no proprietary dependencies.
- `QUERY_ALL_PACKAGES`: Tessera is a launcher and lists every launchable app.
- The AGP dependency-info block is disabled (`dependenciesInfo` in `app/build.gradle.kts`).
- Release builds without `keystore.properties` are unsigned, as F-Droid expects.
- Reproducible: the recipe has `Binaries` and `AllowedAPKSigningKeys`.
