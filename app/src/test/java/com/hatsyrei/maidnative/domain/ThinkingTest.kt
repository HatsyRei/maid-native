package com.hatsyrei.maidnative.domain

import com.hatsyrei.maidnative.data.remote.OpenAiClient
import com.hatsyrei.maidnative.domain.tree.MessageNode
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ThinkingTest {

    @Test
    fun `levels round-trip cleaned, and absent or unreadable reads as the defaults`() {
        assertEquals(listOf("xhigh", "max"), Thinking.decodeLevels(Thinking.encodeLevels(listOf(" xhigh ", "", "max", "xhigh"))))
        assertEquals(emptyList<String>(), Thinking.decodeLevels(Thinking.encodeLevels(emptyList())))
        assertEquals(Thinking.DEFAULT_LEVELS, Thinking.decodeLevels(null))
        assertEquals(Thinking.DEFAULT_LEVELS, Thinking.decodeLevels("not json"))
    }

    @Test
    fun `an effort that is no longer a level reads as plain on`() {
        assertEquals(Thinking(effort = "max"), Thinking.resolve(true, "max", listOf("max")))
        assertEquals(Thinking(), Thinking.resolve(true, "max", listOf("high")))
        assertEquals(Thinking.OFF, Thinking.resolve(false, "max", listOf("max")))
    }

    private fun root(thinking: Thinking?) =
        MessageNode("r", "system", "", "r", metadata = ChatThinking.writeInto(thinking, mapOf("title" to "t")))

    @Test
    fun `a chat's own thinking round-trips on its root, and none follows the global setting`() {
        val global = Thinking(effort = "high")
        listOf(Thinking.OFF, Thinking(), Thinking(effort = "xhigh")).forEach {
            assertEquals(it, ChatThinking.effective(root(it), global))
        }
        assertEquals(global, ChatThinking.effective(root(null), global))
        assertEquals(mapOf("title" to "t"), root(null).metadata)
    }

    private fun body(thinking: Thinking, thinkingControl: Boolean): JSONObject {
        val config = OpenAiClient.Config("http://localhost:8080/v1", "", "m", thinking)
        val body = OpenAiClient().buildBody(
            config,
            listOf(MessageNode("u", "user", "hi", "r")),
            emptyList(),
            "",
            emptyMap(),
            emptyMap(),
            thinkingControl,
        )
        return JSONObject(Buffer().also(body::writeTo).readUtf8())
    }

    @Test
    fun `a level is sent as reasoning_effort to any endpoint`() {
        val json = body(Thinking(effort = "xhigh"), thinkingControl = false)
        assertEquals("xhigh", json.getString("reasoning_effort"))
        assertFalse(json.has("chat_template_kwargs"))
    }

    @Test
    fun `on and off send no effort, and keep enable_thinking where supported`() {
        val on = body(Thinking(), thinkingControl = true)
        assertFalse(on.has("reasoning_effort"))
        assertEquals(true, on.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))

        val off = body(Thinking.OFF, thinkingControl = true)
        assertFalse(off.has("reasoning_effort"))
        assertEquals(false, off.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))
    }
}
