package app.tessera.launcher.hooks

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.DrawerTabEntity
import app.tessera.launcher.data.db.FolderEntity
import app.tessera.launcher.data.db.FolderSlotEntity
import app.tessera.launcher.data.db.HomeItemEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Integration points for the features module (folders, sensitive tabs, categorization, import).
 * Install implementations from [app.tessera.launcher.features.Features.install], which is called
 * from `TesseraApp.onCreate`. All defaults are usable fallbacks.
 */
object LauncherHooks {

    // ---------------------------------------------------------------- app long-press menu
    /** Contributors add entries to the long-press menu of an app (home, dock, drawer, folder). */
    val appMenuContributors = mutableListOf<AppMenuContributor>()

    // ---------------------------------------------------------------- folders
    /** Renders the closed folder icon (preview of inner apps) inside its grid cell. */
    var folderIcon: @Composable (FolderIconParams) -> Unit = { DefaultFolderUi.Icon(it) }

    /**
     * Renders the open folder as a full-size layer above home + dock (inside the root composition,
     * not a Popup window). [FolderPopupParams.anchor] is in this layer's (= root) coordinates.
     * The implementation draws its own dim; set [homeBlur] to blur home + wallpaper behind it.
     */
    var folderPopup: @Composable (FolderPopupParams) -> Unit = { DefaultFolderUi.Popup(it) }

    /** Folder long-press menu entries (Rename / Shape / Preview…). */
    val folderMenuContributors = mutableListOf<FolderMenuContributor>()

    /**
     * 0..1 blur of the home pager + dock (RenderEffect) and of the wallpaper (window blur-behind,
     * when cross-window blur is enabled). Animate it yourself. No effect below Android 12 ([blurSupported]).
     */
    val homeBlur = MutableStateFlow(0f)

    /**
     * 0..1 alpha of the black dim the open folder draws over the whole screen, set alongside it and
     * back to 0 when it goes: the status and navigation bar icons follow what is behind them.
     */
    val overlayDim = MutableStateFlow(0f)

    /** RenderEffect and window blur exist from Android 12 (API 31); below, dim more strongly instead. */
    val blurSupported: Boolean = android.os.Build.VERSION.SDK_INT >= 31

    /**
     * Whether the wallpaper can be blurred right now: Android turns cross-window blur off at times
     * (battery saver, some power or thermal states). Kept current by MainActivity.
     */
    val wallpaperBlurOn = MutableStateFlow(blurSupported)

    /**
     * Called when an app is dropped onto another home item (app or folder).
     * Return true if handled (e.g. folder created / app added to folder); otherwise the
     * launcher places the dropped app in the nearest free cell.
     */
    var onDropOnItem: suspend (DropOnItem) -> Boolean = { false }

    // ---------------------------------------------------------------- drawer tabs
    /**
     * Which tabs are currently visible in the drawer. Default: all non-sensitive tabs.
     * Sensitive-tab implementation should return unlocked sensitive tabs too.
     */
    var visibleTabs: (all: List<DrawerTabEntity>, unlocked: Set<Long>) -> List<DrawerTabEntity> =
        // visible tabs first, then revealed sensitive ones; each group keeps its position order
        { all, unlocked ->
            val byPos = all.sortedBy { it.position }
            byPos.filter { !it.sensitive } + byPos.filter { it.sensitive && it.id in unlocked }
        }

    /** Ids of sensitive tabs currently unlocked. Drawer calls [relockSensitiveTabs] on close/screen off. */
    val unlockedTabs = MutableStateFlow<Set<Long>>(emptySet())
    fun relockSensitiveTabs() { unlockedTabs.value = emptySet() }

    /**
     * Gate in front of every reveal of sensitive tabs (features: optional fingerprint / screen-lock
     * prompt). Runs `reveal` now, later on the main thread after a successful check, or never.
     */
    var guardReveal: (context: android.content.Context, scope: kotlinx.coroutines.CoroutineScope, reveal: () -> Unit) -> Unit =
        { _, _, reveal -> reveal() }

