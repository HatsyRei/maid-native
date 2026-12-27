package com.hatsyrei.maidnative.domain

import org.json.JSONArray
import org.json.JSONObject

/**
 * What the user set for one model of a saved endpoint. A null field means
 * "not set": the raw id is shown, no context size is known, and the global
 * (or chat's) thinking levels apply. An UNKNOWN in [modalities] follows what
 * the endpoint reports.
 */
data class ModelProfile(
    val displayName: String? = null,
    val contextSize: Int? = null,
    val levels: List<String>? = null,
    val modalities: Modalities = Modalities.UNKNOWN,
    val hidden: Boolean = false,
)

/**
 * The per-model settings of one saved endpoint, keyed by the id its /models
 * reports and kept in the order they were added. Stored with the endpoint, so
 * two endpoints serving the same id keep theirs apart, and a model the endpoint
 * stops listing keeps its row until the user deletes it.
 */
data class EndpointModels(
    val profiles: Map<String, ModelProfile> = emptyMap(),
    /** Whether models without a profile are left out of the model list. */
    val onlyConfigured: Boolean = false,
) {
    fun label(id: String): String = profiles[id]?.displayName ?: id

    /** Display names by id, for the model pickers; ids without one are left out. */
    val names: Map<String, String>
        get() = profiles.mapNotNull { (id, p) -> p.displayName?.let { id to it } }.toMap()

    fun shown(id: String): Boolean = profiles[id]?.let { !it.hidden } ?: !onlyConfigured

    /** [models] as the pickers list them; [selected] stays, so the label never loses what is in use. */
    fun visible(models: List<String>, selected: String): List<String> =
        models.filter { it == selected || shown(it) }

    fun levels(id: String, global: List<String>): List<String> = profiles[id]?.levels ?: global

    fun contextSize(id: String): Int? = profiles[id]?.contextSize

    /** What [id] accepts: the user's word over what the endpoint [reported]. */
    fun modalities(id: String, reported: Modalities): Modalities =
        profiles[id]?.modalities?.over(reported) ?: reported

    /** The global Thinking as it applies to [id]: an effort the model's own levels lack reads as plain On. */
    fun thinking(id: String, global: Thinking): Thinking {
        val levels = profiles[id]?.levels ?: return global
        return Thinking.resolve(global.enabled, global.effort, levels)
    }

    fun update(id: String, transform: (ModelProfile) -> ModelProfile): EndpointModels =
        copy(profiles = profiles + (id to transform(profiles[id] ?: ModelProfile())))

    /** Adds a profile for each of [ids] not yet configured; [hidden] starts them hidden. */
    fun add(ids: Collection<String>, hidden: Boolean = false): EndpointModels =
        copy(profiles = profiles + ids.filter { it !in profiles }.map { it to ModelProfile(hidden = hidden) })

    fun remove(id: String): EndpointModels = copy(profiles = profiles - id)

    fun remove(ids: Collection<String>): EndpointModels = copy(profiles = profiles - ids.toSet())

    fun setHidden(ids: Collection<String>, hidden: Boolean): EndpointModels =
        copy(profiles = profiles.mapValues { (id, p) -> if (id in ids) p.copy(hidden = hidden) else p })

    /** Null when there is nothing to store, so an untouched endpoint stays as it was written. */
    fun encode(): JSONObject? {
        if (profiles.isEmpty() && !onlyConfigured) return null
        val array = JSONArray()
        profiles.forEach { (id, p) ->
            array.put(
                JSONObject().apply {
                    put(FIELD_ID, id)
                    p.displayName?.let { put(FIELD_NAME, it) }
                    p.contextSize?.let { put(FIELD_CONTEXT, it) }
                    p.levels?.let { put(FIELD_LEVELS, JSONArray(it)) }
                    p.modalities.vision.encode()?.let { put(FIELD_VISION, it) }
                    p.modalities.audio.encode()?.let { put(FIELD_AUDIO, it) }
                    if (p.hidden) put(FIELD_HIDDEN, true)
                },
            )
        }
        return JSONObject().put(FIELD_ONLY_CONFIGURED, onlyConfigured).put(FIELD_PROFILES, array)
    }

    companion object {
        private const val FIELD_ONLY_CONFIGURED = "onlyConfigured"
        private const val FIELD_PROFILES = "profiles"
        private const val FIELD_ID = "id"
        private const val FIELD_NAME = "name"
        private const val FIELD_CONTEXT = "contextSize"
        private const val FIELD_LEVELS = "levels"
        private const val FIELD_VISION = "vision"
        private const val FIELD_AUDIO = "audio"
        private const val FIELD_HIDDEN = "hidden"

        private fun Support.encode(): Boolean? = when (this) {
            Support.YES -> true
            Support.NO -> false
            Support.UNKNOWN -> null
        }

        private fun JSONObject.support(field: String): Support = when (opt(field)) {
            true -> Support.YES
            false -> Support.NO
            else -> Support.UNKNOWN
        }

        /** Trimmed; blank clears it. */
        fun cleanName(name: String?): String? = name?.trim()?.takeIf { it.isNotEmpty() }

        /** Anything unreadable is skipped rather than failing the endpoint it belongs to. */
        fun decode(json: JSONObject?): EndpointModels {
            if (json == null) return EndpointModels()
            val array = json.optJSONArray(FIELD_PROFILES) ?: JSONArray()
            val profiles = LinkedHashMap<String, ModelProfile>()
            for (i in 0 until array.length()) {
                val entry = array.optJSONObject(i) ?: continue
                val id = entry.optString(FIELD_ID).ifEmpty { continue }
                val levels = entry.optJSONArray(FIELD_LEVELS)?.let { list ->
                    Thinking.clean((0 until list.length()).map { list.optString(it) })
                }
                profiles[id] = ModelProfile(
                    displayName = cleanName(entry.optString(FIELD_NAME)),
                    contextSize = entry.optInt(FIELD_CONTEXT, 0).takeIf { it > 0 },
                    levels = levels,
                    modalities = Modalities(entry.support(FIELD_VISION), entry.support(FIELD_AUDIO)),
                    hidden = entry.optBoolean(FIELD_HIDDEN),
                )
            }
            return EndpointModels(profiles, json.optBoolean(FIELD_ONLY_CONFIGURED))
        }
    }
}
