package com.vajra.agent

import android.graphics.Bitmap
import android.graphics.Rect
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.TimeUnit

/**
 * Vajra's "eyes": reads the words on the screen from a screenshot, with where each one is,
 * so it can tap things apps don't describe to Android (web pages, games, drawing apps).
 * Runs fully on the phone (Google ML Kit, model bundled in the app); the screenshot never leaves it.
 */
object Ocr {

    /** A piece of text on screen and its box, in screen pixels. */
    data class Word(val text: String, val box: Rect) {
        val x get() = box.centerX()
        val y get() = box.centerY()
    }

    private val latin by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val hindi by lazy { TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build()) }

    private var cache: Pair<Long, List<Word>>? = null

    /**
     * Lines AND single words on the screen (lines first). Results are reused for 1.5 s, since
     * Android allows about one screenshot per second. Must not run on the main thread.
     */
    fun read(service: VajraService, fresh: Boolean = false): List<Word> {
        cache?.let { (t, words) -> if (!fresh && System.currentTimeMillis() - t < 1500) return words }
        val bmp = service.screenBitmap() ?: return emptyList()
        val words = try {
            recognise(bmp)
        } catch (e: Exception) {
            LogBus.log("OCR failed: ${e.message}"); emptyList()
        }
        cache = System.currentTimeMillis() to words
        return words
    }

    fun forget() { cache = null }

    private fun recognise(bmp: Bitmap): List<Word> {
        val image = InputImage.fromBitmap(bmp, 0)
        val lines = ArrayList<Word>()
        val singles = ArrayList<Word>()
        for (client in listOf(latin, hindi)) {
            val result = try { Tasks.await(client.process(image), 8, TimeUnit.SECONDS) } catch (_: Exception) { continue }
            for (block in result.textBlocks) for (line in block.lines) {
                val lb = line.boundingBox ?: continue
                if (lines.none { it.box == lb }) lines.add(Word(line.text, lb))
                for (el in line.elements) el.boundingBox?.let { singles.add(Word(el.text, it)) }
            }
        }
        return lines + singles
    }

    /**
     * Where "name" is written on screen: an exact line first, then a line starting with it,
     * then a line containing it, then a single word. Null if it isn't visible.
     */
    fun find(service: VajraService, name: String, fresh: Boolean = false): Word? {
        val want = name.trim().lowercase()
        if (want.isEmpty()) return null
        val words = read(service, fresh)
        fun t(w: Word) = w.text.trim().lowercase()
        return words.firstOrNull { t(it) == want }
            ?: words.firstOrNull { t(it).startsWith("$want ") || t(it).startsWith(want) && t(it).length <= want.length + 3 }
            ?: words.firstOrNull { Regex("\\b${Regex.escape(want)}\\b").containsMatchIn(t(it)) && t(it).length <= want.length + 25 }
    }

    /**
     * The screen's text for the AI, with positions in 0-1000 units (x from left, y from top),
     * which is what its tap_xy action uses.
     */
    fun describe(service: VajraService, max: Int = 45): String {
        val dm = service.resources.displayMetrics
        val lines = read(service).filter { it.text.isNotBlank() }
            .distinctBy { it.box }
            .sortedWith(compareBy({ it.box.top / 30 }, { it.box.left }))
            .take(max * 2)
        val seen = HashSet<String>()
        return lines.filter { seen.add(it.text.lowercase()) }.take(max).joinToString("\n") {
            "  \"${it.text.take(60)}\" at x=${it.x * 1000 / dm.widthPixels}, y=${it.y * 1000 / dm.heightPixels}"
        }
    }
}
