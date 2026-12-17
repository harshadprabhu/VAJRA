package com.vajra.agent

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * The on-device model (Gemma 4 E2B via Google's LiteRT-LM).
 * Runs fully offline once the model file is downloaded.
 */
object LocalModel {

    private const val FILE_NAME = "gemma-4-E2B-it.litertlm"
    private const val URL_STR =
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/$FILE_NAME"

    @Volatile
    private var engine: Engine? = null
    @Volatile
    var backendName: String = ""
        private set
    /** True when the model was loaded with image understanding. */
    @Volatile
    var hasVision = false
    /** The loaded model can listen to speech (Gemma 4 with its audio part). */
    @Volatile var hasAudio = false
        private set
    @Volatile
    var downloading = false
        private set

    fun modelFile(ctx: Context) = File(ctx.filesDir, FILE_NAME)
    private fun partFile(ctx: Context) = File(ctx.filesDir, "$FILE_NAME.part")

    fun isDownloaded(ctx: Context) = modelFile(ctx).exists()
    val isLoaded: Boolean get() = engine != null

    /**
     * Downloads the model (about 2.6 GB). Resumes if interrupted.
     * Blocking: call from a background thread.
     */
    fun download(ctx: Context, progress: (Long, Long) -> Unit) {
        if (isDownloaded(ctx)) return
        downloading = true
        try {
            val part = partFile(ctx)
            var done = if (part.exists()) part.length() else 0L
            var url = URL(URL_STR)
            var conn: HttpURLConnection
            // Follow redirects ourselves (Hugging Face redirects to a CDN).
            var hops = 0
            while (true) {
                conn = url.openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 30_000
                conn.readTimeout = 60_000
                if (done > 0) conn.setRequestProperty("Range", "bytes=$done-")
                val code = conn.responseCode
                if (code in 300..399 && hops < 5) {
                    url = URL(url, conn.getHeaderField("Location"))
                    conn.disconnect()
                    hops++
                    continue
                }
                if (code == 200 && done > 0) done = 0 // server ignored Range: start over
                if (code !in 200..299) {
                    throw RuntimeException("Download failed: HTTP $code")
                }
                break
            }
            val total = done + conn.contentLengthLong.coerceAtLeast(0)
            conn.inputStream.use { input ->
                FileOutputStream(part, done > 0).use { out ->
                    val buf = ByteArray(1 shl 16)
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - lastReport > 8_000_000) {
                            progress(done, total)
                            lastReport = done
                        }
                    }
                }
            }
            conn.disconnect()
            progress(done, total)
            if (!part.renameTo(modelFile(ctx))) throw RuntimeException("Could not save the model file")
        } finally {
            downloading = false
        }
    }

    fun delete(ctx: Context) {
        unload()
        modelFile(ctx).delete()
        partFile(ctx).delete()
    }

    /** Loads the model into memory (5-15 seconds). Tries GPU with vision first, then simpler setups. */
    @Synchronized
    fun load(ctx: Context) {
        if (engine != null) return
        val path = modelFile(ctx).path
        data class Attempt(val name: String, val main: () -> Backend, val vision: (() -> Backend)?, val audio: Boolean = false)
        val attempts = listOf(
            // With ears too: Gemma 4 understands speech, used as a second listen when the recogniser isn't sure.
            Attempt("GPU + vision + audio", { Backend.GPU() }, { Backend.GPU() }, audio = true),
            Attempt("CPU + vision + audio", { Backend.CPU() }, { Backend.GPU() }, audio = true),
            Attempt("GPU + vision", { Backend.GPU() }, { Backend.GPU() }),
            Attempt("CPU + vision", { Backend.CPU() }, { Backend.GPU() }),
            Attempt("CPU + vision (CPU)", { Backend.CPU() }, { Backend.CPU() }),
            Attempt("GPU", { Backend.GPU() }, null),
            Attempt("CPU", { Backend.CPU() }, null),
        )
        var lastError: Throwable? = null
        for (a in attempts) {
            try {
                val e = Engine(
                    EngineConfig(
                        modelPath = path,
                        backend = a.main(),
                        visionBackend = a.vision?.invoke(),
                        audioBackend = if (a.audio) Backend.CPU() else null,
                        maxNumTokens = 4096,
                        maxNumImages = if (a.vision != null) 1 else null,
                        cacheDir = ctx.cacheDir.path,
                    )
                )
                e.initialize()
                engine = e
                backendName = a.name
                hasVision = a.vision != null
                hasAudio = a.audio
                return
            } catch (t: Throwable) {
                lastError = t
            }
        }
        throw RuntimeException("Could not load the on-device model: ${lastError?.message}")
    }

    @Synchronized
    fun unload() {
        try {
            engine?.close()
        } catch (_: Throwable) {
        }
        engine = null
        backendName = ""
        hasVision = false
        hasAudio = false
    }

    /**
     * One stateless request: system instruction + user message (+ optional image) -> reply text.
     * The image is ignored if the model was loaded without vision.
     */
    fun chat(system: String, user: String, imagePath: String? = null, maxTokens: Int = 300): String {
        val e = engine ?: throw IllegalStateException("On-device model not loaded")
        val sampler = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2)
        val conversation = try {
            e.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = sampler,
                    maxOutputToken = maxTokens,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                )
            )
        } catch (_: Throwable) {
            // Some models reject the thinking setting; retry without it.
            e.createConversation(
                ConversationConfig(systemInstruction = Contents.of(system), samplerConfig = sampler)
            )
        }
        val message = if (imagePath != null && hasVision) {
            Contents.of(Content.ImageFile(imagePath), Content.Text(user))
        } else {
            Contents.of(user)
        }
        conversation.use { return it.sendMessage(message).toString() }
    }

    /**
     * Writes down what was said in a short voice clip (WAV, 16 kHz mono). [names] are apps and people
     * the speaker is likely to mention, so they're spelled the way the phone knows them.
     */
    fun transcribe(wav: ByteArray, names: List<String>): String {
        val e = engine ?: throw IllegalStateException("On-device model not loaded")
        if (!hasAudio) throw IllegalStateException("The on-device model was loaded without audio")
        val conversation = e.createConversation(ConversationConfig(
            systemInstruction = Contents.of("You write down short spoken phone commands exactly."),
            samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 0.0)))
        val prompt = "Transcribe the following speech segment in English into English text. The speaker is in India and may mix " +
            "in Hindi words: write those in Latin letters (e.g. \"kholo\", \"karo\"). Names they may say: " +
            names.take(80).joinToString(", ") + ". Only output the transcription, with no newlines."
        conversation.use { return it.sendMessage(Contents.of(Content.AudioBytes(wav), Content.Text(prompt))).toString().trim().trim('"') }
    }

    /**
     * Like chat(), but hands over the text WHILE it is being written (onText gets each new piece),
     * so Vajra can act on the first step before the model has finished planning the rest.
     * Blocks until the model is done; returns the full text.
     */
    fun stream(system: String, user: String, maxTokens: Int = 220, onText: (String) -> Unit): String {
        val e = engine ?: throw IllegalStateException("On-device model not loaded")
        val sampler = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2)
        val conversation = try {
            e.createConversation(ConversationConfig(systemInstruction = Contents.of(system), samplerConfig = sampler,
                maxOutputToken = maxTokens, thinkingConfig = ThinkingConfig(enableThinking = false)))
        } catch (_: Throwable) {
            e.createConversation(ConversationConfig(systemInstruction = Contents.of(system), samplerConfig = sampler))
        }
        val full = StringBuilder()
        val done = java.util.concurrent.CountDownLatch(1)
        var failure: Throwable? = null
        conversation.use { conv ->
            conv.sendMessageAsync(Contents.of(user), object : com.google.ai.edge.litertlm.MessageCallback {
                override fun onMessage(message: com.google.ai.edge.litertlm.Message) {
                    val t = message.toString()
                    // Some versions send the text so far, others only the new piece.
                    val piece = if (full.isNotEmpty() && t.startsWith(full)) t.substring(full.length) else t
                    if (piece.isNotEmpty()) { full.append(piece); onText(piece) }
                }
                override fun onDone() { done.countDown() }
                override fun onError(throwable: Throwable) { failure = throwable; done.countDown() }
            })
            done.await(60, java.util.concurrent.TimeUnit.SECONDS)
        }
        failure?.let { throw it }
        return full.toString()
    }
}
