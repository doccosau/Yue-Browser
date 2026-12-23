package vn.tp.yue.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.nativecore.YueNative
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** The `reminder` and `watch_page` tools: argument checks, replies for the model and chat cards. */
object YueAgentScheduling {

    private const val MAX_AHEAD_MS = 366L * 86_400_000L

    fun reminder(ctx: Context, args: JSONObject): YueAgentTools.ToolExecResult =
        when (args.optString("action").trim().lowercase(Locale.ROOT)) {
            "add", "" -> addReminder(ctx, args)
            "list" -> listReminders(ctx)
            "cancel", "remove", "delete" -> {
                val id = args.optLong("id", -1L)
                val r = YueReminders.get(ctx, id)
                if (r == null || !YueReminders.cancel(ctx, id)) fail("No reminder with id $id; call list first")
                else YueAgentTools.ToolExecResult(
                    JSONObject().put("ok", true).put("cancelled", r.text),
                    AgentActionCard("reminder", ctx.getString(R.string.ai_card_reminder_cancelled), r.text)
                )
            }
            else -> fail("Unknown action; use add, list or cancel")
        }

    private fun addReminder(ctx: Context, args: JSONObject): YueAgentTools.ToolExecResult {
        val text = args.optString("text").trim()
        if (text.isEmpty()) return fail("Missing text: ask the user what to remind")
        val repeatRaw = args.optString("repeat").trim().lowercase(Locale.ROOT)
        val aiPrompt = args.optString("ai_prompt").trim().take(400)
        // Respect explicit once vs recurring: never silently turn a one-time AI task into daily!
        val repeatRule = when (repeatRaw) {
            "daily", "weekly", "monthly" -> if (aiPrompt.isNotEmpty()) "ai_$repeatRaw" else repeatRaw
            else -> ""
        }
        val now = System.currentTimeMillis()
        val due = when {
            args.optInt("in_minutes", 0) > 0 -> now + args.optInt("in_minutes") * 60_000L
            args.optString("at").isNotBlank() -> parseAt(args.optString("at"), now)
                ?: return fail("Could not read 'at'; use YYYY-MM-DD HH:mm in local time")
            else -> return fail("Missing time: ask the user when")
        }
        if (due < now - 60_000L) return fail("That time has already passed (now ${stamp(now)}); ask the user for a later time")
        if (due > now + MAX_AHEAD_MS) return fail("Too far ahead; reminders can be at most a year ahead")
        val r = YueReminders.add(ctx, text, due.coerceAtLeast(now + 5_000L), repeatRule, aiPrompt)
            ?: return fail("Could not save: reached limit (max ${YueReminders.MAX_ACTIVE} reminders or ${YueReminders.MAX_AI_ROUTINES} active AI routines)")
        val exact = YueReminders.exactAllowed(ctx)
        val notif = notificationsAllowed(ctx)
        val out = JSONObject().put("ok", true).put("id", r.id).put("text", r.text).put("at", stamp(r.dueMs))
        if (repeatRule.isNotEmpty()) out.put("repeat", repeatRule)
        if (!exact) out.put("note", "Exact timing is off on this phone, so it may arrive a few minutes late; the user can allow it in Settings > A Yue AI > Reminders.")
        if (!notif) out.put("notifications", "off: tell the user to allow Yue notifications or the reminder will not show")
        return YueAgentTools.ToolExecResult(
            out,
            AgentActionCard(
                "reminder",
                ctx.getString(R.string.ai_card_reminder_at, YueReminders.formatDue(ctx, r.dueMs)),
                r.text,
                metaJson = JSONObject().put("id", r.id).put("repeat", repeatRule).toString()
            )
        )
    }

    private fun listReminders(ctx: Context): YueAgentTools.ToolExecResult {
        val arr = JSONArray()
        for (r in YueReminders.list(ctx)) {
            val o = JSONObject().put("id", r.id).put("text", r.text).put("at", stamp(r.dueMs))
            if (r.repeatRule.isNotEmpty()) o.put("repeat", r.repeatRule)
            arr.put(o)
        }
        return YueAgentTools.ToolExecResult(JSONObject().put("ok", true).put("reminders", arr).put("count", arr.length()))
    }

