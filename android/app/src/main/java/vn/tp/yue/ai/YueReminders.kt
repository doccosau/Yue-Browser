package vn.tp.yue.ai

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.runBlocking
import vn.tp.yue.R
import vn.tp.yue.data.YueDbHelper
import vn.tp.yue.ui.YueAiChatActivity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Reminders and **ChatGPT-style Scheduled Tasks** for A Yue:
 * - Stored in SQLite `ai_reminders` + lightweight metadata (`paused`, `last_session_id`, `last_run_ms`)
 *   in SharedPreferences (zero DB migration risk).
 * - Fired by AlarmManager into [YueAgentReceiver].
 * - AI scheduled tasks run safely inside [YueScheduledTaskJob] (avoiding the ~10s `goAsync()` kill),
 *   save the FULL answer into a real A Yue chat session, and post a notification that opens directly
 *   to that exact conversation.
 * - One-time tasks mark themselves done automatically; recurring tasks advance to the next run.
 */
object YueReminders {

    data class Reminder(
        val id: Long,
        val text: String,
        val dueMs: Long,
        val done: Boolean,
        val repeatRule: String = "",
        val aiPrompt: String = ""
    )

    data class TaskMeta(
        val paused: Boolean = false,
        val lastRunMs: Long = 0L,
        val lastSessionId: Long = -1L,
        val lastPreview: String = ""
    )

    const val CHANNEL = "ayue_reminders"
    const val MAX_ACTIVE = 50
    const val MAX_AI_ROUTINES = 6
    private const val MAX_AI_RUNS_PER_DAY = 12
    private const val AI_QUOTA_PREFS = "yue_ai_routine_quota"
    private const val META_PREFS = "yue_scheduled_task_meta"
    const val SNOOZE_MIN = 10
    private const val NOTIF_BASE = 0x5A0000

    fun add(
        ctx: Context,
        text: String,
        dueMs: Long,
        repeatRule: String = "",
        aiPrompt: String = ""
    ): Reminder? {
        val clean = text.trim().take(300)
        if (clean.isEmpty()) return null
        val active = list(ctx)
        if (active.size >= MAX_ACTIVE) return null
        val cleanPrompt = aiPrompt.trim().take(400)
        val cleanRepeat = repeatRule.trim().take(24)
        if (cleanPrompt.isNotEmpty() && active.count { it.aiPrompt.isNotBlank() } >= MAX_AI_ROUTINES) return null
        val cv = ContentValues().apply {
            put("text", clean)
            put("due_ms", dueMs)
            put("created_ms", System.currentTimeMillis())
            put("done", 0)
            put("repeat_rule", cleanRepeat)
            put("ai_prompt", cleanPrompt)
        }
        val id = db(ctx).writableDatabase.insert("ai_reminders", null, cv)
        if (id <= 0) return null
        schedule(ctx, id, dueMs)
        return Reminder(id, clean, dueMs, false, cleanRepeat, cleanPrompt)
    }

