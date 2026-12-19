package com.vajra.agent

/**
 * What the private log upload may send (pure, unit-tested in NluCorpus [log]). Harshad asked (Dec 19 2026) for Vajra's log
 * to reach a place he can read, to see how it behaves on real phones. It goes only to HIS private repository, only when he
 * switches it on, and every line is cleaned first: no PINs, passwords, codes, card or account numbers, phone numbers, email
 * addresses or keys, and the words of messages are replaced by their length.
 */
object LogText {
    private val SECRETS = Regex("(?i)\\b(?:password|passcode|pin|otp|cvv|upi pin|one.?time code)\\b")
    private val KEYS = Regex("\\b(?:AIza[0-9A-Za-z_-]{20,}|sk-[A-Za-z0-9_-]{16,}|gsk_[A-Za-z0-9]{16,}|gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,}|xai-[A-Za-z0-9]{16,}|pplx-[A-Za-z0-9]{16,}|csk-[A-Za-z0-9]{16,})")
    private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val UPI = Regex("\\b[A-Za-z0-9._-]{2,}@[A-Za-z]{2,}\\b")
    /** 5+ digits in a row (phone, OTP, account, card), spaces and dashes allowed inside. */
    private val LONG_NUMBER = Regex("\\+?\\d(?:[ -]?\\d){4,}")
    /** The words of a message or of typed text: kept as their length only. */
    private val WORDS = listOf(
        Regex("(?i)(\\babout: )(.+)$"),
        Regex("(?i)(\\bSending to [^:]{1,40}: )(.+)$"),
        Regex("(?i)(\\bSent to [^:]{1,40}: )(.+)$"),
        Regex("(?i)(\\bwhat2?=)([^,)]+)"),
        Regex("(?i)(\\btext=)([^,)]+)"),
        Regex("(?i)(\\btype(?: #\\d+| @\"[^\"]*\")? \")([^\"]*)"),
        Regex("(?i)(\\bsaying )(.+)$"),
    )

    /** One log line as it may leave the phone, or null when the whole line must stay on the phone. */
    fun clean(line: String): String? {
        if (SECRETS.containsMatchIn(line)) return null
        var s = line
        for (r in WORDS) s = r.replace(s) { m -> m.groupValues[1] + "[" + m.groupValues[2].trim().length + " chars]" }
        s = KEYS.replace(s, "[key]")
        s = EMAIL.replace(s, "[email]")
        s = UPI.replace(s, "[upi]")
        s = LONG_NUMBER.replace(s, "[number]")
        return s
    }

    fun cleanAll(lines: List<String>): String = lines.mapNotNull { clean(it) }.joinToString("\n")

    /** "owner/name" as typed, or from a github.com link; null if it isn't one. */
    fun repo(s: String): String? {
        val t = s.trim().removeSuffix("/").removeSuffix(".git").substringAfter("github.com/")
        return t.takeIf { Regex("^[A-Za-z0-9-]{1,39}/[A-Za-z0-9._-]{1,100}$").matches(it) }
    }
}
