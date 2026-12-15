package com.vajra.agent

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import androidx.core.content.FileProvider
import java.io.File
import java.net.URLEncoder

/**
 * Built-in skills: reliable shortcuts for jobs that are slow or error-prone
 * when done tap by tap. Each returns a result line, or null if the command
 * isn't for that skill. Everything here runs on the phone.
 */
class Skills(private val context: Context, private val log: (String) -> Unit) {

    fun tryRun(service: VajraService, command: String): String? {
        val c = command.trim().trimEnd('.', '!', '?')
        return lens(service, c) ?: diagram(service, c) ?: message(service, c)
    }

    // ---------------- Google Lens ----------------

    private val lensPattern = Regex(
        "\\b(?:google )?lens\\b|^(?:search|look up|find)(?: for)? (?:this|the|what's on (?:the|my) screen)" +
            "(?: (?:photo|image|picture|pic|screen|thing|product|item))?(?: on| with| using| in)? google|" +
            "^what(?:'s| is) (?:this|that|on (?:the|my) screen)$|^identify (?:this|that)",
        RegexOption.IGNORE_CASE
    )

    private fun lens(service: VajraService, c: String): String? {
        if (!lensPattern.containsMatchIn(c)) return null
        log("Skill: Google Lens")
        val shot = capture(service, "lens.jpg", 1600) ?: return "Couldn't capture the screen (needs Android 11+)."
        val uri = shareUri(shot)
        val base = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // Google Lens lives inside the Google app; the standalone Lens app is a fallback.
        for (pkg in listOf("com.google.android.googlequicksearchbox", "com.google.ar.lens")) {
            val i = Intent(base).setPackage(pkg)
            if (i.resolveActivity(context.packageManager) != null) {
                return try {
                    context.startActivity(i)
                    "Sent the screen to Google Lens."
                } catch (e: ActivityNotFoundException) {
                    continue
                }
            }
        }
        context.startActivity(Intent.createChooser(base, "Search with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return "Google Lens isn't installed; pick an app to search the image with."
    }

    // ---------------- Diagram -> digital copy ----------------

    private val diagramPattern = Regex(
        "digital (?:copy|version)|digiti[sz]e|redraw|re-draw|recreate|convert (?:this|the|it).*(?:diagram|chart|flow)|" +
            "(?:diagram|flowchart|flow chart|chart|sketch|drawing).*(?:digital|editable|clean)|" +
            "copy (?:this|the) (?:diagram|chart|flowchart)",
        RegexOption.IGNORE_CASE
    )

    private fun diagram(service: VajraService, c: String): String? {
        if (!diagramPattern.containsMatchIn(c)) return null
        log("Skill: diagram to digital copy")
        if (!LocalModel.isDownloaded(context)) return "Download the on-device model first (Vajra settings)."
        ensureLoaded(service)
        if (!LocalModel.hasVision) return "The on-device model loaded without image support on this phone."
        val shot = capture(service, "diagram.jpg", 1280) ?: return "Couldn't capture the screen (needs Android 11+)."
        service.setStatus("Reading the diagram...")
        val reply = LocalModel.chat(DIAGRAM_PROMPT, "Convert the diagram in this image to Mermaid.", shot, maxTokens = 1500)
        val code = cleanMermaid(reply)
        if (code.isBlank()) return "Couldn't find a diagram on the screen. Open the photo full screen and try again."
        context.startActivity(
            Intent(context, DiagramActivity::class.java)
                .putExtra(DiagramActivity.EXTRA_CODE, code)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return "Made a digital copy. You can edit, save or share it."
    }

    private fun cleanMermaid(reply: String): String {
        var t = reply.trim()
        Regex("```(?:mermaid)?\\s*([\\s\\S]*?)```").find(t)?.let { t = it.groupValues[1].trim() }
        val start = Regex("^(?:flowchart|graph|sequenceDiagram|classDiagram|stateDiagram|erDiagram|mindmap|gantt|pie|journey|timeline)",
            RegexOption.MULTILINE).find(t)
        return if (start != null) t.substring(start.range.first).trim() else ""
    }

    // ---------------- Messages (WhatsApp / SMS) ----------------

    private val verb =
        "(?:(?:write|send|drop|compose|type)(?: a| an)?(?: quick| short)? (?:message|msg|text|note|whatsapp|whatsapp message|sms)" +
            "(?: to| for)?|message|text|msg|whatsapp|ping|tell|ask|remind)"
    private val channelWord = "(?:whatsapp|sms|text|messages?)"
    // Words that end a name and start what to say: "...to Harshad Prabhu about the dinner tomorrow"
    private val joiner = "(?:about|regarding|re|that|if|whether|saying|to say|to ask|asking|telling|for|to|:|,)"
    private val withChannel = Regex(
        "^$verb (.+?) (?:on|via|through|over|by|in) ($channelWord)\\b(?:\\s*$joiner)?\\s*(.*)$",
        RegexOption.IGNORE_CASE
    )
    private val noChannel = Regex(
        "^$verb (.+?)(?:\\s*,\\s*|\\s+)($joiner)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )
    private val keepJoiner = setOf("about", "regarding", "re", "if", "whether", "asking", "to ask")
    private val oneWordName = Regex("^$verb ([\\p{L}.']+)[,:]?\\s+(.+)$", RegexOption.IGNORE_CASE)

    private fun message(service: VajraService, c: String): String? {
        var name: String
        var channel = "whatsapp"
        var what: String
        // A channel at the very end ("...at 5 on whatsapp") must not swallow the text into the name.
        val m1 = withChannel.matchEntire(c)?.takeIf {
            val n = it.groupValues[1]
            n.split(" ").size <= 4 && !Regex("\\s($joiner)\\s", RegexOption.IGNORE_CASE).containsMatchIn(" $n ")
        }
        val m2 = if (m1 == null) noChannel.matchEntire(c) else null
        val m3 = if (m1 == null && m2 == null) oneWordName.matchEntire(c) else null
        when {
            m1 != null -> { name = m1.groupValues[1]; channel = m1.groupValues[2].lowercase(); what = m1.groupValues[3] }
            m2 != null -> {
                name = m2.groupValues[1]
                val j = m2.groupValues[2].lowercase()
                what = if (j in keepJoiner) "$j ${m2.groupValues[3]}" else m2.groupValues[3]
            }
            m3 != null -> { name = m3.groupValues[1]; what = m3.groupValues[2] }
            else -> return null
        }
        if (channel.startsWith("message") || channel == "text") channel = "sms"
        name = name.removePrefix("to ").trim().trim(',')
        if (name.lowercase() in NOT_NAMES || name.split(" ").size > 4) return null
        // The text may also say the channel: "...about dinner on whatsapp"
        Regex("\\s+(?:on|via|over) ($channelWord)$", RegexOption.IGNORE_CASE).find(what)?.let {
            channel = if (it.groupValues[1].lowercase() == "whatsapp") "whatsapp" else "sms"
            what = what.removeRange(it.range)
        }
        if (what.isBlank()) what = "say hi"
        log("Skill: message \"$name\" on $channel about: $what")

        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "Allow Contacts access in the Vajra app so I can find $name."
        }
        val contact = findContact(name) ?: return "I couldn't find \"$name\" in your contacts."
        service.setStatus("Writing the message...")
        val drafted = draft(service, contact.first, what)

        // Show the message so it can be checked and edited before anything is sent.
        val text = service.askConfirmText(
            "Send to ${contact.first} (${contact.second}) on ${if (channel == "whatsapp") "WhatsApp" else "SMS"}:",
            drafted
        ) ?: return "Cancelled: message not sent."
        if (text.isBlank()) return "Cancelled: the message was empty."

        val number = normalise(contact.second)
        if (channel == "whatsapp") {
            val url = "https://api.whatsapp.com/send?phone=$number&text=" + URLEncoder.encode(text, "UTF-8")
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
                Intent(i).setPackage(it).resolveActivity(context.packageManager) != null
            } ?: return "WhatsApp isn't installed."
            context.startActivity(i.setPackage(pkg))
        } else {
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${contact.second}"))
                .putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        }
        // The chat opens with the message typed in; press its Send button.
        repeat(6) {
            Thread.sleep(1000)
            if (service.clickByLabel(Regex("^(?:send|send message|send sms)$", RegexOption.IGNORE_CASE))) {
                return "Sent to ${contact.first}: \"$text\""
            }
        }
        return "Opened the chat with the message ready. Tap Send to finish."
    }

    /** Best contact match for a spoken name: (display name, phone number). */
    private fun findContact(name: String): Pair<String, String>? {
        val wanted = name.lowercase().trim()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.STARRED,
            ContactsContract.CommonDataKinds.Phone.TIMES_CONTACTED,
        )
        val found = ArrayList<Triple<String, String, Int>>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI, projection,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?", arrayOf("%$wanted%"), null
        )?.use { cur ->
            while (cur.moveToNext()) {
                val display = cur.getString(0) ?: continue
                val number = cur.getString(1) ?: continue
                val d = display.lowercase()
                var score = 0
                if (d == wanted) score += 100
                if (d.split(" ").firstOrNull() == wanted) score += 50
                if (d.split(" ").contains(wanted)) score += 20
                score += cur.getInt(2) * 10 + minOf(cur.getInt(3), 9)
                found.add(Triple(display, number, score))
            }
        }
        return found.maxByOrNull { it.third }?.let { it.first to it.second }
    }

