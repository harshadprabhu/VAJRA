package com.vajra.agent

import android.content.Context
import android.os.Bundle
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Vajra's voice: speaks answers and results out loud (on-device text-to-speech). */
object Speaker {
    private var tts: TextToSpeech? = null
    @Volatile
    var speaking = false
        private set
    @Volatile
    var lastSpokeAt = 0L
        private set
    /** Called on start/stop so the microphone can pause and not hear Vajra itself. */
    var onSpeakingChanged: ((Boolean) -> Unit)? = null

    fun init(ctx: Context) {
        if (tts != null) return
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale("en", "IN")
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) { speaking = true; onSpeakingChanged?.invoke(true) }
                    override fun onDone(id: String?) { done() }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) { done() }
                    override fun onError(id: String?, errorCode: Int) { done() }
                })
            }
        }
    }

    private fun done() {
        speaking = false
        lastSpokeAt = System.currentTimeMillis()
        onSpeakingChanged?.invoke(false)
    }

    fun speak(text: String) {
        val clean = text.replace(Regex("\\((?:phone only|used the server)\\)"), "")
            .replace(Regex("^Question: "), "").trim()
        if (clean.isEmpty()) return
        tts?.speak(clean.take(600), TextToSpeech.QUEUE_FLUSH, Bundle(), "vajra-${System.nanoTime()}")
    }

    fun stop() { tts?.stop(); done() }

    fun shutdown() { tts?.shutdown(); tts = null }
}

/** Recent notifications seen by the accessibility service. Kept in memory only, never saved. */
object NotificationLog {
    data class Item(val app: String, val text: String, val time: Long)

    private val items = ArrayDeque<Item>()

    @Synchronized
    fun add(app: String, text: String) {
        if (text.isBlank()) return
        if (items.lastOrNull()?.let { it.app == app && it.text == text } == true) return
        items.addLast(Item(app, text.trim(), System.currentTimeMillis()))
        while (items.size > 60) items.removeFirst()
    }

    @Synchronized
    fun recent(withinMinutes: Int = 24 * 60): List<Item> {
        val cutoff = System.currentTimeMillis() - withinMinutes * 60_000L
        return items.filter { it.time >= cutoff }.reversed()
    }
}

/** Simple notes and named lists ("shopping list"), stored privately on the phone. */
class Notes(context: Context) {
    private val file = File(context.filesDir, "notes.json")

    private fun load(): JSONObject = try {
        if (file.exists()) JSONObject(file.readText()) else JSONObject()
    } catch (_: Exception) { JSONObject() }

    private fun save(o: JSONObject) = file.writeText(o.toString())

    fun add(list: String, item: String) {
        val o = load()
        val arr = o.optJSONArray(list) ?: JSONArray()
        arr.put(item)
        o.put(list, arr)
        save(o)
    }

    fun items(list: String): List<String> {
        val arr = load().optJSONArray(list) ?: return emptyList()
        return List(arr.length()) { arr.getString(it) }
    }

    fun remove(list: String, item: String): Boolean {
        val o = load()
        val arr = o.optJSONArray(list) ?: return false
        val kept = JSONArray()
        var removed = false
        for (i in 0 until arr.length()) {
            val v = arr.getString(i)
            if (!removed && v.equals(item, ignoreCase = true)) removed = true else kept.put(v)
        }
        o.put(list, kept); save(o)
        return removed
    }

    fun clear(list: String) { val o = load(); o.remove(list); save(o) }

    fun lists(): List<String> = load().keys().asSequence().toList()
}

/** Looks people up in the phone's contacts. */
object Contacts {
    data class Person(val name: String, val phone: String?, val email: String?)

    private fun score(display: String, wanted: String, starred: Int): Int {
        val d = display.lowercase()
        var s = 0
        if (d == wanted) s += 100
        if (d.split(" ").firstOrNull() == wanted) s += 50
        if (d.split(" ").contains(wanted)) s += 20
        if (d.startsWith(wanted)) s += 10
        return s + starred * 5
    }

