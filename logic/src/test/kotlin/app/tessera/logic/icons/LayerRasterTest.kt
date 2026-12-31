package app.tessera.logic.icons

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerRasterTest {
    /**
     * The Drive case, synthetic: a 108 dp layer with a fixed 26 dp inset on each side (the
     * monochrome `<inset>`), at density 2.75. Drawn straight into a folder preview's layer bounds
     * the glyph has no room; drawn at the layer's natural size and scaled it keeps its share.
     */
    @Test fun fixedInsetSurvivesSmallSizes() {
        val density = 2.75f
        val natural = (108 * density).toInt()
        val inset = (26 * density).toInt()
        val previewIcon = 30 // px, an app in a 2×2 folder preview
        val layerBounds = previewIcon * 3 / 2 // the 108 dp layer around the 72 dp visible icon
        // straight: the inset alone is wider than half the bounds, nothing is drawn
        assertTrue(layerBounds - 2 * inset <= 0)
        // drawn at natural size: the glyph keeps (108 - 52) / 108 of the layer, then scales with it
        val drawn = LayerRaster.drawSize(layerBounds, natural)
        assertEquals(natural, drawn)
        val glyph = (drawn - 2 * inset).toFloat() / drawn * layerBounds
        assertTrue("glyph $glyph px", glyph > layerBounds * 0.5f)
    }

    @Test fun largeBoundsDrawDirectly() {
        assertEquals(400, LayerRaster.drawSize(400, 297))
    }

    @Test fun halvesDownToTheTarget() {
        assertEquals(listOf(148, 74), LayerRaster.halvings(297, 45))
        assertEquals(emptyList<Int>(), LayerRaster.halvings(80, 45))
        assertEquals(listOf(45), LayerRaster.halvings(90, 45))
        assertEquals(emptyList<Int>(), LayerRaster.halvings(297, 0))
    }
}
