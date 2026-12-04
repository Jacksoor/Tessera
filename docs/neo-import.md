# NeoLauncher backup import

Source of truth: `../Neo-Launcher` @ 5ff3e88 —
`Omega/src/com/neoapps/neolauncher/backup/BackupManager.kt`, `FileInfo.kt`,
`groups/**`, `preferences/NeoPrefs.kt` + `PrefKey.kt`, `DeviceProfileOverrides.kt`,
`src/com/android/launcher3/LauncherSettings.java`.

Synthetic unit tests cover every piece (`app.tessera.logic.neo`). A real backup placed in
`docs/fixtures/private/` (git-ignored — never commit it) is exercised by `NeoRealBackupTest`
(skipped when absent; prints counts only).

## 1. The file

* Extension `.zbk`, MIME `application/vnd.omega.backup` (also offered as `application/x-zip`,
  `application/octet-stream`). It is a plain **ZIP** (`ZipOutputStream`, flat — no folders).
  The SAF picker must accept `*/*` because most file managers report `.zbk` as octet-stream.
* Entries (each only present if the corresponding flag was chosen and the file existed):

| entry | flag (`contents` bit) | what |
|---|---|---|
| `lcbkp` | always, first | meta: JSON array `[1, "<name>", <contents:int>, "dd-MM-yyyy HH:mm:ss"]` |
| `wallpaper.png` | `INCLUDE_WALLPAPER` 1<<2 | wallpaper bitmap (ignored by us) |
| `launcher_R_C_H.db` | `INCLUDE_HOME_SCREEN` 1<<0 | Launcher3 workspace DB(s), see §2 |
| `NeoLauncher.db`, `-shm`, `-wal` | `INCLUDE_HOME_SCREEN` | Room DB: icon overrides, app tracker, gestures, search providers |
| `widgetpreviews.db`, `app_icons.db` | `INCLUDE_DATABASES` 1<<3 | caches (ignored) |
| `com.android.launcher3.prefs.xml` | `INCLUDE_SETTINGS` 1<<1 | legacy SharedPreferences (XML) |
| `com.android.launcher3.device.prefs.xml` | `INCLUDE_SETTINGS` | device prefs (ignored) |
| `neo_launcher.preferences_pb` | `INCLUDE_SETTINGS` | Jetpack DataStore Preferences (protobuf) — **all Neo settings incl. drawer tabs & hidden apps** |

> So: layout needs `INCLUDE_HOME_SCREEN`, drawer tabs / hidden apps / grid size need
> `INCLUDE_SETTINGS`. The import UI reads `lcbkp` first and tells the user what is missing.

## 2. Workspace DB(s)

### Which file

Neo names the workspace DB after the *custom grid* (`DeviceProfileOverrides.applyUi`):
`launcher_${desktopRows}_${desktopColumns}_${dockIcons}.db`. Backup only includes DBs whose
name matches `launcher_\d_\d_\d.db` (so a grid ≥10 in any dimension would silently be lost —
a Neo bug). Several of these may be in the zip (one per grid size ever used). Pick:

1. the one matching the prefs `desktop_grid_rows` / `desktop_grid_columns` / `dock_columns`
   from `neo_launcher.preferences_pb` (DataStore stores only non-default values; defaults are
   rows 5, cols 4, dock 4 → `launcher_5_4_4.db`);
2. else the most recently modified one (`max(modified)` over its favorites);
3. else the one with the most `favorites` rows.

**Observed in a real backup (Nov 2026):** two DBs (`launcher_5_4_4.db`, `launcher_6_4_5.db`);
prefs said 5 columns × 9 rows, so the expected `launcher_9_5_5.db` did not exist. The live
layout was in `launcher_6_4_5.db` (items up to x<5, y<8): the file name can be stale after a
grid change, hence rule 2. Both launcher DBs were in rollback-journal mode (no `-wal`); the
`-wal`/`-shm` in the zip belonged to `NeoLauncher.db`, which we don't read. Use the prefs grid
(not the file name) as the page size.

Caveat: Android P+ opens SQLite in "compatibility WAL" mode by default and Neo backs up the
launcher DB **without** its `-wal` sidecar and without a checkpoint, so the very latest layout
edits before the backup may be missing (Neo bug; nothing we can do). If a `launcher_*.db-wal`
ever is present, extract it next to the DB before opening so SQLite replays it.
Open with `SQLiteDatabase.openDatabase(copyInCacheDir, null, OPEN_READONLY)`.

