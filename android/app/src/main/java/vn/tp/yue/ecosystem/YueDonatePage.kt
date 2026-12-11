package vn.tp.yue.ecosystem

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueTheme

/**
 * VietQR Donate screen matching Pin's exact 3-card layout & 1-tap bank launch flow,
 * styled strictly with Yue Browser's MagicOS 11 x Co Phong UI tokens.
 */
object YueDonatePage {

    fun render(
        act: Activity,
        listCol: LinearLayout,
        palette: YueTheme.Palette,
        uiScope: CoroutineScope
    ) {
        val installedBanks = BankingAppDetector.getInstalledBankingApps(act)

        // 1. Center VietQR Card + Horizontal Installed Bank App Strip
        val qrCard = cardContainer(act, palette)
        val qrCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(
                YueTheme.dp(act, 18f),
                YueTheme.dp(act, 18f),
                YueTheme.dp(act, 18f),
                YueTheme.dp(act, 18f)
            )
        }

        val qrBadgeRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        qrBadgeRow.addView(ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, YueIcons.QR, palette.accent, 18f))
        }, LinearLayout.LayoutParams(YueTheme.dp(act, 22f), YueTheme.dp(act, 22f)))
        qrBadgeRow.addView(YueTheme.text(act, "VIETQR \u2022 NAPAS 247", 12f, palette.accent, medium = true).apply {
            letterSpacing = 0.08f
            setPadding(YueTheme.dp(act, 6f), 0, 0, 0)
        })
        qrCol.addView(qrBadgeRow)

        val qrBoxSize = YueTheme.dp(act, 220f)
        val qrFrame = LinearLayout(act).apply {
            gravity = Gravity.CENTER
            background = YueTheme.rounded(Color.WHITE, 16f, act, palette.divider, 0.8f)
            elevation = YueTheme.dpF(act, 3f)
            setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 10f), YueTheme.dp(act, 10f), YueTheme.dp(act, 10f))
            layoutParams = LinearLayout.LayoutParams(qrBoxSize, qrBoxSize).apply {
                topMargin = YueTheme.dp(act, 14f)
            }
        }
        val qrStatusTv = YueTheme.text(act, act.getString(R.string.donate_qr_generating), 12f, 0xFF4B5563.toInt()).apply {
            gravity = Gravity.CENTER
        }
        val qrIv = ImageView(act).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = act.getString(R.string.donate_qr_content_desc)
            visibility = View.GONE
            setOnClickListener {
                val zoomCard = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                val bigBox = LinearLayout(act).apply {
                    gravity = Gravity.CENTER
                    background = YueTheme.rounded(Color.WHITE, 16f, act, palette.divider, 0.8f)
                    setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 14f), YueTheme.dp(act, 14f), YueTheme.dp(act, 14f))
                }
                val bigSize = (act.resources.displayMetrics.widthPixels * 0.65f).toInt().coerceAtMost(YueTheme.dp(act, 300f))
                val bigIv = ImageView(act).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(drawable)
                }
                bigBox.addView(bigIv, LinearLayout.LayoutParams(bigSize, bigSize))
                zoomCard.addView(bigBox)
                vn.tp.yue.ui.YueDialogs.showStyledDialog(
                    ctx = act,
                    palette = palette,
                    title = "VietQR \u2022 ${VietQrGenerator.TPBANK_NAME}",
                    subtitle = "${VietQrGenerator.DEFAULT_ACCOUNT_NUMBER} \u2022 ${VietQrGenerator.DEFAULT_ACCOUNT_NAME}",
                    iconPath = YueIcons.QR,
                    body = zoomCard,
                    actions = listOf(
                        vn.tp.yue.ui.YueDialogs.DialogAction(act.getString(R.string.donate_copy_account_number), vn.tp.yue.ui.YueDialogs.ActionRole.SECONDARY) {
                            copyToClipboard(act, VietQrGenerator.DEFAULT_ACCOUNT_NUMBER, act.getString(R.string.donate_copy_account_number))
                        },
                        vn.tp.yue.ui.YueDialogs.DialogAction(act.getString(R.string.close), vn.tp.yue.ui.YueDialogs.ActionRole.PRIMARY)
                    )
                )
            }
        }
        qrFrame.addView(qrStatusTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        qrFrame.addView(qrIv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT))
        qrCol.addView(qrFrame)

        uiScope.launch {
            val bmp: Bitmap? = withContext(Dispatchers.Default) {
                runCatching {
                    VietQrGenerator.generateVietQrBitmap(
                        accountNumber = VietQrGenerator.DEFAULT_ACCOUNT_NUMBER,
                        bankBin = VietQrGenerator.TPBANK_BIN,
                        memo = VietQrGenerator.DEFAULT_MEMO,
                        size = 560
                    )
                }.getOrNull()
            }
            if (!act.isFinishing && !act.isDestroyed) {
                if (bmp != null) {
                    qrStatusTv.visibility = View.GONE
                    qrIv.visibility = View.VISIBLE
                    qrIv.setImageBitmap(bmp)
                } else {
                    qrStatusTv.text = act.getString(R.string.export_failed)
                }
            }
        }

        qrCol.addView(YueTheme.text(act, act.getString(R.string.donate_qr_hint), 12f, palette.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(act, 12f), 0, 0)
        })

        if (installedBanks.isNotEmpty()) {
            qrCol.addView(View(act).apply {
                setBackgroundColor(palette.divider)
                alpha = 0.55f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = YueTheme.dp(act, 14f)
                    bottomMargin = YueTheme.dp(act, 12f)
                }
            })
            qrCol.addView(YueTheme.text(act, act.getString(R.string.donate_choose_bank_label), 11.5f, palette.textSecondary, medium = true).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(act, 10f)
                }
            })
            val bankScroll = HorizontalScrollView(act).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val bankRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            installedBanks.forEachIndexed { idx, bank ->
                val chip = buildBankAppChip(act, palette, bank) {
                    BankingAppDetector.launchBankTransfer(
                        context = act,
                        bankApp = bank,
                        memo = VietQrGenerator.DEFAULT_MEMO
                    )
                }
                bankRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (idx < installedBanks.lastIndex) marginEnd = YueTheme.dp(act, 10f)
                })
            }
            bankScroll.addView(bankRow)
            qrCol.addView(bankScroll)
        }
        qrCard.addView(qrCol)
        listCol.addView(qrCard)

        // 2. Account Info Card (Bank, STK, Holder, Memo + 1-tap Copy)
        val infoCard = cardContainer(act, palette)
        val infoCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 14f)
            )
        }
        infoCol.addView(YueTheme.text(act, act.getString(R.string.donate_account_info_title), 14.5f, palette.textPrimary, medium = true))
        infoCol.addView(View(act).apply {
            setBackgroundColor(palette.divider)
            alpha = 0.55f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = YueTheme.dp(act, 12f)
                bottomMargin = YueTheme.dp(act, 10f)
            }
        })

        val rows = listOf(
            Quad(YueIcons.BANK, act.getString(R.string.donate_bank_name_label), act.getString(R.string.donate_bank_name_val), false) {
                copyToClipboard(act, VietQrGenerator.TPBANK_NAME, act.getString(R.string.donate_copy_bank_name))
            },
            Quad(YueIcons.CHECK_CIRCLE, act.getString(R.string.donate_account_number_label), VietQrGenerator.DEFAULT_ACCOUNT_NUMBER, true) {
                copyToClipboard(act, VietQrGenerator.DEFAULT_ACCOUNT_NUMBER, act.getString(R.string.donate_copy_account_number))
            },
            Quad(YueIcons.PERSON, act.getString(R.string.donate_account_name_label), VietQrGenerator.DEFAULT_ACCOUNT_NAME, false) {
                copyToClipboard(act, VietQrGenerator.DEFAULT_ACCOUNT_NAME, act.getString(R.string.donate_copy_account_name))
            },
            Quad(YueIcons.HEART, act.getString(R.string.donate_memo_label), VietQrGenerator.DEFAULT_MEMO, false) {
                copyToClipboard(act, VietQrGenerator.DEFAULT_MEMO, act.getString(R.string.donate_copy_memo))
            }
        )
        rows.forEachIndexed { idx, r ->
            infoCol.addView(buildAccountInfoRow(act, palette, r.icon, r.label, r.value, r.highlight, r.onCopy).apply {
                if (idx < rows.lastIndex) {
                    (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = YueTheme.dp(act, 6f)
                }
            })
        }
        infoCard.addView(infoCol)
        listCol.addView(infoCard)

        // 3. Thank You Card
        val thanksCard = cardContainer(act, palette)
        val thanksCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 14f),
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 16f)
            )
        }
        val titleRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, YueIcons.HEART, palette.accent, 18f))
        }, LinearLayout.LayoutParams(YueTheme.dp(act, 22f), YueTheme.dp(act, 22f)))
        titleRow.addView(YueTheme.text(act, act.getString(R.string.donate_thank_you_title), 14f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(act, 8f), 0, 0, 0)
        })
        thanksCol.addView(titleRow)
        thanksCol.addView(YueTheme.text(act, act.getString(R.string.donate_thank_you_desc), 12.5f, palette.textSecondary).apply {
            setLineSpacing(YueTheme.dpF(act, 2f), 1f)
            setPadding(0, YueTheme.dp(act, 6f), 0, 0)
        })
        thanksCard.addView(thanksCol)
        listCol.addView(thanksCard)
    }

    private data class Quad(
        val icon: String,
        val label: String,
        val value: String,
        val highlight: Boolean,
        val onCopy: () -> Unit
    )

    private fun buildBankAppChip(
        act: Activity,
        palette: YueTheme.Palette,
        bank: BankingAppInfo,
        onClick: () -> Unit
    ): LinearLayout {
        val brandColor = bank.brandHexColor.toInt()
        val appDrawable: Drawable? = try {
            act.packageManager.getApplicationIcon(bank.packageName)
        } catch (_: Throwable) {
            null
        }
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark, YueTheme.withAlpha(brandColor, 110), 1f)
            setPadding(YueTheme.dp(act, 11f), YueTheme.dp(act, 8f), YueTheme.dp(act, 12f), YueTheme.dp(act, 8f))

            val icSize = YueTheme.dp(act, 32f)
            if (appDrawable != null) {
                addView(ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageDrawable(appDrawable)
                    clipToOutline = true
                    outlineProvider = object : ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: Outline) {
                            outline.setRoundRect(0, 0, view.width, view.height, YueTheme.dpF(act, 8f))
                        }
                    }
                }, LinearLayout.LayoutParams(icSize, icSize))
            } else {
                addView(YueTheme.text(act, bank.shortName.take(2), 12f, palette.accent, medium = true).apply {
                    gravity = Gravity.CENTER
                    background = YueTheme.rounded(palette.accentSoft, 8f, act)
                }, LinearLayout.LayoutParams(icSize, icSize))
            }

            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(act, 9f), 0, 0, 0)
                addView(YueTheme.text(act, bank.shortName, 12.5f, palette.textPrimary, medium = true))
                addView(YueTheme.text(act, act.getString(R.string.donate_btn_transfer_now), 10.5f, palette.accent, medium = true))
            }
            addView(col)
            setOnClickListener { onClick() }
        }
    }

    private fun buildAccountInfoRow(
        act: Activity,
        palette: YueTheme.Palette,
        iconPath: String,
        label: String,
        value: String,
        highlight: Boolean,
        onCopy: () -> Unit
    ): LinearLayout {
        val fgTint = if (highlight) palette.accent else palette.textSecondary
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(
                act,
                if (highlight) palette.accentSoft else Color.TRANSPARENT,
                12f,
                palette.isDark
            )
            setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 8f), YueTheme.dp(act, 6f), YueTheme.dp(act, 8f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, iconPath, fgTint, 18f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 24f), YueTheme.dp(act, 24f)))

            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 8f), 0)
                addView(YueTheme.text(act, label, 10.5f, palette.textSecondary))
                addView(YueTheme.text(
                    act,
                    value,
                    if (highlight) 15f else 13.5f,
                    if (highlight) palette.accent else palette.textPrimary,
                    medium = true
                ))
            }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.COPY, fgTint, 16.5f))
                background = YueTheme.ripple(act, Color.TRANSPARENT, 16f, palette.isDark)
                contentDescription = label
                setOnClickListener { onCopy() }
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 34f), YueTheme.dp(act, 34f)))

            setOnClickListener { onCopy() }
        }
    }

    private fun copyToClipboard(ctx: Context, text: String, label: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(ctx, ctx.getString(R.string.donate_toast_copied, label, text), Toast.LENGTH_SHORT).show()
    }

    private fun cardContainer(act: Activity, palette: YueTheme.Palette): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = YueTheme.dp(act, 10f) }
        }
    }
}
