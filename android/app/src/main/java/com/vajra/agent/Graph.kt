package com.vajra.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.locks.ReentrantLock

/**
 * Runs a chained command as parallel jobs (see GraphText). Jobs that don't need the screen (Maps links,
 * contacts, AI-written messages) run at the same time, each written by a different AI where there are
 * several; jobs that need the screen take turns, because there is only one screen.
 */
class Graph(private val context: Context, private val prefs: Prefs, private val stopped: () -> Boolean, private val log: (String) -> Unit) {
    private val conductor = Conductor(context, prefs)
    private val screen = ReentrantLock()

    companion object {
        /** Worth splitting: something is sent/shared AND something else is asked for. */
        fun worthIt(command: String, clauses: Int): Boolean =
            Regex("\\b(?:send|share|forward|tell|message|text|whatsapp|sms|inform)\\b", RegexOption.IGNORE_CASE).containsMatchIn(command) &&
                (clauses > 1 || Regex("\\b(?:route|directions|location|link|address|plan|details)\\b", RegexOption.IGNORE_CASE).containsMatchIn(command))
    }

    /** Null: not split (the normal path runs). Otherwise the outcome for the user. */
    fun tryRun(service: VajraService, command: String): String? {
        if (prefs.mode == Prefs.MODE_LOCAL_ONLY) return null
        val app = service.currentPackage()
        val order = conductor.order(ConductorText.Job.QUICK, app)
        if (order.isEmpty()) return null
        val t0 = System.currentTimeMillis()
        service.setStatus("Splitting it into jobs...")
        val plan = StringBuilder()
        try {
            conductor.hedged(order, app, GraphText.PROMPT, command, null, 300, fast = true, log = log) { plan.append(it) }
        } catch (e: Exception) { return null }
        val nodes = GraphText.parse(plan.toString()) ?: run { log("Split: not split (${plan.toString().trim().take(40)})"); return null }
        log("Split in ${System.currentTimeMillis() - t0} ms: ${GraphText.describe(nodes)}")
        nodes.forEach { log("  ${it.id} = ${it.op} ${it.args}") }

        val results = ConcurrentHashMap<String, String>()
        val phones = ConcurrentHashMap<String, String>()
        val pool = Executors.newCachedThreadPool()
        val said = ArrayList<String>()
        var writers = 0
        try {
            for (wave in GraphText.waves(nodes)!!) {
                if (stopped()) return "Stopped by you."
                val jobs: List<Pair<GraphText.Node, Future<String>>> = wave.map { n ->
                    val writerNo = if (n.op == "write") writers++ else 0
                    n to pool.submit<String> { run(service, n, results, phones, writerNo, app) }
                }
                for ((n, f) in jobs) {
                    val out = try { f.get() } catch (e: java.util.concurrent.ExecutionException) { throw e.cause ?: e }
                    log("  ${n.id} done: ${out.take(80)}")
                    if (n.op in GraphText.SCREEN) said.add(out)
                }
            }
        } catch (e: Problem) {
            return e.message
        } catch (e: Exception) {
            log("Split failed: ${e.message}"); return null
        } finally { pool.shutdownNow() }
        log("Split: all done in ${System.currentTimeMillis() - t0} ms")
        return said.joinToString(" ").ifBlank { "Done." }
    }

    /** A job that can't be done; the reason is told to the user. */
    private class Problem(message: String) : RuntimeException(message)

