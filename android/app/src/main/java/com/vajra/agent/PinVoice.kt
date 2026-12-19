package com.vajra.agent

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Saying your PIN aloud, for people who can't type it (Harshad, Dec 19 2026).
 * - Heard ONLY by the phone's own on-device recogniser: Gemini Live and AI ears are paused first, nothing is sent anywhere.
 * - Never logged, never saved, never shown to any AI (the agent is told only "your PIN was entered").
 * - The digits live in a char array that is wiped right after the keys are tapped.
 * - If this phone has no on-device recogniser, Vajra won't listen for a PIN at all and says so.
 */
object PinVoice {
    fun enter(service: VajraService, prefs: Prefs, log: (String) -> Unit): String {
        if (!prefs.voicePin) return "failed: this screen needs your PIN, and saying it aloud is switched off"
        if (Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(service))
            return "failed: this phone can't hear a PIN privately (no on-device speech recogniser), so I won't listen for it"
        val overlay = service.overlayOrNull()
        var wasListening = false
        val paused = CountDownLatch(1)
        service.onMain { wasListening = overlay?.pauseForPrivateSpeech() ?: false; paused.countDown() }
        paused.await(2, TimeUnit.SECONDS)
        try {
            Speaker.speak("Please say your PIN, one digit at a time. It stays on this phone, and make sure no one nearby can hear.")
            Thread.sleep(4500)
            var pin: CharArray? = null
            for (attempt in 1..2) {
                pin = hear(service) ?: if (attempt == 1) { Speaker.speak("I didn't catch four to six digits. Please say your PIN again."); Thread.sleep(3000); null } else null
                if (pin != null) break
            }
            pin ?: return "failed: I couldn't hear your PIN clearly. Nothing was entered."
            val keys = service.digitKeys()
            if (keys.size < 10) { pin.fill('0'); return "failed: I couldn't find the number pad" }
            for (c in pin) { keys[c]?.let { service.tapQuietly(it) }; Thread.sleep(180) }
            pin.fill('0') // wipe
            service.waitForSettle(400)
            service.submitKey()?.let { service.tapQuietly(it) }
            log("Entered your PIN by voice (not recorded)")
            Speaker.speak("PIN entered. I have not recorded your PIN, for your safety.")
            return "entered the PIN you said (not recorded)"
        } finally {
            service.onMain { overlay?.resumeAfterPrivateSpeech(wasListening) }
        }
    }

    /** One utterance through the on-device recogniser → digits, or null. The words never leave this function. */
    private fun hear(service: VajraService): CharArray? {
        var digits: CharArray? = null
        val latch = CountDownLatch(1)
        service.onMain {
            val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(service)
            r.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    val said = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    digits = Voice.digits(said)
                    r.destroy(); latch.countDown()
                }
                override fun onError(error: Int) { r.destroy(); latch.countDown() }
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(partialResults: Bundle?) {}
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            })
        }
        latch.await(15, TimeUnit.SECONDS)
        return digits
    }
}
