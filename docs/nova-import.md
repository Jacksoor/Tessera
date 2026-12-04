# Nova Launcher backup import

Settings › **Import from Nova Launcher** reads a `.novabackup` file and shows the same preview and
options as the NeoLauncher import ([neo-import.md](neo-import.md)); writing is shared
(`NeoImporter.apply`). Code: `app.tessera.logic.nova` (`NovaZip`, `NovaDbParser`,
`NovaImportMapper`, pure Kotlin, unit-tested) and `features/importer/NovaImporter.kt` (SAF, Android
SQLite, resolving components).

Nova is closed source. This description started from public reverse-engineering (the open-source
Nova Launcher backup editor `SamLeatherdale/novalaunchereditor` and the Archive Team file-format
wiki) and was **checked against a real Nova 8 backup (Dec 2026)**. Points still marked *unverified*
were not present in that backup and are handled defensively. A real backup placed in
`docs/fixtures/private/` (git-ignored, never commit it) is exercised by `NovaRealBackupTest`. The
test is skipped when no backup is there. It prints only structure and counts (tables, columns, pref
keys, group types), never app names.

**Observed in the real backup:** entries `nova.db`, `nova.xml`, `supportDetails.txt` and
`cards.datastore` (ignored); no `-wal`; no `workspaceScreens`; all positions and spans stored as
REAL, with half cells on a `subgrid` desktop; `profileId = -1` on every row; `allapps` and
`customIcons` empty; `novaFlags` 0 everywhere.

Synthetic fixture: `docs/fixtures/nova-sample.novabackup`, built by
`python3 -I tools/make_nova_fixture.py docs/fixtures/nova-sample.novabackup` (uses apps of a
stock emulator image).

## 1. The file

* A plain **ZIP**, extension `.novabackup`. The SAF picker accepts `*/*`.
* Entries:

| entry | what |
|---|---|
| `nova.db` | SQLite launcher DB (older names tried too: `backup.db`, `databases/nova.db`, `launcher.db`; else the first `*.db`) |
| `nova.xml` | SharedPreferences XML (also `com.teslacoilsw.launcher_preferences.xml`, `shared_prefs/…`; else the first `*.xml`) |
| `supportDetails.txt` | device info, ignored |

* If a `<db>-wal` sidecar is present it is written next to the DB copy so SQLite replays it.
* Entry names are only compared, never used as file paths. The DB is written to a fixed name in
  `cacheDir/nova-import/`, so there is no zip-slip. Each entry is capped at 64 MB.

## 2. `favorites` (desktop, dock, folders, drawer-group members)

Launcher3-like, plus Nova columns. The parser reads only these columns (never the icon BLOBs),
whichever exist, matched case-insensitively:

| column | meaning |
|---|---|
| `_id` | item id. Folder children point to it via `container` |
| `title` | folder name. For apps: label, user-set when `novaFlags & 2` |
| `intent` | `Intent.toUri(0)`: `…;component=pkg/cls;end`. Deep shortcuts carry `S.shortcut_id`; Nova actions use `com.teslacoilsw.launcher` / `S.LAUNCHER_ACTION` |
| `container` | `-100` desktop, `-101` dock, `>= 0` parent folder `_id`, `<= -200` member of drawer group `-200 - container` |
| `screen` | desktop: screen **id** (sparse in Nova 8); dock: dock page |
| `cellX`,`cellY`,`spanX`,`spanY` | position and size, stored as **REAL**. With sub-grid positioning Nova uses half cells (seen: `cellY 2.5`, `spanY 1.5`). See §5 for how they are fitted |
| `itemType` | 0 app, 1 shortcut / Nova action, 2 folder, 4 widget, 6 deep shortcut. A row with `itemType -1` and no container is Nova's empty sentinel and is dropped |
| `appWidgetProvider` | widget provider component |
| `profileId` | **-1 for the main user** (every row of the real backup); otherwise the Android user id of the profile (*unverified*, no work-profile items seen). Normalised: `< 0` → 0 |
| `rank` (`hotseatRank`) | order inside a folder |
| `novaFlags` | bits: 1 custom icon, 2 custom title, 4 swipe to open |

Ignored: `icon`, `customIconSource` / `customIcons` (custom icons), `flingUpIntent` /
`flingDownIntent` (swipe actions), `iconPackage`, `iconResource`, `options`, `zOrder`.

Optional `workspaceScreens(_id, screenRank)` (Nova 6 and older) gives the page order. Without it,
pages are ordered by ascending screen id.

## 3. Drawer tables

