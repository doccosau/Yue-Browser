package vn.tp.yue.ai

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import vn.tp.yue.nativecore.YueNative

/**
 * Stores user-supplied AI configuration and API keys strictly in app-private storage,
 * sealed natively with Rust ring::aead. Zero API keys are bundled or provided by Yue.
 */
object YueAiKeyStore {
    private const val PREF_NAME = "yue_ai_prefs"

    private const val K_PROVIDER = "ai_provider"
    private const val K_TIER = "ai_tier"
    private const val K_PERSONA = "ai_persona"
    private const val K_USER_CALL_NAME = "user_call_name"
    private const val K_CUSTOM_PROMPT = "ai_custom_prompt"
    private const val K_CUSTOM_URL = "ai_custom_base_url"
    private const val K_CUSTOM_MODEL = "ai_custom_model"
    private const val K_SEARCH_GROUNDING = "ai_search_grounding"
    private const val K_AUTO_VOICE_REPLY = "ai_auto_voice_reply"
    private const val K_ALWAYS_SPEAK_TEXT = "ai_always_speak_text"
    private const val K_CONTINUOUS_VOICE = "ai_continuous_voice_v2"
    private const val K_ASSIST_LAUNCH_MODE = "ai_assist_launch_mode"
    const val ASSIST_MODE_VOICE = "voice"
    const val ASSIST_MODE_VOICE_SCREEN = "voice_screen"
    const val ASSIST_MODE_TRANSLATE = "translate"
    private const val K_SCREEN_TR_LANG = "ai_screen_translate_lang"
    private const val K_VOICE_ENGINE = "ai_voice_engine"
    private const val K_VOICE_STYLE = "ai_voice_style"
    private const val K_VOICE_EDGE_ID = "ai_voice_edge_id"
    private const val K_VOICE_GEMINI_NAME = "ai_voice_gemini_name"
    private const val K_VOICE_DEVICE_NAME = "ai_voice_device_name"
    private const val K_VOICE_RATE_OFFSET = "ai_voice_rate_offset"
    private const val K_VOICE_PITCH_OFFSET = "ai_voice_pitch_offset"
    private const val K_VOICE_CUSTOM_STYLE = "ai_voice_custom_style"
    private const val K_STT_MODE = "ai_stt_mode"
    private const val K_FLOATING_OVERLAY = "ai_floating_overlay"
    private const val K_BROWSER_FAB = "ai_browser_fab"
    private const val K_BROWSER_FAB_RIGHT = "ai_browser_fab_right"
    private const val K_BROWSER_FAB_Y_RATIO = "ai_browser_fab_y_ratio"
    private const val K_CROSS_FAILOVER = "ai_cross_failover"
    private const val K_MANIFEST_JSON = "ai_manifest_json_v4"
    private const val K_MANIFEST_TS = "ai_manifest_ts_v4"
    private const val K_MANIFEST_VCODE = "ai_manifest_vcode"
    private const val K_MANIFEST_UPDATE_MS = "ai_manifest_update_ms"

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun keyStorageKey(provider: AiProvider): String = "ai_keys_${provider.id}"

    private fun installSalt(ctx: Context): String {
        val aid = runCatching {
            Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull() ?: "yue"
        return "${ctx.packageName}:$aid"
    }

    fun getProvider(ctx: Context): AiProvider =
        AiProvider.fromId(prefs(ctx).getString(K_PROVIDER, AiProvider.GEMINI.id))

    fun setProvider(ctx: Context, provider: AiProvider) {
        moveLegacyModel(ctx)
        prefs(ctx).edit().putString(K_PROVIDER, provider.id).apply()
    }

    fun getRawKeys(ctx: Context, provider: AiProvider = getProvider(ctx)): String {
        val stored = prefs(ctx).getString(keyStorageKey(provider), "") ?: ""
        if (stored.isBlank()) return ""
        return if (stored.startsWith("v1:") && YueNative.ensureLoaded()) {
            YueNative.nativeAiUnsealSecret(stored, installSalt(ctx))
        } else {
            stored
        }
    }

    fun setRawKeys(ctx: Context, provider: AiProvider, rawKeys: String) {
        val clean = rawKeys.trim()
        val toStore = if (clean.isNotEmpty() && YueNative.ensureLoaded()) {
            YueNative.nativeAiSealSecret(clean, installSalt(ctx)).ifBlank { clean }
        } else {
            clean
        }
        prefs(ctx).edit().putString(keyStorageKey(provider), toStore).apply()
        for (k in splitKeys(clean)) YueAiQuota.ledger(ctx).clearBadKey(provider, k)
    }

    fun getKeyPool(ctx: Context, provider: AiProvider = getProvider(ctx)): List<String> =
        splitKeys(getRawKeys(ctx, provider))

    private fun splitKeys(raw: String): List<String> =
        raw.split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }.distinct()

