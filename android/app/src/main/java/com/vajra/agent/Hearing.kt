package com.vajra.agent

/**
 * Decides what you said before Vajra acts on it.
 *  1. The recogniser's guesses are weighed (SpeechPick): known commands and your real app/contact names win.
 *  2. Not sure, and acting wrongly would matter (open, call, send...)? The on-phone Gemma model listens to
 *     the same recording and writes down what it heard; if that settles it, done.
 *  3. Still not sure: Gemma picks the likeliest guess using your apps and contacts as clues.
 *  4. No on-phone model: Vajra asks "Did you mean ...?" instead of guessing.
 */
object Hearing {
    fun decide(service: VajraService, hyps: List<SpeechPick.Heard>, wav: ByteArray?): String? {
        val t0 = System.currentTimeMillis()
        val names = VoiceIn.names(service, service.apps)
        val ctx = Ctx(onHome = service.isOnHome(), app = service.currentAppLabel())
        val understood: (String) -> Boolean = { t ->
            val plan = Router.plan(Lang.normalise(t), ctx)
            plan.isNotEmpty() && plan.none { it.startsWith("model") }
        }
        val gemmaEars = LocalModel.isLoaded && LocalModel.hasAudio && wav != null

        if (hyps.isEmpty()) {
            // The recogniser heard nothing usable, but there was speech: let Gemma listen.
            if (!gemmaEars) return null
            val t = listen(wav!!, names) ?: return null
            LogBus.log("Voice: recogniser heard nothing; Gemma heard \"$t\" (${System.currentTimeMillis() - t0} ms)")
            return t
        }
        val choice = SpeechPick.pick(hyps, names, understood) ?: return null
        val options = hyps.joinToString(" | ") { h -> h.text + (if (h.confidence >= 0) " (%.2f)".format(java.util.Locale.US, h.confidence) else "") }
        if (choice.sure || !SpeechPick.consequential(choice.text)) {
            if (hyps.size > 1 && choice.text != hyps[0].text) LogBus.log("Voice: chose \"${choice.text}\" over \"${hyps[0].text}\" (${choice.why})")
            return choice.text
        }
        LogBus.log("Voice: not sure between $options")

        // Second listen with the on-phone model.
        if (gemmaEars) {
            listen(wav!!, names)?.let { g ->
                val same = hyps.firstOrNull { norm(it.text) == norm(g) }
                LogBus.log("Voice: Gemma heard \"$g\" (${System.currentTimeMillis() - t0} ms)")
                if (same != null) return same.text
                if (understood(g)) return g
            }
        }
        // Gemma picks the likeliest guess, with your apps and contacts as clues.
        if (LocalModel.isLoaded) {
            try {
                val list = hyps.take(5).mapIndexed { i, h -> "${i + 1}. ${h.text}" }.joinToString("\n")
                val a = LocalModel.chat(
                    "A speech recogniser wasn't sure what a phone user said. Pick the option they most likely meant. " +
                        "Reply with the number only.",
                    "Options:\n$list\n\nApps on the phone: ${names.take(120).joinToString(", ")}", maxTokens = 4,
                )
                Regex("\\d").find(a)?.value?.toIntOrNull()?.let { n -> hyps.getOrNull(n - 1) }?.let {
                    LogBus.log("Voice: Gemma chose \"${it.text}\" (${System.currentTimeMillis() - t0} ms)")
                    return it.text
                }
            } catch (_: Exception) {}
        }
        // No on-phone model: ask rather than guess.
        return if (service.askConfirm("Did you mean \"${choice.text}\"?")) choice.text else {
            choice.runnerUp?.let { r -> if (service.askConfirm("\"$r\"?")) return r }
            null
        }
    }

    private fun listen(wav: ByteArray, names: List<String>): String? = try {
        LocalModel.transcribe(wav, names).takeIf { it.isNotBlank() && it.length < 200 }
    } catch (e: Exception) {
        LogBus.log("Voice: Gemma couldn't listen (${e.message})"); null
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")
}
