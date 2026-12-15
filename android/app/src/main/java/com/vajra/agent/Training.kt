package com.vajra.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Collects training examples from tasks that finished successfully:
 * (system prompt, screen + command, correct action). Stored only on the phone
 * in chat format, ready for fine-tuning a small model on how Harshad speaks
 * and how his apps look (planned for phase 2).
 */
object Training {
    fun file(ctx: Context) = File(ctx.filesDir, "training.jsonl")

    fun save(ctx: Context, system: String, pairs: List<Pair<String, String>>) {
        if (pairs.isEmpty()) return
        val f = file(ctx)
        pairs.forEach { (user, answer) ->
            val messages = JSONArray()
                .put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user))
                .put(JSONObject().put("role", "assistant").put("content", answer))
            f.appendText(JSONObject().put("messages", messages).toString() + "\n")
        }
    }

    fun count(ctx: Context): Int =
        file(ctx).let { if (it.exists()) it.readLines().count { l -> l.isNotBlank() } else 0 }
}
