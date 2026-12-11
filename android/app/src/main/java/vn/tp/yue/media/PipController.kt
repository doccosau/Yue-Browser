package vn.tp.yue.media

import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import vn.tp.yue.ui.YueIcons

/**
 * Fullscreen-only Picture-in-Picture helper:
 * - Strictly enforces Android's [100/239, 239/100] aspect ratio bounds
 * - Uses DISTINCT broadcast action namespaces for Browser vs Cinema (fixing Velo1's dual-playback collision!)
 * - Cached bitmap icons via YueIcons.renderBitmap
 */
object PipController {

    const val ACTION_BROWSER_REW = "vn.tp.yue.pip.BROWSER_REW"
    const val ACTION_BROWSER_TOGGLE = "vn.tp.yue.pip.BROWSER_TOGGLE"
    const val ACTION_BROWSER_FWD = "vn.tp.yue.pip.BROWSER_FWD"
    const val ACTION_BROWSER_BG_AUDIO = "vn.tp.yue.pip.BROWSER_BG_AUDIO"

    const val ACTION_CINEMA_REW = "vn.tp.yue.pip.CINEMA_REW"
    const val ACTION_CINEMA_TOGGLE = "vn.tp.yue.pip.CINEMA_TOGGLE"
    const val ACTION_CINEMA_FWD = "vn.tp.yue.pip.CINEMA_FWD"

    fun clampRatio(width: Int, height: Int): Rational {
        if (width <= 0 || height <= 0) return Rational(16, 9)
        val r = width.toDouble() / height.toDouble()
        return when {
            r < 100.0 / 239.0 -> Rational(100, 239)
            r > 239.0 / 100.0 -> Rational(239, 100)
            else -> Rational(width, height)
        }
    }

    fun buildParams(
        activity: Activity,
        videoW: Int,
        videoH: Int,
        playing: Boolean,
        autoEnter: Boolean,
        forCinema: Boolean
    ): PictureInPictureParams? {
        if (Build.VERSION.SDK_INT < 26) return null
        val rewAct = if (forCinema) ACTION_CINEMA_REW else ACTION_BROWSER_REW
        val togAct = if (forCinema) ACTION_CINEMA_TOGGLE else ACTION_BROWSER_TOGGLE
        val fwdAct = if (forCinema) ACTION_CINEMA_FWD else ACTION_BROWSER_FWD

        fun mkAction(actionStr: String, reqCode: Int, iconPath: String, title: String): RemoteAction {
            val intent = Intent(actionStr).setPackage(activity.packageName)
            val pi = PendingIntent.getBroadcast(
                activity,
                reqCode,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val ic = Icon.createWithBitmap(YueIcons.renderBitmap(activity, iconPath, Color.WHITE, 24f))
            return RemoteAction(ic, title, title, pi)
        }

        val baseCode = if (forCinema) 710 else 700
        val maxActions = try { activity.maxNumPictureInPictureActions } catch (_: RuntimeException) { 3 }
        val pauseTitle = activity.getString(vn.tp.yue.R.string.media_action_pause)
        val playTitle = activity.getString(vn.tp.yue.R.string.media_action_play)
        val bgTitle = activity.getString(vn.tp.yue.R.string.pip_bg_audio)
        val actions = if (!forCinema) {
            if (maxActions >= 4) {
                listOf(
                    mkAction(rewAct, baseCode + 1, YueIcons.REWIND_10, "-10s"),
                    mkAction(togAct, baseCode + 2, if (playing) YueIcons.PAUSE else YueIcons.PLAY, if (playing) pauseTitle else playTitle),
                    mkAction(fwdAct, baseCode + 3, YueIcons.FORWARD_10, "+10s"),
                    mkAction(ACTION_BROWSER_BG_AUDIO, baseCode + 4, YueIcons.HEADPHONES, bgTitle)
                )
            } else {
                // On 3-action phones: [-10s] [Play/Pause] [Headphones -> Background Audio] (YouTube Premium style!)
                listOf(
                    mkAction(rewAct, baseCode + 1, YueIcons.REWIND_10, "-10s"),
                    mkAction(togAct, baseCode + 2, if (playing) YueIcons.PAUSE else YueIcons.PLAY, if (playing) pauseTitle else playTitle),
                    mkAction(ACTION_BROWSER_BG_AUDIO, baseCode + 4, YueIcons.HEADPHONES, bgTitle)
                )
            }
        } else {
            listOf(
                mkAction(rewAct, baseCode + 1, YueIcons.REWIND_10, "-10s"),
                mkAction(togAct, baseCode + 2, if (playing) YueIcons.PAUSE else YueIcons.PLAY, if (playing) pauseTitle else playTitle),
                mkAction(fwdAct, baseCode + 3, YueIcons.FORWARD_10, "+10s")
            )
        }

        val builder = PictureInPictureParams.Builder()
            .setAspectRatio(clampRatio(videoW, videoH))
            .setActions(actions)

        if (Build.VERSION.SDK_INT >= 31) {
            builder.setAutoEnterEnabled(autoEnter)
            // CRITICAL: Only enable seamless resize for pure SurfaceView (YueCinemaActivity).
            // For WebView, seamlessResize=true forces Blink full layout+raster on every frame of PiP animation (severe stutter!).
            builder.setSeamlessResizeEnabled(forCinema)
        }
        return builder.build()
    }
}
