package app.tessera.logic.nova

import java.io.File
import java.sql.DriverManager

/** Test-side [SqlSource] over sqlite-jdbc (the app uses Android's SQLite instead). */
object JdbcSql {
    fun <T> withDb(bytes: ByteArray, block: (SqlSource) -> T): T {
        val tmp = File.createTempFile("nova-test", ".db").apply { deleteOnExit(); writeBytes(bytes) }
        DriverManager.getConnection("jdbc:sqlite:${tmp.path}").use { c ->
            val source = SqlSource { sql ->
                c.createStatement().use { st ->
                    st.executeQuery(sql).use { rs ->
                        val md = rs.metaData
                        val out = ArrayList<Map<String, Any?>>()
                        while (rs.next()) {
                            out += (1..md.columnCount).associate { i ->
                                md.getColumnName(i).lowercase() to when (val v = rs.getObject(i)) {
                                    is Int -> v.toLong()
                                    is Float -> v.toDouble()
                                    else -> v
                                }
                            }
                        }
                        out
                    }
                }
            }
            return block(source)
        }
    }
}
