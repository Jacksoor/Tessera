package app.tessera.logic.neo

import app.tessera.logic.util.MiniJson
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Parses the `lcbkp` entry: `[1, "name", contents, "dd-MM-yyyy HH:mm:ss"]`. */
object NeoMetaParser {
    fun parse(text: String): NeoBackupMeta? = runCatching {
        val arr = MiniJson.parse(text.trim()) as List<*>
        NeoBackupMeta(
            version = (arr[0] as Number).toInt(),
            name = arr[1] as String,
            contents = (arr[2] as Number).toInt(),
            timestamp = arr[3] as String,
        )
    }.getOrNull()
}

/**
 * Minimal reader for Jetpack DataStore Preferences files (`*.preferences_pb`).
 * Values: Boolean, Float, Int, Long, String, Set<String>, Double, ByteArray.
 */
object DataStorePrefsParser {

    fun parse(bytes: ByteArray): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        val r = ProtoReader(bytes, 0, bytes.size)
        while (!r.eof()) {
            val (field, wire) = r.tag()
            if (field == 1 && wire == 2) {
                val entry = r.sub()
                var key: String? = null
                var value: Any? = null
                while (!entry.eof()) {
                    val (f, w) = entry.tag()
                    when {
                        f == 1 && w == 2 -> key = entry.string()
                        f == 2 && w == 2 -> value = parseValue(entry.sub())
                        else -> entry.skip(w)
                    }
                }
                if (key != null && value != null) out[key] = value
            } else {
                r.skip(wire)
            }
        }
        return out
    }

    private fun parseValue(r: ProtoReader): Any? {
        var v: Any? = null
        while (!r.eof()) {
            val (f, w) = r.tag()
            v = when (f) {
                1 -> r.varint() != 0L
                2 -> Float.fromBits(r.fixed32())
                3 -> r.varint().toInt()
                4 -> r.varint()
                5 -> r.string()
                6 -> {
                    val set = LinkedHashSet<String>()
                    val sub = r.sub()
                    while (!sub.eof()) {
                        val (sf, sw) = sub.tag()
                        if (sf == 1 && sw == 2) set += sub.string() else sub.skip(sw)
                    }
                    set
                }
                7 -> Double.fromBits(r.fixed64())
                8 -> r.bytes()
                else -> { r.skip(w); v }
            }
        }
        return v
    }

    private class ProtoReader(val b: ByteArray, var pos: Int, val end: Int) {
        fun eof() = pos >= end
        fun varint(): Long {
            var shift = 0
            var result = 0L
            while (true) {
                val x = b[pos++].toInt() and 0xff
                result = result or ((x and 0x7f).toLong() shl shift)
                if (x and 0x80 == 0) return result
                shift += 7
            }
        }
        fun tag(): Pair<Int, Int> {
            val t = varint().toInt()
            return (t ushr 3) to (t and 7)
        }
        fun fixed32(): Int {
            var v = 0
            for (k in 0 until 4) v = v or ((b[pos++].toInt() and 0xff) shl (8 * k))
            return v
        }
        fun fixed64(): Long {
            var v = 0L
            for (k in 0 until 8) v = v or ((b[pos++].toLong() and 0xff) shl (8 * k))
            return v
        }
        fun bytes(): ByteArray {
            val len = varint().toInt()
            val out = b.copyOfRange(pos, pos + len)
            pos += len
            return out
        }
        fun string() = String(bytes(), Charsets.UTF_8)
        fun sub(): ProtoReader {
            val len = varint().toInt()
            val r = ProtoReader(b, pos, pos + len)
            pos += len
            return r
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> pos += 8
                2 -> pos += varint().toInt()
                5 -> pos += 4
                else -> throw IllegalStateException("Unsupported wire type $wire")
            }
        }
    }
}

/** Reads an Android SharedPreferences XML file into a map (string, int, long, float, boolean, set). */
object SharedPrefsXmlParser {
    fun parse(bytes: ByteArray): Map<String, Any> = runCatching {
        val f = DocumentBuilderFactory.newInstance()
        f.isExpandEntityReferences = false
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        val doc = f.newDocumentBuilder().parse(ByteArrayInputStream(bytes))
        val out = LinkedHashMap<String, Any>()
        val nodes = doc.documentElement.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i) as? org.w3c.dom.Element ?: continue
            val name = n.getAttribute("name").takeIf { it.isNotEmpty() } ?: continue
            val value = n.getAttribute("value")
            out[name] = when (n.tagName) {
                "string" -> n.textContent
                "int" -> value.toIntOrNull() ?: continue
                "long" -> value.toLongOrNull() ?: continue
                "float" -> value.toFloatOrNull() ?: continue
                "boolean" -> value == "true"
                "set" -> {
                    val kids = n.getElementsByTagName("string")
                    (0 until kids.length).map { kids.item(it).textContent }.toSet()
                }
                else -> continue
            }
        }
        out
    }.getOrDefault(emptyMap())
}

/** Helpers for Launcher3 intent URIs and Neo ComponentKey strings. */
object NeoStrings {

    /** `pkg/cls#user` (user optional; cls may start with '.'). */
    fun parseComponentKey(s: String): NeoComponent? {
        val hash = s.indexOf('#')
        val comp = if (hash >= 0) s.substring(0, hash) else s
        val user = if (hash >= 0) s.substring(hash + 1).toLongOrNull() ?: 0L else 0L
        return parseComponent(comp, user)
    }

    fun parseComponent(flat: String, user: Long): NeoComponent? {
        val slash = flat.indexOf('/')
        if (slash <= 0 || slash == flat.length - 1) return null
        val pkg = flat.substring(0, slash)
        var cls = flat.substring(slash + 1)
        if (cls.startsWith('.')) cls = pkg + cls
        return NeoComponent(pkg, cls, user)
    }

    /** Parses the `#Intent;k=v;...;end` part of an `Intent.toUri(0)` string. */
    fun intentExtras(uri: String): Map<String, String> {
        val start = uri.indexOf("#Intent;")
        if (start < 0) return emptyMap()
        val body = uri.substring(start + 8).substringBeforeLast(";end").removeSuffix("end")
        return body.split(';').filter { '=' in it }.associate {
            val k = it.substringBefore('=')
            k to decode(it.substringAfter('='))
        }
    }

    fun intentComponent(uri: String, user: Long): NeoComponent? =
        intentExtras(uri)["component"]?.let { parseComponent(it, user) }

    private fun decode(s: String): String {
        if ('%' !in s) return s
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val h = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (h != null) { out.write(h); i += 3; continue }
            }
            out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
