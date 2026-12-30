package vn.tp.yue.ai

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import vn.tp.yue.ui.YueAiChatActivity
import java.io.File
import java.io.FileOutputStream

/**
 * Handles system Assist triggers, reads on-screen text/URLs (AssistContent/AssistStructure)
 * and system Assist screenshots (onHandleScreenshot) when screen-context permissions are granted
 * in Android Digital Assistant settings, then launches A Yue's floating overlay.
 */
class YueVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession = YueAssistSession(this)

    private class YueAssistSession(private val ctx: Context) : VoiceInteractionSession(ctx) {
        private val main = Handler(Looper.getMainLooper())
        private var lastAssistUrl: String = ""
        private var lastAssistTitle: String = ""
        private var lastAssistExcerpt: String = ""
        private var lastScreenshotPath: String = ""
        private var assistReceived: Boolean = false
        private var screenshotReceived: Boolean = false
        private var pendingLaunch: Runnable? = null

        override fun onHandleAssist(state: AssistState) {
            super.onHandleAssist(state)
            val content: AssistContent? = state.assistContent
            val structure: AssistStructure? = state.assistStructure
            val pkg = structure?.activityComponent?.packageName.orEmpty()
            val winTitle = if ((structure?.windowNodeCount ?: 0) > 0) {
                structure?.getWindowNodeAt(0)?.title?.toString().orEmpty()
            } else ""
            lastAssistUrl = content?.webUri?.toString().orEmpty()
            lastAssistTitle = listOf(winTitle, pkg).filter { it.isNotBlank() }.joinToString(" | ")
            lastAssistExcerpt = extractStructureText(structure, 4500)
            assistReceived = true
            maybeFlushLaunchEarly()
        }

        override fun onHandleScreenshot(screenshot: Bitmap?) {
            super.onHandleScreenshot(screenshot)
            if (screenshot != null && !screenshot.isRecycled) {
                lastScreenshotPath = saveCompressedScreenshot(ctx, screenshot)
            }
            screenshotReceived = true
            maybeFlushLaunchEarly()
        }

        override fun onShow(args: Bundle?, showFlags: Int) {
            super.onShow(args, showFlags)
            lastAssistUrl = ""
            lastAssistTitle = ""
            lastAssistExcerpt = ""
            lastScreenshotPath = ""
            assistReceived = false
            screenshotReceived = false

            val launchTask = Runnable {
                pendingLaunch = null
                val mode = YueAiKeyStore.getAssistLaunchMode(ctx)
                if (mode == YueAiKeyStore.ASSIST_MODE_TRANSLATE && lastScreenshotPath.isNotBlank()) {
                    ctx.startActivity(
                        Intent(ctx, vn.tp.yue.ui.YueScreenTranslateActivity::class.java).apply {
                            putExtra("yue_translate_screenshot_path", lastScreenshotPath)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                    )
                    hide()
                    return@Runnable
                }
                val launch = YueAiChatActivity.createBrowserIntent(
                    ctx = ctx,
                    pageUrl = lastAssistUrl,
                    pageTitle = lastAssistTitle,
                    pageExcerpt = lastAssistExcerpt,
                    screenshotPath = lastScreenshotPath,
                    autoAttachScreen = mode != YueAiKeyStore.ASSIST_MODE_VOICE,
                    autoVoice = true,
                    overlayMode = true
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                ctx.startActivity(launch)
                hide()
            }
            pendingLaunch = launchTask
            main.postDelayed(launchTask, 1500L)
        }

        private fun maybeFlushLaunchEarly() {
            if (assistReceived && screenshotReceived) {
                pendingLaunch?.let {
                    main.removeCallbacks(it)
                    pendingLaunch = null
                    it.run()
                }
            }
        }

        private fun saveCompressedScreenshot(ctx: Context, bmp: Bitmap): String =
            YueScreenCaptureHelper.saveBitmapToCacheFile(
                ctx,
                bmp,
                YueScreenCaptureHelper.uniqueCaptureName("ayue_assist"),
                maxDim = 1600,
                quality = 86
            )

        private fun extractStructureText(structure: AssistStructure?, maxChars: Int): String {
            if (structure == null || structure.windowNodeCount <= 0) return ""
            val sb = StringBuilder()
            for (w in 0 until structure.windowNodeCount) {
                val root = structure.getWindowNodeAt(w)?.rootViewNode ?: continue
                collectNodeText(root, sb, maxChars)
                if (sb.length >= maxChars) break
            }
            return sb.toString().trim()
        }

        private fun collectNodeText(node: AssistStructure.ViewNode, sb: StringBuilder, maxChars: Int) {
            if (sb.length >= maxChars) return
            val txt = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val chosen = if (txt.length >= 2) txt else if (desc.length >= 2) desc else ""
            if (chosen.isNotEmpty()) {
                sb.append(chosen).append('\n')
            }
            for (i in 0 until node.childCount) {
                val child = node.getChildAt(i) ?: continue
                collectNodeText(child, sb, maxChars)
                if (sb.length >= maxChars) break
            }
        }
    }
}
