package com.anscreentranslator.core.translation

/** Translates text between two ML Kit language codes (never called with AUTO_LANGUAGE). */
interface TextTranslator {
    suspend fun translate(text: String, sourceLanguage: String, targetLanguage: String): String
}

/** Detects the dominant language of a piece of text. Returns a language tag, or null if unknown. */
interface LanguageDetector {
    suspend fun detect(text: String): String?
}
