package vn.tp.yue.ai

import android.content.Context
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.nativecore.YueNative
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A Yue agent client.
 *
 * One user turn is a provider-neutral transcript ([Turn]). Every model step picks the best open route
 * (service + key + model) from [YueAiRouter] and the persisted [YueAiQuota] ledger, so switching service
 * mid-turn keeps finished tool results and already streamed text instead of starting over.
 */
object YueAiClient {
    private const val TAG = "YueAiClient"
    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val MAX_AGENT_STEPS = 7
    private const val MAX_CONTINUATIONS = 2
    private const val SHORT_WAIT_MS = 10_000L
    private const val IMAGE_UPLOAD_GRACE_MS = 8_000L
    private const val CONTINUE_PROMPT =
        "Câu trả lời của bạn vừa bị ngắt giữa chừng. Viết tiếp ngay từ chỗ dừng, không lặp lại phần đã viết, không mở đầu lại."

    /** Test seam: lets unit tests point a service at a local mock server. */
    internal var baseUrlOf: (AiProvider) -> String = { it.defaultBaseUrl }

    /** Models that rejected a feature this session; avoids paying for the same 400 twice. */
    private val noNativeTools = ConcurrentHashMap.newKeySet<String>()
    private val noThinkingConfig = ConcurrentHashMap.newKeySet<String>()

    data class StreamCallbacks(
        val onDelta: suspend (String) -> Unit,
        val onModelSelected: (String) -> Unit = {},
        val onToolStatus: suspend (String) -> Unit = {},
        val onActionCard: suspend (AgentActionCard) -> Unit = {},
        val onSuppressTts: () -> Unit = {}
    )

    /** [resumeAtMs] is set when every route is waiting on a limit and tells when the first one reopens. */
    class AiException(val statusCode: Int, message: String, val resumeAtMs: Long = 0L) : Exception(message)

    private class HttpFailure(val code: Int, val headers: Map<String, String>, val body: String) :
        IOException("HTTP $code")

    /** The model accepted the request but produced nothing within its first-event deadline. */
    private class SlowStart : IOException("No reply in time")

    private sealed class Turn {
        class Text(val fromUser: Boolean, val text: String, val imageBase64: String? = null) : Turn()

        /** [dialect] names the wire format that produced native call objects; empty for XML markup calls. */
        class Tools(
            val text: String,
            val calls: List<YueAgentTools.ToolCall>,
            val results: List<String>,
            val dialect: String
        ) : Turn()
    }

    private class StepOutput(
        val calls: List<YueAgentTools.ToolCall>,
        val text: String,
        val finish: String,
        val dialect: String
    )

    private class TurnRun(
        val ctx: Context,
        val effort: AiEffort,
        val pinnedSmart: Boolean,
        val systemPrompt: String,
        val storedSummary: String,
        val history: List<AiMessage>,
        val hasImage: Boolean,
        val callbacks: StreamCallbacks,
        val mustSaveMemory: Boolean = false
    ) {
        val isVi = Locale.getDefault().language.equals("vi", ignoreCase = true)
        val ledger = YueAiQuota.ledger(ctx)
        val turns = ArrayList<Turn>()
        val emitted = StringBuilder()
        var lastRoute: AiRoute? = null
        var groundingMetadata: JSONObject? = null
        val collectedFacts = StringBuilder()
    }

    private val SIDE_EFFECT_TOOLS = setOf(
        "open_in_yue", "browser_control", "set_timer", "set_alarm", "open_app", "device_action",
        "prepare_call_or_sms", "handoff_assistant", "nhacquan_bridge", "tppi_bridge"
    )
    private val TPPI_CONTROL_ACTIONS = setOf(
        "set_smart_charge", "set_charge_limit", "set_overnight_protection",
        "set_charge_turbo", "set_bypass_charging", "set_hardware_cutoff",
        "trigger_cooling", "freeze_app", "open_screen", "cooling", "freeze", "navigate"
    )
    private val MULTI_REQUEST_RE = Regex("(?i)(,|;|\\n|(?<![\\p{L}])(rồi|roi|và|va|sau đó|sau do|xong|đồng thời|and|then)(?![\\p{L}]))")
    private val QUESTION_OR_MEMORY_RE = Regex("(?i)(\\?|(?<![\\p{L}])(tại sao|tai sao|vì sao|vi sao|có nên|co nen|như thế nào|nhu the nao|giải thích|giai thich|so sánh|so sanh|phân tích|phan tich|ghi nhớ|ghi nho|nhớ giúp|nho giup)(?![\\p{L}]))")
    private val NHACQUAN_RE = Regex("(?i)(nhạc quán|nhac quan|tri âm|tri am|chiếu âm|chieu am|chiếu ảnh|chieu anh)")

