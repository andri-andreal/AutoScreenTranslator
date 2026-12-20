package com.anscreentranslator

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.anscreentranslator.core.settings.AppSettings
import com.anscreentranslator.core.settings.sanitized
import com.anscreentranslator.core.status.TranslatorPhase
import com.anscreentranslator.core.status.TranslatorStatus
import com.anscreentranslator.data.SettingsStore
import com.anscreentranslator.service.ScreenTranslatorService
import com.anscreentranslator.ui.TranslatorScreen
import com.anscreentranslator.ui.TranslatorTheme

class MainActivity : ComponentActivity() {

    private lateinit var settingsStore: SettingsStore
    private var pendingSettings: AppSettings? = null

    private var overlayGranted by mutableStateOf(false)
    private var notificationsGranted by mutableStateOf(true)
    private var settingsReloadTick by mutableStateOf(0)

    private val captureLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data: Intent? = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            val settings = pendingSettings ?: settingsStore.load()
            ScreenTranslatorService.start(this, result.resultCode, data, settings)
        } else {
            TranslatorRuntime.set(
                TranslatorStatus(
                    running = false,
                    phase = TranslatorPhase.IDLE,
                    message = "Izin rekam layar ditolak",
                )
            )
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            notificationsGranted = granted
            continueStartFlow(checkNotifications = false)
        }

    private val overlaySettingsLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { _ ->
            refreshPermissions()
            if (Settings.canDrawOverlays(this)) {
                continueStartFlow()
            } else {
                TranslatorRuntime.set(
                    TranslatorStatus(
                        phase = TranslatorPhase.IDLE,
                        message = "Izin 'Tampilkan di atas aplikasi lain' diperlukan",
                    )
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settingsStore = SettingsStore(this)
        refreshPermissions()

        setContent {
            TranslatorTheme {
                TranslatorScreen(
                    settingsStore = settingsStore,
                    settingsReloadTick = settingsReloadTick,
                    overlayGranted = overlayGranted,
                    notificationsGranted = notificationsGranted,
                    onRequestOverlay = { requestOverlayPermission() },
                    onRequestNotifications = { requestNotificationPermission() },
                    onToggleRunning = { settings -> onPrimaryClicked(settings) },
                    onSettingsChanged = { settings ->
                        if (TranslatorRuntime.status.value.running) {
                            ScreenTranslatorService.updateConfig(applicationContext, settings)
                        }
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        // Settings may have changed from the floating quick panel while we were paused.
        settingsReloadTick++
    }

    private fun refreshPermissions() {
        overlayGranted = Settings.canDrawOverlays(this)
        notificationsGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestOverlayPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))
        overlaySettingsLauncher.launch(intent)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun onPrimaryClicked(settings: AppSettings) {
        if (TranslatorRuntime.status.value.running) {
            ScreenTranslatorService.stop(this)
            return
        }
        pendingSettings = settings.sanitized()
        if (!Settings.canDrawOverlays(this)) {
            overlaySettingsLauncher.launch(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + packageName))
            )
            return
        }
        continueStartFlow()
    }

    private fun continueStartFlow(checkNotifications: Boolean = true) {
        if (!Settings.canDrawOverlays(this)) {
            TranslatorRuntime.set(
                TranslatorStatus(
                    phase = TranslatorPhase.IDLE,
                    message = "Izin 'Tampilkan di atas aplikasi lain' diperlukan",
                )
            )
            return
        }
        if (checkNotifications &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        // Android 14+: ask for the whole default display explicitly. On Android 16/17 the
        // no-arg intent shows an app picker (single-app sharing) which is not what we want.
        val captureIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        captureLauncher.launch(captureIntent)
    }
}
