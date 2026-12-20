package com.anscreentranslator.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import com.anscreentranslator.core.model.OverlayItem
import com.anscreentranslator.core.model.RectPx
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Owns the single overlay window that lives above all applications.
 *
 * Android 12+ caps the opacity of touch-through system alert windows at 0.8
 * (maximumObscuringOpacityForTouch), so the window is always drawn at <= 80% opacity.
 *
 * The window can be detached and re-attached around a screen capture so the capture
 * pipeline gets a clean frame without our own overlay in it.
 */
class OverlayController(private val context: Context) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var view: TranslationOverlayView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var hasItems = false
    private var active = false

    @Volatile
    private var attached = false

    @Volatile
    private var drawnRects: List<RectPx> = emptyList()

    /** Rectangles currently painted by the overlay, in screen pixels (empty while detached). */
    fun currentRects(): List<RectPx> = if (attached) drawnRects else emptyList()

    fun isShowing(): Boolean = attached

    /** Allows the overlay to be shown again. Must be called before a session starts (main thread). */
    fun activate() {
        active = true
    }

    private fun ensureView(): TranslationOverlayView = view ?: TranslationOverlayView(context).also { newView ->
        newView.onRectsComputed = { rects -> drawnRects = rects }
        view = newView
    }

    private fun buildParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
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

    private fun attachLocked(target: TranslationOverlayView) {
        if (attached) return
        val params = layoutParams ?: buildParams().also { layoutParams = it }
        try {
            windowManager.addView(target, params)
            attached = true
        } catch (t: Throwable) {
            Log.e(TAG, "Tidak bisa menambahkan overlay (izin belum diberikan?)", t)
        }
    }

    private fun detachLocked() {
        val current = view ?: return
        if (!attached) return
        runCatching { windowManager.removeViewImmediate(current) }
        attached = false
    }

    /** Shows the overlay window (if needed) with [items]; an empty list hides the window. */
    fun showAndUpdate(items: List<OverlayItem>, textScale: Float) {
        mainHandler.post {
            if (!active) return@post
            if (items.isEmpty()) {
                hasItems = false
                drawnRects = emptyList()
                view?.setItems(emptyList(), textScale)
                detachLocked()
                return@post
            }
            hasItems = true
            val overlayView = ensureView()
            overlayView.setItems(items, textScale)
            attachLocked(overlayView)
        }
    }

    /** Removes the window and drops its items. Must be called on the main thread. */
    fun hideNow() {
        hasItems = false
        drawnRects = emptyList()
        view?.setItems(emptyList(), 1f)
        detachLocked()
        view = null
    }

    /** Deactivates the controller and removes the window. Must be called on the main thread. */
    fun deactivate() {
        active = false
        hideNow()
    }

    suspend fun clearOnMain() {
        withContext(Dispatchers.Main) { hideNow() }
    }

    /** Temporarily removes the window so a clean screen frame can be captured. */
    suspend fun detachForCapture() {
        withContext(Dispatchers.Main) { detachLocked() }
    }

    /** Re-adds the window (same view and items) after [detachForCapture]. */
    suspend fun reattachAfterCapture() {
        withContext(Dispatchers.Main) {
            if (!active || !hasItems) return@withContext
            attachLocked(ensureView())
        }
    }

    private companion object {
        const val TAG = "OverlayController"
    }
}
