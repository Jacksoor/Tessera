# How Tessera is built

A short tour for people who want to read or change the code.

## The big picture

Tessera is a single-activity Android app written in Kotlin with Jetpack Compose and Material 3.
It runs on Android 11 (API 30) and newer and has two Gradle modules:

| Module | What it holds |
|---|---|
| `:app` | Everything Android: the launcher activity, Compose UI, database, settings, widgets. |
| `:logic` | Plain Kotlin, no Android code: the algorithms, each with unit tests. |

Keeping algorithms in `:logic` means they run as fast JVM unit tests, without an emulator. When you
add something that is "just computation" (a layout rule, a parser, a scoring function), it belongs there.

There is no dependency-injection framework. `TesseraApp` builds a small object graph once
(`context.graph`): the database, the settings, the app list, the icon loader and a few helpers.

## Where your layout lives

- **Room database** (`app/.../data/db`): home pages (`screens`), items on them (`home_items`: apps,
  folders, widgets with their cell position and size), folders and the persisted slot of each app in a
  folder (`folder_slots`), drawer tabs and which apps are in them, per-app overrides (custom name,
  custom icon, hidden), and the list of new apps that still show a dot.
- **DataStore preferences** (`data/settings`): all settings (grid sizes, labels, theme, …).
- **Custom icons** are copied into the app's own storage, so they survive the source being deleted.

Apps are identified everywhere by their component name plus the user profile serial, so work-profile
apps are separate entries.

The database is the user's home screen; losing it is the worst bug Tessera can have. Every schema
change bumps the database version and adds a migration. `SchemaGuardTest` checks that schemas listed
in `app/schemas/released-schemas.txt` never change and that every released version can migrate to the
current one. `tools/release.sh` adds the schema of each release to that list.

## Apps, icons and widgets

- `AppRepository` lists launchable activities through `LauncherApps` and keeps the list current with
  its callback (installs, updates, removals, work profile). An uninstalled app leaves home, dock and
  folders, but its custom name, icon and tab memberships stay: the drawer shows installed apps only,
  and a reinstall lands the app back in its tabs without the "new" dot (`:logic/tabs/RememberedMembers`
  follows a reinstalled version that launches through another activity).
- `IconLoader` loads, caches and themes icons. Themed icons use the app's monochrome layer when it
  has one. For apps without one, Tessera generates a glyph: `:logic/icons` renders candidates
  (`ThemeRenderer`), scores how recognisable they are next to the original (`IconScore`, `ThemePrior`)
  and picks the best parameters (`ThemeOptimizer`). Hand edits in the icon editor teach a per-theme
  bias (`ThemeBias`). Icon layers are drawn at least at their natural size and scaled down (`LayerRaster`), as
  insets fixed in dp would swallow them at small sizes. Icons are cached on disk so they never show
  blank on a cold start.
- Widgets are hosted through `AppWidgetHost` (`widgets/`). They fill their grid cells exactly; the
  provider's minimum and maximum sizes are ignored on purpose.

## The UI

- `MainActivity` is the HOME activity. `LauncherRoot` composes the home pager (`ui/home`), the dock,
  the app drawer (`ui/drawer`) and overlays such as menus and the open folder.
- Home pages, dock and drawer all draw through one grid component, `CellGrid` (`ui/grid`).
- Drag and drop (`ui/drag`) is global: any item can be picked up anywhere and dropped on any drop
  surface (home pages, dock, folders, drawer tabs, the uninstall and remove zones).
- The status and navigation bar icons follow what is behind the bars, not the system theme
  (`ui/SystemBars`, `:logic/home/BarIcons`): the wallpaper's colours on the home screen (kept current
  by `MainActivity`), the drawer's surface, the open folder's dim, scrims; bottom sheets get the same
  through their properties. A full-screen layer with its own surface (the introduction) adds a
  `SystemBars.Override` while it shows.
- `SettingsActivity` hosts the settings pages. Pages from feature packages register themselves.
- Every text the user sees comes from `res/values/strings.xml` (`stringResource`, or
  `context.getString` outside Compose) and its translations in `values-xx`; see
  [TRANSLATING.md](TRANSLATING.md). `:logic` returns data and enums (for example `ImportNote`), and
  `:app` words them. Feedback reports and logs stay in English, because developers read them.

### Back to home and recents

Android's predictive back-to-home preview (the app shrinking onto the home screen during the back
swipe) is driven by a return-to-home animation runner that WM Shell's back animation controller takes
through `IBackAnimation.setBackToLauncherCallback`. That interface is reached only through SystemUI's
privileged connection to the recents component, which is the built-in launcher (Launcher3 /
Quickstep), and the phone shell has no default runner for this case. A third-party home app can't
register one, so the shell finishes the back gesture without a preview (`TYPE_RETURN_TO_HOME`,
nothing prepared). The recents screen and quick switch belong to the same component. A launcher-side
substitute was tried and dropped: a home app can't reliably tell how it was reached (back gesture,
home gesture, or a swipe from the recents screen), so any "arrival" effect plays at the wrong times.

