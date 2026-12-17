package com.vajra.agent

import android.content.Context
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Swarm mode: every AI the person picked works on the job at the same time.
 *  - Planning: they race; the first to write a real step wins and Vajra starts doing it at once
 *    (the others are stopped). Speed of the fastest, and no single AI being down stops Vajra.
 *  - Long reading ("summarise this whole chat"): the text is split, each AI reads its share in
 *    parallel and writes notes, then one AI merges them. Much more text than any one AI handles fast.
 * The phone still does only one thing on screen at a time: the swarm is for thinking, not tapping.
 */
object Swarm {
    const val PHONE = "phone"

    fun label(m: String) = if (m == PHONE) "On-phone model (Gemma)" else Providers.label(m).substringBefore(" (")

    /** The AIs that will actually take part right now. */
    fun members(context: Context, prefs: Prefs): List<String> {
        val picked = prefs.swarmMembers
        val cloud = if (prefs.mode == Prefs.MODE_LOCAL_ONLY) emptyList()
            else Providers.ALL.filter { it in picked && prefs.readyFor(it) }
                .sortedBy { if (it == prefs.provider) 0 else 1 } // your main AI first
        val phone = PHONE in picked && prefs.mode != Prefs.MODE_SERVER_ONLY && LocalModel.isDownloaded(context)
        return if (phone) cloud + PHONE else cloud
    }

    /** True when swarm mode is on and at least two AIs can take part. */
    fun active(context: Context, prefs: Prefs) = prefs.swarm && members(context, prefs).size >= 2

    /**
     * Streams a plan from whichever AI is fastest. Blocks until the winner has finished.
     * Returns the winner's name. Throws only if every AI failed.
     */
    fun race(
        context: Context, prefs: Prefs, system: String, user: String, maxTokens: Int,
        onWinner: (String) -> Unit = {}, onText: (String) -> Unit,
    ): String {
        val members = members(context, prefs)
        val race = SwarmText.Race({ onWinner(label(it)) }, onText)
        val cancels = members.associateWith { LlmClient.Cancel() }
        val done = members.associateWith { CountDownLatch(1) }
        val errors = java.util.concurrent.ConcurrentHashMap<String, String>()
        val anyWinner = CountDownLatch(1)
        val allDone = CountDownLatch(members.size)
        for (m in members) Thread {
            try {
                val feed: (String) -> Unit = { piece ->
                    if (!race.feed(m, piece)) cancels.getValue(m).cancel()
                    if (race.winner != null) anyWinner.countDown()
                }
                if (m == PHONE) {
                    if (!LocalModel.isLoaded) LocalModel.load(context)
                    LocalModel.stream(system, user, minOf(maxTokens, 220), feed)
                } else LlmClient(prefs).stream(system, user, null, maxTokens, provider = m, cancel = cancels.getValue(m), fast = true, onText = feed)
                if (race.finished(m)) anyWinner.countDown()
            } catch (e: Exception) {
                if (!cancels.getValue(m).cancelled) errors[m] = e.message ?: "error"
            } finally {
                done.getValue(m).countDown()
                allDone.countDown()
            }
        }.apply { name = "swarm-$m" }.start()

        // Wait for someone to win, or for everyone to fail.
        val waiter = Thread { try { allDone.await(); anyWinner.countDown() } catch (_: InterruptedException) {} }.apply { isDaemon = true; start() }
        anyWinner.await(60, TimeUnit.SECONDS)
        waiter.interrupt()
        val w = race.winner ?: throw RuntimeException(
            "No AI in the swarm answered: " + errors.entries.joinToString("; ") { "${label(it.key)}: ${it.value.take(80)}" })
        members.filter { it != w }.forEach { cancels.getValue(it).cancel() }
        done.getValue(w).await(90, TimeUnit.SECONDS)
        errors[w]?.let { throw RuntimeException(it) }
        return label(w)
    }

    /**
     * Reads a long text with every AI at once and answers [question] about it.
     * [status] gets short progress notes for the bubble.
     */
    fun read(context: Context, prefs: Prefs, question: String, text: String, status: (String) -> Unit = {}): String {
        // The phone's model is slow on long text, so it joins only when no cloud AI is ready.
        val all = members(context, prefs)
        val members = all.filter { it != PHONE }.ifEmpty { all }
        if (members.isEmpty()) throw RuntimeException("Choose an AI in Vajra settings to read long text.")
        val size = if (members == listOf(PHONE)) 2500 else 5000
        val pieces = SwarmText.chunks(text, size).take(40)
        if (pieces.isEmpty()) return "There's no text to read."
        fun ask(m: String, system: String, user: String, max: Int): String =
            if (m == PHONE) { if (!LocalModel.isLoaded) LocalModel.load(context); LocalModel.chat(system, user, maxTokens = max) }
            else LlmClient(prefs).chat(system, user, provider = m, maxTokens = max, fast = true)

        if (pieces.size == 1) return ask(members.first(), SwarmText.mergePrompt(question).replace("Several AIs each read one part of a long text and wrote notes, in order. ", ""), pieces[0], 400).trim()

        status("${members.size} AIs reading ${pieces.size} parts...")
        val notes = arrayOfNulls<String>(pieces.size)
        val work = SwarmText.assign(pieces, members)
        val threads = work.map { (m, mine) ->
            Thread {
                for ((i, piece) in mine) {
                    notes[i] = try { ask(m, SwarmText.notePrompt(question, i + 1, pieces.size), piece, 300) }
                    catch (e: Exception) {
                        // Another AI takes over a failed part.
                        members.firstOrNull { it != m }?.let { other -> runCatching { ask(other, SwarmText.notePrompt(question, i + 1, pieces.size), piece, 300) }.getOrNull() }
                    }
                }
            }.apply { start() }
        }
        threads.forEach { it.join(120_000) }
        val got = notes.withIndex().filter { !it.value.isNullOrBlank() }
        if (got.isEmpty()) throw RuntimeException("The swarm couldn't read the text.")
        status("Putting it together...")
        val merged = got.joinToString("\n\n") { "Part ${it.index + 1}:\n${it.value!!.trim()}" }
        return ask(members.first(), SwarmText.mergePrompt(question), merged.take(30_000), 500).trim()
    }
}