    /** International digits for WhatsApp links; assumes India (+91) for 10-digit numbers. */
    private fun normalise(number: String): String {
        var d = number.filter { it.isDigit() || it == '+' }
        if (d.startsWith("+")) return d.drop(1)
        d = d.trimStart('0')
        return if (d.length == 10) "91$d" else d
    }

    /**
     * Writes the actual message: "about the dinner tomorrow" ->
     * "Hey Harshad, are we still on for dinner tomorrow?". Uses the first name only.
     */
    private fun draft(service: VajraService, contactName: String, request: String): String {
        val first = contactName.split(" ").first()
        if (LocalModel.isDownloaded(context)) {
            try {
                ensureLoaded(service)
                val reply = LocalModel.chat(
                    DRAFT_PROMPT,
                    "Recipient's first name: $first\nWhat the owner wants: $request\nMessage:",
                    maxTokens = 120,
                ).trim().trim('"').lines().firstOrNull { it.isNotBlank() }?.trim()?.trim('"') ?: ""
                // Reject replies that are only a greeting or just repeat the name.
                val words = reply.replace(Regex("(?i)\\b(hey|hi|hello)\\b|$first|${Regex.escape(contactName)}"), "")
                    .split(Regex("\\W+")).filter { it.isNotBlank() }
                if (words.size >= 3 && reply.length <= 400) return reply
            } catch (_: Exception) {
            }
        }
        return fallbackDraft(first, request)
    }