## Core and features

The launcher core (home, drawer, grid, drag and drop, settings) doesn't know the details of larger
features. Instead, `hooks/LauncherHooks` offers integration points: renderers for folder icons and the
open folder, extra entries for long-press menus, settings pages, drawer tab menus and so on. Each has
a simple default. `features/Features.install()` (called from `TesseraApp`) plugs in the real ones:

| Package | Feature |
|---|---|
| `features/folders` | Folder popup, folder icon preview, folder operations. Apps sit on a square lattice that grows outwards from the first two apps; a slot, once given, never moves (`:logic/folder`); "Tidy up" closes gaps with the fewest moves and keeps the arrangement, and moves a folder that spans more cells than it needs into the squarest box for its count (`FolderTidy`). The open folder's columns line up with the home grid it sits on, and it may grow to any size that fits the screen, by hand or automatically (same rule). The closed folder's Exact preview shows a 1, 2×2 or 3×3 window of a larger folder: the one the user picks in the folder settings, else the fullest one near the origin. |
| `features/tabs`, `features/sensitive` | Drawer tab menu, tab order, hidden tabs and how they are revealed (pull past the first tab or the last home page). |
| `features/categorize` | Suggested tabs for new apps (`:logic/category/Categorizer`) and "Move to tab…". |
| `features/importer` | Layout import from launcher backups; parsing and mapping live in `:logic` (see [neo-import.md](neo-import.md)). |
| `features/icons` | Custom icon storage. |
| `features/feedback` | Shake to report, crash capture, saved reports, Report on GitHub. |
| `features/onboarding` | The introduction shown once over the launcher (look, import, shake to report, tips). The version seen is stored as `onboarding_version`; a later version shows only its new pages. Settings › About › Show introduction resets it. |

## Problem reports

Shaking the phone (or Settings › Feedback reports) captures the current screen, a description of
what's on it, the settings, the last user actions and, if wanted, Tessera's own log. Names of apps and
tabs in hidden tabs are replaced before anything is written (`SensitiveNames`). Reports are saved in
the app's external files folder and leave the phone only when the user shares them:

- **Report on GitHub** turns `report.md` into the fields of the bug report issue form
  (`:logic/feedback/GitHubIssue`), shows them as a preview, and opens the prefilled form in the browser.
  The form's field ids in `.github/ISSUE_TEMPLATE/bug_report.yml` must match `GitHubIssue`.
- **Share as image** renders one PNG with the screenshot and the key facts, with the complete report
  embedded in PNG text chunks (`ReportPng`); `tools/extract_report.py` unpacks it.
- **Share files** shares report.md, the screenshot and the log as they are.

## Older Android versions

The minimum is Android 11 (API 30); features from newer versions are checked with
`Build.VERSION.SDK_INT` where they are used, and `./gradlew :app:lintDebug` must report no `NewApi` or
`InlinedApi` issues. The fallbacks:

| Needs | What | Below that |
|---|---|---|
| API 31 | Material You (`ui/theme/Theme.kt`) | The fixed Tessera palette (also used when Material You is off); the Material You switch and the introduction's colour choice are hidden. |
| API 31 | Blur (`LauncherHooks.blurSupported`: RenderEffect, window blur-behind) | No blur; the open folder dims the home screen more. |
| API 31 | Widget target cells, size lists, "configuration optional" (`widgets/WidgetCompat.kt`) | Cells estimated from the minimum size; the old `updateAppWidgetSize`; the configure activity always runs. |
| API 33 | Apps' monochrome icon layer (`IconLoader`, `monochromeLayer`) | Every app gets the generated themed glyph. |
| API 33 | Per-app language | Settings › About › Language is hidden. |
| API 33 | Receiver export flags | `ContextCompat.registerReceiver`. |

## Tests

```sh
./gradlew :logic:test :app:testDebugUnitTest
```

`:logic` has unit tests for nearly every algorithm, including synthetic import fixtures
(`tools/make_neo_fixture.py` builds `docs/fixtures/neo-sample.zbk`). `:app` has the database schema
guard. UI changes are checked by hand on an emulator or phone.

## Builds and releases

`app/build.gradle.kts` holds the version (`versionCode`, `versionName`). Release builds are minified
with R8 and signed from `keystore.properties` or `TESSERA_KEYSTORE_*` environment variables, or left
unsigned. GitHub Actions run the tests on every push and pull request (`ci.yml`) and publish releases
from version tags (`release.yml`). F-Droid builds from the same tags with its own key; its store
listing comes from `fastlane/metadata/android/`.
