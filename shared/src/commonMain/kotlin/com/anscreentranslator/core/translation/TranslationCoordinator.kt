package com.anscreentranslator.core.translation

import com.anscreentranslator.core.lang.AUTO_LANGUAGE
import com.anscreentranslator.core.lang.isSupportedLanguage
import com.anscreentranslator.core.lang.normalizeLanguageCode
import com.anscreentranslator.core.model.FrameResult
import com.anscreentranslator.core.model.OverlayItem
import com.anscreentranslator.core.model.ScreenText
import com.anscreentranslator.core.model.SkipReason
import kotlinx.coroutines.CancellationException

/**
 * Platform-independent orchestrator for one captured frame:
 * normalize OCR blocks -> resolve source language -> translate (with caching)
 * -> return overlay items.
 */
class TranslationCoordinator(
    private val translator: TextTranslator,
    private val detector: LanguageDetector,
    private val cache: TranslationCache = TranslationCache(),
) {
    suspend fun processFrame(
        blocks: List<ScreenText>,
        sourceLanguage: String,
        targetLanguage: String,
    ): FrameResult {
        val target = normalizeLanguageCode(targetLanguage)
        require(target != null && target != AUTO_LANGUAGE && isSupportedLanguage(target)) {
            "Unsupported target language: $targetLanguage"
        }

        val candidates = blocks.mapNotNull(::normalizeBlock)
        if (candidates.isEmpty()) return FrameResult(emptyList(), null, SkipReason.EMPTY)

        val source = resolveSourceLanguage(sourceLanguage, candidates)
            ?: return FrameResult(emptyList(), null, SkipReason.UNSUPPORTED_LANGUAGE)
        if (source == target) return FrameResult(emptyList(), source, SkipReason.SAME_AS_TARGET)
        if (!isSupportedLanguage(source)) return FrameResult(emptyList(), source, SkipReason.UNSUPPORTED_LANGUAGE)

        val items = mutableListOf<OverlayItem>()
        var failures = 0
        for (block in candidates) {
            val translated = cache.get(block.text, source, target) ?: run {
                try {
                    translator.translate(block.text, source, target).also {
                        cache.put(block.text, source, target, it)
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (error: Exception) {
                    failures++
                    null
                }
            }
            val cleaned = translated?.trim().orEmpty()
            if (cleaned.isEmpty()) continue
            if (cleaned.equals(block.text, ignoreCase = true)) continue
            items += OverlayItem(source = block, translatedText = cleaned)
        }

        val reason = when {
            items.isNotEmpty() -> null
            failures > 0 -> SkipReason.TRANSLATION_FAILED
            else -> null
        }
        return FrameResult(items, source, reason)
    }

    private suspend fun resolveSourceLanguage(requested: String, blocks: List<ScreenText>): String? {
        val normalized = normalizeLanguageCode(requested)
        if (normalized != null && normalized != AUTO_LANGUAGE) return normalized
        val joined = blocks.joinToString(" ") { it.text }
        return normalizeLanguageCode(detector.detect(joined))
    }

    private fun normalizeBlock(block: ScreenText): ScreenText? {
        val text = block.text.replace(WHITESPACE, " ").trim()
        if (text.length < 2) return null
        if (!MEANINGFUL_CHAR.containsMatchIn(text)) return null
        if (block.bounds.width <= 0 || block.bounds.height <= 0) return null
        return block.copy(text = text)
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        val MEANINGFUL_CHAR = Regex("[\\p{L}\\p{N}]")
    }
}
