package app.tessera.logic.backup

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** A backup as read from or written to a file. [icons]: entry name (icons/...) to image bytes. */
class BackupArchive(
    val manifest: BackupManifest,
    val content: BackupContent,
    val icons: Map<String, ByteArray> = emptyMap(),
)

/** Why a file can't be imported; the app words it for the user. */
sealed class BackupProblem(val message: String) {
    /** Not a zip, or a damaged one. */
    class Corrupt(detail: String) : BackupProblem("The file is damaged or not a zip: $detail")
    /** A zip, but no Tessera backup (no manifest). */
    data object NotABackup : BackupProblem("Not a Tessera backup (no manifest.json)")
    /** Made by a later Tessera with a format this version can't read. */
    class NewerFormat(val found: Int, val supported: Int) :
        BackupProblem("Backup format $found is newer than this Tessera reads ($supported); update Tessera first")
}

class BackupException(val problem: BackupProblem, cause: Throwable? = null) : Exception(problem.message, cause)

/**
 * Writes and reads the backup zip (see BackupModel.kt for its layout and versioning rules).
 * Reading takes only the known entries, with flat, checked names (no zip-slip), and caps every
 * entry's size, so a hostile file can't fill the phone.
 */
object BackupFile {
    /** Format this version writes and the newest it reads. */
    const val FORMAT = 1
    const val APP_ID = "app.tessera.launcher"
    const val MANIFEST = "manifest.json"
    const val CONTENT = "content.json"
    const val ICON_DIR = "icons/"
    /** MIME type of the content (it is a zip). */
    const val MIME = "application/zip"
    /** Type to save it under, so the system keeps the .tessera name instead of appending .zip. */
    const val SAVE_MIME = "application/octet-stream"
    const val EXTENSION = "tessera"

    private const val MAX_JSON = 32L * 1024 * 1024
    private const val MAX_ICON = 8L * 1024 * 1024
    private const val MAX_ICONS = 5000
    /** All entries together (a phone's real backup is far below this). */
    private const val MAX_TOTAL = 96L * 1024 * 1024

    val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        encodeDefaults = true
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    /** Suggested file name, e.g. tessera-backup-2026-12-31.tessera. */
    fun fileName(date: java.time.LocalDate): String = "tessera-backup-$date.$EXTENSION"

    /** Entry name for the [index]th icon image. */
    fun iconEntry(index: Int): String = "${ICON_DIR}icon-$index.png"

    fun write(archive: BackupArchive, out: OutputStream) {
        val zip = ZipOutputStream(out)
        fun put(name: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        put(MANIFEST, json.encodeToString(BackupManifest.serializer(), archive.manifest).toByteArray())
        put(CONTENT, json.encodeToString(BackupContent.serializer(), archive.content).toByteArray())
        archive.icons.toSortedMap().forEach { (name, bytes) ->
            require(isIconEntry(name)) { "bad icon entry name: $name" }
            put(name, bytes)
        }
        zip.finish()
        zip.flush()
    }

    /** Reads a backup; throws [BackupException] for anything that isn't a readable backup of a supported format. */
    fun read(input: InputStream): BackupArchive {
        var manifestBytes: ByteArray? = null
        var contentBytes: ByteArray? = null
        val icons = LinkedHashMap<String, ByteArray>()
        var entries = 0
        var total = 0L
        fun budget(bytes: ByteArray): ByteArray {
            total += bytes.size
            if (total > MAX_TOTAL) throw BackupException(BackupProblem.Corrupt("the file is too large"))
            return bytes
        }
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    entries++
                    val name = e.name
                    when {
                        e.isDirectory -> {}
                        name == MANIFEST -> manifestBytes = budget(readLimited(zip, MAX_JSON))
                        name == CONTENT -> contentBytes = budget(readLimited(zip, MAX_JSON))
                        isIconEntry(name) && icons.size < MAX_ICONS -> icons[name] = budget(readLimited(zip, MAX_ICON))
                    }
                }
            }
        } catch (e: ZipException) {
            throw BackupException(BackupProblem.Corrupt(e.message ?: "zip error"), e)
        } catch (e: java.io.EOFException) {
            throw BackupException(BackupProblem.Corrupt("unexpected end of file"), e)
        }
        if (entries == 0) throw BackupException(BackupProblem.Corrupt("no zip entries"))
        val m = manifestBytes ?: throw BackupException(BackupProblem.NotABackup)
        val manifest = parseManifest(m)
        val c = contentBytes ?: throw BackupException(BackupProblem.Corrupt("$CONTENT is missing"))
        val content = try {
            json.decodeFromString(BackupContent.serializer(), String(c, Charsets.UTF_8))
        } catch (e: SerializationException) {
            throw BackupException(BackupProblem.Corrupt("$CONTENT: ${e.message?.lineSequence()?.firstOrNull()}"), e)
        } catch (e: IllegalArgumentException) {
            throw BackupException(BackupProblem.Corrupt("$CONTENT: ${e.message?.lineSequence()?.firstOrNull()}"), e)
        }
        return BackupArchive(manifest, content, icons)
    }

    /** The format number is checked before the rest, so a newer backup is refused with that reason. */
    private fun parseManifest(bytes: ByteArray): BackupManifest {
        val text = String(bytes, Charsets.UTF_8)
        val obj = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: SerializationException) {
            throw BackupException(BackupProblem.Corrupt("$MANIFEST: ${e.message?.lineSequence()?.firstOrNull()}"), e)
        } ?: throw BackupException(BackupProblem.Corrupt("$MANIFEST is not an object"))
        if (obj["app"]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() } != APP_ID) throw BackupException(BackupProblem.NotABackup)
        val format = obj["format"]?.let { runCatching { it.jsonPrimitive.intOrNull }.getOrNull() }
            ?: throw BackupException(BackupProblem.Corrupt("$MANIFEST has no format"))
        if (format > FORMAT) throw BackupException(BackupProblem.NewerFormat(format, FORMAT))
        if (format < 1) throw BackupException(BackupProblem.Corrupt("format $format"))
        return try {
            json.decodeFromJsonElement(BackupManifest.serializer(), obj)
        } catch (e: SerializationException) {
            throw BackupException(BackupProblem.Corrupt("$MANIFEST: ${e.message?.lineSequence()?.firstOrNull()}"), e)
        } catch (e: IllegalArgumentException) {
            throw BackupException(BackupProblem.Corrupt("$MANIFEST: ${e.message?.lineSequence()?.firstOrNull()}"), e)
        }
    }

    /** icons/<plain file name>: one level, no separators or dot-only names. */
    fun isIconEntry(name: String): Boolean {
        if (!name.startsWith(ICON_DIR)) return false
        val file = name.removePrefix(ICON_DIR)
        return file.isNotEmpty() && file.length <= 120 && file.trim('.').isNotEmpty() &&
            file.all { it.isLetterOrDigit() && it.code < 128 || it in "._-" }
    }

    private fun readLimited(zip: ZipInputStream, max: Long): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val n = zip.read(buf)
            if (n < 0) break
            total += n
            if (total > max) throw BackupException(BackupProblem.Corrupt("an entry is too large"))
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }
}
