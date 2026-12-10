package vn.tp.yue.userscripts

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme
import java.net.HttpURLConnection
import java.net.URL

class YueUserscriptsActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var rootCol: LinearLayout
    private lateinit var listCol: LinearLayout

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
            setPadding(YueTheme.dp(this@YueUserscriptsActivity, 6f), YueTheme.dp(this@YueUserscriptsActivity, 6f), YueTheme.dp(this@YueUserscriptsActivity, 8f), YueTheme.dp(this@YueUserscriptsActivity, 6f))
        }
        fun topBtn(icon: String, desc: String, onClick: () -> Unit): ImageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = desc
            setImageDrawable(YueIcons.stroke(this@YueUserscriptsActivity, icon, palette.textPrimary, 20f))
            background = YueTheme.ripple(this@YueUserscriptsActivity, 0, 18f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueUserscriptsActivity, 42f), YueTheme.dp(this@YueUserscriptsActivity, 42f))
            setOnClickListener { onClick() }
        }
        topBar.addView(topBtn(YueIcons.BACK, getString(R.string.back)) { finish() })
        topBar.addView(YueTheme.text(this, getString(R.string.extensions_title), 17f, palette.textPrimary, medium = true).apply {
            setPadding(YueTheme.dp(this@YueUserscriptsActivity, 6f), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(topBtn(YueIcons.IMPORT, getString(R.string.import_file)) { openFilePicker() })
        topBar.addView(topBtn(YueIcons.PLUS, getString(R.string.extensions_new)) { showEditorDialog(null) })
        rootCol.addView(topBar)

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(this@YueUserscriptsActivity, 14f), YueTheme.dp(this@YueUserscriptsActivity, 12f), YueTheme.dp(this@YueUserscriptsActivity, 14f), YueTheme.dp(this@YueUserscriptsActivity, 24f))
        }
        val scroll = ScrollView(this).apply {
            addView(listCol, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
        rootCol.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootCol)
        reloadList()
    }

    private fun openFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQ_PICK_SCRIPT)
        } catch (_: Exception) {
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_SCRIPT && resultCode == RESULT_OK) {
            val uri: Uri = data?.data ?: return
            val raw = runCatching {
                contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
            }.getOrDefault("")
            if (raw.isBlank()) {
                Toast.makeText(this, getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
                return
            }
            saveRawScript(raw, existingId = 0L, sourceUrl = uri.lastPathSegment ?: "")
        }
    }

    private fun saveRawScript(rawCode: String, existingId: Long, sourceUrl: String = "") {
        val meta = YueNative.parseUserscriptMeta(rawCode)
            ?: YueNative.UserscriptMeta("Custom Script", "1.0", "", false, "", "", "")
        val entry = YuePrefsClient.UserscriptEntry(
            id = existingId,
            name = meta.name.ifBlank { "Custom Script" },
            version = meta.version.ifBlank { "1.0" },
            description = meta.description,
            matchRules = meta.matches.ifBlank { if (meta.includes.isBlank()) "*://*/*" else "" },
            includeRules = meta.includes,
            excludeRules = meta.excludes,
            runAt = if (meta.runAtStart) "document-start" else "document-end",
            code = rawCode,
            sourceUrl = sourceUrl,
            enabled = true
        )
        YuePrefsClient.saveUserscript(this, entry)
        YueUserscriptEngine.invalidate()
        Toast.makeText(this, getString(R.string.extensions_saved, entry.name), Toast.LENGTH_SHORT).show()
        reloadList()
    }

    private fun reloadList() {
        listCol.removeAllViews()
        val bannerCard = LinearLayout(this).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueUserscriptsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueUserscriptsActivity, 10f)
            }
            addView(View(this@YueUserscriptsActivity).apply {
                background = YueIllustrations.heroIllustration(this@YueUserscriptsActivity, YueIllustrations.HeroType.EXTENSIONS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueUserscriptsActivity, 104f)))
        }
        listCol.addView(bannerCard)
        listCol.addView(YueTheme.text(this, getString(R.string.extensions_desc), 12.5f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(this@YueUserscriptsActivity, 4f), 0, 0, YueTheme.dp(this@YueUserscriptsActivity, 12f))
        })
        val items = YuePrefsClient.loadUserscripts(this)
        if (items.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = YueTheme.rounded(palette.surface, 16f, this@YueUserscriptsActivity)
                setPadding(YueTheme.dp(this@YueUserscriptsActivity, 20f), YueTheme.dp(this@YueUserscriptsActivity, 28f), YueTheme.dp(this@YueUserscriptsActivity, 20f), YueTheme.dp(this@YueUserscriptsActivity, 28f))
            }
            emptyBox.addView(YueIcons.iconView(this, YueIcons.CODE_SCRIPT, palette.textSecondary, 36f, 44f))
            emptyBox.addView(YueTheme.text(this, getString(R.string.extensions_empty), 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YueUserscriptsActivity, 10f), 0, 0)
            })
            listCol.addView(emptyBox)
            return
        }

        for (item in items) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = YueTheme.rounded(palette.surface, 14f, this@YueUserscriptsActivity)
                setPadding(YueTheme.dp(this@YueUserscriptsActivity, 14f), YueTheme.dp(this@YueUserscriptsActivity, 12f), YueTheme.dp(this@YueUserscriptsActivity, 12f), YueTheme.dp(this@YueUserscriptsActivity, 12f))
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            titleCol.addView(YueTheme.text(this, "${item.name}  v${item.version}", 14.5f, palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            val patternPreview = item.matchRules.lines().firstOrNull { it.isNotBlank() } ?: item.includeRules.lines().firstOrNull { it.isNotBlank() } ?: "*://*/*"
            titleCol.addView(YueTheme.text(this, item.description.ifBlank { patternPreview }, 12f, palette.textSecondary).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
            top.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val sw = Switch(this).apply {
                isChecked = item.enabled
                setOnCheckedChangeListener { _, checked ->
                    YuePrefsClient.toggleUserscript(this@YueUserscriptsActivity, item.id, checked)
                    YueUserscriptEngine.invalidate()
                }
            }
            top.addView(sw)
            card.addView(top)

            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, YueTheme.dp(this@YueUserscriptsActivity, 6f), 0, 0)
            }
            fun pill(label: String, color: Int, onClick: () -> Unit): android.widget.TextView =
                YueTheme.text(this, label, 12f, color, medium = true).apply {
                    background = YueTheme.ripple(this@YueUserscriptsActivity, palette.pillBg, 10f, palette.isDark)
                    setPadding(YueTheme.dp(this@YueUserscriptsActivity, 12f), YueTheme.dp(this@YueUserscriptsActivity, 5f), YueTheme.dp(this@YueUserscriptsActivity, 12f), YueTheme.dp(this@YueUserscriptsActivity, 5f))
                    setOnClickListener { onClick() }
                }
            actions.addView(pill(getString(R.string.edit), palette.textPrimary) { showEditorDialog(item) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = YueTheme.dp(this@YueUserscriptsActivity, 8f)
            })
            actions.addView(pill(getString(R.string.delete), palette.danger) {
                YuePrefsClient.deleteUserscript(this, item.id)
                YueUserscriptEngine.invalidate()
                reloadList()
            })
            card.addView(actions)
            listCol.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueUserscriptsActivity, 10f)
            })
        }
    }

    private fun showEditorDialog(existing: YuePrefsClient.UserscriptEntry?) {
        val sample = existing?.code ?: """
            // ==UserScript==
            // @name        My Extension
            // @version     1.0
            // @match       https://*/*
            // @run-at      document-end
            // ==/UserScript==
            (function() {
              // code
            })();
        """.trimIndent()
        val et = YueDialogs.styledEditText(
            this,
            palette,
            hint = "",
            initialValue = sample,
            singleLine = false,
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ).apply {
            minLines = 10
            maxLines = 16
            textSize = 12.5f
            gravity = Gravity.TOP or Gravity.START
        }
        YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = getString(if (existing == null) R.string.extensions_new else R.string.edit),
            iconPath = YueIcons.CODE_SCRIPT,
            body = et,
            actions = listOf(
                YueDialogs.DialogAction(getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(getString(R.string.save), YueDialogs.ActionRole.PRIMARY) {
                    val raw = et.text?.toString() ?: ""
                    if (raw.isNotBlank()) saveRawScript(raw, existing?.id ?: 0L, existing?.sourceUrl ?: "")
                }
            )
        )
    }

    companion object {
        private const val REQ_PICK_SCRIPT = 4801

        fun promptInstallFromUrl(activity: Activity, scriptUrl: String, scope: CoroutineScope) {
            Toast.makeText(activity, activity.getString(R.string.loading), Toast.LENGTH_SHORT).show()
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        val conn = (URL(scriptUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 8000
                            readTimeout = 8000
                        }
                        conn.inputStream.bufferedReader().use { it.readText() }.take(512_000)
                    }.getOrDefault("")
                }
                if (raw.isBlank() || activity.isFinishing || activity.isDestroyed) {
                    Toast.makeText(activity, activity.getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
                    return@launch
                }
                val meta = YueNative.parseUserscriptMeta(raw)
                    ?: YueNative.UserscriptMeta("Extension", "1.0", "", false, "", "", "")
                val title = meta.name.ifBlank { Uri.parse(scriptUrl).lastPathSegment ?: "Extension" }
                YueDialogs.showConfirm(
                    ctx = activity,
                    title = activity.getString(R.string.extensions_install_title),
                    message = activity.getString(R.string.extensions_install_body, title, meta.version, meta.description.ifBlank { scriptUrl }),
                    positiveText = activity.getString(R.string.install_now),
                    negativeText = activity.getString(R.string.cancel),
                    iconPath = YueIcons.CODE_SCRIPT,
                    onPositive = {
                        val entry = YuePrefsClient.UserscriptEntry(
                            name = title,
                            version = meta.version.ifBlank { "1.0" },
                            description = meta.description,
                            matchRules = meta.matches.ifBlank { if (meta.includes.isBlank()) "*://*/*" else "" },
                            includeRules = meta.includes,
                            excludeRules = meta.excludes,
                            runAt = if (meta.runAtStart) "document-start" else "document-end",
                            code = raw,
                            sourceUrl = scriptUrl,
                            enabled = true
                        )
                        YuePrefsClient.saveUserscript(activity, entry)
                        YueUserscriptEngine.invalidate()
                        Toast.makeText(activity, activity.getString(R.string.extensions_saved, title), Toast.LENGTH_SHORT).show()
                    }
                )
            }
        }
    }
}
