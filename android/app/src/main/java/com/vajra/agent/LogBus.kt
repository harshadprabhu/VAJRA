package com.vajra.agent

import android.os.Handler
import android.os.Looper

/** One shared log: the agent writes to it, the app screen and the overlay read it. */
object LogBus {
    private val main = Handler(Looper.getMainLooper())
    private val lines = ArrayDeque<String>()
    private val listeners = mutableSetOf<(String) -> Unit>()

    private val times = ArrayDeque<Long>()
    private val fmt = java.text.SimpleDateFormat("HH:mm:ss.SSS", java.util.Locale.US)

    /** The log with a time on every line, for "Share debug log" and the tests (speed hunting). */
    @Synchronized
    fun timed(): List<String> = lines.zip(times).map { (l, t) -> fmt.format(java.util.Date(t)) + "  " + l }

    @Synchronized
    fun log(line: String) {
        times.addLast(System.currentTimeMillis())
        while (times.size > 1500) times.removeFirst()
        lines.addLast(line)
        while (lines.size > 1500) lines.removeFirst()
        val copy = listeners.toList()
        main.post { copy.forEach { it(line) } }
    }

    @Synchronized
    fun all(): List<String> = lines.toList()

    /** Lines logged after [since] (ms), each with its time (for the private log upload). */
    @Synchronized
    fun timedSince(since: Long): List<String> = lines.zip(times).filter { it.second > since }.map { (l, t) -> fmt.format(java.util.Date(t)) + "  " + l }

    @Synchronized
    fun clear() { lines.clear(); times.clear() }

    @Synchronized
    fun listen(l: (String) -> Unit) { listeners.add(l) }

    @Synchronized
    fun unlisten(l: (String) -> Unit) { listeners.remove(l) }
}
