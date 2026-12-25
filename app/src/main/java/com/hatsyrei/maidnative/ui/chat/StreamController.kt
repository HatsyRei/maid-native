package com.hatsyrei.maidnative.ui.chat

import android.os.SystemClock
import com.hatsyrei.maidnative.data.remote.OpenAiClient
import com.hatsyrei.maidnative.data.remote.Retry
import com.hatsyrei.maidnative.domain.Reasoning
import com.hatsyrei.maidnative.domain.TurnStats
import com.hatsyrei.maidnative.domain.tools.Tool
import com.hatsyrei.maidnative.domain.tools.ToolCall
import com.hatsyrei.maidnative.domain.tools.ToolCalls
import com.hatsyrei.maidnative.domain.tools.ToolText
import com.hatsyrei.maidnative.domain.tools.Tools
import com.hatsyrei.maidnative.domain.tree.MessageNode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One publish tick. A null field did not change since the last tick, so the
 * caller keeps the value it already holds rather than taking an identical copy.
 */
internal class StreamUpdate(
    val content: String?,
    val reasoning: String?,
    val calls: ToolCalls?,
    /** Ids of the calls waiting for the user's approval. */
    val awaiting: Set<String>?,
    /** Which retry the request in flight is waiting on, or 0 once one is accepted. */
    val retry: Int? = null,
    /** What failed the attempt [retry] replaces; set whenever [retry] is. */
    val retryCause: Throwable? = null,
)

/**
 * Runs one reply: streams a completion, runs any tools it calls and streams
 * again until the model answers, publishing to the caller at a bounded rate,
 * and rejoins reply and trace once at the end.
 */
