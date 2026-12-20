package com.anscreentranslator.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import com.anscreentranslator.MainActivity
import com.anscreentranslator.R
import com.anscreentranslator.TranslatorRuntime
import com.anscreentranslator.core.lang.AUTO_LANGUAGE
import com.anscreentranslator.core.lang.DEFAULT_TARGET_LANGUAGE
import com.anscreentranslator.core.model.FrameResult
import com.anscreentranslator.core.model.OverlayItem
import com.anscreentranslator.core.model.RectPx
import com.anscreentranslator.core.model.ScreenText
import com.anscreentranslator.core.model.SkipReason
import com.anscreentranslator.core.settings.AppSettings
import com.anscreentranslator.core.settings.MAX_SCAN_INTERVAL_MS
import com.anscreentranslator.core.settings.MAX_TEXT_SCALE
import com.anscreentranslator.core.settings.MIN_SCAN_INTERVAL_MS
import com.anscreentranslator.core.settings.MIN_TEXT_SCALE
import com.anscreentranslator.core.settings.sanitized
import com.anscreentranslator.data.SettingsStore
import com.anscreentranslator.core.status.TranslatorPhase
import com.anscreentranslator.core.status.TranslatorStatus
import com.anscreentranslator.core.translation.TranslationCache
import com.anscreentranslator.core.translation.TranslationCoordinator
import com.anscreentranslator.mlkit.MlKitOcrEngine
import com.anscreentranslator.mlkit.MlKitTranslationEngine
import com.anscreentranslator.overlay.OverlayController
import com.anscreentranslator.quick.QuickPanelController
import com.anscreentranslator.quick.QuickPanelState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Foreground service that captures the screen through MediaProjection, runs ML Kit OCR +
 * translation on throttled frames and paints the result through [OverlayController].
 *
 * Flicker-free pipeline:
 *  - While the overlay is visible, every new frame is OCR'd after masking out the overlay
 *    rectangles, so our own translated text is never read back.
 *  - The overlay is only recomputed when the visible content (outside the overlay boxes)
 *    changes, or on a slow safety refresh.
 *  - A recompute needs a clean frame without our overlay, so the overlay window is detached
 *    for one frame, the clean frame is captured, and the overlay is re-attached immediately.
 *    When the clean content did not change, the overlay is left untouched (no redraw).
 */
class ScreenTranslatorService : Service() {

    private data class RuntimeConfig(
        val sourceLanguage: String = AUTO_LANGUAGE,
        val targetLanguage: String = DEFAULT_TARGET_LANGUAGE,
        val intervalMs: Int = 700,
        val textScale: Float = 1f,
    )

    companion object {
        private const val TAG = "ScreenTranslator"
        const val ACTION_START = "com.anscreentranslator.action.START"
        const val ACTION_STOP = "com.anscreentranslator.action.STOP"
        const val ACTION_UPDATE = "com.anscreentranslator.action.UPDATE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"
        const val EXTRA_SOURCE = "extra_source"
        const val EXTRA_TARGET = "extra_target"
        const val EXTRA_INTERVAL_MS = "extra_interval_ms"
        const val EXTRA_TEXT_SCALE = "extra_text_scale"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "screen_translator_status"

        /** Periodic re-validation even when no visible change was detected. */
        private const val SAFETY_REFRESH_MS = 3500L

        /** Maximum time to wait for a clean frame after detaching the overlay. */
        private const val CLEAN_FRAME_TIMEOUT_MS = 450L

        /** Used only when the frame timestamp is unavailable. */
        private const val CLEAN_FRAME_MIN_WAIT_MS = 45L

        fun start(context: Context, resultCode: Int, resultData: Intent, settings: AppSettings) {
            val intent = Intent(context, ScreenTranslatorService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, resultData)
                putExtra(EXTRA_SOURCE, settings.sourceLanguage)
                putExtra(EXTRA_TARGET, settings.targetLanguage)
                putExtra(EXTRA_INTERVAL_MS, settings.scanIntervalMs)
                putExtra(EXTRA_TEXT_SCALE, settings.textScale)
            }
            context.startForegroundService(intent)
        }

