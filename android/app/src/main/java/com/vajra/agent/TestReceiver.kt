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
            "com.vajra.agent.TEST_CONFIG" -> {
                intent.getStringExtra("provider")?.let { prefs.provider = it }
                intent.getStringExtra("key")?.let { prefs.setKeyFor(prefs.provider, it) }
                intent.getStringExtra("model")?.let { prefs.setModelFor(prefs.provider, it) }
                intent.getStringExtra("baseurl")?.let { prefs.baseUrl = it }
                intent.getStringExtra("mode")?.let { prefs.mode = it }
                if (intent.hasExtra("swarm")) prefs.swarm = intent.getBooleanExtra("swarm", false)
                intent.getStringExtra("members")?.let { prefs.swarmMembers = it.split(',').toSet() }
                LogBus.log("Test config: provider=${prefs.provider} ready=${prefs.isConfigured} mode=${prefs.mode} swarm=${prefs.swarm}")
            }
            // Say [text] with the phone's text-to-speech and feed that sound to Vajra's ears.
            "com.vajra.agent.TEST_SPEAK" -> {
                val text = intent.getStringExtra("text") ?: return
                val pending = goAsync()
                TestVoice.speak(context.applicationContext, text) { pcm ->
                    if (pcm != null) VajraService.instance?.testHear(pcm) else LogBus.log("Test: couldn't synthesise \"$text\"")
                    pending.finish()
                }
            }
            // As if the recogniser returned these guesses: --es hyps "open insta|open in star" --es conf "0.5,0.45"
            "com.vajra.agent.TEST_HEARD" -> {
                val hyps = intent.getStringExtra("hyps")?.split("|") ?: return
                val conf = intent.getStringExtra("conf")?.split(",")?.map { it.trim().toFloatOrNull() ?: -1f }
                VajraService.instance?.testGuesses(hyps.mapIndexed { i, h -> SpeechPick.Heard(h, conf?.getOrNull(i) ?: -1f) })
            }
            "com.vajra.agent.TEST_DUMP" -> {
                val out = File(context.getExternalFilesDir(null), "vajra-log.txt")
                out.writeText(LogBus.all().joinToString("\n") + "\n")
                File(context.getExternalFilesDir(null), "vajra-log-timed.txt").writeText(LogBus.timed().joinToString("\n") + "\n")
                File(context.getExternalFilesDir(null), "vajra-state.txt").writeText(
                    "running=${Agent.get(context).running}\nservice=${VajraService.instance != null}\n")
            }
        }
    }
}
