package com.anscreentranslator.core.model

/** Bounding box in screen pixels (origin = top-left of the display). */
data class RectPx(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
    fun contains(x: Int, y: Int): Boolean = x in left..right && y in top..bottom
}

/** One text unit detected by OCR on a captured frame. */
data class ScreenText(
    val text: String,
    val bounds: RectPx,
)

/** A translation ready to be drawn over [source] on the overlay. */
data class OverlayItem(
    val source: ScreenText,
    val translatedText: String,
)

enum class SkipReason {
    EMPTY,
    SAME_AS_TARGET,
    UNSUPPORTED_LANGUAGE,
    TRANSLATION_FAILED,
}

/** Result of translating a single captured frame. */
data class FrameResult(
    val items: List<OverlayItem>,
    val detectedLanguage: String?,
    val skippedReason: SkipReason? = null,
)
