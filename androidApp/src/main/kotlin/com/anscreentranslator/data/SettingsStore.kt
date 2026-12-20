package com.anscreentranslator.data

import android.content.Context
import com.anscreentranslator.core.settings.AppSettings
import com.anscreentranslator.core.settings.sanitized

/** Persists [AppSettings] in SharedPreferences. */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): AppSettings {
        val defaults = AppSettings()
        return AppSettings(
            sourceLanguage = prefs.getString(KEY_SOURCE, null) ?: defaults.sourceLanguage,
            targetLanguage = prefs.getString(KEY_TARGET, null) ?: defaults.targetLanguage,
            scanIntervalMs = prefs.getInt(KEY_INTERVAL, defaults.scanIntervalMs),
            textScale = prefs.getFloat(KEY_TEXT_SCALE, defaults.textScale),
        ).sanitized()
    }

    fun save(settings: AppSettings) {
        val clean = settings.sanitized()
        prefs.edit()
            .putString(KEY_SOURCE, clean.sourceLanguage)
            .putString(KEY_TARGET, clean.targetLanguage)
            .putInt(KEY_INTERVAL, clean.scanIntervalMs)
            .putFloat(KEY_TEXT_SCALE, clean.textScale)
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "auto_screen_translator_settings"
        const val KEY_SOURCE = "source_language"
        const val KEY_TARGET = "target_language"
        const val KEY_INTERVAL = "scan_interval_ms"
        const val KEY_TEXT_SCALE = "text_scale"
    }
}
