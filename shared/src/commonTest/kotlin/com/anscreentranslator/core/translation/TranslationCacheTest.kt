package com.anscreentranslator.core.translation

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TranslationCacheTest {

    @Test
    fun returnsCachedTranslation() {
        val cache = TranslationCache()
        cache.put("Hello", "en", "id", "Halo")
        assertEquals("Halo", cache.get("Hello", "en", "id"))
        assertNull(cache.get("Hello", "en", "fr"))
        assertNull(cache.get("Other", "en", "id"))
    }

    @Test
    fun evictsLeastRecentlyUsedEntry() {
        val cache = TranslationCache(maxEntries = 2)
        cache.put("a", "en", "id", "A")
        cache.put("b", "en", "id", "B")
        // Touch "a" so "b" becomes the least recently used entry.
        assertEquals("A", cache.get("a", "en", "id"))
        cache.put("c", "en", "id", "C")

        assertEquals(2, cache.size)
        assertNull(cache.get("b", "en", "id"))
        assertEquals("A", cache.get("a", "en", "id"))
        assertEquals("C", cache.get("c", "en", "id"))
    }

    @Test
    fun clearRemovesEverything() {
        val cache = TranslationCache()
        cache.put("a", "en", "id", "A")
        cache.clear()
        assertEquals(0, cache.size)
        assertNull(cache.get("a", "en", "id"))
    }
}
