package vn.tp.yue.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePasswordVault
import vn.tp.yue.data.YuePrefsClient

class YuePasswordsActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var rootCol: LinearLayout
    private lateinit var listCol: LinearLayout
    private var sessionUnlocked = false
    private var pendingRevealId: Long = -1L

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(palette.surface)
            setPadding(YueTheme.dp(this@YuePasswordsActivity, 6f), YueTheme.dp(this@YuePasswordsActivity, 6f), YueTheme.dp(this@YuePasswordsActivity, 8f), YueTheme.dp(this@YuePasswordsActivity, 6f))
        }
        val backBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.back)
            setImageDrawable(YueIcons.stroke(this@YuePasswordsActivity, YueIcons.BACK, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YuePasswordsActivity, 0, 18f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YuePasswordsActivity, 42f), YueTheme.dp(this@YuePasswordsActivity, 42f))
            setOnClickListener { finish() }
        }
        val clearBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.clear_all)
            setImageDrawable(YueIcons.stroke(this@YuePasswordsActivity, YueIcons.TRASH, palette.danger, 19f))
            background = YueTheme.ripple(this@YuePasswordsActivity, 0, 18f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YuePasswordsActivity, 42f), YueTheme.dp(this@YuePasswordsActivity, 42f))
            setOnClickListener {
                YueDialogs.showConfirm(
                    ctx = this@YuePasswordsActivity,
                    title = getString(R.string.passwords_clear_title),
                    message = "",
                    positiveText = getString(R.string.delete),
                    negativeText = getString(R.string.cancel),
                    iconPath = YueIcons.TRASH,
                    danger = true,
                    palette = palette,
                    onPositive = {
                        YuePrefsClient.clearCredentials(this@YuePasswordsActivity)
                        reloadList()
                    }
                )
            }
        }
        topBar.addView(backBtn)
        topBar.addView(YueTheme.text(this, getString(R.string.passwords_title), 17f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(this@YuePasswordsActivity, 6f), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(clearBtn)
        rootCol.addView(topBar)

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 24f))
        }
        val scroll = ScrollView(this).apply {
            addView(listCol, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        rootCol.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootCol)
        reloadList()
    }

    override fun onPause() {
        super.onPause()
        sessionUnlocked = false
    }

    override fun onStop() {
        super.onStop()
        sessionUnlocked = false
    }

    @Suppress("DEPRECATION")
    private fun requestUnlockThenRun(credId: Long) {
        if (sessionUnlocked) {
            showCredentialDetail(credId)
            return
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isDeviceSecure) {
            val intent = km.createConfirmDeviceCredentialIntent(
                getString(R.string.passwords_title),
                getString(R.string.passwords_unlock_desc)
            )
            if (intent != null) {
                pendingRevealId = credId
                try {
                    startActivityForResult(intent, REQ_CONFIRM_DEVICE)
                    return
                } catch (_: Exception) {
                }
            }
        }
        sessionUnlocked = true
        showCredentialDetail(credId)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CONFIRM_DEVICE && resultCode == RESULT_OK) {
            sessionUnlocked = true
            val id = pendingRevealId
            pendingRevealId = -1L
            if (id > 0L) showCredentialDetail(id)
        } else {
            pendingRevealId = -1L
        }
    }

    private fun showCredentialDetail(credId: Long) {
        val entry = YuePrefsClient.loadCredentials(this).firstOrNull { it.id == credId } ?: return
        val plain = YuePasswordVault.decryptEntry(entry)
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        YueDialogs.showConfirm(
            ctx = this,
            title = entry.host,
            message = "${getString(R.string.username_label)}: ${entry.username}\n${getString(R.string.password_label)}: $plain",
            positiveText = getString(R.string.copy_password),
            negativeText = getString(R.string.close),
            neutralText = getString(R.string.delete),
            onNeutral = {
                YuePrefsClient.deleteCredential(this, entry.id)
                reloadList()
            },
            iconPath = YueIcons.KEY,
            palette = palette,
            onPositive = {
                val clip = ClipData.newPlainText(entry.host, plain)
                if (android.os.Build.VERSION.SDK_INT >= 33) {
                    clip.description.extras = android.os.PersistableBundle().apply {
                        putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                    }
                }
                cm?.setPrimaryClip(clip)
                Toast.makeText(this, getString(R.string.copied_article), Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun reloadList() {
        listCol.removeAllViews()

        val bannerCard = LinearLayout(this).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YuePasswordsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 10f)
            }
            addView(View(this@YuePasswordsActivity).apply {
                background = YueIllustrations.heroIllustration(this@YuePasswordsActivity, YueIllustrations.HeroType.PASSWORDS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YuePasswordsActivity, 104f)))
        }
        listCol.addView(bannerCard)

        // Master save toggle card
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(palette.surface, 14f, this@YuePasswordsActivity)
            setPadding(YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 12f))
        }
        val tCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        tCol.addView(YueTheme.text(this, getString(R.string.passwords_save_toggle), 14.5f, palette.textPrimary, medium = true))
        tCol.addView(YueTheme.text(this, getString(R.string.passwords_save_desc), 12f, palette.textSecondary))
        toggleRow.addView(tCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        toggleRow.addView(Switch(this).apply {
            isChecked = YuePrefsClient.getBool(this@YuePasswordsActivity, YuePrefsClient.KEY_SAVE_PASSWORDS, true)
            setOnCheckedChangeListener { _, checked ->
                YuePrefsClient.putBool(this@YuePasswordsActivity, YuePrefsClient.KEY_SAVE_PASSWORDS, checked)
            }
        })
        listCol.addView(toggleRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 12f)
        })

        val items = YuePrefsClient.loadCredentials(this)
        if (items.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = YueTheme.rounded(palette.surface, 16f, this@YuePasswordsActivity)
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 20f), YueTheme.dp(this@YuePasswordsActivity, 28f), YueTheme.dp(this@YuePasswordsActivity, 20f), YueTheme.dp(this@YuePasswordsActivity, 28f))
            }
            emptyBox.addView(YueIcons.iconView(this, YueIcons.KEY, palette.textSecondary, 34f, 42f))
            emptyBox.addView(YueTheme.text(this, getString(R.string.passwords_empty), 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YuePasswordsActivity, 10f), 0, 0)
            })
            listCol.addView(emptyBox)
            return
        }

        for (item in items) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(this@YuePasswordsActivity, palette.surface, 14f, palette.isDark)
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 12f))
                setOnClickListener { requestUnlockThenRun(item.id) }
            }
            card.addView(YueIcons.iconView(this, YueIcons.KEY, palette.accent, 19f, 30f))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 10f), 0, 0, 0)
            }
            col.addView(YueTheme.text(this, item.host, 14.5f, palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(YueTheme.text(this, item.username, 12.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(YueIcons.iconView(this, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 16f, 24f))
            listCol.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 8f)
            })
        }
    }

    companion object {
        private const val REQ_CONFIRM_DEVICE = 4901
    }
}
