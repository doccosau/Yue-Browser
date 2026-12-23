package vn.tp.yue.ui

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.ai.AgentActionCard
import vn.tp.yue.ai.YueReminders
import vn.tp.yue.core.YueBrowserActivity
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive Tier-1 Native Widget & Action Card renderer for A Yue chat turns.
 * Styled with MagicOS 11 frosted glass x Tich Phong Co Phong aesthetics.
 */
object YueAiActionCardView {

    private const val COLOR_GOLD = 0xFFD49B38.toInt()
    private const val COLOR_EMERALD = 0xFF2E9E5B.toInt()
    private const val COLOR_AMBER = 0xFFD98A2B.toInt()
    private const val COLOR_AZURE = 0xFF3B8BEB.toInt()
    private const val COLOR_TERRACOTTA = 0xFFC86D51.toInt()
    private const val COLOR_PLUM = 0xFF8E63D9.toInt()

    fun build(
        ctx: Context,
        card: AgentActionCard,
        palette: YueTheme.Palette,
        onQuickAction: ((String) -> Unit)? = null
    ): LinearLayout {
        val meta = card.metaJson.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() }
        val root = when {
            card.kind == "weather" && meta != null -> buildWeather(ctx, card, meta, palette, onQuickAction)
            card.kind == "lunar" && meta != null -> buildLunar(ctx, card, meta, palette, onQuickAction)
            card.kind == "tuvi" && meta != null -> buildTuVi(ctx, card, meta, palette, onQuickAction)
            card.kind == "clock" || card.kind == "calc" -> buildCompactMetric(ctx, card, palette)
            else -> buildStandard(ctx, card, meta, palette, onQuickAction)
        }
        attachClick(ctx, root, card)
        return root
    }

    private fun buildWeather(
        ctx: Context,
        card: AgentActionCard,
        meta: JSONObject,
        palette: YueTheme.Palette,
        onQuickAction: ((String) -> Unit)?
    ): LinearLayout {
        val wmo = meta.optInt("wmo", 0)
        val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val night = hr < 6 || hr >= 18
        val t = meta.optInt("temp_c", 0)
        val feels = meta.optInt("feels_c", t)
        val hum = meta.optInt("humidity", 0)
        val lo = meta.optInt("min_c", t)
        val hi = meta.optInt("max_c", t)
        val rain = meta.optInt("rain_pct", 0)
        val cond = meta.optString("condition").ifBlank { card.subtitle }
        val src = meta.optString("source")

        val box = box(ctx, true, YueIllustrations.weatherCardBackground(ctx, wmo, night, palette, 18f), 14f, 12f).apply {
            minimumWidth = minCardW(ctx)
        }
        val top = box(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
        val iv = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(YueIllustrations.weatherIcon(ctx, wmo, night, palette, 48f))
            layoutParams = lp(ctx, 48f, 48f, 0f, 0f, 11f)
        }
        top.addView(iv)
        val col = box(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, -2f, 1f) }
        col.addView(tv(ctx, card.title, 15.5f, palette.textPrimary, true, 1))
        col.addView(tv(ctx, if (src.isNotBlank()) "$cond \u2022 $src" else cond, 12f, palette.textSecondary, false, 1))
        top.addView(col)
        val tempCol = box(ctx, true, null, 0f, 0f).apply { gravity = Gravity.END }
        tempCol.addView(tv(ctx, "${t}\u00B0", 28f, palette.accent, true, 1))
        if (hi > lo || (hi == lo && hi != 0)) {
            tempCol.addView(tv(ctx, "$lo-$hi\u00B0C", 10.5f, palette.textSecondary, false, 1))
        }
        top.addView(tempCol)
        box.addView(top)

        // 3 distinct frosted stat tiles
        val statRow = box(ctx, false, null, 0f, 0f).apply {
            layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, 10f)
        }
        val statItems = listOf(
            "C\u1EA3m gi\u00E1c" to "${feels}\u00B0",
            "\u0110\u1ED9 \u1EA9m" to "$hum%",
            "M\u01B0a" to "$rain%"
        )
        for ((idx, pair) in statItems.withIndex()) {
            val tile = box(ctx, true, frostedSubTile(ctx, palette, 10f), 8f, 6f).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = lp(ctx, 0f, -2f, 1f, if (idx == 0) 0f else 6f)
            }
            tile.addView(tv(ctx, pair.first, 10.5f, palette.textSecondary, false, 1))
            tile.addView(tv(ctx, pair.second, 13.5f, palette.textPrimary, true, 1))
            statRow.addView(tile)
        }
        box.addView(statRow)

        val daily = meta.optJSONArray("daily")
        if (daily != null && daily.length() > 0) {
            box.addView(divider(ctx, palette, 10f, 8f))
            val count = min(4, daily.length())
            var gMin = Int.MAX_VALUE
            var gMax = Int.MIN_VALUE
            for (i in 0 until count) {
                val d = daily.optJSONObject(i) ?: continue
                gMin = min(gMin, d.optInt("min_c", 0))
                gMax = max(gMax, d.optInt("max_c", 0))
            }
            if (gMin == Int.MAX_VALUE) { gMin = lo; gMax = hi }
            val span = (gMax - gMin).coerceAtLeast(1).toFloat()

            val strip = box(ctx, false, null, 0f, 0f)
            for (i in 0 until count) {
                val d = daily.optJSONObject(i) ?: continue
                val raw = d.optString("date")
                val sd = if (raw.length >= 10) "${raw.substring(8, 10)}/${raw.substring(5, 7)}" else raw
                val dLo = d.optInt("min_c")
                val dHi = d.optInt("max_c")
                val dWmo = d.optInt("wmo", wmo)
                val dr = d.optInt("rain_pct", 0)

                val dc = box(ctx, true, null, 2f, 0f).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = lp(ctx, 0f, -2f, 1f)
                }
                dc.addView(tv(ctx, sd, 10.5f, palette.textSecondary, false, 1))
                dc.addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(YueIllustrations.weatherIcon(ctx, dWmo, false, palette, 22f))
                    layoutParams = lp(ctx, 22f, 22f, 0f, 0f, 0f, 3f)
                })
                dc.addView(tv(ctx, "$dLo-$dHi\u00B0", 11.5f, palette.textPrimary, true, 1).apply {
                    setPadding(0, dp(ctx, 2f), 0, dp(ctx, 3f))
                })

                // Visual temperature range bar
                val startRatio = ((dLo - gMin) / span).coerceIn(0f, 0.85f)
                val widthRatio = ((dHi - dLo) / span).coerceIn(0.15f, 1f - startRatio)
                val endRatio = (1f - startRatio - widthRatio).coerceAtLeast(0f)
                val barTrack = box(ctx, false, YueTheme.rounded(palette.bg, 3f, ctx), 0f, 0f).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(ctx, 44f), dp(ctx, 4f))
                }
                if (startRatio > 0.01f) {
                    barTrack.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, -1, startRatio) })
                }
                barTrack.addView(View(ctx).apply {
                    background = YueTheme.rounded(COLOR_AMBER, 3f, ctx)
                    layoutParams = LinearLayout.LayoutParams(0, -1, widthRatio)
                })
                if (endRatio > 0.01f) {
                    barTrack.addView(View(ctx).apply { layoutParams = LinearLayout.LayoutParams(0, -1, endRatio) })
                }
                dc.addView(barTrack)

                if (dr > 0) {
                    dc.addView(tv(ctx, "$dr%", 10f, COLOR_AZURE, true, 1).apply {
                        setPadding(0, dp(ctx, 2f), 0, 0)
                    })
                }
                strip.addView(dc)
            }
            box.addView(strip)
        }
        if (onQuickAction != null) {
            box.addView(actionRow(ctx, palette, listOf(
                "D\u1EF1 b\u00E1o 7 ng\u00E0y" to { onQuickAction("D\u1EF1 b\u00E1o th\u1EDDi ti\u1EBFt 7 ng\u00E0y t\u1EDBi") },
                "C\u1EADp nh\u1EADt" to { onQuickAction("__REFRESH_WEATHER__") }
            )))
        }
        return box
    }

    private fun buildLunar(
        ctx: Context,
        card: AgentActionCard,
        meta: JSONObject,
        palette: YueTheme.Palette,
        onQuickAction: ((String) -> Unit)?
    ): LinearLayout {
        val goodDays = meta.optJSONArray("good_days")
        if (meta.optString("mode") == "find_good_days" && goodDays != null && goodDays.length() > 0) {
            return buildGoodDaysCard(ctx, card, meta, goodDays, palette, onQuickAction)
        }

        val lunarDay = meta.optInt("lunar_day", 0)
        val lunarMonth = meta.optInt("lunar_month", 0)
        val isLeap = meta.optBoolean("lunar_leap_month", false)
        val term = meta.optString("solar_term")
        val dayCC = meta.optString("day_can_chi")
        val napAm = meta.optString("nap_am")
        val napElem = meta.optString("nap_am_element")
        val truc = meta.optString("truc")
        val isHd = meta.optBoolean("hoang_dao", false)
        val hdStar = meta.optString("hoang_dao_star")
        val hours = meta.optJSONArray("auspicious_hours")

        val box = box(ctx, true, YueIllustrations.tintedCardBackground(ctx, palette.accent, palette, 18f), 14f, 12f).apply {
            minimumWidth = minCardW(ctx)
        }

        // Eastern tear-off calendar header
        val head = box(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
        val calTile = box(
            ctx,
            true,
            YueTheme.rounded(palette.bg, 12f, ctx, YueTheme.withAlpha(palette.accent, 95), 1.1f),
            6f,
            6f
        ).apply {
            gravity = Gravity.CENTER
            layoutParams = lp(ctx, 56f, 58f, 0f, 0f, 11f)
        }
        val dayLabel = if (lunarDay > 0) lunarDay.toString() else Regex("\\d+").find(card.title)?.value ?: "?"
        val monthLabel = if (lunarMonth > 0) "Th.$lunarMonth${if (isLeap) "N" else ""}" else "\u00C2m l\u1ECBch"
        calTile.addView(tv(ctx, dayLabel, 22f, palette.accent, true, 1).apply { gravity = Gravity.CENTER })
        calTile.addView(tv(ctx, monthLabel, 10.5f, palette.textSecondary, true, 1).apply { gravity = Gravity.CENTER })
        head.addView(calTile)

        val col = box(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, -2f, 1f) }
        col.addView(tv(ctx, meta.optString("lunar").ifBlank { card.title }, 15f, palette.textPrimary, true, 2))
        val subLine = buildString {
            append(card.subtitle)
            if (dayCC.isNotBlank()) append(" \u2022 Ng\u00E0y $dayCC")
        }
        col.addView(tv(ctx, subLine, 12f, palette.textSecondary, false, 2))

        // Pill strip: Hoang Dao / Truc / Tiet Khi
        val badges = box(ctx, false, null, 0f, 0f).apply {
            layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, 5f)
        }
        if (hdStar.isNotBlank()) {
            val hdText = if (isHd) "Ho\u00E0ng \u0111\u1EA1o" else "H\u1EAFc \u0111\u1EA1o"
            val hdColor = if (isHd) COLOR_EMERALD else palette.textSecondary
            badges.addView(softPill(ctx, hdText, hdColor, palette, 0f))
        }
        if (truc.isNotBlank()) {
            badges.addView(softPill(ctx, "Tr\u1EF1c $truc", palette.accent, palette, if (badges.childCount > 0) 5f else 0f))
        }
        if (term.isNotBlank()) {
            badges.addView(softPill(ctx, "Ti\u1EBFt $term", COLOR_GOLD, palette, if (badges.childCount > 0) 5f else 0f))
        }
        if (badges.childCount > 0) col.addView(badges)
        head.addView(col)
        box.addView(head)

        if (napAm.isNotBlank()) {
            val napText = if (napElem.isNotBlank()) "N\u1EA1p \u00E2m: $napAm ($napElem)" else "N\u1EA1p \u00E2m: $napAm"
            box.addView(tv(ctx, napText, 11.5f, palette.textSecondary, false, 1).apply { setPadding(0, dp(ctx, 7f), 0, 0) })
        }

        if (hours != null && hours.length() > 0) {
            val hs = (0 until min(4, hours.length())).mapNotNull { hours.optString(it).takeIf { s -> s.isNotBlank() } }
            if (hs.isNotEmpty()) {
                box.addView(divider(ctx, palette, 8f, 7f))
                box.addView(tv(ctx, "Gi\u1EDD Ho\u00E0ng \u0111\u1EA1o", 11f, palette.accent, true, 1).apply {
                    setPadding(0, 0, 0, dp(ctx, 5f))
                })
                // 2-column chip grid
                var idx = 0
                while (idx < hs.size) {
                    val row = box(ctx, false, null, 0f, 0f).apply {
                        layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, if (idx == 0) 0f else 5f)
                    }
                    for (c in 0..1) {
                        val hStr = hs.getOrNull(idx++)
                        if (hStr != null) {
                            val chip = tv(ctx, hStr, 11f, palette.textPrimary, true, 1).apply {
                                gravity = Gravity.CENTER
                                background = frostedSubTile(ctx, palette, 8f)
                                setPadding(dp(ctx, 8f), dp(ctx, 5f), dp(ctx, 8f), dp(ctx, 5f))
                                layoutParams = lp(ctx, 0f, -2f, 1f, if (c == 0) 0f else 6f)
                            }
                            row.addView(chip)
                        } else {
                            row.addView(View(ctx).apply { layoutParams = lp(ctx, 0f, 1f, 1f, 6f) })
                        }
                    }
                    box.addView(row)
                }
            }
        }
        if (onQuickAction != null) {
            box.addView(actionRow(ctx, palette, listOf(
                "Ng\u00E0y mai" to { onQuickAction("\u00C2m l\u1ECBch ng\u00E0y mai") },
                "Ng\u00E0y t\u1ED1t tu\u1EA7n n\u00E0y" to { onQuickAction("Xem ng\u00E0y t\u1ED1t v\u00E0 gi\u1EDD ho\u00E0ng \u0111\u1EA1o tu\u1EA7n n\u00E0y") }
            )))
        }
        return box
    }

    private fun buildGoodDaysCard(
        ctx: Context,
        card: AgentActionCard,
        meta: JSONObject,
        goodDays: JSONArray,
        palette: YueTheme.Palette,
        onQuickAction: ((String) -> Unit)?
    ): LinearLayout {
        val purpose = meta.optString("purpose").trim()
        val box = box(ctx, true, YueIllustrations.tintedCardBackground(ctx, COLOR_EMERALD, palette, 18f), 14f, 12f).apply {
            minimumWidth = minCardW(ctx)
        }
        val head = box(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(iconBadge(ctx, YueIcons.YUE_MOON, palette, 30f, COLOR_EMERALD))
        val col = box(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, -2f, 1f) }
        val hdrTitle = if (purpose.isNotBlank()) "Ch\u1ECDn ng\u00E0y t\u1ED1t: $purpose" else card.title.ifBlank { "Top ng\u00E0y l\u00E0nh \u0111\u1EC1 xu\u1EA5t" }
        col.addView(tv(ctx, hdrTitle, 15f, palette.textPrimary, true, 1))
        col.addView(tv(ctx, "Top ${min(4, goodDays.length())} ng\u00E0y \u0111\u1EB9p theo Can Chi, Tr\u1EF1c & Ho\u00E0ng \u0111\u1EA1o", 11.5f, palette.textSecondary, false, 1))
        head.addView(col)
        box.addView(head)

        val n = min(4, goodDays.length())
        for (i in 0 until n) {
            val d = goodDays.optJSONObject(i) ?: continue
            val isHd = d.optBoolean("hoang_dao", false)
            val score = d.optInt("score", 0)
            val solar = d.optString("solar")
            val row = box(ctx, false, frostedSubTile(ctx, palette, 11f), 10f, 8f).apply {
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, if (i == 0) 9f else 6f)
            }
            val left = box(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, -2f, 1f) }
            left.addView(tv(ctx, "${d.optString("weekday")}, $solar", 13f, palette.textPrimary, true, 1))
            val sub = buildString {
                append(d.optString("lunar"))
                val truc = d.optString("truc")
                val star = d.optString("hoang_dao_star")
                if (truc.isNotBlank()) append(" \u2022 Tr\u1EF1c $truc")
                if (star.isNotBlank()) append(" \u2022 $star")
            }
            left.addView(tv(ctx, sub, 11f, palette.textSecondary, false, 2))
            row.addView(left)

            val rightCol = box(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
            val statusStr = if (isHd) "Ho\u00E0ng \u0111\u1EA1o ($score)" else "\u0110i\u1EC3m $score"
            rightCol.addView(softPill(ctx, statusStr, if (isHd) COLOR_EMERALD else COLOR_GOLD, palette, 6f))
            if (onQuickAction != null && solar.isNotBlank()) {
                val remLabel = purpose.ifBlank { "c\u00F4ng vi\u1EC7c" }
                val remChip = tv(ctx, "Nh\u1EAFc", 10.5f, palette.accent, true, 1).apply {
                    background = YueTheme.ripple(ctx, palette.accentSoft, 7f, palette.isDark)
                    setPadding(dp(ctx, 8f), dp(ctx, 4f), dp(ctx, 8f), dp(ctx, 4f))
                    layoutParams = lp(ctx, -2f, -2f, 0f, 5f)
                    setOnClickListener {
                        onQuickAction("Nh\u1EAFc t\u00F4i ng\u00E0y $solar l\u00FAc 8 gi\u1EDD s\u00E1ng chu\u1EA9n b\u1ECB $remLabel")
                    }
                }
                rightCol.addView(remChip)
            }
            row.addView(rightCol)
            box.addView(row)
        }
        return box
    }

    private fun buildTuVi(
        ctx: Context,
        card: AgentActionCard,
        meta: JSONObject,
        palette: YueTheme.Palette,
        onQuickAction: ((String) -> Unit)?
    ): LinearLayout {
        val cuc = meta.optString("cuc")
        val banMenh = meta.optString("ban_menh").ifBlank { card.title }
        val menhElem = meta.optString("menh_element")
        val tt = meta.optJSONObject("tu_tru")
        val han = meta.optJSONObject("han_nam")
        val palaces = meta.optJSONArray("palaces")

        val box = box(ctx, true, YueIllustrations.tintedCardBackground(ctx, COLOR_GOLD, palette, 18f), 14f, 12f).apply {
            minimumWidth = minCardW(ctx)
        }
        val head = box(ctx, false, null, 0f, 0f).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(iconBadge(ctx, YueIcons.YUE_STAR, palette, 32f, COLOR_GOLD))
        val col = box(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, -2f, 1f) }
        col.addView(tv(ctx, banMenh, 15.5f, palette.textPrimary, true, 1))
        val birthLine = buildString {
            val sb = meta.optString("solar_birth")
            val lb = meta.optString("lunar_birth")
            if (sb.isNotBlank() && lb.isNotBlank()) append("Sinh: $sb \u2022 $lb")
            else append(card.subtitle)
        }
        col.addView(tv(ctx, birthLine, 11.5f, palette.textSecondary, false, 2))
        head.addView(col)
        if (menhElem.isNotBlank()) head.addView(softPill(ctx, menhElem, COLOR_GOLD, palette, 4f))
        if (cuc.isNotBlank()) head.addView(softPill(ctx, cuc, palette.accent, palette, 4f))
        box.addView(head)

        // 4-column Tu Tru grid
        if (tt != null) {
            val grid = box(ctx, false, null, 0f, 0f).apply {
                layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, 10f)
            }
            val cols = listOf(
                "N\u0103m" to tt.optString("year"),
                "Th\u00E1ng" to tt.optString("month"),
                "Ng\u00E0y" to tt.optString("day"),
                "Gi\u1EDD" to tt.optString("hour")
            )
            for ((idx, pair) in cols.withIndex()) {
                val cell = box(ctx, true, frostedSubTile(ctx, palette, 9f), 5f, 6f).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    layoutParams = lp(ctx, 0f, -2f, 1f, if (idx == 0) 0f else 5f)
                }
                cell.addView(tv(ctx, pair.first, 10f, palette.textSecondary, false, 1))
                cell.addView(tv(ctx, pair.second, 11.5f, palette.textPrimary, true, 1))
                grid.addView(cell)
            }
            box.addView(grid)
        }

        // Cung Menh & Cung Than highlight box
        val menhChi = meta.optString("menh_chi")
        val thanCung = meta.optString("than_cung")
        val thanChi = meta.optString("than_chi")
        val starsArr = meta.optJSONArray("menh_stars")
        val starsText = if (starsArr != null && starsArr.length() > 0) {
            (0 until starsArr.length()).joinToString(", ") { starsArr.optString(it) }
        } else "V\u00F4 ch\u00EDnh di\u1EC7u"
        if (menhChi.isNotBlank() || thanCung.isNotBlank()) {
            val palaceBox = box(ctx, true, frostedSubTile(ctx, palette, 10f), 10f, 8f).apply {
                layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, 8f)
            }
            if (menhChi.isNotBlank()) {
                palaceBox.addView(tv(ctx, "Cung M\u1EC7nh ($menhChi): $starsText", 12.5f, palette.textPrimary, true, 2))
            }
            if (thanCung.isNotBlank()) {
                palaceBox.addView(tv(ctx, "Th\u00E2n c\u01B0 $thanCung ($thanChi)", 11.5f, palette.textSecondary, false, 1))
            }
            box.addView(palaceBox)
        }

        // 4 status pills for Han nam
        if (han != null) {
            val viewYear = han.optInt("view_year")
            box.addView(tv(ctx, "V\u1EADn h\u1EA1n n\u0103m $viewYear", 11f, palette.textSecondary, true, 1).apply {
                setPadding(0, dp(ctx, 8f), 0, dp(ctx, 5f))
            })
            val thaiTue = han.optString("thai_tue")
            val tamTai = if (han.optBoolean("tam_tai")) "Tam Tai" else "Kh\u00F4ng Tam Tai"
            val kimLau = if (han.optBoolean("kim_lau")) "Kim L\u00E2u" else "Kh\u00F4ng Kim L\u00E2u"
            val hoangOc = han.optString("hoang_oc")
            val pills = listOf(
                thaiTue to (thaiTue.contains("B\u00ECnh", true) || thaiTue.isBlank()),
                tamTai to !han.optBoolean("tam_tai"),
                kimLau to !han.optBoolean("kim_lau"),
                hoangOc to (hoangOc.contains("Nh\u1EA5t", true) || hoangOc.contains("Nh\u00EC", true) || hoangOc.contains("T\u1EE9", true))
            )
            var idx = 0
            while (idx < pills.size) {
                val r = box(ctx, false, null, 0f, 0f).apply {
                    layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, if (idx == 0) 0f else 5f)
                }
                for (c in 0..1) {
                    val (label, safe) = pills[idx++]
                    val colPill = if (safe) COLOR_EMERALD else COLOR_AMBER
                    r.addView(softPill(ctx, label, colPill, palette, if (c == 0) 0f else 5f).apply {
                        gravity = Gravity.CENTER
                        layoutParams = lp(ctx, 0f, -2f, 1f, if (c == 0) 0f else 5f)
                    })
                }
                box.addView(r)
            }
        }

        val actions = ArrayList<Pair<String, () -> Unit>>()
        if (palaces != null && palaces.length() > 0) {
            actions.add("Xem \u0111\u1EE7 12 Cung" to { showPalacesDialog(ctx, banMenh, palaces, palette) })
        }
        if (onQuickAction != null) {
            actions.add("C\u00F4ng vi\u1EC7c & T\u00E0i l\u1ED9c" to {
                onQuickAction("Lu\u1EADn chi ti\u1EBFt cung Quan L\u1ED9c v\u00E0 T\u00E0i B\u1EA1ch trong l\u00E1 s\u1ED1 tr\u00EAn")
            })
            actions.add("V\u1EADn h\u1EA1n n\u0103m nay" to {
                onQuickAction("Ph\u00E2n t\u00EDch v\u1EADn h\u1EA1n n\u0103m nay v\u00E0 l\u1EDDi khuy\u00EAn nh\u1EB9 nh\u00E0ng")
            })
        }
        if (actions.isNotEmpty()) {
            box.addView(actionRow(ctx, palette, actions))
        }
        return box
    }

    private fun showPalacesDialog(ctx: Context, title: String, palaces: JSONArray, palette: YueTheme.Palette) {
        runCatching {
            val scroll = ScrollView(ctx)
            val list = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(ctx, 18f), dp(ctx, 10f), dp(ctx, 18f), dp(ctx, 10f))
            }
            for (i in 0 until palaces.length()) {
                val p = palaces.optJSONObject(i) ?: continue
                val cung = p.optString("cung")
                val chi = p.optString("chi")
                val isThan = p.optBoolean("is_than", false)
                val stars = p.optJSONArray("stars")
                val starNames = if (stars != null && stars.length() > 0) {
                    (0 until stars.length()).joinToString(", ") { stars.optString(it) }
                } else "V\u00F4 ch\u00EDnh di\u1EC7u"
                val card = box(ctx, true, frostedSubTile(ctx, palette, 10f), 11f, 8f).apply {
                    layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, if (i == 0) 0f else 6f)
                }
                val hdr = if (isThan) "Cung $cung ($chi) \u2022 Th\u00E2n" else "Cung $cung ($chi)"
                card.addView(tv(ctx, hdr, 13f, if (i == 0 || isThan) palette.accent else palette.textPrimary, true, 1))
                card.addView(tv(ctx, starNames, 12f, palette.textSecondary, false, 2))
                list.addView(card)
            }
            scroll.addView(list)
            AlertDialog.Builder(ctx)
                .setTitle("12 Cung \u2022 $title")
                .setView(scroll)
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun buildCompactMetric(ctx: Context, card: AgentActionCard, palette: YueTheme.Palette): LinearLayout {
        val isCalc = card.kind == "calc"
        val bg = YueIllustrations.tintedCardBackground(ctx, palette.accent, palette, 16f, ripple = true)
        val row = box(ctx, false, bg, 14f, 11f).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumWidth = minCardW(ctx)
        }
        row.addView(iconBadge(ctx, if (isCalc) YueIcons.FLASH else YueIcons.CLOCK, palette, 32f))
        val col = box(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, -2f, 1f) }
        col.addView(tv(ctx, card.title, if (isCalc) 19f else 21f, palette.accent, true, 1))
        if (card.subtitle.isNotBlank()) col.addView(tv(ctx, card.subtitle, 12f, palette.textSecondary, false, 2))
        row.addView(col)
        if (isCalc) {
            row.addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(ctx, YueIcons.COPY, palette.textSecondary, 15f))
                background = YueTheme.ripple(ctx, Color.TRANSPARENT, 14f, palette.isDark)
                layoutParams = lp(ctx, 32f, 32f)
                setOnClickListener {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                        .setPrimaryClip(ClipData.newPlainText("calc", card.title))
                    YueToast.show(ctx, ctx.getString(R.string.ai_copied))
                }
            })
        }
        return row
    }

    private fun buildStandard(
        ctx: Context,
        card: AgentActionCard,
        meta: JSONObject?,
        palette: YueTheme.Palette,
        onQuickAction: ((String) -> Unit)?
    ): LinearLayout {
        val isMusic = card.kind == "music" || card.actionPackage == "vn.tp.nhacquan" || card.actionUrl.startsWith("nhacquan://")
        val icon = when {
            isMusic -> YueIcons.AUDIO
            card.kind == "web" -> YueIcons.EXTERNAL
            card.kind == "timer" || card.kind == "alarm" -> YueIcons.CLOCK
            card.kind == "dial" || card.kind == "sms" -> YueIcons.SHARE
            card.kind == "assistant" -> YueIcons.YUE_STAR
            card.kind == "memory" || card.kind == "skill" -> YueIcons.STAR
            card.kind == "reminder" -> YueIcons.BELL
            card.kind == "watch" -> YueIcons.RELOAD
            card.kind == "screenshot" -> YueIcons.IMAGE
            card.kind == "shields" -> YueIcons.SHIELD
            card.kind == "bookmark" -> YueIcons.BOOKMARK
            else -> YueIcons.FLASH
        }
        val label = when {
            isMusic -> "Nh\u1EA1c Qu\u00E1n"
            card.kind == "web" && card.actionUrl.isNotBlank() -> runCatching { Uri.parse(card.actionUrl).host?.removePrefix("www.") }.getOrNull().orEmpty()
            card.kind == "reminder" -> when (meta?.optString("repeat")) {
                "daily" -> "H\u00E0ng ng\u00E0y"
                "weekly" -> "H\u00E0ng tu\u1EA7n"
                "monthly" -> "H\u00E0ng th\u00E1ng"
                "ai_daily", "ai_weekly" -> "L\u1ECBch AI"
                else -> "Nh\u1EAFc vi\u1EC7c"
            }
            card.kind == "timer" -> "H\u1EB9n gi\u1EDD"
            card.kind == "alarm" -> "B\u00E1o th\u1EE9c"
            card.kind == "watch" -> "Theo d\u00F5i"
            card.kind == "memory" -> "\u0110\u00E3 nh\u1EDB"
            card.kind == "skill" -> "K\u1EF9 n\u0103ng"
            else -> ""
        }
        val cardTint = when {
            isMusic -> COLOR_TERRACOTTA
            card.kind == "reminder" -> palette.accent
            card.kind == "watch" -> COLOR_AZURE
            card.kind == "assistant" || card.kind == "skill" -> COLOR_PLUM
            else -> 0
        }
        val cardBg = if (cardTint != 0) {
            YueIllustrations.tintedCardBackground(ctx, cardTint, palette, 16f, ripple = true)
        } else {
            YueTheme.ripple(ctx, palette.pillBg, 16f, palette.isDark)
        }
        val badgeColor = if (cardTint != 0) cardTint else palette.accent
        val remId = meta?.optLong("id", -1L) ?: -1L
        val hasReminderActions = card.kind == "reminder" && remId > 0L

        val rowBg = if (hasReminderActions) null else cardBg
        val row = box(ctx, false, rowBg, if (hasReminderActions) 0f else 13f, if (hasReminderActions) 0f else 10f).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(iconBadge(ctx, icon, palette, 34f, badgeColor))
        val col = box(ctx, true, null, 0f, 0f).apply { layoutParams = lp(ctx, 0f, -2f, 1f) }
        col.addView(tv(ctx, card.title, 14f, palette.textPrimary, true, 2))
        if (card.subtitle.isNotBlank()) col.addView(tv(ctx, card.subtitle, 11.5f, palette.textSecondary, false, 2))
        row.addView(col)
        if (label.isNotBlank()) row.addView(softPill(ctx, label, badgeColor, palette, 4f))
        if (card.actionUrl.isNotBlank() || card.actionPackage.isNotBlank()) {
            row.addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(ctx, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 15f))
                layoutParams = lp(ctx, 22f, 22f, 0f, 4f)
            })
        }
        if (!hasReminderActions) return row
        val outer = box(ctx, true, cardBg, 13f, 10f)
        outer.addView(row)
        val actions = actionRow(ctx, palette, listOf(
            "D\u1EDDi 15p" to {
                YueReminders.snooze(ctx, remId, 15)
                YueToast.show(ctx, "\u0110\u00E3 d\u1EDDi nh\u1EAFc th\u00EAm 15 ph\u00FAt")
            },
            "H\u1EE7y" to {
                YueReminders.cancel(ctx, remId)
                outer.alpha = 0.5f
                YueToast.show(ctx, "\u0110\u00E3 h\u1EE7y l\u1EDDi nh\u1EAFc")
            }
        ))
        outer.addView(actions)
        return outer
    }

    private fun actionRow(ctx: Context, palette: YueTheme.Palette, items: List<Pair<String, () -> Unit>>): LinearLayout =
        box(ctx, false, null, 0f, 0f).apply {
            setPadding(0, dp(ctx, 8f), 0, 0)
            for ((idx, pair) in items.withIndex()) {
                val pill = TextView(ctx).apply {
                    text = pair.first
                    setTextColor(palette.accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(typeface, Typeface.BOLD)
                    background = YueTheme.ripple(ctx, palette.accentSoft, 9f, palette.isDark)
                    setPadding(dp(ctx, 9f), dp(ctx, 5f), dp(ctx, 9f), dp(ctx, 5f))
                    layoutParams = lp(ctx, -2f, -2f, 0f, if (idx == 0) 0f else 6f)
                    setOnClickListener { pair.second() }
                }
                addView(pill)
            }
        }

    private fun attachClick(ctx: Context, view: View, card: AgentActionCard) {
        if (card.actionUrl.isBlank() && card.actionPackage.isBlank()) return
        view.setOnClickListener {
            if (card.actionUrl.isNotBlank()) {
                if (card.actionUrl == vn.tp.yue.ai.YueOfflineSkillEngine.INTERNAL_AI_SETTINGS_URI) {
                    ctx.startActivity(
                        YueSettingsActivity.createIntent(ctx, YueSettingsActivity.PAGE_KEY_AI_SERVICES)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                    return@setOnClickListener
                }
                if (card.actionUrl.startsWith(vn.tp.yue.ai.YueOfflineSkillEngine.INTERNAL_DEVICE_SETTING_PREFIX)) {
                    val target = card.actionUrl.removePrefix(vn.tp.yue.ai.YueOfflineSkillEngine.INTERNAL_DEVICE_SETTING_PREFIX)
                    vn.tp.yue.ai.YueLocalActionRouter.executeDeviceAction(ctx, "settings", target)
                    return@setOnClickListener
                }
                val uri = Uri.parse(card.actionUrl)
                val isHttp = uri.scheme.equals("http", true) || uri.scheme.equals("https", true)
                if (isHttp && card.actionPackage.isBlank()) {
                    ctx.startActivity(Intent(ctx, YueBrowserActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = uri
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } else {
                    val i = Intent(Intent.ACTION_VIEW).apply {
                        if (card.kind == "screenshot" && uri.scheme.equals("content", true)) {
                            setDataAndType(uri, "image/*")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        } else data = uri
                        if (card.actionPackage.isNotBlank()) setPackage(card.actionPackage)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching { ctx.startActivity(i) }.onFailure {
                        if (card.actionPackage.isNotBlank()) launchPkg(ctx, card.actionPackage)
                    }
                }
            } else {
                launchPkg(ctx, card.actionPackage)
            }
        }
    }

    private fun launchPkg(ctx: Context, pkg: String) {
        ctx.packageManager.getLaunchIntentForPackage(pkg)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(it)
        }
    }

    private fun frostedSubTile(ctx: Context, palette: YueTheme.Palette, radiusDp: Float): Drawable =
        YueTheme.rounded(palette.bg, radiusDp, ctx, palette.divider, 0.7f)

    private fun box(ctx: Context, vert: Boolean, bg: Drawable?, px: Float, py: Float): LinearLayout =
        LinearLayout(ctx).apply {
            orientation = if (vert) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            if (bg != null) {
                background = bg
                layoutParams = lp(ctx, -1f, -2f, 0f, 0f, 0f, 6f)
            }
            if (px > 0 || py > 0) setPadding(dp(ctx, px), dp(ctx, py), dp(ctx, px), dp(ctx, py))
        }

    private fun iconBadge(
        ctx: Context,
        path: String,
        palette: YueTheme.Palette,
        sizeDp: Float,
        tintColor: Int = palette.accent
    ): ImageView =
        ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, path, tintColor, 16f))
            background = YueTheme.rounded(YueTheme.withAlpha(tintColor, if (palette.isDark) 42 else 28), 11f, ctx)
            layoutParams = lp(ctx, sizeDp, sizeDp, 0f, 0f, 10f)
        }

    private fun softPill(
        ctx: Context,
        label: String,
        tintColor: Int,
        palette: YueTheme.Palette,
        startMarginDp: Float
    ): TextView = TextView(ctx).apply {
        text = label
        setTextColor(tintColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        setTypeface(typeface, Typeface.BOLD)
        background = YueTheme.rounded(YueTheme.withAlpha(tintColor, if (palette.isDark) 42 else 26), 7f, ctx)
        setPadding(dp(ctx, 7f), dp(ctx, 3f), dp(ctx, 7f), dp(ctx, 3f))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (startMarginDp > 0f) layoutParams = lp(ctx, -2f, -2f, 0f, startMarginDp)
    }

    private fun divider(ctx: Context, palette: YueTheme.Palette, top: Float, bottom: Float): View = View(ctx).apply {
        setBackgroundColor(palette.divider)
        layoutParams = LinearLayout.LayoutParams(-1, 1).apply {
            topMargin = dp(ctx, top)
            bottomMargin = dp(ctx, bottom)
        }
    }

    private fun lp(ctx: Context, wDp: Float, hDp: Float, weight: Float = 0f, l: Float = 0f, r: Float = 0f, t: Float = 0f) =
        LinearLayout.LayoutParams(
            if (wDp < 0) wDp.toInt() else dp(ctx, wDp),
            if (hDp < 0) hDp.toInt() else dp(ctx, hDp),
            weight
        ).apply {
            marginStart = dp(ctx, l)
            marginEnd = dp(ctx, r)
            topMargin = dp(ctx, t)
        }

    private fun tv(ctx: Context, v: CharSequence, sp: Float, color: Int, bold: Boolean, lines: Int) = TextView(ctx).apply {
        text = v
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        maxLines = lines
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun minCardW(ctx: Context): Int =
        min(dp(ctx, 340f), (ctx.resources.displayMetrics.widthPixels * 0.80f).toInt())

    private fun dp(ctx: Context, v: Float) = YueTheme.dp(ctx, v)
}
