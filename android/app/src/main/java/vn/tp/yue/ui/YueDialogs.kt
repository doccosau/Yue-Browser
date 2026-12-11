package vn.tp.yue.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import vn.tp.yue.R

/**
 * Unified MagicOS 11 x Co Phong Dialog & Floating Sheet System for Yue Browser.
 * Replaces all legacy AOSP AlertDialogs and ProgressDialogs so every prompt matches
 * Yue's active theme, Co Phong accent, rounded 24dp card geometry, and SVG iconography.
 */
object YueDialogs {

    enum class ActionRole {
        PRIMARY,
        DANGER,
        SECONDARY
    }

    data class DialogAction(
        val label: String,
        val role: ActionRole = ActionRole.SECONDARY,
        val dismissOnClick: Boolean = true,
        val onClick: () -> Unit = {}
    )

    data class MenuItem(
        val label: String,
        val iconPath: String? = null,
        val danger: Boolean = false,
        val onClick: () -> Unit
    )

    class ProgressController(
        private val dialog: Dialog?,
        private val progressBar: ProgressBar,
        private val pctTv: TextView
    ) {
        fun update(pct: Int) {
            val clamped = pct.coerceIn(0, 100)
            progressBar.progress = clamped
            pctTv.text = "$clamped%"
        }

        fun dismiss() {
            try {
                dialog?.dismiss()
            } catch (_: Exception) {
            }
        }
    }

    private fun resolvePalette(ctx: Context, palette: YueTheme.Palette?): YueTheme.Palette {
        if (palette != null) return palette
        val incognito = (ctx as? vn.tp.yue.core.YueIncognitoActivity) != null
        return YueTheme.resolve(ctx, incognito)
    }

    private fun canShow(ctx: Context): Boolean {
        return ctx !is Activity || (!ctx.isFinishing && !ctx.isDestroyed)
    }

