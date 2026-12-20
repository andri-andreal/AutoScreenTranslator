package com.anscreentranslator.core.status

enum class TranslatorPhase { IDLE, STARTING, RUNNING, ERROR }

/** Snapshot of what the translator service is currently doing. */
data class TranslatorStatus(
    val running: Boolean = false,
    val phase: TranslatorPhase = TranslatorPhase.IDLE,
    val message: String = "Tidak aktif",
    val detectedLanguage: String? = null,
    val translatedBlocks: Int = 0,
)
