package com.anscreentranslator.core.lang

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanguagesTest {

    @Test
    fun normalizesCommonLanguageTags() {
        assertEquals("en", normalizeLanguageCode("en-US"))
        assertEquals("en", normalizeLanguageCode("EN_gb"))
        assertEquals("pt", normalizeLanguageCode("PT_br"))
        assertEquals("zh-CN", normalizeLanguageCode("zh-Hans-CN"))
        assertEquals("zh-CN", normalizeLanguageCode("zh-CN"))
        assertEquals("id", normalizeLanguageCode("in"))
        assertEquals("id", normalizeLanguageCode("in-ID"))
        assertEquals("he", normalizeLanguageCode("iw"))
        assertEquals("tl", normalizeLanguageCode("fil"))
        assertEquals("no", normalizeLanguageCode("nb"))
        assertEquals(AUTO_LANGUAGE, normalizeLanguageCode("auto"))
    }

    @Test
    fun blankOrNullTagsBecomeNull() {
        assertNull(normalizeLanguageCode(null))
        assertNull(normalizeLanguageCode(""))
        assertNull(normalizeLanguageCode("   "))
    }

    @Test
    fun supportedLanguagesAreRecognized() {
        assertTrue(isSupportedLanguage("id"))
        assertTrue(isSupportedLanguage("en-US"))
        assertTrue(isSupportedLanguage("zh-Hans"))
        assertTrue(isSupportedLanguage(AUTO_LANGUAGE))
        assertFalse(isSupportedLanguage("xx"))
        assertFalse(isSupportedLanguage(null))
    }

    @Test
    fun displayNamesAreReadable() {
        assertEquals("Indonesia", languageName("id"))
        assertEquals("Inggris", languageName("en-US"))
        assertEquals("Deteksi otomatis", languageName(AUTO_LANGUAGE))
        assertEquals("xx", languageName("xx"))
    }

    @Test
    fun catalogIsConsistent() {
        assertTrue(SUPPORTED_LANGUAGES.size >= 50)
        assertEquals(SUPPORTED_LANGUAGES.size, SUPPORTED_LANGUAGES.map { it.code }.toSet().size)
        assertTrue(SUPPORTED_LANGUAGES.any { it.code == DEFAULT_TARGET_LANGUAGE })
        assertTrue(SUPPORTED_LANGUAGES.none { it.code == AUTO_LANGUAGE })
        SUPPORTED_LANGUAGES.forEach { language ->
            assertEquals(language.code, normalizeLanguageCode(language.code))
        }
    }
}
