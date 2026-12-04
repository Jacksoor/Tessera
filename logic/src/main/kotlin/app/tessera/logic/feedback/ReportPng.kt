package app.tessera.logic.feedback

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/**
 * The composite feedback PNG carries the complete report losslessly, so it survives being copied
 * byte for byte (e.g. through a messenger that keeps the original file):
 * - `zTXt` chunks with keywords `tessera:report.md`, `tessera:logcat.txt` and (crash reports)
 *   `tessera:crash.txt` (zlib-compressed UTF-8 text; PNG says Latin-1 for zTXt, readers here decode UTF-8);
 * - a `tEXt` chunk `tessera:screenshot-rect` = `x,y,w,h`: where the screenshot is drawn in the image,
 *   unscaled, so screenshot.png is cropped from the image itself, pixel for pixel ([ReportPngCrop]).
 * Reports sent before that carry the original screenshot in a private chunk of type [BLOB_TYPE]
 * (`tsRf`: `tessera:screenshot.png` + NUL + PNG bytes); [extract] still reads it.
 * All are inserted before IEND with valid CRCs, so the file is still an ordinary PNG.
 * The whole file stays under [MAX_BYTES]; if needed logcat is cut from its oldest end.
 * Extract with [extract] / [ReportPngCrop.extractAll], [ReportPngCrop.main] or `tools/extract_report.py`.
 */
object ReportPng {
    const val REPORT = "tessera:report.md"
    const val LOGCAT = "tessera:logcat.txt"
    const val CRASH = "tessera:crash.txt"
    const val SCREENSHOT = "tessera:screenshot.png"
    const val SCREENSHOT_RECT = "tessera:screenshot-rect"
    const val BLOB_TYPE = "tsRf"
    const val MAX_BYTES = 20L * 1024 * 1024
    private val SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

    data class Chunk(val type: String, val data: ByteArray)

    /** Pixel rectangle of the screenshot inside the composite image. */
    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        override fun toString() = "$x,$y,$w,$h"

