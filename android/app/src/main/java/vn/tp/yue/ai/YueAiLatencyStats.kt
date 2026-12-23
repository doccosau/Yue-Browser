package vn.tp.yue.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight rolling response-speed ledger (TTFT & total latency) per Cloud provider/model.
 * Inspired by our real-device benchmarking — zero network overhead, 100% local SharedPreferences.
 */
object YueAiLatencyStats {

    private const val PREFS = "yue_ai_latency_stats"
    private const val K_RECORDS = "records_v1"
    private const val MAX_RECORDS = 40

    data class TurnStat(
        val tsMs: Long,
        val providerId: String,
        val model: String,
        val ttftMs: Long,
        val totalMs: Long
    )

    data class ProviderSummary(
        val providerId: String,
        val model: String,
        val count: Int,
        val avgTtftMs: Long,
        val avgTotalMs: Long
    )

    internal fun summarize(records: List<TurnStat>): List<ProviderSummary> =
        records.groupBy { it.providerId to it.model }
            .map { (key, list) ->
                ProviderSummary(
                    providerId = key.first,
                    model = key.second,
                    count = list.size,
                    avgTtftMs = list.sumOf { it.ttftMs } / list.size,
                    avgTotalMs = list.sumOf { it.totalMs } / list.size
                )
            }
            .sortedBy { it.avgTtftMs }

    fun record(ctx: Context, providerId: String, model: String, ttftMs: Long, totalMs: Long) {
        if (totalMs <= 0L) return
        val safeTtft = ttftMs.coerceIn(0L, totalMs)
        runCatching {
            val all = load(ctx).toMutableList()
            all.add(TurnStat(System.currentTimeMillis(), providerId, model, safeTtft, totalMs))
            val trimmed = if (all.size > MAX_RECORDS) all.takeLast(MAX_RECORDS) else all
            val arr = JSONArray()
            for (r in trimmed) {
                arr.put(
                    JSONObject()
                        .put("ts", r.tsMs)
                        .put("p", r.providerId)
                        .put("m", r.model)
                        .put("ttft", r.ttftMs)
                        .put("tot", r.totalMs)
                )
            }
            ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(K_RECORDS, arr.toString())
                .apply()
        }
    }

    fun load(ctx: Context): List<TurnStat> = runCatching {
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(K_RECORDS, null) ?: return emptyList()
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    TurnStat(
                        tsMs = o.optLong("ts"),
                        providerId = o.optString("p"),
                        model = o.optString("m"),
                        ttftMs = o.optLong("ttft"),
                        totalMs = o.optLong("tot")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    fun summaries(ctx: Context): List<ProviderSummary> = summarize(load(ctx))

    fun avgTtftForProvider(ctx: Context, providerId: String): Long? {
        val rows = load(ctx).filter { it.providerId == providerId && it.ttftMs > 0L }
        return if (rows.isEmpty()) null else rows.sumOf { it.ttftMs } / rows.size
    }

    fun clear(ctx: Context) {
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(K_RECORDS)
            .apply()
    }
}
