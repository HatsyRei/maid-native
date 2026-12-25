package com.hatsyrei.maidnative.data.remote

import com.hatsyrei.maidnative.domain.tools.GetDatetime
import com.hatsyrei.maidnative.domain.tools.LinkedFile
import com.hatsyrei.maidnative.domain.tools.LinkedFileStore
import com.hatsyrei.maidnative.domain.tools.ToolCall
import com.hatsyrei.maidnative.domain.tools.ToolCallStore
import com.hatsyrei.maidnative.domain.tools.ToolCalls
import com.hatsyrei.maidnative.domain.tools.Tools
import com.hatsyrei.maidnative.domain.tree.MessageNode
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ToolRequestTest {

    private val client = OpenAiClient()
    private val config = OpenAiClient.Config("http://localhost:8080/v1", "", "m")

    private val calls: ToolCalls = mapOf(
        "1" to ToolCall("call_1", "get_datetime", "{}", "{\"datetime\":\"2026\"}"),
    )

    private fun request(
        messages: List<MessageNode>,
        pendingText: String = "",
        pendingCalls: ToolCalls = emptyMap(),
        tools: Boolean = true,
        config: OpenAiClient.Config = this.config,
    ): JSONObject {
        val body = client.buildBody(
            config,
            messages,
            if (tools) listOf(GetDatetime) else emptyList(),
            pendingText,
            pendingCalls,
            emptyMap(),
            thinkingControl = false,
        )
        return JSONObject(Buffer().also(body::writeTo).readUtf8())
    }

    private fun roles(json: JSONObject): List<String> {
        val messages = json.getJSONArray("messages")
        return (0 until messages.length()).map { messages.getJSONObject(it).getString("role") }
    }

    @Test
    fun `enabled tools are declared as functions`() {
        val json = request(listOf(MessageNode("u", "user", "time?", "r")))
        val function = json.getJSONArray("tools").getJSONObject(0).getJSONObject("function")
        assertEquals("get_datetime", function.getString("name"))
        assertEquals("object", function.getJSONObject("parameters").getString("type"))
    }

    @Test
    fun `no tools means no tools field`() {
        val json = request(listOf(MessageNode("u", "user", "hi", "r")), tools = false)
        assertFalse(json.has("tools"))
    }

    @Test
    fun `a call limit joins the system prompt, only when tools are offered`() {
        val limited = config.copy(toolCallLimit = 5)
        val user = MessageNode("u", "user", "hi", "r")
        val thread = listOf(MessageNode("r", "system", "Be brief.", "r"), user)
        fun first(json: JSONObject) = json.getJSONArray("messages").getJSONObject(0).getString("content")

        val json = request(thread, config = limited)
        assertEquals(listOf("system", "user"), roles(json))
        assertEquals("Be brief.\n\n" + Tools.limitNotice(5), first(json))
        assertEquals(Tools.limitNotice(5), first(request(listOf(user), config = limited)))
        assertEquals("Be brief.", first(request(thread, tools = false, config = limited)))
        assertEquals("Be brief.", first(request(thread)))
    }

    @Test
    fun `a user turn names the files linked on it`() {
        val metadata = LinkedFileStore.writeInto(listOf(LinkedFile("content://a", "notes.md")), emptyMap())
        val json = request(listOf(MessageNode("u", "user", "Tidy this.", "r", metadata = metadata)))
        val content = json.getJSONArray("messages").getJSONObject(0).getString("content")
        assertEquals("Tidy this.\n\n[Linked file: notes.md]", content)
    }

    @Test
    fun `consecutive user turns are sent as one`() {
        val json = request(
            listOf(
                MessageNode("r", "system", "sys", "r"),
                MessageNode("c", "user", "Summary.", "r"),
                MessageNode("u", "user", "Go on.", "r"),
            ),
        )
        assertEquals(listOf("system", "user"), roles(json))
        assertEquals("Summary.\n\nGo on.", json.getJSONArray("messages").getJSONObject(1).getString("content"))
    }

    @Test
    fun `the reply in flight follows the thread, placeholder dropped`() {
        val json = request(
            listOf(
                MessageNode("u", "user", "time?", "r"),
                MessageNode("a", "assistant", "", "r", parent = "u"),
            ),
            pendingText = "Checking.\n\n{{tool:1}}\n\n",
            pendingCalls = calls,
        )
        assertEquals(listOf("user", "assistant", "tool"), roles(json))
        val messages = json.getJSONArray("messages")
        assertEquals("Checking.", messages.getJSONObject(1).getString("content"))
        val call = messages.getJSONObject(1).getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("call_1", call.getString("id"))
        assertEquals("get_datetime", call.getJSONObject("function").getString("name"))
        assertEquals("call_1", messages.getJSONObject(2).getString("tool_call_id"))
        assertEquals("{\"datetime\":\"2026\"}", messages.getJSONObject(2).getString("content"))
    }

    @Test
    fun `a call's extra_content is replayed verbatim`() {
        val signed = mapOf("1" to calls.getValue("1").copy(extra = "{\"google\":{\"thought_signature\":\"sig\"}}"))
        val json = request(
            listOf(MessageNode("u", "user", "time?", "r")),
            pendingText = "{{tool:1}}\n\n",
            pendingCalls = signed,
        )
        val call = json.getJSONArray("messages").getJSONObject(1).getJSONArray("tool_calls").getJSONObject(0)
        assertEquals("sig", call.getJSONObject("extra_content").getJSONObject("google").getString("thought_signature"))
    }

    @Test
    fun `a call without extra sends no extra_content`() {
        val json = request(listOf(MessageNode("u", "user", "time?", "r")), "{{tool:1}}\n\n", calls)
        val call = json.getJSONArray("messages").getJSONObject(1).getJSONArray("tool_calls").getJSONObject(0)
        assertFalse(call.has("extra_content"))
    }

    @Test
    fun `extra_content stays off calls before the last user message`() {
        val signed = mapOf("1" to calls.getValue("1").copy(extra = "{\"google\":{\"thought_signature\":\"sig\"}}"))
        val answer = MessageNode(
            "a", "assistant", "{{tool:1}}\n\nIt is 2026.", "r",
            parent = "u",
            metadata = ToolCallStore.writeInto(signed, emptyMap()),
        )
        val json = request(
            listOf(MessageNode("u", "user", "time?", "r"), answer, MessageNode("u2", "user", "thanks", "r")),
        )
        assertFalse(json.toString().contains("extra_content"))
    }

    @Test
    fun `markers split a stored reply into turns, never sent as text`() {
        val answer = MessageNode(
            "a", "assistant", "<think>\nhm\n</think>\n\nLet me see.\n\n{{tool:1}}\n\nIt is 2026.", "r",
            parent = "u",
            metadata = ToolCallStore.writeInto(calls, emptyMap()),
        )
        val json = request(
            listOf(MessageNode("u", "user", "time?", "r"), answer, MessageNode("u2", "user", "thanks", "r")),
        )
        assertEquals(listOf("user", "assistant", "tool", "assistant", "user"), roles(json))
        val messages = json.getJSONArray("messages")
        assertEquals("Let me see.", messages.getJSONObject(1).getString("content"))
        assertEquals("It is 2026.", messages.getJSONObject(3).getString("content"))
        assertFalse(json.toString().contains("{{tool:"))
    }

    private val interleaved = MessageNode(
        "a", "assistant", "<think>\nfirst\n</think>\n\n{{tool:1}}\n\n<think>\nsecond\n</think>\n\nIt is 2026.", "r",
        parent = "u",
        metadata = ToolCallStore.writeInto(calls, emptyMap()),
    )

    @Test
    fun `past thinking stays out of the request by default`() {
        val json = request(listOf(MessageNode("u", "user", "time?", "r"), interleaved, MessageNode("u2", "user", "ok", "r")))
        assertFalse(json.toString().contains("reasoning_content"))
        assertFalse(json.toString().contains("<think>"))
        assertEquals("It is 2026.", json.getJSONArray("messages").getJSONObject(3).getString("content"))
    }

    @Test
    fun `replayed thinking rides the turn it led to`() {
        val json = request(
            listOf(MessageNode("u", "user", "time?", "r"), interleaved, MessageNode("u2", "user", "ok", "r")),
            config = config.copy(replayReasoning = true),
        )
        val messages = json.getJSONArray("messages")
        assertEquals(listOf("user", "assistant", "tool", "assistant", "user"), roles(json))
        assertEquals("first", messages.getJSONObject(1).getString("reasoning_content"))
        assertEquals("second", messages.getJSONObject(3).getString("reasoning_content"))
        assertEquals("It is 2026.", messages.getJSONObject(3).getString("content"))
    }

    @Test
    fun `a prefill is sent as a trailing assistant turn`() {
        val json = request(
            listOf(
                MessageNode("u", "user", "Fruits?", "r"),
                MessageNode("a", "assistant", "", "r", parent = "u"),
            ),
            pendingText = "Arr:",
        )
        assertEquals(listOf("user", "assistant"), roles(json))
        assertEquals("Arr:", json.getJSONArray("messages").getJSONObject(1).getString("content"))
    }

    @Test
    fun `a prefill leads the first tool round and is not repeated after it`() {
        val json = request(
            listOf(MessageNode("u", "user", "time?", "r")),
            pendingText = "Arr:\n\n{{tool:1}}\n\n",
            pendingCalls = calls,
        )
        assertEquals(listOf("user", "assistant", "tool"), roles(json))
        assertEquals("Arr:", json.getJSONArray("messages").getJSONObject(1).getString("content").trim())
    }
}