    suspend fun streamAgentChat(
        ctx: Context,
        prompt: String,
        history: List<AiMessage>,
        systemPrompt: String,
        imageBase64: String? = null,
        enableTools: Boolean = true,
        currentSessionId: Long = -1L,
        storedSummary: String = "",
        forcedEffort: AiEffort? = null,
        extraToolGroups: Set<YueAgentTools.ToolGroup> = emptySet(),
        callbacks: StreamCallbacks
    ): String = withContext(Dispatchers.IO) {
        if (!YueNative.ensureLoaded()) throw AiException(500, "NATIVE_CORE_MISSING")
        val tier = YueAiKeyStore.getTier(ctx)
        val hasImage = !imageBase64.isNullOrBlank()
        val previousUser = history.lastOrNull { it.role == "user" && it.content.isNotBlank() }?.content.orEmpty()
        val effort = forcedEffort ?: YueAiRouter.effortFor(
            tier, prompt, previousUser, hasImage, systemPrompt.contains("<untrusted_screen_context>")
        )
        val run = TurnRun(
            ctx, effort, tier == AiModelTier.SMART, systemPrompt, storedSummary, history, hasImage, callbacks,
            mustSaveMemory = enableTools && YueAgentTools.mustSaveMemory(prompt)
        )
        run.turns.add(Turn.Text(fromUser = true, text = prompt, imageBase64 = imageBase64))

        if (enableTools && NHACQUAN_RE.containsMatchIn(prompt)) {
            CoroutineScope(Dispatchers.IO).launch { YueEcosystemBridge.warmup(ctx) }
        }
        if (enableTools && YueAgentTools.TPPI_RE.containsMatchIn(prompt)) {
            CoroutineScope(Dispatchers.IO).launch { YueTppiBridge.warmup(ctx) }
        }
        val tools = if (enableTools) {
            val base = YueAgentTools.selectRelevantGroups(toolIntentQuery(prompt, previousUser)) + extraToolGroups
            if (YueAnswerCheck.mustHaveSource(prompt)) base + YueAgentTools.ToolGroup.CORE else base
        } else {
            emptySet()
        }
        val executed = HashMap<String, YueAgentTools.ToolExecResult>()
        var continuations = 0
        var step = 0

        try {
            while (step < MAX_AGENT_STEPS) {
                // The last step may not call tools, so the turn always ends with an answer.
                val out = runStep(run, tools, allowCalls = step < MAX_AGENT_STEPS - 1)
                if (out.calls.isEmpty()) {
                    val cutOff = out.finish.equals("MAX_TOKENS", true) || out.finish.equals("length", true)
                    if (!cutOff || continuations >= MAX_CONTINUATIONS) break
                    continuations++
                    run.turns.add(Turn.Text(fromUser = false, text = out.text))
                    run.turns.add(Turn.Text(fromUser = true, text = CONTINUE_PROMPT))
                    continue
                }
                step++
                val results = executeTools(run, out.calls, currentSessionId, executed, prompt, previousUser)
                for (i in out.calls.indices) {
                    val toolName = out.calls[i].name
                    if (toolName == "web_search" || toolName == "fetch_page_text" || toolName == "read_current_page") {
                        val remain = 16_000 - run.collectedFacts.length
                        if (remain > 0) {
                            run.collectedFacts.append(results.getOrNull(i)?.json?.toString().orEmpty().take(remain)).append('\n')
                        }
                    }
                }
                directReplyFor(prompt, out.calls, results, callbacks)?.let { reply ->
                    if (run.emitted.isEmpty()) emit(run, reply)
                    return@withContext run.emitted.toString()
                }
                run.turns.add(Turn.Tools(out.text, out.calls, results.map { it.json.toString() }, out.dialect))
                if (run.emitted.isNotEmpty() && !run.emitted.endsWith("\n")) emit(run, "\n\n")
            }
        } finally {
            YueAiQuota.persist(ctx)
            if (currentCoroutineContext().isActive) callbacks.onToolStatus("")
        }
        val base = run.emitted.toString().trim()
        if (run.groundingMetadata == null && run.collectedFacts.isEmpty()) {
            if (enableTools && YueAnswerCheck.mustHaveSource(prompt) && YueAnswerCheck.unknownNumbers(base, "").isNotEmpty()) {
                return@withContext "$base\n\n${run.ctx.getString(vn.tp.yue.R.string.ai_unsourced_figures_note)}"
            }
            return@withContext base
        }
        var verified = base
        val sources = ArrayList<Pair<String, String>>()
        if (run.groundingMetadata != null) {
            verified = YueAnswerCheck.citeFromGrounding(verified, run.groundingMetadata, sources)
            val newLinks = sources.filter { (_, uri) -> !verified.contains(uri) }
            if (newLinks.isNotEmpty()) {
                val heading = if (run.isVi) "\n\nNguồn:" else "\n\nSources:"
                verified += heading + newLinks.joinToString("") { (label, uri) -> "\n- $label: $uri" }
            }
        }
        if (enableTools && run.collectedFacts.isNotEmpty()) {
            verified = YueAnswerCheck.markUnsourced(
                verified, run.collectedFacts.toString(),
                trustCites = run.groundingMetadata != null, isVi = run.isVi
            )
        }
        verified
    }

    /** Short tool-free helper (conversation summaries); always uses the light models. */
    suspend fun quickComplete(ctx: Context, prompt: String, systemPrompt: String): String =
        streamAgentChat(
            ctx, prompt, emptyList(), systemPrompt, enableTools = false,
            forcedEffort = AiEffort.QUICK, callbacks = StreamCallbacks(onDelta = {})
        )

    /** True while the main light model still has comfortable headroom for background work. */
    fun hasSpareQuota(ctx: Context): Boolean {
        val ledger = YueAiQuota.ledger(ctx)
        val provider = YueAiKeyStore.getConfiguredPoolProviders(ctx).firstOrNull() ?: return false
        val key = YueAiKeyStore.getKeyPool(ctx, provider).firstOrNull() ?: return false
        val model = YueAiModelCatalog.resolve(ctx, provider, AiEffort.QUICK).firstOrNull() ?: return false
        return ledger.blockedUntil(provider, key, model) == 0L && !ledger.isRunningLow(provider, key, model)
    }

    /** Opens the TLS connection while the user is still typing; the pooled socket saves a handshake later. */
    fun prewarm(ctx: Context) {
        val provider = YueAiKeyStore.getConfiguredPoolProviders(ctx).firstOrNull() ?: return
        if (provider == AiProvider.CUSTOM) return
        runCatching {
            val conn = URL(provider.defaultBaseUrl).openConnection() as HttpURLConnection
            conn.requestMethod = "HEAD"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = CONNECT_TIMEOUT_MS
            conn.responseCode
        }
    }

    // region step execution

