package com.anscreentranslator.mlkit

import com.anscreentranslator.core.lang.AUTO_LANGUAGE
import com.anscreentranslator.core.translation.LanguageDetector
import com.anscreentranslator.core.translation.TextTranslator
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import java.io.Closeable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * On-device translation + language identification powered by ML Kit.
 * [onStatus] is invoked from a background thread when a model download starts or finishes.
 */
class MlKitTranslationEngine(
    private val onStatus: (String) -> Unit = {},
) : TextTranslator, LanguageDetector, Closeable {

    private val languageIdentifier = LanguageIdentification.getClient()
    private val translators = LinkedHashMap<Pair<String, String>, Translator>()
    private val readyModels = HashSet<Pair<String, String>>()
    private val mutex = Mutex()

    override suspend fun detect(text: String): String? {
        val code = languageIdentifier.identifyLanguage(text).await()
        return if (code == "und") null else code
    }

    override suspend fun translate(text: String, sourceLanguage: String, targetLanguage: String): String {
        require(sourceLanguage != AUTO_LANGUAGE) { "Source language must be resolved before translating" }
        val key = sourceLanguage to targetLanguage
        val translator = mutex.withLock {
            translators.getOrPut(key) {
                Translation.getClient(
                    TranslatorOptions.Builder()
                        .setSourceLanguage(sourceLanguage)
                        .setTargetLanguage(targetLanguage)
                        .build()
                )
            }
        }
        if (key !in readyModels) {
            onStatus("Mengunduh model bahasa $sourceLanguage→$targetLanguage…")
            translator.downloadModelIfNeeded().await()
            mutex.withLock { readyModels.add(key) }
            onStatus("Model siap, menerjemahkan…")
        }
        return translator.translate(text).await()
    }

    override fun close() {
        languageIdentifier.close()
        translators.values.forEach { it.close() }
        translators.clear()
        readyModels.clear()
    }
}
