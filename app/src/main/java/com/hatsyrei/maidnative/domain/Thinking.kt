package com.hatsyrei.maidnative.domain

import org.json.JSONArray

/**
 * The Thinking setting: off, on at the endpoint's own effort, or on at [effort].
 * [effort] is sent verbatim as `reasoning_effort`, so it is one of the user's
 * levels rather than anything the app knows about a model.
 */
data class Thinking(val enabled: Boolean = true, val effort: String? = null) {

    companion object {
        val OFF = Thinking(enabled = false)

        /** The levels OpenAI, OpenRouter and llama.cpp all accept. */
        val DEFAULT_LEVELS = listOf("low", "medium", "high")

        /** Trimmed, blanks dropped, first occurrence kept. */
        fun clean(levels: List<String>): List<String> =
            levels.map(String::trim).filter(String::isNotEmpty).distinct()

        fun encodeLevels(levels: List<String>): String = JSONArray(clean(levels)).toString()

        /** Absent or unreadable falls back to [DEFAULT_LEVELS]; a stored empty list stays empty. */
        fun decodeLevels(raw: String?): List<String> {
            if (raw == null) return DEFAULT_LEVELS
            return runCatching {
                val array = JSONArray(raw)
                clean((0 until array.length()).map { array.optString(it) })
            }.getOrDefault(DEFAULT_LEVELS)
        }

        /** An effort no longer among [levels] reads as plain On rather than sending a removed string. */
        fun resolve(enabled: Boolean, effort: String?, levels: List<String>): Thinking =
            if (!enabled) OFF else Thinking(effort = effort?.takeIf { it in levels })
    }
}
