package vn.tp.yue

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.webkit.WebView
import vn.tp.yue.ai.YueReaderService
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.dns.YueDnsVpnService
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.shields.ShieldsManager

/**
 * Global foreground lifecycle coordinator across both `main` and `:incognito` processes.
 * Uses `YueDataProvider` IPC (never background `startService()`) so Android 12-15 never throws
 * BackgroundServiceStartNotAllowedException.
 */
class YueApp : Application(), Application.ActivityLifecycleCallbacks {

    override fun onCreate() {
        super.onCreate()
        YueNative.ensureLoaded()
        val process = currentProcessName()
        if (process.endsWith(YueReaderService.PROCESS_SUFFIX)) {
            // Own cookie jar for the hidden page reader; none of the browser services belong here.
            if (Build.VERSION.SDK_INT >= 28) WebView.setDataDirectorySuffix("yue_reader")
            return
        }
        isIncognitoProcess = process.endsWith(":incognito")
        ShieldsManager.initAsync(this)
        vn.tp.yue.media.SniffRules.init(this, allowNetwork = !isIncognitoProcess)
        if (!isIncognitoProcess) {
            onForegroundEntered = { ctx ->
                YueDnsVpnService.ensureStartedIfForeground(ctx)
                // Downloads that waited for the network go on as soon as Yue is back in front.
                Thread { runCatching { vn.tp.yue.downloads.DownloadNetwork.resumeWaiting(ctx, fromUser = true) } }.start()
            }
            onBackgroundSettled = { ctx -> YueDnsVpnService.stopCleanly(ctx) }
        }
        registerActivityLifecycleCallbacks(this)
        vn.tp.yue.ui.YueToast.install(this)
    }

    private fun currentProcessName(): String =
        if (Build.VERSION.SDK_INT >= 28) {
            getProcessName()
        } else {
            val pid = Process.myPid()
            val am = getSystemService(ACTIVITY_SERVICE) as? ActivityManager
            am?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName ?: ""
        }

    override fun onActivityStarted(activity: Activity) {
        if (isIncognitoProcess) {
            incognitoStartedCount++
            if (incognitoStartedCount == 1) {
                YuePrefsClient.notifyIncognitoForeground(applicationContext, true)
            }
        } else {
            mainStartedCount++
            cancelBgStop()
            if (mainStartedCount == 1) {
                onForegroundEntered?.invoke(applicationContext)
            }
        }
    }

    override fun onActivityStopped(activity: Activity) {
        if (isIncognitoProcess) {
            incognitoStartedCount = (incognitoStartedCount - 1).coerceAtLeast(0)
            if (incognitoStartedCount == 0 && !activity.isChangingConfigurations) {
                YuePrefsClient.notifyIncognitoForeground(applicationContext, false)
            }
        } else {
            mainStartedCount = (mainStartedCount - 1).coerceAtLeast(0)
            if (!isAnyProcessForeground(applicationContext)) {
                scheduleBgStop(applicationContext, if (activity.isChangingConfigurations) 1500L else 750L)
            }
        }
    }

    override fun onActivityCreated(a: Activity, s: Bundle?) {}
    override fun onActivityResumed(a: Activity) {}
    override fun onActivityPaused(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {}

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN || level >= TRIM_MEMORY_BACKGROUND) {
            runCatching { vn.tp.yue.data.YueFavicons.clearAll(applicationContext) }
        }
        if (level >= TRIM_MEMORY_BACKGROUND && !isIncognitoProcess) {
            runCatching { vn.tp.yue.ui.YueThemeEngine.invalidateCache() }
        }
    }

    companion object {
        @Volatile
        var isIncognitoProcess: Boolean = false
            private set

        @Volatile
        private var mainStartedCount = 0

        @Volatile
        private var incognitoStartedCount = 0

        @Volatile
        private var remoteIncognitoForeground = false

        @Volatile
        var onForegroundEntered: ((Context) -> Unit)? = null

        @Volatile
        var onBackgroundSettled: ((Context) -> Unit)? = null

        private val mainHandler = Handler(Looper.getMainLooper())
        @Volatile
        private var pendingStopRunnable: Runnable? = null

        fun isAnyProcessForeground(ctx: Context? = null): Boolean {
            if (mainStartedCount > 0) return true
            if (remoteIncognitoForeground && ctx != null && !isIncognitoProcess && !isRemoteIncognitoAlive(ctx)) {
                remoteIncognitoForeground = false
            }
            return remoteIncognitoForeground
        }

        private fun isRemoteIncognitoAlive(ctx: Context): Boolean {
            return try {
                val am = ctx.getSystemService(ACTIVITY_SERVICE) as? ActivityManager ?: return false
                val targetName = "${ctx.packageName}:incognito"
                am.runningAppProcesses?.any { it.processName == targetName } == true
            } catch (_: RuntimeException) {
                true
            }
        }

        fun onIncognitoForegroundChanged(ctx: Context?, foreground: Boolean) {
            val appCtx = ctx?.applicationContext ?: return
            mainHandler.post {
                remoteIncognitoForeground = foreground
                if (foreground) {
                    cancelBgStop()
                    onForegroundEntered?.invoke(appCtx)
                } else if (!isAnyProcessForeground(appCtx)) {
                    scheduleBgStop(appCtx, 750L)
                }
            }
        }

        private fun cancelBgStop() {
            pendingStopRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingStopRunnable = null
        }

        private fun scheduleBgStop(appCtx: Context, delayMs: Long) {
            cancelBgStop()
            val r = Runnable {
                pendingStopRunnable = null
                if (!isAnyProcessForeground(appCtx)) {
                    onBackgroundSettled?.invoke(appCtx)
                }
            }
            pendingStopRunnable = r
            mainHandler.postDelayed(r, delayMs)
        }
    }
}
