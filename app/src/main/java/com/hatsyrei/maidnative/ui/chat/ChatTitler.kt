package com.hatsyrei.maidnative.ui.chat

import com.hatsyrei.maidnative.data.remote.OpenAiClient
import com.hatsyrei.maidnative.domain.ChatTitles
import com.hatsyrei.maidnative.domain.Compaction
import com.hatsyrei.maidnative.domain.Reasoning
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.domain.tools.Tool
import com.hatsyrei.maidnative.domain.tree.Mappings
import com.hatsyrei.maidnative.domain.tree.MessageNode
import com.hatsyrei.maidnative.domain.tree.MessageTree
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Names untitled chats with a model-written title, one request at a time, so a
 * new reply never queues behind one on a single-slot server.
 *
 * [mappings] reads the current tree; [onTitle] writes a title the chat may
 * meanwhile have been given or lost, so it re-checks before applying.
 */
internal class ChatTitler(
    private val scope: CoroutineScope,
    private val client: OpenAiClient,
    private val mappings: () -> Mappings,
    private val onTitle: (rootId: String, title: String) -> Unit,
) {
    private var job: Job? = null

    fun cancel() {
        job?.cancel()
    }

    /**
     * Asks the model to name chat [rootId] if it is still untitled, alongside
     * reply [responseId]: first from the thread the reply answers, so the title
     * usually lands before the reply does, then, if that fails, once more with
     * the finished reply in the thread. Best effort: a failure leaves the
     * default title, and the next message tries again.
     *
     * [tools] are the reply's own, so both requests start exactly as it does.
     *
     * Returns what completes once the server has taken the first request (or
     * it failed), for the reply to wait on; null when no title is wanted.
     */
    fun request(
        rootId: String,
        responseId: String,
        config: OpenAiClient.Config,
        tools: List<Tool>,
        conversation: List<MessageNode>,
        done: Deferred<Boolean>,
    ): Deferred<Unit>? {
        if (!ChatTitles.untitled(mappings()[rootId])) return null
        // Thinking is turned off, as it would only delay a few words.
        val titleConfig = config.copy(thinking = Thinking.OFF)
        val sent = CompletableDeferred<Unit>()
        job = scope.launch {
            val asked = ChatTitles.request(conversation.takeWhile { it.id != responseId })
            var title = try {
                generate(titleConfig, asked, tools) { sent.complete(Unit) }
            } finally {
                sent.complete(Unit)
            }
            if (title == null) {
                if (!done.await() || !ChatTitles.untitled(mappings()[rootId])) return@launch
                title = generate(
                    titleConfig,
                    ChatTitles.request(Compaction.context(MessageTree.getConversation(mappings(), rootId))),
                    tools,
                )
            }
            if (title != null) onTitle(rootId, title)
        }
        return sent
    }

    private suspend fun generate(
        config: OpenAiClient.Config,
        request: List<MessageNode>,
        tools: List<Tool>,
        onOpen: () -> Unit = {},
    ): String? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(TIMEOUT_MS) { read(config, request, tools, onOpen) }
    }

    private suspend fun read(
        config: OpenAiClient.Config,
        request: List<MessageNode>,
        tools: List<Tool>,
        onOpen: () -> Unit,
    ): String? {
        val reply = StringBuilder()
        var failed = false
        // Tool calls are ignored: offering the tools only keeps the prompt identical.
        client.streamChat(config, request, tools, onAccepted = onOpen)
            .buffer(Channel.UNLIMITED)
            .catch { failed = true }
            .takeWhile { event ->
                if (event is OpenAiClient.StreamEvent.Text) {
                    when (val chunk = event.chunk) {
                        is Reasoning.Chunk.Reply -> reply.append(chunk.text)
                        is Reasoning.Chunk.Thought -> Unit
                        Reasoning.Chunk.Reclassify -> reply.setLength(0)
                    }
                }
                reply.length <= ChatTitles.MAX_REPLY
            }
            .collect()
        if (failed || reply.length > ChatTitles.MAX_REPLY) return null
        return ChatTitles.clean(reply.toString())
    }

    private companion object {
        /** Generous, since a local server may have to read the whole chat again. */
        const val TIMEOUT_MS = 120_000L
    }
}
