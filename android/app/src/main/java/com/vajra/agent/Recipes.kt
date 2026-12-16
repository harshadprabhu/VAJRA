package com.vajra.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Successful tasks saved on the phone as "recipes", so the next run of the
 * same command can follow known-good steps. Syncing to the central server
 * comes in phase 2: entries are marked synced=false until then.
 */
class Recipes(context: Context) {
    private val file = File(context.filesDir, "recipes.jsonl")

    private fun key(command: String) =
        command.lowercase().replace(Regex("[^a-z0-9 ]"), "").replace(Regex("\\s+"), " ").trim()

    fun save(command: String, steps: List<String>, usedServer: Boolean, actions: List<JSONObject> = emptyList()) {
        val entry = JSONObject()
            .put("key", key(command))
            .put("command", command)
            .put("steps", JSONArray(steps))
            .put("actions", JSONArray(actions))
            .put("source", if (usedServer) "server" else "phone")
            .put("synced", false)
            .put("ts", System.currentTimeMillis())
        file.appendText(entry.toString() + "\n")
    }

    /** The most recent successful steps for this exact command, if any. */
    fun find(command: String): List<String>? {
        if (!file.exists()) return null
        val k = key(command)
        var found: List<String>? = null
        file.forEachLine { line ->
            try {
                val o = JSONObject(line)
                if (o.optString("key") == k) {
                    val arr = o.getJSONArray("steps")
                    found = List(arr.length()) { arr.getString(it) }
                }
            } catch (_: Exception) {
            }
        }
        return found
    }

    /** The remembered actions (by label) for this exact command, newest first. */
    fun findActions(command: String): List<JSONObject>? {
        if (!file.exists()) return null
        val k = key(command)
        var found: List<JSONObject>? = null
        file.forEachLine { line ->
            try {
                val o = JSONObject(line)
                val arr = o.optJSONArray("actions")
                if (o.optString("key") == k && arr != null && arr.length() > 0) {
                    found = List(arr.length()) { arr.getJSONObject(it) }
                }
            } catch (_: Exception) {
            }
        }
        return found
    }

    fun count(): Int = if (file.exists()) file.readLines().count { it.isNotBlank() } else 0
}
