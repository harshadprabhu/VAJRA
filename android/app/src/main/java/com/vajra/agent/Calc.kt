package com.vajra.agent

import java.util.Locale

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
