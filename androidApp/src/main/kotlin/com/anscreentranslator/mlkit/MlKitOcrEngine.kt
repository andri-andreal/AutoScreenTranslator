package com.anscreentranslator.mlkit

import android.graphics.Bitmap
import com.anscreentranslator.core.model.RectPx
import com.anscreentranslator.core.model.ScreenText
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** On-device OCR backed by ML Kit Text Recognition v2 (Latin script, bundled model). */
class MlKitOcrEngine : Closeable {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    suspend fun recognize(bitmap: Bitmap): List<ScreenText> = withContext(Dispatchers.Default) {
        val image = InputImage.fromBitmap(bitmap, 0)
        val result = recognizer.process(image).await()
        result.textBlocks.flatMap { block ->
            block.lines.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                val text = line.text.trim()
                if (text.isEmpty()) {
                    null
                } else {
                    ScreenText(text, RectPx(box.left, box.top, box.right, box.bottom))
                }
            }
        }
    }

    override fun close() {
        recognizer.close()
    }
}