        companion object {
            fun parse(s: String): Rect? = s.split(',').mapNotNull { it.trim().toIntOrNull() }
                .takeIf { it.size == 4 && it[2] > 0 && it[3] > 0 && it[0] >= 0 && it[1] >= 0 }?.let { Rect(it[0], it[1], it[2], it[3]) }
        }
    }

    /**
     * Returns [png] with the report embedded. [screenshotRect] says where the screenshot is drawn
     * (unscaled) in [png]. [logcat] is cut from its oldest end to fit [maxBytes].
     */
    fun embed(
        png: ByteArray, reportMd: String, logcat: String?, screenshotRect: Rect?,
        maxBytes: Long = MAX_BYTES, crash: String? = null,
    ): ByteArray {
        val chunks = parse(png)
        require(chunks.lastOrNull()?.type == "IEND") { "not a complete PNG" }
        fun build(log: String?): ByteArray {
            val extra = buildList {
                add(Chunk("zTXt", ztxt(REPORT, reportMd)))
                if (crash != null) add(Chunk("zTXt", ztxt(CRASH, crash)))
                if (log != null) add(Chunk("zTXt", ztxt(LOGCAT, log)))
                if (screenshotRect != null) add(Chunk("tEXt", SCREENSHOT_RECT.toByteArray(Charsets.ISO_8859_1) + 0 + screenshotRect.toString().toByteArray(Charsets.ISO_8859_1)))
            }
            return write(chunks.dropLast(1) + extra + chunks.last())
        }
        var log = logcat
        var out = build(log)
        while (out.size > maxBytes && !log.isNullOrEmpty()) {
            // drop the oldest half of what is left (line boundaries), keep a marker
            val lines = log.lines()
            log = if (lines.size <= 2) null else "[… older log lines cut to keep the image under ${maxBytes / (1024 * 1024)} MiB …]\n" +
                lines.drop(lines.size / 2).joinToString("\n")
            out = build(log)
        }
        return out
    }

    /**
     * Embedded entries by name (`report.md`, `logcat.txt`, `crash.txt`, and `screenshot.png` from an
     * old `tsRf` chunk); verifies CRCs. A new-style screenshot is cropped by [ReportPngCrop].
     */
    fun extract(png: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        for (c in parse(png)) {
            when (c.type) {
                "zTXt" -> {
                    val nul = c.data.indexOf(0)
                    val key = String(c.data, 0, nul, Charsets.ISO_8859_1)
                    if (key.startsWith("tessera:")) out[key.removePrefix("tessera:")] = inflate(c.data.copyOfRange(nul + 2, c.data.size))
                }
                BLOB_TYPE -> {
                    val nul = c.data.indexOf(0)
                    val key = String(c.data, 0, nul, Charsets.ISO_8859_1)
                    if (key.startsWith("tessera:")) out[key.removePrefix("tessera:")] = c.data.copyOfRange(nul + 1, c.data.size)
                }
            }
        }
        return out
    }

    /** The `tessera:screenshot-rect` of a composite, or null. */
    fun screenshotRect(png: ByteArray): Rect? = parse(png).firstNotNullOfOrNull { c ->
        if (c.type != "tEXt") return@firstNotNullOfOrNull null
        val nul = c.data.indexOf(0)
        if (String(c.data, 0, nul, Charsets.ISO_8859_1) != SCREENSHOT_RECT) null
        else Rect.parse(String(c.data, nul + 1, c.data.size - nul - 1, Charsets.ISO_8859_1))
    }

    fun parse(png: ByteArray): List<Chunk> {
        require(png.size >= 8 && png.copyOfRange(0, 8).contentEquals(SIGNATURE)) { "not a PNG" }
        val buf = ByteBuffer.wrap(png)
        buf.position(8)
        val chunks = ArrayList<Chunk>()
        while (buf.remaining() >= 12) {
            val len = buf.int
            require(len >= 0 && len <= buf.remaining() - 8) { "bad chunk length" }
            val typeBytes = ByteArray(4).also { buf.get(it) }
            val data = ByteArray(len).also { buf.get(it) }
            val crc = buf.int.toLong() and 0xffffffffL
            val calc = CRC32().apply { update(typeBytes); update(data) }.value
            require(crc == calc) { "CRC mismatch in ${String(typeBytes, Charsets.ISO_8859_1)}" }
            chunks += Chunk(String(typeBytes, Charsets.ISO_8859_1), data)
            if (chunks.last().type == "IEND") break
        }
        return chunks
    }

    fun write(chunks: List<Chunk>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(SIGNATURE)
        for (c in chunks) {
            val type = c.type.toByteArray(Charsets.ISO_8859_1)
            out.write(ByteBuffer.allocate(4).putInt(c.data.size).array())
            out.write(type)
            out.write(c.data)
            val crc = CRC32().apply { update(type); update(c.data) }.value
            out.write(ByteBuffer.allocate(4).putInt(crc.toInt()).array())
        }
        return out.toByteArray()
    }

    private fun ztxt(keyword: String, text: String): ByteArray {
        require(keyword.length in 1..79)
        return keyword.toByteArray(Charsets.ISO_8859_1) + 0 + 0 + deflate(text.toByteArray(Charsets.UTF_8))
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(Deflater.BEST_COMPRESSION)
        d.setInput(b); d.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    private fun inflate(b: ByteArray): ByteArray {
        val i = Inflater()
        i.setInput(b)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (!i.finished()) {
            val n = i.inflate(buf)
            if (n == 0 && (i.needsInput() || i.needsDictionary())) break
            out.write(buf, 0, n)
        }
        i.end()
        return out.toByteArray()
    }

    private fun ByteArray.indexOf(b: Byte): Int = indices.first { this[it] == b }
}
