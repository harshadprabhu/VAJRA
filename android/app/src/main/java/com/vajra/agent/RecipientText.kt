package com.vajra.agent

/**
 * Who a message goes to (pure, unit-tested in NluCorpus [recipient]).
 *
 * Harshad, Dec 19 2026: "I asked it to send a message to Rajwal; it sent it to someone random." The old match was a
 * database LIKE '%rajwal%' and the highest score won, so any contact containing the letters could be picked and nothing
 * was ever asked. Now every saved name is scored word by word, a near miss in spelling (speech heard "Rajwal" for
 * "Prajwal") still counts but is never "sure", and two people with the same first name are never guessed between:
 * Vajra says the name back and waits for a yes. After the chat opens, its title must show that person before Send.
 */
object RecipientText {
    data class Person(val name: String, val starred: Boolean = false, val times: Int = 0)
    /** [sure] = say no name back; otherwise confirm [best] by voice. [others] = other close names, for the question. */
    data class Pick(val best: String, val sure: Boolean, val others: List<String>)

    fun words(s: String): List<String> = s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

    fun dist(a: String, b: String): Int {
        if (a == b) return 0
        val prev = IntArray(b.length + 1) { it }
        val cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            System.arraycopy(cur, 0, prev, 0, cur.size)
        }
        return prev[b.length]
    }

    /** A spoken word that may be a mishearing of a saved one: one letter off (two for long names). Never for short words. */
    fun close(spoken: String, saved: String): Boolean {
        if (spoken.length < 4 || saved.length < 4) return false
        val d = dist(spoken, saved)
        return d <= 1 || (d == 2 && minOf(spoken.length, saved.length) >= 7)
    }

    /**
     * How well a saved contact name fits what was said: 0 = not this person. Every spoken word has to be found in the
     * name (exactly = 3, a near spelling = 1); the whole name said exactly scores most.
     */
    fun score(spoken: String, saved: String): Int {
        val s = words(spoken).filter { it !in FILLER }
        val c = words(saved)
        if (s.isEmpty() || c.isEmpty()) return 0
        if (s == c) return 100
        var total = 0
        for (w in s) {
            total += when {
                w in c -> 30
                c.any { close(w, it) } -> 10
                else -> return 0
            }
        }
        if (s.first() == c.first()) total += 5
        return total
    }

    /** All spoken words found exactly. */
    fun exact(spoken: String, saved: String): Boolean {
        val s = words(spoken).filter { it !in FILLER }; val c = words(saved)
        return s.isNotEmpty() && s.all { it in c }
    }

    fun pick(spoken: String, contacts: List<Person>): Pick? {
        val byName = contacts.groupBy { it.name.trim() }.map { (n, ps) -> Person(n, ps.any { it.starred }, ps.maxOf { it.times }) }
        val scored = byName.map { it to score(spoken, it.name) }.filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<Person, Int>> { it.second }.thenByDescending { it.first.starred }.thenByDescending { it.first.times })
        if (scored.isEmpty()) return null
        val (best, top) = scored.first()
        // Close rivals: the same score, or (when the best isn't the whole name) anything exact on the words said.
        val rivals = scored.drop(1).filter { it.second >= top - 5 }.map { it.first.name }
        val sure = (top == 100 || exact(spoken, best.name)) && rivals.isEmpty()
        return Pick(best.name, sure, rivals.take(3))
    }

    /** The question Vajra asks when it isn't sure. */
    fun question(p: Pick, channel: String): String =
        (if (p.others.isNotEmpty()) "I found ${(listOf(p.best) + p.others).joinToString(", ")}. " else "") +
            "Send it to ${p.best}${if (channel.isNotBlank()) " on $channel" else ""}?"

    /**
     * The chat that opened is this person's: a title line on top shares a word with the saved name (or a near spelling),
     * or shows the end of their number. [titles] = texts at the top of the screen. Unknown (no titles) = null.
     */
    fun titleMatches(titles: List<String>, name: String, number: String?): Boolean? {
        val t = titles.map { it.trim() }.filter { it.isNotEmpty() }
        if (t.isEmpty()) return null
        val nameWords = words(name).filter { it.length >= 3 }
        val digits = number?.filter { it.isDigit() }.orEmpty().takeLast(8)
        return t.any { line ->
            val lw = words(line)
            nameWords.any { n -> lw.any { it == n || close(it, n) } } ||
                (digits.length >= 6 && line.filter { it.isDigit() }.contains(digits))
        }
    }

    /**
     * Vajra Live hands over "task\n(Your exact words: "...")": the voice model's retelling plus what you said. Rules must
     * read the task alone (the note was being sent inside the message), and your own words where they say the same.
     */
    fun splitExact(command: String): Pair<String, String> {
        val m = EXACT.find(command) ?: return command to ""
        return command.substring(0, m.range.first).trim() to m.groupValues[1].trim()
    }
    private val EXACT = Regex("\\s*\\(Your exact words: \"(.*)\"\\)\\s*$", RegexOption.DOT_MATCHES_ALL)

    private val FILLER = setOf("to", "my", "the", "mr", "mrs", "ms", "ji", "bhai", "sir", "madam", "on", "whatsapp")
}
