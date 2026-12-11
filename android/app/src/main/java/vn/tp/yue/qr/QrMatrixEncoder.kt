package vn.tp.yue.qr

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import vn.tp.yue.R
import vn.tp.yue.ui.YueTheme
import java.io.File
import java.io.FileOutputStream

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code matrix generator (Byte mode, Versions 1-12, ECC Level L).
 * Zero third-party dependencies (~2 KiB DEX) with hardware-crisp bitmap rendering & PNG share/save.
 */
object QrMatrixEncoder {

    private data class VersionSpec(
        val version: Int,
        val size: Int,
        val totalCodewords: Int,
        val ecPerBlock: Int,
        val b1Count: Int,
        val b1Data: Int,
        val b2Count: Int,
        val b2Data: Int,
        val alignment: IntArray,
        val remainderBits: Int
    ) {
        val totalDataCodewords: Int get() = b1Count * b1Data + b2Count * b2Data
        val maxBytePayload: Int
            get() {
                val countBits = if (version <= 9) 8 else 16
                return (totalDataCodewords * 8 - 4 - countBits) / 8
            }
    }

    private val VERSIONS = arrayOf(
        VersionSpec(1, 21, 26, 7, 1, 19, 0, 0, intArrayOf(), 0),
        VersionSpec(2, 25, 44, 10, 1, 34, 0, 0, intArrayOf(6, 18), 7),
        VersionSpec(3, 29, 70, 15, 1, 55, 0, 0, intArrayOf(6, 22), 7),
        VersionSpec(4, 33, 100, 20, 1, 80, 0, 0, intArrayOf(6, 26), 7),
        VersionSpec(5, 37, 134, 26, 1, 108, 0, 0, intArrayOf(6, 30), 7),
        VersionSpec(6, 41, 172, 18, 2, 68, 0, 0, intArrayOf(6, 34), 7),
        VersionSpec(7, 45, 196, 20, 2, 78, 0, 0, intArrayOf(6, 22, 38), 0),
        VersionSpec(8, 49, 242, 24, 2, 97, 0, 0, intArrayOf(6, 24, 42), 0),
        VersionSpec(9, 53, 292, 30, 2, 116, 0, 0, intArrayOf(6, 26, 46), 0),
        VersionSpec(10, 57, 346, 18, 2, 68, 2, 69, intArrayOf(6, 28, 50), 0),
        VersionSpec(11, 61, 404, 20, 4, 81, 0, 0, intArrayOf(6, 30, 54), 0),
        VersionSpec(12, 65, 466, 24, 2, 92, 2, 93, intArrayOf(6, 32, 58), 0)
    )

    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if ((x and 0x100) != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    private fun gfMul(a: Int, b: Int): Int {
        if (a == 0 || b == 0) return 0
        return GF_EXP[GF_LOG[a] + GF_LOG[b]]
    }

    private fun rsGeneratorPoly(ecCount: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until ecCount) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    private fun rsEncode(data: ByteArray, ecCount: Int): ByteArray {
        val gen = rsGeneratorPoly(ecCount)
        val res = IntArray(ecCount)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor res[0]
            System.arraycopy(res, 1, res, 0, ecCount - 1)
            res[ecCount - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecCount) {
                    res[j] = res[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return ByteArray(ecCount) { res[it].toByte() }
    }

    fun encode(text: String): Array<BooleanArray> {
        var payload = text.toByteArray(Charsets.UTF_8)
        val maxCap = VERSIONS.last().maxBytePayload
        if (payload.size > maxCap) {
            var end = maxCap
            // Step back across UTF-8 continuation bytes (10xxxxxx) so multi-byte characters stay valid
            while (end > 0 && (payload[end].toInt() and 0xC0) == 0x80) {
                end--
            }
            payload = payload.copyOf(end)
        }
        val spec = VERSIONS.first { payload.size <= it.maxBytePayload }
        val bitBuf = ArrayList<Int>(spec.totalDataCodewords * 8)

        fun pushBits(value: Int, count: Int) {
            for (i in (count - 1) downTo 0) {
                bitBuf.add((value ushr i) and 1)
            }
        }

        // Byte mode indicator (0100) + character count
        pushBits(0b0100, 4)
        pushBits(payload.size, if (spec.version <= 9) 8 else 16)
        for (b in payload) {
            pushBits(b.toInt() and 0xFF, 8)
        }
        val maxDataBits = spec.totalDataCodewords * 8
        val termLen = minOf(4, maxDataBits - bitBuf.size)
        pushBits(0, termLen)
        while (bitBuf.size % 8 != 0) bitBuf.add(0)
        var padByte = 0xEC
        while (bitBuf.size < maxDataBits) {
            pushBits(padByte, 8)
            padByte = if (padByte == 0xEC) 0x11 else 0xEC
        }

        val dataBytes = ByteArray(spec.totalDataCodewords) { idx ->
            var v = 0
            for (b in 0 until 8) {
                v = (v shl 1) or bitBuf[idx * 8 + b]
            }
            v.toByte()
        }

        val dataBlocks = ArrayList<ByteArray>()
        val ecBlocks = ArrayList<ByteArray>()
        var offset = 0
        repeat(spec.b1Count) {
            val blk = dataBytes.copyOfRange(offset, offset + spec.b1Data)
            offset += spec.b1Data
            dataBlocks.add(blk)
            ecBlocks.add(rsEncode(blk, spec.ecPerBlock))
        }
        repeat(spec.b2Count) {
            val blk = dataBytes.copyOfRange(offset, offset + spec.b2Data)
            offset += spec.b2Data
            dataBlocks.add(blk)
            ecBlocks.add(rsEncode(blk, spec.ecPerBlock))
        }

        val finalBits = ArrayList<Int>(spec.totalCodewords * 8 + spec.remainderBits)
        val maxDataLen = maxOf(spec.b1Data, spec.b2Data)
        for (i in 0 until maxDataLen) {
            for (blk in dataBlocks) {
                if (i < blk.size) {
                    val v = blk[i].toInt() and 0xFF
                    for (bit in 7 downTo 0) finalBits.add((v ushr bit) and 1)
                }
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ec in ecBlocks) {
                val v = ec[i].toInt() and 0xFF
                for (bit in 7 downTo 0) finalBits.add((v ushr bit) and 1)
            }
        }
        repeat(spec.remainderBits) { finalBits.add(0) }

        val n = spec.size
        val baseModules = Array(n) { BooleanArray(n) }
        val isFunction = Array(n) { BooleanArray(n) }

        fun setFunc(r: Int, c: Int, dark: Boolean) {
            baseModules[r][c] = dark
            isFunction[r][c] = true
        }

        fun drawFinder(top: Int, left: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = top + dr
                    val c = left + dc
                    if (r !in 0 until n || c !in 0 until n) continue
                    val dist = maxOf(kotlin.math.abs(dr - 3), kotlin.math.abs(dc - 3))
                    val dark = dr in 0..6 && dc in 0..6 && (dist == 0 || dist == 1 || dist == 3)
                    setFunc(r, c, dark)
                }
            }
        }

        drawFinder(0, 0)
        drawFinder(0, n - 7)
        drawFinder(n - 7, 0)

        // Timing patterns
        for (i in 8 until n - 8) {
            val dark = (i % 2 == 0)
            if (!isFunction[6][i]) setFunc(6, i, dark)
            if (!isFunction[i][6]) setFunc(i, 6, dark)
        }

        // Alignment patterns
        val align = spec.alignment
        for (rCenter in align) {
            for (cCenter in align) {
                if (isFunction[rCenter][cCenter]) continue
                for (dr in -2..2) {
                    for (dc in -2..2) {
                        val dist = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc))
                        setFunc(rCenter + dr, cCenter + dc, dist != 1)
                    }
                }
            }
        }

