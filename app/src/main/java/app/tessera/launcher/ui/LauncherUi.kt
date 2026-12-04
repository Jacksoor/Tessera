package app.tessera.launcher.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.hooks.MenuSource

sealed interface MenuRequest {
    val anchor: Rect

    data class App(
        val key: AppKey,
        override val anchor: Rect,
        val source: MenuSource,
        val homeItem: HomeItemEntity? = null,
        val folderId: Long? = null,
    ) : MenuRequest

    data class Widget(val item: HomeItemEntity, override val anchor: Rect) : MenuRequest
    data class Folder(val item: HomeItemEntity, override val anchor: Rect) : MenuRequest
}

data class OpenFolder(val item: HomeItemEntity, val anchor: Rect)

/** Transient UI state of the launcher (not persisted). */
@Stable
class LauncherUi {
    var editMode by mutableStateOf(false)
    var menu by mutableStateOf<MenuRequest?>(null)
    var openFolder by mutableStateOf<OpenFolder?>(null)
    var resizingWidget by mutableStateOf<Long?>(null)
    var gridEditorFor by mutableStateOf<ScreenEntity?>(null)
    /** Page just added from the Add page card: scrolled to, shown with an entrance and a "New page" label. */
    var newPageId by mutableStateOf<Long?>(null)
    var widgetPickerOpen by mutableStateOf(false)
    var editAppFor by mutableStateOf<AppKey?>(null)
    var dialog by mutableStateOf<(@Composable (dismiss: () -> Unit) -> Unit)?>(null)
    var currentPage by mutableStateOf(0)
    var screenWidthPx by mutableStateOf(1080f)
    /** 0 = closed, 1 = fully open. */
    val drawerProgress = Animatable(0f)
    var drawerTargetOpen by mutableStateOf(false)
    var drawerSearch by mutableStateOf("")
}

val LocalLauncherUi = staticCompositionLocalOf { LauncherUi() }
