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

    /** [yours] = your own words when the voice model retold the request (Vajra Live): their names and text win. */
    fun tryRun(service: VajraService, command: String, yours: String = ""): String? {
        val cmd = Rules.skill(command) ?: return null
        return when (cmd.kind) {
            "lens" -> lens(service)
            "diagram" -> diagram(service)
            "message" -> {
                val own = yours.takeIf { it.isNotBlank() }?.let { Rules.skill(Lang.normalise(it)) }?.takeIf { it.kind == "message" }
                val c = own ?: cmd
                // Names heard both ways are tried; the one that fits a saved contact best is used.
                val alts = listOfNotNull(cmd["name"].takeIf { own != null && it.isNotBlank() })
                // Two-word names: "message harshad prabhu" -> the contact "Harshad Prabhu", not "Harshad" + text.
                val two = c["name2"].takeIf { it.isNotBlank() }?.let { n -> findContact(n)?.takeIf { RecipientText.exact(n, it.first) } }
                if (two != null) message(service, c["name2"], c["channel"], c["what2"], alts)
                else message(service, c["name"], c["channel"], c["what"], alts)
            }
            else -> null
        }
    }

    // ---------------- Google Lens ----------------

    private fun lens(service: VajraService): String {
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

    private fun diagram(service: VajraService): String {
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

    /** Sends [text] to [person] (all the safety checks of a message: the person said back if not sure, chat title checked). */
    fun sendMessage(service: VajraService, person: String, channel: String, text: String, literal: Boolean): String =
        message(service, person, channel, text, forceLiteral = literal)

    private fun message(service: VajraService, name: String, channel: String, what: String, alts: List<String> = emptyList(), forceLiteral: Boolean? = null): String {
        log("Skill: message \"$name\" on $channel about: $what")

        // A number said as the recipient ("send sms to 98765 43210") needs no contact.
        val digitsOnly = name.replace(Regex("[\\s()-]"), "")
        val byNumber = Regex("^\\+?\\d{3,15}$").matches(digitsOnly)
        if (!byNumber && context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return "Allow Contacts access in the Vajra app so I can find $name."
        }
        val channelName = if (channel == "whatsapp") "WhatsApp" else "SMS"
        val contact = if (byNumber) digitsOnly to digitsOnly else {
            // Never a silent guess: a name that isn't exactly one saved person is said back and needs your yes.
            val book = allContacts()
            val picks = (listOf(name) + alts).distinct().mapNotNull { n -> RecipientText.pick(n, book.map { it.second })?.let { n to it } }
            val (heardAs, p) = picks.firstOrNull { it.second.sure } ?: picks.maxByOrNull { RecipientText.score(it.first, it.second.best) }
                ?: return "I couldn't find \"$name\" in your contacts. Say the name as it's saved."
            log("Recipient: \"$heardAs\" -> ${p.best}" + (if (p.sure) "" else " (not sure" + (if (p.others.isNotEmpty()) "; also ${p.others.joinToString()}" else "") + ")"))
            if (!p.sure && !service.askConfirm(RecipientText.question(p, channelName))) return "Not sent. Say the person's name as it's saved in your contacts."
            val number = book.firstOrNull { it.second.name.trim() == p.best }?.first ?: return "I couldn't find a number for ${p.best}."
            p.best to number
        }
        // Words you said are sent as you said them; only instructions ("ask if he's free",
        // "about the meeting", "say hi") are written into a message.
        val literal = forceLiteral ?: !Regex("^(?:if|whether|about|regarding|re|asking|to ask|ask|tell|say|saying|that (?:he|she|they|we)|to (?:say|tell|ask|bring|come|call|check|send|get|buy|meet))\\b",
            RegexOption.IGNORE_CASE).containsMatchIn(what.trim())
        val greetName = greetingName(contact.first, name)
        val drafted = if (literal) what.trim().replaceFirstChar { it.uppercase() } else {
            service.setStatus("Writing the message...")
            draft(service, greetName, what)
        }
        val text = if (Prefs(context).confirmSend) {
            service.askConfirmText(
                "Send to ${contact.first} (${contact.second}) on ${if (channel == "whatsapp") "WhatsApp" else "SMS"}:",
                drafted
            ) ?: return "Cancelled: message not sent."
        } else drafted
        if (text.isBlank()) return "Cancelled: the message was empty."
        service.setStatus("Sending to ${contact.first}: $text")

        val number = if (channel == "whatsapp") Contacts.whatsAppNumber(context, contact.first) ?: normalise(contact.second)
            else normalise(contact.second)
        if (channel == "whatsapp") {
            val url = "https://api.whatsapp.com/send?phone=$number&text=" + URLEncoder.encode(text, "UTF-8")
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull {
                Intent(i).setPackage(it).resolveActivity(context.packageManager) != null
            }
            if (pkg == null) {
                // No WhatsApp: send it as a text message instead of giving up.
                context.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${contact.second}")).putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } else context.startActivity(i.setPackage(pkg))
        } else {
            val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${contact.second}"))
                .putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        }
        // The chat opens with the message typed in; press its Send button.
        service.waitForSettle(2000, 300)
        if (channel == "whatsapp" && service.visibleNodes().any { Regex("isn't on whatsapp|not on whatsapp", RegexOption.IGNORE_CASE).containsMatchIn((it.text ?: "").toString()) }) {
            service.tapAnyLabel(listOf("cancel", "ok"), ocrFallback = false)
            return "Couldn't send: ${contact.first}'s number ${contact.second} isn't on WhatsApp."
        }
        // The chat that opened must be this person's before Send is pressed (a wrong number or a stale chat is never sent to).
        if (!byNumber && RecipientText.titleMatches(service.topTexts(), contact.first, contact.second) == false) {
            log("Not sent: the chat on screen (${service.topTexts().take(3).joinToString(" / ")}) isn't ${contact.first}")
            return "I didn't send it: the chat that opened isn't ${contact.first}. The message is typed there, not sent."
        }
        if (service.pressSend(8000L)) return "Sent to ${contact.first}: \"$text\""
        return "Opened the chat with the message ready, but I couldn't press Send."
    }

    /** Every saved phone number with its contact's name: (number, person). */
    private fun allContacts(): List<Pair<String, RecipientText.Person>> {
        val out = ArrayList<Pair<String, RecipientText.Person>>()
        context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.STARRED, ContactsContract.CommonDataKinds.Phone.TIMES_CONTACTED),
            null, null, ContactsContract.CommonDataKinds.Phone.STARRED + " DESC"
        )?.use { cur ->
            while (cur.moveToNext() && out.size < 5000) {
                val display = cur.getString(0) ?: continue
                val number = cur.getString(1) ?: continue
                out.add(number to RecipientText.Person(display, cur.getInt(2) == 1, cur.getInt(3)))
            }
        }
        return out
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
    /**
     * The name to greet someone by: the name you said if it's part of the contact
     * ("prajwal" in "NJL Prajwal Bakshi"), else the first word that isn't a tag like "NJL".
     */
    private fun greetingName(contactName: String, spoken: String): String {
        val words = contactName.split(Regex("\\s+")).filter { it.isNotBlank() }
        spoken.split(" ").firstOrNull { s -> words.any { it.equals(s, true) } }?.let { s ->
            return words.first { it.equals(s, true) }.lowercase().replaceFirstChar { it.uppercase() }
        }
        return words.firstOrNull { w -> !(w.length <= 4 && w == w.uppercase() && w.any { it.isLetter() }) && w.any { it.isLetter() } }
            ?: words.firstOrNull() ?: contactName
    }

    private fun draft(service: VajraService, contactName: String, request: String): String {
        val first = contactName.split(" ").first()
        // With a cloud AI connected, the fastest one writes it (seconds); the on-phone model (loading 2.6 GB first) is
        // only for when there's no internet AI (Harshad, Dec 19 2026: the phone model was slowing things down).
        val prefs = Prefs(context)
        if (prefs.isConfigured && prefs.mode != Prefs.MODE_LOCAL_ONLY) {
            try {
                val c = Conductor(context, prefs)
                val order = c.order(ConductorText.Job.QUICK, service.currentPackage())
                val reply = c.withFallback(order, service.currentPackage(), log) { p ->
                    LlmClient(prefs).chat(DRAFT_PROMPT, "Recipient's first name: $first\nWhat the owner wants: $request\nMessage:", provider = p, maxTokens = 120, fast = true)
                }.trim().trim('"').lines().firstOrNull { it.isNotBlank() }?.trim()?.trim('"') ?: ""
                if (reply.split(Regex("\\W+")).count { it.isNotBlank() } >= 3 && reply.length <= 400) return reply
            } catch (_: Exception) {}
        }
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
        Thread.sleep(200) // let the panel disappear before the screenshot
        val path = service.screenshotToFile(name, maxSide)
        service.setStatus("Working...")
        return path
    }

    private fun shareUri(path: String): Uri =
        FileProvider.getUriForFile(context, "${context.packageName}.files", File(path))

    companion object {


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