    fun findPhone(ctx: Context, name: String): Person? {
        val wanted = name.lowercase().trim()
        var best: Pair<Person, Int>? = null
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.STARRED,
            ),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$wanted%"), null
        )?.use { c ->
            while (c.moveToNext()) {
                val d = c.getString(0) ?: continue
                val n = c.getString(1) ?: continue
                val s = score(d, wanted, c.getInt(2))
                if (best == null || s > best!!.second) best = Person(d, n, null) to s
            }
        }
        return best?.first
    }

    fun findEmail(ctx: Context, name: String): Person? {
        val wanted = name.lowercase().trim()
        var best: Pair<Person, Int>? = null
        ctx.contentResolver.query(
            ContactsContract.CommonDataKinds.Email.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY,
                ContactsContract.CommonDataKinds.Email.ADDRESS,
                ContactsContract.CommonDataKinds.Email.STARRED,
            ),
            "${ContactsContract.CommonDataKinds.Email.DISPLAY_NAME_PRIMARY} LIKE ?", arrayOf("%$wanted%"), null
        )?.use { c ->
            while (c.moveToNext()) {
                val d = c.getString(0) ?: continue
                val e = c.getString(1) ?: continue
                val s = score(d, wanted, c.getInt(2))
                if (best == null || s > best!!.second) best = Person(d, null, e) to s
            }
        }
        return best?.first
    }

    /** International digits for WhatsApp; assumes India (+91) for 10-digit numbers. */
    fun waNumber(number: String): String {
        var d = number.filter { it.isDigit() || it == '+' }
        if (d.startsWith("+")) return d.drop(1)
        d = d.trimStart('0')
        return if (d.length == 10) "91$d" else d
    }
}

/** A small calculator for spoken maths: "15% of 2340", "234 times 12", "(5+3)/2". */
object Calc {
    fun fromSpeech(text: String): Double? {
        var t = text.lowercase()
            .replace(Regex("^(?:what(?:'s| is)|calculate|compute|how much is|tell me)\\s+"), "")
            .replace(Regex("[?=]"), "").trim()
        Regex("^([\\d.,]+)\\s*(?:%|percent) of ([\\d.,]+)$").matchEntire(t)?.let {
            val a = it.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
            val b = it.groupValues[2].replace(",", "").toDoubleOrNull() ?: return null
            return a * b / 100
        }
        t = t.replace(",", "")
            .replace(Regex("\\b(?:plus|and)\\b"), "+").replace(Regex("\\bminus\\b"), "-")
            .replace(Regex("\\b(?:times|into|multiplied by|x)\\b"), "*")
            .replace(Regex("\\b(?:divided by|by|over)\\b"), "/")
            .replace(Regex("\\b(?:to the power of|power)\\b"), "^")
            .replace(Regex("\\bsquared\\b"), "^2")
            .replace("×", "*").replace("÷", "/")
        if (!Regex("^[\\d.+\\-*/^() ]+$").matches(t) || !Regex("\\d\\s*[+\\-*/^]\\s*[\\d(]").containsMatchIn(t)) return null
        return try { Parser(t.replace(" ", "")).parse() } catch (_: Exception) { null }
    }

    fun format(v: Double): String =
        if (v == Math.floor(v) && Math.abs(v) < 1e15) String.format(Locale.US, "%,d", v.toLong())
        else String.format(Locale.US, "%,.4f", v).trimEnd('0').trimEnd('.')

    private class Parser(val s: String) {
        var i = 0
        fun parse(): Double { val v = expr(); require(i == s.length); return v }
        fun expr(): Double {
            var v = term()
            while (i < s.length && (s[i] == '+' || s[i] == '-')) { val op = s[i++]; val r = term(); v = if (op == '+') v + r else v - r }
            return v
        }
        fun term(): Double {
            var v = factor()
            while (i < s.length && (s[i] == '*' || s[i] == '/')) { val op = s[i++]; val r = factor(); v = if (op == '*') v * r else v / r }
            return v
        }
        fun factor(): Double {
            var v = unary()
            if (i < s.length && s[i] == '^') { i++; v = Math.pow(v, factor()) }
            return v
        }
        fun unary(): Double = if (i < s.length && s[i] == '-') { i++; -unary() } else primary()
        fun primary(): Double {
            if (s[i] == '(') { i++; val v = expr(); require(s[i] == ')'); i++; return v }
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '.')) i++
            return s.substring(start, i).toDouble()
        }
    }
}
