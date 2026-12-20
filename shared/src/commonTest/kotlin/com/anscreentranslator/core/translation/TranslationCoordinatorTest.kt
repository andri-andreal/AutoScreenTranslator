package com.anscreentranslator.core.translation

import com.anscreentranslator.core.model.RectPx
import com.anscreentranslator.core.model.ScreenText
import com.anscreentranslator.core.model.SkipReason
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class TranslationCoordinatorTest {

    private class FakeTranslator(private val handler: (String, String, String) -> String) : TextTranslator {
        var calls = 0
        override suspend fun translate(text: String, sourceLanguage: String, targetLanguage: String): String {
            calls++
            return handler(text, sourceLanguage, targetLanguage)
        }
    }

    private class FakeDetector(private val language: String?) : LanguageDetector {
        var calls = 0
        override suspend fun detect(text: String): String? {
            calls++
            return language
        }
    }

    private fun block(text: String, top: Int = 0) = ScreenText(text, RectPx(10, top, 210, top + 40))

    @Test
    fun translatesBlocksAndCachesRepeatedLines() = runBlocking {
        val translator = FakeTranslator { text, _, _ -> "Halo" }
        val detector = FakeDetector("en")
        val coordinator = TranslationCoordinator(translator, detector)

        val result = coordinator.processFrame(
            listOf(block("Hello", 0), block("Hello", 60)),
            sourceLanguage = "auto",
            targetLanguage = "id",
        )

        assertEquals(2, result.items.size)
        assertEquals("Halo", result.items.first().translatedText)
        assertEquals("en", result.detectedLanguage)
        assertNull(result.skippedReason)
        assertEquals(1, translator.calls) // second identical line came from cache
        assertEquals(1, detector.calls)
    }

    @Test
    fun secondFrameReusesCache() = runBlocking {
        val translator = FakeTranslator { _, _, _ -> "Halo" }
        val coordinator = TranslationCoordinator(translator, FakeDetector("en"))
        val blocks = listOf(block("Hello"))

        coordinator.processFrame(blocks, "auto", "id")
        val second = coordinator.processFrame(blocks, "auto", "id")

        assertEquals(1, translator.calls)
        assertEquals(1, second.items.size)
    }

    @Test
    fun skipsFrameThatIsAlreadyInTargetLanguage() = runBlocking {
        val translator = FakeTranslator { _, _, _ -> "seharusnya tidak dipanggil" }
        val coordinator = TranslationCoordinator(translator, FakeDetector("id"))

        val result = coordinator.processFrame(listOf(block("Halo dunia")), "auto", "id")

        assertTrue(result.items.isEmpty())
        assertEquals(SkipReason.SAME_AS_TARGET, result.skippedReason)
        assertEquals("id", result.detectedLanguage)
        assertEquals(0, translator.calls)
    }

    @Test
    fun explicitSourceLanguageBypassesDetection() = runBlocking {
        val translator = FakeTranslator { text, source, target -> "$source>$target:$text" }
        val detector = FakeDetector("id")
        val coordinator = TranslationCoordinator(translator, detector)

        val result = coordinator.processFrame(listOf(block("Hello")), "en-US", "id-ID")

        assertEquals(1, result.items.size)
        assertEquals("en>id:Hello", result.items.first().translatedText)
        assertEquals("en", result.detectedLanguage)
        assertEquals(0, detector.calls)
    }

    @Test
    fun reportsUnknownOrUnsupportedLanguage() = runBlocking {
        val translator = FakeTranslator { _, _, _ -> "x" }
        val unknown = TranslationCoordinator(translator, FakeDetector(null))
            .processFrame(listOf(block("???abc")), "auto", "id")
        assertEquals(SkipReason.UNSUPPORTED_LANGUAGE, unknown.skippedReason)
        assertNull(unknown.detectedLanguage)

        val unsupported = TranslationCoordinator(translator, FakeDetector("xx"))
            .processFrame(listOf(block("Hello")), "auto", "id")
        assertEquals(SkipReason.UNSUPPORTED_LANGUAGE, unsupported.skippedReason)
        assertEquals("xx", unsupported.detectedLanguage)
        assertEquals(0, translator.calls)
    }

    @Test
    fun filtersNoiseAndShortBlocks() = runBlocking {
        val translator = FakeTranslator { _, _, _ -> "Hai" }
        val coordinator = TranslationCoordinator(translator, FakeDetector("en"))

        val result = coordinator.processFrame(
            listOf(
                block("1"),
                block("..."),
                block("   "),
                ScreenText("Zero size", RectPx(0, 0, 0, 0)),
                block("Hi", 100),
                block("  Hello   world  ", 200),
            ),
            "auto",
            "id",
        )

        assertEquals(2, result.items.size)
        assertEquals(listOf("Hi", "Hello world"), result.items.map { it.source.text })
        assertEquals(2, translator.calls)
    }

    @Test
    fun reportsTranslationFailureWhenNothingCouldBeTranslated() = runBlocking {
        val translator = FakeTranslator { _, _, _ -> throw IllegalStateException("model belum diunduh") }
        val coordinator = TranslationCoordinator(translator, FakeDetector("en"))

        val result = coordinator.processFrame(listOf(block("Hello")), "auto", "id")

        assertTrue(result.items.isEmpty())
        assertEquals(SkipReason.TRANSLATION_FAILED, result.skippedReason)
        assertEquals("en", result.detectedLanguage)
    }

    @Test
    fun identicalTranslationIsNotOverlaid() = runBlocking {
        val translator = FakeTranslator { text, _, _ -> text }
        val coordinator = TranslationCoordinator(translator, FakeDetector("en"))

        val result = coordinator.processFrame(listOf(block("OK Google")), "auto", "id")

        assertTrue(result.items.isEmpty())
        assertNull(result.skippedReason)
    }

    @Test
    fun rejectsUnsupportedTargetLanguage() = runBlocking {
        val coordinator = TranslationCoordinator(FakeTranslator { t, _, _ -> t }, FakeDetector("en"))
        val failed = runCatching { coordinator.processFrame(listOf(block("Hello")), "auto", "auto") }.isFailure
        val failedUnknown = runCatching { coordinator.processFrame(listOf(block("Hello")), "auto", "xx") }.isFailure
        assertTrue(failed)
        assertTrue(failedUnknown)
    }
}
