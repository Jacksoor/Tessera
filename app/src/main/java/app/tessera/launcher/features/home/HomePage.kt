package app.tessera.launcher.features.home

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import android.app.Application
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import app.tessera.launcher.data.db.ScreenEntity
import app.tessera.launcher.data.settings.SettingsRepository
import app.tessera.launcher.features.feedback.Feedback
import app.tessera.launcher.graph
import app.tessera.launcher.hooks.LauncherHooks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Default home page: stored as the screen's id in `home_screen_id` (no schema change), mirrored
 * into [LauncherHooks.homeScreenId]. Core uses [LauncherHooks.homePageIndex] for the Home button,
 * cold start and the page indicator; a deleted screen falls back to the first page there.
 */
object HomePage {
    val KEY = SettingsRepository.Keys.custom("home_screen_id")

    fun install(app: Application) {
        val graph = app.graph
        graph.appScope.launch {
            graph.settings.raw.map { it[KEY]?.toLongOrNull() }.distinctUntilChanged().collect { id ->
                withContext(Dispatchers.Main) {
                    LauncherHooks.homeScreenId = id
                    LauncherHooks.homeScreenLoaded = true
                }
            }
        }
        LauncherHooks.editPageAction = { screen -> HomeButton(screen) }
    }

    suspend fun set(app: Application, screenId: Long) = app.graph.settings.set(KEY, screenId.toString())

    /** Edit mode: a home button on each page; filled on the current home page, springs when it changes. */
    @Composable
    private fun HomeButton(screen: ScreenEntity) {
        val context = LocalContext.current
        val app = context.applicationContext as Application
        val scope = rememberCoroutineScope()
        val haptics = LocalHapticFeedback.current
        val screens = app.graph.db.screens().observeAll()
        val all = androidx.compose.runtime.produceState(emptyList<ScreenEntity>(), screens) { screens.collect { value = it } }.value
        val isHome = all.isNotEmpty() && all.sortedBy { it.position }.getOrNull(LauncherHooks.homePageIndex(all.sortedBy { it.position }))?.id == screen.id
        val pop = remember { Animatable(1f) }
        LaunchedEffect(isHome) {
            if (isHome) {
                pop.snapTo(0.6f)
                pop.animateTo(1f, spring(dampingRatio = 0.35f, stiffness = Spring.StiffnessMedium))
            } else {
                pop.animateTo(1f, tween(150))
            }
        }
        val mod = Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }
        if (isHome) {
            FilledIconButton(onClick = {}, modifier = mod) { Icon(Icons.Rounded.Home, stringResource(R.string.home_page_is_home)) }
        } else {
            FilledTonalIconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    Feedback.action("home page set to screen ${screen.id}")
                    scope.launch { set(app, screen.id) }
                },
                modifier = mod,
            ) { Icon(Icons.Outlined.Home, stringResource(R.string.home_page_make_home)) }
        }
        Spacer(Modifier.width(8.dp))
    }
}
