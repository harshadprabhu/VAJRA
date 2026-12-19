package com.vajra.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File

/**
 * Lets the automated emulator tests drive Vajra without a microphone.
 * Protected by the DUMP permission: only the adb shell (a computer plugged in with USB debugging,
 * or the test emulator) can send these. No app on a phone can, so it can't be used to control Vajra.
 *
 *   am broadcast -n com.vajra.agent/.TestReceiver -a com.vajra.agent.TEST_COMMAND --es cmd "open settings"
 *   am broadcast -n com.vajra.agent/.TestReceiver -a com.vajra.agent.TEST_CONFIG --es provider gemini --es key ... [--ez swarm true]
 *   am broadcast -n com.vajra.agent/.TestReceiver -a com.vajra.agent.TEST_DUMP   (log -> files/vajra-log.txt)
 */
class TestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = Prefs(context)
        when (intent.action) {
            "com.vajra.agent.TEST_COMMAND" -> {
                val cmd = intent.getStringExtra("cmd") ?: return
                Agent.get(context).start(cmd, goHome = intent.getBooleanExtra("home", false))
            }
            "com.vajra.agent.TEST_STOP" -> Agent.get(context).stop()
            // The emulator test answers a spoken question the way a person would ("yes"); it goes through the same voice
            // answer path, so a payment still needs the word "approve".
            "com.vajra.agent.TEST_ANSWER" -> {
                val said = intent.getStringExtra("said") ?: return
                android.os.Handler(android.os.Looper.getMainLooper()).post { VajraService.instance?.overlayOrNull()?.answerByVoice(said) }
            }
            // Long runs (1,000 scenarios): start each with an empty log (it keeps only 1,500 lines).
            "com.vajra.agent.TEST_CLEAR" -> LogBus.clear()
            // The exploration robot (emulator): --es apps "Settings,Clock,Contacts" maps each app's menus onto the app map.
            "com.vajra.agent.TEST_EXPLORE" -> {
                val s = VajraService.instance ?: return
                val apps = intent.getStringExtra("apps")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: return
                Thread {
                    for (a in apps) try { LogBus.log(Explorer.run(s, a) { LogBus.log(it) }) } catch (e: Exception) { LogBus.log("Explorer: $a failed: ${e.message}") }
                    LogBus.log("Explorer: finished")
                }.start()
            }
            "com.vajra.agent.TEST_CONFIG" -> {
                // Emulator tests stand in for the person reading the disclosure (only adb can send this: DUMP).
                if (intent.getBooleanExtra("agree", false)) prefs.accessConsent = Disclosure.VERSION
                // Pretend an AI has used today's free allowance (tests the relay to the next AI).
                intent.getStringExtra("out")?.let { p ->
                    if (p == "none") Providers.ALL.forEach { prefs.setOutUntil(it, 0L) } else prefs.setOutUntil(p, System.currentTimeMillis() + 3_600_000L)
                }
                intent.getStringExtra("provider")?.let { prefs.provider = it }
                intent.getStringExtra("key")?.let { prefs.setKeyFor(prefs.provider, it) }
                intent.getStringExtra("model")?.let { prefs.setModelFor(prefs.provider, it) }
                intent.getStringExtra("baseurl")?.let { prefs.baseUrl = it }
                intent.getStringExtra("mode")?.let { prefs.mode = it }
                if (intent.hasExtra("swarm")) prefs.swarm = intent.getBooleanExtra("swarm", false)
                intent.getStringExtra("members")?.let { prefs.swarmMembers = it.split(',').toSet() }
                LogBus.log("Test config: provider=${prefs.provider} ready=${prefs.isConfigured} mode=${prefs.mode} swarm=${prefs.swarm}")
            }
            "com.vajra.agent.TEST_DUMP" -> {
                val out = File(context.getExternalFilesDir(null), "vajra-log.txt")
                out.writeText(LogBus.all().joinToString("\n") + "\n")
                File(context.getExternalFilesDir(null), "vajra-log-timed.txt").writeText(LogBus.timed().joinToString("\n") + "\n")
                // What was learned in this run (names and messages are already blanks in these files) → the shared library.
                VajraService.instance?.let { AppMap.save(it) }
                for (name in listOf("paths.json", "path_stats.json", "appmap.tsv")) File(context.filesDir, name).takeIf { it.exists() }
                    ?.copyTo(File(context.getExternalFilesDir(null), name), overwrite = true)
                File(context.getExternalFilesDir(null), "vajra-state.txt").writeText(
                    "running=${Agent.get(context).running}\nservice=${VajraService.instance != null}\n")
            }
        }
    }
}
