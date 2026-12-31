package app.tessera.launcher.ui.icons

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import app.tessera.logic.icons.LayerRaster
import kotlin.math.roundToInt
import app.tessera.launcher.data.apps.AppInfo
import app.tessera.logic.icons.Extraction
import app.tessera.logic.icons.GlyphSource
import app.tessera.logic.icons.IconPlanes
import app.tessera.logic.icons.ThemeBias
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.tessera.logic.icons.ThemeOptimizer
import app.tessera.logic.icons.ThemeParams
import app.tessera.logic.icons.ThemeRenderer
import androidx.compose.ui.graphics.asAndroidBitmap

/** Colors used to tint themed icons (derived from the Material You scheme). */
data class IconColors(
    val background: Int,
    val foreground: Int,
    /** Third tonal level (between plate and glyph) for 3-level themed icons. */
    val mid: Int = androidx.core.graphics.ColorUtils.blendARGB(background, foreground, 0.5f),
)

enum class IconMode { THEMED, ORIGINAL }

/**
 * Loads and renders launcher icons:
 * - THEMED: monochrome layer of AdaptiveIconDrawable tinted with Material You colors;
 *   fallback for apps without monochrome layer: luminance mask of the foreground / full icon.
 * - ORIGINAL: system icon, shaped by the adaptive mask.
 * - custom icon uri overrides both (still clipped to the system mask).
 */
class IconLoader(private val context: Context, private val customIcons: app.tessera.launcher.features.icons.CustomIconStore) {
    companion object {
        /** Disk cache cap (icon slots); about 50 KB each. */
        const val MAX_DISK_SLOTS = 600
    }

    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    fun cached(key: String): ImageBitmap? = cache.get(key)

