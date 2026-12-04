package app.tessera.logic.feedback

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.random.Random

class ReportPngTest {

    private fun png(w: Int, h: Int, seed: Int): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val r = Random(seed)
        for (x in 0 until w) for (y in 0 until h) img.setRGB(x, y, r.nextInt())
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun img(w: Int, h: Int, seed: Int): BufferedImage {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val r = Random(seed)
        for (x in 0 until w) for (y in 0 until h) img.setRGB(x, y, r.nextInt())
        return img
    }

    private fun bytes(img: BufferedImage) = ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()

    @Test
    fun roundTripTextsByteExactScreenshotPixelExact() {
        // composite: a screenshot drawn unscaled at (12, 8) on a larger page
        val shot = img(200, 300, 2)
        val page = img(224, 400, 1)
        page.graphics.drawImage(shot, 12, 8, null)
        val report = "# Tessera feedback report\n\nÜmlaute & emoji ✓\n"
        val log = (1..2000).joinToString("\n") { "11-24 21:00:00.000  1234  1234 I Tag: line $it" }
        val crash = "Tessera crash\nTime: x\n\njava.lang.Error: ✗"
        val out = ReportPng.embed(bytes(page), report, log, ReportPng.Rect(12, 8, 200, 300), crash = crash)

        val decoded = ImageIO.read(ByteArrayInputStream(out))
        assertNotNull("still decodes as a PNG", decoded)
        assertEquals(224, decoded.width)
        assertEquals("IEND", ReportPng.parse(out).last().type)
        assertTrue("no screenshot copy any more", ReportPng.parse(out).none { it.type == ReportPng.BLOB_TYPE })
        assertEquals(ReportPng.Rect(12, 8, 200, 300), ReportPng.screenshotRect(out))

        val ex = ReportPngCrop.extractAll(out)
        assertArrayEquals(report.toByteArray(), ex.getValue("report.md"))
        assertArrayEquals(log.toByteArray(), ex.getValue("logcat.txt"))
        assertArrayEquals(crash.toByteArray(), ex.getValue("crash.txt"))
        val cropped = ImageIO.read(ByteArrayInputStream(ex.getValue("screenshot.png")))
        assertEquals(200, cropped.width)
        assertEquals(300, cropped.height)
        for (x in 0 until 200) for (y in 0 until 300) assertEquals(shot.getRGB(x, y), cropped.getRGB(x, y))
    }

    @Test
    fun oldReportsWithTsRfStillExtract() {
        val shot = png(5, 5, 6)
        val base = ReportPng.parse(png(10, 10, 5))
        val old = ReportPng.write(
            base.dropLast(1) + ReportPng.Chunk(ReportPng.BLOB_TYPE, ReportPng.SCREENSHOT.toByteArray(Charsets.ISO_8859_1) + 0 + shot) + base.last(),
        )
        assertArrayEquals(shot, ReportPngCrop.extractAll(old).getValue("screenshot.png"))
        assertArrayEquals(shot, ReportPng.extract(old).getValue("screenshot.png"))
    }

    @Test
    fun logIsCutFromTheOldestEndToFit() {
        val composite = png(20, 20, 3)
        val rnd = Random(4)
        // incompressible-ish log so the limit bites
        val log = (1..4000).joinToString("\n") { i -> "line $i " + (1..60).map { ('a' + rnd.nextInt(26)) }.joinToString("") }
        val out = ReportPng.embed(composite, "r", log, null, maxBytes = 80_000)
        assertTrue("size ${out.size}", out.size <= 80_000)
        val kept = String(ReportPng.extract(out).getValue("logcat.txt"))
        assertTrue(kept.startsWith("[… older log lines cut"))
        assertTrue("newest line kept", kept.endsWith(log.lines().last()))
    }

    @Test
    fun mainWritesFiles() {
        val out = ReportPng.embed(png(10, 10, 5), "report", null, ReportPng.Rect(2, 2, 5, 5))
        val dir = kotlin.io.path.createTempDirectory("reportpng").toFile()
        val f = File(dir, "c.png").apply { writeBytes(out) }
        ReportPngCrop.main(arrayOf(f.path, File(dir, "x").path))
        assertEquals("report", File(dir, "x/report.md").readText())
        assertTrue(File(dir, "x/screenshot.png").exists())
        assertTrue(!File(dir, "x/logcat.txt").exists())
        dir.deleteRecursively()
    }

    @Test
    fun crashIsEmbedded() {
        val out = ReportPng.embed(png(10, 10, 7), "report", "log", null, crash = "Tessera crash\n\njava.lang.Error: x")
        val files = ReportPng.extract(out)
        assertEquals(listOf("report.md", "crash.txt", "logcat.txt"), files.keys.toList())
        assertEquals("Tessera crash\n\njava.lang.Error: x", String(files.getValue("crash.txt")))
    }
}