    fun hasAnyKey(ctx: Context, provider: AiProvider = getProvider(ctx)): Boolean =
        getKeyPool(ctx, provider).isNotEmpty()

    /** Services to try for a request, in order. Paid services join only when the user made them primary. */
    fun getConfiguredPoolProviders(ctx: Context): List<AiProvider> =
        YueAiRouter.poolOrder(getProvider(ctx), isCrossProviderFailover(ctx)) {
            isReady(ctx, it)
        }

    fun getTier(ctx: Context): AiModelTier =
        AiModelTier.fromId(prefs(ctx).getString(K_TIER, AiModelTier.AUTO.id))

    fun setTier(ctx: Context, tier: AiModelTier) {
        prefs(ctx).edit().putString(K_TIER, tier.id).apply()
    }

    fun getPersona(ctx: Context): AiPersona =
        AiPersona.fromId(prefs(ctx).getString(K_PERSONA, AiPersona.A_YUE.id))

    fun setPersona(ctx: Context, persona: AiPersona) {
        prefs(ctx).edit().putString(K_PERSONA, persona.id).apply()
    }

    fun getUserCallName(ctx: Context): String =
        prefs(ctx).getString(K_USER_CALL_NAME, "")?.trim().orEmpty()

    fun setUserCallName(ctx: Context, name: String) {
        prefs(ctx).edit().putString(K_USER_CALL_NAME, name.trim().take(32)).apply()
    }

    fun getCustomPrompt(ctx: Context): String =
        prefs(ctx).getString(K_CUSTOM_PROMPT, "") ?: ""

    fun setCustomPrompt(ctx: Context, prompt: String) {
        prefs(ctx).edit().putString(K_CUSTOM_PROMPT, prompt.trim()).apply()
    }

    fun getCustomBaseUrl(ctx: Context): String =
        prefs(ctx).getString(K_CUSTOM_URL, "") ?: ""

    fun setCustomBaseUrl(ctx: Context, url: String) {
        prefs(ctx).edit().putString(K_CUSTOM_URL, url.trim().trimEnd('/')).apply()
    }

    /** Model the user typed for this service; each service keeps its own, so switching never mixes them. */
    fun getCustomModel(ctx: Context, provider: AiProvider): String {
        moveLegacyModel(ctx)
        return prefs(ctx).getString("${K_CUSTOM_MODEL}_${provider.id}", "") ?: ""
    }

    fun setCustomModel(ctx: Context, provider: AiProvider, model: String) {
        moveLegacyModel(ctx)
        prefs(ctx).edit().putString("${K_CUSTOM_MODEL}_${provider.id}", model.trim()).apply()
    }

    /** Older versions kept one model for whichever service was selected. */
    private fun moveLegacyModel(ctx: Context) {
        val p = prefs(ctx)
        val old = p.getString(K_CUSTOM_MODEL, null) ?: return
        val edit = p.edit().remove(K_CUSTOM_MODEL)
        if (old.isNotBlank()) edit.putString("${K_CUSTOM_MODEL}_${getProvider(ctx).id}", old.trim())
        edit.apply()
    }

    fun addKeys(ctx: Context, provider: AiProvider, raw: String) {
        val all = (getKeyPool(ctx, provider) + splitKeys(raw)).distinct()
        setRawKeys(ctx, provider, all.joinToString("\n"))
        // The first working service becomes the preferred one.
        if (!isReady(ctx, getProvider(ctx))) setProvider(ctx, provider)
    }

    fun removeKey(ctx: Context, provider: AiProvider, key: String) {
        setRawKeys(ctx, provider, getKeyPool(ctx, provider).filter { it != key }.joinToString("\n"))
    }

    fun isReady(ctx: Context, provider: AiProvider): Boolean =
        if (provider == AiProvider.CUSTOM) getCustomBaseUrl(ctx).isNotBlank() else hasAnyKey(ctx, provider)

