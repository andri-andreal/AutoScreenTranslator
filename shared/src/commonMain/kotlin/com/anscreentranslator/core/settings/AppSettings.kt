package com.anscreentranslator.core.settings

import com.anscreentranslator.core.lang.AUTO_LANGUAGE
import com.anscreentranslator.core.lang.DEFAULT_TARGET_LANGUAGE
import com.anscreentranslator.core.lang.isSupportedLanguage
import com.anscreentranslator.core.lang.normalizeLanguageCode

const val MIN_SCAN_INTERVAL_MS = 300
const val MAX_SCAN_INTERVAL_MS = 2000
const val MIN_TEXT_SCALE = 0.6f
const val MAX_TEXT_SCALE = 1.6f

data class AppSettings(
    val sourceLanguage: String = AUTO_LANGUAGE,
    val targetLanguage: String = DEFAULT_TARGET_LANGUAGE,
    val scanIntervalMs: Int = 700,
    val textScale: Float = 1f,
)

val DEFAULT_SETTINGS = AppSettings()

/** Returns a copy where every field is guaranteed to be within supported bounds. */
fun AppSettings.sanitized(): AppSettings {
    val normalizedSource = normalizeLanguageCode(sourceLanguage)
    val source = if (normalizedSource != null && (normalizedSource == AUTO_LANGUAGE || isSupportedLanguage(normalizedSource))) {
        normalizedSource
    } else {
        AUTO_LANGUAGE
    }
    val normalizedTarget = normalizeLanguageCode(targetLanguage)
    val target = if (normalizedTarget != null && normalizedTarget != AUTO_LANGUAGE && isSupportedLanguage(normalizedTarget)) {
        normalizedTarget
    } else {
        DEFAULT_TARGET_LANGUAGE
    }
    return copy(
        sourceLanguage = source,
        targetLanguage = target,
        scanIntervalMs = scanIntervalMs.coerceIn(MIN_SCAN_INTERVAL_MS, MAX_SCAN_INTERVAL_MS),
        textScale = textScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE),
    )
}
