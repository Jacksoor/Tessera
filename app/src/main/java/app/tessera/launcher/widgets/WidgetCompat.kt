package app.tessera.launcher.widgets

import android.appwidget.AppWidgetProviderInfo
import android.os.Build
import kotlin.math.ceil

// Android 11 support: widget providers name their size in cells only from Android 12 on.

/** The provider's target width in cells, or 0 when it names none (always 0 below Android 12). */
val AppWidgetProviderInfo.targetCellsX: Int get() = if (Build.VERSION.SDK_INT >= 31) targetCellWidth else 0

/** The provider's target height in cells, or 0 when it names none (always 0 below Android 12). */
val AppWidgetProviderInfo.targetCellsY: Int get() = if (Build.VERSION.SDK_INT >= 31) targetCellHeight else 0

/**
 * Cells for a minimum size by the guideline widgets were designed to before Android 12
 * (n cells = 70 × n − 30 dp). Only used below Android 12, where there are no target cells.
 */
fun legacyCells(minPx: Int, density: Float): Int =
    ceil((minPx / density + 30f) / 70f).toInt().coerceAtLeast(1)
