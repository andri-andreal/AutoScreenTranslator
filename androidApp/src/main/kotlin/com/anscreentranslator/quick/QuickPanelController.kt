package com.anscreentranslator.quick

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.anscreentranslator.core.lang.SUPPORTED_LANGUAGES
import com.anscreentranslator.core.model.RectPx
import com.anscreentranslator.core.lang.languageName
import kotlin.math.abs
import kotlin.math.roundToInt

/** Snapshot shown inside the quick settings bubble panel. */
data class QuickPanelState(
    val targetLanguage: String,
    val textScale: Float,
    val scanIntervalMs: Int,
    val statusMessage: String = "",
    val detectedLanguage: String? = null,
)

/**
 * Draggable floating bubble + compact quick-settings panel, implemented with plain views so
 * it can live in an overlay window without pulling Compose into the service.
 */
class QuickPanelController(
    private val context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onStopRequested()
        fun onOpenAppRequested()
        fun onTargetLanguageSelected(code: String)
        fun onTextScaleChanged(scale: Float)
        fun onIntervalChanged(intervalMs: Int)
    }

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val bubbleSize = dp(52)

    private val screenWidth: Int
    private val screenHeight: Int

    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelView: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null

    private var statusView: TextView? = null
    private var targetButton: TextView? = null
    private var scaleValue: TextView? = null
    private var intervalValue: TextView? = null
    private var languageListScroll: ScrollView? = null
    private var languageListContainer: LinearLayout? = null
    private val languageRows = LinkedHashMap<String, TextView>()
    private val sortedCodes: List<String> = SUPPORTED_LANGUAGES.sortedBy { it.name.lowercase() }.map { it.code }

    private var state: QuickPanelState? = null
    private var shown = false
    private var panelVisible = false
    private var languageListExpanded = false

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var dragStartX = 0
    private var dragStartY = 0
    private var dragging = false

    private var scrimView: View? = null
    private val prefs = context.getSharedPreferences(BUBBLE_PREFS, Context.MODE_PRIVATE)
    private val autoCloseRunnable = Runnable { if (panelVisible) setPanelVisible(false) }

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            screenWidth = bounds.width()
            screenHeight = bounds.height()
        } else {
            val metrics = context.resources.displayMetrics
            screenWidth = metrics.widthPixels
            screenHeight = metrics.heightPixels
        }
    }

    /** Adds the bubble window. Must be called on the main thread. */
    fun show() {
        if (shown) return
        val bubble = bubbleView ?: buildBubbleView().also { bubbleView = it }
        val params = WindowManager.LayoutParams(
            bubbleSize,
            bubbleSize,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            val maxX = (screenWidth - bubbleSize).coerceAtLeast(0)
            val maxY = (screenHeight - bubbleSize).coerceAtLeast(0)
            val defaultX = (screenWidth - bubbleSize - dp(6)).coerceIn(0, maxX)
            val defaultY = (screenHeight * 0.35f).toInt().coerceIn(0, maxY)
            val savedX = prefs.getInt(KEY_BUBBLE_X, -1)
            val savedY = prefs.getInt(KEY_BUBBLE_Y, -1)
            x = (if (savedX >= 0) savedX else defaultX).coerceIn(0, maxX)
            y = (if (savedY >= 0) savedY else defaultY).coerceIn(0, maxY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }
        bubbleParams = params
        runCatching { windowManager.addView(bubble, params) }
            .onSuccess { shown = true }
    }

    /** Removes bubble and panel. Must be called on the main thread. */
    fun hideNow() {
        setPanelVisible(false)
        saveBubblePosition()
        bubbleView?.let { runCatching { windowManager.removeViewImmediate(it) } }
        bubbleParams = null
        shown = false
        dragging = false
        collapseLanguageList()
    }

    fun updateState(newState: QuickPanelState) {
        mainHandler.post {
            state = newState
            render()
        }
    }

    /** Screen-space rectangles of the bubble/panel so the OCR pipeline can ignore them. */
    fun currentRects(): List<RectPx> {
        val rects = ArrayList<RectPx>(2)
        val bp = bubbleParams
        if (shown && bp != null) {
            rects.add(RectPx(bp.x, bp.y, bp.x + bubbleSize, bp.y + bubbleSize))
        }
        val pp = panelParams
        val panel = panelView
        if (panelVisible && pp != null && panel != null && panel.width > 0 && panel.height > 0) {
            rects.add(RectPx(pp.x, pp.y, pp.x + panel.width, pp.y + panel.height))
        }
        return rects
    }

    private fun render() {
        val current = state ?: return
        val detected = current.detectedLanguage?.let { languageName(it) }
        statusView?.text = if (detected != null) current.statusMessage + " · " + detected else current.statusMessage
        targetButton?.text = languageName(current.targetLanguage) + "  ▾"
        scaleValue?.text = (current.textScale * 100f).roundToInt().toString() + "%"
        intervalValue?.text = current.scanIntervalMs.toString() + " ms"
        for ((code, row) in languageRows) {
            val selected = code == current.targetLanguage
            row.text = if (selected) "\u2713 " + languageName(code) else languageName(code)
            row.setTextColor(if (selected) ACCENT else TEXT_COLOR)
        }
    }

    // ---------------------------------------------------------------- bubble

    private fun buildBubbleView(): View {
        val label = textView("\u6587A", 15f, ACCENT, bold = true).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        return FrameLayout(context).apply {
            background = roundedBg(BUBBLE_BG, 26f, ACCENT, 2f)
            elevation = dp(6).toFloat()
            addView(label, FrameLayout.LayoutParams(MATCH, MATCH))
            setOnTouchListener { _, event -> handleBubbleTouch(event) }
        }
    }

    private fun handleBubbleTouch(event: MotionEvent): Boolean {
        val params = bubbleParams ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.rawX
                touchDownY = event.rawY
                dragStartX = params.x
                dragStartY = params.y
                dragging = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - touchDownX
                val dy = event.rawY - touchDownY
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) dragging = true
                if (dragging) {
                    params.x = (dragStartX + dx.roundToInt()).coerceIn(0, (screenWidth - bubbleSize).coerceAtLeast(0))
                    params.y = (dragStartY + dy.roundToInt()).coerceIn(0, (screenHeight - bubbleSize).coerceAtLeast(0))
                    bubbleView?.let { runCatching { windowManager.updateViewLayout(it, params) } }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    snapBubbleToEdge()
                    if (panelVisible) positionPanel()
                } else {
                    setPanelVisible(!panelVisible)
                }
                dragging = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (dragging) snapBubbleToEdge()
                dragging = false
                return true
            }
        }
        return false
    }

    private fun snapBubbleToEdge() {
        val params = bubbleParams ?: return
        val margin = dp(6)
        params.x = if (params.x + bubbleSize / 2 < screenWidth / 2) margin else screenWidth - bubbleSize - margin
        bubbleView?.let { runCatching { windowManager.updateViewLayout(it, params) } }
        saveBubblePosition()
    }

    private fun saveBubblePosition() {
        val params = bubbleParams ?: return
        prefs.edit().putInt(KEY_BUBBLE_X, params.x).putInt(KEY_BUBBLE_Y, params.y).apply()
    }

    // ---------------------------------------------------------------- panel

    private fun setPanelVisible(visible: Boolean) {
        if (panelVisible == visible) return
        if (visible) {
            addScrim()
            val panel = panelView ?: buildPanelView().also { panelView = it }
            render()
            val params = WindowManager.LayoutParams(
                dp(292),
                LinearLayout.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    layoutInDisplayCutoutMode =
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        } else {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    fitInsetsTypes = 0
                }
            }
            panelParams = params
            runCatching { windowManager.addView(panel, params) }
                .onSuccess {
                    panelVisible = true
                    panel.post { positionPanel() }
                    scheduleAutoClose()
                }
                .onFailure { removeScrim() }
        } else {
            cancelAutoClose()
            collapseLanguageList()
            panelVisible = false
            panelView?.let { runCatching { windowManager.removeViewImmediate(it) } }
            removeScrim()
        }
    }

    private fun collapseLanguageList() {
        if (!languageListExpanded) return
        languageListExpanded = false
        languageListScroll?.visibility = View.GONE
    }

    /** Full-screen transparent, touchable window that closes the panel on outside taps. */
    private fun addScrim() {
        if (scrimView != null) return
        val scrim = View(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    setPanelVisible(false)
                }
                true
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }
        runCatching { windowManager.addView(scrim, params) }.onSuccess { scrimView = scrim }
    }

    private fun removeScrim() {
        scrimView?.let { runCatching { windowManager.removeViewImmediate(it) } }
        scrimView = null
    }

    private fun scheduleAutoClose() {
        mainHandler.removeCallbacks(autoCloseRunnable)
        if (panelVisible) mainHandler.postDelayed(autoCloseRunnable, PANEL_IDLE_TIMEOUT_MS)
    }

    private fun cancelAutoClose() {
        mainHandler.removeCallbacks(autoCloseRunnable)
    }

    private fun positionPanel(attempt: Int = 0) {
        val panel = panelView ?: return
        val params = panelParams ?: return
        if (!panelVisible) return
        val w = panel.width
        val h = panel.height
        if ((w == 0 || h == 0) && attempt < 4) {
            panel.post { positionPanel(attempt + 1) }
            return
        }
        if (w == 0 || h == 0) return
        val bubble = bubbleParams ?: return
        val margin = dp(8)
        var x = bubble.x - w - margin
        if (x < margin) {
            x = (bubble.x + bubbleSize + margin).coerceAtMost((screenWidth - w - margin).coerceAtLeast(margin))
        }
        x = x.coerceIn(margin, (screenWidth - w - margin).coerceAtLeast(margin))
        var y = bubble.y + bubbleSize / 2 - h / 2
        y = y.coerceIn(margin, (screenHeight - h - margin).coerceAtLeast(margin))
        if (params.x != x || params.y != y) {
            params.x = x
            params.y = y
            runCatching { windowManager.updateViewLayout(panel, params) }
        }
    }

    private fun toggleLanguageList() {
        languageListExpanded = !languageListExpanded
        languageListScroll?.visibility = if (languageListExpanded) View.VISIBLE else View.GONE
        if (languageListExpanded) {
            state?.targetLanguage?.let { code ->
                val row = languageRows[code] ?: return@let
                languageListScroll?.post { languageListScroll?.scrollTo(0, (row.top - dp(4)).coerceAtLeast(0)) }
            }
        }
        mainHandler.postDelayed({ positionPanel() }, 60)
    }

    private fun buildPanelView(): LinearLayout {
        val root = object : LinearLayout(context) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                scheduleAutoClose()
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(PANEL_BG, 16f, BORDER, 1f)
            elevation = dp(8).toFloat()
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(textView("AutoScreenTranslator", 13f, TEXT_COLOR, bold = true), LinearLayout.LayoutParams(0, WRAP, 1f))
        header.addView(textView("\u2715", 14f, MUTED_COLOR, bold = true).apply {
            setPadding(dp(10), dp(2), dp(2), dp(4))
            setOnClickListener { setPanelVisible(false) }
        })
        root.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))

        statusView = textView("", 11f, MUTED_COLOR).apply {
            maxLines = 2
            setPadding(0, dp(3), 0, 0)
        }
        root.addView(statusView, LinearLayout.LayoutParams(MATCH, WRAP))

        root.addView(sectionLabel("BAHASA TARGET"), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
        targetButton = textView("", 13f, TEXT_COLOR, bold = true).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(CONTROL_BG, 10f, BORDER, 1f)
            setOnClickListener { toggleLanguageList() }
        }
        root.addView(targetButton, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(5) })

        languageListContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        buildLanguageRows()
        languageListScroll = ScrollView(context).apply {
            visibility = View.GONE
            isVerticalScrollBarEnabled = true
            addView(languageListContainer, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        root.addView(languageListScroll, LinearLayout.LayoutParams(MATCH, dp(150)).apply { topMargin = dp(6) })

        scaleValue = textView("100%", 13f, ACCENT, bold = true).apply { gravity = Gravity.CENTER }
        val scaleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scaleRow.addView(textView("Ukuran teks", 13f, TEXT_COLOR), LinearLayout.LayoutParams(0, WRAP, 1f))
        scaleRow.addView(stepButton("\u2212") { state?.let { s -> listener.onTextScaleChanged(s.textScale - 0.1f) } })
        scaleRow.addView(scaleValue, LinearLayout.LayoutParams(dp(60), WRAP))
        scaleRow.addView(stepButton("+") { state?.let { s -> listener.onTextScaleChanged(s.textScale + 0.1f) } })
        root.addView(scaleRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        intervalValue = textView("700 ms", 13f, ACCENT, bold = true).apply { gravity = Gravity.CENTER }
        val intervalRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        intervalRow.addView(textView("Jeda pindai", 13f, TEXT_COLOR), LinearLayout.LayoutParams(0, WRAP, 1f))
        intervalRow.addView(stepButton("\u2212") { state?.let { s -> listener.onIntervalChanged(s.scanIntervalMs - 100) } })
        intervalRow.addView(intervalValue, LinearLayout.LayoutParams(dp(60), WRAP))
        intervalRow.addView(stepButton("+") { state?.let { s -> listener.onIntervalChanged(s.scanIntervalMs + 100) } })
        root.addView(intervalRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })

        val openButton = textView("Buka Aplikasi", 12f, TEXT_COLOR, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(11), dp(8), dp(11))
            background = roundedBg(CONTROL_BG, 10f, BORDER, 1f)
            setOnClickListener { listener.onOpenAppRequested() }
        }
        val stopButton = textView("Hentikan", 12f, ON_DANGER, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(11), dp(8), dp(11))
            background = roundedBg(DANGER, 10f, null, 1f)
            setOnClickListener { listener.onStopRequested() }
        }
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actionRow.addView(openButton, LinearLayout.LayoutParams(0, WRAP, 1f))
        actionRow.addView(stopButton, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(8) })
        root.addView(actionRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })

        return root
    }

    private fun buildLanguageRows() {
        languageRows.clear()
        val container = languageListContainer ?: return
        container.removeAllViews()
        for (option in SUPPORTED_LANGUAGES.sortedBy { it.name.lowercase() }) {
            val row = textView(option.name, 13f, TEXT_COLOR).apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener {
                    if (languageListExpanded) {
                        languageListExpanded = false
                        languageListScroll?.visibility = View.GONE
                        mainHandler.postDelayed({ positionPanel() }, 60)
                    }
                    listener.onTargetLanguageSelected(option.code)
                }
            }
            languageRows[option.code] = row
            container.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun sectionLabel(text: String): TextView = textView(text, 10f, MUTED_COLOR, bold = true).apply {
        letterSpacing = 0.08f
    }

    private fun stepButton(label: String, onClick: () -> Unit): TextView = textView(label, 15f, TEXT_COLOR, bold = true).apply {
        gravity = Gravity.CENTER
        background = roundedBg(CONTROL_BG, 8f, BORDER, 1f)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(32)).apply { marginStart = dp(4) }
    }

    private fun textView(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView = TextView(context).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = Typeface.create(if (bold) "sans-serif-medium" else "sans-serif", Typeface.NORMAL)
        includeFontPadding = false
    }

    private fun roundedBg(color: Int, radiusDp: Float, strokeColor: Int?, strokeWidthDp: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp.toInt()).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(strokeWidthDp.roundToInt().coerceAtLeast(1)), strokeColor)
        }

    private fun dp(value: Int): Int = (value * density).roundToInt()

    private companion object {
        val PANEL_BG: Int = Color.rgb(22, 29, 39)
        val BUBBLE_BG: Int = Color.rgb(22, 29, 39)
        val CONTROL_BG: Int = Color.rgb(31, 41, 55)
        val BORDER: Int = Color.rgb(52, 66, 84)
        val TEXT_COLOR: Int = Color.rgb(230, 237, 245)
        val MUTED_COLOR: Int = Color.rgb(166, 179, 196)
        val ACCENT: Int = Color.rgb(92, 225, 230)
        val DANGER: Int = Color.rgb(255, 107, 107)
        val ON_DANGER: Int = Color.rgb(43, 0, 0)
        const val MATCH: Int = LinearLayout.LayoutParams.MATCH_PARENT
        const val WRAP: Int = LinearLayout.LayoutParams.WRAP_CONTENT
        const val BUBBLE_PREFS = "auto_screen_translator_bubble"
        const val KEY_BUBBLE_X = "bubble_x"
        const val KEY_BUBBLE_Y = "bubble_y"
        const val PANEL_IDLE_TIMEOUT_MS = 15_000L
    }
}