    /** Upcoming (not done) reminders/tasks, soonest first. */
    fun list(ctx: Context): List<Reminder> {
        val out = ArrayList<Reminder>()
        db(ctx).readableDatabase.rawQuery(
            "SELECT id, text, due_ms, done, repeat_rule, ai_prompt FROM ai_reminders WHERE done = 0 ORDER BY due_ms ASC LIMIT 100",
            null
        ).use { c ->
            while (c.moveToNext()) {
                out.add(Reminder(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3) == 1, c.getString(4), c.getString(5)))
            }
        }
        return out
    }

    fun get(ctx: Context, id: Long): Reminder? =
        db(ctx).readableDatabase.rawQuery(
            "SELECT id, text, due_ms, done, repeat_rule, ai_prompt FROM ai_reminders WHERE id = ?",
            arrayOf(id.toString())
        ).use { c ->
            if (c.moveToFirst()) Reminder(c.getLong(0), c.getString(1), c.getLong(2), c.getInt(3) == 1, c.getString(4), c.getString(5))
            else null
        }

    fun getMeta(ctx: Context, id: Long): TaskMeta {
        val sp = ctx.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
        return TaskMeta(
            paused = sp.getBoolean("paused_$id", false),
            lastRunMs = sp.getLong("last_run_$id", 0L),
            lastSessionId = sp.getLong("last_sess_$id", -1L),
            lastPreview = sp.getString("last_prev_$id", "").orEmpty()
        )
    }

    fun setPaused(ctx: Context, id: Long, paused: Boolean) {
        val sp = ctx.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE)
        sp.edit().putBoolean("paused_$id", paused).apply()
        val r = get(ctx, id) ?: return
        if (paused) {
            alarms(ctx).cancel(firePending(ctx, id))
            notifications(ctx).cancel(notifId(id))
        } else if (!r.done) {
            val next = if (r.dueMs <= System.currentTimeMillis()) {
                nextRepeatDueMs(r.dueMs, r.repeatRule) ?: (System.currentTimeMillis() + 60_000L)
            } else r.dueMs
            updateDue(ctx, id, next)
            schedule(ctx, id, next)
        }
    }

    private fun saveRunResultMeta(ctx: Context, id: Long, sessionId: Long, preview: String) {
        ctx.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE).edit()
            .putLong("last_run_$id", System.currentTimeMillis())
            .putLong("last_sess_$id", sessionId)
            .putString("last_prev_$id", preview.take(220))
            .apply()
    }

    private fun clearMeta(ctx: Context, id: Long) {
        ctx.applicationContext.getSharedPreferences(META_PREFS, Context.MODE_PRIVATE).edit()
            .remove("paused_$id")
            .remove("last_run_$id")
            .remove("last_sess_$id")
            .remove("last_prev_$id")
            .apply()
    }

    fun cancel(ctx: Context, id: Long): Boolean {
        alarms(ctx).cancel(firePending(ctx, id))
        notifications(ctx).cancel(notifId(id))
        clearMeta(ctx, id)
        return db(ctx).writableDatabase.delete("ai_reminders", "id = ?", arrayOf(id.toString())) > 0
    }

    fun markDone(ctx: Context, id: Long) {
        notifications(ctx).cancel(notifId(id))
        val r = get(ctx, id)
        if (r != null && r.repeatRule.isNotBlank()) return
        alarms(ctx).cancel(firePending(ctx, id))
        db(ctx).writableDatabase.update("ai_reminders", ContentValues().apply { put("done", 1) }, "id = ?", arrayOf(id.toString()))
        db(ctx).writableDatabase.delete("ai_reminders", "done = 1 AND due_ms < ?", arrayOf((System.currentTimeMillis() - 30L * 86_400_000L).toString()))
    }

    fun snooze(ctx: Context, id: Long, minutes: Int = SNOOZE_MIN) {
        val due = System.currentTimeMillis() + minutes * 60_000L
        updateDue(ctx, id, due)
        notifications(ctx).cancel(notifId(id))
        schedule(ctx, id, due)
    }

    /** After a reboot or app update: re-arm future alarms and enqueue missed ones safely. */
    fun rescheduleAll(ctx: Context) {
        val now = System.currentTimeMillis()
        for (r in list(ctx)) {
            if (getMeta(ctx, r.id).paused) continue
            if (r.dueMs <= now) {
                if (r.aiPrompt.isNotBlank()) {
                    enqueueAiTaskJob(ctx, r.id)
                    advanceOrComplete(ctx, r, now)
                } else {
                    fire(ctx, r.id)
                }
            } else {
                schedule(ctx, r.id, r.dueMs)
            }
        }
    }

    fun exactAllowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || alarms(ctx).canScheduleExactAlarms()

    private fun updateDue(ctx: Context, id: Long, dueMs: Long) {
        db(ctx).writableDatabase.update("ai_reminders", ContentValues().apply { put("due_ms", dueMs) }, "id = ?", arrayOf(id.toString()))
    }

    private fun schedule(ctx: Context, id: Long, dueMs: Long) {
        val pi = firePending(ctx, id)
        val am = alarms(ctx)
        runCatching {
            if (exactAllowed(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueMs, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, dueMs, pi)
        }.onFailure { am.set(AlarmManager.RTC_WAKEUP, dueMs, pi) }
    }

    fun nextRepeatDueMs(currentDueMs: Long, repeatRule: String, nowMs: Long = System.currentTimeMillis()): Long? {
        val norm = repeatRule.trim().lowercase(Locale.ROOT).removePrefix("ai_")
        val field = when (norm) {
            "daily" -> Calendar.DAY_OF_MONTH
            "weekly" -> Calendar.WEEK_OF_YEAR
            "monthly" -> Calendar.MONTH
            else -> return null
        }
        val cal = Calendar.getInstance().apply { timeInMillis = currentDueMs }
        do {
            cal.add(field, 1)
        } while (cal.timeInMillis <= nowMs)
        return cal.timeInMillis
    }

    private fun advanceOrComplete(ctx: Context, r: Reminder, nowMs: Long = System.currentTimeMillis()) {
        val nextDue = nextRepeatDueMs(r.dueMs, r.repeatRule, nowMs)
        if (nextDue != null) {
            updateDue(ctx, r.id, nextDue)
            schedule(ctx, r.id, nextDue)
        } else {
            // One-time task: mark done so it never re-fires after reboot or app update.
            db(ctx).writableDatabase.update(
                "ai_reminders",
                ContentValues().apply { put("done", 1) },
                "id = ?",
                arrayOf(r.id.toString())
            )
        }
    }

    private fun enqueueAiTaskJob(ctx: Context, id: Long): Boolean = runCatching {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return false
        val info = JobInfo.Builder(
            YueScheduledTaskJob.JOB_ID_BASE + (id and 0xFFFF).toInt(),
            ComponentName(ctx, YueScheduledTaskJob::class.java)
        )
            .setExtras(YueScheduledTaskJob.extrasFor(id))
            .setMinimumLatency(0L)
            .setOverrideDeadline(5_000L)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_NONE)
            .build()
        js.schedule(info) == JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)

    private fun hasAnyApiKey(ctx: Context): Boolean =
        YueAiKeyStore.getConfiguredPoolProviders(ctx).any {
            it == AiProvider.CUSTOM || YueAiKeyStore.hasAnyKey(ctx, it)
        }

    /**
     * Executes a ChatGPT-style scheduled AI task:
     * 1) Runs the full AI prompt (or falls back to 0-key local engine / live web search if no key).
     * 2) Saves the COMPLETE output into a real A Yue chat session so nothing is truncated or lost.
     * 3) Posts a high-priority notification that opens directly to that conversation.
     */
    fun executeScheduledAiTask(ctx: Context, id: Long, forceRun: Boolean = false): Long {
        val r = get(ctx, id) ?: return -1L
        if (!forceRun && (r.done || getMeta(ctx, id).paused)) return -1L

        val repo = YueAiRepository(ctx)
        val prompt = r.aiPrompt.ifBlank { r.text }
        var fullReply = ""
        var cards = emptyList<AgentActionCard>()
        var usedModel = ""

        val canUseCloud = hasAnyApiKey(ctx) && withinDailyAiCap(ctx, increment = true)
        if (canUseCloud) {
            val sysPrompt = "B\u1EA1n l\u00E0 A Yue \u0111ang th\u1EF1c hi\u1EC7n t\u00E1c v\u1EE5 l\u00EAn l\u1ECBch (Scheduled Task) cho ng\u01B0\u1EDDi d\u00F9ng. " +
                "H\u00E3y d\u00F9ng c\u00F4ng c\u1EE5 (web_search, lunar_calendar, weather...) n\u1EBFu c\u1EA7n s\u1ED1 li\u1EC7u m\u1EDBi nh\u1EA5t v\u00E0 tr\u1EA3 l\u1EDDi r\u00F5 r\u00E0ng, \u0111\u1EA7y \u0111\u1EE7 b\u1EB1ng ti\u1EBFng Vi\u1EC7t."
            val collectedCards = ArrayList<AgentActionCard>()
            val cloudReply = runCatching {
                runBlocking {
                    YueAiClient.streamAgentChat(
                        ctx = ctx,
                        prompt = prompt,
                        history = emptyList(),
                        systemPrompt = sysPrompt,
                        enableTools = true,
                        forcedEffort = AiEffort.BALANCED,
                        callbacks = YueAiClient.StreamCallbacks(
                            onDelta = {},
                            onModelSelected = { usedModel = it },
                            onActionCard = { collectedCards.add(it) }
                        )
                    )
                }.trim()
            }.getOrDefault("")
            if (cloudReply.isNotEmpty()) {
                fullReply = cloudReply
                cards = collectedCards
            }
        }

        // Graceful 0-key fallback: try offline engines or live web search so scheduled task still helps!
        if (fullReply.isEmpty()) {
            val local = YueOfflineSkillEngine.tryHandleEngineSkill(ctx, prompt)
                ?: YueOfflineSkillEngine.tryHandleZeroKeyWebSearch(ctx, prompt)
            if (local != null) {
                fullReply = local.replyText
                cards = local.allCards()
            } else {
                fullReply = r.text
            }
        }

        val sessionTitle = r.text.take(64).ifBlank { prompt.take(64) }
        val sessionId = repo.createSession(
            title = sessionTitle,
            personaId = YueAiKeyStore.getPersona(ctx).id,
            providerId = YueAiKeyStore.getProvider(ctx).id,
            model = usedModel
        )
        repo.appendMessage(sessionId, "user", prompt)
        repo.appendMessage(
            sessionId = sessionId,
            role = "assistant",
            content = fullReply,
            cardsJson = AgentActionCard.toJsonArray(cards)
        )

        val preview = fullReply
            .replace(Regex("[#*`>]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(220)
        saveRunResultMeta(ctx, id, sessionId, preview)

        postTaskNotification(ctx, r, preview, sessionId, isAiTask = true)
        return sessionId
    }

    private fun withinDailyAiCap(ctx: Context, increment: Boolean): Boolean {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(Date())
        val p = ctx.applicationContext.getSharedPreferences(AI_QUOTA_PREFS, Context.MODE_PRIVATE)
        val ran = if (p.getString("day", "") == today) p.getInt("count", 0) else 0
        if (ran >= MAX_AI_RUNS_PER_DAY) return false
        if (increment) p.edit().putString("day", today).putInt("count", ran + 1).apply()
        return true
    }

    fun fire(ctx: Context, id: Long) {
        val r = get(ctx, id) ?: return
        if (r.done || getMeta(ctx, id).paused) return

        // AI scheduled tasks run inside JobScheduler so network/tool calls never die after 10s.
        if (r.aiPrompt.isNotBlank()) {
            val scheduled = enqueueAiTaskJob(ctx, id)
            advanceOrComplete(ctx, r)
            if (!scheduled) {
                executeScheduledAiTask(ctx, id, forceRun = true)
            }
            return
        }

        // Plain 0-token reminder: notify immediately and advance or complete.
        postTaskNotification(ctx, r, r.text, sessionId = -1L, isAiTask = false)
        advanceOrComplete(ctx, r)
    }

    private fun postTaskNotification(
        ctx: Context,
        r: Reminder,
        bodyText: String,
        sessionId: Long,
        isAiTask: Boolean
    ) {
        ensureChannel(ctx)
        val openIntent = Intent(ctx, YueAiChatActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (sessionId > 0L) putExtra(YueAiChatActivity.EXTRA_SESSION_ID, sessionId)
        }
        val open = PendingIntent.getActivity(
            ctx, notifId(r.id),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val late = !isAiTask && System.currentTimeMillis() - r.dueMs > 15 * 60_000L
        val title = when {
            isAiTask -> r.text
            late -> ctx.getString(R.string.ai_reminder_was_due, formatDue(ctx, r.dueMs))
            else -> ctx.getString(R.string.ai_reminder_title)
        }
        val builder = notificationBuilder(ctx)
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(title)
            .setContentText(bodyText)
            .setStyle(android.app.Notification.BigTextStyle().bigText(bodyText))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(android.app.Notification.CATEGORY_REMINDER)
            .addAction(android.app.Notification.Action.Builder(null, ctx.getString(R.string.ai_reminder_done), actionPending(ctx, YueAgentReceiver.ACTION_REMINDER_DONE, r.id)).build())
            .addAction(android.app.Notification.Action.Builder(null, ctx.getString(R.string.ai_reminder_snooze, SNOOZE_MIN), actionPending(ctx, YueAgentReceiver.ACTION_REMINDER_SNOOZE, r.id)).build())
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < 26) builder.setPriority(android.app.Notification.PRIORITY_HIGH).setDefaults(android.app.Notification.DEFAULT_ALL)
        runCatching { notifications(ctx).notify(notifId(r.id), builder.build()) }
    }

    fun formatDue(ctx: Context, ms: Long): String {
        val vi = ctx.resources.configuration.locales[0].language == "vi"
        val pattern = if (vi) "HH:mm, EEEE dd/MM" else "HH:mm, EEE d MMM"
        return SimpleDateFormat(pattern, if (vi) Locale("vi") else Locale.getDefault()).format(Date(ms))
    }

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = notifications(ctx)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.ai_reminder_channel), NotificationManager.IMPORTANCE_HIGH))
    }

    @Suppress("DEPRECATION")
    private fun notificationBuilder(ctx: Context): android.app.Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, CHANNEL) else android.app.Notification.Builder(ctx)

    private fun firePending(ctx: Context, id: Long): PendingIntent =
        actionPending(ctx, YueAgentReceiver.ACTION_REMINDER_FIRE, id)

    private fun actionPending(ctx: Context, action: String, id: Long): PendingIntent =
        PendingIntent.getBroadcast(
            ctx,
            (action.hashCode() * 31) xor id.toInt(),
            Intent(ctx, YueAgentReceiver::class.java).setAction(action).putExtra(YueAgentReceiver.EXTRA_ID, id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun notifId(id: Long) = NOTIF_BASE + (id and 0xFFFF).toInt()
    @Volatile private var helper: YueDbHelper? = null
    private fun db(ctx: Context): YueDbHelper =
        helper ?: synchronized(this) { helper ?: YueDbHelper(ctx.applicationContext).also { helper = it } }
    private fun alarms(ctx: Context) = ctx.getSystemService(AlarmManager::class.java)
    private fun notifications(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
}
