package com.vajra.agent

/**
 * Instant actions INSIDE the app on screen, no AI needed:
 * "tap continue", "click login", "search for lofi" (the app's own search),
 * "play any video", "play arijit singh" (in YouTube/Spotify), "type hello",
 * "enter my email harshad@...". Only used when an app is open (not the home screen).
 * Returns what was done, or null so the command can go to other rules or the AI.
 */
object InApp {

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    /** What people say -> the button labels apps actually use. */
    private val SYNONYMS = mapOf(
        "continue" to listOf("continue", "next", "proceed", "go", "ok", "done", "submit"),
        "next" to listOf("next", "continue", "proceed"),
        "proceed" to listOf("proceed", "continue", "next"),
        "submit" to listOf("submit", "done", "send", "continue"),
        "login" to listOf("log in", "login", "sign in", "signin", "continue"),
        "log in" to listOf("log in", "login", "sign in", "signin", "continue"),
        "sign in" to listOf("sign in", "log in", "login", "continue"),
        "sign up" to listOf("sign up", "register", "create account"),
        "ok" to listOf("ok", "okay", "got it", "done", "continue"),
        "okay" to listOf("ok", "okay", "got it", "done"),
        "accept" to listOf("accept", "agree", "i agree", "allow", "ok"),
        "agree" to listOf("agree", "i agree", "accept"),
        "allow" to listOf("allow", "while using the app", "only this time", "ok"),
        "skip" to listOf("skip", "not now", "later", "no thanks", "maybe later"),
        "close" to listOf("close", "dismiss", "cancel", "not now"),
        "cancel" to listOf("cancel", "close", "dismiss"),
        "verify" to listOf("verify", "submit", "continue"),
        "get otp" to listOf("get otp", "send otp", "request otp", "continue"),
        "resend" to listOf("resend", "resend otp", "send again"),
    )

    private val MUSIC_APPS = re("youtube|spotify|music|saavn|gaana|wynk|soundcloud|amazon\\.mp3")