    private suspend fun runStep(run: TurnRun, tools: Set<YueAgentTools.ToolGroup>, allowCalls: Boolean): StepOutput {
        var waited = false
        while (true) {
            val routes = planRoutes(run, tools)
            // When every route is closed, a merely busy one is still worth a try; spent limits are not.
            val allClosed = routes.all { run.ledger.blockedUntil(it.provider, it.key, it.model) > 0L }
            val cursor = AiRouteCursor(routes) {
                if (allClosed && run.ledger.blockKind(it.provider, it.key, it.model) == AiBlockKind.BUSY) 0L
                else run.ledger.blockedUntil(it.provider, it.key, it.model)
            }
            var lastError: AiException? = null
            var offlineOnly = true

            while (true) {
                val route = cursor.next() ?: break
                val previous = run.lastRoute
                if (previous != null && previous.provider != route.provider) {
                    run.callbacks.onToolStatus(
                        if (run.isVi) "Đang chuyển sang ${route.provider.displayName}..."
                        else "Switching to ${route.provider.displayName}..."
                    )
                }
                run.lastRoute = route
                run.callbacks.onModelSelected(
                    if (route.provider == AiProvider.GEMINI) route.model else "${route.provider.displayName} / ${route.model}"
                )
                val emittedBefore = run.emitted.length
                try {
                    val out = executeRoute(run, route, tools, allowCalls, hasFallback = cursor.hasNext())
                    if (out.calls.isNotEmpty() || out.text.isNotBlank()) return out
                    offlineOnly = false
                    lastError = AiException(502, "EMPTY_REPLY ${out.finish}")
                    Log.w(TAG, "empty reply ${route.provider.id}/${route.model} finish=${out.finish}")
                } catch (e: HttpFailure) {
                    offlineOnly = false
                    lastError = recordFailure(run.ledger, route, e)
                    Log.w(TAG, "route ${route.provider.id}/${route.model} http=${e.code}")
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    if (e !is UnknownHostException) {
                        offlineOnly = false
                        run.ledger.markBusy(route.provider, route.key, route.model, slow = e is SlowStart)
                    }
                    lastError = AiException(504, e.message ?: "Network timeout")
                    Log.w(TAG, "route ${route.provider.id}/${route.model} io=${e.javaClass.simpleName}")
                }
                // The stream broke after visible text: keep it and let the next route finish the sentence.
                if (run.emitted.length > emittedBefore) {
                    run.turns.add(Turn.Text(fromUser = false, text = run.emitted.substring(emittedBefore)))
                    run.turns.add(Turn.Text(fromUser = true, text = CONTINUE_PROMPT))
                }
            }

            val resumeAt = cursor.earliestResumeMs()
            val wait = resumeAt - System.currentTimeMillis()
            if (!waited && resumeAt > 0L && wait <= SHORT_WAIT_MS) {
                waited = true
                run.callbacks.onToolStatus(if (run.isVi) "Đợi hạn mức mở lại vài giây..." else "Waiting a few seconds for quota...")
                delay(wait.coerceAtLeast(0L) + 300L)
                continue
            }
            if (cursor.attempts > 0 && offlineOnly) throw AiException(0, "OFFLINE")
            throw noRouteError(run, routes, lastError, resumeAt)
        }
    }

    /** Stores what a failed response says about quota or the key, and returns the error to surface. */
    private fun recordFailure(ledger: AiQuotaLedger, route: AiRoute, e: HttpFailure): AiException {
        val block = AiQuotaLedger.classify(route.provider, e.code, e.headers, e.body, System.currentTimeMillis())
        if (block != null) {
            if (e.code >= 500) ledger.markBusy(route.provider, route.key, route.model, slow = false)
            else ledger.apply(route.provider, route.key, route.model, block)
        }
        if (block?.kind == AiBlockKind.BAD_KEY) return AiException(401, "BAD_KEY")
        return AiException(e.code, "${route.model} (${e.code}): ${e.body.take(180)}")
    }

    private fun noRouteError(run: TurnRun, routes: List<AiRoute>, last: AiException?, resumeAt: Long): AiException {
        if (routes.isEmpty()) return AiException(401, if (run.hasImage) "NO_VISION_MODEL" else "NO_API_KEY")
        val kinds = routes.mapNotNull { run.ledger.blockKind(it.provider, it.key, it.model) }
        val limited = kinds.any { it == AiBlockKind.MINUTE || it == AiBlockKind.DAY }
        if (kinds.size == routes.size) {
            if (limited) {
                val reopen = routes.filter {
                    val k = run.ledger.blockKind(it.provider, it.key, it.model)
                    k == AiBlockKind.MINUTE || k == AiBlockKind.DAY || k == AiBlockKind.BUSY
                }.minOfOrNull { run.ledger.blockedUntil(it.provider, it.key, it.model) } ?: resumeAt
                return AiException(429, "QUOTA", reopen)
            }
            if (kinds.all { it == AiBlockKind.BAD_KEY }) return AiException(401, "BAD_KEY")
        }
        return last ?: AiException(503, "NO_ROUTE", resumeAt)
    }

    private fun planRoutes(run: TurnRun, tools: Set<YueAgentTools.ToolGroup>): List<AiRoute> {
        val fixedChars = run.systemPrompt.length + YueAgentTools.approxSchemaChars(tools) + run.turns.sumOf { turnChars(it) }
        val all = ArrayList<AiRoute>()
        for (p in YueAiKeyStore.getConfiguredPoolProviders(run.ctx)) {
            val keys = YueAiKeyStore.getKeyPool(run.ctx, p).ifEmpty { if (p == AiProvider.CUSTOM) listOf("") else emptyList() }
            for (m in YueAiModelCatalog.resolve(run.ctx, p, run.effort)) {
                if (run.hasImage && !YueAiRouter.supportsVision(p, m)) continue
                for (k in keys) all.add(AiRoute(p, k, m))
            }
        }
        val fitting = all.filter { fixedChars <= YueAiRouter.promptCharBudget(it.provider) }
        val routes = fitting.ifEmpty { all }
        // Staying on the same model keeps its thought signatures and warm connection.
        val last = run.lastRoute
        return if (last != null && last in routes) listOf(last) + (routes - last) else routes
    }

    private fun turnChars(t: Turn): Int = when (t) {
        is Turn.Text -> t.text.length
        is Turn.Tools -> t.text.length + t.results.sumOf { minOf(it.length, GROQ_RESULT_CHARS) }
    }

    private suspend fun emit(run: TurnRun, text: String) {
        if (text.isEmpty()) return
        run.emitted.append(text)
        run.callbacks.onDelta(text)
    }

    private suspend fun executeRoute(
        run: TurnRun,
        route: AiRoute,
        tools: Set<YueAgentTools.ToolGroup>,
        allowCalls: Boolean,
        hasFallback: Boolean
    ): StepOutput {
        val id = "${route.provider.id}/${route.model}"
        while (true) {
            val isGemini = route.provider == AiProvider.GEMINI
            val nativeTools = tools.isNotEmpty() && !route.model.startsWith("gemma") && id !in noNativeTools
            val useThinking = id !in noThinkingConfig
            val body = if (isGemini) geminiBody(run, route, tools, nativeTools, allowCalls, useThinking)
            else openAiBody(run, route, tools, nativeTools, allowCalls, useThinking)
            try {
                return streamOnce(run, route, body, hasFallback)
            } catch (e: HttpFailure) {
                val rejected = e.code == 400 || e.code == 422
                when {
                    rejected && useThinking && REASONING_REJECTED_RE.containsMatchIn(e.body) -> noThinkingConfig.add(id)
                    rejected && nativeTools && TOOLS_REJECTED_RE.containsMatchIn(e.body) -> noNativeTools.add(id)
                    else -> throw e
                }
            }
        }
    }

