package com.anscreentranslator.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import com.anscreentranslator.core.model.OverlayItem
import com.anscreentranslator.core.model.RectPx
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Full-screen, non-interactive view that paints translated text boxes on top of the
 * original text positions. It reports the rectangles it actually drew so the capture
 * pipeline can mask its own output before running OCR.
 */
class TranslationOverlayView(context: Context) : View(context) {

    private val density = resources.displayMetrics.density
    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(15, 20, 27) // opaque; the system still caps the window at 0.8 alpha
    }
    private val baseTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private var items: List<OverlayItem> = emptyList()
    private var textScale: Float = 1f
    private var placed: List<PlacedItem> = emptyList()

    var onRectsComputed: ((List<RectPx>) -> Unit)? = null

    fun setItems(newItems: List<OverlayItem>, scale: Float) {
        items = newItems
        textScale = scale
        recomputePlan()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw || h != oldh) recomputePlan()
    }

    private fun recomputePlan() {
        val metrics = resources.displayMetrics
        val planWidth = if (width > 0) width else metrics.widthPixels
        val planHeight = if (height > 0) height else metrics.heightPixels
        placed = if (items.isEmpty() || planWidth <= 0 || planHeight <= 0) {
            emptyList()
        } else {
            buildPlan(planWidth.toFloat(), planHeight.toFloat())
        }
        onRectsComputed?.invoke(placed.map { it.rect.toRectPx() })
    }

    private fun buildPlan(viewWidth: Float, viewHeight: Float): List<PlacedItem> {
        val pad = 4f * density
        val horizontalExtra = 14f * density
        val radius = 6f * density
        val plan = ArrayList<PlacedItem>(items.size)

        for (item in items) {
            val bounds = item.source.bounds
            if (bounds.width <= 0 || bounds.height <= 0) continue

            val boxWidth = max(bounds.width + horizontalExtra, 28f * density)
            val innerWidth = max(boxWidth - 2f * pad, 1f).roundToInt()
            var textSize = (bounds.height * 0.74f * textScale).coerceIn(8f * density, 30f * density)
            var layout = createLayout(item.translatedText, textSize, innerWidth)
            val maxHeight = max(bounds.height.toFloat(), minOf(bounds.height * 2.4f, viewHeight * 0.4f))
            var guard = 0
            while (layout.height > maxHeight && textSize > 7f * density && guard < 14) {
                textSize *= 0.88f
                layout = createLayout(item.translatedText, textSize, innerWidth)
                guard++
            }

            val boxHeight = max(bounds.height + 2f * pad, layout.height + 2f * pad)
            var x = bounds.left - horizontalExtra / 2f
            var y = bounds.top - pad
            x = x.coerceIn(0f, max(0f, viewWidth - boxWidth))
            if (y + boxHeight > viewHeight) y = max(0f, viewHeight - boxHeight)
            if (y < 0f) y = 0f
            val rect = RectF(x, y, x + boxWidth, y + boxHeight)
            val textTop = y + pad + max(0f, (boxHeight - 2f * pad - layout.height) / 2f)
            plan += PlacedItem(rect, radius, layout, x + pad, textTop)
        }
        return plan
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        for (item in placed) {
            canvas.drawRoundRect(item.rect, item.radius, item.radius, backgroundPaint)
            canvas.save()
            canvas.translate(item.textX, item.textY)
            item.layout.draw(canvas)
            canvas.restore()
        }
    }

    private fun createLayout(text: String, textSize: Float, widthPx: Int): StaticLayout {
        val paint = TextPaint(baseTextPaint)
        paint.textSize = textSize
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, widthPx)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1f)
            .setMaxLines(6)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    private data class PlacedItem(
        val rect: RectF,
        val radius: Float,
        val layout: StaticLayout,
        val textX: Float,
        val textY: Float,
    )
}

private fun RectF.toRectPx(): RectPx =
    RectPx(left.roundToInt(), top.roundToInt(), right.roundToInt(), bottom.roundToInt())
