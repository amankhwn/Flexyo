package com.musheer360.swiftslate.manager

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * Persistent session memory for AI commands.
 *
 * Stores completed (input, output) turns in their own SharedPreferences file so the
 * conversation survives app restarts and process death — the AI receives recent history
 * on every request, which gives multi-turn context across any app on the phone.
 *
 * Bounded on both turn count ([MAX_TURNS]) and per-turn length ([MAX_TURN_CHARS]) so a
 * single giant paste cannot blow up the prompt size on subsequent requests.
 */
class MemoryManager(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class Turn(val input: String, val output: String)

    companion object {
        const val PREFS_NAME = "memory"
        private const val KEY_HISTORY = "history_json"
        const val DEFAULT_MAX_TURNS = 20
        private const val MAX_TURN_CHARS = 4_000
    }

    private fun readTurnsLocked(): MutableList<Turn> {
        val raw = try {
            prefs.getString(KEY_HISTORY, "[]")
        } catch (_: Exception) {
            "[]"
        } ?: "[]"
        val out = mutableListOf<Turn>()
        return try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val u = obj.optString("u", "")
                val a = obj.optString("a", "")
                if (u.isNotEmpty() && a.isNotEmpty()) out.add(Turn(u, a))
            }
            out
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    @Synchronized
    fun getHistory(maxTurns: Int = DEFAULT_MAX_TURNS): List<Turn> {
        val limit = maxTurns.coerceAtLeast(1)
        val turns = readTurnsLocked()
        if (turns.size <= limit) return turns
        return turns.subList(turns.size - limit, turns.size).toList()
    }

    @Synchronized
    fun recordTurn(input: String, output: String) {
        val cleanInput = input.trim()
        val cleanOutput = output.trim()
        if (cleanInput.isEmpty() || cleanOutput.isEmpty()) return

        val turns = readTurnsLocked()
        turns.add(Turn(cleanInput.take(MAX_TURN_CHARS), cleanOutput.take(MAX_TURN_CHARS)))
        while (turns.size > DEFAULT_MAX_TURNS) turns.removeAt(0)

        val arr = JSONArray()
        for (t in turns) {
            arr.put(JSONObject().put("u", t.input).put("a", t.output))
        }
        try {
            prefs.edit().putString(KEY_HISTORY, arr.toString()).apply()
        } catch (_: Exception) {
            // Memory is best-effort: never let a storage hiccup crash the service.
        }
    }

    @Synchronized
    fun clear() {
        try {
            prefs.edit().remove(KEY_HISTORY).apply()
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun count(): Int = readTurnsLocked().size
}
