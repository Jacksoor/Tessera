package app.tessera.launcher.widgets

import app.tessera.logic.util.LabelOrder
import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import android.appwidget.AppWidgetProviderInfo
import android.os.Build
import android.os.Process
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.drawable.toBitmap
import app.tessera.launcher.graph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Hosts one widget, filling its cells exactly (minus [paddingDp]); provider min/max sizes are ignored.
 */
@Composable
fun WidgetHostComposable(appWidgetId: Int, paddingDp: Int, gestures: WidgetGestureListener, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val mgr = ctx.graph.widgets
    val density = LocalDensity.current
    val g by rememberUpdatedState(gestures)
    val proxy = remember {
        object : WidgetGestureListener {
            override fun onLongPress(rawX: Float, rawY: Float) = g.onLongPress(rawX, rawY)
            override fun onLongPressMove(rawX: Float, rawY: Float) = g.onLongPressMove(rawX, rawY)
            override fun onLongPressUp() = g.onLongPressUp()
        }
    }
    DisposableEffect(Unit) {
        mgr.startListening()
        onDispose { mgr.stopListening() }
    }
    val scale = app.tessera.launcher.hooks.WidgetTuning.scale(appWidgetId)
    Box(modifier.fillMaxSize().widgetInset(paddingDp)) {
        val info = remember(appWidgetId) { mgr.info(appWidgetId) }
        if (info == null) {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.6f)),
                contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.widget_unavailable), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            return@Box
        }
        val ref = remember { arrayOfNulls<TesseraWidgetHostView>(1) }
        AndroidView(
            factory = { c ->
                (mgr.createView(c, appWidgetId) ?: TesseraWidgetHostView(c)).apply {
                    listener = proxy
                    ref[0] = this
                }
            },
            // laid out at size/scale and scaled back up: content gets bigger/smaller within the frame;
            // the scaled size is what the provider sees (onSizeChanged is inside the scale layout)
            modifier = Modifier.fillMaxSize().scaledContent(scale).onSizeChanged { size ->
                val v = ref[0] ?: return@onSizeChanged
                with(density) { mgr.updateSize(v, size.width.toDp().value, size.height.toDp().value) }
            },
            update = { v -> v.listener = proxy },
        )
    }
}

/** Positive: padding. Negative: the content grows by that much on each side (bleeds into the cell gaps). */
private fun Modifier.widgetInset(dp: Int): Modifier =
    if (dp >= 0) this.padding(dp.dp)
    else this.layout { m, c ->
        val e = (-dp).dp.roundToPx()
        val w = if (c.hasBoundedWidth) c.maxWidth + 2 * e else c.maxWidth
        val h = if (c.hasBoundedHeight) c.maxHeight + 2 * e else c.maxHeight
        val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
        layout(c.maxWidth, c.maxHeight) { p.place(-e, -e) }
    }

/** Measures the child at (size / [scale]) and draws it scaled by [scale] around the centre. */
private fun Modifier.scaledContent(scale: Float): Modifier =
    if (scale == 1f) this
    else this.layout { m, c ->
        val w = (c.maxWidth / scale).toInt().coerceAtLeast(1)
        val h = (c.maxHeight / scale).toInt().coerceAtLeast(1)
        val p = m.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
        layout(c.maxWidth, c.maxHeight) {
            p.placeWithLayer((c.maxWidth - w) / 2, (c.maxHeight - h) / 2) {
                scaleX = scale; scaleY = scale
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin.Center
            }
        }
    }

data class WidgetGroup(val label: String, val packageName: String, val providers: List<AppWidgetProviderInfo>)

/** Bottom-sheet content listing all widget providers grouped by app, with previews. */
@Composable
fun WidgetPicker(onPick: (AppWidgetProviderInfo) -> Unit) {
    val ctx = LocalContext.current
    val groups by produceState(emptyList<WidgetGroup>()) {
        value = withContext(Dispatchers.IO) {
            val mgr = ctx.graph.widgets.manager
            val pm = ctx.packageManager
            ctx.getSystemService(android.os.UserManager::class.java).userProfiles.flatMap { mgr.getInstalledProvidersForProfile(it) }
                .groupBy { it.provider.packageName }
                .map { (pkg, list) ->
                    val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
                    WidgetGroup(label, pkg, list)
                }.sortedWith(compareBy(LabelOrder.comparator()) { it.label })
        }
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 640.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp)) {
        items(groups, key = { it.packageName }) { g ->
            Column(Modifier.padding(vertical = 8.dp)) {
                Text(g.label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
                LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(g.providers, key = { it.provider.flattenToString() }) { p -> WidgetPreviewCard(p) { onPick(p) } }
                }
            }
        }
    }
}