    /** Accepts `YYYY-MM-DD HH:mm` (also with T or seconds) and a bare `HH:mm`, which means the next such time. */
    fun parseAt(raw: String, now: Long): Long? {
        val s = raw.trim().replace('T', ' ').replace(Regex("(\\d{2}:\\d{2}):\\d{2}.*$"), "$1")
        for (p in listOf("yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm", "dd/MM/yyyy HH:mm")) {
            val f = SimpleDateFormat(p, Locale.ROOT).apply { isLenient = false }
            runCatching { return f.parse(s)!!.time }
        }
        val m = Regex("^(\\d{1,2})[:h](\\d{2})$").find(s) ?: return null
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        if (h > 23 || min > 59) return null
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, h)
            set(Calendar.MINUTE, min)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis < now) c.add(Calendar.DAY_OF_MONTH, 1)
        return c.timeInMillis
    }

    fun watchPage(ctx: Context, args: JSONObject): YueAgentTools.ToolExecResult =
        when (args.optString("action").trim().lowercase(Locale.ROOT)) {
            "add", "" -> addWatch(ctx, args)
            "list" -> {
                val arr = JSONArray()
                for (w in YuePageWatch.list(ctx)) {
                    val o = JSONObject().put("id", w.id).put("url", w.url).put("title", w.title).put("every_hours", w.everyHours)
                    if (w.keyword.isNotEmpty()) o.put("keyword", w.keyword)
                    if (w.lastChangeMs > 0) o.put("last_change", stamp(w.lastChangeMs)).put("last_change_text", w.lastChangeText)
                    arr.put(o)
                }
                YueAgentTools.ToolExecResult(JSONObject().put("ok", true).put("watches", arr).put("count", arr.length()))
            }
            "remove", "cancel", "delete" -> {
                val id = args.optLong("id", -1L)
                val w = YuePageWatch.get(ctx, id)
                if (w == null || !YuePageWatch.remove(ctx, id)) fail("No watch with id $id; call list first")
                else YueAgentTools.ToolExecResult(
                    JSONObject().put("ok", true).put("removed", w.url),
                    AgentActionCard("watch", ctx.getString(R.string.ai_card_watch_removed), w.title.ifBlank { w.url })
                )
            }
            else -> fail("Unknown action; use add, list or remove")
        }

    private fun addWatch(ctx: Context, args: JSONObject): YueAgentTools.ToolExecResult {
        val url = args.optString("url").trim().ifEmpty { YueAgentTools.activePageUrl.trim() }
        if (url.isEmpty()) return fail("No page: ask the user which page, or to open it in Yue first")
        if (!url.startsWith("https://") && !url.startsWith("http://")) return fail("Only http/https pages can be watched")
        if (YueNative.nativeIsLoopbackOrPrivate(url)) return fail("Private addresses cannot be watched")
        val keyword = args.optString("keyword").trim()
        val hours = args.optInt("every_hours", 3).coerceIn(1, 24)
        YuePageWatch.findByUrl(ctx, url)?.let { YuePageWatch.remove(ctx, it.id) }
        val title = if (url == YueAgentTools.activePageUrl) YueAgentTools.activePageTitle.trim() else ""
        val text = YueReaderClient(ctx).use { YueAgentTools.readPageText(url, it, 20_000L) }
        val w = YuePageWatch.add(ctx, url, title.ifBlank { Uri.parse(url).host.orEmpty() }, keyword, hours, text)
            ?: return fail("Could not save: at most ${YuePageWatch.MAX_WATCHES} watched pages")
        val out = JSONObject().put("ok", true).put("id", w.id).put("url", url).put("every_hours", hours)
        if (keyword.isNotEmpty()) out.put("keyword", keyword)
        if (text == null) out.put("note", "The page could not be read right now; Yue will keep trying in the background.")
        if (!notificationsAllowed(ctx)) out.put("notifications", "off: tell the user to allow Yue notifications to get alerts")
        val sub = buildString {
            append(ctx.getString(R.string.ai_watch_every, hours))
            if (keyword.isNotEmpty()) append(" \u2022 ").append(ctx.getString(R.string.ai_watch_keyword, keyword))
        }
        return YueAgentTools.ToolExecResult(
            out,
            AgentActionCard("watch", ctx.getString(R.string.ai_card_watch_added, w.title.ifBlank { url }), sub, actionUrl = url)
        )
    }

    fun notificationsAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun stamp(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm (EEEE)", Locale.ENGLISH).format(Date(ms))

    private fun fail(msg: String) = YueAgentTools.ToolExecResult(JSONObject().put("ok", false).put("error", msg))
}
