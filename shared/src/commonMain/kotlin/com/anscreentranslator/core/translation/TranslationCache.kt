package com.anscreentranslator.core.translation

/**
 * Small in-memory LRU cache keyed by (text, source, target).
 * Captured frames repeat the same UI text constantly, so caching avoids
 * re-running ML Kit translation for lines that did not change.
 */
class TranslationCache(private val maxEntries: Int = 512) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val entries = LinkedHashMap<String, String>()

    val size: Int get() = entries.size

    fun get(text: String, sourceLanguage: String, targetLanguage: String): String? {
        val key = key(text, sourceLanguage, targetLanguage)
        val value = entries.remove(key) ?: return null
        entries[key] = value // re-insert to mark as most recently used
        return value
    }

    fun put(text: String, sourceLanguage: String, targetLanguage: String, translation: String) {
        val key = key(text, sourceLanguage, targetLanguage)
        entries.remove(key)
        entries[key] = translation
        while (entries.size > maxEntries) {
            val oldest = entries.keys.first()
            entries.remove(oldest)
        }
    }

    fun clear() = entries.clear()

    private fun key(text: String, sourceLanguage: String, targetLanguage: String): String =
        "$sourceLanguage|$targetLanguage|$text"
}