    private fun run(service: VajraService, n: GraphText.Node, results: MutableMap<String, String>, phones: MutableMap<String, String>, writerNo: Int, app: String): String {
        val out: String = when (n.op) {
            "route" -> GraphText.routeUrl(n.args)
            "place" -> GraphText.placeUrl(n.args)
            "search" -> GraphText.searchUrl(n.args)
            "link" -> n.args.trim()
            "info" -> {
                // Live facts go to Perplexity when it's connected; otherwise the quickest AI answers.
                val order = (listOfNotNull(conductor.webAI()) + conductor.order(ConductorText.Job.QUICK, app)).distinct()
                val text = StringBuilder()
                conductor.hedged(order, app, "Answer in one or two short plain sentences, facts only, no citations.",
                    GraphText.fill(n.args, results), null, 200, fast = true, log = log) { text.append(it) }
                text.toString().replace(Regex("\\[\\d+]"), "").trim()
            }
            "contact" -> {
                // Not in the phone's contacts is fine for apps with their own names (Instagram, Slack...): the
                // name is used as said, and only WhatsApp/SMS need a number.
                val p = if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED)
                    Contacts.findPhone(context, n.args) else null
                p?.phone?.let { phones[n.id] = it }
                p?.name ?: n.args.trim()
            }
            "write" -> {
                // Several messages: each is written by a different AI, at the same time.
                val order = conductor.order(ConductorText.Job.QUICK, app)
                val rotated = if (order.size > 1) order.drop(writerNo % order.size) + order.take(writerNo % order.size) else order
                val sys = "Write only the message the user will send, ready to send: plain text, natural, short, in the user's voice. " +
                    "No quotes, no explanation. Include any link exactly as given."
                val text = StringBuilder()
                conductor.hedged(rotated, app, sys, GraphText.fill(n.args, results), null, 300, fast = true, log = log) { text.append(it) }
                text.toString().trim().trim('"')
            }
            "show" -> onScreen {
                val url = results[n.deps[0]] ?: throw Problem("Nothing to show.")
                service.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                "Showing it."
            }
            "send" -> onScreen { send(service, n, results, phones) }
            "do" -> onScreen {
                AgentLoop(context, prefs, stopped, log).run(service, GraphText.fill(n.args, results), arrayListOf()) ?: "I couldn't do: ${n.args}"
            }
            else -> throw Problem("Unknown job ${n.op}")
        }
        results[n.id] = out
        return out
    }

    /** One screen: jobs that use it take turns. */
    private fun <T> onScreen(block: () -> T): T { screen.lock(); try { return block() } finally { screen.unlock() } }

    private fun send(service: VajraService, n: GraphText.Node, results: Map<String, String>, phones: Map<String, String>): String {
        val (app, who, what) = GraphText.sendParts(n.args)
        val channel = when {
            app.contains("whatsapp") -> "whatsapp"
            Regex("^(?:sms|text|messages?|normal sms)$").matches(app) -> "sms"
            else -> app
        }
        val name = results[who] ?: throw Problem("I don't know who to send it to.")
        var text = results[what]?.takeIf { it.isNotBlank() } ?: throw Problem("The message came out empty.")
        if (prefs.confirmSend) text = service.askConfirmText("Send to $name on $app:", text) ?: return "Not sent."
        if (channel != "whatsapp" && channel != "sms") {
            // Any other app (Telegram, Instagram, Gmail, Slack...): the agent works that app's screen.
            return AgentLoop(context, prefs, stopped, log).run(service,
                "In $app, send this message to $name exactly as written, then stop: $text", arrayListOf()) ?: "I couldn't send it in $app."
        }
        val phone = phones[who] ?: throw Problem("I couldn't find a number for \"$name\" in your contacts.")
        service.setStatus("Sending to $name...")
        if (channel == "whatsapp") {
            val number = Contacts.whatsAppNumber(context, name) ?: Contacts.waNumber(phone)
            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$number&text=" + URLEncoder.encode(text, "UTF-8")))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { Intent(i).setPackage(it).resolveActivity(context.packageManager) != null }
                ?: throw Problem("WhatsApp isn't installed.")
            service.startActivity(i.setPackage(pkg))
        } else {
            service.startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$phone")).putExtra("sms_body", text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        service.waitForSettle(2000, 300)
        return if (service.pressSend(8000L)) "Sent to $name." else "The message to $name is ready; I couldn't press Send."
    }
}
