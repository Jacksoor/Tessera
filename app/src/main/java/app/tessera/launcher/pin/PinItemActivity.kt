package app.tessera.launcher.pin

import app.tessera.launcher.R
import androidx.compose.ui.res.stringResource
import android.appwidget.AppWidgetManager
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Bundle
import app.tessera.launcher.widgets.legacyCells
import app.tessera.launcher.widgets.targetCellsX
import app.tessera.launcher.widgets.targetCellsY
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.lifecycleScope
import app.tessera.launcher.data.db.HomeItemEntity
import app.tessera.launcher.data.db.ItemType
import app.tessera.launcher.graph
import app.tessera.launcher.ui.theme.TesseraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Handles ACTION_CONFIRM_PIN_SHORTCUT / ACTION_CONFIRM_PIN_APPWIDGET (e.g. Chrome's
 * "Add to home screen"): a small confirmation card, then the item lands in the first free cell
 * of the current page (or the next page with room, or a new page).
 */
class PinItemActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val la = getSystemService(LauncherApps::class.java)
        val request = runCatching { la.getPinItemRequest(intent) }.getOrNull()
        if (request == null || !request.isValid) { finish(); return }
        val isShortcut = request.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT
        val label = if (isShortcut) (request.shortcutInfo?.shortLabel ?: request.shortcutInfo?.longLabel)?.toString().orEmpty()
        else request.getAppWidgetProviderInfo(this)?.loadLabel(packageManager).orEmpty()

        setContent {
            TesseraTheme {
                val icon by produceState<ImageBitmap?>(null) {
                    value = withContext(Dispatchers.IO) {
                        runCatching {
                            val dpi = resources.displayMetrics.densityDpi
                            val d = if (isShortcut) la.getShortcutIconDrawable(request.shortcutInfo!!, dpi)
                            else request.getAppWidgetProviderInfo(this@PinItemActivity)!!.let { it.loadPreviewImage(this@PinItemActivity, dpi) ?: it.loadIcon(this@PinItemActivity, dpi) }
                            d!!.toBitmap(d.intrinsicWidth.coerceIn(1, 512), d.intrinsicHeight.coerceIn(1, 512)).asImageBitmap()
                        }.getOrNull()
                    }
                }
                Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Column(Modifier.padding(24.dp).width(300.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (isShortcut) stringResource(R.string.pin_add_to_home) else stringResource(R.string.pin_add_widget), style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(16.dp))
                        icon?.let { Image(it, null, Modifier.size(if (isShortcut) 72.dp else 140.dp)) }
                        Spacer(Modifier.height(8.dp))
                        Text(label, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(20.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { finish() }) { Text(stringResource(R.string.action_cancel)) }
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = { accept(request) }) { Text(stringResource(R.string.action_add)) }
                        }
                    }
                }
            }
        }
    }

    private fun accept(request: LauncherApps.PinItemRequest) {
        val g = graph
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                if (request.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
                    val info = request.shortcutInfo ?: return@withContext
                    if (!request.accept()) return@withContext
                    val (screen, cell) = HomePlacement(g.db).firstFree(g.currentScreenId, 1, 1)
                    g.db.homeItems().insert(HomeItemEntity(
                        container = screen, type = ItemType.SHORTCUT, cellX = cell.x, cellY = cell.y,
                        componentKey = info.activity?.flattenToString() ?: "${info.`package`}/",
                        userSerial = g.apps.serialOf(info.userHandle),
                        shortcutId = info.id, shortcutPackage = info.`package`,
                        label = (info.shortLabel ?: info.longLabel)?.toString(),
                    ))
                } else {
                    val info = request.getAppWidgetProviderInfo(this@PinItemActivity) ?: return@withContext
                    val (cols, rows) = 4 to 6
                    // below Android 12 there are no target cells: estimate them from the minimum size
                    val density = resources.displayMetrics.density
                    val legacy = Build.VERSION.SDK_INT < 31
                    val sx = (if (info.targetCellsX > 0) info.targetCellsX else if (legacy) legacyCells(info.minWidth, density) else 2).coerceIn(1, cols)
                    val sy = (if (info.targetCellsY > 0) info.targetCellsY else if (legacy) legacyCells(info.minHeight, density) else 2).coerceIn(1, rows)
                    val id = g.widgets.allocateId()
                    val bound = g.widgets.manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null)
                    val ok = if (bound) request.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, id) })
                    else { g.widgets.deleteId(id); request.accept() }
                    if (!ok) return@withContext
                    val (screen, cell) = HomePlacement(g.db).firstFree(g.currentScreenId, sx, sy)
                    // Not allowed to bind silently: store a placeholder the user taps to add.
                    g.db.homeItems().insert(HomeItemEntity(
                        container = screen, type = ItemType.WIDGET, cellX = cell.x, cellY = cell.y, spanX = cell.spanX, spanY = cell.spanY,
                        appWidgetId = if (bound) id else null, widgetProvider = info.provider.flattenToString(),
                        userSerial = g.apps.serialOf(info.profile),
                    ))
                }
            }
            Toast.makeText(this@PinItemActivity, getString(R.string.toast_added_to_home), Toast.LENGTH_SHORT).show()
            finish()
        }
    }
}