    fun tryRun(service: VajraService, c: String): String? {
        if (service.isOnHome()) return null
        val app = service.currentAppLabel()

        // Passwords, PINs and OTPs are typed by the owner, never by Vajra.
        if (re("\\b(?:password|passcode|pass code|pin|otp|cvv|upi pin)\\b").containsMatchIn(c) &&
            re("^(?:type|enter|fill|put|write|input|use|my)\\b|\\b(?:type|enter|fill) (?:in )?(?:my |the )?(?:password|passcode|pin|otp)").containsMatchIn(c)
        ) {
            val box = service.findField(re("password|passcode|pin|otp|code"), password = true)
                ?: service.findField(re("password|passcode|pin|otp|code"))
            box?.let { service.focusField(it) }
            return if (box != null)
                "I've put the cursor in the ${if (re("otp|code").containsMatchIn(c)) "code" else "password"} box: type it yourself, then say \"continue\"."
            else "Type your password yourself, then say \"continue\". (For your safety I never type passwords, PINs or OTPs.)"
        }

        // "log in" / "sign in" on its own
        if (re("^(?:log ?in|sign ?in|login)(?: (?:now|to (?:my )?(?:account|app)))?$").matches(c)) {
            return service.tapAnyLabel(SYNONYMS.getValue("login"))?.let { "Tapped \"$it\"." }
                ?: "I don't see a login button here."
        }

        // "tap continue", "click on the login button", "press next", "select Camera"
        re("^(?:tap|click|press|hit|select|choose|touch|push)(?: on)?(?: the)? (.+?)(?: button| tab| icon| link| option| menu)?$").matchEntire(c)?.let {
            val what = it.groupValues[1].trim().lowercase()
            if (re("\\b(?:first|second|third|last|top)\\b").containsMatchIn(what) && re("video|song|result|item|post|photo|reel").containsMatchIn(what)) {
                return service.tapFirstMedia()?.let { l -> "Playing: $l" }
            }
            val names = SYNONYMS[what] ?: listOf(what)
            return service.tapAnyLabel(names)?.let { l -> "Tapped \"$l\"." }
                ?: if (names.size == 1) null else "I don't see \"$what\" on this screen."
        }

        // Single-word button commands: "continue", "next", "submit", "skip", "accept"...
        if (re("^(?:continue|proceed|submit|accept|agree|allow|skip|verify|get otp|resend|sign up|ok|okay|next|done)$").matches(c)) {
            val names = SYNONYMS[c.lowercase()] ?: listOf(c.lowercase())
            service.tapAnyLabel(names)?.let { return "Tapped \"$it\"." }
            return null // e.g. "next" with no Next button: media "next song" can handle it
        }

        // "play any video", "play the first video", "play something"
        if (re("^play (?:any|a|some|the first|first|the top|top|random|one|the latest|latest)? ?(?:video|song|track|clip|reel|episode|music)s?$|^play something$|^play (?:it|this|that)$").matches(c)) {
            return service.tapFirstMedia()?.let { "Playing: $it" } ?: "I don't see a video to play here."
        }

        // "play arijit singh" while in YouTube / Spotify: search in the app, then play the top result
        re("^play (.+)$").matchEntire(c)?.let {
            if (!MUSIC_APPS.containsMatchIn(app)) return@let
            val q = it.groupValues[1].replace(re("\\s+(?:on|in) (?:youtube|spotify|yt music|youtube music)$"), "")
            if (!service.inAppSearch(q)) return null
            service.waitForSettle(1500)
            return service.tapFirstMedia()?.let { l -> "Playing: $l" } ?: "Searched $app for $q."
        }

        // "search for lofi music" inside the open app (not a website search)
        re("^(?:search|look up|find)(?: for)? (.+?)(?: (?:here|in (?:this|the) app|in $app))?$").matchEntire(c)?.let {
            val q = it.groupValues[1]
            if (re(" (?:on|in) (?:google|amazon|flipkart|wikipedia|the web|maps)$|google lens|\\blens\\b|this (?:photo|image|screen)").containsMatchIn(c)) return null
            return if (service.inAppSearch(q)) "Searched $app for $q." else null
        }

        // "enter my email harshad@x.com", "type my phone number 98200..."
        re("^(?:type|write|enter|fill in|fill|put)(?: in)? (?:my |the )?(email|e-mail|email address|username|user name|user id|login id|phone number|phone|mobile number|mobile|number|name|full name|first name|last name|address|city|pincode|pin code)(?: (?:as|is|with|:))? (.+)$")
            .matchEntire(c)?.let {
                val field = it.groupValues[1].lowercase()
                val hint = when {
                    field.startsWith("e") -> "e-?mail"
                    field.contains("user") || field.contains("login") -> "user|login|e-?mail|phone|mobile"
                    field.contains("phone") || field.contains("mobile") || field == "number" -> "phone|mobile|number"
                    field.contains("pin") -> "pin ?code|postal|zip"
                    else -> Regex.escape(field.substringBefore(" "))
                }
                val box = service.findField(re(hint)) ?: service.findField() ?: return "I don't see a $field box here."
                service.typeInto(box, it.groupValues[2].trim(), enter = false)
                return "Entered your $field."
            }

        // "type hello world", "type hello in the message box"
        re("^(?:type|write|enter)(?: in)? (.+?)(?: (?:in|into) (?:the )?(.+?)(?: box| field)?)?$").matchEntire(c)?.let {
            val text = it.groupValues[1].trim().trim('"')
            val box = it.groupValues[2].takeIf { b -> b.isNotBlank() }?.let { b -> service.findField(re(Regex.escape(b))) }
                ?: service.findField() ?: return "I don't see a text box here."
            service.typeInto(box, text, enter = false)
            return "Typed it."
        }
        return null
    }
}
