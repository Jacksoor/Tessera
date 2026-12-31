# F-Droid submission checklist

Tessera's F-Droid listing comes from `fastlane/metadata/android/en-US/` in this repository; the build
recipe for fdroiddata is drafted in [app.tessera.launcher.yml](app.tessera.launcher.yml).

Store listing:

- [x] `title.txt`, `short_description.txt` (at most 80 characters), `full_description.txt`
- [x] `changelogs/100.txt`, `101.txt` (one file per versionCode, at most 500 characters)
- [x] `images/phoneScreenshots/1.png` … (emulator, demo apps only)
- [x] `images/icon.png`: 512 × 512 PNG of the app icon
- [x] `images/featureGraphic.png`: 1024 × 500 PNG banner

Before the merge request:

- [x] The GitHub repository is public and the tag `v1.1.0` exists.
- [ ] `fdroid lint app.tessera.launcher` and `fdroid build -v -l app.tessera.launcher` pass in a local
      fdroiddata checkout (or let the merge request's CI build it).
- [ ] Replace `commit: v1.1.0` with the tag's full commit hash if the reviewers ask for it.
- [ ] Open the merge request at https://gitlab.com/fdroid/fdroiddata with the recipe as
      `metadata/app.tessera.launcher.yml`.

Notes for reviewers:

- No internet permission, no tracking, no proprietary dependencies.
- `QUERY_ALL_PACKAGES`: Tessera is a launcher and lists every launchable app.
- The AGP dependency-info block is disabled (`dependenciesInfo` in `app/build.gradle.kts`).
- Release builds without `keystore.properties` or `TESSERA_KEYSTORE_*` are unsigned, as F-Droid expects.