        fun updateConfig(context: Context, settings: AppSettings) {
            val intent = Intent(context, ScreenTranslatorService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_SOURCE, settings.sourceLanguage)
                putExtra(EXTRA_TARGET, settings.targetLanguage)
                putExtra(EXTRA_INTERVAL_MS, settings.scanIntervalMs)
                putExtra(EXTRA_TEXT_SCALE, settings.textScale)
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ScreenTranslatorService::class.java))
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var overlayController: OverlayController
    private lateinit var quickPanel: QuickPanelController
    private lateinit var settingsStore: SettingsStore
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var ocrEngine: MlKitOcrEngine? = null
    private var translationEngine: MlKitTranslationEngine? = null
    private var sessionJob: Job? = null
    private var captureJob: Job? = null

    @Volatile
    private var running = false

    @Volatile
    private var config = RuntimeConfig()

    @Volatile
    private var configGeneration = 0

    // Capture-loop state (only touched from the capture coroutine, reset on teardown).
    private var shownItems: List<OverlayItem> = emptyList()
    private var lastShownSignature: String? = null
    private var lastVisibleSignature: String? = null
    private var baselinePending = false
    private var appliedGeneration = -1
    private var lastRefreshElapsed = 0L

    override fun onCreate() {
        super.onCreate()
        overlayController = OverlayController(this)
        settingsStore = SettingsStore(this)
        quickPanel = QuickPanelController(this, object : QuickPanelController.Listener {
            override fun onStopRequested() {
                stopSelf()
            }

            override fun onOpenAppRequested() {
                val intent = Intent(this@ScreenTranslatorService, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                runCatching { startActivity(intent) }
            }

            override fun onTargetLanguageSelected(code: String) {
                applyConfig(config.copy(targetLanguage = code))
            }

            override fun onTextScaleChanged(scale: Float) {
                applyConfig(config.copy(textScale = scale))
            }

            override fun onIntervalChanged(intervalMs: Int) {
                applyConfig(config.copy(intervalMs = intervalMs))
            }
        })
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_START -> handleStart(intent)
            ACTION_UPDATE -> applyConfigUpdate(intent)
            ACTION_STOP -> stopSelf()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        teardownSession()
        val previous = TranslatorRuntime.status.value
        if (previous.phase == TranslatorPhase.ERROR) {
            TranslatorRuntime.set(previous.copy(running = false))
        } else {
            TranslatorRuntime.resetIdle()
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun handleStart(intent: Intent) {
        startAsForeground()
        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        val resultData = intent.resultData()
        if (resultData == null) {
            failAndStop("Data izin rekam layar tidak ditemukan")
            return
        }
        config = RuntimeConfig(
            sourceLanguage = intent.getStringExtra(EXTRA_SOURCE) ?: AUTO_LANGUAGE,
            targetLanguage = intent.getStringExtra(EXTRA_TARGET) ?: DEFAULT_TARGET_LANGUAGE,
            intervalMs = intent.getIntExtra(EXTRA_INTERVAL_MS, 700).coerceIn(MIN_SCAN_INTERVAL_MS, MAX_SCAN_INTERVAL_MS),
            textScale = intent.getFloatExtra(EXTRA_TEXT_SCALE, 1f).coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE),
        )
        startSession(resultCode, resultData)
    }

    private fun Intent.resultData(): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(EXTRA_RESULT_DATA)
        }

    private fun applyConfigUpdate(intent: Intent) {
        applyConfig(
            config.copy(
                sourceLanguage = intent.getStringExtra(EXTRA_SOURCE) ?: config.sourceLanguage,
                targetLanguage = intent.getStringExtra(EXTRA_TARGET) ?: config.targetLanguage,
                intervalMs = intent.getIntExtra(EXTRA_INTERVAL_MS, config.intervalMs),
                textScale = intent.getFloatExtra(EXTRA_TEXT_SCALE, config.textScale),
            )
        )
    }

    /** Clamps, stores and applies a new runtime config; triggers overlay recompute on change. */
    private fun applyConfig(updated: RuntimeConfig) {
        val clean = updated.copy(
            intervalMs = updated.intervalMs.coerceIn(MIN_SCAN_INTERVAL_MS, MAX_SCAN_INTERVAL_MS),
            textScale = (updated.textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE) * 100f).roundToInt() / 100f,
        )
        if (clean == config) {
            syncQuickPanel()
            return
        }
        config = clean
        configGeneration++
        persistSettings(clean)
        syncQuickPanel()
    }

    private fun persistSettings(cfg: RuntimeConfig) {
        runCatching {
            settingsStore.save(
                AppSettings(
                    sourceLanguage = cfg.sourceLanguage,
                    targetLanguage = cfg.targetLanguage,
                    scanIntervalMs = cfg.intervalMs,
                    textScale = cfg.textScale,
                ).sanitized()
            )
            TranslatorRuntime.bumpSettingsRevision()
        }
    }

    /** Pushes the latest config + status to the floating quick panel (thread-safe). */
    private fun syncQuickPanel() {
        if (!running) return
        val snapshot = config
        val rt = TranslatorRuntime.status.value
        quickPanel.updateState(
            QuickPanelState(
                targetLanguage = snapshot.targetLanguage,
                textScale = snapshot.textScale,
                scanIntervalMs = snapshot.intervalMs,
                statusMessage = rt.message,
                detectedLanguage = rt.detectedLanguage,
            )
        )
    }

    private fun startAsForeground() {
        val notification = buildNotification("Menyiapkan penerjemah layar…")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startSession(resultCode: Int, resultData: Intent) {
        if (running) teardownSession()
        running = true
        TranslatorRuntime.set(
            TranslatorStatus(
                running = true,
                phase = TranslatorPhase.STARTING,
                message = "Menyiapkan penerjemah layar…",
            )
        )
        overlayController.activate()
        quickPanel.show()
        syncQuickPanel()

        sessionJob = serviceScope.launch {
            try {
                val (width, height) = screenSize()
                val densityDpi = resources.displayMetrics.densityDpi
                val projectionManager = getSystemService(MediaProjectionManager::class.java)
                val projection = projectionManager.getMediaProjection(resultCode, resultData)
                if (projection == null) {
                    failAndStop("Izin rekam layar tidak valid atau sudah kedaluwarsa")
                    return@launch
                }
                mediaProjection = projection
                projection.registerCallback(object : MediaProjection.Callback() {
                    override fun onStop() {
                        if (mediaProjection === projection) {
                            Log.i(TAG, "MediaProjection dihentikan oleh sistem")
                            stopSelf()
                        }
                    }
                }, mainHandler)

                val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 4)
                imageReader = reader
                virtualDisplay = projection.createVirtualDisplay(
                    "AutoScreenTranslator",
                    width,
                    height,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.surface,
                    null,
                    null,
                )
                ocrEngine = MlKitOcrEngine()
                translationEngine = MlKitTranslationEngine(onStatus = ::onEngineStatus)
                updateStatus(TranslatorPhase.RUNNING, "Memindai layar…")
                startCaptureLoop()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (t: Throwable) {
                Log.e(TAG, "Gagal memulai sesi", t)
                failAndStop("Gagal memulai: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    private fun onEngineStatus(message: String) {
        updateNotification(message)
        TranslatorRuntime.update { it.copy(phase = TranslatorPhase.RUNNING, message = message) }
        syncQuickPanel()
    }

    private fun startCaptureLoop() {
        val ocr = ocrEngine ?: return
        val engine = translationEngine ?: return
        captureJob = serviceScope.launch(Dispatchers.Default) {
            val coordinator = TranslationCoordinator(
                translator = engine,
                detector = engine,
                cache = TranslationCache(maxEntries = 1024),
            )
            val maskPaint = Paint().apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
            while (isActive) {
                val loopStart = SystemClock.elapsedRealtime()
                try {
                    captureStep(ocr, coordinator, maskPaint)
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (t: Throwable) {
                    Log.w(TAG, "Loop capture gagal", t)
                }
                val elapsed = SystemClock.elapsedRealtime() - loopStart
                delay((config.intervalMs - elapsed).coerceAtLeast(50L))
            }
        }
    }

    private suspend fun captureStep(ocr: MlKitOcrEngine, coordinator: TranslationCoordinator, maskPaint: Paint) {
        if (appliedGeneration != configGeneration) {
            appliedGeneration = configGeneration
            shownItems = emptyList()
            lastShownSignature = null
            lastVisibleSignature = null
            baselinePending = false
            lastRefreshElapsed = 0L
            overlayController.clearOnMain()
        }
        val snapshot = config
        val reader = imageReader ?: return
        val safetyDue = SystemClock.elapsedRealtime() - lastRefreshElapsed >= SAFETY_REFRESH_MS
        val image = try {
            reader.acquireLatestImage()
        } catch (e: IllegalStateException) {
            null
        }

        if (shownItems.isEmpty()) {
            // No overlay on screen, so any new frame is a clean frame.
            if (image == null) return
            val bitmap = bitmapFrom(image) ?: return
            try {
                applyCleanFrame(bitmap, snapshot, ocr, coordinator)
            } finally {
                bitmap.recycle()
            }
            return
        }

        // Overlay is on screen.
        if (image == null) {
            if (safetyDue) refreshWithCleanFrame(snapshot, ocr, coordinator)
            return
        }

        val visibleSignature: String
        val bitmap = bitmapFrom(image)
        if (bitmap == null) {
            if (safetyDue) refreshWithCleanFrame(snapshot, ocr, coordinator)
            return
        }
        try {
            // Ignore everything our own overlay painted so we never OCR our own output.
            maskRects(bitmap, overlayController.currentRects() + quickPanel.currentRects(), maskPaint)
            val visibleBlocks = ocr.recognize(bitmap)
            visibleSignature = buildSignature(snapshot, visibleBlocks)
        } finally {
            bitmap.recycle()
        }

        if (baselinePending) {
            baselinePending = false
            lastVisibleSignature = visibleSignature
            return
        }
        if (visibleSignature == lastVisibleSignature && !safetyDue) return

        refreshWithCleanFrame(snapshot, ocr, coordinator)
    }

    /**
     * Captures a frame without our overlay: the overlay window is detached for one frame
     * and re-attached right away, so the visible blink is as short as possible.
     */
    private suspend fun refreshWithCleanFrame(
        snapshot: RuntimeConfig,
        ocr: MlKitOcrEngine,
        coordinator: TranslationCoordinator,
    ) {
        val hadOverlay = shownItems.isNotEmpty()
        if (hadOverlay) overlayController.detachForCapture()
        var clean: Bitmap? = null
        try {
            val hideNs = System.nanoTime()
            val waitStartMs = SystemClock.elapsedRealtime()
            clean = acquireCleanBitmap(hideNs, waitStartMs)
        } finally {
            if (hadOverlay) overlayController.reattachAfterCapture()
        }
        val bitmap = clean ?: return
        try {
            applyCleanFrame(bitmap, snapshot, ocr, coordinator)
        } finally {
            bitmap.recycle()
        }
    }

    /** Grabs the newest frame produced after the overlay was detached. */
    private suspend fun acquireCleanBitmap(hideNs: Long, waitStartMs: Long): Bitmap? {
        val reader = imageReader ?: return null
        val deadline = SystemClock.elapsedRealtime() + CLEAN_FRAME_TIMEOUT_MS
        val context = currentCoroutineContext()
        while (context.isActive && SystemClock.elapsedRealtime() < deadline) {
            val image = try {
                reader.acquireLatestImage()
            } catch (e: IllegalStateException) {
                null
            }
            if (image != null) {
                val timestamp = image.timestamp
                val fresh = if (timestamp > 0L) {
                    timestamp >= hideNs
                } else {
                    SystemClock.elapsedRealtime() - waitStartMs >= CLEAN_FRAME_MIN_WAIT_MS
                }
                if (fresh) return bitmapFrom(image)
                image.close()
            }
            delay(6)
        }
        // Timeout: fall back to whatever is available so the pipeline never stalls.
        val fallback = try {
            reader.acquireLatestImage()
        } catch (e: IllegalStateException) {
            null
        } ?: return null
        return bitmapFrom(fallback)
    }

    private suspend fun applyCleanFrame(
        bitmap: Bitmap,
        snapshot: RuntimeConfig,
        ocr: MlKitOcrEngine,
        coordinator: TranslationCoordinator,
    ) {
        // The quick panel/bubble stays on screen during clean-frame capture; ignore its area.
        val quickRects = quickPanel.currentRects()
        if (quickRects.isNotEmpty()) {
            val canvas = Canvas(bitmap)
            val black = Paint().apply {
                color = Color.BLACK
                style = Paint.Style.FILL
            }
            for (rect in quickRects) {
                canvas.drawRect(
                    (rect.left - 2).toFloat(),
                    (rect.top - 2).toFloat(),
                    (rect.right + 2).toFloat(),
                    (rect.bottom + 2).toFloat(),
                    black,
                )
            }
        }
        val blocks = ocr.recognize(bitmap)
        val signature = buildSignature(snapshot, blocks)
        lastRefreshElapsed = SystemClock.elapsedRealtime()

        if (signature == lastShownSignature) {
            // Screen content is unchanged: keep the current overlay untouched (no redraw).
            baselinePending = shownItems.isNotEmpty()
            return
        }
        lastShownSignature = signature

        if (blocks.isEmpty()) {
            shownItems = emptyList()
            lastVisibleSignature = null
            baselinePending = false
            overlayController.showAndUpdate(emptyList(), snapshot.textScale)
            TranslatorRuntime.update {
                it.copy(phase = TranslatorPhase.RUNNING, message = "Tidak ada teks di layar", translatedBlocks = 0)
            }
            syncQuickPanel()
            return
        }

        val result = coordinator.processFrame(blocks, snapshot.sourceLanguage, snapshot.targetLanguage)
        shownItems = result.items
        baselinePending = result.items.isNotEmpty()
        overlayController.showAndUpdate(result.items, snapshot.textScale)
        updateStatusAfterFrame(result)
    }

    private fun maskRects(bitmap: Bitmap, rects: List<RectPx>, paint: Paint) {
        if (rects.isEmpty()) return
        val canvas = Canvas(bitmap)
        for (rect in rects) {
            canvas.drawRect(
                (rect.left - 2).toFloat(),
                (rect.top - 2).toFloat(),
                (rect.right + 2).toFloat(),
                (rect.bottom + 2).toFloat(),
                paint,
            )
        }
    }

    private fun updateStatusAfterFrame(result: FrameResult) {
        val message = when (result.skippedReason) {
            SkipReason.EMPTY -> "Tidak ada teks terdeteksi"
            SkipReason.SAME_AS_TARGET -> "Teks sudah dalam bahasa target"
            SkipReason.UNSUPPORTED_LANGUAGE -> "Bahasa tidak dikenali atau tidak didukung"
            SkipReason.TRANSLATION_FAILED -> "Terjemahan gagal — butuh internet untuk mengunduh model bahasa"
            null -> if (result.items.isEmpty()) {
                "Tidak ada yang perlu diterjemahkan"
            } else {
                "Menerjemahkan ${result.items.size} blok teks"
            }
        }
        TranslatorRuntime.update {
            it.copy(
                phase = TranslatorPhase.RUNNING,
                message = message,
                detectedLanguage = result.detectedLanguage,
                translatedBlocks = result.items.size,
            )
        }
        updateNotification(message)
        syncQuickPanel()
    }

    private fun buildSignature(cfg: RuntimeConfig, blocks: List<ScreenText>): String {
        val builder = StringBuilder()
        builder.append(cfg.sourceLanguage).append('|').append(cfg.targetLanguage).append('|').append(cfg.textScale).append('|')
        for (block in blocks) {
            val b = block.bounds
            builder.append(b.left).append(',').append(b.top).append(',').append(b.right).append(',').append(b.bottom)
                .append(':').append(block.text).append('\n')
        }
        return builder.toString()
    }

    private fun updateStatus(phase: TranslatorPhase, message: String) {
        TranslatorRuntime.update { it.copy(running = true, phase = phase, message = message) }
        updateNotification(message)
        syncQuickPanel()
    }

    private fun teardownSession() {
        running = false
        captureJob?.cancel()
        captureJob = null
        sessionJob?.cancel()
        sessionJob = null
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.close()
        imageReader = null
        val projection = mediaProjection
        mediaProjection = null
        if (projection != null) {
            runCatching { projection.stop() }
        }
        ocrEngine?.close()
        ocrEngine = null
        translationEngine?.close()
        translationEngine = null
        overlayController.deactivate()
        quickPanel.hideNow()
        shownItems = emptyList()
        lastShownSignature = null
        lastVisibleSignature = null
        baselinePending = false
        lastRefreshElapsed = 0L
    }

    private fun failAndStop(message: String) {
        Log.e(TAG, message)
        running = false
        TranslatorRuntime.set(TranslatorStatus(running = false, phase = TranslatorPhase.ERROR, message = message))
        overlayController.deactivate()
        quickPanel.hideNow()
        stopSelf()
    }

    private fun screenSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(metrics)
            metrics.widthPixels to metrics.heightPixels
        }
    }

    private fun bitmapFrom(image: Image): Bitmap? {
        return try {
            imageToBitmap(image)
        } catch (t: Throwable) {
            Log.w(TAG, "Konversi frame gagal", t)
            null
        } finally {
            image.close()
        }
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(buffer)
        if (paddedWidth == image.width) return padded
        val cropped = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return cropped
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Status terjemahan layar",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Notifikasi persisten saat AutoScreenTranslator aktif"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(message: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScreenTranslatorService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_stat_translate),
            "Hentikan",
            stopIntent,
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_translate)
            .setContentTitle("AutoScreenTranslator aktif")
            .setContentText(message)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(stopAction)
            .build()
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.areNotificationsEnabled()) {
            manager.notify(NOTIFICATION_ID, buildNotification(message))
        }
    }
}