@Composable
private fun WidgetPreviewCard(info: AppWidgetProviderInfo, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val preview by produceState<ImageBitmap?>(null, info) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val d = info.loadPreviewImage(ctx, ctx.resources.displayMetrics.densityDpi) ?: info.loadIcon(ctx, ctx.resources.displayMetrics.densityDpi)
                val w = d.intrinsicWidth.coerceIn(1, 600); val h = d.intrinsicHeight.coerceIn(1, 600)
                d.toBitmap(w, h).asImageBitmap()
            }.getOrNull()
        }
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = Modifier.width(160.dp).clickable(onClick = onClick),
    ) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(140.dp, 110.dp), contentAlignment = Alignment.Center) {
                preview?.let { Image(it, null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize()) }
                    ?: Icon(Icons.Rounded.Widgets, null)
            }
            Spacer(Modifier.size(6.dp))
            Text(info.loadLabel(ctx.packageManager), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row {
                // grid size, language-neutral; below Android 12 estimated from the minimum size
                val legacy = Build.VERSION.SDK_INT < 31
                val density = ctx.resources.displayMetrics.density
                val w = info.targetCellsX.takeIf { it > 0 } ?: if (legacy) legacyCells(info.minWidth, density) else null
                val h = info.targetCellsY.takeIf { it > 0 } ?: if (legacy) legacyCells(info.minHeight, density) else null
                Text("${w ?: "?"}×${h ?: "?"}",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Default span for a newly added widget, from target cells or min size vs. cell size. */
fun defaultSpan(info: AppWidgetProviderInfo, cellWidthDp: Float, cellHeightDp: Float, cols: Int, rows: Int, density: Float): Pair<Int, Int> {
    val sx = if (info.targetCellsX > 0) info.targetCellsX
    else ((info.minWidth / density + 16) / cellWidthDp).toInt().coerceAtLeast(1)
    val sy = if (info.targetCellsY > 0) info.targetCellsY
    else ((info.minHeight / density + 16) / cellHeightDp).toInt().coerceAtLeast(1)
    return sx.coerceIn(1, cols) to sy.coerceIn(1, rows)
}

val myUser get() = Process.myUserHandle()

/**
 * Imported widget without a bound id: shows the provider's preview/icon + label and "Tap to add"
 * (runs bind → configure and attaches the id in place), or a dimmed "Not installed" state.
 */
@Composable
fun WidgetPlaceholder(item: app.tessera.launcher.data.db.HomeItemEntity, onAdd: (AppWidgetProviderInfo) -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val info by produceState<AppWidgetProviderInfo?>(null, item.widgetProvider) {
        value = withContext(Dispatchers.IO) {
            val cn = item.widgetProvider?.let { android.content.ComponentName.unflattenFromString(it) } ?: return@withContext null
            val um = ctx.getSystemService(android.os.UserManager::class.java)
            val user = um.getUserForSerialNumber(item.userSerial) ?: myUser
            val mgr = ctx.graph.widgets.manager
            (mgr.getInstalledProvidersForProfile(user) + mgr.getInstalledProvidersForProfile(myUser))
                .firstOrNull { it.provider == cn }
                // Same package, different class name (renamed provider) as a fallback.
                ?: mgr.getInstalledProvidersForProfile(myUser).firstOrNull { it.provider.packageName == cn.packageName && it.provider.className.endsWith(cn.shortClassName.substringAfterLast('.')) }
        }
    }
    val preview by produceState<ImageBitmap?>(null, info) {
        val i = info ?: return@produceState
        value = withContext(Dispatchers.IO) {
            runCatching {
                val dpi = ctx.resources.displayMetrics.densityDpi
                val d = i.loadPreviewImage(ctx, dpi) ?: i.loadIcon(ctx, dpi)
                d.toBitmap(d.intrinsicWidth.coerceIn(1, 600), d.intrinsicHeight.coerceIn(1, 600)).asImageBitmap()
            }.getOrNull()
        }
    }
    val installed = info != null
    val label = info?.loadLabel(ctx.packageManager) ?: item.widgetProvider?.substringBefore('/') ?: stringResource(R.string.widget_default_name)
    Box(
        modifier.fillMaxSize().padding((item.widgetPaddingDp + 4).coerceAtLeast(0).dp)
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (installed) 0.85f else 0.45f))
            .then(if (installed) Modifier.clickable { info?.let(onAdd) } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        preview?.let {
            Image(it, null, contentScale = ContentScale.Fit, alpha = 0.35f, modifier = Modifier.fillMaxSize().padding(8.dp))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(8.dp)) {
            Icon(Icons.Rounded.Widgets, null, tint = MaterialTheme.colorScheme.primary.copy(alpha = if (installed) 1f else 0.5f))
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (installed) 1f else 0.5f))
            Text(if (installed) stringResource(R.string.widget_tap_to_add) else stringResource(R.string.widget_not_installed), style = MaterialTheme.typography.labelSmall,
                color = if (installed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f))
        }
    }
}
