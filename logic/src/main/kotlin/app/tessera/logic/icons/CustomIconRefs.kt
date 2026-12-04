package app.tessera.logic.icons

/**
 * Where a custom app icon's image lives (AppOverrideEntity.customIconUri).
 *
 * Since 0.1.59 a picked image is copied into the app's own storage at pick time and referenced as
 * `local:<file name>` (a file in filesDir/custom_icons). Older overrides hold the picked
 * `content://` (or `file://`) URI, which stops working when the read grant is lost or the source
 * is moved; [planMigration] copies those while they are still readable.
 */
object CustomIconRefs {
    const val LOCAL_PREFIX = "local:"
    /** Longest edge of a stored icon image in px (icons render at up to ~250 px). */
    const val MAX_EDGE = 512

    sealed interface Ref
    /** A file in the app's custom_icons folder. */
    data class Local(val fileName: String) : Ref
    /** A URI owned by another app (content://, file://, ...): may become unreadable. */
    data class External(val uri: String) : Ref

    fun parse(ref: String?): Ref? {
        if (ref.isNullOrBlank()) return null
        if (ref.startsWith(LOCAL_PREFIX)) {
            val name = ref.removePrefix(LOCAL_PREFIX)
            return if (isSafeFileName(name)) Local(name) else null
        }
        return External(ref)
    }

    fun local(fileName: String): String {
        require(isSafeFileName(fileName)) { "unsafe file name: $fileName" }
        return LOCAL_PREFIX + fileName
    }

    /** A plain file name inside the icons folder: no separators, no dot-only names. */
    fun isSafeFileName(name: String): Boolean =
        name.isNotEmpty() && name.length <= 120 && name.all { it.isLetterOrDigit() && it.code < 128 || it in "._-" } &&
            name.trim('.').isNotEmpty()

    /**
     * File name for a new icon of [componentKey]/[userSerial]. [stamp] makes each pick unique, so a
     * new image never shows a cached render of the previous one.
     */
    fun fileNameFor(componentKey: String, userSerial: Long, stamp: Long): String {
        val pkg = componentKey.substringBefore('/').filter { it.isLetterOrDigit() && it.code < 128 || it == '.' }.take(60)
        val hash = Integer.toHexString(componentKey.hashCode())
        return "${pkg.ifEmpty { "app" }}-$hash-u$userSerial-$stamp.png"
    }

    /** Power-of-two decode sample size so the decoded image's longer edge is still >= [maxEdge]. */
    fun sampleSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE): Int {
        var s = 1
        val edge = maxOf(width, height)
        while (edge / (s * 2) >= maxEdge) s *= 2
        return s
    }

    /** Target size: scaled down so the longer edge is at most [maxEdge], never up. */
    fun scaledSize(width: Int, height: Int, maxEdge: Int = MAX_EDGE): Pair<Int, Int> {
        val edge = maxOf(width, height)
        if (edge <= maxEdge || edge <= 0) return width to height
        val f = maxEdge.toDouble() / edge
        return maxOf(1, Math.round(width * f).toInt()) to maxOf(1, Math.round(height * f).toInt())
    }

    /** One override's custom icon, keyed by its app ("componentKey#userSerial"). */
    data class Entry(val key: String, val ref: String)

    data class Plan(
        /** External URIs to copy into app storage now. */
        val toCopy: List<Entry>,
        /** Local refs whose file is gone (unreadable; keep the setting, hint the user). */
        val missingLocal: List<Entry>,
        /** Files in the icons folder no override references (e.g. a pick that was cancelled). */
        val orphanFiles: List<String>,
    )

    fun planMigration(entries: List<Entry>, existingFiles: Set<String>): Plan {
        val toCopy = mutableListOf<Entry>()
        val missing = mutableListOf<Entry>()
        val referenced = mutableSetOf<String>()
        for (e in entries) when (val r = parse(e.ref)) {
            is Local -> { referenced += r.fileName; if (r.fileName !in existingFiles) missing += e }
            is External -> toCopy += e
            null -> {}
        }
        return Plan(toCopy, missing, existingFiles.filter { it !in referenced && !it.endsWith(".tmp") }.sorted())
    }

    /** What happened to one entry of [Plan.toCopy]. */
    sealed interface CopyResult
    data class Copied(val fileName: String) : CopyResult
    /** The source could not be read; [rescuedFileName] is set when an earlier render was saved instead. */
    data class Unreadable(val rescuedFileName: String? = null) : CopyResult

    /**
     * New ref per key after copying (only keys that change), plus the keys that stay unreadable.
     * An unreadable source keeps its old ref: the user's setting is never dropped.
     */
    fun applyResults(results: Map<Entry, CopyResult>): Pair<Map<String, String>, Set<String>> {
        val updates = mutableMapOf<String, String>()
        val unreadable = mutableSetOf<String>()
        for ((e, r) in results) when (r) {
            is Copied -> updates[e.key] = local(r.fileName)
            is Unreadable -> if (r.rescuedFileName != null) updates[e.key] = local(r.rescuedFileName) else unreadable += e.key
        }
        return updates to unreadable
    }
}