internal class StreamController(
    private val scope: CoroutineScope,
    private val client: OpenAiClient,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    // Appending to a StringBuilder is amortised O(1); accumulating with
    // `text + chunk` reallocated and copied the whole reply per token, which is
    // quadratic over a response and was the largest single source of CPU work
    // and GC churn during generation.
    //
    // The request in flight's trace is kept in its own buffer for the same
    // reason: classifying it once, as it arrives, avoids re-scanning the
    // accumulated text every tick. A request that ends in tool calls folds its
    // trace into [content], so earlier traces sit where they were thought.
    private val content = StringBuilder()
    private val reasoning = StringBuilder()

    // Lengths at the last publish, so an idle tick can skip emitting an
    // identical update (and the O(n) `toString` behind it), and so a tick that
    // only grew one of the two does not copy the other.
    private var publishedContent = 0
    private var publishedReasoning = 0

    // Every call of this reply by marker key, including those still running.
    // Their markers sit in [content], so the reply text says where each one ran.
    private val calls = LinkedHashMap<String, ToolCall>()
    private var callsVersion = 0
    private var publishedCallsVersion = 0
    private var rounds = 0

    // Names whose calls wait for the user, and this round's decisions by call id.
    // A gate stays after it is decided, so the loop still finds a denial made out of turn.
    private val ask = HashSet<String>()
    private val gates = HashMap<String, CompletableDeferred<Boolean>>()
    private var gatesVersion = 0
    private var publishedGatesVersion = 0
    private var signal: Channel<Unit>? = null

    // Which retry of the request in flight is under way; 0 when none is.
    private var retry = 0
    private var retryCause: Throwable? = null
    private var publishedRetry = 0

    // Where the request in flight started writing into [content].
    private var roundStart = 0

    // Tool calls of the request in flight, by the index the endpoint gave them.
    private val deltas = sortedMapOf<Int, PendingCall>()

    // Whatever the server reported, plus the two durations we time ourselves.
    // `elapsedRealtime` rather than `currentTimeMillis`: it is monotonic, so an
    // NTP correction or the user changing the clock mid-reply cannot produce a
    // negative duration.
    private var usage = TurnStats()
    private var promptChars = 0
    private var startedAt = 0L
    private var firstTokenAt = 0L
    private var lastTokenAt = 0L
    private var stopped = false

    private var job: Job? = null

    // Chunks are accumulated on an IO thread while the main thread publishes and
    // commits, so every buffer access holds this.
    private val lock = Any()

    // Bumped by every reset and cancel, so a chunk a superseded collector was
    // already holding cannot land in the buffers of the stream that follows.
    private var generation = 0

    fun start(
        config: OpenAiClient.Config,
        conversation: List<MessageNode>,
        tools: List<Tool>,
        ask: Set<String>,
        /** Text the reply starts with; the model is asked to continue it. */
        prefill: String = "",
        /**
         * Held back until this completes, for at most [HEAD_START_MS], so a
         * request sent just before reaches a single-slot server first.
         */
        after: Deferred<Unit>? = null,
        /**
         * How a request the endpoint failed before accepting is sent again. One
         * that fails mid-reply is not: the text so far stands.
         */
        retry: Retry.Policy = Retry.Policy(),
        onUpdate: (StreamUpdate) -> Unit,
        onError: (Throwable) -> Unit,
        onFinish: () -> Unit,
    ) {
        reset()
        val gen = synchronized(lock) {
            this.ask.addAll(ask)
            // Ahead of the first round's `roundStart`, so a reclassified trace never takes it.
            content.append(prefill)
            // The thread as the endpoint is about to read it, which is what the
            // prompt count it returns will describe.
            promptChars = conversation.sumOf { it.content.length }
            generation
        }
        job = scope.launch {
            // Publishing is demand-driven, never timer-driven: the pump sleeps on
            // `pending` and is woken only by an arriving token. A free-running
            // ticker would keep waking the main thread ~30x/second for as long as
            // the request was open, which on a stalled stream is pure drain. An
            // idle TCP socket, by contrast, costs essentially nothing.
            val pending = Channel<Unit>(Channel.CONFLATED)
            signal = pending

            val pump = launch {
                pending.consumeEach {
                    publish()?.let(onUpdate)
                    // Trailing throttle. Tokens arriving inside this window
                    // collapse into the single conflated signal that follows it,
                    // so the UI updates at most once per interval while the first
                    // token of a burst still lands immediately.
                    delay(PUBLISH_INTERVAL_MS)
                }
            }
            // A prefill shows before the first token, which may be a while coming.
            if (prefill.isNotEmpty()) pending.trySend(Unit)
            if (after != null) withTimeoutOrNull(HEAD_START_MS) { after.await() }

            var failure: Throwable? = null
            var refusals = 0
            while (true) {
                val (offered, pendingText, pendingCalls) = synchronized(lock) {
                    // The stats describe the request that produced the answer.
                    startedAt = clock()
                    firstTokenAt = 0L
                    lastTokenAt = 0L
                    roundStart = content.length
                    // Past the call limit the model is told so and gets another turn to
                    // answer in. One that keeps calling is offered no tools, and then cut off.
                    Triple(if (refusals < MAX_REFUSALS) tools else emptyList(), content.toString(), calls.toMap())
                }

                // Collected off the main thread, so a token wakes it only through
                // the throttled pump rather than once per chunk. IO also covers
                // building the request, which reads and base64-encodes every
                // attachment.
                var attempt = 0
                while (true) {
                    val accepted = AtomicBoolean(false)
                    failure = withContext(Dispatchers.IO) {
                        var caught: Throwable? = null
                        client.streamChat(config, conversation, offered, pendingText, pendingCalls, onAccepted = {
                            accepted.set(true)
                            if (setRetry(0, null, gen)) pending.trySend(Unit)
                        })
                            // UNLIMITED rather than the default 64-slot buffer: the SSE
                            // listener publishes with `trySend`, which silently drops a
                            // chunk when the channel is full. Losing a token corrupts the
                            // reply, and the buffer operator fuses with the callbackFlow's
                            // own channel, so this just widens that one channel.
                            .buffer(Channel.UNLIMITED)
                            .catch { caught = it }
                            .collect { chunk ->
                                if (accept(chunk, gen)) pending.trySend(Unit)
                            }
                        caught
                    }
                    val failed = failure ?: break
                    if (accepted.get() || attempt >= retry.retries || !Retry.isRetryable(failed)) break
                    attempt++
                    if (setRetry(attempt, failed, gen)) pending.trySend(Unit)
                    delay(Retry.delayMs(attempt, failed, retry))
                    // The time to the first token is the accepted request's, not the wait's.
                    synchronized(lock) { startedAt = clock() }
                }
                if (failure != null) break

                val requested = beginRound(gen, config.toolCallLimit)
                if (requested.isEmpty() || offered.isEmpty()) break
                pending.trySend(Unit)
                // One at a time, in order; the cards wait together, so they can be decided in any order.
                for ((key, call) in requested) {
                    val result = when {
                        overLimit(key, config.toolCallLimit) -> Tools.overLimit(config.toolCallLimit)
                        synchronized(lock) { gates[call.id] }?.await() == false -> Tools.DECLINED
                        else -> withContext(Dispatchers.IO) { Tools.run(call, offered) }
                    }
                    synchronized(lock) {
                        if (gen == generation) {
                            calls[key] = call.copy(result = result)
                            callsVersion++
                        }
                    }
                    pending.trySend(Unit)
                }
                if (overLimit(requested.last().first, config.toolCallLimit)) refusals++
            }

            pump.cancel()
            failure?.let(onError)
            onFinish()
        }
    }

    /**
     * Closes the request that just ended. Its tool calls, if any, are keyed and
     * their markers appended to the reply, which the next request then
     * continues after. Empty means the model answered.
     */
    private fun beginRound(gen: Int, callLimit: Int): List<Pair<String, ToolCall>> = synchronized(lock) {
        if (gen != generation) return emptyList()
        val requested = deltas.entries.mapNotNull { (index, call) ->
            if (call.name.isEmpty()) return@mapNotNull null
            ToolCall(
                // Some endpoints leave the id out; the reply needs one to point at.
                id = call.id.ifEmpty { "call_${rounds}_$index" },
                name = call.name,
                arguments = call.arguments.toString().ifBlank { "{}" },
                extra = call.extra,
            )
        }.map { call -> (calls.size + 1).toString().also { calls[it] = call } to call }
        deltas.clear()
        if (requested.isEmpty()) return emptyList()
        thoughtBlock()?.let { content.insert(foldAt(), it) }
        reasoning.setLength(0)
        // Forces the emptied trace out even if it regrows to the old length by the next tick.
        publishedReasoning = -1
        rounds++
        callsVersion++
        gates.clear()
        for ((key, call) in requested) {
            if (call.name in ask && !overLimit(key, callLimit)) gates[call.id] = CompletableDeferred()
        }
        gatesVersion++
        while (content.isNotEmpty() && content.last().isWhitespace()) content.setLength(content.length - 1)
        if (content.isNotEmpty()) content.append("\n\n")
        requested.joinTo(content, "\n") { (key, _) -> ToolText.marker(key) }
        content.append("\n\n")
        requested
    }

    /** Calls are keyed by their place in the reply, from 1. */
    private fun overLimit(key: String, limit: Int): Boolean = limit > 0 && key.toInt() > limit

    /**
     * This request's trace as a stored block, or null when it thought nothing.
     * Each request keeps its own, so a reply that thinks again after a tool
     * call shows (and stores) a second trace there instead of growing the first.
     */
    private fun thoughtBlock(): String? {
        val thought = reasoning.toString().trim()
        if (thought.isEmpty()) return null
        return "<think>\n$thought\n</think>\n\n"
    }

    /**
     * Where this request's trace goes: ahead of what the request wrote. The
     * first request's goes ahead of the prefill too, since the model thought
     * before continuing it.
     */
    private fun foldAt(): Int = if (rounds == 0) 0 else roundStart

    /** Lets a waiting call run, or turns it down; a call already decided keeps its decision. */
    fun resolve(id: String, allow: Boolean) {
        synchronized(lock) {
            if (gates[id]?.complete(allow) != true) return
            gatesVersion++
        }
        signal?.trySend(Unit)
    }

    /** Later calls to [names] in this reply run without asking. */
    fun stopAsking(names: Set<String>) = synchronized(lock) { ask.removeAll(names) }

    fun awaitingCalls(): List<ToolCall> = synchronized(lock) {
        calls.values.filter { gates[it.id]?.isCompleted == false }
    }

    /**
     * Unwinds the collector, which trips `awaitClose` in
     * [OpenAiClient.streamChat] and cancels the underlying EventSource — so this
     * releases the socket, not just the UI state. The caller finishes up itself,
     * since `onFinish` dies with the job.
     */
    fun cancel() {
        synchronized(lock) {
            stopped = true
            generation++
        }
        job?.cancel()
    }

    fun reset() = synchronized(lock) {
        generation++
        content.setLength(0)
        reasoning.setLength(0)
        publishedContent = 0
        publishedReasoning = 0
        calls.clear()
        callsVersion = 0
        publishedCallsVersion = 0
        rounds = 0
        ask.clear()
        gates.clear()
        gatesVersion = 0
        publishedGatesVersion = 0
        signal = null
        retry = 0
        retryCause = null
        publishedRetry = 0
        roundStart = 0
        deltas.clear()
        usage = TurnStats()
        promptChars = 0
        startedAt = 0L
        firstTokenAt = 0L
        lastTokenAt = 0L
        stopped = false
    }

    /** False when nothing changed, or [gen] belongs to a superseded stream. */
    private fun setRetry(value: Int, cause: Throwable?, gen: Int): Boolean = synchronized(lock) {
        if (gen != generation || retry == value) return false
        retry = value
        retryCause = cause
        true
    }

    /** False when [gen] belongs to a superseded stream and the event was dropped. */
    private fun accept(event: OpenAiClient.StreamEvent, gen: Int): Boolean = synchronized(lock) {
        if (gen != generation) return false
        when (event) {
            is OpenAiClient.StreamEvent.Usage -> usage = event.stats
            is OpenAiClient.StreamEvent.Text -> {
                val now = clock()
                if (firstTokenAt == 0L) firstTokenAt = now
                lastTokenAt = now
                accept(event.chunk)
            }
            is OpenAiClient.StreamEvent.ToolCallDelta -> {
                val now = clock()
                if (firstTokenAt == 0L) firstTokenAt = now
                lastTokenAt = now
                val call = deltas.getOrPut(event.index) { PendingCall() }
                // Only the first fragment names the call; later ones may repeat it.
                if (call.id.isEmpty() && event.id != null) call.id = event.id
                if (call.name.isEmpty() && event.name != null) call.name = event.name
                event.arguments?.let(call.arguments::append)
                if (call.extra == null && event.extra != null) call.extra = event.extra
            }
        }
        true
    }

    private fun accept(chunk: Reasoning.Chunk) {
        when (chunk) {
            is Reasoning.Chunk.Reply -> content.append(chunk.text)
            is Reasoning.Chunk.Thought -> reasoning.append(chunk.text)
            // A chat template supplied the opening tag, so this request's reply
            // so far was really the trace. Earlier rounds keep their text.
            Reasoning.Chunk.Reclassify -> {
                reasoning.append(content, roundStart, content.length)
                content.setLength(roundStart)
            }
        }
    }

    /** Null when nothing new has arrived since the last tick. */
    private fun publish(): StreamUpdate? = synchronized(lock) {
        // Not `>`: a reclassification shrinks the reply and grows the trace.
        val contentChanged = content.length != publishedContent
        val reasoningChanged = reasoning.length != publishedReasoning
        val callsChanged = callsVersion != publishedCallsVersion
        val gatesChanged = gatesVersion != publishedGatesVersion
        val retryChanged = retry != publishedRetry
        if (!contentChanged && !reasoningChanged && !callsChanged && !gatesChanged && !retryChanged) return null
        publishedContent = content.length
        publishedReasoning = reasoning.length
        publishedCallsVersion = callsVersion
        publishedGatesVersion = gatesVersion
        publishedRetry = retry
        return StreamUpdate(
            content = if (contentChanged) content.toString() else null,
            reasoning = if (reasoningChanged) reasoning.toString() else null,
            calls = if (callsChanged) calls.toMap() else null,
            awaiting = if (gatesChanged) gates.filterValues { !it.isCompleted }.keys.toSet() else null,
            retry = if (retryChanged) retry else null,
            retryCause = if (retryChanged) retryCause else null,
        )
    }

    /** The calls that ran; one cut short by a stop is dropped along with its marker. */
    fun committedCalls(): ToolCalls = synchronized(lock) {
        calls.filterValues { it.result != null }
    }

    /**
     * Rejoins the two buffers into the single string the tree and the database
     * store. Keeping one content column means no schema migration and no second
     * write path; `Reasoning.blocks` takes it apart again once, on render.
     * Earlier requests' traces are already in [content]; only the last one's is
     * still separate.
     *
     * Read from the buffers rather than from published state: [cancel] stops the
     * job mid-cadence, so the last publish can lag them by up to one tick.
     */
    fun committedText(): String = synchronized(lock) {
        val unfinished = calls.filterValues { it.result == null }.keys
        val text = thoughtBlock()?.let { StringBuilder(content).insert(foldAt(), it).toString() } ?: content.toString()
        ToolText.strip(text, unfinished).trim()
    }

    /**
     * What the turn cost, for [committedText]'s node. Read from the buffers for
     * the same reason [committedText] is: [cancel] can land mid-cadence.
     *
     * A stop is recorded rather than inferred, because whether one leaves a
     * token count behind is the endpoint's choice: llama.cpp and OpenAI send
     * `usage` only on a final chunk an abort never reaches, while endpoints that
     * repeat it on every chunk leave their last one. Both keep a duration that
     * must stay out of the averages, and only the flag says so.
     */
    fun finalStats(): TurnStats = synchronized(lock) {
        val reported = usage.copy(stopped = stopped, promptChars = promptChars)
        if (firstTokenAt == 0L) return reported
        return reported.copy(
            // Server timings win where there are any. Ours run between the FIRST
            // and LAST token rather than to "now", so a reply the user stopped
            // reports the rate it was actually producing instead of being
            // penalised for however long the socket then sat open — and they
            // therefore cover one token fewer than arrived.
            // Floored at a tick: a short reply off a fast endpoint can arrive
            // inside one clock granule, and 0 ms is not a divisible window.
            genMs = reported.genMs ?: (lastTokenAt - firstTokenAt).coerceAtLeast(1L),
            genTokens = reported.genTokens
                ?: reported.completionTokens?.minus(1)?.takeIf { it > 0 },
            // Kept out of the generation window, and reported separately: on a
            // cold model load this is dominated by prompt evaluation and would
            // otherwise drag the tokens/sec figure to something that describes
            // the server's startup, not its throughput.
            ttftMs = if (startedAt == 0L) null else firstTokenAt - startedAt,
        )
    }

    private class PendingCall {
        var id = ""
        var name = ""
        val arguments = StringBuilder()
        var extra: String? = null
    }

    private companion object {
        /** Requests answered with a refusal for going over the call limit before tools are withdrawn. */
        const val MAX_REFUSALS = 2

        /** Longest a reply waits on [start]'s `after`. */
        const val HEAD_START_MS = 2_000L

        /**
         * Minimum spacing between UI publishes of a growing reply (~30 Hz).
         * Text streaming reads as perfectly smooth at this rate while doing far
         * less recomposition work than the token rate, which on a fast local
         * endpoint can exceed the display refresh rate.
         */
        const val PUBLISH_INTERVAL_MS = 33L
    }
}
