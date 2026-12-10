package vn.tp.yue.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.EditText
import vn.tp.yue.R
import java.util.Locale

/**
 * Clean translucent voice search helper:
 * - Passes String `toLanguageTag()` (fixing Velo1's Locale object type bug!)
 * - Guards against double launch on config change (`savedInstanceState == null`)
 */
class YueVoiceSearchActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.voice_search_prompt))
        }
        try {
            startActivityForResult(intent, REQ_VOICE)
        } catch (_: ActivityNotFoundException) {
            showFallbackTextDialog()
        } catch (_: SecurityException) {
            showFallbackTextDialog()
        }
    }

    private fun showFallbackTextDialog() {
        YueDialogs.showTextInput(
            ctx = this,
            title = getString(R.string.voice_search),
            hint = getString(R.string.omnibox_hint),
            initialValue = "",
            positiveText = getString(R.string.open),
            negativeText = getString(R.string.cancel),
            iconPath = YueIcons.MIC
        ) { raw ->
            val text = raw.trim()
            if (text.isNotEmpty()) {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_VOICE_TEXT, text))
            }
            finish()
        }?.setOnCancelListener { finish() }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VOICE && resultCode == RESULT_OK) {
            val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim() ?: ""
            if (text.isNotEmpty()) {
                setResult(RESULT_OK, Intent().putExtra(EXTRA_VOICE_TEXT, text))
            }
        }
        finish()
    }

    companion object {
        const val EXTRA_VOICE_TEXT = "voice_text"
        private const val REQ_VOICE = 4301
    }
}