### `favorites` table (Launcher3 `LauncherSettings.Favorites`)

| column | type | meaning |
|---|---|---|
| `_id` | INTEGER PK | item id (folder children reference it via `container`) |
| `title` | TEXT | label for shortcuts / **folder name** |
| `intent` | TEXT | `Intent.toUri(0)` string, e.g. `#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;launchFlags=0x10200000;component=com.foo/.Main;end`. Deep shortcuts: `...;package=com.foo;S.shortcut_id=abc;end` |
| `container` | INTEGER | `-100` desktop, `-101` hotseat (dock), `>0` = `_id` of the parent folder; other negatives (predictions etc.) → ignore |
| `screen` | INTEGER | desktop: **screen id**; hotseat: position in the dock |
| `cellX`,`cellY` | INTEGER | cell on the screen (hotseat: cellX = position, cellY 0) |
| `spanX`,`spanY` | INTEGER | size in cells (widgets) |
| `itemType` | INTEGER | 0 app, 1 legacy shortcut, 2 folder, 4 app widget, 5 custom widget, 6 deep shortcut, 10 app pair; others ignored |
| `appWidgetId` | INTEGER | host-local id — useless for us (needs re-bind) |
| `appWidgetProvider` | TEXT | flattened ComponentName of the widget provider |
| `profileId` | INTEGER | **user serial number** (0 = main user; work profile has another serial) |
| `rank` | INTEGER | **position inside a folder** (and in hotseat) |
| `icon` | BLOB | custom shortcut bitmap (ignored) |
| `options`, `restored`, `modified`, `appWidgetSource` | INTEGER | ignored |

There is no screens table: screens are the distinct `screen` values of rows with
`container = -100`, **ordered ascending** (that's how Launcher3's loader orders pages).
Empty screens therefore are not preserved.

Query: `SELECT _id,title,intent,container,screen,cellX,cellY,spanX,spanY,itemType,appWidgetProvider,profileId,rank FROM favorites`.

### Mapping

* Desktop item (`container=-100`): page index = rank of its `screen` id in the sorted distinct
  list; position = (cellX, cellY), span = (spanX, spanY).
  Neo grid size = (`desktop_grid_columns`, `desktop_grid_rows`) — imported as each page's
  grid so positions stay valid (Tessera grids are per-screen).
* Dock (`container=-101`): order by `screen`, then `cellX`; dock column count = `dock_columns`.
* Folder (`itemType=2`): `title` = name; children = rows with `container = folder._id`,
  ordered by `rank`. Children ranks become **Tessera folder slots 0..n-1 in rank order**
  (the first two apps seed the spiral — see `FolderLayout`). A folder may live on the desktop
  or in the dock.
* App (`itemType=0`): component from `component=` in `intent`; user = profileId serial →
  `UserManager.getUserForSerialNumber`. Unknown/uninstalled components are dropped and
  reported.
* Deep shortcut (6): package + `S.shortcut_id` — re-pinnable via
  `LauncherApps.pinShortcuts` once Tessera is the default launcher; otherwise reported as skipped.
* Legacy shortcut (1): keep the intent URI + title.
* Widget (4/5): provider + span; needs a fresh `allocateAppWidgetId` + bind flow → imported as
  "pending widget" placeholders that the user taps to bind.
* App pair (10) and anything else: skipped, listed in the summary.

## 3. `NeoLauncher.db` (Room, version 8)

* `IconOverride(target TEXT PK, packPackageName, drawableName, label, type)` — `target` is a
  ComponentKey string. Icon-pack overrides; only useful if the pack is installed — out of scope,
  listed in the summary.
* `AppTracker`, `PeopleInfo`, `GestureItemInfo`, `SearchProvider` — ignored.

## 4. Settings: `neo_launcher.preferences_pb`

DataStore Preferences protobuf (`androidx.datastore.preferences.PreferencesProto`):

```
message PreferenceMap { map<string, Value> preferences = 1; }
message Value { oneof { bool boolean=1; float float=2; int32 integer=3; int64 long=4;
                        string string=5; StringSet string_set=6; double double=7; bytes bytes=8; } }
message StringSet { repeated string strings = 1; }
```

Parsed by a tiny hand-written reader (`app.tessera.logic.neo.DataStorePrefsParser`) — no
protobuf dependency. Keys we use:

| key | type | use |
|---|---|---|
| `desktop_grid_columns` / `desktop_grid_rows` | int | home grid (default 4×5) |
| `dock_columns` / `dock_rows` | int | dock size (default 4 / 1) |
| `drawer_grid_columns` | int | drawer columns |
| `desktop_labels_hide`, `drawer_labels_hide` | bool | hide-labels toggles |
| `desktop_folder_columns` / `_rows` | int | informational |
| `drawer_categorization_type` | string | `pref_drawer_tabs` (default), `pref_drawer_folders`, `pref_drawer_flowerpot`, `pref_drawer_no_categorization` |
| `pref_drawer_tabs` | string (JSON) | **drawer tabs**, see §5 |
| `pref_drawer_folders` | string (JSON) | drawer folders (same format, type `"0"`) — imported as tabs too |
| `drawer_hidden_apps` | string set | hidden apps (ComponentKey strings) |
| `drawer_protected_apps` | string set | "protected" apps → candidates for a sensitive tab |

The legacy XML `com.android.launcher3.prefs.xml` mirrors `pref_drawer_tabs` (written on each
change) and holds `app_name_map`: a JSON object `{ "<ComponentKey>": "<custom label>" }` —
**per-app custom labels**. Parse XML `<string name="…">` entries (`app.tessera.logic.neo.SharedPrefsXmlParser`).
Fallback order for tabs: DataStore → XML.

## 5. Drawer tabs JSON

```json
{ "version": 2,
  "tabs": [
    { "type": "profile{\"matchesAll\":true}}", "title": "Apps", "hidden": … },
    { "type": "2", "title": "Games", "color": "#ff…", "hideFromAllApps": true,
      "items": ["com.foo/com.foo.Main#0", "com.bar/.Act#0"] },
    …
  ] }
```

* Array order = **tab order**. `type`: `"2"`/`"-1"` custom tab (the only ones with apps),
  `"profile…"` = generated profile tabs (All apps / Personal / Work — note the stray `}` Neo
  appends), `"0"` personal, `"1"` work, `"3"` all apps, `"4"` flowerpot (`potName`).
  Version < 2 stored `type` as int.
* `items` is a **set** — Neo sorts apps inside a tab alphabetically, there is no per-tab order to
  import. Tessera keeps its own order (alphabetical initially).
* An app may be in several Neo tabs; Tessera membership is exclusive, so it stays in the first
  *selected* tab in Neo's order (`NeoImportMapper.resolveTabConflicts`); the preview lists these.
* `hideFromAllApps` → Tessera "hide its apps from All" (settings key `x_tabs_hidden_from_all`,
  mirrored into `LauncherHooks.tabsHiddenFromAll`; the drawer's All page filters on it).
* `hideFromAllApps` (default **true**): the apps don't appear in the "All apps" tab.
* `color`: accent string — kept as tab color if parseable.
* ComponentKey string = `flattenedComponent#userId`. Neo writes `user.hashCode()` (= user id)
  but reads it back as a *serial number*; both are 0 for the main user. Missing `#…` = main user.
  Component may be short form (`pkg/.Cls`) → expand against the package.

Mapping → Tessera: every custom tab (in order) becomes a Tessera tab with its member apps;
profile/all-apps tabs map to Tessera's built-in All tab (only its position is informational);
flowerpot tabs become empty tabs named after the pot (Tessera's categorizer can fill them).
Drawer-folders (`pref_drawer_folders`) are imported as additional tabs.
Hidden apps (`drawer_hidden_apps`) → Tessera "hidden" flag. Protected apps → offered as a
sensitive tab "Private" (unchecked by default).

## 6. Import pipeline in Tessera

1. SAF `OpenDocument(["*/*"])` → copy entries we need into `cacheDir/neo-import/` (zip-slip
   safe: only the known flat names above).
2. Read `lcbkp`, prefs pb, prefs XML (pure `:logic` parsers), open the chosen launcher DB with
   Android SQLite, map rows to `NeoFavoriteRow`.
3. `NeoImportMapper.map(NeoBackup) → ImportedLayout` (pure, unit-tested): pages, dock, folders,
   tabs, hidden apps, labels, settings, `skipped` list.
4. Resolve components against installed apps (LauncherApps), show a preview/summary screen
   (pages, dock, N folders, N tabs, N skipped), user chooses "Replace layout" or "Cancel".
5. Write in one Room transaction.
