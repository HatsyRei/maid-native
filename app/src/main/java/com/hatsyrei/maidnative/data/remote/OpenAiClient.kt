package com.hatsyrei.maidnative.data.remote

import com.hatsyrei.maidnative.domain.Attachment
import com.hatsyrei.maidnative.domain.Modalities
import com.hatsyrei.maidnative.domain.Reasoning
import com.hatsyrei.maidnative.domain.Sampling
import com.hatsyrei.maidnative.domain.Support
import com.hatsyrei.maidnative.domain.Thinking
import com.hatsyrei.maidnative.domain.TurnStats
import com.hatsyrei.maidnative.domain.tools.Tool
import com.hatsyrei.maidnative.domain.tools.ToolCall
import com.hatsyrei.maidnative.domain.tools.ToolCalls
import com.hatsyrei.maidnative.domain.tools.ToolText
import com.hatsyrei.maidnative.domain.tools.Tools
import com.hatsyrei.maidnative.domain.tools.linkedFiles
import com.hatsyrei.maidnative.domain.tools.toolCalls
import com.hatsyrei.maidnative.domain.tree.MessageNode
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import okhttp3.Headers
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * The endpoint refused a request; [code] is null when no response said why.
 * [detail] is the reason its body gave, as worded, when it gave a readable one.
 * [retryAfterMs] is how long the server asked to be left alone, if it said.
 */