        // Reserve format info strips + dark module
        setFunc(n - 8, 8, true)
        for (i in 0..8) {
            if (i != 6) {
                isFunction[8][i] = true
                isFunction[i][8] = true
            }
        }
        for (i in 0 until 8) {
            isFunction[8][n - 1 - i] = true
        }
        for (i in 0 until 7) {
            isFunction[n - 1 - i][8] = true
        }

        // Version info for >= 7
        if (spec.version >= 7) {
            var rem = spec.version shl 12
            for (shift in 5 downTo 0) {
                if ((rem and (1 shl (shift + 12))) != 0) {
                    rem = rem xor (0x1F25 shl shift)
                }
            }
            val verBits = (spec.version shl 12) or rem
            for (i in 0 until 18) {
                val bit = ((verBits ushr i) and 1) == 1
                val a = n - 11 + (i % 3)
                val b = i / 3
                setFunc(a, b, bit)
                setFunc(b, a, bit)
            }
        }

        // Place data bits in zigzag
        var bitIdx = 0
        var up = true
        var right = n - 1
        while (right >= 1) {
            if (right == 6) right--
            for (step in 0 until n) {
                val r = if (up) (n - 1 - step) else step
                for (dc in 0..1) {
                    val c = right - dc
                    if (!isFunction[r][c] && bitIdx < finalBits.size) {
                        baseModules[r][c] = finalBits[bitIdx++] == 1
                    }
                }
            }
            up = !up
            right -= 2
        }

