package app.tessera.logic.nova

import app.tessera.logic.neo.SharedPrefsXmlParser
import java.io.InputStream
import java.util.zip.ZipInputStream

/** Entries of a `.novabackup` zip we use. The DB stays bytes; the app writes it to a fixed cache name. */
class NovaZipContents(
    /** Zip entry name of the launcher DB that was picked, null if none. */
    val dbEntry: String?,
    val db: ByteArray?,
    /** `<db>-wal` sidecar, if the backup has one (replayed by SQLite when opened next to the DB). */
    val dbWal: ByteArray?,
    val prefsEntry: String?,
    val prefs: Map<String, Any>,
    val entryNames: List<String>,
)

/**
 * Reads a Nova Launcher backup (`.novabackup`, a plain zip). Known names first
 * (`nova.db`, `backup.db`, `databases/nova.db`, `launcher.db`; `nova.xml`,
 * `com.teslacoilsw.launcher_preferences.xml`, also under `shared_prefs/`), else the first `*.db` /
 * `*.xml`. Entry names are only compared, never used as paths (no zip-slip).
 */
object NovaZip {
    private const val MAX_ENTRY = 64L * 1024 * 1024
    private val DB_NAMES = listOf("nova.db", "backup.db", "databases/nova.db", "launcher.db", "databases/launcher.db")
    private val PREFS_NAMES = listOf(
        "nova.xml", "com.teslacoilsw.launcher_preferences.xml", "shared_prefs/com.teslacoilsw.launcher_preferences.xml",
    )

    fun read(input: InputStream): NovaZipContents {
        val entries = LinkedHashMap<String, ByteArray>()
        val names = ArrayList<String>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                names += e.name
                if (e.isDirectory) continue
                val lower = e.name.lowercase()
                if (lower.endsWith(".db") || lower.endsWith(".db-wal") || lower.endsWith(".xml")) entries[e.name] = readLimited(zip)
            }
        }
        if (names.isEmpty()) throw IllegalArgumentException("Not a zip file or empty")

        fun pick(known: List<String>, suffix: String): String? =
            known.firstNotNullOfOrNull { k -> entries.keys.firstOrNull { it.equals(k, ignoreCase = true) } }
                ?: entries.keys.firstOrNull { it.lowercase().endsWith(suffix) }

        val dbEntry = pick(DB_NAMES, ".db")
        val prefsEntry = pick(PREFS_NAMES, ".xml")
        return NovaZipContents(
            dbEntry = dbEntry,
            db = dbEntry?.let { entries[it] },
            dbWal = dbEntry?.let { entries["$it-wal"] },
            prefsEntry = prefsEntry,
            prefs = prefsEntry?.let { SharedPrefsXmlParser.parse(entries.getValue(it)) }.orEmpty(),
            entryNames = names,
        )
    }

    private fun readLimited(zip: ZipInputStream): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_ENTRY) throw IllegalArgumentException("Zip entry too large")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