    fun showStyledDialog(
        ctx: Context,
        palette: YueTheme.Palette? = null,
        title: String = "",
        subtitle: String = "",
        iconPath: String? = null,
        danger: Boolean = false,
        cancelable: Boolean = true,
        asBottomSheet: Boolean = false,
        body: View? = null,
        actions: List<DialogAction> = emptyList(),
        onCancel: (() -> Unit)? = null
    ): Dialog? {
        if (!canShow(ctx)) return null
        val pal = resolvePalette(ctx, palette)
        val dialog = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(cancelable)
        dialog.setCanceledOnTouchOutside(cancelable)
        if (onCancel != null) {
            dialog.setOnCancelListener { onCancel() }
        }

        val outer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = (if (asBottomSheet) Gravity.BOTTOM else Gravity.CENTER) or Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            val h = YueTheme.dp(ctx, if (asBottomSheet) 10f else 18f)
            val b = YueTheme.dp(ctx, if (asBottomSheet) 10f else 18f)
            setPadding(h, YueTheme.dp(ctx, 12f), h, b)
            if (cancelable) {
                setOnClickListener { dialog.cancel() }
            }
        }
        val cardBg = YueTheme.settingsCard(pal)
        val cardRadiusPx = YueTheme.dpF(ctx, 24f)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            background = YueTheme.rounded(
                cardBg,
                24f,
                ctx,
                if (pal.isDark) pal.divider else 0,
                if (pal.isDark) 0.9f else 0f
            )
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cardRadiusPx)
                }
            }
            elevation = YueTheme.dpF(ctx, 12f)
            setPadding(
                YueTheme.dp(ctx, 18f),
                YueTheme.dp(ctx, if (asBottomSheet) 10f else 18f),
                YueTheme.dp(ctx, 18f),
                YueTheme.dp(ctx, 16f)
            )
            layoutParams = LinearLayout.LayoutParams(
                YueTheme.responsiveWidthPx(ctx, if (asBottomSheet) 520f else 460f),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        if (asBottomSheet) {
            card.addView(View(ctx).apply {
                background = YueTheme.rounded(pal.divider, 3f, ctx)
                layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 36f), YueTheme.dp(ctx, 4f)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = YueTheme.dp(ctx, 12f)
                }
            })
        }

        if (title.isNotEmpty() || iconPath != null) {
            val header = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = YueTheme.dp(ctx, if (body != null || actions.isNotEmpty()) 10f else 0f) }
            }
            if (iconPath != null) {
                val icTint = if (danger) pal.danger else pal.accent
                val icBg = if (danger) YueTheme.withAlpha(pal.danger, if (pal.isDark) 40 else 24) else pal.accentSoft
                header.addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(ctx, iconPath, icTint, 20f))
                    background = YueTheme.rounded(icBg, 12f, ctx)
                }, LinearLayout.LayoutParams(YueTheme.dp(ctx, 38f), YueTheme.dp(ctx, 38f)).apply {
                    marginEnd = YueTheme.dp(ctx, 12f)
                })
            }
            val titleCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            if (title.isNotEmpty()) {
                titleCol.addView(YueTheme.text(ctx, title, 16.5f, pal.textPrimary, medium = true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            if (subtitle.isNotEmpty()) {
                titleCol.addView(YueTheme.text(ctx, subtitle, 12f, pal.textSecondary).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, YueTheme.dp(ctx, 2f), 0, 0)
                })
            }
            header.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(header)
        }

        if (body != null) {
            val scrollWrap = if (body is ScrollView) {
                body.apply {
                    isVerticalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                }
            } else {
                YueTheme.createScrollView(ctx, body)
            }
            val maxBodyH = (ctx.resources.displayMetrics.heightPixels * 0.50f)
                .toInt()
                .coerceAtLeast(YueTheme.dp(ctx, 160f))
            val bodyHost = object : android.widget.FrameLayout(ctx) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val mode = View.MeasureSpec.getMode(heightMeasureSpec)
                    val size = View.MeasureSpec.getSize(heightMeasureSpec)
                    val cappedSpec = if (mode == View.MeasureSpec.UNSPECIFIED || size > maxBodyH) {
                        View.MeasureSpec.makeMeasureSpec(maxBodyH, View.MeasureSpec.AT_MOST)
                    } else {
                        heightMeasureSpec
                    }
                    super.onMeasure(widthMeasureSpec, cappedSpec)
                }
            }
            bodyHost.addView(scrollWrap, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT
            ))
            card.addView(bodyHost, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }

        if (actions.isNotEmpty()) {
            val useVertical = actions.size >= 3
            val btnRow = LinearLayout(ctx).apply {
                orientation = if (useVertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = YueTheme.dp(ctx, 16f) }
            }
            val ordered = if (useVertical) {
                actions.sortedBy { if (it.role == ActionRole.SECONDARY) 1 else 0 }
            } else {
                actions
            }
            ordered.forEachIndexed { idx, actSpec ->
                val (bg, fg) = when (actSpec.role) {
                    ActionRole.PRIMARY -> pal.accent to YueTheme.contrastOn(pal.accent)
                    ActionRole.DANGER -> pal.danger to YueTheme.contrastOn(pal.danger)
                    ActionRole.SECONDARY -> pal.pillBg to pal.textPrimary
                }
                val btn = YueTheme.text(ctx, actSpec.label, 13.5f, fg, medium = true).apply {
                    gravity = Gravity.CENTER
                    maxLines = if (useVertical) 1 else 2
                    ellipsize = TextUtils.TruncateAt.END
                    minHeight = YueTheme.dp(ctx, 44f)
                    background = YueTheme.ripple(ctx, bg, 14f, pal.isDark)
                    setPadding(
                        YueTheme.dp(ctx, 12f),
                        YueTheme.dp(ctx, 11f),
                        YueTheme.dp(ctx, 12f),
                        YueTheme.dp(ctx, 11f)
                    )
                    setOnClickListener {
                        if (actSpec.dismissOnClick) dialog.dismiss()
                        actSpec.onClick()
                    }
                }
                if (useVertical) {
                    btnRow.addView(btn, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { if (idx < ordered.lastIndex) bottomMargin = YueTheme.dp(ctx, 8f) })
                } else {
                    btnRow.addView(btn, LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        1f
                    ).apply { if (idx < ordered.lastIndex) marginEnd = YueTheme.dp(ctx, 8f) })
                }
            }
            card.addView(btnRow)
        }

        outer.addView(card)
        if (asBottomSheet) {
            vn.tp.yue.core.WindowInsetsControllerCompat.applySystemInsets(outer, applyTop = false, applyBottom = true)
        }
        dialog.setContentView(outer)
        dialog.window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            decorView.setBackgroundColor(Color.TRANSPARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.48f)
            setGravity(if (asBottomSheet) Gravity.BOTTOM else Gravity.CENTER)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            if (containsEditText(body)) {
                setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            }
        }
        dialog.show()
        return dialog
    }

    private fun containsEditText(view: View?): Boolean {
        if (view is EditText) return true
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsEditText(view.getChildAt(i))) return true
            }
        }
        return false
    }

    fun showConfirm(
        ctx: Context,
        title: String,
        message: String,
        positiveText: String,
        negativeText: String? = null,
        neutralText: String? = null,
        onNeutral: (() -> Unit)? = null,
        iconPath: String? = YueIcons.INFO,
        danger: Boolean = false,
        cancelable: Boolean = true,
        palette: YueTheme.Palette? = null,
        onPositive: () -> Unit = {},
        onNegative: (() -> Unit)? = null,
        onCancel: (() -> Unit)? = null
    ): Dialog? {
        val pal = resolvePalette(ctx, palette)
        val bodyView = if (message.isNotEmpty()) {
            val scroll = ScrollView(ctx).apply { isVerticalScrollBarEnabled = false }
            val tv = YueTheme.text(ctx, message, 13.5f, pal.textSecondary).apply {
                setLineSpacing(YueTheme.dpF(ctx, 3f), 1f)
            }
            scroll.addView(tv, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
            scroll.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
        } else null

        val acts = mutableListOf<DialogAction>()
        if (negativeText != null) {
            acts += DialogAction(negativeText, ActionRole.SECONDARY) { onNegative?.invoke() }
        }
        if (neutralText != null && onNeutral != null) {
            acts += DialogAction(neutralText, ActionRole.SECONDARY, onClick = onNeutral)
        }
        acts += DialogAction(
            positiveText,
            if (danger) ActionRole.DANGER else ActionRole.PRIMARY,
            onClick = onPositive
        )
        return showStyledDialog(
            ctx = ctx,
            palette = pal,
            title = title,
            iconPath = iconPath,
            danger = danger,
            cancelable = cancelable,
            body = bodyView,
            actions = acts,
            onCancel = onCancel
        )
    }

    fun showSingleChoice(
        ctx: Context,
        title: String,
        options: List<String>,
        selectedIndex: Int,
        iconPath: String? = YueIcons.SLIDERS,
        palette: YueTheme.Palette? = null,
        onSelect: (Int) -> Unit
    ): Dialog? {
        val pal = resolvePalette(ctx, palette)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
        val dlg = showStyledDialog(
            ctx = ctx,
            palette = pal,
            title = title,
            iconPath = iconPath,
            asBottomSheet = true,
            body = scroll
        ) ?: return null

        options.forEachIndexed { idx, label ->
            val selected = idx == selectedIndex
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(
                    ctx,
                    if (selected) pal.accentSoft else pal.pillBg,
                    14f,
                    pal.isDark
                )
                setPadding(
                    YueTheme.dp(ctx, 14f),
                    YueTheme.dp(ctx, 12f),
                    YueTheme.dp(ctx, 14f),
                    YueTheme.dp(ctx, 12f)
                )
                addView(YueTheme.text(
                    ctx,
                    label,
                    14f,
                    if (selected) pal.accent else pal.textPrimary,
                    medium = selected
                ), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (selected) {
                    addView(YueIcons.iconView(ctx, YueIcons.CHECK, pal.accent, 18f, 22f))
                }
                setOnClickListener {
                    dlg.dismiss()
                    onSelect(idx)
                }
            }
            col.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { if (idx < options.lastIndex) bottomMargin = YueTheme.dp(ctx, 6f) })
        }
        return dlg
    }

    fun showActionMenu(
        ctx: Context,
        title: String,
        items: List<MenuItem>,
        subtitle: String = "",
        iconPath: String? = YueIcons.MENU,
        palette: YueTheme.Palette? = null
    ): Dialog? {
        val pal = resolvePalette(ctx, palette)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
        val dlg = showStyledDialog(
            ctx = ctx,
            palette = pal,
            title = title,
            subtitle = subtitle,
            iconPath = iconPath,
            asBottomSheet = true,
            body = scroll
        ) ?: return null

        items.forEachIndexed { idx, item ->
            val fg = if (item.danger) pal.danger else pal.textPrimary
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(ctx, pal.pillBg, 14f, pal.isDark)
                setPadding(
                    YueTheme.dp(ctx, 14f),
                    YueTheme.dp(ctx, 12f),
                    YueTheme.dp(ctx, 14f),
                    YueTheme.dp(ctx, 12f)
                )
                if (item.iconPath != null) {
                    val icTint = if (item.danger) pal.danger else pal.accent
                    addView(YueIcons.iconView(ctx, item.iconPath, icTint, 18f, 24f).apply {
                        (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = YueTheme.dp(ctx, 10f)
                    })
                }
                addView(YueTheme.text(ctx, item.label, 14f, fg, medium = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                setOnClickListener {
                    dlg.dismiss()
                    item.onClick()
                }
            }
            col.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { if (idx < items.lastIndex) bottomMargin = YueTheme.dp(ctx, 6f) })
        }
        return dlg
    }

    fun styledEditText(
        ctx: Context,
        palette: YueTheme.Palette,
        hint: String = "",
        initialValue: String = "",
        singleLine: Boolean = true,
        inputType: Int = InputType.TYPE_CLASS_TEXT
    ): EditText {
        return EditText(ctx).apply {
            this.hint = hint
            setText(initialValue)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            textSize = 14f
            typeface = YueTheme.typefaceRegular()
            isSingleLine = singleLine
            this.inputType = inputType
            background = YueTheme.rounded(palette.pillBg, 14f, ctx, palette.divider, 0.9f)
            setPadding(
                YueTheme.dp(ctx, 13f),
                YueTheme.dp(ctx, 11f),
                YueTheme.dp(ctx, 13f),
                YueTheme.dp(ctx, 11f)
            )
            if (initialValue.isNotEmpty()) {
                setSelection(initialValue.length)
            }
        }
    }

    fun showTextInput(
        ctx: Context,
        title: String,
        hint: String = "",
        initialValue: String = "",
        message: String = "",
        positiveText: String = ctx.getString(R.string.save),
        negativeText: String = ctx.getString(R.string.cancel),
        neutralText: String? = null,
        onNeutral: (() -> Unit)? = null,
        singleLine: Boolean = true,
        inputType: Int = InputType.TYPE_CLASS_TEXT,
        iconPath: String? = YueIcons.SLIDERS,
        palette: YueTheme.Palette? = null,
        onCancel: (() -> Unit)? = null,
        onSubmit: (String) -> Unit
    ): Dialog? {
        val pal = resolvePalette(ctx, palette)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        if (message.isNotEmpty()) {
            col.addView(YueTheme.text(ctx, message, 13f, pal.textSecondary).apply {
                setPadding(0, 0, 0, YueTheme.dp(ctx, 10f))
            })
        }
        val et = styledEditText(ctx, pal, hint, initialValue, singleLine, inputType).apply {
            requestFocus()
        }
        col.addView(et, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val acts = mutableListOf<DialogAction>()
        acts += DialogAction(negativeText, ActionRole.SECONDARY) { onCancel?.invoke() }
        if (neutralText != null && onNeutral != null) {
            acts += DialogAction(neutralText, ActionRole.DANGER, onClick = onNeutral)
        }
        acts += DialogAction(positiveText, ActionRole.PRIMARY) {
            onSubmit(et.text?.toString() ?: "")
        }
        return showStyledDialog(
            ctx = ctx,
            palette = pal,
            title = title,
            iconPath = iconPath,
            body = col,
            actions = acts
        )?.apply {
            if (onCancel != null) setOnCancelListener { onCancel() }
        }
    }

    fun showDualInput(
        ctx: Context,
        title: String,
        hint1: String,
        val1: String,
        hint2: String,
        val2: String,
        positiveText: String = ctx.getString(R.string.save),
        negativeText: String = ctx.getString(R.string.cancel),
        neutralText: String? = null,
        onNeutral: (() -> Unit)? = null,
        iconPath: String? = YueIcons.BOOKMARK,
        palette: YueTheme.Palette? = null,
        secret2: Boolean = false,
        onCancel: (() -> Unit)? = null,
        onSubmit: (String, String) -> Unit
    ): Dialog? {
        val pal = resolvePalette(ctx, palette)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val et1 = styledEditText(ctx, pal, hint1, val1).apply {
            requestFocus()
        }
        val et2Type = if (secret2) {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        } else {
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val et2 = styledEditText(ctx, pal, hint2, val2, inputType = et2Type)
        col.addView(et1, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = YueTheme.dp(ctx, 8f) })
        col.addView(et2, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val acts = mutableListOf<DialogAction>()
        acts += DialogAction(negativeText, ActionRole.SECONDARY) { onCancel?.invoke() }
        if (neutralText != null && onNeutral != null) {
            acts += DialogAction(neutralText, ActionRole.DANGER, onClick = onNeutral)
        }
        acts += DialogAction(positiveText, ActionRole.PRIMARY) {
            onSubmit(et1.text?.toString() ?: "", et2.text?.toString() ?: "")
        }
        return showStyledDialog(
            ctx = ctx,
            palette = pal,
            title = title,
            iconPath = iconPath,
            body = col,
            actions = acts
        )?.apply {
            if (onCancel != null) setOnCancelListener { onCancel() }
        }
    }

    fun showProgress(
        ctx: Context,
        title: String,
        iconPath: String? = YueIcons.DOWNLOAD,
        palette: YueTheme.Palette? = null,
        cancelText: String? = null,
        onCancel: (() -> Unit)? = null
    ): ProgressController {
        val pal = resolvePalette(ctx, palette)
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val pb = ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = ColorStateList.valueOf(pal.accent)
            progressBackgroundTintList = ColorStateList.valueOf(pal.pillBg)
        }
        val pctTv = YueTheme.text(ctx, "0%", 12.5f, pal.accent, medium = true).apply {
            gravity = Gravity.END
            setPadding(0, YueTheme.dp(ctx, 6f), 0, 0)
        }
        col.addView(pb, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            YueTheme.dp(ctx, 10f)
        ))
        col.addView(pctTv)
        val acts = if (cancelText != null) {
            listOf(DialogAction(cancelText, ActionRole.SECONDARY) { onCancel?.invoke() })
        } else {
            emptyList()
        }
        val dlg = showStyledDialog(
            ctx = ctx,
            palette = pal,
            title = title,
            iconPath = iconPath,
            cancelable = false,
            body = col,
            actions = acts
        )
        return ProgressController(dlg, pb, pctTv)
    }
}
