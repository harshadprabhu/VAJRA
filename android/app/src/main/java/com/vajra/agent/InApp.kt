package com.vajra.agent

/**
 * Instant actions INSIDE the app on screen, no AI needed: "tap continue", "search for lofi",
 * "play any video", "play arijit singh" (in YouTube/Spotify), "type hello", "enter my email ...".
 * Rules.inApp() decides what the command means; this only does it.
 * Returns what was done, or null so the command can go to other rules or the AI.
 */
object InApp {

    private fun re(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    /** Types [text] into the message box of the chat that is open and presses Send (the chat on screen is the person). */
    fun sendHere(service: VajraService, text: String): String {
        val box = service.findOrOpenField() ?: return "I don't see a message box here."
        val t = if (Prefs(service).confirmSend) service.askConfirmText("Send in this chat:", text) ?: return "Okay, not sent." else text
        service.typeInto(box, t, enter = false)
        return if (service.pressSend()) "Sent: $t" else "Typed it, but I couldn't press Send."
    }

    fun tryRun(service: VajraService, c: String): String? {
        val app = service.currentAppLabel()
        val cmd = Rules.inApp(c, Ctx(onHome = service.isOnHome(), app = if (service.onChooser()) "Open with" else app)) ?: return null
        return when (cmd.kind) {
            "secret_field" -> {
                // Passwords, PINs and OTPs are typed by the owner, never by Vajra.
                val box = service.findField(re("password|passcode|pin|otp|code"), password = true)
                    ?: service.findField(re("password|passcode|pin|otp|code"))
                box?.let { service.focusField(it) }
                if (box != null)
                    "I've put the cursor in the ${if (cmd["code"] == "true") "code" else "password"} box: type it yourself, then say \"continue\"."
                else "Type your password yourself, then say \"continue\". (For your safety I never type passwords, PINs or OTPs.)"
            }
            "login" -> service.tapAnyLabel(Rules.SYNONYMS.getValue("login"))?.let { "Tapped \"$it\"." }
                ?: "I don't see a login button here."
            // You asked to tap something: look for it like a person would, words on the screen included.
            // A screen still opening gets one short wait before scrolling; with a cloud AI connected, picture-only buttons
            // are left to the screen agent (it sees the screenshot) instead of a separate icon-naming AI call first.
            "tap" -> (service.tapAnyLabel(cmd["names"].split("|"))
                ?: run { service.waitForSettle(1200, 200); service.tapAnyLabel(cmd["names"].split("|"), ocrFallback = false) }
                ?: service.scrollAndTap(cmd["names"].split("|"))
                ?: service.tapSeenText(cmd["names"].split("|"))
                ?: (if (Prefs(service).isConfigured && cmd["strict"] == "true") null else IconReader.tap(service, cmd["names"].split("|"))))?.let { l -> "Tapped \"$l\"." }
                ?: if (cmd["strict"] == "true") null else "I don't see \"${cmd["what"]}\" on this screen."
            // e.g. "next" with no Next button: media "next song" can handle it
            "button" -> service.tapAnyLabel(cmd["names"].split("|"))?.let { "Tapped \"$it\"." }
            "play_first" -> service.tapFirstMedia()?.let { "Playing: $it" } ?: "I don't see a video to play here."
            "play_nth" -> service.tapMedia(cmd["n"].toInt())?.let { "Opened: $it" }
            "shutter" -> if (service.pressShutter(cmd["video"] == "true")) "Done." else null
            "type_send" -> sendHere(service, cmd["text"])
            "play_search" -> {
                if (!service.inAppSearch(cmd["q"])) return null
                service.waitForSettle(1500)
                service.tapFirstMedia()?.let { l -> "Playing: $l" } ?: "Searched $app for ${cmd["q"]}."
            }
            // The app's own search link when it has one (instant), else its search box.
            "app_search" -> if (Everyday(service) {}.deepSearch(app, cmd["q"]) != null || service.inAppSearch(cmd["q"]))
                "Searched $app for ${cmd["q"]}." else null
            "fill" -> {
                val box = service.findField(re(cmd["hint"])) ?: service.findOrOpenField() ?: return "I don't see a ${cmd["field"]} box here."
                service.typeInto(box, cmd["value"], enter = false)
                "Entered your ${cmd["field"]}."
            }
            "type" -> {
                // Types straight away into the box in focus (or the empty one, or opens the search bar).
                val box = service.findOrOpenField(cmd["box"].takeIf { it.isNotBlank() }?.let { b -> re(Regex.escape(b)) })
                    ?: return "I don't see a text box here."
                service.typeInto(box, cmd["text"], enter = cmd["enter"] == "true")
                "Typed it."
            }
            "pick_app" -> service.tapAnyLabel(listOf(cmd["name"]))?.let {
                service.waitForSettle(700, 150)
                if (service.onChooser()) service.tapAnyLabel(listOf("just once", "once", "only once"))
                "Opened with $it."
            }
            else -> null
        }
    }
}
