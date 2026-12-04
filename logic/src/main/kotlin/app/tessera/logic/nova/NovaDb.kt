package app.tessera.logic.nova

/**
 * Minimal SQL access so the table/column handling can live here (and be unit-tested with JDBC),
 * while the app runs it on Android's SQLite. Rows are maps keyed by **lower-case** column name;
 * values are Long, Double, String, ByteArray or null.
 */
fun interface SqlSource {
    fun query(sql: String): List<Map<String, Any?>>
}

/**
 * Reads Nova's launcher DB (`nova.db`) defensively: every table and column is optional except
 * `favorites`; names are matched case-insensitively. See docs/nova-import.md.
 */
object NovaDbParser {

    fun read(db: SqlSource, prefs: Map<String, Any> = emptyMap()): NovaBackup {
        val tables = db.query("SELECT name FROM sqlite_master WHERE type='table'")
            .mapNotNull { it["name"] as? String }.toSet()
        fun table(name: String) = tables.firstOrNull { it.equals(name, ignoreCase = true) }

        /** Only the columns we read (never the icon BLOBs), whichever of them the table has. */
        fun select(t: String, vararg wanted: String): List<Map<String, Any?>> {
            val have = db.query("PRAGMA table_info(\"$t\")").mapNotNull { it["name"] as? String }
            val cols = have.filter { it.lowercase() in wanted }
            if (cols.isEmpty()) return emptyList()
            return db.query("SELECT ${cols.joinToString(",") { "\"$it\"" }} FROM \"$t\"")
        }

        val fav = table("favorites") ?: throw IllegalArgumentException("Nova backup DB has no favorites table")
        val favorites = select(
            fav, "_id", "title", "intent", "container", "screen", "cellx", "celly", "spanx", "spany", "itemtype",
            "appwidgetprovider", "profileid", "rank", "hotseatrank", "novaflags",
        ).mapNotNull(::favorite)

        val screenOrder = table("workspaceScreens")?.let { t ->
            val rows = select(t, "_id", "screenrank", "rank")
            val rankKey = rows.firstOrNull()?.keys?.firstOrNull { it == "screenrank" } ?: rows.firstOrNull()?.keys?.firstOrNull { "rank" in it }
            rows.mapNotNull { r -> r.long("_id")?.let { id -> id to (rankKey?.let { r.long(it) } ?: id) } }
                .sortedWith(compareBy({ it.second }, { it.first })).map { it.first }
        }

        val groups = table("drawer_groups")?.let { t ->
            select(t, "_id", "title", "grouptype", "taborder", "hideapps").mapNotNull { r ->
                val id = r.long("_id") ?: return@mapNotNull null
                NovaDrawerGroup(
                    id = id,
                    title = r.str("title"),
                    groupType = r.str("grouptype"),
                    tabOrder = r.long("taborder")?.toInt() ?: Int.MAX_VALUE,
                    hideApps = r.long("hideapps") == 1L,
                )
            }
        }.orEmpty()

        val appGroups = table("appgroups")?.let { t ->
            select(t, "groupid", "component").mapNotNull { r ->
                val g = r.long("groupid") ?: return@mapNotNull null
                val c = r.str("component") ?: return@mapNotNull null
                NovaAppGroupRow(g, c)
            }
        }.orEmpty()

        val allApps = table("allapps")?.let { t ->
            select(t, "componentname", "profileid", "title", "hidden").mapNotNull { r ->
                val c = r.str("componentname") ?: return@mapNotNull null
                NovaAllAppsRow(
                    component = c,
                    profileId = (r.long("profileid") ?: 0L).coerceAtLeast(0),
                    title = r.str("title"),
                    hidden = r.long("hidden")?.let { it != 0L },
                )
            }
        }.orEmpty()

        return NovaBackup(favorites, screenOrder, groups, appGroups, allApps, prefs, tables)
    }

    private fun favorite(r: Map<String, Any?>): NovaFavoriteRow? {
        val id = r.long("_id") ?: return null
        val type = r.long("itemtype")?.toInt() ?: return null
        val container = r.long("container") ?: return null // Nova's empty sentinel row has none
        return NovaFavoriteRow(
            id = id,
            title = r.str("title"),
            intent = r.str("intent"),
            container = container,
            screen = r.long("screen") ?: 0L,
            cellX = r.num("cellx")?.let { Math.floor(it).toInt() } ?: 0,
            cellY = r.num("celly")?.let { Math.floor(it).toInt() } ?: 0,
            // Nova may store half-cell spans with sub-grid positioning: round up, at least one cell
            spanX = r.num("spanx")?.let { Math.ceil(it).toInt() }?.coerceAtLeast(1) ?: 1,
            spanY = r.num("spany")?.let { Math.ceil(it).toInt() }?.coerceAtLeast(1) ?: 1,
            itemType = type,
            appWidgetProvider = r.str("appwidgetprovider"),
            // Nova writes -1 for the main user, the Android user id otherwise
            profileId = (r.long("profileid") ?: 0L).coerceAtLeast(0),
            rank = (r.long("rank") ?: r.long("hotseatrank"))?.toInt() ?: -1,
            novaFlags = r.long("novaflags")?.toInt() ?: 0,
            halfCell = listOf("cellx", "celly", "spanx", "spany").any { k -> r.num(k)?.let { it != Math.floor(it) } == true },
        )
    }

    private fun Map<String, Any?>.num(k: String): Double? = when (val v = this[k]) {
        is Number -> v.toDouble()
        is String -> v.toDoubleOrNull()
        else -> null
    }

    private fun Map<String, Any?>.long(k: String): Long? = when (val v = this[k]) {
        is Long -> v
        is Int -> v.toLong()
        is Number -> v.toLong()
        is String -> v.toLongOrNull()
        else -> null
    }

    private fun Map<String, Any?>.str(k: String): String? = when (val v = this[k]) {
        is String -> v
        is Number -> v.toString()
        else -> null
    }
}
