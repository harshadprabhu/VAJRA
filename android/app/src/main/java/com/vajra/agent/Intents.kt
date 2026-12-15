package com.vajra.agent

import org.json.JSONObject

/**
 * Instant understanding of everyday English commands, without asking a model.
 * "open WhatsApp and scroll down" -> [launch WhatsApp] [scroll down].
 * Anything not recognised here goes to the AI model.
 */
object Intents {

    /** Splits "open gallery and then show the first photo" into clauses. */
    fun clauses(command: String): List<String> =
        command.split(Regex("\\s*(?:,\\s*)?\\b(?:and then|then|and|after that)\\b\\s*", RegexOption.IGNORE_CASE))
            .map { it.trim().trim('.', '!', '?', ',') }
            .filter { it.isNotEmpty() }

    private val polite = Regex(
        "^(?:(?:hey |ok |okay )?vajra[, ]*)?(?:please |can you |could you |would you |kindly |just )*",
        RegexOption.IGNORE_CASE
    )
    private val trailingPolite = Regex("\\s*(?:please|for me|now|right now)$", RegexOption.IGNORE_CASE)

    private fun normalise(clause: String): String =
        clause.trim().replace(polite, "").replace(trailingPolite, "").trim().lowercase()

    private fun act(type: String, vararg kv: Pair<String, Any>): JSONObject =
        JSONObject().put("type", type).apply { kv.forEach { (k, v) -> put(k, v) } }

    /** Returns the action for a simple clause, or null if the model is needed. */
    fun parse(clause: String): JSONObject? {
        val c = normalise(clause)
        if (c.isEmpty()) return null

        // Back / home / recents / notifications / screenshot / lock
        if (Regex("^(?:go |press )?back(?: button)?$|^go to (?:the )?previous (?:screen|page)$").matches(c))
            return act("back")
        if (Regex("^(?:go |take me )?(?:to )?(?:the )?home(?: screen| page)?$|^minimi[sz]e(?: everything| all)?$").matches(c))
            return act("home")
        if (Regex("^(?:show |open )?(?:the )?recent(?:s| apps)?$").matches(c))
            return act("recents")
        if (Regex("^(?:show|open|pull down)(?: the| my)? notifications?(?: panel)?$").matches(c))
            return act("notifications")
        if (Regex("^(?:take|capture|grab)(?: a)? screen ?shot$").matches(c))
            return act("screenshot")
        if (Regex("^lock(?: the)?(?: phone| screen| device)?$").matches(c))
            return act("lock")

        // Close the current app: "close this", "close gallery", "exit", "quit the app"
        Regex("^(?:close|exit|quit|kill|shut)(?: down)?(?: the| this| that)?(?: (.+?))?$").matchEntire(c)?.let { m ->
            val what = m.groupValues[1].trim()
                .removeSuffix(" app").removeSuffix(" application").removeSuffix(" window").trim()
            val generic = what.isEmpty() || what in setOf("app", "application", "window", "it", "screen", "this", "page")
            return if (generic) act("close_app") else act("close_app", "app" to what)
        }

        // Scrolling
        Regex("^(?:scroll|swipe|go|move)(?: the page)? (up|down)(?: a bit| a little| more)?$").matchEntire(c)?.let {
            return act("scroll", "direction" to it.groupValues[1])
        }
        if (Regex("^(?:scroll |go )?(?:to )?(?:the )?bottom$").matches(c)) return act("scroll", "direction" to "down")
        if (Regex("^(?:scroll |go )?(?:to )?(?:the )?top$").matches(c)) return act("scroll", "direction" to "up")

        // Waiting
        Regex("^wait(?: for)? (\\d+)(?: seconds?| secs?)?$").matchEntire(c)?.let {
            return act("wait", "seconds" to it.groupValues[1].toInt())
        }

        // Opening apps: "open gallery", "launch the camera app", "start youtube"
        Regex("^(?:open|launch|start|run|go to|show me|show)(?: the| my)? (.+?)(?: app| application)?$").matchEntire(c)?.let {
            val app = it.groupValues[1].trim()
            // Only treat it as an app name if it is short and not a thing inside an app
            // ("open the first photo" must go to the model).
            if (app.split(" ").size <= 3 && !Regex("\\b(?:first|second|third|last|latest|photo|video|message|chat|email|file|link|tab|folder|item|one)\\b").containsMatchIn(app)) {
                return act("launch", "app" to (APP_ALIASES[app] ?: app))
            }
        }
        return null
    }

    /** Common spoken names mapped to the label Android shows. */
    private val APP_ALIASES = mapOf(
        "photos" to "Gallery", "pictures" to "Gallery", "photo gallery" to "Gallery",
        "browser" to "Chrome", "internet" to "Chrome", "google chrome" to "Chrome",
        "mail" to "Gmail", "email" to "Gmail", "e-mail" to "Gmail",
        "maps" to "Maps", "google maps" to "Maps",
        "settings" to "Settings", "phone settings" to "Settings",
        "dialer" to "Phone", "calls" to "Phone",
        "messages" to "Messages", "sms" to "Messages", "texts" to "Messages",
        "whatsapp" to "WhatsApp", "insta" to "Instagram", "yt" to "YouTube",
        "play store" to "Play Store", "camera" to "Camera", "calculator" to "Calculator",
        "clock" to "Clock", "calendar" to "Calendar", "files" to "My Files", "my files" to "My Files",
    )
}
