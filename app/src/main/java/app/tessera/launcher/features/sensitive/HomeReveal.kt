package app.tessera.launcher.features.sensitive

import androidx.compose.foundation.OverscrollEffect
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.tessera.launcher.data.settings.LauncherSettings
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.DrawerHeaderParams
import app.tessera.launcher.hooks.LauncherHooks
import app.tessera.launcher.ui.LocalLauncherUi
import app.tessera.launcher.ui.drag.LocalDragController
import app.tessera.launcher.ui.overscroll.rememberRevealOverscroll
import app.tessera.logic.tabs.TabOrder
import kotlinx.coroutines.delay

/**
 * Hidden-tab access from the home screen, same mechanic as the drawer: on the LAST home page keep
 * swiping past the end (side RIGHT, `sensitive_reveal_side`), or on the FIRST page keep swiping right
 * (side LEFT); the pages show the platform stretch, exactly as at the other edge, nothing hints at
 * hidden tabs. Past the reveal threshold (`sensitive_reveal_threshold`, fraction of the width) there's
 * a haptic tick; releasing there unlocks the sensitive tabs and opens the drawer on the hidden tab
 * nearest the visible ones (next to All on the left). A short pull bounces back. Touches that start in
 * the edge back-gesture strips never reveal.
 * Inactive while an item is dragged (edge paging creates new pages), in edit mode (page reorder),
 * while the drawer is open, or when no sensitive tab is locked. Re-locking is unchanged. With
 * "Require fingerprint or screen lock" on ([RevealLock]) the release asks first; cancel keeps them hidden.
 */
object HomeReveal {
    /** Tab the drawer should open on after a reveal from home (consumed by [ApplyPendingTab]). */
    var pendingTab by mutableStateOf<Long?>(null)

    /** Installed as [LauncherHooks.homePagerOverscroll]: the platform stretch plus the reveal pull. */
    @Composable
    fun overscroll(pager: PagerState): OverscrollEffect? {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val graph = context.graph
        val ui = LocalLauncherUi.current
        val drag = LocalDragController.current
        val tabs by graph.db.tabs().observeTabs().collectAsState(emptyList())
        val settings by graph.settings.settings.collectAsState(LauncherSettings())
        val unlocked by LauncherHooks.unlockedTabs.collectAsState()
        val locked = tabs.filter { it.sensitive && it.id !in unlocked }
        val enabled = locked.isNotEmpty() && !ui.editMode && !drag.isDragging && !ui.drawerTargetOpen
        val widthPx = pager.layoutInfo.viewportSize.width.toFloat().coerceAtLeast(1f)
        val side = settings.sensitiveRevealSide
        return rememberRevealOverscroll(
            side = side,
            enabled = enabled,
            thresholdPx = widthPx * settings.sensitiveRevealThreshold,
            onReveal = {
                val toUnlock = locked
                // optional fingerprint / screen-lock check first; a cancelled check keeps them hidden
                LauncherHooks.guardReveal(context, scope) {
                    // the hidden tab nearest the visible ones: first on the right, next to All on the left
                    pendingTab = TabOrder.revealLanding(toUnlock.map { TabOrder.Tab(it.id, it.position, true) }, side)
                    LauncherHooks.unlockedTabs.value = LauncherHooks.unlockedTabs.value + toUnlock.map { it.id }
                    ui.drawerTargetOpen = true // the drawer rises with its usual spring
                }
            },
        )
    }

    /** Called from the drawer header hook: once the revealed tab exists, switch the drawer to it. */
    @Composable
    fun ApplyPendingTab(p: DrawerHeaderParams) {
        val target = pendingTab ?: return
        val params = rememberUpdatedState(p)
        LaunchedEffect(target) {
            // one animated switch once the revealed tab is composed; re-try only if it didn't land
            repeat(3) {
                delay(50)
                params.value.selectTab(target)
                repeat(12) {
                    delay(50)
                    if (params.value.currentTab?.id == target) { pendingTab = null; return@LaunchedEffect }
                }
            }
            pendingTab = null
        }
    }
}
