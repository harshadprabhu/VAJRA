package com.vajra.agent

import android.media.AudioManager
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Acting while you talk (Harshad, Dec 19 2026: "while talking it acts simultaneously"): fed with your words as they come
 * in (Gemini Live's transcription, AI ears' pause transcripts, or the phone recogniser's partial results), it runs each
 * finished, safe part of the sentence at once, in order, on one worker (ReactiveText decides what may run). When you stop
 * talking, finish() waits for those steps and hands back what is left for the normal path, plus what was already done.
 *
 * Audit fixes (Dec 20 2026, Harshad heard sounds after installing):
 * - never while music or a video plays (its words reach the mic; the normal path checks that, this path didn't);
 * - each sentence is its own: speech that was later ignored (background, a question open, no wake word) is dropped, so a
 *   new request never loses its first parts to an old one ([drop], and a sentence that doesn't begin like the one fed
 *   starts fresh);
 * - media keys and volume are no longer done early (ReactiveText.SAFE).
 */
class Reactive(private val service: VajraService) {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "vajra-reactive").apply { isDaemon = true } }
    private val lock = Any()
    @Volatile private var queued = 0
    @Volatile private var fed = ""
    @Volatile private var fedAt = 0L
    private val done = Collections.synchronizedList(ArrayList<String>())
    private val redo = Collections.synchronizedList(ArrayList<String>()) // parts that ran but admitted they didn't work

    val busy: Boolean get() = queued > 0

    // Callers may be on the main thread (speech callbacks) or Live's socket reader: neither may wait on a step, which can
    // take seconds and may itself need the main thread. These versions return at once and do the work here, in order.
    private val inbox = Executors.newSingleThreadExecutor { r -> Thread(r, "vajra-reactive-in").apply { isDaemon = true } }
    fun feedLater(soFar: String) { inbox.execute { try { feed(soFar) } catch (_: Exception) {} } }
    fun dropLater() { inbox.execute { try { drop() } catch (_: Exception) {} } }
    /**
     * finish() off the caller's thread, after any words still queued (so no part runs twice); [then] gets what's left,
     * what was done, and whether anything ran early at all, on that background thread.
     */
    fun finishLater(finalWords: String, then: (String, List<String>, Boolean) -> Unit) {
        inbox.execute {
            val acted = queued > 0
            val (rest, d) = try { finish(finalWords) } catch (_: Exception) { finalWords to emptyList() }
            then(rest, d, acted)
        }
    }

    /** The same, waiting for it (only from a background thread, e.g. Live's task thread). */
    fun finishInOrder(finalWords: String): Triple<String, List<String>, Boolean> = try {
        inbox.submit<Triple<String, List<String>, Boolean>> { val acted = queued > 0; val (r, d) = finish(finalWords); Triple(r, d, acted) }
            .get(40, TimeUnit.SECONDS)
    } catch (_: Exception) { Triple(finalWords, emptyList(), false) }

    private fun mediaPlaying(): Boolean = try { service.getSystemService(AudioManager::class.java)?.isMusicActive == true } catch (_: Exception) { false }

    private fun waitWorker() { try { worker.submit {}.get(30, TimeUnit.SECONDS) } catch (_: Exception) {} }

    private fun resetLocked() { queued = 0; fed = ""; fedAt = 0L; done.clear(); redo.clear() }

    /** The speech that was being acted on wasn't a request after all (ignored, or a turn without a task): forget it. */
    fun drop() = synchronized(lock) {
        if (queued == 0 && fed.isEmpty()) return@synchronized
        if (queued > 0) LogBus.log("While you talk: dropped (${done.size} step(s) had run)")
        waitWorker(); resetLocked()
    }

    /** Your words so far. Starts any newly finished safe part. */
    fun feed(soFar: String) = synchronized(lock) {
        if (!Prefs(service).actWhileTalking || Agent.get(service).running || Agent.halting) return@synchronized
        if (mediaPlaying()) return@synchronized
        val now = System.currentTimeMillis()
        // A different sentence (or one from long ago): start fresh, never mix two.
        if (fed.isNotEmpty() && (!ReactiveText.sameSentence(fed, soFar) || now - fedAt > 15_000)) { waitWorker(); resetLocked() }
        fed = soFar; fedAt = now
        val next = try { ReactiveText.runnable(soFar, queued) } catch (_: Exception) { emptyList() }
        for (part in next) {
            queued++
            worker.execute {
                val t0 = System.currentTimeMillis()
                val r = try { Agent.get(service).reactiveStep(service, part) } catch (e: Exception) { "failed: ${e.message}" }
                LogBus.log("While you talk [${System.currentTimeMillis() - t0} ms]: $part -> $r")
                if (r == null || r.startsWith("failed") || MultiText.failed(r)) redo.add(part) else done.add(r.trim().trimEnd('.'))
            }
        }
    }

    /**
     * You stopped talking: waits for the steps already started, then returns what's left to do ("" if nothing; parts that
     * didn't work come first, to be tried the normal way) and the results of what was done. If [finalWords] isn't the
     * sentence that was acted on, nothing is skipped: all of it is left to do.
     */
    fun finish(finalWords: String): Pair<String, List<String>> = synchronized(lock) {
        if (queued == 0) { resetLocked(); return@synchronized finalWords to emptyList() }
        waitWorker()
        if (!ReactiveText.sameSentence(fed, finalWords)) {
            LogBus.log("While you talk: the final words aren't the sentence acted on; nothing is skipped")
            val out = finalWords to done.toList()
            resetLocked(); return@synchronized out
        }
        val rest = (redo.toList() + listOfNotNull(ReactiveText.remaining(finalWords, queued).takeIf { it.isNotBlank() })).joinToString(" and ")
        val out = rest to done.toList()
        resetLocked()
        out
    }
}
