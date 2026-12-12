package vn.tp.yue.userscripts

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Browser-level Android TextToSpeech bridge for userscripts (`GM_tts` / `GM.tts`).
 * Uses the OS built-in TTS engine (zero APK bloat, offline-ready when voice data exists).
 */
object YueTtsController {

    private data class PendingSpeak(
        val tabId: Int,
        val webViewRef: WeakReference<WebView>,
        val text: String,
        val rate: Float,
        val pitch: Float,
        val lang: String,
        val voiceName: String,
        val utteranceId: String
    )

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ready: Boolean = false

    @Volatile
    private var initFailed: Boolean = false

    @Volatile
    private var pending: PendingSpeak? = null

    @Volatile
    private var triedGoogleFallback: Boolean = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val utteranceTargets = ConcurrentHashMap<String, WeakReference<WebView>>()
    private var activeTabId: Int = -1
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null

    private fun ensureInit(ctx: Context, enginePkg: String? = null) {
        if ((tts != null && enginePkg == null) || initFailed) return
        val appCtx = ctx.applicationContext
        audioManager = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val listener = TextToSpeech.OnInitListener { status ->
            Log.w("YueTts", "TextToSpeech init status=$status engine=$enginePkg")
            if (status == TextToSpeech.SUCCESS) {
                ready = true
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        val uid = utteranceId ?: return
                        dispatchEvent(uid, "start", "")
                    }

                    override fun onDone(utteranceId: String?) {
                        val uid = utteranceId ?: return
                        dispatchEvent(uid, "done", "")
                        utteranceTargets.remove(uid)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        val uid = utteranceId ?: return
                        dispatchEvent(uid, "error", "TTS playback failed")
                        utteranceTargets.remove(uid)
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        val uid = utteranceId ?: return
                        dispatchEvent(uid, "error", "TTS error $errorCode")
                        utteranceTargets.remove(uid)
                    }
                })
                pending?.let { p ->
                    pending = null
                    executeSpeak(appCtx, p)
                }
            } else if (!triedGoogleFallback && enginePkg == null) {
                triedGoogleFallback = true
                runCatching { tts?.shutdown() }
                tts = null
                ensureInit(appCtx, "com.google.android.tts")
            } else {
                initFailed = true
                android.widget.Toast.makeText(appCtx, "Android TTS chưa sẵn sàng (status=$status)", android.widget.Toast.LENGTH_SHORT).show()
                pending?.let { p ->
                    pending = null
                    dispatchDirect(p.webViewRef.get(), p.utteranceId, "error", "Android TTS unavailable")
                }
            }
        }
        currentEnginePkg = enginePkg
        initDefaultEngine = if (enginePkg == null) systemDefaultEngine(appCtx) else initDefaultEngine
        tts = if (enginePkg != null) TextToSpeech(appCtx, listener, enginePkg) else TextToSpeech(appCtx, listener)
    }

    fun speak(
        ctx: Context,
        tabId: Int,
        wv: WebView?,
        text: String,
        rate: Float,
        pitch: Float,
        lang: String,
        voiceName: String,
        utteranceId: String
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            dispatchDirect(wv, utteranceId, "done", "")
            return
        }
        val req = PendingSpeak(
            tabId = tabId,
            webViewRef = WeakReference(wv),
            text = clean,
            rate = rate.coerceIn(0.4f, 3.0f),
            pitch = pitch.coerceIn(0.5f, 2.0f),
            lang = lang.trim(),
            voiceName = voiceName.trim(),
            utteranceId = utteranceId
        )
        mainHandler.post {
            rebindIfDefaultEngineChanged(ctx.applicationContext)
            if (!ready) {
                pending = req
                ensureInit(ctx)
            } else {
                executeSpeak(ctx.applicationContext, req)
            }
        }
    }

    private var currentEnginePkg: String? = null

    /** System default engine at the time the current instance was created (null-engine mode). */
    @Volatile
    private var initDefaultEngine: String? = null

    private fun systemDefaultEngine(ctx: Context): String? =
        runCatching { Settings.Secure.getString(ctx.contentResolver, "tts_default_synth") }.getOrNull()

    /**
     * When the user picks another default TTS engine in Android settings while Yue is running,
     * drop the cached instance so the next utterance binds to the newly selected engine.
     */
    private fun rebindIfDefaultEngineChanged(ctx: Context) {
        if (tts == null) return
        val now = systemDefaultEngine(ctx)
        if (now.isNullOrEmpty() || now == initDefaultEngine) return
        Log.w("YueTts", "default engine changed $initDefaultEngine -> $now, rebinding")
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
        initFailed = false
        triedGoogleFallback = false
        currentEnginePkg = null
    }

    private fun executeSpeak(ctx: Context, req: PendingSpeak) {
        val engine = tts ?: return
        val targetLocale = resolveLocale(req.lang)
        val avail = runCatching { engine.isLanguageAvailable(targetLocale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        Log.w("YueTts", "executeSpeak lang=${req.lang} locale=$targetLocale avail=$avail engine=$currentEnginePkg text=${req.text.take(30)}")

        if (avail < TextToSpeech.LANG_AVAILABLE && !triedGoogleFallback && currentEnginePkg != "com.google.android.tts") {
            triedGoogleFallback = true
            ready = false
            pending = req
            runCatching { engine.stop() }
            runCatching { engine.shutdown() }
            tts = null
            ensureInit(ctx, "com.google.android.tts")
            return
        }

        activeTabId = req.tabId
        utteranceTargets[req.utteranceId] = req.webViewRef
        requestAudioFocus()

        if (avail >= TextToSpeech.LANG_AVAILABLE) {
            engine.language = targetLocale
        } else if (req.lang.startsWith("vi", ignoreCase = true)) {
            dispatchDirect(req.webViewRef.get(), req.utteranceId, "missing_voice", targetLocale.toLanguageTag())
        }

        if (req.voiceName.isNotEmpty()) {
            val matchedVoice = runCatching { engine.voices?.firstOrNull { it.name == req.voiceName } }.getOrNull()
            if (matchedVoice != null) {
                runCatching { engine.voice = matchedVoice }
            }
        }

        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        engine.setSpeechRate(req.rate)
        engine.setPitch(req.pitch)

        val params = Bundle()
        val res = engine.speak(req.text, TextToSpeech.QUEUE_FLUSH, params, req.utteranceId)
        Log.w("YueTts", "speak res=$res len=${req.text.length} lang=${req.lang}")
    }

    fun stop(tabId: Int = -1) {
        mainHandler.post {
            if (tabId > 0 && activeTabId != tabId) return@post
            pending = null
            activeTabId = -1
            utteranceTargets.clear()
            runCatching { tts?.stop() }
            abandonAudioFocus()
        }
    }

    fun openInstallVoiceData(ctx: Context) {
        runCatching {
            val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        }
    }

    /** Opens Android's "Text-to-speech output" screen so the user can switch the default engine. */
    fun openEngineSettings(ctx: Context) {
        val opened = runCatching {
            ctx.startActivity(Intent("com.android.settings.TTS_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        if (!opened) openInstallVoiceData(ctx)
    }

    fun fetchEngineInfoAsync(ctx: Context, wv: WebView?, reqId: String) {
        if (wv == null || reqId.isEmpty()) return
        val appCtx = ctx.applicationContext
        mainHandler.post {
            rebindIfDefaultEngineChanged(appCtx)
            ensureInit(appCtx)
            mainHandler.postDelayed({
                val info = JSONObject()
                val engines = JSONArray()
                runCatching { tts?.engines }.getOrNull().orEmpty().forEach { e ->
                    engines.put(JSONObject().put("name", e.name).put("label", e.label ?: e.name))
                }
                val def = systemDefaultEngine(appCtx) ?: runCatching { tts?.defaultEngine }.getOrNull().orEmpty()
                val active = currentEnginePkg ?: def
                info.put("defaultEngine", def)
                info.put("activeEngine", active)
                var label = active
                for (i in 0 until engines.length()) {
                    val e = engines.getJSONObject(i)
                    if (e.optString("name") == active) label = e.optString("label", active)
                }
                info.put("activeLabel", label)
                info.put("engines", engines)
                val qId = JSONObject.quote(reqId)
                wv.post {
                    wv.evaluateJavascript(
                        "if(window.__yueGmRuntime && window.__yueGmRuntime.onTtsEngines)window.__yueGmRuntime.onTtsEngines($qId,$info);",
                        null
                    )
                }
            }, if (ready) 0L else 450L)
        }
    }

    fun fetchVoicesAsync(ctx: Context, wv: WebView?, reqId: String) {
        if (wv == null || reqId.isEmpty()) return
        val appCtx = ctx.applicationContext
        mainHandler.post {
            rebindIfDefaultEngineChanged(appCtx)
            if (!ready) {
                ensureInit(appCtx)
                mainHandler.postDelayed({
                    dispatchVoices(wv, reqId, getVoicesJson(appCtx))
                }, 450L)
            } else {
                dispatchVoices(wv, reqId, getVoicesJson(appCtx))
            }
        }
    }

    private fun dispatchVoices(wv: WebView, reqId: String, voicesJson: String) {
        val qId = JSONObject.quote(reqId)
        wv.post {
            wv.evaluateJavascript(
                "if(window.__yueGmRuntime && window.__yueGmRuntime.onTtsVoices)window.__yueGmRuntime.onTtsVoices($qId,$voicesJson);",
                null
            )
        }
    }

    fun getVoicesJson(ctx: Context): String {
        ensureInit(ctx)
        val arr = JSONArray()
        val voices = runCatching { tts?.voices }.getOrNull().orEmpty()
        for (v in voices.sortedBy { it.locale?.toLanguageTag().orEmpty() }) {
            arr.put(JSONObject().apply {
                put("name", v.name)
                put("lang", v.locale?.toLanguageTag().orEmpty())
                put("network", v.isNetworkConnectionRequired)
            })
        }
        return arr.toString()
    }

    private fun resolveLocale(lang: String): Locale {
        if (lang.isBlank()) return Locale("vi", "VN")
        val parts = lang.replace('_', '-').split('-')
        return if (parts.size >= 2) Locale(parts[0], parts[1]) else Locale(parts[0])
    }

    private fun requestAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        stop()
                    }
                }
                .build().also { focusRequest = it }
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    }

    private fun dispatchEvent(utteranceId: String, state: String, error: String) {
        val wv = utteranceTargets[utteranceId]?.get() ?: return
        dispatchDirect(wv, utteranceId, state, error)
    }

    private fun dispatchDirect(wv: WebView?, utteranceId: String, state: String, error: String) {
        if (wv == null) return
        val qId = JSONObject.quote(utteranceId)
        val qState = JSONObject.quote(state)
        val qErr = JSONObject.quote(error)
        wv.post {
            wv.evaluateJavascript(
                "if(window.__yueGmRuntime && window.__yueGmRuntime.onTtsEvent)window.__yueGmRuntime.onTtsEvent($qId,$qState,$qErr);",
                null
            )
        }
    }
}
