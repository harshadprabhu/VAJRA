package com.vajra.agent

import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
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

    /** Loads the model into memory (5-15 seconds). Tries the GPU, then the CPU. */
    @Synchronized
    fun load(ctx: Context) {
        if (engine != null) return
        val path = modelFile(ctx).path
        val attempts = listOf<Pair<String, Backend>>("GPU" to Backend.GPU(), "CPU" to Backend.CPU())
        var lastError: Throwable? = null
        for ((name, backend) in attempts) {
            try {
                val e = Engine(
                    EngineConfig(
                        modelPath = path,
                        backend = backend,
                        maxNumTokens = 4096,
                        cacheDir = ctx.cacheDir.path,
                    )
                )
                e.initialize()
                engine = e
                backendName = name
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
    }

    /** One stateless request: system instruction + user message -> reply text. */
    fun chat(system: String, user: String): String {
        val e = engine ?: throw IllegalStateException("On-device model not loaded")
        val sampler = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2)
        val conversation = try {
            e.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(system),
                    samplerConfig = sampler,
                    maxOutputToken = 300,
                    thinkingConfig = ThinkingConfig(enableThinking = false),
                )
            )
        } catch (_: Throwable) {
            // Some models reject the thinking setting; retry without it.
            e.createConversation(
                ConversationConfig(systemInstruction = Contents.of(system), samplerConfig = sampler)
            )
        }
        conversation.use { return it.sendMessage(user).toString() }
    }
}