        // Evaluate all 8 masks and pick lowest penalty
        var bestMask = 0
        var bestScore = Int.MAX_VALUE
        var bestGrid = baseModules
        for (mask in 0 until 8) {
            val candidate = Array(n) { r ->
                BooleanArray(n) { c ->
                    if (isFunction[r][c]) {
                        baseModules[r][c]
                    } else {
                        val invert = when (mask) {
                            0 -> (r + c) % 2 == 0
                            1 -> r % 2 == 0
                            2 -> c % 3 == 0
                            3 -> (r + c) % 3 == 0
                            4 -> (r / 2 + c / 3) % 2 == 0
                            5 -> (r * c) % 2 + (r * c) % 3 == 0
                            6 -> ((r * c) % 2 + (r * c) % 3) % 2 == 0
                            else -> ((r + c) % 2 + (r * c) % 3) % 2 == 0
                        }
                        if (invert) !baseModules[r][c] else baseModules[r][c]
                    }
                }
            }
            applyFormatBits(candidate, mask, n)
            val score = penaltyScore(candidate, n)
            if (score < bestScore) {
                bestScore = score
                bestMask = mask
                bestGrid = candidate
            }
        }
        applyFormatBits(bestGrid, bestMask, n)
        return bestGrid
    }

    private fun applyFormatBits(grid: Array<BooleanArray>, mask: Int, n: Int) {
        // ECC Level L = 0b01
        val data = (0b01 shl 3) or mask
        var rem = data shl 10
        for (shift in 4 downTo 0) {
            if ((rem and (1 shl (shift + 10))) != 0) {
                rem = rem xor (0x537 shl shift)
            }
        }
        val bits = ((data shl 10) or rem) xor 0x5412
        for (i in 0 until 6) {
            grid[8][i] = ((bits ushr i) and 1) == 1
        }
        grid[8][7] = ((bits ushr 6) and 1) == 1
        grid[8][8] = ((bits ushr 7) and 1) == 1
        grid[7][8] = ((bits ushr 8) and 1) == 1
        for (i in 9 until 15) {
            grid[14 - i][8] = ((bits ushr i) and 1) == 1
        }
        for (i in 0 until 8) {
            grid[n - 1 - i][8] = ((bits ushr i) and 1) == 1
        }
        for (i in 8 until 15) {
            grid[8][n - 15 + i] = ((bits ushr i) and 1) == 1
        }
        grid[n - 8][8] = true
    }

    private fun penaltyScore(grid: Array<BooleanArray>, n: Int): Int {
        var score = 0
        // Rule 1: adjacent runs >= 5
        for (r in 0 until n) {
            var runLen = 1
            var prev = grid[r][0]
            for (c in 1 until n) {
                if (grid[r][c] == prev) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    prev = grid[r][c]
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        for (c in 0 until n) {
            var runLen = 1
            var prev = grid[0][c]
            for (r in 1 until n) {
                if (grid[r][c] == prev) {
                    runLen++
                } else {
                    if (runLen >= 5) score += 3 + (runLen - 5)
                    prev = grid[r][c]
                    runLen = 1
                }
            }
            if (runLen >= 5) score += 3 + (runLen - 5)
        }
        // Rule 2: 2x2 blocks
        for (r in 0 until n - 1) {
            for (c in 0 until n - 1) {
                val color = grid[r][c]
                if (grid[r][c + 1] == color && grid[r + 1][c] == color && grid[r + 1][c + 1] == color) {
                    score += 3
                }
            }
        }
        // Rule 4: dark ratio balance
        var darkCount = 0
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (grid[r][c]) darkCount++
            }
        }
        val pct = (darkCount * 100) / (n * n)
        val dev = kotlin.math.abs(pct - 50) / 5
        score += dev * 10
        return score
    }

    fun renderBitmap(text: String, sizePx: Int = 720, darkColor: Int = Color.BLACK, lightColor: Int = Color.WHITE): Bitmap {
        val grid = encode(text)
        val n = grid.size
        val quiet = 4
        val totalModules = n + quiet * 2
        val scale = maxOf(2, sizePx / totalModules)
        val imgSize = totalModules * scale
        val pixels = IntArray(imgSize * imgSize) { lightColor }
        for (r in 0 until n) {
            for (c in 0 until n) {
                if (!grid[r][c]) continue
                val startY = (r + quiet) * scale
                val startX = (c + quiet) * scale
                for (dy in 0 until scale) {
                    val rowOff = (startY + dy) * imgSize + startX
                    for (dx in 0 until scale) {
                        pixels[rowOff + dx] = darkColor
                    }
                }
            }
        }
        return Bitmap.createBitmap(pixels, imgSize, imgSize, Bitmap.Config.ARGB_8888)
    }

    fun showQrDialog(ctx: Context, url: String, title: String, palette: YueTheme.Palette) {
        val bmp = renderBitmap(url, 720, Color.parseColor("#111315"), Color.WHITE)
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        root.addView(YueTheme.text(ctx, url, 12f, palette.textSecondary).apply {
            maxLines = 2
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, YueTheme.dp(ctx, 14f))
        })
        val img = ImageView(ctx).apply {
            setImageBitmap(bmp)
            background = YueTheme.rounded(Color.WHITE, 14f, ctx, palette.divider, 1f)
            setPadding(YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 10f))
            val side = YueTheme.dp(ctx, 220f)
            layoutParams = LinearLayout.LayoutParams(side, side)
        }
        root.addView(img)

        vn.tp.yue.ui.YueDialogs.showStyledDialog(
            ctx = ctx,
            palette = palette,
            title = title.ifEmpty { ctx.getString(R.string.qr_share_title) },
            iconPath = vn.tp.yue.ui.YueIcons.QR,
            body = root,
            actions = listOf(
                vn.tp.yue.ui.YueDialogs.DialogAction(ctx.getString(R.string.save_png), vn.tp.yue.ui.YueDialogs.ActionRole.SECONDARY) {
                    saveQrPng(ctx, bmp)
                },
                vn.tp.yue.ui.YueDialogs.DialogAction(ctx.getString(R.string.share_link), vn.tp.yue.ui.YueDialogs.ActionRole.PRIMARY) {
                    shareQrPng(ctx, bmp, title)
                }
            )
        )
    }

    private fun saveQrPng(ctx: Context, bmp: Bitmap) {
        val appCtx = ctx.applicationContext
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
        Thread {
            val filename = "yue_qr_${System.currentTimeMillis()}.png"
            val ok = runCatching {
                if (Build.VERSION.SDK_INT >= 29) {
                    val cv = ContentValues().apply {
                        put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Yue")
                    }
                    val uri = appCtx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                        ?: return@runCatching false
                    val out = appCtx.contentResolver.openOutputStream(uri) ?: run {
                        runCatching { appCtx.contentResolver.delete(uri, null, null) }
                        return@runCatching false
                    }
                    out.use { copy.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    true
                } else {
                    @Suppress("DEPRECATION")
                    val pubDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Yue")
                    val targetDir = if (pubDir.exists() || pubDir.mkdirs()) pubDir else File(appCtx.filesDir, "downloads").apply { mkdirs() }
                    val f = File(targetDir, filename)
                    FileOutputStream(f).use { copy.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    true
                }
            }.getOrDefault(false)
            copy.recycle()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                Toast.makeText(
                    appCtx,
                    appCtx.getString(if (ok) R.string.saved_image_ok else R.string.export_failed),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    private fun shareQrPng(ctx: Context, bmp: Bitmap, title: String) {
        val appCtx = ctx.applicationContext
        val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
        Thread {
            val uri = runCatching {
                val dir = File(appCtx.filesDir, "downloads").apply { mkdirs() }
                val f = File(dir, "yue_qr_share.png")
                FileOutputStream(f).use { copy.compress(Bitmap.CompressFormat.PNG, 100, it) }
                vn.tp.yue.downloads.YueDownloadsFileProvider.uriForFile(appCtx, f)
            }.getOrNull()
            copy.recycle()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (uri == null) {
                    Toast.makeText(appCtx, appCtx.getString(R.string.export_failed), Toast.LENGTH_SHORT).show()
                    return@post
                }
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    if (title.isNotEmpty()) putExtra(Intent.EXTRA_SUBJECT, title)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runCatching {
                    ctx.startActivity(Intent.createChooser(share, ctx.getString(R.string.share_link)))
                }
            }
        }.start()
    }
}
