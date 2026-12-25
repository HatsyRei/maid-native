package com.hatsyrei.maidnative.ui.chat

import com.hatsyrei.maidnative.data.remote.OpenAiClient
import com.hatsyrei.maidnative.data.remote.OpenAiClient.StreamEvent
import com.hatsyrei.maidnative.domain.Reasoning
import com.hatsyrei.maidnative.domain.tools.Tool
import com.hatsyrei.maidnative.domain.tools.ToolCalls
import com.hatsyrei.maidnative.domain.tools.Tools
import com.hatsyrei.maidnative.domain.tree.MessageNode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ToolCallLimitTest {

    private var ran = 0

    private val tool = object : Tool {
        override val name = "ping"
        override val label = "Ping"
        override val summary = ""
        override val description = "Ping."
        override fun parameters() = JSONObject()
        override suspend fun invoke(arguments: JSONObject) = "pong ${++ran}"
    }

    /** Plays [model]'s events for each request in turn, and records whether it was offered tools. */
    private class ScriptedClient(private val model: (request: Int) -> List<StreamEvent>) : OpenAiClient() {
        val offered = ArrayList<Boolean>()

        override fun streamChat(
            config: Config,
            messages: List<MessageNode>,
            tools: List<Tool>,
            pendingText: String,
            pendingCalls: ToolCalls,
            parameters: Map<String, Any?>,
            onAccepted: () -> Unit,
        ): Flow<StreamEvent> {
            offered += tools.isNotEmpty()
            return model(offered.size - 1).asFlow()
        }
    }

    private fun calls(request: Int, count: Int = 1): List<StreamEvent> =
        List(count) { StreamEvent.ToolCallDelta(it, "c${request}_$it", "ping", "{}") }

    private fun answer(text: String): List<StreamEvent> = listOf(StreamEvent.Text(Reasoning.Chunk.Reply(text)))

    /** The finished reply; calls in [ask] are approved as they come up, and noted in [waited]. */
    private fun reply(
        client: OpenAiClient,
        limit: Int,
        ask: Set<String> = emptySet(),
        waited: MutableSet<String> = HashSet(),
    ): StreamController {
        lateinit var controller: StreamController
        // Returns once the reply's own coroutine has finished.
        runBlocking {
            controller = StreamController(this, client, clock = { 0L })
            controller.start(
                config = OpenAiClient.Config("", "", "m", toolCallLimit = limit),
                conversation = listOf(MessageNode("u", "user", "Ping.", "u")),
                tools = listOf(tool),
                ask = ask,
                onUpdate = { update ->
                    update.awaiting?.forEach {
                        waited += it
                        controller.resolve(it, true)
                    }
                },
                onError = { throw it },
                onFinish = {},
            )
        }
        return controller
    }

    @Test
    fun `a call past the limit is refused and the model still gets to answer`() {
        val client = ScriptedClient { if (it < 6) calls(it) else answer("Five done, one left.") }
        val reply = reply(client, limit = 5)
        assertEquals(5, ran)
        assertEquals(Tools.overLimit(5), reply.committedCalls().getValue("6").result)
        assertEquals("Five done, one left.", reply.committedText().substringAfterLast("{{tool:6}}").trim())
    }

    @Test
    fun `calls made together count one by one, and refused ones never wait for approval`() {
        val waited = HashSet<String>()
        val client = ScriptedClient { if (it == 0) calls(it, count = 3) else answer("Done.") }
        val reply = reply(client, limit = 2, ask = setOf("ping"), waited = waited)
        assertEquals(setOf("c0_0", "c0_1"), waited)
        assertEquals(listOf("pong 1", "pong 2", Tools.overLimit(2)), reply.committedCalls().values.map { it.result })
    }

    @Test
    fun `a model that ignores the refusals is stopped`() {
        val client = ScriptedClient { calls(it) }
        reply(client, limit = 1)
        assertEquals(1, ran)
        assertEquals(listOf(true, true, true, false), client.offered)
    }

    @Test
    fun `no limit runs every call`() {
        reply(ScriptedClient { if (it < 12) calls(it) else answer("Done.") }, limit = 0)
        assertEquals(12, ran)
    }
}