| table | columns used | meaning |
|---|---|---|
| `drawer_groups` | `_id`, `title`, `groupType`, `tabOrder`, `hideApps` | `TAB_APPS` = Nova's own all-apps tab (skipped: it is Tessera's All); `TAB_APP_GROUP` = custom tab; `FOLDER_APP_GROUP` = drawer folder (seen with a `category_id` such as a Play category: Nova's smart folders, all with the Apps tab's `tabOrder`). `hideApps = 1` hides the group's apps from the main list. Also present, unused: `icon`, `tabColor`, `flags`, `customIconSource` |
| `appgroups` | `groupId`, `component` (`pkg/cls#-1`) | group membership. Folders have their members **also** as `favorites` rows (container `-200 - id`, with cell and rank); custom tabs only here. `groupId -100` lists every app that sits in some drawer folder: a derived index, ignored |
| `allapps` | `componentName`, `profileId`, `title`, `hidden` | Nova's drawer cache. `title` may be a user label. `hidden` is *unverified* |

**Hidden apps (*unverified*):** the real backup had no hidden apps anywhere: `allapps` was empty
and had no `hidden` column, there was no hidden group type, and no pref key for it. So Nova's
storage for "Hide apps" is still unknown. The parser keeps two defensive paths: a `drawer_groups`
row whose `groupType` contains `HIDDEN`, and `allapps.hidden = 1` if that column ever exists.
Otherwise no apps are hidden on import. Apps that Nova hides from the main list because they are
in a tab or folder (`hideApps`) keep that via "Hide its apps from All".

## 4. Preferences (`nova.xml`)

| key | use |
|---|---|
| `desktop_grid` (`"<rows>x<cols>[ subgrid]"`), `desktop_grid_rows`, `desktop_grid_cols` | home grid (separate keys win; default 5×5) |
| `dock_grid_cols` | dock columns (default 5) |
| `dock_pages_count` | informational: only dock page 0 is imported |
| `drawer_grid` (`"<rows>x<cols>"`), `drawer_app_grid_cols` | drawer columns |
| `desktop_default_page` | home page: an index when it is in range, else a screen id |

Nova's label-visibility keys are unknown, so label visibility is left untouched.

## 5. Mapping → `ImportedLayout`

* **Pages:** one per desktop screen that has items, in page order. Every page gets the Nova grid
  (`desktop_grid` "6x5" = 6 rows, 5 columns), enlarged only if a whole-cell item would not fit.
  **Half cells:** positions are floored and spans rounded up (a 3×1.5 widget becomes 3×2).
  Whole-cell items are placed first. Half-cell items then take their floored cell, or the nearest
  free spot if that is taken. They never enlarge the grid. The preview lists how many items were
  moved, and items with no room left on the page.
* **Dock:** items of the first dock page in `cellX` order. Gaps close up, because Tessera's dock
  is a list. Other dock pages and widgets in the dock are listed as skipped.
* **Folders:** children ordered by `rank`, else by `cellY * 16 + cellX`. They become Tessera folder
  slots in that order, as in the Neo import. Nested folders are skipped.
* **Apps:** `component` from the intent (any `#n` suffix stripped; short `pkg/.Cls` forms
  expanded). `profileId -1` → main user. A positive id is passed as the user, and the app maps it
  to the other profile when no user with that serial exists (same rule as the Neo import).
* **Deep shortcuts** re-pin like in the Neo import. **Legacy shortcuts** are reported. **Nova
  actions** (open drawer, etc.) are skipped. **Widgets** become placeholders to re-bind.
* **Drawer groups → tabs** in `tabOrder`, then `_id`. `hideApps` maps to "Hide its apps from All".
  Drawer folders (shown inside Nova's Apps tab) become tabs too, before the custom tabs. Their
  apps are listed alphabetically: Tessera keeps its own order within a tab. An app in several
  groups stays in the first one, with the same conflict list as the Neo import.
* **Custom labels:** apps with the custom-title flag, plus `allapps.title`. The app then keeps
  only labels that differ from the installed app's own label, so the drawer cache doesn't add
  "labels" for every app.
* Grid enlargement, unknown containers, unsupported item types, missing group rows, Nova actions
  and extra dock pages all end up in the preview's *skipped* list.

On writing (shared with the Neo import): a page none of whose items is installed is not
created, and a widget whose app isn't installed is skipped instead of becoming a placeholder that
can never bind; both are listed in the notes. The preview shows per tab how many of its apps are
missing, and a tab with none installed starts unchecked. The DB copy in the cache is deleted
right after reading.

No Room schema change: everything lands in the existing tables via `NeoImporter.apply`.
