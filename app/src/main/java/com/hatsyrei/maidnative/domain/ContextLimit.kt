package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.MessageNode

/**
 * The context window a chat is meant to fit, in tokens, as the user set it.
 * Endpoints have no standard way to report one, so it is the user's figure,
 * kept on the chat's root like its title; absent means no limit is known.
 */
object ContextLimit {
    private const val KEY = "contextSize"

    /** Share of the limit at which the warning shows, and then shows again. */
    private const val NEAR = 0.8
    private const val NEARER = 0.95

    fun of(root: MessageNode?): Int? = (root?.metadata?.get(KEY) as? Number)?.toInt()?.takeIf { it > 0 }

    fun writeInto(size: Int?, metadata: Map<String, Any?>): Map<String, Any?> =
        if (size == null || size <= 0) metadata - KEY else metadata + (KEY to size)

    /** A typed limit: digits only, above zero; null for anything else, blank included. */
    fun parse(text: String): Int? = text.trim().takeIf { t -> t.isNotEmpty() && t.all { it.isDigit() } }
        ?.toIntOrNull()?.takeIf { it > 0 }

    /** 0 below [NEAR], 1 from it, 2 from [NEARER]; 0 when either figure is unknown. */
    fun level(used: Int?, limit: Int?): Int {
        if (used == null || limit == null) return 0
        return when {
            used >= limit * NEARER -> 2
            used >= limit * NEAR -> 1
            else -> 0
        }
    }
}
