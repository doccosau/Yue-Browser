package vn.tp.yue.ai

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Daily list of model ids each configured service really serves, so retired models are skipped
 * without burning a request. Listing models does not count as a generation request.
 */
object YueAiModelCatalog {
    private const val TAG = "YueAiModelCatalog"
    private const val PREF = "yue_ai_models"
    private const val TTL_MS = 24 * 60 * 60 * 1000L
    private const val RETRY_MS = 60 * 60 * 1000L
    private const val MAX_BYTES = 4 * 1024 * 1024

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** Ordered model ids worth trying for this effort. */
    fun resolve(ctx: Context, provider: AiProvider, effort: AiEffort): List<String> {
        val tier = if (effort == AiEffort.DEEP) AiModelTier.SMART else AiModelTier.FAST
        val custom = YueAiKeyStore.getCustomModel(ctx, provider)
        val recommended = YueAiEcosystemKnowledge.recommendedModels(ctx, provider, tier)
        return merge(provider, custom, recommended, aliveModels(ctx, provider))
    }

    /** Pure part of [resolve]: drop retired ids, then top up OpenRouter with other live free models. */
    fun merge(provider: AiProvider, custom: String, recommended: List<String>, alive: List<String>): List<String> {
        val out = LinkedHashSet<String>()
        if (custom.isNotBlank()) out.add(custom)
        val live = recommended.filter { alive.isEmpty() || it in alive }
        out.addAll(live.ifEmpty { recommended })
        if (provider == AiProvider.OPENROUTER) out.addAll(alive.take(4))
        return out.filter { YueAiRouter.isFreeModel(provider, it) }
    }

    private fun aliveModels(ctx: Context, provider: AiProvider): List<String> {
        val raw = prefs(ctx).getString("ids_${provider.id}", "").orEmpty()
        return if (raw.isEmpty()) emptyList() else raw.split('\n')
    }

    fun refreshIfStale(ctx: Context) {
        val now = System.currentTimeMillis()
        for (p in AiProvider.entries) {
            if (p == AiProvider.CUSTOM) continue
            val key = YueAiKeyStore.getKeyPool(ctx, p).firstOrNull() ?: continue
            if (now < prefs(ctx).getLong("next_${p.id}", 0L)) continue
            val ids = runCatching { fetch(p, key) }
                .onFailure { Log.w(TAG, "list ${p.id} failed: ${it.javaClass.simpleName}") }
                .getOrDefault(emptyList())
            prefs(ctx).edit().apply {
                if (ids.isNotEmpty()) putString("ids_${p.id}", ids.joinToString("\n"))
                putLong("next_${p.id}", now + if (ids.isNotEmpty()) TTL_MS else RETRY_MS)
            }.apply()
        }
    }

    private fun fetch(provider: AiProvider, key: String): List<String> {
        val url = if (provider == AiProvider.GEMINI) "${provider.defaultBaseUrl}/v1beta/models?pageSize=1000"
        else "${provider.defaultBaseUrl}/models"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 12_000
            if (provider == AiProvider.GEMINI) setRequestProperty("x-goog-api-key", key)
            else setRequestProperty("Authorization", "Bearer $key")
        }
        return try {
            if (conn.responseCode != 200) return emptyList()
            val body = conn.inputStream.use { it.readBytes() }
            if (body.size > MAX_BYTES) emptyList() else parse(provider, String(body, Charsets.UTF_8))
        } finally {
            conn.disconnect()
        }
    }

    fun parse(provider: AiProvider, body: String): List<String> {
        val root = JSONObject(body)
        val arr = root.optJSONArray("models") ?: root.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            when (provider) {
                AiProvider.GEMINI -> {
                    val methods = o.optJSONArray("supportedGenerationMethods")
                    if (methods == null || contains(methods, "generateContent")) out.add(o.optString("name").removePrefix("models/"))
                }
                AiProvider.OPENROUTER -> {
                    val id = o.optString("id")
                    val params = o.optJSONArray("supported_parameters")
                    if (YueAiRouter.isFreeModel(provider, id) && params != null && contains(params, "tools")) out.add(id)
                }
                AiProvider.FREEAI -> {
                    val id = o.optString("id")
                    val isFree = o.optBoolean("free", false) || YueAiRouter.isFreeModel(provider, id)
                    if (isFree) out.add(id)
                }
                else -> out.add(o.optString("id"))
            }
        }
        return out.filter { it.isNotBlank() }
    }

    private fun contains(arr: JSONArray, value: String): Boolean =
        (0 until arr.length()).any { arr.optString(it) == value }
}