    /** Wraps the Hidden apps list in Settings › App drawer (features: same check as the reveal). */
    var hiddenAppsGuard: @Composable (content: @Composable () -> Unit) -> Unit = { it() }

    /**
     * Ids of tabs whose apps are hidden from the "All" page (NeoLauncher's hideFromAllApps).
     * Snapshot state, owned by the features module (persisted in settings).
     */
    var tabsHiddenFromAll by androidx.compose.runtime.mutableStateOf<Set<Long>>(emptySet())

    /** Slot drawn between the tab row and the app pages (e.g. "N new apps · Sort" chip). */
    var drawerHeader: @Composable (DrawerHeaderParams) -> Unit = {}

    /**
     * Overlay drawn above the drawer's tab row + app pages (full size), e.g. a gesture-capturing layer.
     * Must not consume normal taps/scrolls.
     */
    var drawerOverlay: @Composable (DrawerOverlayParams) -> Unit = {}

    /** Menu for a long-pressed drawer tab label (features: rename, move, sensitive, delete). */
    var drawerTabMenu: @Composable (DrawerTabMenuParams) -> Unit = {}

    /** Decorates an app icon (e.g. a "new" badge). Default draws a dot for new apps. */
    var newAppBadge: Boolean = true

    // ---------------------------------------------------------------- feedback reports
    /** Extra "Screen" lines for shake reports, keyed by source (e.g. the open icon editor). */
    val reportExtras = java.util.concurrent.ConcurrentHashMap<String, () -> List<String>>()

    // ---------------------------------------------------------------- settings
    /**
     * Drawn last, above everything in the launcher's root (features: feedback snackbar, action trace).
     * Gets the launcher's UI state to describe the current surface; must not consume input.
     */
    var rootOverlay: @Composable (ui: app.tessera.launcher.ui.LauncherUi) -> Unit = {}

    /**
     * Full-screen introduction over the launcher (features: shown once, see `Onboarding`), drawn
     * below [rootOverlay]. Draws nothing when not shown; while shown it takes all touches and back.
     */
    var onboarding: @Composable (settings: app.tessera.launcher.data.settings.LauncherSettings) -> Unit = {}

    /**
     * Overscroll effect of the home pager (features: hidden-tab reveal by over-swiping the last
     * page). Gets the pager; returns the effect to use, the platform default when not installed.
     * Must look like the platform stretch at both edges and leave paging, drags and edit mode alone.
     */
    var homePagerOverscroll: @Composable (pager: androidx.compose.foundation.pager.PagerState) -> androidx.compose.foundation.OverscrollEffect? =
        { androidx.compose.foundation.rememberOverscrollEffect() }

    /** Screen id of the home page (features: settings `home_screen_id`); null = the first page. */
    var homeScreenId by androidx.compose.runtime.mutableStateOf<Long?>(null)

    /** True once [homeScreenId] has been read from settings (cold start lands on the home page then). */
    var homeScreenLoaded by androidx.compose.runtime.mutableStateOf(false)

