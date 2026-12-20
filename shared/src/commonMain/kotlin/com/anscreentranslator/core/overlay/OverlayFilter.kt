package com.anscreentranslator.core.overlay

import com.anscreentranslator.core.model.RectPx
import com.anscreentranslator.core.model.ScreenText

/**
 * Drops OCR blocks whose centre lies inside one of our own overlay rectangles.
 *
 * The overlay window is mirrored into the captured frame, so without this filter the
 * pipeline would OCR and re-translate the translated text it drew itself.
 */
fun excludeCoveredByOverlay(blocks: List<ScreenText>, overlayRects: List<RectPx>): List<ScreenText> {
    if (overlayRects.isEmpty()) return blocks
    return blocks.filterNot { block ->
        overlayRects.any { rect -> rect.contains(block.bounds.centerX, block.bounds.centerY) }
    }
}
