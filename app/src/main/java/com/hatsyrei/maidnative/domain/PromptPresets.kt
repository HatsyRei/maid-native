package com.hatsyrei.maidnative.domain

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** A saved system prompt. Applying one copies [text]; nothing keeps a link back to the preset. */
data class PromptPreset(
    val id: String,
    val name: String,
    val text: String,
)

object PromptPresets {
    /**
     * Saves [name]/[text] as preset [id], or as a new one when [id] is null.
     * Names are unique ignoring case: a new preset overwrites whichever one
     * already holds the name, and an edit drops any other holder of it.
     */
    fun upsert(
        presets: List<PromptPreset>,
        id: String?,
        name: String,
        text: String,
        newId: () -> String = { UUID.randomUUID().toString() },
    ): List<PromptPreset> {
        val n = name.trim()
        val t = text.trim()
        val target = id ?: presets.firstOrNull { it.name.equals(n, ignoreCase = true) }?.id
        if (target == null || presets.none { it.id == target }) {
            return presets + PromptPreset(newId(), n, t)
        }
        return presets
            .filterNot { it.id != target && it.name.equals(n, ignoreCase = true) }
            .map { if (it.id == target) it.copy(name = n, text = t) else it }
    }

    /** Whether [prompt] is already kept by some preset, compared the way presets store text. */
    fun isSaved(presets: List<PromptPreset>, prompt: String): Boolean {
        val p = prompt.trim()
        return presets.any { it.text == p }
    }

    /** Seeds the save dialog's name from the prompt's opening line. */
    fun suggestName(prompt: String): String {
        val line = prompt.trim().lineSequence().firstOrNull().orEmpty().trim()
        return if (line.length <= NAME_SUGGESTION_CHARS) line else line.take(NAME_SUGGESTION_CHARS).trimEnd() + "…"
    }

    fun encode(presets: List<PromptPreset>): String = JSONArray().apply {
        presets.forEach {
            put(JSONObject().put(FIELD_ID, it.id).put(FIELD_NAME, it.name).put(FIELD_TEXT, it.text))
        }
    }.toString()

    fun decode(raw: String?): List<PromptPreset> {
        if (raw.isNullOrEmpty()) return emptyList()
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val entry = array.optJSONObject(i) ?: return@mapNotNull null
                val id = entry.optString(FIELD_ID).ifEmpty { return@mapNotNull null }
                PromptPreset(id, entry.optString(FIELD_NAME), entry.optString(FIELD_TEXT))
            }
        }.getOrDefault(emptyList())
    }

    private const val NAME_SUGGESTION_CHARS = 32
    private const val FIELD_ID = "id"
    private const val FIELD_NAME = "name"
    private const val FIELD_TEXT = "text"
}
