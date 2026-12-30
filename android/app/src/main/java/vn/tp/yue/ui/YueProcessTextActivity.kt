package vn.tp.yue.ui

import android.content.Context
import android.content.Intent
import android.os.Bundle
import vn.tp.yue.R
import vn.tp.yue.ai.YueAiQuickSkills

/**
 * Standard Android `ACTION_PROCESS_TEXT` trampoline (zero extra permissions, zero Accessibility):
 * selecting text in any app (Zalo, Telegram, Gmail, Chrome, PDF, Notes...) surfaces "A Yue"
 * with 1-tap Explain, Translate, Fix Grammar, Tone Rewrite, Reply Ideas, Summary, and Flashcards.
 */
class YueProcessTextActivity : android.app.Activity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rawText = if (intent?.action == Intent.ACTION_PROCESS_TEXT) {
            intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty().trim()
        } else ""
        if (rawText.isEmpty()) {
            finish()
            return
        }
        val palette = YueTheme.resolve(this, false)
        val isVi = YueLocaleHelper.activeLanguageCode(this).equals("vi", ignoreCase = true)
        val clipped = rawText.take(4000)

        fun launch(prompt: String) {
            startActivity(
                YueAiChatActivity.createBrowserIntent(
                    ctx = this,
                    pageTitle = getString(R.string.ai_process_text_label),
                    initialQuery = prompt,
                    autoVoice = false,
                    overlayMode = true
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            )
            finish()
        }

        val items = listOf(
            YueDialogs.MenuItem(getString(R.string.ai_skill_explain), YueIcons.INFO) {
                launch(YueAiQuickSkills.rewritePrompt("explain", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_translate_vi), YueIcons.TRANSLATE) {
                launch(YueAiQuickSkills.rewritePrompt("translate_vi", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_translate_en), YueIcons.TRANSLATE) {
                launch(YueAiQuickSkills.rewritePrompt("translate_en", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_grammar), YueIcons.CHECK_CIRCLE) {
                launch(YueAiQuickSkills.rewritePrompt("grammar", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_polite), YueIcons.HEART) {
                launch(YueAiQuickSkills.rewritePrompt("polite", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_friendly), YueIcons.HEART) {
                launch(YueAiQuickSkills.rewritePrompt("friendly", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_professional), YueIcons.BANK) {
                launch(YueAiQuickSkills.rewritePrompt("professional", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_concise), YueIcons.TEXT_SIZE) {
                launch(YueAiQuickSkills.rewritePrompt("concise", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_reply), YueIcons.SEND) {
                launch(YueAiQuickSkills.rewritePrompt("reply", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_summary), YueIcons.BOOK_OPEN) {
                launch(YueAiQuickSkills.rewritePrompt("summary", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_flashcard), YueIcons.STAR) {
                launch(YueAiQuickSkills.rewritePrompt("flashcard", clipped, isVi))
            },
            YueDialogs.MenuItem(getString(R.string.ai_skill_ask_more), YueIcons.AI_SPARK) {
                launch(clipped)
            }
        )

        val dlg = YueDialogs.showActionMenu(
            ctx = this,
            title = clipped.take(44),
            iconPath = YueIcons.AI_SPARK,
            palette = palette,
            items = items
        )
        if (dlg == null) {
            finish()
            return
        }
        dlg.setOnDismissListener {
            if (!isFinishing) finish()
        }
    }
}
