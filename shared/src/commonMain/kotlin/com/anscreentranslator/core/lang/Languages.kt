package com.anscreentranslator.core.lang

/** Sentinel value meaning "detect the source language automatically". */
const val AUTO_LANGUAGE = "auto"

/** Default target language (Indonesian). */
const val DEFAULT_TARGET_LANGUAGE = "id"

data class LanguageOption(val code: String, val name: String)

/** Languages supported by ML Kit on-device translation (50+ languages). */
val SUPPORTED_LANGUAGES: List<LanguageOption> = listOf(
    LanguageOption("af", "Afrikaans"),
    LanguageOption("ar", "Arab"),
    LanguageOption("be", "Belarusia"),
    LanguageOption("bg", "Bulgaria"),
    LanguageOption("bn", "Bengali"),
    LanguageOption("ca", "Katalan"),
    LanguageOption("cs", "Ceko"),
    LanguageOption("cy", "Wales"),
    LanguageOption("da", "Denmark"),
    LanguageOption("de", "Jerman"),
    LanguageOption("el", "Yunani"),
    LanguageOption("en", "Inggris"),
    LanguageOption("eo", "Esperanto"),
    LanguageOption("es", "Spanyol"),
    LanguageOption("et", "Estonia"),
    LanguageOption("fa", "Persia"),
    LanguageOption("fi", "Finlandia"),
    LanguageOption("fr", "Prancis"),
    LanguageOption("ga", "Irlandia"),
    LanguageOption("gl", "Galisia"),
    LanguageOption("gu", "Gujarat"),
    LanguageOption("he", "Ibrani"),
    LanguageOption("hi", "Hindi"),
    LanguageOption("hr", "Kroasia"),
    LanguageOption("hu", "Hungaria"),
    LanguageOption("id", "Indonesia"),
    LanguageOption("is", "Islandia"),
    LanguageOption("it", "Italia"),
    LanguageOption("ja", "Jepang"),
    LanguageOption("kn", "Kannada"),
    LanguageOption("ko", "Korea"),
    LanguageOption("lt", "Lituania"),
    LanguageOption("lv", "Latvia"),
    LanguageOption("mk", "Makedonia"),
    LanguageOption("mr", "Marathi"),
    LanguageOption("ms", "Melayu"),
    LanguageOption("mt", "Malta"),
    LanguageOption("nl", "Belanda"),
    LanguageOption("no", "Norwegia"),
    LanguageOption("pl", "Polandia"),
    LanguageOption("pt", "Portugis"),
    LanguageOption("ro", "Rumania"),
    LanguageOption("ru", "Rusia"),
    LanguageOption("sk", "Slovakia"),
    LanguageOption("sl", "Slovenia"),
    LanguageOption("sq", "Albania"),
    LanguageOption("sv", "Swedia"),
    LanguageOption("sw", "Swahili"),
    LanguageOption("ta", "Tamil"),
    LanguageOption("te", "Telugu"),
    LanguageOption("th", "Thai"),
    LanguageOption("tl", "Tagalog"),
    LanguageOption("tr", "Turki"),
    LanguageOption("uk", "Ukraina"),
    LanguageOption("ur", "Urdu"),
    LanguageOption("vi", "Vietnam"),
    LanguageOption("zh-CN", "China (Sederhana)"),
)

private val languageByCode: Map<String, LanguageOption> = SUPPORTED_LANGUAGES.associateBy { it.code }

/**
 * Normalizes a language tag coming from Android / ML Kit / user input into a canonical
 * ML Kit translation code, e.g. "en-US" -> "en", "zh-Hans" -> "zh-CN", "in" -> "id".
 */
fun normalizeLanguageCode(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val code = raw.trim().replace('_', '-').lowercase()
    if (code == AUTO_LANGUAGE) return AUTO_LANGUAGE
    return when {
        code.startsWith("zh") -> "zh-CN"
        code == "in" || code.startsWith("in-") -> "id"
        code.startsWith("iw") -> "he"
        code.startsWith("fil") -> "tl"
        code == "nb" || code == "nn" || code.startsWith("nb-") || code.startsWith("nn-") -> "no"
        else -> code.substringBefore('-')
    }
}

fun isSupportedLanguage(code: String?): Boolean {
    val normalized = normalizeLanguageCode(code) ?: return false
    return normalized == AUTO_LANGUAGE || languageByCode.containsKey(normalized)
}

fun languageName(code: String): String = when (val normalized = normalizeLanguageCode(code)) {
    null -> code
    AUTO_LANGUAGE -> "Deteksi otomatis"
    else -> languageByCode[normalized]?.name ?: normalized
}