    // ------------------------------------------------------------------ disk cache + startup preload
    // Rendered icons are kept on disk per *slot* (app + mode + colours + size + custom icon, without the
    // theme params) together with the exact cache key they were rendered for. At process start
    // [preload] restores tuned params, manual overrides and all slot bitmaps into memory, so a cold
    // start's first composition finds its icons; a slot whose key changed (new tuning, version bump)
    // still has its previous bitmap to show until the new one is rendered.
    private val diskDir by lazy { java.io.File(context.cacheDir, "icons").apply { mkdirs() } }
    private val diskIndex by lazy { context.getSharedPreferences("icon_disk_index", Context.MODE_PRIVATE) }
    private val slotMem = java.util.concurrent.ConcurrentHashMap<String, ImageBitmap>()
    private val diskWriter = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "icon-disk").apply { priority = Thread.MIN_PRIORITY } }

    fun slotKey(app: AppInfo, mode: IconMode, colors: IconColors, sizePx: Int, customUri: String?) =
        "${app.key}|$mode|${colors.background}|${colors.foreground}|${colors.mid}|$sizePx|${customUri.orEmpty()}"

    /** Last bitmap shown in this slot (possibly for older params), or null. */
    fun peekSlot(slot: String): ImageBitmap? = slotMem[slot]

    private fun fileFor(slot: String) = java.io.File(diskDir, Integer.toHexString(slot.hashCode()) + "_" + slot.length + ".png")

    private fun remember(slot: String, key: String, bmp: ImageBitmap) {
        slotMem[slot] = bmp
        if (diskIndex.getString(slot, null) == key) return
        diskWriter.execute {
            runCatching {
                val f = fileFor(slot); val tmp = java.io.File(f.path + ".tmp")
                tmp.outputStream().use { bmp.asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
                tmp.renameTo(f)
                diskIndex.edit().putString(slot, key).apply()
            }
        }
    }

    /**
     * Restores tuned params (prefs), manual overrides (DB) and slot bitmaps (disk) into memory.
     * Call once at process start, off the main thread.
     */
    suspend fun preload(db: app.tessera.launcher.data.db.TesseraDatabase) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        app.tessera.launcher.util.StartupTrace.mark("preloadStart")
        loadTunedFromPrefs()
        runCatching {
            val overrides = db.overrides().observeAll().first()
            setManualParams(overrides.associate { "${it.componentKey}#${it.userSerial}" to it.themeParams })
        }
        var entries = diskIndex.all.mapNotNull { (slot, key) -> (key as? String)?.let { slot to it } }
        // Slots are per colour scheme too, so wallpaper changes leave stale ones: cap and start over.
        if (entries.size > MAX_DISK_SLOTS) {
            diskIndex.edit().clear().apply()
            diskDir.listFiles()?.forEach { it.delete() }
            entries = emptyList()
        }
        kotlinx.coroutines.coroutineScope {
            entries.chunked((entries.size / 4).coerceAtLeast(1)).forEach { chunk ->
                launch {
                    for ((slot, key) in chunk) {
                        val f = fileFor(slot)
                        val bmp = runCatching { BitmapFactory.decodeFile(f.path)?.also { it.prepareToDraw() }?.asImageBitmap() }.getOrNull()
                            // A blank custom-icon render (a failed read in an older version) is not an icon.
                            ?.takeUnless { !slot.endsWith("|") && isBlank(it.asAndroidBitmap()) }
                        if (bmp == null) { diskIndex.edit().remove(slot).apply(); continue }
                        slotMem[slot] = bmp
                        if (cache.get(key) == null) cache.put(key, bmp)
                    }
                }
            }
        }
        app.tessera.launcher.util.StartupTrace.mark("preloadDone icons=${entries.size}")
    }

    /** Tuned params of the current algorithm version, without waiting for [ensureTuned]. */
    private fun loadTunedFromPrefs() {
        val suffix = "|v${ThemeOptimizer.ALGORITHM_VERSION}"
        for ((k, v) in tunedPrefs.all) {
            if (!k.endsWith(suffix)) continue
            val parts = k.removeSuffix(suffix).split("|") // appKey | vc.installStamp | mode
            if (parts.size < 3) continue
            val params = ThemeParams.decode(v as? String) ?: continue
            tuned.putIfAbsent("${parts[0]}|${parts[2]}", params)
        }
        recomputeBiases()
    }

    // ------------------------------------------------------------------ parametric theming
    // Every icon is themed: plate + glyph (+ mid tone), from ThemeParams that are auto-tuned per app
    // (ThemeOptimizer, in the background, cached per component + install + algorithm version)
    // or set by the user in the per-icon editor (stored in app_overrides.themeParams).

    /** Bumped when tuned or manual params change (Compose state: icons recompose). */
    var scoreVersion by androidx.compose.runtime.mutableIntStateOf(0)
        private set
    /** Kept for callers that key effects on it (Drawer.kt); same as [scoreVersion]. */
    val policy: Int get() = scoreVersion

    private val tuned = java.util.concurrent.ConcurrentHashMap<String, ThemeParams>() // app.key -> params
    @Volatile private var manual: Map<String, ThemeParams> = emptyMap()
    private val tunedPrefs by lazy { context.getSharedPreferences("icon_theme_params", Context.MODE_PRIVATE) }

    /** User overrides from the DB (app.key.toString() -> encoded params). */
    fun setManualParams(encoded: Map<String, String?>) {
        val m = encoded.mapNotNull { (k, v) -> ThemeParams.decode(v)?.let { k to it } }.toMap()
        if (m != manual) { manual = m; recomputeBiases(); scoreVersion++ }
    }

    // ------------------------------------------------------------------ learned bias from hand edits
    // Per theme: average delta of the user's manual params against the raw auto result of the same
    // apps, applied to auto results once there are ThemeBias.MIN_EDITS edits. Edits present when the
    // user pressed Reset are ignored (until they're changed again).
    private val biases = java.util.concurrent.ConcurrentHashMap<String, ThemeBias>() // mode -> bias
    private val biasPrefs by lazy { context.getSharedPreferences("icon_theme_bias", Context.MODE_PRIVATE) }
    private fun excluded(): Set<String> = biasPrefs.getStringSet("excluded", emptySet()).orEmpty()

    fun biasFor(colors: IconColors? = lastColors): ThemeBias = biases[modeKey(colors)] ?: ThemeBias.NONE

    /** Stop adapting to the current hand edits (they stay as they are; new or changed edits count). */
    fun resetBias() {
        biasPrefs.edit().putStringSet("excluded", manual.map { (k, v) -> "$k=${v.encode()}" }.toSet()).apply()
        recomputeBiases(); scoreVersion++
    }

    /** The hand edits "Reset" excluded from learning ("appKey=params"), for a backup. */
    fun biasExcluded(): Set<String> = excluded()

    /** Replaces them (a backup import). */
    fun setBiasExcluded(entries: Set<String>) {
        biasPrefs.edit().putStringSet("excluded", entries).apply()
        recomputeBiases(); scoreVersion++
    }

    private fun recomputeBiases() {
        val ex = excluded()
        for (mk in listOf("dark", "light")) {
            val pairs = manual.mapNotNull { (k, m) ->
                if ("$k=${m.encode()}" in ex) null else tuned["$k|$mk"]?.let { it to m }
            }
            biases[mk] = ThemeBias.learn(pairs)
        }
    }

    fun manualParams(app: AppInfo): ThemeParams? = manual[app.key.toString()]
    /** Theme the last icons were drawn in (tuning target when no colours are passed). */
    @Volatile var lastColors: IconColors? = null

    /** Tuning is per theme: in dark mode the glyph is lighter than the plate, in light mode darker. */
    private fun modeKey(colors: IconColors?) = if (colors?.let { lightGlyph(it) } != false) "dark" else "light"
    fun lightGlyph(c: IconColors) = androidx.core.graphics.ColorUtils.calculateLuminance(c.foreground) >
        androidx.core.graphics.ColorUtils.calculateLuminance(c.background)

    /** Raw optimizer result for the theme (before the learned bias). */
    fun tunedParams(app: AppInfo, colors: IconColors? = lastColors): ThemeParams? = tuned["${app.key}|${modeKey(colors)}"]

    /** What "Auto" shows: the tuned result with the learned bias applied. */
    fun autoParams(app: AppInfo, colors: IconColors? = lastColors): ThemeParams? = tunedParams(app, colors)?.let { biasFor(colors).apply(it) }

    /** Params used for [app]: manual > auto (tuned + bias, for the current theme) > a quick default until tuning has run. */
    fun paramsFor(app: AppInfo, colors: IconColors? = lastColors): ThemeParams =
        manualParams(app) ?: autoParams(app, colors) ?: defaultParams(app)

    private val defaults = java.util.concurrent.ConcurrentHashMap<String, ThemeParams>()

    /** Quick default (no tuning); cached per app because it loads the icon drawable. */
    private fun defaultParams(app: AppInfo): ThemeParams = defaults.getOrPut("${app.key}@${app.installStamp}") { computeDefault(app) }

    private fun computeDefault(app: AppInfo): ThemeParams {
        val d = app.activityInfo.getIcon(context.resources.displayMetrics.densityDpi)
        return when {
            d is AdaptiveIconDrawable && d.monochromeLayer != null -> ThemeParams.MONO
            d is AdaptiveIconDrawable -> ThemeParams(GlyphSource.FOREGROUND, Extraction.ALPHA, threshold = 0.6f, softness = 0.15f)
            else -> ThemeParams(GlyphSource.FULL, Extraction.LUMINANCE, removeBackground = true)
        }
    }

    /**
     * Auto-tunes params for every app without a cached result (off the main thread, per-icon time
     * budget). Bumps [scoreVersion] once when anything new arrived.
     */
    suspend fun ensureTuned(apps: List<AppInfo>, colors: IconColors, budgetMs: Long = 350) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        lastColors = colors
        val light = lightGlyph(colors)
        val mk = modeKey(colors)
        val pm = context.packageManager
        val vcs = HashMap<String, Long>()
        var changed = false
        val suffix = "|v${ThemeOptimizer.ALGORITHM_VERSION}"
        tunedPrefs.all.keys.filterNot { it.endsWith(suffix) }.takeIf { it.isNotEmpty() }?.let { stale ->
            tunedPrefs.edit().apply { stale.forEach { remove(it) } }.apply()
        }
        // Entries of earlier installs (other version or APK) per app and mode, dropped once retuned.
        val earlier = tunedPrefs.all.keys.filter { it.endsWith(suffix) }
            .groupBy { k -> k.removeSuffix(suffix).split("|").let { "${it.first()}|${it.last()}" } }
        for (a in apps) {
            val vc = vcs.getOrPut(a.packageName) { runCatching { pm.getPackageInfo(a.packageName, 0).longVersionCode }.getOrDefault(0L) }
            val pk = "${a.key}|$vc.${a.installStamp}|$mk|v${ThemeOptimizer.ALGORITHM_VERSION}"
            val dpi = context.resources.displayMetrics.densityDpi
            val hasMono = runCatching { (a.activityInfo.getIcon(dpi) as? AdaptiveIconDrawable)?.monochromeLayer != null }.getOrDefault(false)
            // Designer monochrome layer: always the app glyph, standard tint, never tuned.
            val params = if (hasMono) ThemeParams.MONO else ThemeParams.decode(tunedPrefs.getString(pk, null)) ?: runCatching {
                ThemeOptimizer.optimize(planes(a, 32), budgetMs, lightGlyph = light).params
            }.getOrElse { defaultParams(a) }.also { tunedPrefs.edit().putString(pk, it.encode()).apply() }
            earlier["${a.key}|$mk"]?.filter { it != pk }?.takeIf { it.isNotEmpty() }?.let { stale ->
                tunedPrefs.edit().apply { stale.forEach { remove(it) } }.apply()
            }
            if (tuned.put("${a.key}|$mk", params) != params) changed = true
        }
        val before = biases[mk]
        recomputeBiases()
        if (changed || biases[mk] != before) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { scoreVersion++ }
    }

    /** Pixel planes of an app icon for the renderer/optimizer. Blocking. */
    fun planes(app: AppInfo, size: Int): IconPlanes {
        val dpi = context.resources.displayMetrics.densityDpi
        val d: Drawable = app.activityInfo.getIcon(dpi) ?: app.activityInfo.getBadgedIcon(dpi)
        val n = size * size
        fun pixels(draw: (Canvas) -> Unit): IntArray {
            val b = createBitmap(size, size); draw(Canvas(b))
            return IntArray(n).also { b.getPixels(it, 0, size, 0, 0, size, size); b.recycle() }
        }
        val maskPx = pixels { c -> c.drawPath(maskPath(size), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }) }
        val fullPx = IntArray(n).also { renderDrawable(d, IconMode.ORIGINAL, IconColors(0, 0), size).getPixels(it, 0, size, 0, 0, size, size) }
        fun a(px: IntArray) = FloatArray(n) { (px[it] ushr 24) / 255f }
        fun ch(px: IntArray, sh: Int) = FloatArray(n) { ((px[it] shr sh) and 0xFF) / 255f }
        val fgPx = (d as? AdaptiveIconDrawable)?.foreground?.let { fg -> pixels { c -> drawLayer(c, fg, size, null) } }
        val monoPx = (d as? AdaptiveIconDrawable)?.monochromeLayer?.let { m -> pixels { c -> drawLayer(c, m, size, null) } }
        return IconPlanes(
            size, a(maskPx),
            ch(fullPx, 16), ch(fullPx, 8), ch(fullPx, 0), a(fullPx),
            fgPx?.let { ch(it, 16) }, fgPx?.let { ch(it, 8) }, fgPx?.let { ch(it, 0) }, fgPx?.let { a(it) },
            monoPx?.let { a(it) },
        )
    }

    /** Paints a tone map with the palette: plate (0) -> [mid (0.5)] -> glyph (1). */
    fun paint(t: ThemeRenderer.Tones, mask: FloatArray, colors: IconColors): Bitmap {
        val n = t.size * t.size
        val out = IntArray(n)
        for (i in 0 until n) {
            val m = mask[i]
            if (m <= 0f) continue
            val v = (if (m > 0f) t.tone[i] / m else 0f).coerceIn(0f, 1f)
            val c = if (t.levels == 2) androidx.core.graphics.ColorUtils.blendARGB(colors.background, colors.foreground, v)
            else if (v < 0.5f) androidx.core.graphics.ColorUtils.blendARGB(colors.background, colors.mid, v * 2)
            else androidx.core.graphics.ColorUtils.blendARGB(colors.mid, colors.foreground, (v - 0.5f) * 2)
            out[i] = (((m * 255).toInt().coerceIn(0, 255)) shl 24) or (c and 0x00FFFFFF)
        }
        return Bitmap.createBitmap(out, t.size, t.size, Bitmap.Config.ARGB_8888)
    }

    /** Themed rendering of [app] with explicit [params] (editor preview). Blocking. */
    fun renderThemed(app: AppInfo, params: ThemeParams, colors: IconColors, size: Int): ImageBitmap {
        val p = planes(app, size)
        return paint(ThemeRenderer.render(p, params), p.mask, colors).asImageBitmap()
    }

    /**
     * Part of every render's cache key: bump it when rendering changes, so renders cached on disk by
     * an earlier version are redone (2: layers drawn at their natural size, [drawScaled]).
     */
    private val renderVersion = 2

    fun cacheKey(app: AppInfo, mode: IconMode, colors: IconColors, sizePx: Int, customUri: String?, @Suppress("UNUSED_PARAMETER") override: String? = null) =
        "r$renderVersion|${app.key}@${app.installStamp}|$mode|${if (mode == IconMode.THEMED && customUri == null) paramsFor(app, colors).encode() + "|" + biasFor(colors).key() else ""}|" +
            "${colors.background}|${colors.foreground}|${colors.mid}|$sizePx|${customUri.orEmpty()}"

    fun invalidate() = cache.evictAll()

    /**
     * The largest earlier render of [key]'s custom icon [customUri] from the disk cache, or null.
     * Lets the custom-icon migration keep an icon whose source image is no longer readable.
     */
    fun rescueCustom(key: app.tessera.launcher.data.apps.AppKey, customUri: String): Bitmap? {
        val prefix = "$key|"; val suffix = "|$customUri"
        return diskIndex.all.keys.asSequence()
            .filter { it.startsWith(prefix) && it.endsWith(suffix) }
            .mapNotNull { slot -> slot.removePrefix(prefix).removeSuffix(suffix).split('|').getOrNull(4)?.toIntOrNull()?.let { slot to it } }
            .sortedByDescending { it.second }
            .mapNotNull { (slot, _) -> runCatching { BitmapFactory.decodeFile(fileFor(slot).path) }.getOrNull() }
            .firstOrNull { !isBlank(it) }
    }

    /** True when the bitmap is (almost) fully transparent, e.g. a failed render. */
    private fun isBlank(b: Bitmap): Boolean {
        val step = maxOf(1, b.width / 16)
        for (y in 0 until b.height step step) for (x in 0 until b.width step step) if (android.graphics.Color.alpha(b.getPixel(x, y)) > 16) return false
        return true
    }

    /** Blocking; call off the main thread. ([override] is ignored; per-app params come from [setManualParams].) */
    fun load(app: AppInfo, mode: IconMode, colors: IconColors, sizePx: Int, customUri: String?, @Suppress("UNUSED_PARAMETER") override: String? = null): ImageBitmap {
        val key = cacheKey(app, mode, colors, sizePx, customUri)
        cache.get(key)?.let { return it }
        val custom = customUri?.let { runCatching { loadCustom(it, sizePx) }.getOrNull() }
        if (customUri != null && custom == null) customIcons.reportUnreadable(app.key)
        val bmp = (custom ?: runCatching {
            // No custom icon, or its image can't be read: the app's normal icon (the setting stays).
            if (mode == IconMode.ORIGINAL) render(app, IconMode.ORIGINAL, colors, sizePx, null)
            else renderThemed(app, paramsFor(app, colors), colors, sizePx).asAndroidBitmap()
        }.getOrElse {
            android.util.Log.w("Tessera", "icon render failed for ${app.key}", it)
            createBitmap(sizePx, sizePx)
        }).asImageBitmap()
        cache.put(key, bmp)
        // A fallback for an unreadable custom image is not kept on disk, so the slot's earlier
        // render stays available to [rescueCustom].
        if (customUri == null || custom != null) remember(slotKey(app, mode, colors, sizePx, customUri), key, bmp)
        return bmp
    }

    /** Original (untinted) icon, for the editor's side-by-side. Blocking. */
    fun loadOriginal(app: AppInfo, sizePx: Int): ImageBitmap = load(app, IconMode.ORIGINAL, IconColors(0, 0), sizePx, null)

    /**
     * Pinned shortcut icon: the shortcut's own icon (themed like apps), with a small app badge
     * at the bottom-right (Launcher3 convention). Blocking; call off the main thread.
     */
    fun loadShortcut(info: android.content.pm.ShortcutInfo, app: AppInfo?, mode: IconMode, colors: IconColors, sizePx: Int): ImageBitmap {
        val key = "sc|${info.`package`}|${info.id}|${info.userHandle.hashCode()}|$mode|${colors.background}|${colors.foreground}|$sizePx"
        cache.get(key)?.let { return it }
        val la = context.getSystemService(android.content.pm.LauncherApps::class.java)
        val dpi = context.resources.displayMetrics.densityDpi
        val d = runCatching { la.getShortcutIconDrawable(info, dpi) }.getOrNull()
        val base = if (d != null) renderDrawable(d, mode, colors, sizePx)
        else if (app != null) render(app, mode, colors, sizePx, null) else createBitmap(sizePx, sizePx)
        if (app != null && d != null) {
            val badge = (sizePx * 0.42f).toInt()
            val b = render(app, mode, colors, badge, null)
            val c = Canvas(base)
            val left = (sizePx - badge).toFloat(); val top = (sizePx - badge).toFloat()
            // Ring in the plate color so the badge reads on top of the icon.
            c.drawCircle(left + badge / 2f, top + badge / 2f, badge / 2f + sizePx * 0.03f,
                Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colors.background })
            c.drawBitmap(b, left, top, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
        return base.asImageBitmap().also { cache.put(key, it) }
    }

    private fun maskPath(sizePx: Int): Path {
        // getIconMask() is scaled to the drawable's bounds.
        val probe = AdaptiveIconDrawable(android.graphics.drawable.ColorDrawable(0), android.graphics.drawable.ColorDrawable(0))
        probe.setBounds(0, 0, sizePx, sizePx)
        return Path(probe.iconMask)
    }

    private fun render(app: AppInfo, mode: IconMode, colors: IconColors, size: Int, customUri: String?): Bitmap {
        if (customUri != null) loadCustom(customUri, size)?.let { return it }
        val density = context.resources.displayMetrics.densityDpi
        val drawable: Drawable = app.activityInfo.getIcon(density) ?: app.activityInfo.getBadgedIcon(density)
        return renderDrawable(drawable, mode, colors, size)
    }

    /** Shapes + themes any icon drawable (apps, shortcuts). */
    fun renderDrawable(drawable: Drawable, mode: IconMode, colors: IconColors, size: Int): Bitmap {
        val out = createBitmap(size, size)
        val canvas = Canvas(out)
        val mask = maskPath(size)

        if (drawable is AdaptiveIconDrawable) {
            val mono = drawable.monochromeLayer
            if (mode == IconMode.THEMED) {
                canvas.save(); canvas.clipPath(mask)
                canvas.drawColor(colors.background)
                if (mono != null) {
                    drawLayer(canvas, mono, size, PorterDuffColorFilter(colors.foreground, PorterDuff.Mode.SRC_IN))
                } else {
                    drawFallbackThemed(canvas, drawable.foreground, size, colors, bg = drawable.background)
                }
                canvas.restore()
            } else {
                canvas.save(); canvas.clipPath(mask)
                drawable.background?.let { drawLayer(canvas, it, size, null) }
                drawable.foreground?.let { drawLayer(canvas, it, size, null) }
                canvas.restore()
            }
        } else {
            // Legacy icon: draw inside the shape on a neutral plate.
            canvas.save(); canvas.clipPath(mask)
            if (mode == IconMode.THEMED) {
                canvas.drawColor(colors.background)
                drawFallbackThemed(canvas, drawable, size, colors, legacy = true)
            } else {
                canvas.drawColor(0xFFFFFFFF.toInt())
                drawLegacyInset(canvas, drawable, size, null)
            }
            canvas.restore()
        }
        return out
    }

    /** Adaptive layers are 108dp with the inner 72dp visible: draw at 150% centered. */
    private fun drawLayer(canvas: Canvas, d: Drawable, size: Int, filter: android.graphics.ColorFilter?) {
        val inset = size / 4
        drawScaled(canvas, d, -inset, -inset, size + inset, layerPx, filter)
    }

    private fun drawLegacyInset(canvas: Canvas, d: Drawable, size: Int, filter: android.graphics.ColorFilter?) {
        val inset = (size * 0.16f).toInt()
        drawScaled(canvas, d, inset, inset, size - inset, d.intrinsicWidth, filter)
    }

    /** An adaptive icon layer's natural size: 108 dp. */
    private val layerPx: Int get() = (108 * context.resources.displayMetrics.density).roundToInt()

    /**
     * Draws [d] into the square of [side] px at ([left], [top]). Below its [natural] size it is drawn
     * at that size offscreen and scaled down ([LayerRaster]): insets and paddings fixed in dp (Drive's
     * monochrome layer is an `<inset>` of 26 dp) would otherwise swallow the content at small sizes.
     */
    private fun drawScaled(canvas: Canvas, d: Drawable, left: Int, top: Int, right: Int, natural: Int, filter: android.graphics.ColorFilter?) {
        val side = right - left
        val drawn = LayerRaster.drawSize(side, natural)
        d.colorFilter = filter
        if (drawn == side || side <= 0) {
            d.setBounds(left, top, right, top + side)
            d.draw(canvas)
        } else {
            var bmp = createBitmap(drawn, drawn)
            d.setBounds(0, 0, drawn, drawn)
            d.draw(Canvas(bmp))
            for (s in LayerRaster.halvings(drawn, side)) {
                val next = bmp.scale(s, s, true)
                bmp.recycle()
                bmp = next
            }
            canvas.drawBitmap(bmp, null, android.graphics.Rect(left, top, right, top + side), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            bmp.recycle()
        }
        d.colorFilter = null
    }

    /**
     * Fallback for icons without a monochrome layer (Pixel-like): derive a single-tone glyph mask
     * from the foreground layer and paint it in the themed foreground color.
     * - Glyph-on-background icons (foreground mostly transparent): mask = foreground alpha;
     *   details whose luminance differs strongly from the glyph's dominant tone become a lighter
     *   cut-out, so multi-part logos stay readable.
     * - Full-bleed foregrounds: mask = luminance contrast against the mean, choosing the minority
     *   (logo) side, drawn slightly inset.
     */
    private fun drawFallbackThemed(canvas: Canvas, fg: Drawable?, size: Int, colors: IconColors, bg: Drawable? = null, legacy: Boolean = false) {
        fg ?: return
        val layer = createBitmap(size, size)
        val lc = Canvas(layer)
        if (legacy) drawLegacyInset(lc, fg, size, null) else drawLayer(lc, fg, size, null)
        val px = IntArray(size * size)
        layer.getPixels(px, 0, size, 0, 0, size, size)
        layer.recycle()

        fun lum(c: Int) = (0.2126f * android.graphics.Color.red(c) + 0.7152f * android.graphics.Color.green(c) +
            0.0722f * android.graphics.Color.blue(c)) / 255f
        // Coverage of the visible (safe-zone) area.
        val lo = (size * 0.2f).toInt(); val hi = (size * 0.8f).toInt()
        var opaque = 0; var total = 0
        for (y in lo until hi) for (x in lo until hi) { total++; if ((px[y * size + x] ushr 24) > 128) opaque++ }
        val coverage = opaque.toFloat() / total.coerceAtLeast(1)
        val out = IntArray(size * size)
        val fgColor = colors.foreground and 0x00FFFFFF
        if (!legacy) {
            // Dominant glyph tone = median luminance of opaque pixels.
            val lums = ArrayList<Float>()
            for (c in px) if ((c ushr 24) > 128) lums += lum(c)
            lums.sort()
            val l0 = if (lums.isEmpty()) 0.5f else lums[lums.size / 2]
            for (i in px.indices) {
                val a0 = px[i] ushr 24
                // Drop shadows / translucent plates: only solid parts form the glyph.
                val a = (((a0 / 255f) - 0.35f) / 0.3f).coerceIn(0f, 1f).let { (it * 255).toInt() }
                if (a == 0) continue
                val d = kotlin.math.abs(lum(px[i]) - l0)
                val k = if (d > 0.3f) 0.4f else 1f
                out[i] = ((a * k).toInt().coerceIn(0, 255) shl 24) or fgColor
            }
            val bmp = Bitmap.createBitmap(out, size, size, Bitmap.Config.ARGB_8888)
            // Glyphs in a full adaptive foreground are often small; scale up a bit like mono layers.
            val scale = 1f
            val dst = android.graphics.RectF(size * (1 - scale) / 2, size * (1 - scale) / 2, size * (1 + scale) / 2, size * (1 + scale) / 2)
            canvas.drawBitmap(bmp, null, dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            bmp.recycle()
        } else {
            // Pixel-like: darkness of the whole composite (background + foreground) becomes the glyph.
            val comp = createBitmap(size, size)
            Canvas(comp).apply {
                if (bg != null) drawLayer(this, bg, size, null)
                drawBitmap(Bitmap.createBitmap(px, size, size, Bitmap.Config.ARGB_8888), 0f, 0f, null)
            }
            val cp = IntArray(size * size); comp.getPixels(cp, 0, size, 0, 0, size, size); comp.recycle()
            var mn = 1f; var mx = 0f
            for (c in cp) if ((c ushr 24) > 128) { val l = lum(c); if (l < mn) mn = l; if (l > mx) mx = l }
            val range = (mx - mn).coerceAtLeast(0.15f)
            for (i in cp.indices) {
                val a = cp[i] ushr 24
                if (a == 0) continue
                val dark = 1f - ((lum(cp[i]) - mn) / range).coerceIn(0f, 1f)
                val t = (dark * 1.25f - 0.1f).coerceIn(0f, 1f) // a touch of contrast
                out[i] = ((a * t).toInt() shl 24) or fgColor
            }
            val bmp = Bitmap.createBitmap(out, size, size, Bitmap.Config.ARGB_8888)
            canvas.drawBitmap(bmp, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            bmp.recycle()
        }
    }

    /** True if the background layer is a (near) solid color. */
    private fun isUniform(bg: Drawable?, size: Int): Boolean {
        if (bg == null || bg is android.graphics.drawable.ColorDrawable) return true
        val n = 24
        val b = createBitmap(n, n)
        bg.setBounds(0, 0, n, n); bg.draw(Canvas(b))
        val p = IntArray(n * n); b.getPixels(p, 0, n, 0, 0, n, n); b.recycle()
        var sum = 0.0; var sq = 0.0
        for (c in p) { val l = (android.graphics.Color.red(c) + android.graphics.Color.green(c) + android.graphics.Color.blue(c)) / 765.0; sum += l; sq += l * l }
        val mean = sum / p.size
        return sq / p.size - mean * mean < 0.004 // std dev < ~0.063
    }

    /** Greyscale + tint toward the themed foreground color (keeps shapes recognizable). */
    private fun themedFilter(colors: IconColors): ColorMatrixColorFilter {
        val r = android.graphics.Color.red(colors.foreground) / 255f
        val g = android.graphics.Color.green(colors.foreground) / 255f
        val b = android.graphics.Color.blue(colors.foreground) / 255f
        // luminance -> rgb scaled by tint color, alpha preserved
        val lr = 0.2126f; val lg = 0.7152f; val lb = 0.0722f
        val cm = ColorMatrix(floatArrayOf(
            lr * r, lg * r, lb * r, 0f, 0f,
            lr * g, lg * g, lb * g, 0f, 0f,
            lr * b, lg * b, lb * b, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ))
        // Boost so mid-tones reach the tint color.
        cm.postConcat(ColorMatrix().apply { setScale(1.6f, 1.6f, 1.6f, 1f) })
        return ColorMatrixColorFilter(cm)
    }

    private fun loadCustom(uri: String, size: Int): Bitmap? {
        val src = customIcons.open(uri)?.use { BitmapFactory.decodeStream(it) } ?: return null
        val out = createBitmap(size, size)
        val c = Canvas(out)
        c.clipPath(maskPath(size))
        val scale = maxOf(size.toFloat() / src.width, size.toFloat() / src.height)
        val w = src.width * scale; val h = src.height * scale
        c.drawBitmap(src, null, android.graphics.RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return out
    }
}

/**
 * The app's designer monochrome layer (Android 13+). Older Android versions don't load it, so every
 * app counts as having none there and gets Tessera's generated themed glyph.
 */
internal val AdaptiveIconDrawable.monochromeLayer: Drawable?
    get() = if (Build.VERSION.SDK_INT >= 33) monochrome else null
