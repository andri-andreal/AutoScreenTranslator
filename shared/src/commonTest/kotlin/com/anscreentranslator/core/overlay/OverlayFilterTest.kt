package com.anscreentranslator.core.overlay

import com.anscreentranslator.core.model.RectPx
import com.anscreentranslator.core.model.ScreenText
import kotlin.test.Test
import kotlin.test.assertEquals

class OverlayFilterTest {

    private val overlayRect = RectPx(100, 100, 500, 160)

    @Test
    fun returnsBlocksUnchangedWhenNothingIsDrawn() {
        val blocks = listOf(ScreenText("Hello", RectPx(0, 0, 80, 30)))
        assertEquals(blocks, excludeCoveredByOverlay(blocks, emptyList()))
    }

    @Test
    fun dropsBlocksWhoseCentreIsInsideAnOverlayRect() {
        val covered = ScreenText("Halo", RectPx(120, 110, 400, 150))
        val partiallyOverlapping = ScreenText("Header", RectPx(20, 20, 300, 60)) // centre outside
        val below = ScreenText("Footer", RectPx(100, 300, 500, 340))

        val result = excludeCoveredByOverlay(listOf(covered, partiallyOverlapping, below), listOf(overlayRect))

        assertEquals(listOf(partiallyOverlapping, below), result)
    }

    @Test
    fun supportsMultipleOverlayRects() {
        val second = RectPx(0, 400, 200, 460)
        val insideFirst = ScreenText("A", RectPx(200, 110, 320, 150))
        val insideSecond = ScreenText("B", RectPx(10, 410, 80, 450))
        val outside = ScreenText("C", RectPx(600, 600, 700, 640))

        val result = excludeCoveredByOverlay(listOf(insideFirst, insideSecond, outside), listOf(overlayRect, second))

        assertEquals(listOf(outside), result)
    }
}
