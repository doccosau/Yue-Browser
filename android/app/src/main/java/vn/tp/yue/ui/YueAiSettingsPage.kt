package vn.tp.yue.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.ai.AiModelTier
import vn.tp.yue.ai.AiPersona
import vn.tp.yue.ai.AiProvider
import vn.tp.yue.ai.YueAgentMacros
import vn.tp.yue.ai.YueAiClient
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiLatencyStats
import vn.tp.yue.ai.YueAiRepository
import vn.tp.yue.ai.YueAiVoiceEngine
import vn.tp.yue.ai.YueDailyBrief
import vn.tp.yue.ai.YueLocalActionRouter
import vn.tp.yue.ai.YuePageWatch
import vn.tp.yue.ai.YueReminders
import vn.tp.yue.ai.YueSkillHub
import vn.tp.yue.ai.YueWeatherHelper
import vn.tp.yue.core.YueBrowserActivity

/**
 * A Yue's settings: a short hub and one page per topic, built from the same rows, cards and
 * back-stack as the rest of [YueSettingsActivity]. Every change is saved as it is made.
 */
internal class YueAiSettingsPage(
    private val act: YueSettingsActivity,
    private val listCol: LinearLayout,
    private val palette: YueTheme.Palette,
    private val uiScope: CoroutineScope,
    private val state: State,
    private val refresh: () -> Unit,
    private val open: (Target) -> Unit
) {
    /** Outlives a redraw of the page: the outcome of the last connection test, until another page opens. */
    class State {
        internal var tested: List<Pair<AiProvider, Result<String>>> = emptyList()
        internal var viTtsChecked: Boolean = false
        internal var viTtsHasVi: Boolean = true
        internal var viTtsHasGoogle: Boolean = true
        internal var deviceViVoicesLoaded: Boolean = false
        internal var deviceViVoices: List<Pair<String, String>> = emptyList()
        internal var previewEngine: YueAiVoiceEngine? = null

        internal fun releasePreview() {
            runCatching { previewEngine?.release() }
            previewEngine = null
        }
    }

    sealed class Target {
        object Answers : Target()
        object Voice : Target()
        object Launch : Target()
        object Access : Target()
        object Services : Target()
        class Service(val provider: AiProvider) : Target()
        object Skills : Target()
        object Reminders : Target()
        object Watches : Target()
        object Macros : Target()
    }

    companion object {
        private var notifAsked = false

        fun serviceName(ctx: Context, p: AiProvider): String =
            if (p == AiProvider.CUSTOM) ctx.getString(R.string.ai_service_custom) else p.displayName.substringBefore(" (")

        private fun readyServices(ctx: Context): List<AiProvider> =
            AiProvider.entries.filter { YueAiKeyStore.isReady(ctx, it) }

        /** One line for the main settings list. */
        fun summary(ctx: Context): String {
            val ready = readyServices(ctx)
            return if (ready.isEmpty()) ctx.getString(R.string.ai_settings_row_empty)
            else ctx.getString(R.string.ai_settings_row_active, ready.joinToString(", ") { serviceName(ctx, it) })
        }
    }

    // region pages

    fun hub() {
        listCol.addView(statusCard())

        section(R.string.ai_sec_experience)
        card {
            row(act.buildNavRow(YueIcons.SLIDERS, str(R.string.ai_page_answers), "${tierName(YueAiKeyStore.getTier(act))} \u2022 ${personaName(YueAiKeyStore.getPersona(act))}") { open(Target.Answers) })
            row(act.buildNavRow(YueIcons.VOLUME, str(R.string.ai_page_voice), voiceName(YueAiKeyStore.getVoiceEngine(act))) { open(Target.Voice) })
            row(act.buildNavRow(YueIcons.AI_SPARK, str(R.string.ai_page_launch), str(if (YueAiKeyStore.isFloatingOverlayMode(act)) R.string.ai_launch_floating else R.string.ai_launch_full)) { open(Target.Launch) })
        }

        val repo = YueAiRepository(act)
        repo.seedDefaultSkillsIfEmpty()
        section(R.string.ai_sec_memory_skills)
        card {
            row(act.buildNavRow(YueIcons.BOOK_OPEN, str(R.string.ai_row_memory), act.getString(R.string.ai_memory_count_sub, repo.listMemories().size)) {
                YueAiDialogs.showMemoryManagerSheet(act, palette, repo) { refresh() }
            })
            row(act.buildNavRow(YueIcons.STAR, str(R.string.ai_row_skills), act.getString(R.string.ai_skills_count_sub, repo.listSkills(64).size)) {
                open(Target.Skills)
            })
        }

        section(R.string.ai_sec_automation)
        card {
            row(act.buildNavRow(YueIcons.BELL, str(R.string.ai_row_reminders), act.getString(R.string.ai_reminders_sub, YueReminders.list(act).size)) {
                open(Target.Reminders)
            })
            row(act.buildNavRow(YueIcons.RELOAD, str(R.string.ai_row_watches), act.getString(R.string.ai_watches_sub, YuePageWatch.list(act).size)) {
                open(Target.Watches)
            })
            row(act.buildNavRow(YueIcons.SLIDERS, str(R.string.ai_row_macros), act.getString(R.string.ai_macros_sub, YueAgentMacros.listAll(act).size)) {
                open(Target.Macros)
            })
        }

        section(R.string.ai_sec_connections)
        card {
            val ready = readyServices(act)
            row(act.buildNavRow(
                YueIcons.KEY,
                str(R.string.ai_page_services),
                if (ready.isEmpty()) str(R.string.ai_pool_none) else ready.joinToString(", ") { serviceName(act, it) }
            ) { open(Target.Services) })
            row(act.buildNavRow(YueIcons.LOCK, str(R.string.ai_page_access), str(R.string.ai_page_access_sub)) { open(Target.Access) })
        }
    }

    fun answers() {
        section(R.string.ai_tier_label)
        val tier = YueAiKeyStore.getTier(act)
        card {
            for (t in AiModelTier.entries) {
                row(act.buildRadioRow(tierName(t), tierDesc(t), t == tier) {
                    YueAiKeyStore.setTier(act, t)
                    refresh()
                })
            }
        }

        section(R.string.ai_persona_label)
        val persona = YueAiKeyStore.getPersona(act)
        card {
            for (p in listOf(AiPersona.A_YUE, AiPersona.TICH_PHONG_DAO_SI, AiPersona.SUMMARIZE_TRANSLATE, AiPersona.CODING, AiPersona.CUSTOM)) {
                row(act.buildRadioRow(personaName(p), if (p == AiPersona.A_YUE) str(R.string.ai_persona_ayue_desc) else "", p == persona) {
                    YueAiKeyStore.setPersona(act, p)
                    refresh()
                })
            }
            if (persona == AiPersona.CUSTOM) {
                row(block {
                    addView(field(str(R.string.ai_custom_prompt_hint), minLines = 3).apply {
                        setText(YueAiKeyStore.getCustomPrompt(act))
                        onEdited { YueAiKeyStore.setCustomPrompt(act, it) }
                    })
                })
            }
        }

        section(R.string.ai_user_call_name_label)
        card {
            val repo = YueAiRepository(act)
            row(block {
                addView(field(str(R.string.ai_user_call_name_hint)).apply {
                    setText(YueAiKeyStore.getUserCallName(act).ifBlank { repo.getUserDisplayName() })
                    onEdited { raw ->
                        YueAiKeyStore.setUserCallName(act, raw)
                        if (raw.isBlank()) repo.clearStoredUserNames()
                    }
                })
                addView(note(str(R.string.ai_user_call_name_sub)))
            })
        }
    }

    fun voice() {
        if (!state.viTtsChecked) {
            YueAiVoiceEngine.checkVietnameseTtsStatus(act) { hasVi, hasGoogle ->
                if (act.isFinishing || act.isDestroyed) return@checkVietnameseTtsStatus
                state.viTtsChecked = true
                state.viTtsHasVi = hasVi
                state.viTtsHasGoogle = hasGoogle
                if (!hasVi) refresh()
            }
        }
        if (!state.deviceViVoicesLoaded) {
            YueAiVoiceEngine.listVietnameseDeviceVoices(act) { voices ->
                if (act.isFinishing || act.isDestroyed) return@listVietnameseDeviceVoices
                state.deviceViVoicesLoaded = true
                state.deviceViVoices = voices
                refresh()
            }
        }
        section(R.string.ai_voice_engine_label)
        val engine = YueAiKeyStore.getVoiceEngine(act)
        val geminiDescRes = if (YueAiKeyStore.hasAnyKey(act, AiProvider.GEMINI)) {
            R.string.ai_voice_engine_gemini_desc
        } else {
            R.string.ai_voice_engine_gemini_no_key
        }
        card {
            for ((id, desc) in listOf(
                "device" to R.string.ai_voice_engine_device_desc,
                "edge" to R.string.ai_voice_engine_edge_desc,
                "gemini" to geminiDescRes
            )) {
                row(act.buildRadioRow(voiceName(id), str(desc), id == engine) {
                    YueAiKeyStore.setVoiceEngine(act, id)
                    refresh()
                })
            }
            if (state.viTtsChecked && !state.viTtsHasVi) {
                row(act.buildNavRow(
                    YueIcons.WARN,
                    str(R.string.ai_voice_cn_rom_title),
                    str(if (state.viTtsHasGoogle) R.string.ai_voice_cn_rom_download_sub else R.string.ai_voice_cn_rom_install_sub)
                ) {
                    openGoogleTtsHelper(state.viTtsHasGoogle)
                })
            }
        }

        section(R.string.ai_voice_style_label)
        val curStyle = YueAiKeyStore.getVoiceStyle(act)
        card {
            for ((id, titleRes, descRes) in listOf(
                Triple("tich_phong", R.string.ai_voice_style_tich_phong, R.string.ai_voice_style_tich_phong_desc),
                Triple("tvb_south", R.string.ai_voice_style_tvb_south, R.string.ai_voice_style_tvb_south_desc),
                Triple("natural", R.string.ai_voice_style_natural, R.string.ai_voice_style_natural_desc),
                Triple("cheerful", R.string.ai_voice_style_cheerful, R.string.ai_voice_style_cheerful_desc),
                Triple("storyteller", R.string.ai_voice_style_storyteller, R.string.ai_voice_style_storyteller_desc),
                Triple("brisk", R.string.ai_voice_style_brisk, R.string.ai_voice_style_brisk_desc)
            )) {
                row(act.buildRadioRow(str(titleRes), str(descRes), id == curStyle) {
                    YueAiKeyStore.setVoiceStyle(act, id)
                    refresh()
                })
            }
            if (engine == "gemini") {
                val customStyle = YueAiKeyStore.getVoiceCustomStyle(act)
                row(act.buildNavRow(
                    YueIcons.AI_SPARK,
                    str(R.string.ai_voice_custom_style_title),
                    customStyle.ifBlank { str(R.string.ai_voice_custom_style_empty) }
                ) {
                    showCustomVoiceStyleDialog()
                })
            }
        }

        section(R.string.ai_voice_speaker_label)
        card {
            when (engine) {
                "gemini" -> {
                    val curGem = YueAiKeyStore.getGeminiVoiceName(act)
                    row(act.buildNavRow(YueIcons.VOLUME, str(R.string.ai_voice_speaker_gemini_title), geminiVoiceLabel(curGem)) {
                        val names = YueAiVoiceEngine.GEMINI_VOICES
                        val labels = names.map { geminiVoiceLabel(it) }.toTypedArray()
                        val checked = names.indexOf(curGem).coerceAtLeast(0)
                        AlertDialog.Builder(act)
                            .setTitle(R.string.ai_voice_speaker_gemini_title)
                            .setSingleChoiceItems(labels, checked) { dlg, which ->
                                YueAiKeyStore.setGeminiVoiceName(act, names[which])
                                dlg.dismiss()
                                refresh()
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    })
                }
                "edge" -> {
                    val curEdge = YueAiKeyStore.getEdgeVoiceId(act)
                    for ((id, titleRes, descRes) in listOf(
                        Triple("vi-VN-HoaiMyNeural", R.string.ai_voice_speaker_edge_hoaimy, R.string.ai_voice_speaker_edge_hoaimy_desc),
                        Triple("vi-VN-NamMinhNeural", R.string.ai_voice_speaker_edge_namminh, R.string.ai_voice_speaker_edge_namminh_desc)
                    )) {
                        row(act.buildRadioRow(str(titleRes), str(descRes), id == curEdge) {
                            YueAiKeyStore.setEdgeVoiceId(act, id)
                            refresh()
                        })
                    }
                }
                else -> {
                    val curDev = YueAiKeyStore.getDeviceVoiceName(act)
                    val curLabel = state.deviceViVoices.firstOrNull { it.first == curDev }?.second
                        ?: str(R.string.ai_voice_speaker_device_auto)
                    row(act.buildNavRow(YueIcons.VOLUME, str(R.string.ai_voice_speaker_device_title), curLabel) {
                        val items = listOf("" to str(R.string.ai_voice_speaker_device_auto)) + state.deviceViVoices
                        val labels = items.map { it.second }.toTypedArray()
                        val checked = items.indexOfFirst { it.first == curDev }.coerceAtLeast(0)
                        AlertDialog.Builder(act)
                            .setTitle(R.string.ai_voice_speaker_device_title)
                            .setSingleChoiceItems(labels, checked) { dlg, which ->
                                YueAiKeyStore.setDeviceVoiceName(act, items[which].first)
                                dlg.dismiss()
                                refresh()
                            }
                            .setNegativeButton(android.R.string.cancel, null)
                            .show()
                    })
                }
            }
        }

        section(R.string.ai_voice_tuning_label)
        val curRate = YueAiKeyStore.getVoiceRateOffset(act)
        val curPitch = YueAiKeyStore.getVoicePitchOffset(act)
        card {
            row(act.buildNavRow(YueIcons.SLIDERS, str(R.string.ai_voice_speed_title), String.format("%.2fx", curRate)) {
                val rates = listOf(0.85f, 0.95f, 1.00f, 1.10f, 1.25f)
                val labels = rates.map { String.format("%.2fx", it) }.toTypedArray()
                val checked = rates.indices.minByOrNull { kotlin.math.abs(rates[it] - curRate) } ?: 2
                AlertDialog.Builder(act)
                    .setTitle(R.string.ai_voice_speed_title)
                    .setSingleChoiceItems(labels, checked) { dlg, which ->
                        YueAiKeyStore.setVoiceRateOffset(act, rates[which])
                        dlg.dismiss()
                        refresh()
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            })
            if (engine != "gemini") {
                row(act.buildNavRow(YueIcons.SLIDERS, str(R.string.ai_voice_pitch_title), String.format("%.2fx", curPitch)) {
                    val pitches = listOf(0.90f, 1.00f, 1.10f)
                    val labels = pitches.map { String.format("%.2fx", it) }.toTypedArray()
                    val checked = pitches.indices.minByOrNull { kotlin.math.abs(pitches[it] - curPitch) } ?: 1
                    AlertDialog.Builder(act)
                        .setTitle(R.string.ai_voice_pitch_title)
                        .setSingleChoiceItems(labels, checked) { dlg, which ->
                            YueAiKeyStore.setVoicePitchOffset(act, pitches[which])
                            dlg.dismiss()
                            refresh()
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                })
            }
            row(act.buildNavRow(YueIcons.PLAY, str(R.string.ai_voice_preview_title), str(R.string.ai_voice_preview_sub)) {
                state.releasePreview()
                val player = YueAiVoiceEngine(act)
                state.previewEngine = player
                player.speakMessage(str(R.string.ai_voice_preview_sample))
            })
        }
        section(R.string.ai_stt_mode_label)
        val sttMode = YueAiKeyStore.getSttMode(act)
        card {
            for ((id, titleRes, descRes) in listOf(
                Triple(YueAiKeyStore.STT_MODE_DEVICE, R.string.ai_stt_mode_device, R.string.ai_stt_mode_device_desc),
                Triple(YueAiKeyStore.STT_MODE_AI, R.string.ai_stt_mode_ai, R.string.ai_stt_mode_ai_desc)
            )) {
                row(act.buildRadioRow(str(titleRes), str(descRes), id == sttMode) {
                    YueAiKeyStore.setSttMode(act, id)
                    refresh()
                })
            }
        }
        section(R.string.ai_sec_conversation)
        card {
            row(act.buildSwitchRow(YueIcons.VOLUME, str(R.string.ai_always_speak_text), str(R.string.ai_always_speak_text_sub), YueAiKeyStore.isAlwaysSpeakTextReplies(act)) {
                YueAiKeyStore.setAlwaysSpeakTextReplies(act, it)
            })
            row(act.buildSwitchRow(YueIcons.MIC, str(R.string.ai_continuous_voice), str(R.string.ai_continuous_voice_sub), YueAiKeyStore.isContinuousVoice(act)) {
                YueAiKeyStore.setContinuousVoice(act, it)
            })
        }
    }

    fun launch() {
        section(R.string.ai_sec_display)
        card {
            row(act.buildSwitchRow(YueIcons.AI_SPARK, str(R.string.ai_floating_overlay_toggle), str(R.string.ai_floating_overlay_sub), YueAiKeyStore.isFloatingOverlayMode(act)) {
                YueAiKeyStore.setFloatingOverlayMode(act, it)
            })
            row(act.buildSwitchRow(YueIcons.YUE_MOON, str(R.string.ai_browser_fab_toggle), str(R.string.ai_browser_fab_sub), YueAiKeyStore.isBrowserFloatingButtonEnabled(act)) {
                YueAiKeyStore.setBrowserFloatingButtonEnabled(act, it)
            })
        }
        section(R.string.ai_sec_anywhere)
        card {
            row(act.buildNavRow(YueIcons.MIC, str(R.string.ai_set_default_assistant), str(if (isDefaultAssistant()) R.string.ai_assist_status_on else R.string.ai_set_default_assistant_sub)) {
                openDefaultAssistantSettings(act)
            })
            row(act.buildNavRow(YueIcons.EXTERNAL, str(R.string.ai_pin_shortcut), str(R.string.ai_pin_shortcut_sub)) { pinAyueHomeShortcut(act) })
            row(act.buildNavRow(YueIcons.SHIELD, str(R.string.ai_battery_opt_title), str(R.string.ai_battery_opt_sub)) {
                val ok = runCatching {
                    act.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    true
                }.getOrDefault(false)
                if (!ok) openAppDetails()
            })
            row(act.buildNavRow(YueIcons.INFO, str(R.string.ai_cn_rom_tip_title), str(R.string.ai_cn_rom_tip_sub)) {
                openDefaultAssistantSettings(act)
            })
        }
        section(R.string.ai_assist_mode_title)
        val assistMode = YueAiKeyStore.getAssistLaunchMode(act)
        card {
            for ((id, titleRes, descRes) in listOf(
                Triple(YueAiKeyStore.ASSIST_MODE_VOICE, R.string.ai_assist_mode_voice, R.string.ai_assist_mode_voice_sub),
                Triple(YueAiKeyStore.ASSIST_MODE_VOICE_SCREEN, R.string.ai_assist_mode_screen, R.string.ai_assist_mode_screen_sub),
                Triple(YueAiKeyStore.ASSIST_MODE_TRANSLATE, R.string.ai_assist_mode_translate, R.string.ai_assist_mode_translate_sub)
            )) {
                row(act.buildRadioRow(str(titleRes), str(descRes), id == assistMode) {
                    YueAiKeyStore.setAssistLaunchMode(act, id)
                    refresh()
                })
            }
        }
    }

    fun access() {
        val granted = YueWeatherHelper.hasLocationPermission(act)
        val gpsOn = YueWeatherHelper.isLocationServiceEnabled(act)
        section(R.string.ai_sec_permissions)
        card {
            val mic = act.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            row(act.buildNavRow(
                if (mic) YueIcons.CHECK_CIRCLE else YueIcons.MIC,
                str(R.string.ai_mic_perm_title),
                str(if (mic) R.string.ai_mic_perm_on else R.string.ai_mic_perm_off)
            ) {
                if (mic) openAppDetails()
                else act.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), YueSettingsActivity.REQ_AI_MIC_PERM)
            })
            row(act.buildNavRow(
                if (granted && gpsOn) YueIcons.CHECK_CIRCLE else YueIcons.WARN,
                str(R.string.ai_location_perm_title),
                str(
                    when {
                        !granted -> R.string.ai_location_perm_off
                        !gpsOn -> R.string.ai_location_gps_off_sub
                        else -> R.string.ai_location_perm_on
                    }
                )
            ) { askLocation() })
            row(act.buildNavRow(
                if (isDefaultAssistant()) YueIcons.CHECK_CIRCLE else YueIcons.IMAGE,
                str(R.string.ai_screen_context_perm),
                act.getString(R.string.ai_screen_context_perm_sub, str(if (isDefaultAssistant()) R.string.ai_assist_status_on else R.string.ai_assist_status_off))
            ) { openDefaultAssistantSettings(act) })
        }
    }

    fun services() {
        val primary = YueAiKeyStore.getProvider(act)
        val (ready, others) = AiProvider.entries.partition { YueAiKeyStore.isReady(act, it) }
        if (ready.isNotEmpty()) {
            section(R.string.ai_sec_connected)
            card {
                for (p in ready.sortedByDescending { it == primary }) {
                    val parts = ArrayList<String>()
                    if (p == primary) parts += str(R.string.ai_service_preferred)
                    if (YueAiUsageText.allRejected(act, p)) parts += str(R.string.ai_key_rejected_short)
                    parts += act.getString(R.string.ai_usage_today, YueAiUsageText.requestsToday(act, p))
                    if (YueAiUsageText.waiting(act, p).isNotEmpty()) parts += str(R.string.ai_service_some_waiting)
                    row(serviceRow(p, parts.joinToString(" \u2022 ")))
                }
            }
        }
        val (free, rest) = others.partition { it.hasFreeTierWithoutCard && it != AiProvider.CUSTOM }
        if (free.isNotEmpty()) {
            section(R.string.ai_sec_free_services)
            card { for (p in free) row(serviceRow(p, str(serviceHint(p)))) }
        }
        if (rest.isNotEmpty()) {
            section(R.string.ai_sec_other_services)
            card { for (p in rest) row(serviceRow(p, str(serviceHint(p)))) }
        }
        section(R.string.ai_sec_out_of_quota)
        card {
            row(act.buildSwitchRow(YueIcons.FLASH, str(R.string.ai_cross_failover_toggle), str(R.string.ai_cross_failover_sub), YueAiKeyStore.isCrossProviderFailover(act)) {
                YueAiKeyStore.setCrossProviderFailover(act, it)
            })
        }
        val latencyStats = YueAiLatencyStats.summaries(act)
        if (latencyStats.isNotEmpty()) {
            section(R.string.ai_sec_speed_stats)
            card {
                for (st in latencyStats.take(6)) {
                    val pLabel = AiProvider.entries.firstOrNull { it.id == st.providerId }?.displayName ?: st.providerId
                    val title = if (st.model.isNotBlank()) "$pLabel \u2022 ${st.model}" else pLabel
                    val sub = act.getString(R.string.ai_speed_stats_row, st.avgTtftMs, st.avgTotalMs, st.count)
                    row(act.buildNavRow(YueIcons.CLOCK, title, sub) { })
                }
                row(act.buildActionRow(YueIcons.TRASH, str(R.string.ai_speed_stats_clear), str(R.string.ai_speed_stats_clear_sub), danger = false) {
                    YueAiLatencyStats.clear(act)
                    YueToast.show(act, str(R.string.ai_speed_stats_cleared))
                    refresh()
                })
            }
        }
        listCol.addView(footnote(str(R.string.ai_free_tier_privacy)))
    }

    fun service(p: AiProvider) {
        val ready = YueAiKeyStore.isReady(act, p)
        if (ready) {
            section(R.string.ai_sec_status)
            card {
                row(act.buildRadioRow(
                    str(R.string.ai_service_prefer),
                    str(if (p == AiProvider.DEEPSEEK) R.string.ai_service_prefer_paid_sub else R.string.ai_service_prefer_sub),
                    YueAiKeyStore.getProvider(act) == p
                ) {
                    YueAiKeyStore.setProvider(act, p)
                    refresh()
                })
                row(testBlock(
                    (listOf(act.getString(R.string.ai_usage_today, YueAiUsageText.requestsToday(act, p))) + YueAiUsageText.waiting(act, p)).joinToString("\n")
                ) { listOf(p to YueAiClient.testConnection(act, p)) })
            }
        }

        if (p == AiProvider.CUSTOM) {
            section(R.string.ai_custom_url_label)
            card {
                row(block {
                    addView(field("https://your-endpoint/v1").apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                        setText(YueAiKeyStore.getCustomBaseUrl(act))
                        onEdited { YueAiKeyStore.setCustomBaseUrl(act, it) }
                    })
                })
            }
        }

        section(R.string.ai_sec_keys)
        card {
            for (key in YueAiKeyStore.getKeyPool(act, p)) row(keyRow(p, key))
            row(addKeyBlock(p))
        }
        if (p == AiProvider.GEMINI) listCol.addView(footnote(str(R.string.ai_free_tier_note)))

        if (ready || p == AiProvider.CUSTOM) {
            section(R.string.ai_sec_advanced)
            card {
                row(block {
                    addView(field(str(R.string.ai_custom_model_label)).apply {
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                        setText(YueAiKeyStore.getCustomModel(act, p))
                        onEdited { YueAiKeyStore.setCustomModel(act, p, it) }
                    })
                    addView(note(str(if (p == AiProvider.CUSTOM) R.string.ai_custom_model_sub else R.string.ai_advanced_sub)))
                })
            }
        }
    }

    // endregion
    // region parts

    /** Who A Yue is right now: ready or not, how much it was used today, and one clear next step. */
    private fun statusCard(): View {
        val ready = readyServices(act)
        val rejected = ready.isNotEmpty() && ready.all { YueAiUsageText.allRejected(act, it) }
        val card = act.startCardGroup()
        card.addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(18f), dp(16f), dp(4f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.ayueEmblem(act, palette.accent, if (palette.isDark) Color.WHITE else palette.accent, 32f))
                background = YueTheme.rounded(palette.accentSoft, 18f, act)
            }, LinearLayout.LayoutParams(dp(56f), dp(56f)))
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14f), 0, 0, 0)
                addView(YueTheme.text(act, str(
                    when {
                        ready.isEmpty() -> R.string.ai_status_need_key
                        rejected -> R.string.ai_status_rejected
                        else -> R.string.ai_status_ready
                    }
                ), 17f, palette.textPrimary, medium = true))
                val sub = if (ready.isEmpty()) str(R.string.ai_status_need_key_sub)
                else if (rejected) str(R.string.ai_status_rejected_sub)
                else act.getString(R.string.ai_status_ready_sub, ready.size, ready.sumOf { YueAiUsageText.requestsToday(act, it) })
                addView(YueTheme.text(act, sub, 12.5f, palette.textSecondary).apply { setPadding(0, dp(3f), 0, 0) })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        })
        if (ready.isEmpty()) {
            card.addView(block {
                addView(button(str(R.string.ai_status_add_key), primary = true) { open(Target.Services) })
            })
        } else {
            card.addView(testBlock("") { YueAiClient.testAllConfiguredProviders(act) })
        }
        return card
    }

    private fun serviceRow(p: AiProvider, sub: String): View =
        act.buildNavRow(
            when {
                !YueAiKeyStore.isReady(act, p) -> YueIcons.PLUS
                YueAiUsageText.allRejected(act, p) -> YueIcons.WARN
                else -> YueIcons.CHECK_CIRCLE
            },
            serviceName(act, p),
            sub
        ) {
            open(Target.Service(p))
        }

    private fun serviceHint(p: AiProvider): Int = when (p) {
        AiProvider.GEMINI -> R.string.ai_service_gemini_hint
        AiProvider.GROQ -> R.string.ai_service_groq_hint
        AiProvider.OPENROUTER -> R.string.ai_service_openrouter_hint
        AiProvider.FREEAI -> R.string.ai_service_freeai_hint
        AiProvider.NVIDIA -> R.string.ai_service_nvidia_hint
        AiProvider.MISTRAL -> R.string.ai_service_mistral_hint
        AiProvider.DEEPSEEK -> R.string.ai_service_deepseek_hint
        AiProvider.CUSTOM -> R.string.ai_service_custom_hint
    }

    /** A saved key: only its ends are shown. */
    private fun keyRow(p: AiProvider, key: String): View = LinearLayout(act).apply {
        val rejected = YueAiUsageText.isRejected(act, p, key)
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(14f), dp(10f), dp(8f), dp(10f))
        addView(
            if (rejected) act.iconBadge(YueIcons.WARN, palette.danger, YueTheme.withAlpha(palette.danger, if (palette.isDark) 40 else 22))
            else act.iconBadge(YueIcons.KEY, palette.accent, palette.accentSoft)
        )
        addView(LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13f), 0, dp(8f), 0)
            val shown = if (key.length > 12) "${key.take(4)} \u2022\u2022\u2022\u2022 ${key.takeLast(4)}" else "\u2022\u2022\u2022\u2022"
            addView(YueTheme.text(act, shown, 14.5f, palette.textPrimary, medium = true))
            if (rejected) addView(YueTheme.text(act, str(R.string.ai_key_rejected), 12f, palette.danger).apply { setPadding(0, dp(2f), 0, 0) })
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, YueIcons.TRASH, palette.textSecondary, 18f))
            background = YueTheme.ripple(act, Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = str(R.string.ai_key_remove)
            setOnClickListener {
                YueDialogs.showConfirm(
                    ctx = act,
                    title = str(R.string.ai_key_remove),
                    message = act.getString(R.string.ai_key_remove_msg, serviceName(act, p)),
                    positiveText = str(R.string.delete),
                    negativeText = str(R.string.cancel),
                    iconPath = YueIcons.TRASH,
                    danger = true,
                    palette = palette,
                    onPositive = {
                        YueAiKeyStore.removeKey(act, p, key)
                        refresh()
                    }
                )
            }
        }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
    }

    private fun addKeyBlock(p: AiProvider): View = block {
        val input = field(str(R.string.ai_api_keys_hint)).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = android.graphics.Typeface.DEFAULT
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        fun save() {
            val raw = input.text.toString().trim()
            if (raw.isBlank()) {
                input.requestFocus()
                return
            }
            if (p == AiProvider.GEMINI && (raw.contains("...") || raw.contains("\u2026") || raw.length < 20)) {
                YueToast.show(act, str(R.string.ai_key_masked_warning), YueToast.Kind.ERROR)
                return
            }
            YueAiKeyStore.addKeys(act, p, raw)
            act.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(input.windowToken, 0)
            YueToast.show(act, str(R.string.ai_key_added), YueToast.Kind.SUCCESS)
            refresh()
        }
        input.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_DONE) {
                save()
                true
            } else false
        }
        addView(input)
        addView(LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10f), 0, 0)
            addView(button(str(R.string.ai_key_add), primary = true) { save() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (p.keyHelpUrl.isNotBlank()) {
                addView(
                    button(str(if (p.hasFreeTierWithoutCard) R.string.ai_get_free_key else R.string.ai_get_key), primary = false) {
                        act.startActivity(Intent(act, YueBrowserActivity::class.java).apply {
                            action = Intent.ACTION_VIEW
                            data = Uri.parse(p.keyHelpUrl)
                        })
                    },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(10f) }
                )
            }
        })
        addView(note(str(R.string.ai_key_stored_note)))
    }

    /** Optional info text, a test button, and the outcome of the test below it. */
    private fun testBlock(info: String, run: suspend () -> List<Pair<AiProvider, Result<String>>>): View = block {
        if (info.isNotEmpty()) {
            addView(YueTheme.text(act, info, 13f, palette.textSecondary).apply {
                setLineSpacing(dp(3f).toFloat(), 1f)
                setPadding(0, 0, 0, dp(10f))
            })
        }
        lateinit var btn: TextView
        btn = button(str(R.string.ai_test_connection), primary = false) {
            btn.isEnabled = false
            btn.text = str(R.string.ai_testing_connection)
            uiScope.launch {
                state.tested = run()
                refresh()
            }
        }
        addView(btn)
        for ((p, res) in state.tested) {
            val ok = res.isSuccess
            val detail = res.fold({ act.getString(R.string.ai_test_ok, it) }, { YueAiErrorText.describe(act, it) })
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10f), 0, 0)
                addView(ImageView(act).apply {
                    setImageDrawable(YueIcons.stroke(act, if (ok) YueIcons.CHECK_CIRCLE else YueIcons.WARN, if (ok) palette.accent else palette.danger, 18f))
                }, LinearLayout.LayoutParams(dp(18f), dp(18f)))
                addView(YueTheme.text(act, "${serviceName(act, p)}: $detail", 12.5f, palette.textPrimary).apply {
                    setPadding(dp(8f), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            })
        }
    }

    // endregion
    // region small builders

    // region skills, reminders, watched pages

    fun skills() {
        val repo = YueAiRepository(act)
        repo.seedDefaultSkillsIfEmpty()
        val isVi = isVi()
        val catalog = YueSkillHub.cached(act)
        val byName = catalog?.skills.orEmpty().associateBy { it.skill.name }
        val all = repo.listSkills(64, includeDisabled = true)
        val (mine, yue) = all.partition { it.source == YueAiRepository.SOURCE_USER }
        listCol.addView(note(str(R.string.ai_skills_intro)).apply { setPadding(dp(12f), dp(4f), dp(12f), dp(4f)) })

        if (yue.isNotEmpty()) {
            section(R.string.ai_skills_sec_yue)
            card {
                for (sk in yue.sortedBy { byName[it.name]?.title(isVi) ?: builtinLabel(it.name)?.first ?: it.name }) {
                    val c = byName[sk.name]
                    val label = builtinLabel(sk.name)
                    row(skillRow(
                        sk,
                        c?.title(isVi) ?: label?.first ?: prettyName(sk.name),
                        c?.summary(isVi)?.ifBlank { null } ?: label?.second ?: sk.triggerKeywords,
                        deletable = false,
                        repo = repo
                    ))
                }
            }
        }
        if (mine.isNotEmpty()) {
            section(R.string.ai_skills_sec_mine)
            card { for (sk in mine) row(skillRow(sk, prettyName(sk.name), sk.instructions, deletable = true, repo = repo)) }
        }
        val more = catalog?.skills.orEmpty().filter { !it.auto && !repo.hasSkill(it.skill.name) }
        if (more.isNotEmpty()) {
            section(R.string.ai_skills_sec_more)
            card {
                for (c in more) {
                    row(act.buildActionRow(YueIcons.PLUS, c.title(isVi), c.summary(isVi), danger = false) {
                        if (YueSkillHub.install(act, c)) YueToast.show(act, act.getString(R.string.ai_skills_added, c.title(isVi)), YueToast.Kind.SUCCESS)
                        refresh()
                    })
                }
            }
        }
        section(R.string.ai_skills_sec_hub)
        card {
            row(act.buildActionRow(YueIcons.RELOAD, str(R.string.ai_skills_check), str(R.string.ai_skills_check_sub), danger = false) {
                uiScope.launch {
                    val n = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { YueSkillHub.refresh(act) }
                    when {
                        n < 0 -> YueToast.show(act, R.string.ai_skills_check_failed, YueToast.Kind.ERROR)
                        n == 0 -> YueToast.show(act, R.string.ai_skills_up_to_date)
                        else -> YueToast.show(act, act.getString(R.string.ai_skills_updated, n), YueToast.Kind.SUCCESS)
                    }
                    refresh()
                }
            })
        }
    }

    private fun skillRow(sk: YueAiRepository.AiSkill, title: String, sub: String, deletable: Boolean, repo: YueAiRepository): View =
        LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(11f), dp(10f), dp(11f))
            addView(act.iconBadge(YueIcons.STAR, palette.accent, palette.accentSoft))
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(13f), 0, dp(8f), 0)
                addView(YueTheme.text(act, title, 14.5f, if (sk.enabled) palette.textPrimary else palette.textSecondary, medium = true))
                addView(YueTheme.text(act, sub, 12f, palette.textSecondary).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(2f), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (deletable) addView(trashButton { confirmDelete(title) { repo.deleteSkill(sk.name); refresh() } }, LinearLayout.LayoutParams(dp(44f), dp(44f)))
            addView(android.widget.Switch(act).apply {
                isChecked = sk.enabled
                contentDescription = title
                YueTheme.tintSwitch(this, palette)
                setOnCheckedChangeListener { _, on -> repo.setSkillEnabled(sk.name, on) }
            })
        }

    fun reminders() {
        val briefOn = YueDailyBrief.isEnabled(act)
        val (bh, bm) = YueDailyBrief.getTime(act)
        val timeLabel = String.format("%02d:%02d", bh, bm)
        card {
            row(act.buildSwitchRow(YueIcons.YUE_MOON, str(R.string.ai_brief_title), act.getString(R.string.ai_brief_sub, timeLabel), briefOn) { on ->
                YueDailyBrief.setSchedule(act, on)
                refresh()
            })
            if (briefOn) {
                row(act.buildActionRow(YueIcons.CLOCK, str(R.string.ai_brief_time_title), act.getString(R.string.ai_brief_time_sub, timeLabel), danger = false) {
                    val slots = listOf(6 to 30, 7 to 0, 8 to 0, 12 to 0, 20 to 0)
                    val labels = slots.map { (h, m) -> String.format("%02d:%02d", h, m) }
                    val curIdx = slots.indexOfFirst { it.first == bh && it.second == bm }.coerceAtLeast(1)
                    YueDialogs.showSingleChoice(act, str(R.string.ai_brief_time_title), labels, curIdx, YueIcons.CLOCK, palette) { idx ->
                        val (nh, nm) = slots[idx]
                        YueDailyBrief.setSchedule(act, true, nh, nm)
                        refresh()
                    }
                })
            }
        }
        if (!YueReminders.exactAllowed(act) && Build.VERSION.SDK_INT >= 31) {
            card {
                row(act.buildActionRow(YueIcons.CLOCK, str(R.string.ai_reminders_exact), str(R.string.ai_reminders_exact_sub), danger = false) {
                    runCatching {
                        act.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + act.packageName)))
                    }.onFailure { openAppDetails() }
                })
            }
        }
        notificationsBlock()
        card {
            row(act.buildActionRow(YueIcons.PLUS, str(R.string.ai_sched_add), str(R.string.ai_sched_add_sub), danger = false) {
                showCreateScheduledTaskDialog()
            })
        }
        val list = YueReminders.list(act)
        if (list.isEmpty()) {
            listCol.addView(note(str(R.string.ai_reminders_empty)).apply { setPadding(dp(12f), dp(12f), dp(12f), dp(4f)) })
            return
        }
        section(R.string.ai_reminders_upcoming)
        card {
            for (r in list) {
                val meta = YueReminders.getMeta(act, r.id)
                val repTag = when (r.repeatRule) {
                    "daily" -> str(R.string.ai_repeat_daily)
                    "weekly" -> str(R.string.ai_repeat_weekly)
                    "monthly" -> str(R.string.ai_repeat_monthly)
                    "ai_daily" -> "${str(R.string.ai_repeat_ai)} \u2022 ${str(R.string.ai_repeat_daily)}"
                    "ai_weekly" -> "${str(R.string.ai_repeat_ai)} \u2022 ${str(R.string.ai_repeat_weekly)}"
                    "ai_monthly" -> "${str(R.string.ai_repeat_ai)} \u2022 ${str(R.string.ai_repeat_monthly)}"
                    else -> if (r.aiPrompt.isNotBlank()) str(R.string.ai_repeat_once_ai) else ""
                }
                val parts = ArrayList<String>()
                parts += YueReminders.formatDue(act, r.dueMs)
                if (repTag.isNotEmpty()) parts += repTag
                if (meta.paused) parts += str(R.string.ai_sched_paused)
                if (meta.lastRunMs > 0L) parts += act.getString(R.string.ai_sched_last_run, YueReminders.formatDue(act, meta.lastRunMs))
                val icon = if (meta.paused) YueIcons.PAUSE else if (r.aiPrompt.isNotBlank()) YueIcons.AI_SPARK else YueIcons.BELL
                row(itemRow(icon, r.text, parts.joinToString(" \u2022 "), onClick = {
                    showScheduledTaskActions(r, meta)
                }) {
                    confirmDelete(r.text) { YueReminders.cancel(act, r.id); refresh() }
                })
            }
        }
    }

    private fun showCreateScheduledTaskDialog() {
        YueDialogs.showDualInput(
            ctx = act,
            title = str(R.string.ai_sched_add),
            hint1 = str(R.string.ai_sched_prompt_hint),
            val1 = "",
            hint2 = str(R.string.ai_sched_time_hint),
            val2 = "07:00",
            positiveText = str(R.string.ai_sched_next),
            negativeText = str(R.string.cancel),
            iconPath = YueIcons.CLOCK,
            palette = palette
        ) { rawPrompt, rawTime ->
            val prompt = rawPrompt.trim()
            if (prompt.isEmpty()) {
                YueToast.show(act, str(R.string.ai_sched_invalid), YueToast.Kind.ERROR)
                return@showDualInput
            }
            val dueMs = parseScheduledTimeMs(rawTime.trim())
            val repeatLabels = listOf(
                str(R.string.ai_sched_repeat_once),
                str(R.string.ai_repeat_daily),
                str(R.string.ai_repeat_weekly),
                str(R.string.ai_repeat_monthly)
            )
            val repeatValues = listOf("", "ai_daily", "ai_weekly", "ai_monthly")
            YueDialogs.showSingleChoice(
                ctx = act,
                title = str(R.string.ai_sched_repeat_title),
                options = repeatLabels,
                selectedIndex = 1,
                iconPath = YueIcons.CLOCK,
                palette = palette
            ) { idx ->
                val rule = repeatValues.getOrElse(idx) { "ai_daily" }
                val saved = YueReminders.add(
                    ctx = act,
                    text = prompt.take(80),
                    dueMs = dueMs,
                    repeatRule = rule,
                    aiPrompt = prompt
                )
                if (saved == null) {
                    YueToast.show(act, str(R.string.ai_sched_limit), YueToast.Kind.ERROR)
                } else {
                    YueToast.show(act, act.getString(R.string.ai_sched_saved, YueReminders.formatDue(act, dueMs)))
                    refresh()
                }
            }
        }
    }

    private fun parseScheduledTimeMs(rawTime: String): Long {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(rawTime)
        val cal = java.util.Calendar.getInstance()
        val now = cal.timeInMillis
        if (m != null) {
            val h = m.groupValues[1].toInt().coerceIn(0, 23)
            val min = m.groupValues[2].toInt().coerceIn(0, 59)
            cal.set(java.util.Calendar.HOUR_OF_DAY, h)
            cal.set(java.util.Calendar.MINUTE, min)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
            if (cal.timeInMillis <= now + 30_000L) {
                cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
            }
            return cal.timeInMillis
        }
        return now + 3_600_000L
    }

    private fun showScheduledTaskActions(r: YueReminders.Reminder, meta: YueReminders.TaskMeta) {
        val items = ArrayList<YueDialogs.MenuItem>()
        if (meta.lastSessionId > 0L) {
            items += YueDialogs.MenuItem(str(R.string.ai_sched_open_last), YueIcons.AI_SPARK) {
                openAiSession(meta.lastSessionId)
            }
        }
        items += YueDialogs.MenuItem(str(R.string.ai_sched_run_now), YueIcons.PLAY) {
            YueToast.show(act, str(R.string.ai_sched_running))
            uiScope.launch {
                val sid = withContext(Dispatchers.IO) {
                    YueReminders.executeScheduledAiTask(act, r.id, forceRun = true)
                }
                if (sid > 0L) {
                    refresh()
                    openAiSession(sid)
                } else {
                    YueToast.show(act, str(R.string.ai_sched_run_failed), YueToast.Kind.ERROR)
                }
            }
        }
        items += YueDialogs.MenuItem(
            str(if (meta.paused) R.string.ai_sched_resume else R.string.ai_sched_pause),
            if (meta.paused) YueIcons.PLAY else YueIcons.PAUSE
        ) {
            YueReminders.setPaused(act, r.id, !meta.paused)
            refresh()
        }
        items += YueDialogs.MenuItem(str(R.string.delete), YueIcons.TRASH, danger = true) {
            confirmDelete(r.text) { YueReminders.cancel(act, r.id); refresh() }
        }
        val subtitle = meta.lastPreview.ifBlank { YueReminders.formatDue(act, r.dueMs) }
        YueDialogs.showActionMenu(act, r.text, items, subtitle = subtitle, iconPath = YueIcons.CLOCK, palette = palette)
    }

    private fun openAiSession(sessionId: Long) {
        act.startActivity(Intent(act, YueAiChatActivity::class.java).apply {
            putExtra(YueAiChatActivity.EXTRA_SESSION_ID, sessionId)
        })
    }

    fun watches() {
        notificationsBlock()
        val list = YuePageWatch.list(act)
        if (list.isEmpty()) {
            listCol.addView(note(str(R.string.ai_watches_empty)).apply { setPadding(dp(12f), dp(12f), dp(12f), dp(4f)) })
            return
        }
        section(R.string.ai_watches_active)
        card {
            for (w in list) {
                val parts = ArrayList<String>()
                parts += act.getString(R.string.ai_watch_every, w.everyHours)
                if (w.keyword.isNotEmpty()) parts += act.getString(R.string.ai_watch_keyword, w.keyword)
                when {
                    w.failCount >= 3 -> parts += str(R.string.ai_watch_unreadable)
                    w.lastChangeMs > 0 -> parts += act.getString(R.string.ai_watch_last_change, YueReminders.formatDue(act, w.lastChangeMs))
                }
                val title = w.title.ifBlank { Uri.parse(w.url).host ?: w.url }
                row(itemRow(YueIcons.RELOAD, title, parts.joinToString(" \u2022 "), onClick = {
                    act.startActivity(Intent(act, YueBrowserActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse(w.url)
                    })
                }) { confirmDelete(title) { YuePageWatch.remove(act, w.id); refresh() } })
            }
        }
        listCol.addView(footnote(str(R.string.ai_watches_foot)))
    }

    fun macros() {
        card {
            row(act.buildActionRow(YueIcons.PLUS, str(R.string.ai_macros_add), str(R.string.ai_macros_add_sub), danger = false) {
                YueDialogs.showDualInput(
                    ctx = act,
                    title = str(R.string.ai_macros_add),
                    hint1 = str(R.string.ai_macros_name_hint),
                    val1 = "",
                    hint2 = str(R.string.ai_macros_steps_hint),
                    val2 = "",
                    positiveText = str(R.string.save),
                    negativeText = str(R.string.cancel),
                    iconPath = YueIcons.SLIDERS,
                    palette = palette
                ) { rawName, rawSteps ->
                    val name = rawName.trim()
                    val steps = YueAgentMacros.parseSteps(rawSteps)
                    if (name.isEmpty() || steps.isEmpty()) {
                        YueToast.show(act, str(R.string.ai_macros_invalid), YueToast.Kind.ERROR)
                    } else {
                        YueAgentMacros.saveCustom(act, name, steps)
                        YueToast.show(act, act.getString(R.string.ai_macros_saved, name))
                        refresh()
                    }
                }
            })
        }

        val custom = YueAgentMacros.listCustom(act)
        section(R.string.ai_macros_sec_custom)
        if (custom.isEmpty()) {
            listCol.addView(footnote(str(R.string.ai_macros_empty_hint)))
        } else {
            card {
                for (m in custom) {
                    row(itemRow(YueIcons.SLIDERS, m.name, m.steps.joinToString(" -> "), onClick = {
                        val res = YueLocalActionRouter.tryHandle(act, "chạy macro ${m.name}")
                        if (res is YueLocalActionRouter.RouteResult.Handled) {
                            YueToast.show(act, res.replyText.lineSequence().firstOrNull().orEmpty().ifBlank { m.name })
                        }
                    }) { confirmDelete(m.name) { YueAgentMacros.deleteCustom(act, m.name); refresh() } })
                }
            }
        }

        section(R.string.ai_macros_sec_builtin)
        card {
            for (m in YueAgentMacros.BUILTIN_MACROS) {
                row(act.buildNavRow(
                    YueIcons.PLAY,
                    "${m.name} (${str(R.string.ai_macros_builtin_tag)})",
                    m.steps.joinToString(" -> ")
                ) {
                    val res = YueLocalActionRouter.tryHandle(act, "chạy macro ${m.name}")
                    if (res is YueLocalActionRouter.RouteResult.Handled) {
                        YueToast.show(act, res.replyText.lineSequence().firstOrNull().orEmpty().ifBlank { m.name })
                    }
                })
            }
        }
    }

    private fun notificationsBlock() {
        if (Build.VERSION.SDK_INT < 33) return
        if (act.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        card {
            row(act.buildActionRow(YueIcons.BELL, str(R.string.ai_notif_needed), str(R.string.ai_notif_needed_sub), danger = false) {
                if (act.shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS) || !notifAsked) {
                    notifAsked = true
                    act.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), YueSettingsActivity.REQ_NOTIF_PERM)
                } else {
                    openAppDetails()
                }
            })
        }
    }

    private fun itemRow(icon: String, title: String, sub: String, onClick: (() -> Unit)?, onDelete: () -> Unit): View =
        LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(11f), dp(6f), dp(11f))
            if (onClick != null) {
                background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
                setOnClickListener { onClick() }
            }
            addView(act.iconBadge(icon, palette.accent, palette.accentSoft))
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(13f), 0, dp(8f), 0)
                addView(YueTheme.text(act, title, 14.5f, palette.textPrimary, medium = true).apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (sub.isNotEmpty()) addView(YueTheme.text(act, sub, 12f, palette.textSecondary).apply { setPadding(0, dp(2f), 0, 0) })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(trashButton(onDelete), LinearLayout.LayoutParams(dp(44f), dp(44f)))
        }

    private fun trashButton(onClick: () -> Unit): ImageView = ImageView(act).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(YueIcons.stroke(act, YueIcons.TRASH, palette.textSecondary, 18f))
        background = YueTheme.ripple(act, Color.TRANSPARENT, 22f, palette.isDark)
        contentDescription = str(R.string.delete)
        setOnClickListener { onClick() }
    }

    private fun confirmDelete(what: String, onYes: () -> Unit) {
        YueDialogs.showConfirm(
            ctx = act,
            title = str(R.string.delete),
            message = act.getString(R.string.ai_delete_item_msg, what.take(80)),
            positiveText = str(R.string.delete),
            negativeText = str(R.string.cancel),
            iconPath = YueIcons.TRASH,
            danger = true,
            palette = palette,
            onPositive = onYes
        )
    }

    /** Friendly title and summary for the skills shipped in the APK; the catalog's own text wins when present. */
    private fun builtinLabel(name: String): Pair<String, String>? {
        val t = act.resources.getIdentifier("ai_skill_${name}_t", "string", act.packageName)
        val d = act.resources.getIdentifier("ai_skill_${name}_d", "string", act.packageName)
        return if (t != 0 && d != 0) act.getString(t) to act.getString(d) else null
    }

    private fun prettyName(name: String): String =
        name.replace('_', ' ').trim().replaceFirstChar { it.uppercaseChar() }

    private fun isVi(): Boolean = act.resources.configuration.locales[0].language == "vi"

    // endregion

    private fun str(res: Int): String = act.getString(res)

    private fun dp(v: Float): Int = YueTheme.dp(act, v)

    private fun section(title: Int) = act.addSectionHeader(str(title))

    private class Rows(private val act: YueSettingsActivity, val card: LinearLayout) {
        fun row(view: View) = act.appendToCard(card, view)
    }

    private fun card(fill: Rows.() -> Unit) {
        val rows = Rows(act, act.startCardGroup())
        rows.fill()
        listCol.addView(rows.card)
    }

    private fun block(fill: LinearLayout.() -> Unit): LinearLayout = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
        fill()
    }

    private fun note(text: String): TextView = YueTheme.text(act, text, 12f, palette.textSecondary).apply {
        setPadding(dp(2f), dp(8f), dp(2f), 0)
    }

    private fun footnote(text: String): TextView = YueTheme.text(act, text, 12f, palette.textSecondary).apply {
        setPadding(dp(12f), dp(2f), dp(12f), dp(8f))
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(act).apply {
        text = label
        gravity = Gravity.CENTER
        setTextColor(if (!primary) palette.accent else if (palette.isDark) palette.bg else Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        minHeight = dp(44f)
        setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
        background = YueTheme.ripple(act, if (primary) palette.accent else palette.accentSoft, 14f, palette.isDark)
        setOnClickListener { onClick() }
    }

    private fun field(hintText: String, minLines: Int = 1): EditText = EditText(act).apply {
        hint = hintText
        setTextColor(palette.textPrimary)
        setHintTextColor(palette.textSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        background = YueTheme.rounded(palette.pillBg, 14f, act)
        setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
        if (minLines <= 1) {
            isSingleLine = true
        } else {
            setMinLines(minLines)
            maxLines = 6
            gravity = Gravity.TOP or Gravity.START
        }
    }

    private fun EditText.onEdited(save: (String) -> Unit) {
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = save(s?.toString().orEmpty())
        })
    }

    private fun tierName(t: AiModelTier): String = str(
        when (t) {
            AiModelTier.AUTO -> R.string.ai_tier_auto
            AiModelTier.FAST -> R.string.ai_tier_fast
            AiModelTier.SMART -> R.string.ai_tier_smart
        }
    )

    private fun tierDesc(t: AiModelTier): String = str(
        when (t) {
            AiModelTier.AUTO -> R.string.ai_tier_auto_desc
            AiModelTier.FAST -> R.string.ai_tier_fast_desc
            AiModelTier.SMART -> R.string.ai_tier_smart_desc
        }
    )

    private fun personaName(p: AiPersona): String = str(
        when (p) {
            AiPersona.A_YUE -> R.string.ai_persona_ayue
            AiPersona.TICH_PHONG_DAO_SI -> R.string.ai_persona_daosi
            AiPersona.SUMMARIZE_TRANSLATE -> R.string.ai_persona_summarize
            AiPersona.CODING -> R.string.ai_persona_coding
            AiPersona.CUSTOM -> R.string.ai_persona_custom
        }
    )

    private fun voiceName(id: String): String = str(
        when (id) {
            "gemini" -> R.string.ai_voice_engine_gemini
            "edge" -> R.string.ai_voice_engine_edge
            else -> R.string.ai_voice_engine_device
        }
    )

    private fun geminiVoiceLabel(name: String): String = str(
        when (name) {
            "Kore" -> R.string.ai_voice_gemini_kore
            "Leda" -> R.string.ai_voice_gemini_leda
            "Zephyr" -> R.string.ai_voice_gemini_zephyr
            "Puck" -> R.string.ai_voice_gemini_puck
            "Charon" -> R.string.ai_voice_gemini_charon
            "Fenrir" -> R.string.ai_voice_gemini_fenrir
            else -> R.string.ai_voice_gemini_aoede
        }
    )

    private fun showCustomVoiceStyleDialog() {
        val input = field(str(R.string.ai_voice_custom_style_hint), minLines = 2).apply {
            setText(YueAiKeyStore.getVoiceCustomStyle(act))
        }
        val wrap = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val pad = YueTheme.dp(act, 18f)
            setPadding(pad, YueTheme.dp(act, 8f), pad, YueTheme.dp(act, 4f))
            addView(input)
        }
        AlertDialog.Builder(act)
            .setTitle(R.string.ai_voice_custom_style_title)
            .setView(wrap)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                YueAiKeyStore.setVoiceCustomStyle(act, input.text?.toString().orEmpty())
                refresh()
            }
            .setNeutralButton(R.string.ai_voice_custom_style_reset) { _, _ ->
                YueAiKeyStore.setVoiceCustomStyle(act, "")
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // endregion
    // region system

    private fun isDefaultAssistant(): Boolean =
        Settings.Secure.getString(act.contentResolver, "voice_interaction_service").orEmpty().contains(act.packageName)

    private fun openAppDetails() {
        runCatching {
            act.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", act.packageName, null)))
        }
    }

    private fun openGoogleTtsHelper(hasGoogle: Boolean) {
        val candidates = if (hasGoogle) {
            listOf(
                Intent("com.android.settings.TTS_SETTINGS"),
                Intent(Settings.ACTION_SETTINGS)
            )
        } else {
            listOf(
                Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.tts")),
                Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.tts"))
            )
        }
        for (intent in candidates) {
            val started = runCatching {
                act.startActivity(intent)
                true
            }.getOrDefault(false)
            if (started) return
        }
    }

    private fun askLocation() {
        when {
            !YueWeatherHelper.hasLocationPermission(act) -> {
                val noRationale = !act.shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_COARSE_LOCATION) &&
                    !act.shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION)
                if (YueWeatherHelper.wasLocationPrompted(act) && noRationale) {
                    YueToast.show(act, act.getString(R.string.ai_location_open_settings_toast))
                    runCatching {
                        act.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", act.packageName, null)
                            )
                        )
                    }
                } else {
                    YueWeatherHelper.markLocationPrompted(act)
                    act.requestPermissions(
                        arrayOf(
                            android.Manifest.permission.ACCESS_COARSE_LOCATION,
                            android.Manifest.permission.ACCESS_FINE_LOCATION
                        ),
                        YueSettingsActivity.REQ_AI_LOCATION_PERM
                    )
                }
            }
            !YueWeatherHelper.isLocationServiceEnabled(act) -> {
                runCatching { act.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            }
            else -> {
                YueToast.show(act, act.getString(R.string.ai_weather_relocating))
                Thread {
                    YueWeatherHelper.refreshIfStale(act.applicationContext, forceRefresh = true)
                }.start()
            }
        }
    }

    private fun openDefaultAssistantSettings(act: Activity) {
        val intents = listOf(
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (i in intents) {
            if (i.resolveActivity(act.packageManager) != null) {
                act.startActivity(i)
                return
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pinAyueHomeShortcut(act: Activity) {
        val launchIntent = Intent(act, YueAiChatActivity::class.java).apply {
            action = Intent.ACTION_ASSIST
            putExtra(YueAiChatActivity.EXTRA_OVERLAY_MODE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val size = 192
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val d = androidx.core.content.ContextCompat.getDrawable(act, R.drawable.ic_ayue_shortcut)
        if (d != null) {
            d.setBounds(0, 0, size, size)
            d.draw(c)
        }
        val label = act.getString(R.string.ai_shortcut_short)
        val longLabel = act.getString(R.string.ai_shortcut_long)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val sm = act.getSystemService(android.content.pm.ShortcutManager::class.java)
            if (sm != null && sm.isRequestPinShortcutSupported) {
                val info = android.content.pm.ShortcutInfo.Builder(act, "yue_ayue_home")
                    .setShortLabel(label)
                    .setLongLabel(longLabel)
                    .setIcon(android.graphics.drawable.Icon.createWithBitmap(bmp))
                    .setIntent(launchIntent)
                    .build()
                sm.requestPinShortcut(info, null)
                YueToast.show(act, act.getString(R.string.ai_pin_shortcut_done), YueToast.Kind.SUCCESS)
                return
            }
            YueToast.show(act, act.getString(R.string.ai_pin_shortcut_unsupported), YueToast.Kind.INFO)
        } else {
            val addIntent = Intent("com.android.launcher.action.INSTALL_SHORTCUT").apply {
                putExtra(Intent.EXTRA_SHORTCUT_INTENT, launchIntent)
                putExtra(Intent.EXTRA_SHORTCUT_NAME, label)
                putExtra(Intent.EXTRA_SHORTCUT_ICON, bmp)
            }
            act.sendBroadcast(addIntent)
            YueToast.show(act, act.getString(R.string.ai_pin_shortcut_done), YueToast.Kind.SUCCESS)
        }
    }

    // endregion
}
