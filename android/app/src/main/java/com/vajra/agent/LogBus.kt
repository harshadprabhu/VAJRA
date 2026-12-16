package com.vajra.agent

import android.os.Handler
import android.os.Looper

/** One shared log: the agent writes to it, the app screen and the overlay read it. */
object LogBus {
    private val main = Handler(Looper.getMainLooper())
    private val lines = ArrayDeque<String>()
    private val listeners = mutableSetOf<(String) -> Unit>()

    @Synchronized
    fun log(line: String) {
        lines.addLast(line)
        while (lines.size > 1500) lines.removeFirst()
        val copy = listeners.toList()
        main.post { copy.forEach { it(line) } }
    }

    @Synchronized
    fun all(): List<String> = lines.toList()

    @Synchronized
    fun clear() = lines.clear()

    @Synchronized
    fun listen(l: (String) -> Unit) { listeners.add(l) }

    @Synchronized
    fun unlisten(l: (String) -> Unit) { listeners.remove(l) }
}