class HttpStatusException(
    val code: Int?,
    val detail: String? = null,
    val retryAfterMs: Long? = null,
) : IOException(if (code != null) "HTTP $code" else "Request failed") {
    companion object {
        private const val MAX_DETAIL = 500

        /**
         * `retry-after-ms` is OpenAI's; `Retry-After` is standard and holds
         * either seconds or an HTTP date.
         */
        fun retryAfterOf(headers: Headers, now: Long = System.currentTimeMillis()): Long? {
            headers["retry-after-ms"]?.trim()?.toDoubleOrNull()?.let { return it.toLong() }
            val value = headers["Retry-After"]?.trim() ?: return null
            value.toDoubleOrNull()?.let { return (it * 1000).toLong() }
            return headers.getDate("Retry-After")?.let { it.time - now }
        }

        /**
         * The message in an error body. There is no standard shape: OpenAI-style
         * servers send `{"error":{"message":…}}`, others `{"error":"…"}`,
         * `{"message":…}` or `{"detail":…}`, or plain text. An HTML page says
         * nothing useful in one line, so it is left out.
         */
        fun detailOf(body: String?): String? {
            val text = body?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val json = runCatching { JSONObject(text) }.getOrNull()
            val message = if (json != null) {
                val error = json.opt("error")
                (error as? JSONObject)?.stringOrNull("message")
                    ?: (error as? String)
                    ?: json.stringOrNull("message")
                    ?: json.stringOrNull("detail")
            } else {
                text.takeUnless { it.startsWith("<") }
            }
            val line = message?.replace(WHITESPACE, " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (line.length > MAX_DETAIL) line.take(MAX_DETAIL - 1) + "…" else line
        }

        private val WHITESPACE = Regex("\\s+")

        private fun JSONObject.stringOrNull(key: String): String? =
            (opt(key) as? String)?.takeIf { it.isNotBlank() }
    }
}

/**
 * OpenAI-compatible client (models + streaming chat completions). Replaces the
 * `openai` npm SDK over `expo/fetch`.
 */
open class OpenAiClient {

    // Streaming completions: the server pushes tokens over a long-lived socket,
    // so there is deliberately NO read timeout (a slow / "thinking" model must
    // not be cut off mid-generation). Connect is still bounded so an
    // unreachable host fails fast instead of holding the radio awake.
    private val streamClient = Http.client.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        // OkHttp follows an https -> http redirect by default. It strips the
        // Authorization header on the scheme change, but the request BODY —
        // the conversation and any attached images — would still go out in the
        // clear, and the allow-HTTP setting cannot catch it because that gate
        // applies to the configured base URL, not to a redirect target. No
        // real OpenAI-compatible endpoint downgrades mid-request.
        .followSslRedirects(false)
        .build()

    // Non-streaming requests (the models list) inherit the redirect policy
    // above but add finite read and overall timeouts.
    // Without these the models GET would inherit readTimeout(0) and a half-open
    // connection could hang the request — and keep the socket/radio awake —
    // indefinitely.
    private val client = streamClient.newBuilder()
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    // Base URLs whose models list identified a server that honours
    // `chat_template_kwargs`. Filled in by [listModels].
    private val thinkingControl: MutableSet<String> = ConcurrentHashMap.newKeySet()

    data class Config(
        val baseURL: String,
        val apiKey: String,
        val model: String,
        /** Requested thinking mode, forced on the server rather than left to the chat template. */
        val thinking: Thinking = Thinking(),
        /** Sampling fields the user has taken over; the rest are left out of the request. */
        val sampling: Sampling = Sampling(),
        /** Whether assistant turns carry their stored traces back as `reasoning_content`. */
        val replayReasoning: Boolean = false,
        /** Tool calls one reply may make, or 0 for no limit; stated in the system prompt when tools are offered. */
        val toolCallLimit: Int = 0,
    )

    data class ModelInfo(val id: String, val modalities: Modalities)

    /**
     * One thing the stream reported. Reply text and the usage record arrive on
     * the same socket but are different kinds of fact, so the reasoning
     * classifier is left to describe only what it is about — text.
     */
    sealed interface StreamEvent {
        data class Text(val chunk: Reasoning.Chunk) : StreamEvent

        /** Token counts and, where the endpoint sends them, its own timings. */
        data class Usage(val stats: TurnStats) : StreamEvent

        /** A fragment of the tool call at [index]; arguments arrive split across many. */
        data class ToolCallDelta(
            val index: Int,
            val id: String?,
            val name: String?,
            val arguments: String?,
            val extra: String? = null,
        ) : StreamEvent
    }

    /** GET {base}/models -> the models the endpoint offers. Throws on failure. */
    fun listModels(config: Config): List<ModelInfo> {
        val base = normalize(config.baseURL)
        val request = Request.Builder()
            .url("$base/models")
            .applyAuth(config.apiKey)
            .get()
            .build()
        val entries = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, HttpStatusException.detailOf(errorBody(response)))
            }
            val body = boundedBody(response)
            val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
            (0 until data.length()).mapNotNull { data.optJSONObject(it) }
        }

        // This call doubles as capability detection. `owned_by` names the
        // server implementation, and only some accept the thinking
        // extension; deciding here rather than from a rejected completion
        // means the first turn is already correct. The ordering holds
        // because ChatUiState.ready requires this call to have succeeded for
        // the active endpoint before anything can be sent.
        if (entries.any { it.optString("owned_by") in THINKING_CONTROL_VENDORS }) {
            thinkingControl.add(base)
        } else {
            thinkingControl.remove(base)
        }

        val models = entries.mapNotNull { entry ->
            val id = entry.optString("id").ifEmpty { return@mapNotNull null }
            ModelInfo(id, entry.architectureModalities())
        }
        // A llama.cpp router describes every model it knows here, loaded or
        // not. Anything else leaves `architecture` out entirely, so fall back
        // to the server-wide /props — the only place a single-model llama.cpp
        // states its modalities.
        if (models.isNotEmpty() && models.all { it.modalities == Modalities.UNKNOWN }) {
            val props = fetchProps(base, config.apiKey)
            if (props != null) return models.map { it.copy(modalities = props) }
        }
        return models
    }

    /**
     * `architecture.input_modalities` is the router's per-model answer, and it
     * is authoritative in both directions: a model listed without "image" is
     * text-only, not merely unreported.
     */
    private fun JSONObject.architectureModalities(): Modalities {
        val list = optJSONObject("architecture")?.optJSONArray("input_modalities")
            ?: return Modalities.UNKNOWN
        val names = (0 until list.length()).map { list.optString(it) }
        return Modalities(
            vision = names.supportFor("image"),
            audio = names.supportFor("audio"),
        )
    }

    /**
     * `/props` hangs off the server root, not `/v1`, and a router answers it
     * with no `modalities` key at all (it has no one model to describe).
     * Failure is silent by design: this is optional enrichment, a strict
     * OpenAI endpoint simply 404s, and modalities then stay UNKNOWN.
     */
    private fun fetchProps(base: String, apiKey: String): Modalities? {
        val request = Request.Builder()
            .url("${base.removeSuffix("/v1")}/props")
            .applyAuth(apiKey)
            .get()
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val modalities = JSONObject(boundedBody(response))
                    .optJSONObject("modalities") ?: return@use null
                Modalities(
                    vision = modalities.supportFor("vision"),
                    audio = modalities.supportFor("audio"),
                )
            }
        }.getOrNull()
    }

    private fun List<String>.supportFor(name: String): Support =
        if (contains(name)) Support.YES else Support.NO

    private fun JSONObject.supportFor(key: String): Support =
        if (optBoolean(key)) Support.YES else Support.NO

    /**
     * Streams an assistant reply as classified [Reasoning.Chunk]s. Reasoning is
     * separated here, at the transport boundary, rather than by re-splitting the
     * accumulated text downstream: backends disagree about how they deliver it
     * (a dedicated delta field, or inline tags) and only this layer sees the
     * difference. The flow completes on `[DONE]` and cancels the underlying
     * request when the collector is cancelled (mirrors AbortController).
     */
    open fun streamChat(
        config: Config,
        messages: List<MessageNode>,
        tools: List<Tool> = emptyList(),
        /**
         * The reply in flight so far (prefill, markers and all) and its finished
         * calls, sent after [messages]; any text after the last marker is sent
         * as an assistant prefix for the model to continue.
         */
        pendingText: String = "",
        pendingCalls: ToolCalls = emptyMap(),
        parameters: Map<String, Any?> = emptyMap(),
        /** Called once the server has answered with headers, i.e. has taken the request. */
        onAccepted: () -> Unit = {},
    ): Flow<StreamEvent> = callbackFlow {
        val base = normalize(config.baseURL)
        val body = buildBody(config, messages, tools, pendingText, pendingCalls, parameters, base in thinkingControl)
        val request = Request.Builder()
            .url("$base/chat/completions")
            .applyAuth(config.apiKey)
            .post(body)
            .build()

        val listener = object : EventSourceListener() {
            // Only the inline-tag path needs scanning; a backend that fills the
            // dedicated field has already done this work for us.
            private val scanner = Reasoning.Scanner()
            private val toolCallIndex = ToolCallIndex()

            private fun send(chunk: Reasoning.Chunk) {
                trySend(StreamEvent.Text(chunk))
            }

            override fun onOpen(eventSource: EventSource, response: okhttp3.Response) = onAccepted()

            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                if (data == "[DONE]") {
                    scanner.finish { send(it) }
                    close()
                    return
                }
                val json = runCatching { JSONObject(data) }.getOrNull() ?: return

                // The usage record rides a chunk of its own, with `choices` set
                // to an empty array per the OpenAI streaming spec, and llama.cpp
                // hangs its `timings` off that same chunk. That empty array is
                // why both have to be read before the delta lookup below gives
                // up on the chunk.
                val usage = json.optJSONObject("usage")
                val timings = json.optJSONObject("timings")
                if (usage != null || timings != null) {
                    trySend(StreamEvent.Usage(turnStats(usage, timings)))
                }

                val deltaObj = json
                    .optJSONArray("choices")
                    ?.optJSONObject(0)
                    ?.optJSONObject("delta")
                    ?: return

                // `reasoning_content` is the DeepSeek / vLLM / llama.cpp
                // spelling, `reasoning` is OpenRouter's. Without this, models
                // that stream their trace out-of-band showed no reasoning at all.
                val reasoning = deltaObj.stringOrNull("reasoning_content")
                    ?: deltaObj.stringOrNull("reasoning")
                if (reasoning != null) send(Reasoning.Chunk.Thought(reasoning))

                val content = deltaObj.stringOrNull("content")
                if (content != null) scanner.feed(content) { send(it) }

                val calls = deltaObj.optJSONArray("tool_calls") ?: return
                for (i in 0 until calls.length()) {
                    val call = calls.optJSONObject(i) ?: continue
                    val function = call.optJSONObject("function")
                    trySend(
                        StreamEvent.ToolCallDelta(
                            index = toolCallIndex.of(call),
                            id = call.stringOrNull("id"),
                            name = function?.stringOrNull("name"),
                            arguments = function?.stringOrNull("arguments"),
                            extra = call.optJSONObject("extra_content")?.toString(),
                        ),
                    )
                }
            }

            override fun onClosed(eventSource: EventSource) {
                scanner.finish { send(it) }
                close()
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: okhttp3.Response?) {
                // The body is still open here.
                close(
                    t ?: HttpStatusException(
                        response?.code,
                        response?.let { HttpStatusException.detailOf(errorBody(it)) },
                        response?.let { HttpStatusException.retryAfterOf(it.headers) },
                    ),
                )
            }
        }

        val eventSource = EventSources.createFactory(streamClient).newEventSource(request, listener)
        awaitClose { eventSource.cancel() }
    }

    /**
     * Which call a streamed `tool_calls` fragment belongs to, for one response.
     * Gemini leaves `index` out and sends each call whole in its own chunk, so
     * there a new id is what starts the next call.
     */
    internal class ToolCallIndex {
        private var last = -1
        private var lastId: String? = null

        fun of(call: JSONObject): Int {
            val id = if (call.isNull("id")) null else call.optString("id").ifEmpty { null }
            val index = when {
                call.has("index") -> call.optInt("index")
                last < 0 || (id != null && id != lastId) -> last + 1
                else -> last
            }
            last = index
            if (id != null) lastId = id
            return index
        }
    }

    /**
     * `prompt_tokens` / `completion_tokens` are the OpenAI spec. `timings` is
     * llama.cpp's own, and is preferred for the generation window because it is
     * measured server-side across the whole reply — where our clock can only see
     * the gaps between arriving tokens, and so misses the first one.
     */
    private fun turnStats(usage: JSONObject?, timings: JSONObject?) = TurnStats(
        promptTokens = usage?.intOrNull("prompt_tokens"),
        completionTokens = usage?.intOrNull("completion_tokens"),
        genMs = timings?.msOrNull("predicted_ms"),
        genTokens = timings?.intOrNull("predicted_n"),
    )

    private fun JSONObject.intOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null

    /** Durations come over as fractional milliseconds. */
    private fun JSONObject.msOrNull(key: String): Long? =
        if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() }?.roundToLong() else null

    internal fun buildBody(
        config: Config,
        messages: List<MessageNode>,
        tools: List<Tool>,
        pendingText: String,
        pendingCalls: ToolCalls,
        parameters: Map<String, Any?>,
        thinkingControl: Boolean,
    ): RequestBody {
        val history = ArrayList<Turn>(messages.size)
        for (m in messages) {
            if (m.role != "assistant") {
                if (m.role != "user") {
                    history += Turn(m.role, m.content)
                    continue
                }
                // The model learns which message a file came with, not just that one exists.
                val notes = m.linkedFiles().map { "[Linked file: ${it.name}]" }
                val text = (listOf(m.content) + notes).filter { it.isNotBlank() }.joinToString("\n\n")
                val previous = history.lastOrNull()
                // Two user turns in a row (a compaction card and the message after it, or a
                // message sent under one whose reply was deleted) go as one: strict chat
                // templates such as Gemma's reject a conversation that does not alternate.
                history += if (previous?.role == "user") {
                    history.removeAt(history.size - 1)
                    Turn(
                        "user",
                        listOf(previous.text, text).filter { it.isNotBlank() }.joinToString("\n\n"),
                        previous.attachments + m.attachments,
                    )
                } else {
                    Turn("user", text, m.attachments)
                }
                continue
            }
            // The trace is stored inline so a single content field round-trips
            // through the tree and the database. Replayed as assistant *content*
            // it would invite the model to continue its own old thought, so it
            // is split out: dropped by default, or sent in its own field when
            // the user asks, for models trained to read back their earlier
            // thinking between tool calls.
            val (answer, thought) = history.addCalls(m.content, m.toolCalls(), config.replayReasoning)
            history += Turn("assistant", answer, reasoning = thought)
        }

        // Drop trailing empty assistant placeholder(s): sending
        // {"role":"assistant","content":""} makes llama.cpp-style backends treat
        // it as an assistant prefix to continue. A turn that was stopped while
        // still thinking is empty only after the strip above, so this runs after.
        while (history.isNotEmpty() &&
            history.last().role == "assistant" &&
            history.last().toolCalls.isEmpty() &&
            history.last().text.isBlank()
        ) {
            history.removeAt(history.size - 1)
        }
        // Text after the reply's last marker is a prefill (tool rounds end on
        // their markers). Sent as a trailing assistant turn, which llama.cpp and
        // similar backends continue rather than answer; streamed deltas then
        // carry only the continuation.
        val prefix = history.addCalls(pendingText, pendingCalls, config.replayReasoning).first
        if (prefix.isNotBlank()) history += Turn("assistant", prefix)
        if (tools.isNotEmpty() && config.toolCallLimit > 0) {
            // Joined to the chat's own system prompt: many chat templates allow only one, and only first.
            val system = history.firstOrNull()?.takeIf { it.role == "system" }
            if (system != null) history.removeAt(0)
            val text = listOf(system?.text.orEmpty(), Tools.limitNotice(config.toolCallLimit))
            history.add(0, Turn("system", text.filter { it.isNotBlank() }.joinToString("\n\n")))
        }

        val payload = JSONObject()
            .put("model", config.model)
            .put("stream", true)
            // Asks for the trailing usage chunk that the Properties dialog's
            // token counts come from. Unlike `chat_template_kwargs` below this
            // is part of the OpenAI spec proper, so it is sent unconditionally;
            // a server that ignores it simply never sends the chunk, and the
            // stats then read as unknown.
            .put("stream_options", JSONObject().put("include_usage", true))
        // `chat_template_kwargs` is the llama.cpp / vLLM spelling, and is sent
        // in both directions on purpose: a server started with reasoning off (or
        // a models.ini entry that disables it) only turns thinking back on if
        // the request says so. It is omitted entirely for endpoints that did not
        // identify themselves as supporting it, since a strict OpenAI-compatible
        // server rejects the whole request over one unknown argument.
        if (thinkingControl) {
            payload.put(
                "chat_template_kwargs",
                JSONObject().put("enable_thinking", config.thinking.enabled),
            )
        }
        // A level is the user's own string, sent to any endpoint: picking one is
        // the opt-in, and a server that rejects it says so in the error shown.
        // On without a level leaves the effort to the endpoint, as before.
        val effort = config.thinking.effort
        if (config.thinking.enabled && effort != null) payload.put("reasoning_effort", effort)
        // Only the fields the user took over. Sending a value for the rest would
        // override both the server's own flags and the recommended sampling that
        // llama.cpp reads out of the model's metadata.
        for ((key, value) in config.sampling.parameters()) {
            payload.put(key, value)
        }
        // Left out entirely when none are enabled, so an endpoint without tool
        // support sees exactly the request it always did.
        if (tools.isNotEmpty()) payload.put("tools", JSONArray(tools.map(::definition)))
        for ((key, value) in parameters) {
            payload.put(key, value ?: JSONObject.NULL)
        }

        // Messages go first and by hand, so their attachments can stream from disk.
        val body = JsonStreamBody.Builder().json("{\"messages\":[")
        // Calls since the last user message came from this endpoint and model; older ones may not have.
        // Gemini docs recommend replaying every signature, not just this turn's (it only enforces this turn).
        val turnStart = history.indexOfLast { it.role == "user" }
        history.forEachIndexed { index, turn ->
            if (index > 0) body.json(",")
            body.json("{\"role\":${JSONObject.quote(turn.role)}")
            turn.toolCallId?.let { body.json(",\"tool_call_id\":${JSONObject.quote(it)}") }
            body.json(",\"content\":")
            writeContent(body, turn)
            if (turn.reasoning.isNotEmpty()) body.json(",\"reasoning_content\":${JSONObject.quote(turn.reasoning)}")
            if (turn.toolCalls.isNotEmpty()) {
                body.json(",\"tool_calls\":").json(toolCallsJson(turn.toolCalls, extra = index > turnStart).toString())
            }
            body.json("}")
        }
        // `payload` always holds the model, so its opening brace becomes a comma.
        return body.json("],").json(payload.toString().substring(1)).build()
    }

    private fun errorBody(response: okhttp3.Response): String? =
        runCatching { response.peekBody(ERROR_BODY_BYTES).string() }.getOrNull()

    /** A JSON body, refused past [JSON_BODY_BYTES] rather than read whole into memory. */
    private fun boundedBody(response: okhttp3.Response): String {
        val source = response.body.source()
        if (source.request(JSON_BODY_BYTES + 1)) throw IOException("Response is larger than ${JSON_BODY_BYTES shr 20} MiB")
        return source.buffer.readUtf8()
    }

    private fun Request.Builder.applyAuth(apiKey: String): Request.Builder {
        val key = apiKey.ifEmpty { "local-openai-compatible" }
        return header("Authorization", "Bearer $key")
    }

    private class Turn(
        val role: String,
        val text: String,
        val attachments: List<Attachment> = emptyList(),
        val toolCalls: List<ToolCall> = emptyList(),
        val toolCallId: String? = null,
        /** The trace behind an assistant turn, empty unless replay is on. */
        val reasoning: String = "",
    )

    /**
     * Adds each run of calls in [text] as an assistant turn carrying them, led by
     * the text before it, then one tool turn per result. Returns the text after
     * the last run (the answer, which the caller adds as it sees fit) and, when
     * [replay] is set, the trace thought since; each run carries its own.
     */
    private fun MutableList<Turn>.addCalls(text: String, calls: ToolCalls, replay: Boolean): Pair<String, String> {
        var pending = ""
        val thought = StringBuilder()
        for (segment in ToolText.parse(text, calls)) {
            when (segment) {
                // Only a trace can part two texts; the reply reads on across it.
                is ToolText.Segment.Text -> pending = if (pending.isEmpty()) segment.text else pending + "\n\n" + segment.text
                is ToolText.Segment.Thought -> if (replay) {
                    if (thought.isNotEmpty()) thought.append("\n\n")
                    thought.append(segment.text)
                }
                is ToolText.Segment.Calls -> {
                    add(Turn("assistant", pending, toolCalls = segment.calls, reasoning = thought.toString()))
                    for (call in segment.calls) add(Turn("tool", call.result.orEmpty(), toolCallId = call.id))
                    pending = ""
                    thought.setLength(0)
                }
            }
        }
        return pending to thought.toString()
    }

    private fun definition(tool: Tool): JSONObject = JSONObject()
        .put("type", "function")
        .put(
            "function",
            JSONObject()
                .put("name", tool.name)
                .put("description", tool.description)
                .put("parameters", tool.parameters()),
        )

    private fun toolCallsJson(calls: List<ToolCall>, extra: Boolean): JSONArray = JSONArray().apply {
        for (call in calls) {
            put(
                JSONObject()
                    .put("id", call.id)
                    .put("type", "function")
                    .put("function", JSONObject().put("name", call.name).put("arguments", call.arguments))
                    // Gemini 3 rejects a replayed call without the thought_signature it sent here.
                    .apply {
                        if (extra) {
                            call.extra?.let { runCatching { JSONObject(it) }.getOrNull() }
                                ?.let { put("extra_content", it) }
                        }
                    },
            )
        }
    }

    /**
     * Plain string content unless the turn carries attachments, in which case
     * it becomes an OpenAI content-part array. Attachments lead and the typed
     * text follows, matching the ordering every vision chat template expects.
     *
     * Media bytes are base64-encoded as the body is written, so no encoded copy
     * is ever held in memory. An attachment whose file has gone missing is
     * skipped rather than failing the send.
     */
    private fun writeContent(body: JsonStreamBody.Builder, turn: Turn) {
        val parts = turn.attachments.mapNotNull(::partFor)
        if (parts.isEmpty()) {
            body.json(JSONObject.quote(turn.text))
            return
        }
        body.json("[")
        parts.forEachIndexed { index, part ->
            if (index > 0) body.json(",")
            when (part) {
                is Part.Inline -> body.json(part.json)
                is Part.Encoded -> body.json(part.open).encoded(part.file).json(part.close)
            }
        }
        if (turn.text.isNotBlank()) body.json(",").json(textPart(turn.text).toString())
        body.json("]")
    }

    private sealed interface Part {
        class Inline(val json: String) : Part

        /** [file]'s base64 sits between [open] and [close], inside a JSON string. */
        class Encoded(val open: String, val file: File, val close: String) : Part
    }

    private fun partFor(attachment: Attachment): Part? {
        val file = File(attachment.path)
        return when (attachment.kind) {
            Attachment.Kind.IMAGE -> file.takeIf { it.isFile }?.let {
                Part.Encoded(
                    open = "{\"type\":\"image_url\",\"image_url\":{\"url\":" +
                        openString("data:${attachment.mime};base64,"),
                    file = it,
                    close = "\"}}",
                )
            }

            Attachment.Kind.AUDIO -> file.takeIf { it.isFile }?.let {
                Part.Encoded(
                    open = "{\"type\":\"input_audio\",\"input_audio\":{\"format\":" +
                        JSONObject.quote(audioFormat(attachment.mime)) + ",\"data\":\"",
                    file = it,
                    close = "\"}}",
                )
            }

            // No modality is involved: a text file is just prompt text, so
            // it is inlined with a header naming it.
            Attachment.Kind.TEXT -> runCatching { file.readText() }.getOrNull()?.let {
                Part.Inline(textPart("File: ${attachment.name}\n\n$it").toString())
            }
        }
    }

    /** [text] as a JSON string literal left open, for the base64 that follows. */
    private fun openString(text: String): String = JSONObject.quote(text).dropLast(1)

    private fun textPart(text: String): JSONObject =
        JSONObject().put("type", "text").put("text", text)

    /** llama.cpp accepts only these two spellings; anything else is sent as wav. */
    private fun audioFormat(mime: String): String =
        if (mime == "audio/mpeg" || mime == "audio/mp3") "mp3" else "wav"

    /**
     * `optString` returns the literal "null" for a JSON null value (e.g. the
     * opening `{"role":"assistant","content":null}` chunk), so guard on `isNull`.
     */
    private fun JSONObject.stringOrNull(key: String): String? =
        if (isNull(key)) null else optString(key).ifEmpty { null }

    private fun normalize(baseURL: String): String = baseURL.trimEnd('/')

    companion object {
        // `owned_by` values of servers that honour
        // `chat_template_kwargs.enable_thinking`. Anything else is treated as a
        // strict OpenAI-compatible endpoint, where the argument would 400.
        private val THINKING_CONTROL_VENDORS = setOf("llamacpp", "vllm")

        /** Read of an error body; an error page can be anything. */
        private const val ERROR_BODY_BYTES = 64L * 1024

        /** Read of a models list or /props; a router listing hundreds of models stays far below it. */
        private const val JSON_BODY_BYTES = 4L shl 20
    }
}
