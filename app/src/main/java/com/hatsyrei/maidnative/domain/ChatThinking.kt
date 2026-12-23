package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.domain.tree.MessageNode

/**
 * A chat's own Thinking choice, kept on its root like the title: `false` is
 * Off, `true` is on at the endpoint's own effort, a string is that level.
 * Absent means the chat follows the global setting, whatever it later becomes.
 *
 * A chosen level is sent as written even after it leaves the global list:
 * the user picked it for this chat, and an imported chat may carry a level
 * this device never had.
 */
object ChatThinking {
    private const val KEY = "thinking"

    fun of(root: MessageNode?): Thinking? = when (val value = root?.metadata?.get(KEY)) {
        false -> Thinking.OFF
        true -> Thinking()
        is String -> value.trim().takeIf { it.isNotEmpty() }?.let { Thinking(effort = it) }
        else -> null
    }

    fun writeInto(thinking: Thinking?, metadata: Map<String, Any?>): Map<String, Any?> = when {
        thinking == null -> metadata - KEY
        !thinking.enabled -> metadata + (KEY to false)
        else -> metadata + (KEY to (thinking.effort ?: true))
    }

    /** What a request for the chat under [root] sends. */
    fun effective(root: MessageNode?, global: Thinking): Thinking = of(root) ?: global
}
