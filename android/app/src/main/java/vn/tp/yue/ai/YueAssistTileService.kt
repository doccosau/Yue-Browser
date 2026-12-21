package vn.tp.yue.ai

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import vn.tp.yue.ui.YueAiChatActivity

/**
 * Bank-safe 1-tap Quick Settings Tile to summon A Yue floating overlay from any app
 * (requires zero Accessibility or SYSTEM_ALERT_WINDOW permissions).
 */
class YueAssistTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val mode = YueAiKeyStore.getAssistLaunchMode(this)
        val intent = YueAiChatActivity.createBrowserIntent(
            ctx = this,
            autoAttachScreen = mode == YueAiKeyStore.ASSIST_MODE_VOICE_SCREEN,
            autoVoice = true,
            overlayMode = true
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(
                this,
                0,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
