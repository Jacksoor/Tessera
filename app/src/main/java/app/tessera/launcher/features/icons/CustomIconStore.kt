package app.tessera.launcher.features.icons

import app.tessera.launcher.R
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import android.widget.Toast
import androidx.core.graphics.scale
import app.tessera.launcher.data.apps.AppKey
import app.tessera.launcher.data.db.TesseraDatabase
import app.tessera.logic.icons.CustomIconRefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream

/**
 * Custom app icons in the app's own storage (filesDir/custom_icons).
 *
 * A picked image is copied (downscaled) at pick time, so it no longer depends on another app's
 * read grant or on the source file staying where it was. Overrides from before 0.1.59 still hold
 * the picked content:// URI; [migrate] copies them at start while they are readable. An override
 * whose image can't be read keeps its setting: the app shows its normal icon, Settings marks it,
 * and the user gets a one-time hint.
 */
class CustomIconStore(private val context: Context) {
    val dir: File by lazy { File(context.filesDir, "custom_icons").apply { mkdirs() } }
    private val prefs by lazy { context.getSharedPreferences("custom_icons", Context.MODE_PRIVATE) }

    private val _unreadable = MutableStateFlow<Set<String>>(emptySet())
    /** App keys ("componentKey#userSerial") whose custom icon image can't be read. */
    val unreadable: StateFlow<Set<String>> = _unreadable.asStateFlow()

    /** Opens the image behind [ref]; null when it is missing or unreadable (never throws). */
    fun open(ref: String): InputStream? = when (val r = CustomIconRefs.parse(ref)) {
        is CustomIconRefs.Local -> File(dir, r.fileName).takeIf { it.isFile }?.inputStream()
        is CustomIconRefs.External -> runCatching { context.contentResolver.openInputStream(Uri.parse(r.uri)) }
            .onFailure { Log.w(TAG, "custom icon unreadable: ${it.javaClass.simpleName}") }.getOrNull()
        null -> null
    }

    /** Called by the icon loader when [key]'s image could not be decoded. */
    fun reportUnreadable(key: AppKey) {
        if (key.toString() in _unreadable.value) return
        _unreadable.update { it + key.toString() }
        maybeHint()
    }

    /**
     * Copies the image at [source] (a picked content:// URI, readable now) into app storage for [key].
     * Returns the new ref ("local:..."), or null when it can't be read or decoded. Blocking.
     */
    fun importImage(source: String, key: AppKey): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // A bounds-only decode returns null by design; the stream itself tells readability.
        (open(source) ?: return null).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = CustomIconRefs.sampleSize(bounds.outWidth, bounds.outHeight) }
        val decoded = open(source)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
        val (w, h) = CustomIconRefs.scaledSize(decoded.width, decoded.height)
        save(if (w != decoded.width || h != decoded.height) decoded.scale(w, h) else decoded, key)
    }.onFailure { Log.w(TAG, "custom icon import failed", it) }.getOrNull()

    /**
     * Stores image [bytes] (from a restored backup) for [key], downscaled like a picked image.
     * Returns the new ref, or null when they aren't a readable image. Blocking.
     */
    fun importBytes(bytes: ByteArray, key: AppKey): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val opts = BitmapFactory.Options().apply { inSampleSize = CustomIconRefs.sampleSize(bounds.outWidth, bounds.outHeight) }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val (w, h) = CustomIconRefs.scaledSize(decoded.width, decoded.height)
        save(if (w != decoded.width || h != decoded.height) decoded.scale(w, h) else decoded, key)
    }.onFailure { Log.w(TAG, "restored icon unreadable (${it.javaClass.simpleName})") }.getOrNull()

    /** Writes [bmp] as a new icon file for [key] and returns its ref. */
    fun save(bmp: Bitmap, key: AppKey): String {
        val name = CustomIconRefs.fileNameFor(key.componentKey, key.userSerial, System.currentTimeMillis())
        val f = File(dir, name); val tmp = File(dir, "$name.tmp")
        tmp.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        check(tmp.renameTo(f)) { "rename failed" }
        return CustomIconRefs.local(name)
    }

    /**
     * Start-up pass: copies old external refs into app storage, rescues unreadable ones from the
     * icon render cache when possible, marks the rest unreadable (keeping the setting) and removes
     * image files no override references any more.
     */
    suspend fun migrate(db: TesseraDatabase, rescue: (AppKey, String) -> Bitmap?) = withContext(Dispatchers.IO) {
        val overrides = db.overrides().observeAll().first()
        val entries = overrides.mapNotNull { o -> o.customIconUri?.let { CustomIconRefs.Entry(AppKey(o.componentKey, o.userSerial).toString(), it) } }
        val plan = CustomIconRefs.planMigration(entries, dir.list()?.toSet().orEmpty())
        val results = plan.toCopy.associateWith { e ->
            val key = AppKey.parse(e.key)!!
            importImage(e.ref, key)?.let { CustomIconRefs.Copied(it.removePrefix(CustomIconRefs.LOCAL_PREFIX)) }
                ?: CustomIconRefs.Unreadable(rescue(key, e.ref)?.let { save(it, key).removePrefix(CustomIconRefs.LOCAL_PREFIX) })
        }
        val (updates, unreadable) = CustomIconRefs.applyResults(results)
        for ((k, ref) in updates) {
            val key = AppKey.parse(k)!!
            val cur = db.overrides().get(key.componentKey, key.userSerial) ?: continue
            // Only if the user didn't change it meanwhile.
            if (cur.customIconUri == entries.first { it.key == k }.ref) db.overrides().upsert(cur.copy(customIconUri = ref))
        }
        plan.orphanFiles.forEach { File(dir, it).delete() }
        dir.listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() }
        if (plan.toCopy.isNotEmpty() || plan.missingLocal.isNotEmpty())
            Log.i(TAG, "migrated ${updates.size} of ${plan.toCopy.size} custom icons; unreadable ${unreadable.size + plan.missingLocal.size}")
        val all = unreadable + plan.missingLocal.map { it.key }
        if (all.isNotEmpty()) { _unreadable.update { it + all }; maybeHint() }
    }

    /** Forgets every unreadable mark (a backup import replaced all custom icons). */
    fun resetUnreadable() = _unreadable.update { emptySet() }

    /** Clears [key] from the unreadable set (after the user picked a new image or reset it). */
    fun clearUnreadable(key: AppKey) = _unreadable.update { it - key.toString() }

    /** One toast per set of newly unreadable icons; never repeats for the same apps. */
    private fun maybeHint() {
        val hinted = prefs.getStringSet(KEY_HINTED, emptySet()).orEmpty()
        val fresh = _unreadable.value - hinted
        if (fresh.isEmpty()) return
        prefs.edit().putStringSet(KEY_HINTED, hinted + fresh).apply()
        val n = _unreadable.value.size
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            Toast.makeText(context,
                if (n == 1) context.getString(R.string.custom_icons_gone_one)
                else context.resources.getQuantityString(R.plurals.custom_icons_gone, n, n),
                Toast.LENGTH_LONG).show()
        }
    }

    companion object {
        private const val TAG = "TesseraIcons"
        private const val KEY_HINTED = "hinted"
    }
}
