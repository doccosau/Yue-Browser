package vn.tp.yue.core

import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import java.io.File

/**
 * Process-isolated Incognito Activity (`android:process=":incognito"`):
 * - Enforces FLAG_SECURE (blocks screenshots & OS recents thumbnails)
 * - Isolates WebView profile via `setDataDirectorySuffix("yue_incognito")` on API 28+
 * - Destroys all WebViews FIRST (in super.onDestroy), THEN wipes cookies, WebStorage,
 *   WebViewDatabase, and deletes the on-disk `app_webview_yue_incognito` directory (including HSTS!).
 */
class YueIncognitoActivity : YueBrowserActivity() {

    override val isIncognito: Boolean = true

    override fun onCreate(savedInstanceState: Bundle?) {
        if (Build.VERSION.SDK_INT >= 28 && !suffixSet) {
            try {
                WebView.setDataDirectorySuffix("yue_incognito")
                suffixSet = true
            } catch (_: IllegalStateException) {
                suffixSet = true
            }
        }
        // Purge leftover artifacts from any prior OS-killed session BEFORE creating a WebView on a fresh start
        if (!preSessionCleaned) {
            preSessionCleaned = true
            if (savedInstanceState == null) {
                scrubIncognitoProcessArtifacts(deleteProfileDir = Build.VERSION.SDK_INT >= 28)
            }
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        super.onCreate(savedInstanceState)
    }

    override fun finish() {
        super.finishAndRemoveTask()
    }

    override fun onDestroy() {
        val finishingNow = isFinishing
        // Destroy all live WebViews FIRST so nothing writes back to disk during cleanup
        super.onDestroy()
        if (finishingNow) {
            scrubIncognitoProcessArtifacts(deleteProfileDir = Build.VERSION.SDK_INT >= 28)
        }
    }

    private fun scrubIncognitoProcessArtifacts(deleteProfileDir: Boolean) {
        try {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies { cm.flush() }
            WebStorage.getInstance().deleteAllData()
            WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
            @Suppress("DEPRECATION")
            WebViewDatabase.getInstance(this).clearFormData()
        } catch (_: RuntimeException) {
        }
        if (deleteProfileDir) {
            // Scrub `app_webview_yue_incognito` directory (removes TransportSecurity/HSTS & HTTP cache)
            val dataDir = applicationInfo?.dataDir ?: return
            val profileDir = File(dataDir, "app_webview_yue_incognito")
            if (profileDir.exists()) {
                profileDir.deleteRecursively()
            }
        } else {
            runCatching {
                File(cacheDir, "WebView").deleteRecursively()
                File(cacheDir, "org.chromium.android_webview").deleteRecursively()
            }
        }
    }

    companion object {
        @Volatile
        private var suffixSet = false
        @Volatile
        private var preSessionCleaned = false
    }
}
