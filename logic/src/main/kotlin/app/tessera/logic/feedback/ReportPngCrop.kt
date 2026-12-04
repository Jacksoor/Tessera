package app.tessera.logic.feedback

import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/**
 * JVM-only side of [ReportPng] (desktop tools and tests; uses ImageIO, so it is kept out of the
 * Android code path): crops screenshot.png out of the composite at `tessera:screenshot-rect`.
 */
object ReportPngCrop {
    /** report.md, crash.txt, logcat.txt and screenshot.png (cropped, or an old embedded copy). */
    fun extractAll(png: ByteArray): Map<String, ByteArray> {
        val out = LinkedHashMap(ReportPng.extract(png))
        val rect = ReportPng.screenshotRect(png)
        if (rect != null && "screenshot.png" !in out) {
            val img = ImageIO.read(ByteArrayInputStream(png)) ?: error("composite does not decode")
            require(rect.x + rect.w <= img.width && rect.y + rect.h <= img.height) { "screenshot rect outside the image" }
            val crop = BufferedImage(rect.w, rect.h, if (img.colorModel.hasAlpha()) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
            crop.setRGB(0, 0, rect.w, rect.h, img.getRGB(rect.x, rect.y, rect.w, rect.h, null, 0, rect.w), 0, rect.w)
            out["screenshot.png"] = ByteArrayOutputStream().also { ImageIO.write(crop, "png", it) }.toByteArray()
        }
        return out
    }

    /** `ReportPngCrop <composite.png> <outDir>`: writes report.md, logcat.txt, crash.txt, screenshot.png. */
    @JvmStatic
    fun main(args: Array<String>) {
        require(args.size == 2) { "usage: ReportPngCrop <composite.png> <outDir>" }
        val dir = File(args[1]).apply { mkdirs() }
        extractAll(File(args[0]).readBytes()).forEach { (name, bytes) ->
            File(dir, File(name).name).writeBytes(bytes) // File(name).name: no path traversal
            println("${File(dir, name).path} (${bytes.size} bytes)")
        }
    }
}