    private val REASONING_REJECTED_RE = Regex("(?i)(thinking|reasoning)")
    private val TOOLS_REJECTED_RE = Regex("(?i)(tool|function)")

    private suspend fun streamOnce(run: TurnRun, route: AiRoute, body: JSONObject, hasFallback: Boolean): StepOutput {
        val isGemini = route.provider == AiProvider.GEMINI
        val url = if (isGemini) "${baseUrlOf(route.provider)}/v1beta/models/${route.model}:streamGenerateContent?alt=sse"
        else openAiEndpoint(run.ctx, route.provider)
        val gate = AiDeltaGate()
        val names = LinkedHashMap<Int, YueAgentTools.ToolCall>()
        val args = HashMap<Int, StringBuilder>()
        var finish = ""
        var tokens = 0L
        var geminiIndex = 0

        run.ledger.recordRequest(route.provider, route.key, route.model)
        // With nothing left to switch to, a slow answer beats none, so only the socket timeout applies.
        val firstEventMs = if (!hasFallback) 0L else YueAiRouter.firstEventTimeoutMs(
            route, run.effort, run.pinnedSmart, run.systemPrompt.length + run.turns.sumOf { turnChars(it) }
        ) + if (run.hasImage) IMAGE_UPLOAD_GRACE_MS else 0L
        val tStartMs = System.currentTimeMillis()
        var firstTextMs = 0L
        val headers = postSse(url, route, body, YueAiRouter.readTimeoutMs(run.effort), firstEventMs) { json ->
            if (json == "[DONE]") {
                if (finish.isEmpty()) finish = "stop"
                return@postSse
            }
            if (isGemini && json.contains("groundingMetadata")) {
                runCatching {
                    JSONObject(json).optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("groundingMetadata")
                }.getOrNull()?.let { run.groundingMetadata = it }
            }
            val raw = YueNative.nativeAiParseSseEvent(if (isGemini) "gemini" else "openai", json)
            val events = runCatching { JSONObject(raw).optJSONArray("events") }.getOrNull() ?: return@postSse
            for (i in 0 until events.length()) {
                val ev = events.optJSONObject(i) ?: continue
                when (ev.optString("type")) {
                    "text" -> {
                        val chunk = gate.feed(ev.optString("text"))
                        if (firstTextMs == 0L && chunk.isNotEmpty()) {
                            firstTextMs = (System.currentTimeMillis() - tStartMs).coerceAtLeast(1L)
                        }
                        emit(run, chunk)
                    }
                    "tool_call" -> {
                        val idx = if (isGemini) geminiIndex++ else ev.optInt("index")
                        val old = names[idx]
                        names[idx] = YueAgentTools.ToolCall(
                            id = ev.optString("id").ifEmpty { old?.id.orEmpty() },
                            name = ev.optString("name").ifEmpty { old?.name.orEmpty() },
                            argsJson = "",
                            thoughtSignature = ev.optString("thought_sig").ifEmpty { old?.thoughtSignature.orEmpty() }
                        )
                        args.getOrPut(idx) { StringBuilder() }.append(ev.optString("args_chunk"))
                    }
                    "finish" -> finish = ev.optString("reason")
                    "usage" -> tokens = ev.optLong("in") + ev.optLong("out")
                    "error" -> throw HttpFailure(ev.optInt("code", 500), emptyMap(), ev.optString("message"))
                }
            }
        }
        emit(run, gate.finish())
        // A clean close without any finish marker is a dropped stream, not a complete answer.
        if (finish.isEmpty() && route.provider != AiProvider.CUSTOM) throw IOException("Stream ended early")
        run.ledger.recordSuccess(
            route.provider, route.key, route.model, tokens,
            headers["x-ratelimit-limit-requests"]?.toIntOrNull()?.takeIf { route.provider == AiProvider.GROQ } ?: 0
        )
        val totalMs = (System.currentTimeMillis() - tStartMs).coerceAtLeast(1L)
        if (firstTextMs > 0L) {
            YueAiLatencyStats.record(run.ctx, route.provider.id, route.model, firstTextMs, totalMs)
        }

        val native = names.entries.filter { it.value.name.isNotEmpty() }.map { (idx, c) ->
            c.copy(
                id = c.id.ifEmpty { if (isGemini) "" else "call_$idx" },
                argsJson = args[idx]?.toString().orEmpty().ifBlank { "{}" }
            )
        }
        val text = gate.visible.toString()
        if (native.isNotEmpty()) return StepOutput(native, text, finish, if (isGemini) "gemini:${route.model}" else "openai")
        return StepOutput(parseXmlCalls(gate.toolMarkup.toString()), text, finish, "")
    }

