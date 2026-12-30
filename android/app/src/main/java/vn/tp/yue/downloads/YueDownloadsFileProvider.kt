package vn.tp.yue.downloads

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * Hardened non-exported ContentProvider serving app-private downloaded files on API 24-28.
 * Enforces strict canonical-path containment inside `filesDir/downloads` (zero path traversal) and read-only access.
 */
class YueDownloadsFileProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    private fun resolveSafeFile(uri: Uri): File? {
        val ctx = context ?: return null
        if (uri.authority != AUTHORITY) return null
        val segs = uri.pathSegments ?: return null
        val (subDir, fileName) = when (segs.size) {
            1 -> "downloads" to segs[0]
            2 -> if (segs[0] == "ota" || segs[0] == "downloads") segs[0] to segs[1] else return null
            else -> return null
        }
        if (fileName.isEmpty() || fileName.contains('/') || fileName.contains('\\') ||
            fileName == ".." || fileName.contains("../") || fileName.contains("..\\")
        ) return null
        val baseDir = File(ctx.filesDir, subDir).canonicalFile
        val target = File(baseDir, fileName).canonicalFile
        if (!target.path.startsWith(baseDir.path + File.separator)) return null
        return target
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") throw SecurityException("Read-only provider")
        val f = resolveSafeFile(uri) ?: throw FileNotFoundException("Invalid URI")
        if (!f.isFile) throw FileNotFoundException("Missing file")
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val f = resolveSafeFile(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols, 1)
        val row = cols.map { col ->
            when (col) {
                OpenableColumns.DISPLAY_NAME -> f.name
                OpenableColumns.SIZE -> f.length()
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun getType(uri: Uri): String {
        val f = resolveSafeFile(uri) ?: return "application/octet-stream"
        val lower = f.name.lowercase()
        return when {
            lower.endsWith(".mp4") -> "video/mp4"
            lower.endsWith(".ts") -> "video/mp2t"
            lower.endsWith(".mp3") -> "audio/mpeg"
            lower.endsWith(".m4a") -> "audio/mp4"
            lower.endsWith(".pdf") -> "application/pdf"
            lower.endsWith(".jpg") || lower.endsWith(".jpeg") -> "image/jpeg"
            lower.endsWith(".png") -> "image/png"
            lower.endsWith(".webp") -> "image/webp"
            lower.endsWith(".apk") -> "application/vnd.android.package-archive"
            lower.endsWith(".apks") -> "application/vnd.apks"
            lower.endsWith(".apkm") -> "application/vnd.apkm"
            lower.endsWith(".xapk") -> "application/vnd.xapk"
            lower.endsWith(".apkb") -> "application/vnd.apkb"
            lower.endsWith(".apkx") -> "application/vnd.apkx"
            else -> {
                val ext = lower.substringAfterLast('.', "")
                YueFileType.mimeForName(f.name)
                    ?: if (ext.isNotEmpty()) MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
                    else "application/octet-stream"
            }
        }
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        const val AUTHORITY = "vn.tp.yue.downloadsprovider"

        fun uriForFile(ctx: Context, file: File): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath(file.name)
                .build()

        fun uriForOtaFile(file: File): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(AUTHORITY)
                .appendPath("ota")
                .appendPath(file.name)
                .build()
    }
}