    private fun fallbackDraft(first: String, request: String): String {
        var r = request.trim().trimEnd('.', '?', '!')
        val asking = Regex("^(?:if|whether|asking (?:if|whether)?)\\s+", RegexOption.IGNORE_CASE)
        val about = Regex("^(?:about|regarding|re)\\s+", RegexOption.IGNORE_CASE)
        return when {
            asking.containsMatchIn(r) -> {
                r = r.replace(asking, "")
                    .replace(Regex("^(?:he|she|they) (?:is|are)\\b", RegexOption.IGNORE_CASE), "are you")
                    .replace(Regex("^(?:he|she|they) (?:has|have)\\b", RegexOption.IGNORE_CASE), "have you")
                    .replace(Regex("^(?:he|she|they) (?:can|will|would)\\b", RegexOption.IGNORE_CASE)) { m ->
                        m.value.split(" ").last() + " you"
                    }
                "Hey $first, $r?"
            }
            about.containsMatchIn(r) -> "Hey $first, about ${r.replace(about, "")}: are we still on?"
            else -> "Hey $first, " + r.replace(Regex("^(?:that|to say)\\s+", RegexOption.IGNORE_CASE), "")
        }
    }

    // ---------------- helpers ----------------

    private fun ensureLoaded(service: VajraService) {
        if (!LocalModel.isLoaded) {
            service.setStatus("Loading the on-device model...")
            LocalModel.load(context)
        }
    }

    /** Screenshot without Vajra's own panel in it. */
    private fun capture(service: VajraService, name: String, maxSide: Int): String? {
        service.hideOverlay()
        Thread.sleep(450)
        val path = service.screenshotToFile(name, maxSide)
        service.setStatus("Working...")
        return path
    }

    private fun shareUri(path: String): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))

    companion object {
        private val NOT_NAMES = setOf(
            "me", "us", "him", "her", "them", "it", "google", "vajra", "everyone", "someone", "the", "a",
        )

        private val DIAGRAM_PROMPT = """
You convert photos and screenshots of diagrams into Mermaid code.
- Use "flowchart TD" for boxes and arrows (use LR if the diagram clearly flows left to right).
- Copy every box's text exactly. Give each box a short id, e.g. A["Order placed"].
- Draw every arrow; put arrow labels as A -->|yes| B.
- Use {"..."} for decision diamonds and (["..."]) for rounded start/end shapes.
- If it is a sequence, mind map, timeline or org chart, use that Mermaid type instead.
Output only the Mermaid code, nothing else.
""".trimIndent()

        private val DRAFT_PROMPT = """
You write the chat message that the phone's owner will send to a friend or colleague.
Write in the owner's voice (first person), natural and casual, one or two short sentences.
Use only the recipient's first name. Make it a complete message about the topic, not just a greeting.
Turn requests into direct messages. Examples:
- Recipient Andy, wants: if he is up for dinner at 8 PM -> Hey Andy, are you up for dinner at 8 PM?
- Recipient Harshad, wants: about the dinner tomorrow -> Hey Harshad, are we still on for dinner tomorrow?
- Recipient Mom, wants: I'll be late -> Hi Mom, I'll be home a bit late today.
- Recipient Riya, wants: to send the report by 5 -> Hey Riya, could you send the report by 5?
Do not invent times, places or facts that were not given. No quotes, no emojis, no sign-off.
Output only the message.
""".trimIndent()
    }
}