    /** Streams one SSE request; returns lower-cased response headers. Cancelling the job closes the socket at once. */
    private suspend fun postSse(
        url: String,
        route: AiRoute,
        body: JSONObject,
        readTimeoutMs: Int,
        firstEventMs: Long,
        queryKeyFallback: Boolean = false,
        onEvent: suspend (String) -> Unit
    ): Map<String, String> = coroutineScope {
        val effUrl = if (route.provider == AiProvider.GEMINI && queryKeyFallback && route.key.isNotEmpty()) {
            val sep = if ('?' in url) '&' else '?'
            "$url${sep}key=${java.net.URLEncoder.encode(route.key, "UTF-8")}"
        } else url
        val conn = openPost(effUrl, route, readTimeoutMs, "application/json; charset=utf-8", omitGeminiHeader = queryKeyFallback)
        var done = false
        val started = AtomicBoolean(false)
        val gaveUp = AtomicBoolean(false)
        val deadline = if (firstEventMs <= 0L) null else launch(Dispatchers.Default) {
            delay(firstEventMs)
            if (started.compareAndSet(false, true)) {
                gaveUp.set(true)
                conn.disconnect()
            }
        }
        val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                if (!done) conn.disconnect()
            }
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val headers = headersOf(conn)
            if (code !in 200..299) {
                val err = readError(conn)
                done = true
                if (route.provider == AiProvider.GEMINI && !queryKeyFallback && route.key.startsWith("AQ.") &&
                    code in listOf(400, 401, 403) &&
                    (err.contains("API_KEY_INVALID", true) || err.contains("API key not valid", true))
                ) {
                    return@coroutineScope postSse(url, route, body, readTimeoutMs, firstEventMs, queryKeyFallback = true, onEvent = onEvent)
                }
                throw HttpFailure(code, headers, err)
            }
            // Reading to the end (no disconnect) returns the socket to the pool for the next step.
            conn.inputStream.bufferedReader().use { reader ->
                while (true) {
                    ensureActive()
                    val line = reader.readLine() ?: break
                    if (!line.startsWith("data:")) continue
                    val json = line.substring(5).trim()
                    if (json.isEmpty()) continue
                    if (!started.getAndSet(true)) deadline?.cancel()
                    if (gaveUp.get()) throw SlowStart()
                    onEvent(json)
                }
            }
            if (gaveUp.get()) throw SlowStart()
            done = true
            headers
        } catch (e: IOException) {
            // Closing the socket surfaces as a generic I/O error; report the real reason.
            throw if (gaveUp.get() && e !is HttpFailure) SlowStart() else e
        } finally {
            deadline?.cancel()
            watcher.cancel()
        }
    }

    private fun openPost(
        url: String,
        route: AiRoute,
        readTimeoutMs: Int,
        contentType: String,
        omitGeminiHeader: Boolean = false
    ): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", contentType)
            if (route.key.isNotEmpty()) {
                if (route.provider == AiProvider.GEMINI) {
                    if (!omitGeminiHeader) setRequestProperty("x-goog-api-key", route.key)
                } else setRequestProperty("Authorization", "Bearer ${route.key}")
            }
        }

    private fun headersOf(conn: HttpURLConnection): Map<String, String> {
        val out = HashMap<String, String>()
        for ((k, v) in conn.headerFields) if (k != null && !v.isNullOrEmpty()) out[k.lowercase(Locale.ROOT)] = v[0]
        return out
    }

    private fun readError(conn: HttpURLConnection): String =
        runCatching { conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty().take(8_000) }.getOrDefault("")

    private val LOCAL_HTTP_RE = Regex("^http://(127\\.0\\.0\\.1|localhost)(:|/|$)")

    private fun openAiEndpoint(ctx: Context, provider: AiProvider): String {
        val base = if (provider == AiProvider.CUSTOM) YueAiKeyStore.getCustomBaseUrl(ctx) else baseUrlOf(provider)
        if (base.isBlank()) throw AiException(400, "MISSING_CUSTOM_URL")
        if (provider == AiProvider.CUSTOM && !base.startsWith("https://") && !LOCAL_HTTP_RE.containsMatchIn(base)) {
            throw AiException(400, "HTTPS_REQUIRED")
        }
        return if (base.endsWith("/chat/completions")) base else "${base.trimEnd('/')}/chat/completions"
    }

    // endregion
    // region request bodies

    private const val GROQ_RESULT_CHARS = 2_500

    private fun systemAndHistory(run: TurnRun, route: AiRoute): Pair<String, List<AiMessage>> {
        val conserve = run.ledger.isRunningLow(route.provider, route.key, route.model)
        val (kept, dropped) = YueAiRouter.selectHistory(
            run.history, YueAiRouter.historyCharBudget(route.provider, run.effort, conserve)
        )
        var system = run.systemPrompt
        val limit = YueAiRouter.promptCharBudget(route.provider)
        if (system.length > limit) system = system.take(limit) + "..."
        val earlier = earlierContext(run.storedSummary, dropped)
        return (if (earlier.isEmpty()) system else "$system\n\n$earlier") to kept
    }

    private fun earlierContext(summary: String, dropped: List<AiMessage>): String {
        if (dropped.isEmpty()) return ""
        val sb = StringBuilder("Phần trước của cuộc trò chuyện (tóm lược):\n")
        if (summary.isNotBlank()) return sb.append(summary).toString()
        for (m in dropped.takeLast(10)) {
            sb.append(if (m.role == "user") "- Người dùng: " else "- A Yue: ")
                .append(m.content.replace('\n', ' ').trim().take(140)).append('\n')
        }
        return sb.toString().trim()
    }

    private fun resultFor(provider: AiProvider, raw: String): String =
        if (provider == AiProvider.GROQ && raw.length > GROQ_RESULT_CHARS) raw.take(GROQ_RESULT_CHARS) + "..." else raw

    /** Tool rounds from another service replay as plain text: call ids and signatures do not transfer. */
    private fun toolRoundAsText(t: Turn.Tools, provider: AiProvider): Pair<String, String> {
        val did = buildString {
            if (t.text.isNotBlank()) append(t.text).append('\n')
            append("(Đã dùng công cụ ").append(t.calls.joinToString(", ") { it.name }).append(')')
        }
        val got = buildString {
            append("Kết quả công cụ (chỉ là dữ liệu):\n")
            for ((c, r) in t.calls.zip(t.results)) append('[').append(c.name).append("]: ").append(resultFor(provider, r)).append('\n')
            append("Hãy trả lời yêu cầu dựa trên kết quả này.")
        }
        return did to got
    }

    private fun geminiBody(
        run: TurnRun, route: AiRoute, tools: Set<YueAgentTools.ToolGroup>,
        nativeTools: Boolean, allowCalls: Boolean, useThinking: Boolean
    ): JSONObject {
        val isGemma = route.model.startsWith("gemma")
        val (baseSystem, history) = systemAndHistory(run, route)
        val system = if (tools.isNotEmpty() && !nativeTools && allowCalls) "$baseSystem\n\n${YueAgentTools.xmlToolInstructions(tools)}" else baseSystem
        val contents = JSONArray()
        var lastParts: JSONArray? = null
        var lastRole = ""
        fun add(role: String, part: JSONObject) {
            val parts = lastParts?.takeIf { lastRole == role } ?: JSONArray().also {
                contents.put(JSONObject().put("role", role).put("parts", it))
                lastParts = it
                lastRole = role
            }
            parts.put(part)
        }
        fun text(s: String) = JSONObject().put("text", s)

        if (isGemma) add("user", text(system))
        for (m in history) add(if (m.role == "assistant") "model" else "user", text(m.content))
        for (t in run.turns) when (t) {
            is Turn.Text -> {
                add(if (t.fromUser) "user" else "model", text(t.text))
                if (!t.imageBase64.isNullOrBlank()) {
                    add("user", JSONObject().put("inlineData", JSONObject().put("mimeType", "image/jpeg").put("data", t.imageBase64)))
                }
            }
            is Turn.Tools -> if (nativeTools && t.dialect == "gemini:${route.model}") {
                if (t.text.isNotBlank()) add("model", text(t.text))
                for (c in t.calls) {
                    val call = JSONObject().put("name", c.name).put("args", runCatching { JSONObject(c.argsJson) }.getOrElse { JSONObject() })
                    if (c.id.isNotBlank()) call.put("id", c.id)
                    val part = JSONObject().put("functionCall", call)
                    if (c.thoughtSignature.isNotBlank()) part.put("thoughtSignature", c.thoughtSignature)
                    add("model", part)
                }
                for ((c, r) in t.calls.zip(t.results)) {
                    val resp = JSONObject().put("name", c.name).put("response", JSONObject(r))
                    if (c.id.isNotBlank()) resp.put("id", c.id)
                    add("user", JSONObject().put("functionResponse", resp))
                }
            } else {
                val (did, got) = toolRoundAsText(t, route.provider)
                add("model", text(did))
                add("user", text(got))
            }
        }

        val gen = JSONObject().put("maxOutputTokens", YueAiRouter.maxOutputTokens(route.provider, run.effort))
        if (useThinking) {
            YueAiRouter.geminiThinkingLevel(route.model, run.effort, run.pinnedSmart)
                ?.let { gen.put("thinkingConfig", JSONObject().put("thinkingLevel", it)) }
        }
        val body = JSONObject().put("contents", contents).put("generationConfig", gen)
        if (!isGemma) body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(text(system))))
        if (nativeTools) {
            body.put("tools", JSONArray().put(JSONObject().put("functionDeclarations", YueAgentTools.geminiFunctionDeclarations(tools))))
            val mode = when {
                !allowCalls -> JSONObject().put("mode", "NONE")
                run.mustSaveMemory && run.turns.none { it is Turn.Tools } ->
                    JSONObject().put("mode", "ANY").put("allowedFunctionNames", JSONArray().put("save_memory"))
                else -> null
            }
            if (mode != null) body.put("toolConfig", JSONObject().put("functionCallingConfig", mode))
        }
        return body
    }

    private fun openAiBody(
        run: TurnRun, route: AiRoute, tools: Set<YueAgentTools.ToolGroup>,
        nativeTools: Boolean, allowCalls: Boolean, useThinking: Boolean
    ): JSONObject {
        val (baseSystem, history) = systemAndHistory(run, route)
        val system = if (tools.isNotEmpty() && !nativeTools && allowCalls) "$baseSystem\n\n${YueAgentTools.xmlToolInstructions(tools)}" else baseSystem
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        fun add(role: String, content: Any) {
            val prev = messages.optJSONObject(messages.length() - 1)
            val prevText = prev?.opt("content")
            if (role != "system" && content is String && prevText is String && prev.optString("role") == role && !prev.has("tool_calls")) {
                prev.put("content", "$prevText\n\n$content")
            } else messages.put(JSONObject().put("role", role).put("content", content))
        }
        for (m in history) add(m.role, m.content)
        for (t in run.turns) when (t) {
            is Turn.Text -> if (!t.imageBase64.isNullOrBlank()) {
                add(
                    "user",
                    JSONArray()
                        .put(JSONObject().put("type", "text").put("text", t.text))
                        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,${t.imageBase64}")))
                )
            } else add(if (t.fromUser) "user" else "assistant", t.text)
            is Turn.Tools -> if (nativeTools && t.dialect == "openai") {
                val calls = JSONArray()
                for (c in t.calls) {
                    calls.put(
                        JSONObject().put("id", c.id).put("type", "function")
                            .put("function", JSONObject().put("name", c.name).put("arguments", c.argsJson))
                    )
                }
                messages.put(JSONObject().put("role", "assistant").put("content", t.text).put("tool_calls", calls))
                for ((c, r) in t.calls.zip(t.results)) {
                    messages.put(JSONObject().put("role", "tool").put("tool_call_id", c.id).put("content", resultFor(route.provider, r)))
                }
            } else {
                val (did, got) = toolRoundAsText(t, route.provider)
                add("assistant", did)
                add("user", got)
            }
        }

        val body = JSONObject()
            .put("model", route.model)
            .put("messages", messages)
            .put("temperature", 0.6)
            .put("max_tokens", YueAiRouter.maxOutputTokens(route.provider, run.effort))
            .put("stream", true)
        if (route.provider == AiProvider.GROQ && useThinking) {
            YueAiRouter.groqReasoningEffort(route.model, run.effort)?.let { body.put("reasoning_effort", it) }
            if (route.model.contains("gpt-oss")) body.put("include_reasoning", false)
        } else if (route.provider == AiProvider.FREEAI) {
            YueAiRouter.freeAiReasoningEffort(route.model, run.effort)?.let { body.put("reasoning_effort", it) }
        }
        if (nativeTools) {
            body.put("tools", YueAgentTools.openAiToolsArray(tools))
            if (!allowCalls) body.put("tool_choice", "none")
        }
        return body
    }

    // endregion
    // region tools

    /** Short follow-ups ("còn ngày mai?") borrow the previous question so the right tools stay available. */
    private fun toolIntentQuery(prompt: String, previousUser: String): String {
        val p = prompt.trim()
        return if (p.length >= 45 || previousUser.isBlank()) p else "${previousUser.take(140)} $p"
    }

    private suspend fun executeTools(
        run: TurnRun,
        calls: List<YueAgentTools.ToolCall>,
        sessionId: Long,
        executed: MutableMap<String, YueAgentTools.ToolExecResult>,
        userText: String,
        previousUser: String
    ): List<YueAgentTools.ToolExecResult> {
        run.callbacks.onToolStatus(YueAgentTools.statusLabelFor(calls.first().name, run.isVi))
        fun runOne(c: YueAgentTools.ToolCall): YueAgentTools.ToolExecResult = runCatching {
            YueAgentTools.execute(run.ctx, c, sessionId, userText, previousUser)
        }.getOrElse { YueAgentTools.ToolExecResult(JSONObject().put("ok", false).put("error", it.message ?: "Tool failed")) }

        if (calls.size > 1 && calls.none { it.name in SIDE_EFFECT_TOOLS }) {
            val results = coroutineScope { calls.map { c -> async(Dispatchers.IO) { runOne(c) } }.awaitAll() }
            for (r in results) r.card?.let { run.callbacks.onActionCard(it) }
            return results
        }
        val out = ArrayList<YueAgentTools.ToolExecResult>(calls.size)
        for (c in calls) {
            currentCoroutineContext().ensureActive()
            run.callbacks.onToolStatus(YueAgentTools.statusLabelFor(c.name, run.isVi))
            val id = "${c.name}:${c.argsJson}"
            // A phone action runs once per turn even if a model repeats the same call.
            val repeated = if (c.name in SIDE_EFFECT_TOOLS) executed[id] else null
            val res = repeated ?: runOne(c)
            if (repeated == null) {
                if (c.name in SIDE_EFFECT_TOOLS) executed[id] = res
                res.card?.let { run.callbacks.onActionCard(it) }
            }
            out.add(res)
        }
        return out
    }

    /** One finished phone action needs no second model request: confirm it locally. */
    private fun directReplyFor(
        prompt: String,
        calls: List<YueAgentTools.ToolCall>,
        results: List<YueAgentTools.ToolExecResult>,
        callbacks: StreamCallbacks
    ): String? {
        val call = calls.singleOrNull() ?: return null
        val res = results.single()
        if (call.name !in SIDE_EFFECT_TOOLS || !res.json.optBoolean("ok", false)) return null
        if (call.name == "nhacquan_bridge") {
            val action = runCatching { JSONObject(call.argsJson).optString("action") }.getOrDefault("")
            val asks = res.json.optBoolean("needs_user_answer", false)
            // Lyrics are raw material for an answer; a two-part request still has work left.
            if (action == "lyrics" || (!asks && (isMultiMusicRequest(prompt) || QUESTION_OR_MEMORY_RE.containsMatchIn(prompt)))) return null
            if (!asks && shouldSuppressTtsForNhacQuan(action, res.json)) callbacks.onSuppressTts()
        } else if (call.name == "tppi_bridge") {
            val action = runCatching { JSONObject(call.argsJson).optString("action") }.getOrDefault("").lowercase()
            if (action !in TPPI_CONTROL_ACTIONS || MULTI_REQUEST_RE.containsMatchIn(prompt) || QUESTION_OR_MEMORY_RE.containsMatchIn(prompt)) {
                return null
            }
        } else if (prompt.length > 80 || MULTI_REQUEST_RE.containsMatchIn(prompt) || QUESTION_OR_MEMORY_RE.containsMatchIn(prompt) || YueAgentTools.mustSaveMemory(prompt)) {
            return null
        }
        return res.json.optString("message").trim().ifEmpty {
            res.card?.let { c -> if (c.subtitle.isBlank()) c.title else "${c.title} • ${c.subtitle}" }.orEmpty()
        }.takeIf { it.isNotEmpty() }
    }

    private val MUSIC_VERB_RE = Regex("(?i)(?<![\\p{L}])(phát|mở|bật|nghe|tắt|hẹn|chỉnh|thêm|tạo|tua|thả tim|lưu|xóa|xoá|đổi|chuyển)(?![\\p{L}])")

    /** "Phát bài X rồi hẹn giờ 30 phút": one finished action is not the whole request. */
    internal fun isMultiMusicRequest(prompt: String): Boolean =
        MULTI_REQUEST_RE.containsMatchIn(prompt) && MUSIC_VERB_RE.findAll(prompt).count() >= 2

    private fun shouldSuppressTtsForNhacQuan(action: String, resJson: JSONObject): Boolean {
        // The bridge reports whether sound is starting; without that only a Tri Âm answer is worth reading out.
        return resJson.optBoolean("starts_music", false) ||
            (!resJson.has("playState") && action.trim().lowercase(Locale.ROOT) in setOf("chieu_am_search", "play_song", "vault_play"))
    }

    private fun parseXmlCalls(markup: String): List<YueAgentTools.ToolCall> {
        if (markup.isBlank()) return emptyList()
        val arr = runCatching { JSONObject(YueNative.nativeAiExtractXmlToolCalls(markup)).optJSONArray("calls") }.getOrNull()
            ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val c = arr.optJSONObject(i)
            val name = c?.optString("name").orEmpty()
            if (c == null || name.isBlank()) null else YueAgentTools.ToolCall("xml_$i", name, c.optString("args_json", "{}"))
        }
    }

    // endregion
    // region connection tests

    /** Sends one tiny request per key and reports the model that answered, e.g. "gemini-3.5-flash-lite (2/2 key)". */
    suspend fun testConnection(ctx: Context, targetProvider: AiProvider = YueAiKeyStore.getProvider(ctx)): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!YueNative.ensureLoaded()) throw AiException(500, "NATIVE_CORE_MISSING")
                val keys = YueAiKeyStore.getKeyPool(ctx, targetProvider)
                    .ifEmpty { if (targetProvider == AiProvider.CUSTOM) listOf("") else throw AiException(401, "NO_API_KEY") }
                val models = YueAiModelCatalog.resolve(ctx, targetProvider, AiEffort.QUICK).take(3)
                if (models.isEmpty()) throw AiException(400, "MISSING_MODEL")
                var okModel = ""
                var okKeys = 0
                var lastError: Exception? = null
                for (key in keys) {
                    for (model in models) {
                        currentCoroutineContext().ensureActive()
                        try {
                            probe(ctx, AiRoute(targetProvider, key, model))
                            if (okModel.isEmpty()) okModel = model
                            okKeys++
                            break
                        } catch (e: AiException) {
                            lastError = e
                            if (e.statusCode == 401) break
                        } catch (e: IOException) {
                            lastError = AiException(504, e.message ?: "Network timeout")
                        }
                    }
                }
                YueAiQuota.persist(ctx)
                if (okKeys == 0) throw lastError ?: AiException(500, "FAILED")
                if (keys.size > 1) "$okModel ($okKeys/${keys.size} key)" else okModel
            }
        }

    private suspend fun probe(ctx: Context, route: AiRoute) {
        val run = TurnRun(ctx, AiEffort.QUICK, false, "Reply OK", "", emptyList(), false, StreamCallbacks(onDelta = {}))
        run.turns.add(Turn.Text(fromUser = true, text = "OK"))
        try {
            executeRoute(run, route, emptySet(), allowCalls = false, hasFallback = false)
        } catch (e: HttpFailure) {
            throw recordFailure(run.ledger, route, e)
        }
    }

    suspend fun testAllConfiguredProviders(ctx: Context): List<Pair<AiProvider, Result<String>>> =
        AiProvider.entries.filter {
            YueAiKeyStore.isReady(ctx, it)
        }.map { it to testConnection(ctx, it) }

    // endregion
    // region speech to text

    private const val MAX_STT_ATTEMPTS = 3

    /**
     * Cloud speech-to-text used when the system recognizer is unavailable. Groq Whisper and Gemini Transcribe
     * have their own quotas, so voice rarely eats into chat. An empty transcript means "no speech" and is final.
     */
    suspend fun transcribeAudio(ctx: Context, wavBytes: ByteArray, langTag: String): String = withContext(Dispatchers.IO) {
        if (wavBytes.isEmpty()) return@withContext ""
        val ledger = YueAiQuota.ledger(ctx)
        val lang = if (langTag.startsWith("vi", ignoreCase = true)) "vi" else "en"
        val groqKeys = YueAiKeyStore.getKeyPool(ctx, AiProvider.GROQ)
        val routes = listOf("whisper-large-v3-turbo", "whisper-large-v3").flatMap { m ->
            groqKeys.map { AiRoute(AiProvider.GROQ, it, m) }
        } + listOf("gemini-transcribe-1", "gemini-3.5-flash-lite").flatMap { m ->
            YueAiKeyStore.getKeyPool(ctx, AiProvider.GEMINI).map { AiRoute(AiProvider.GEMINI, it, m) }
        }
        var attempts = 0
        try {
            for (r in routes) {
                if (attempts >= MAX_STT_ATTEMPTS) break
                if (ledger.blockedUntil(r.provider, r.key, r.model) > 0L) continue
                currentCoroutineContext().ensureActive()
                attempts++
                ledger.recordRequest(r.provider, r.key, r.model)
                try {
                    val text = if (r.provider == AiProvider.GROQ) whisper(r, wavBytes, lang) else geminiTranscribe(r, wavBytes, langTag)
                    return@withContext YueVietnameseAsrHelper.sanitizeCloudTranscript(text)
                } catch (e: HttpFailure) {
                    Log.w(TAG, "stt ${r.model} http=${e.code}")
                    AiQuotaLedger.classify(r.provider, e.code, e.headers, e.body, System.currentTimeMillis())
                        ?.let { ledger.apply(r.provider, r.key, r.model, it) }
                } catch (e: IOException) {
                    Log.w(TAG, "stt ${r.model} io=${e.javaClass.simpleName}")
                }
            }
        } finally {
            YueAiQuota.persist(ctx)
        }
        ""
    }

    private fun postForJson(conn: HttpURLConnection, payload: ByteArray): JSONObject {
        try {
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            if (code !in 200..299) throw HttpFailure(code, headersOf(conn), readError(conn))
            return runCatching { JSONObject(conn.inputStream.bufferedReader().use { it.readText() }) }
                .getOrElse { throw IOException("Bad JSON reply") }
        } finally {
            conn.disconnect()
        }
    }

    private fun geminiTranscribe(route: AiRoute, wav: ByteArray, langTag: String): String {
        val parts = JSONArray().put(
            JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP)))
        )
        val payload = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
        if (route.model != "gemini-transcribe-1") {
            val sttHint = if (langTag.startsWith("vi", ignoreCase = true)) {
                "Transcribe ONLY the spoken words in Vietnamese ($langTag) with accurate diacritics verbatim. Vocabulary hints if relevant: A Yue, Yue Browser, Tịch Phong Nhạc Quán, Chiếu Âm, Tri Âm, Tàng thư, YOYO. Output plain text only, no quotes or commentary. If there is no clear speech, return an empty string."
            } else {
                "Transcribe ONLY the spoken words in this audio verbatim ($langTag). Output plain text only, no quotes or commentary. If there is no clear speech, return an empty string."
            }
            parts.put(JSONObject().put("text", sttHint))
            payload.put("generationConfig", JSONObject().put("maxOutputTokens", 400).put("temperature", 0))
        }
        val url = "${baseUrlOf(route.provider)}/v1beta/models/${route.model}:generateContent"
        val json = postForJson(openPost(url, route, 15_000, "application/json; charset=utf-8"), payload.toString().toByteArray())
        val out = json.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return ""
        return (0 until out.length()).mapNotNull { out.optJSONObject(it) }
            .filterNot { it.optBoolean("thought", false) }
            .joinToString("") { it.optString("text") }
    }

    private fun whisper(route: AiRoute, wav: ByteArray, lang: String): String {
        val boundary = "----YueBoundary${System.currentTimeMillis()}"
        val body = java.io.ByteArrayOutputStream(wav.size + 800)
        val fields = mutableListOf("model" to route.model, "language" to lang, "temperature" to "0")
        if (lang == "vi") {
            fields.add(
                "prompt" to "Tiếng Việt có dấu chuẩn xác. A Yue, Yue Browser, Tịch Phong Nhạc Quán, Chiếu Âm, Tri Âm, Tàng thư, YOYO, YouTube, EQ, playlist, thời tiết, lịch âm, bài mới nhất."
            )
        }
        for ((name, value) in fields) {
            body.write("--$boundary\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n".toByteArray())
        }
        body.write("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"voice.wav\"\r\nContent-Type: audio/wav\r\n\r\n".toByteArray())
        body.write(wav)
        body.write("\r\n--$boundary--\r\n".toByteArray())
        val url = "${baseUrlOf(route.provider)}/audio/transcriptions"
        return postForJson(openPost(url, route, 15_000, "multipart/form-data; boundary=$boundary"), body.toByteArray()).optString("text")
    }

    // endregion
}
