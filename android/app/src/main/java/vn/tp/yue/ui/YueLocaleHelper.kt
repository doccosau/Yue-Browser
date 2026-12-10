package vn.tp.yue.ui

import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import vn.tp.yue.data.YuePrefsClient
import java.util.Locale

/**
 * Lightweight bilingual (Vietnamese `vi` + English `en`) locale wrapper for API 24-36.
 * Works across both main and `:incognito` processes without AppCompat.
 */
object YueLocaleHelper {
    const val LANG_SYSTEM = "system"
    const val LANG_VI = "vi"
    const val LANG_EN = "en"

    fun wrap(base: Context): Context {
        val code = try {
            YuePrefsClient.getString(base, YuePrefsClient.KEY_LANGUAGE, LANG_SYSTEM)
        } catch (_: RuntimeException) {
            LANG_SYSTEM
        }
        if (code == LANG_SYSTEM) return base
        val locale = when (code) {
            LANG_VI -> Locale("vi", "VN")
            LANG_EN -> Locale.ENGLISH
            else -> return base
        }
        val cfg = Configuration(base.resources.configuration)
        cfg.setLocales(LocaleList(locale))
        return base.createConfigurationContext(cfg)
    }

    fun activeLanguageCode(ctx: Context): String {
        val saved = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_LANGUAGE, LANG_SYSTEM)
        if (saved == LANG_VI || saved == LANG_EN) return saved
        val sysLang = ctx.resources.configuration.locales[0]?.language ?: "en"
        return if (sysLang.startsWith("vi")) LANG_VI else LANG_EN
    }
}