    /** Pager index of the home page in [screens]; the first page when unset or the screen is gone. */
    fun homePageIndex(screens: List<app.tessera.launcher.data.db.ScreenEntity>): Int =
        homeScreenId?.let { id -> screens.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: 0

    /** Extra buttons at the start of each page's edit-mode header (features: "make this the home page"). */
    var editPageAction: @Composable (screen: app.tessera.launcher.data.db.ScreenEntity) -> Unit = {}

    /** Drawn above the settings activity; [route] is the settings page shown. */
    var settingsOverlay: @Composable (route: String?) -> Unit = {}

    /** Extra settings pages shown in the main settings list. */
    val settingsPages = mutableListOf<SettingsPageEntry>()
}

data class AppMenuContext(
    val app: AppInfo,
    /** Home item if the menu was opened from home/dock, null from the drawer. */
    val homeItem: HomeItemEntity?,
    /** Folder id if opened inside a folder. */
    val folderId: Long?,
    val source: MenuSource,
)

enum class MenuSource { HOME, DOCK, DRAWER, FOLDER, SEARCH }

data class AppMenuAction(
    val id: String,
    val label: String,
    val icon: ImageVector? = null,
    /** Invoked on click; the menu closes afterwards. Use [AppMenuHost] to show follow-up UI. */
    val onClick: (AppMenuHost) -> Unit,
)

/** Lets a menu action open further UI (e.g. "Move to tab…" chooser). */
interface AppMenuHost {
    /** Show an arbitrary composable as a dialog; call dismiss() to close. */
    fun showDialog(content: @Composable (dismiss: () -> Unit) -> Unit)
    fun toast(text: String)
}

fun interface AppMenuContributor {
    fun actions(ctx: AppMenuContext): List<AppMenuAction>
}

fun interface FolderMenuContributor {
    fun actions(folder: FolderEntity, item: HomeItemEntity): List<AppMenuAction>
}

data class DrawerHeaderParams(
    val currentTab: DrawerTabEntity?,
    /** Apps currently marked new/uncategorized (visible ones only). */
    val newApps: List<AppInfo>,
    /** Switch the drawer to the given tab (null = All). */
    val selectTab: (tabId: Long?) -> Unit,
    val host: AppMenuHost,
)

data class FolderIconParams(
    val folder: FolderEntity,
    val slots: List<FolderSlotEntity>,
    val iconSizeDp: Float,
    /** Renders an app icon at the given size; use for previews. */
    val appIcon: @Composable (AppKey, sizeDp: Float) -> Unit,
)

data class FolderPopupParams(
    val folder: FolderEntity,
    val slots: List<FolderSlotEntity>,
    val homeItem: HomeItemEntity,
    /** Bounds of the folder icon in root coordinates. */
    val anchor: Rect,
    val appIcon: @Composable (AppKey, sizeDp: Float) -> Unit,
    val appLabel: (AppKey) -> String,
    val launch: (AppKey) -> Unit,
    /** Opens the regular app long-press menu for an app inside the folder. */
    val openAppMenu: (AppKey, Rect) -> Unit,
    val dismiss: () -> Unit,
    /** Columns of the grid the folder icon sits on (its home page, or the dock): the open folder's cell width follows them. */
    val gridColumns: Int = 4,
)

data class DropOnItem(
    val dropped: AppKey,
    /** Home item being dragged (null if dragged from drawer). */
    val draggedItem: HomeItemEntity?,
    val target: HomeItemEntity,
)

data class DrawerTabMenuParams(
    val tab: DrawerTabEntity,
    /** Tab label bounds in root coordinates (menu anchor). */
    val anchor: androidx.compose.ui.geometry.Rect,
    val allTabs: List<DrawerTabEntity>,
    /** Settle the drawer on this tab once it shows (e.g. after a move). */
    val follow: (tabId: Long) -> Unit,
    val host: AppMenuHost,
    val dismiss: () -> Unit,
)

data class DrawerOverlayParams(
    val allTabs: List<DrawerTabEntity>,
    val currentTab: DrawerTabEntity?,
    val unlock: (tabId: Long) -> Unit,
)

/**
 * A settings page contributed via [LauncherHooks.settingsPages].
 *
 * Contract for [content]: it is placed inside the page's already vertically-scrolling Column
 * (below a collapsing top bar, 16dp horizontal padding). So at its root it must NOT use
 * `fillMaxSize`/`fillMaxHeight`, `verticalScroll`, `LazyColumn`/`LazyVerticalGrid` or any other
 * vertically scrolling/unbounded-height container — that crashes with "measured with an infinity
 * maximum height". Emit plain items (PreferenceGroup/PreferenceItem from SettingsActivity).
 * A list that must be lazy belongs in a dialog/bottom sheet or a separate activity.
 * Debug builds: `adb shell am start -n app.tessera.launcher/.settings.SettingsActivity --ez smoke true`
 * opens every page once and logs "SettingsSmoke: OK" (or crashes).
 */
data class SettingsPageEntry(
    val route: String,
    @param:androidx.annotation.StringRes val title: Int,
    @param:androidx.annotation.StringRes val summary: Int,
    val icon: ImageVector,
    val content: @Composable () -> Unit,
)
