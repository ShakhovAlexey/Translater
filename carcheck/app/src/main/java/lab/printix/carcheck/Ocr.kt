package lab.printix.carcheck

import android.content.Context
import android.net.Uri
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Распознавание номера на телефоне (ML Kit, без интернета). Крупный текст — выше в списке. */
object Ocr {
    suspend fun plates(c: Context, uri: Uri): List<String> = suspendCancellableCoroutine { cont ->
        val image = try { InputImage.fromFilePath(c, uri) } catch (e: Exception) { cont.resume(emptyList()); return@suspendCancellableCoroutine }
        val rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        rec.process(image)
            .addOnSuccessListener { text ->
                val lines = text.textBlocks.flatMap { b -> b.lines }
                    .sortedByDescending { it.boundingBox?.height() ?: 0 }
                    .map { it.text }
                // строки по отдельности + соседние строки вместе (номер иногда режется на две)
                val found = Plate.candidates(lines) + Plate.candidates(text.textBlocks.map { it.text.replace('\n', ' ') })
                cont.resume(found.distinct())
                rec.close()
            }
            .addOnFailureListener { cont.resume(emptyList()); rec.close() }
    }
}
