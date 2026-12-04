package app.tessera.logic.neo

import java.io.InputStream
import java.util.zip.ZipInputStream

/** Raw entries of a Neo backup zip we care about. DB files are kept as bytes for the app to open with SQLite. */
class NeoZipContents(
    val meta: NeoBackupMeta?,
    val prefs: Map<String, Any>,
    val legacyPrefs: Map<String, Any>,
    /** Workspace DBs (`launcher*.db`) and their `-wal`/`-shm` sidecars, by entry name. */
    val databases: Map<String, ByteArray>,
    val entryNames: List<String>,
) {
    val workspaceDbNames: List<String> get() = databases.keys.filter { it.endsWith(".db") }
}

object NeoZip {
    const val META = "lcbkp"
    const val PREFS_PB = "neo_launcher.preferences_pb"
    const val PREFS_XML = "com.android.launcher3.prefs.xml"
    private const val MAX_ENTRY = 64L * 1024 * 1024

    private val dbName = Regex("""launcher(_[\w]+)?\.db(-wal|-shm)?""")

    /** Reads the zip. Only known flat names are read (no paths → no zip-slip). Throws on non-zip input. */
    fun read(input: InputStream): NeoZipContents {
        var meta: NeoBackupMeta? = null
        var prefs: Map<String, Any> = emptyMap()
        var legacy: Map<String, Any> = emptyMap()
        val dbs = LinkedHashMap<String, ByteArray>()
        val names = ArrayList<String>()
        ZipInputStream(input).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val name = e.name
                names += name
                if (e.isDirectory || '/' in name || '\\' in name) continue
                when {
                    name == META -> meta = NeoMetaParser.parse(String(readLimited(zip), Charsets.UTF_8))
                    name == PREFS_PB -> prefs = runCatching { DataStorePrefsParser.parse(readLimited(zip)) }.getOrDefault(emptyMap())
                    name == PREFS_XML -> legacy = SharedPrefsXmlParser.parse(readLimited(zip))
                    dbName.matches(name) -> dbs[name] = readLimited(zip)
                }
            }
        }
        if (names.isEmpty()) throw IllegalArgumentException("Not a zip file or empty")
        return NeoZipContents(meta, prefs, legacy, dbs, names)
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
