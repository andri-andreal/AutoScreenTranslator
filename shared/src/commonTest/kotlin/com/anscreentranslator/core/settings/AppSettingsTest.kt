package com.anscreentranslator.core.settings

import com.anscreentranslator.core.lang.AUTO_LANGUAGE
import com.anscreentranslator.core.lang.DEFAULT_TARGET_LANGUAGE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppSettingsTest {

    @Test
    fun defaultsAreAlreadyValid() {
        val defaults = AppSettings()
        assertEquals(defaults, defaults.sanitized())
        assertEquals(AUTO_LANGUAGE, defaults.sourceLanguage)
        assertEquals(DEFAULT_TARGET_LANGUAGE, defaults.targetLanguage)
        assertTrue(defaults.scanIntervalMs in MIN_SCAN_INTERVAL_MS..MAX_SCAN_INTERVAL_MS)
    }

    @Test
    fun clampsNumericFields() {
        val low = AppSettings(scanIntervalMs = 10, textScale = 0.1f).sanitized()
        assertEquals(MIN_SCAN_INTERVAL_MS, low.scanIntervalMs)
        assertEquals(MIN_TEXT_SCALE, low.textScale)

        val high = AppSettings(scanIntervalMs = 99_999, textScale = 9f).sanitized()
        assertEquals(MAX_SCAN_INTERVAL_MS, high.scanIntervalMs)
        assertEquals(MAX_TEXT_SCALE, high.textScale)
    }

    @Test
    fun fixesInvalidLanguages() {
        val invalidTarget = AppSettings(targetLanguage = "xx").sanitized()
        assertEquals(DEFAULT_TARGET_LANGUAGE, invalidTarget.targetLanguage)

        val autoTarget = AppSettings(targetLanguage = AUTO_LANGUAGE).sanitized()
        assertEquals(DEFAULT_TARGET_LANGUAGE, autoTarget.targetLanguage)

        val invalidSource = AppSettings(sourceLanguage = "xx").sanitized()
        assertEquals(AUTO_LANGUAGE, invalidSource.sourceLanguage)

        val regionSource = AppSettings(sourceLanguage = "en-US", targetLanguage = "id-ID").sanitized()
        assertEquals("en", regionSource.sourceLanguage)
        assertEquals("id", regionSource.targetLanguage)
    }
}
