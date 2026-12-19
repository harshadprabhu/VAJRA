package com.vajra.agent

import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Acting while you talk (Harshad, Dec 19 2026: "while talking it acts simultaneously"): fed with your words as they come
 * in (Gemini Live's transcription, or the phone recogniser's partial results), it runs each finished, safe part of the
 * sentence at once, in order, on one worker (ReactiveText decides what may run). When you stop talking, finish() waits for
 * those steps and hands back what is left for the normal path, plus what was already done.
 */
class Reactive(private val service: VajraService) {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "vajra-reactive").apply { isDaemon = true } }
    @Volatile private var queued = 0
    private val done = Collections.synchronizedList(ArrayList<String>())
    private val redo = Collections.synchronizedList(ArrayList<String>()) // parts that ran but admitted they didn't work

    fun reset() { queued = 0; done.clear(); redo.clear() }

    /** Your words so far. Starts any newly finished safe part. */
    fun feed(soFar: String) {
        if (!Prefs(service).actWhileTalking || Agent.get(service).running || Agent.halting) return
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
     * didn't work come first, to be tried the normal way) and the results of what was done.
     */
    fun finish(finalWords: String): Pair<String, List<String>> {
        if (queued == 0) return finalWords to emptyList()
        try { worker.submit {}.get(30, TimeUnit.SECONDS) } catch (_: Exception) {}
        val rest = (redo.toList() + listOfNotNull(ReactiveText.remaining(finalWords, queued).takeIf { it.isNotBlank() })).joinToString(" and ")
        val out = rest to done.toList()
        reset()
        return out
    }

    val busy: Boolean get() = queued > 0
}