    fun isSearchGroundingEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_SEARCH_GROUNDING, false)

    fun setSearchGroundingEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(K_SEARCH_GROUNDING, enabled).apply()
    }

    fun isAutoVoiceReply(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_AUTO_VOICE_REPLY, true)

    fun setAutoVoiceReply(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(K_AUTO_VOICE_REPLY, enabled).apply()
    }

    /** Speaks even typed / chip prompts aloud when true; voice inputs always speak automatically. */
    fun isAlwaysSpeakTextReplies(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_ALWAYS_SPEAK_TEXT, false)

    fun setAlwaysSpeakTextReplies(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(K_ALWAYS_SPEAK_TEXT, enabled).apply()
    }

    fun isContinuousVoice(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_CONTINUOUS_VOICE, true)

    fun setContinuousVoice(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(K_CONTINUOUS_VOICE, enabled).apply()
    }

    fun normalizeAssistLaunchMode(raw: String?): String = when (raw) {
        ASSIST_MODE_VOICE_SCREEN, ASSIST_MODE_TRANSLATE -> raw
        else -> ASSIST_MODE_VOICE
    }

    fun getAssistLaunchMode(ctx: Context): String =
        normalizeAssistLaunchMode(prefs(ctx).getString(K_ASSIST_LAUNCH_MODE, ASSIST_MODE_VOICE))

    fun setAssistLaunchMode(ctx: Context, mode: String) {
        prefs(ctx).edit().putString(K_ASSIST_LAUNCH_MODE, normalizeAssistLaunchMode(mode)).apply()
    }

    fun getScreenTranslateLang(ctx: Context): String =
        prefs(ctx).getString(K_SCREEN_TR_LANG, "").orEmpty()

    fun setScreenTranslateLang(ctx: Context, langCode: String) {
        prefs(ctx).edit().putString(K_SCREEN_TR_LANG, langCode.trim()).apply()
    }

    fun getVoiceEngine(ctx: Context): String {
        val raw = prefs(ctx).getString(K_VOICE_ENGINE, "device") ?: "device"
        return if (raw == "edge" || raw == "gemini") raw else "device"
    }

    fun setVoiceEngine(ctx: Context, engine: String) {
        val clean = when (engine) {
            "edge", "gemini" -> engine
            else -> "device"
        }
        prefs(ctx).edit().putString(K_VOICE_ENGINE, clean).apply()
    }

    fun getVoiceStyle(ctx: Context): String {
        val raw = prefs(ctx).getString(K_VOICE_STYLE, "tich_phong") ?: "tich_phong"
        return if (raw in ALLOWED_VOICE_STYLES) raw else "tich_phong"
    }

    fun setVoiceStyle(ctx: Context, styleId: String) {
        val clean = if (styleId in ALLOWED_VOICE_STYLES) styleId else "tich_phong"
        prefs(ctx).edit().putString(K_VOICE_STYLE, clean).apply()
    }

    fun getEdgeVoiceId(ctx: Context): String =
        prefs(ctx).getString(K_VOICE_EDGE_ID, "vi-VN-HoaiMyNeural")?.takeIf { it.isNotBlank() } ?: "vi-VN-HoaiMyNeural"

    fun setEdgeVoiceId(ctx: Context, voiceId: String) {
        val clean = voiceId.trim().ifBlank { "vi-VN-HoaiMyNeural" }
        prefs(ctx).edit().putString(K_VOICE_EDGE_ID, clean).apply()
    }

    fun getGeminiVoiceName(ctx: Context): String =
        prefs(ctx).getString(K_VOICE_GEMINI_NAME, "Aoede")?.takeIf { it.isNotBlank() } ?: "Aoede"

    fun setGeminiVoiceName(ctx: Context, voiceName: String) {
        val clean = voiceName.trim().ifBlank { "Aoede" }
        prefs(ctx).edit().putString(K_VOICE_GEMINI_NAME, clean).apply()
    }

    fun getDeviceVoiceName(ctx: Context): String =
        prefs(ctx).getString(K_VOICE_DEVICE_NAME, "")?.trim().orEmpty()

    fun setDeviceVoiceName(ctx: Context, voiceName: String) {
        prefs(ctx).edit().putString(K_VOICE_DEVICE_NAME, voiceName.trim()).apply()
    }

    fun getVoiceRateOffset(ctx: Context): Float =
        prefs(ctx).getFloat(K_VOICE_RATE_OFFSET, 1.0f).coerceIn(0.75f, 1.40f)

    fun setVoiceRateOffset(ctx: Context, offset: Float) {
        prefs(ctx).edit().putFloat(K_VOICE_RATE_OFFSET, offset.coerceIn(0.75f, 1.40f)).apply()
    }

    fun getVoicePitchOffset(ctx: Context): Float =
        prefs(ctx).getFloat(K_VOICE_PITCH_OFFSET, 1.0f).coerceIn(0.80f, 1.25f)

    fun setVoicePitchOffset(ctx: Context, offset: Float) {
        prefs(ctx).edit().putFloat(K_VOICE_PITCH_OFFSET, offset.coerceIn(0.80f, 1.25f)).apply()
    }

    fun getVoiceCustomStyle(ctx: Context): String =
        prefs(ctx).getString(K_VOICE_CUSTOM_STYLE, "")?.trim().orEmpty()

    fun setVoiceCustomStyle(ctx: Context, stylePrompt: String) {
        prefs(ctx).edit().putString(K_VOICE_CUSTOM_STYLE, stylePrompt.trim().take(2000)).apply()
    }

    private val ALLOWED_VOICE_STYLES = setOf("tich_phong", "tvb_south", "natural", "cheerful", "storyteller", "brisk")

    const val STT_MODE_DEVICE = "device"
    const val STT_MODE_AI = "ai"

    fun getSttMode(ctx: Context): String =
        prefs(ctx).getString(K_STT_MODE, STT_MODE_DEVICE) ?: STT_MODE_DEVICE

    fun setSttMode(ctx: Context, mode: String) {
        prefs(ctx).edit().putString(K_STT_MODE, if (mode == STT_MODE_AI) STT_MODE_AI else STT_MODE_DEVICE).apply()
    }

    fun isFloatingOverlayMode(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_FLOATING_OVERLAY, true)

    fun setFloatingOverlayMode(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(K_FLOATING_OVERLAY, enabled).apply()
    }

    fun isBrowserFloatingButtonEnabled(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_BROWSER_FAB, true)

    fun setBrowserFloatingButtonEnabled(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(K_BROWSER_FAB, enabled).apply()
    }

    fun isBrowserFabRightSide(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_BROWSER_FAB_RIGHT, true)

    fun getBrowserFabYRatio(ctx: Context): Float =
        prefs(ctx).getFloat(K_BROWSER_FAB_Y_RATIO, 0.78f).coerceIn(0.12f, 0.90f)

    fun saveBrowserFabPosition(ctx: Context, rightSide: Boolean, yRatio: Float) {
        prefs(ctx).edit()
            .putBoolean(K_BROWSER_FAB_RIGHT, rightSide)
            .putFloat(K_BROWSER_FAB_Y_RATIO, yRatio.coerceIn(0.12f, 0.90f))
            .apply()
    }

    fun isCrossProviderFailover(ctx: Context): Boolean =
        prefs(ctx).getBoolean(K_CROSS_FAILOVER, true)

    fun setCrossProviderFailover(ctx: Context, enabled: Boolean) {
        prefs(ctx).edit().putBoolean(K_CROSS_FAILOVER, enabled).apply()
    }

    fun getCachedManifest(ctx: Context): String {
        val savedVcode = prefs(ctx).getLong(K_MANIFEST_VCODE, -1L)
        val savedUpdateMs = prefs(ctx).getLong(K_MANIFEST_UPDATE_MS, -1L)
        if (savedVcode != currentAppVersionCode(ctx) || savedUpdateMs != currentAppUpdateTime(ctx)) return ""
        return prefs(ctx).getString(K_MANIFEST_JSON, "") ?: ""
    }

    fun getManifestTimestamp(ctx: Context): Long {
        val savedVcode = prefs(ctx).getLong(K_MANIFEST_VCODE, -1L)
        val savedUpdateMs = prefs(ctx).getLong(K_MANIFEST_UPDATE_MS, -1L)
        if (savedVcode != currentAppVersionCode(ctx) || savedUpdateMs != currentAppUpdateTime(ctx)) return 0L
        return prefs(ctx).getLong(K_MANIFEST_TS, 0L)
    }

    fun saveManifest(ctx: Context, json: String) {
        prefs(ctx).edit()
            .putString(K_MANIFEST_JSON, json)
            .putLong(K_MANIFEST_TS, System.currentTimeMillis())
            .putLong(K_MANIFEST_VCODE, currentAppVersionCode(ctx))
            .putLong(K_MANIFEST_UPDATE_MS, currentAppUpdateTime(ctx))
            .apply()
    }

    private fun currentAppUpdateTime(ctx: Context): Long = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    @Suppress("DEPRECATION")
    private fun currentAppVersionCode(ctx: Context): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }.getOrDefault(1L)
}
