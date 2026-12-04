package app.tessera.launcher.features.importer

import app.tessera.launcher.R
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import app.tessera.launcher.graph
import app.tessera.logic.nova.NovaDbParser
import app.tessera.logic.nova.NovaImportMapper
import app.tessera.logic.neo.NeoImportMapper
import app.tessera.logic.nova.NovaZip
import app.tessera.logic.nova.SqlSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Reads a Nova Launcher backup (`.novabackup`) into the same preview the NeoLauncher import uses
 * (see docs/nova-import.md); writing is shared ([NeoImporter.apply]).
 * Parsing and mapping live in :logic ([NovaZip], [NovaDbParser], [NovaImportMapper]); here: the
 * SAF stream, Android SQLite and resolving components against installed apps.
 */
class NovaImporter(private val context: Context) {

    private val neo = NeoImporter(context)

    suspend fun read(uri: Uri): NeoImportPreview = withContext(Dispatchers.IO) {
        val zip = context.contentResolver.openInputStream(uri)?.use { NovaZip.read(it) }
            ?: throw IllegalArgumentException(context.getString(R.string.import_error_open))
        val dbBytes = zip.db ?: throw IllegalArgumentException(context.getString(R.string.import_error_not_nova))
        // fixed file names in our own cache dir: entry names never become paths
        val dir = File(context.cacheDir, "nova-import").apply { deleteRecursively(); mkdirs() }
        val dbFile = File(dir, "nova.db").apply { writeBytes(dbBytes) }
        zip.dbWal?.let { File(dir, "nova.db-wal").writeBytes(it) }

        // read-write so SQLite can replay a -wal sidecar; it's our private copy
        val db = SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE)
        val backup = try {
            NovaDbParser.read(sqlSource(db), zip.prefs)
        } finally {
            db.close()
            dir.deleteRecursively() // everything needed is in memory now; don't keep a copy of the backup
        }
        val mapped = NeoImportMapper.nameUntitled(NovaImportMapper.map(backup)) { untitledName(context, it) }

        // Nova's drawer table caches every app's title: keep only labels that differ from the app's own
        val labels = mapped.customLabels.filter { (c, label) ->
            val installed = neo.resolve(c)?.let { context.graph.apps.find(it)?.label }
            installed != null && installed != label
        }
        val layout = mapped.copy(customLabels = labels)

        val missing = NeoImporter.components(layout).filter { neo.resolve(it) == null }.map { it.flattened }.distinct().sorted()
        val conflicts = layout.tabConflicts.map { c ->
            val label = neo.resolve(c.component)?.let { context.graph.apps.find(it)?.label } ?: c.component.packageName
            ConflictRow(label, c.keptIn, c.removedFrom)
        }
        NeoImportPreview(
            meta = null,
            databaseName = zip.dbEntry,
            layout = layout,
            missingApps = missing,
            hasPrefs = zip.prefs.isNotEmpty(),
            tabConflicts = conflicts,
            source = SOURCE,
        )
    }

    suspend fun apply(preview: NeoImportPreview, options: NeoImportOptions): NeoImportResult = neo.apply(preview, options)

    private fun sqlSource(db: SQLiteDatabase) = SqlSource { sql ->
        db.rawQuery(sql, null).use { c ->
            val out = ArrayList<Map<String, Any?>>()
            while (c.moveToNext()) {
                out += (0 until c.columnCount).associate { i ->
                    c.getColumnName(i).lowercase() to when (c.getType(i)) {
                        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
                        Cursor.FIELD_TYPE_STRING -> c.getString(i)
                        Cursor.FIELD_TYPE_BLOB -> null // icons: not needed
                        else -> null
                    }
                }
            }
            out
        }
    }

    companion object {
        const val SOURCE = "Nova Launcher"
    }
}
