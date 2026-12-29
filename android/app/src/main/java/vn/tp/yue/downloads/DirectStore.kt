package vn.tp.yue.downloads

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.RandomAccessFile

/**
 * Downloads written straight into the shared Download folder (Android 11+).
 *
 * The file is created as a hidden "pending" MediaStore item and written through its real path,
 * so a finished download is only made visible, never copied: a 2 GB file needs 2 GB free, not 4.
 * Anything that fails here falls back to the app-private .part file and the old copy at the end.
 */
object DirectStore {

    private const val TAG = "YueDirect"
    private const val KEEP_PENDING_MS = 30L * 24 * 3600 * 1000

    fun supported(): Boolean = Build.VERSION.SDK_INT >= 30

    /** True when [file] is a direct download in shared storage rather than an app-private .part. */
    fun isDirect(ctx: Context, file: File): Boolean =
        !file.absolutePath.startsWith(ctx.applicationContext.filesDir.absolutePath)

    /**
     * Creates the hidden item and returns its path, or null when the device cannot do it.
     * The path is checked for random-access writes before it is handed out.
     */
    fun create(ctx: Context, name: String, mime: String): File? {
        if (!supported()) return null
        val resolver = ctx.contentResolver
        val cv = ContentValues().apply {
            val safeName = DownloadCoordinator.sanitizeFileName(name)
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, YueFileType.resolveMime(safeName, mime))
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.Downloads.IS_PENDING, 1)
            // Pending items are cleared after a week by default; a paused download may wait longer.
            put(MediaStore.MediaColumns.DATE_EXPIRES, (System.currentTimeMillis() + KEEP_PENDING_MS) / 1000)
        }
        val uri = runCatching { resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) }
            .onFailure { android.util.Log.w(TAG, "insert failed", it) }.getOrNull() ?: return null
        // The row exists but the file does not until it is opened once through the provider;
        // opening the path first fails with EEXIST.
        runCatching { resolver.openFileDescriptor(uri, "rw")?.close() }
            .onFailure { android.util.Log.w(TAG, "open via provider failed", it) }
        val path = pathOf(ctx, uri)
        val file = path?.let { File(it) }
        val writable = file != null && runCatching {
            RandomAccessFile(file, "rw").use { it.length() }
            true
        }.onFailure { android.util.Log.w(TAG, "not writable: $path", it) }.getOrDefault(false)
        if (!writable) {
            if (file == null) android.util.Log.w(TAG, "no path for $uri")
            runCatching { resolver.delete(uri, null, null) }
            return null
        }
        return file
    }

    /** Makes the finished file visible (applying sniffed name/MIME atomically). Returns its uri, size and final name. */
    fun publish(ctx: Context, file: File, desiredName: String = file.name, desiredMime: String = ""): Triple<Uri, Long, String>? {
        val resolver = ctx.contentResolver
        val uri = uriOf(ctx, file) ?: return null
        val size = file.length()
        val safeName = DownloadCoordinator.sanitizeFileName(desiredName.ifBlank { file.name })
        val effMime = YueFileType.resolveMime(safeName, desiredMime)
        val wantsRename = safeName.isNotBlank() && safeName != file.name
        var ok = runCatching {
            resolver.update(uri, ContentValues().apply {
                if (wantsRename) put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                if (effMime.isNotBlank()) put(MediaStore.Downloads.MIME_TYPE, effMime)
                put(MediaStore.Downloads.IS_PENDING, 0)
                putNull(MediaStore.MediaColumns.DATE_EXPIRES)
            }, null, null) > 0
        }.getOrDefault(false)
        if (!ok && wantsRename) {
            ok = runCatching {
                resolver.update(uri, ContentValues().apply {
                    if (effMime.isNotBlank()) put(MediaStore.Downloads.MIME_TYPE, effMime)
                    put(MediaStore.Downloads.IS_PENDING, 0)
                    putNull(MediaStore.MediaColumns.DATE_EXPIRES)
                }, null, null) > 0
            }.getOrDefault(false)
        }
        if (!ok) return null
        // A clashing name is changed by the system ("name (1).mp4") when the file is published.
        val finalName = runCatching {
            resolver.query(uri, arrayOf(MediaStore.Downloads.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: file.name
        return Triple(uri, size, finalName)
    }

    /** Removes an unfinished direct download, both the file and its hidden item. */
    fun delete(ctx: Context, file: File) {
        val uri = uriOf(ctx, file)
        if (uri != null) runCatching { ctx.contentResolver.delete(uri, null, null) }
        runCatching { file.delete() }
    }

    /**
     * Removes this app's unfinished direct downloads that no download record points at any more,
     * with their segment tables. Run only while no download is running.
     */
    @Suppress("DEPRECATION")
    fun pruneOrphans(ctx: Context, keepPaths: Set<String>) {
        if (!supported()) return
        val resolver = ctx.contentResolver
        val orphans = mutableListOf<Pair<Long, String>>()
        runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA),
                includePending(
                    "${MediaStore.MediaColumns.IS_PENDING} = 1 AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?",
                    arrayOf(ctx.packageName)
                ),
                null
            )?.use { c ->
                while (c.moveToNext()) {
                    val path = c.getString(1) ?: continue
                    if (path !in keepPaths) orphans += c.getLong(0) to path
                }
            }
        }
        for ((id, path) in orphans) {
            runCatching { resolver.delete(ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id), null, null) }
            runCatching { YueDownloadService.metaFileFor(ctx, File(path)).delete() }
        }
        // Segment tables of direct downloads whose file is gone.
        val keepMeta = keepPaths.mapTo(HashSet()) { YueDownloadService.metaFileFor(ctx, File(it)).name }
        DownloadCoordinator.partDir(ctx).listFiles { f -> f.name.startsWith("ms_") && f.name.endsWith(".meta") }
            ?.forEach { if (it.name !in keepMeta) runCatching { it.delete() } }
    }

    @Suppress("DEPRECATION")
    private fun pathOf(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), includePending(null, null), null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.onFailure { android.util.Log.w(TAG, "path query failed", it) }.getOrNull()

    @Suppress("DEPRECATION")
    private fun uriOf(ctx: Context, file: File): Uri? = runCatching {
        ctx.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            includePending("${MediaStore.MediaColumns.DATA} = ?", arrayOf(file.absolutePath)),
            null
        )?.use { c ->
            if (c.moveToFirst()) ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) else null
        }
    }.getOrNull()

    private fun includePending(selection: String?, args: Array<String>?): Bundle = Bundle().apply {
        if (selection != null) putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
        if (args != null) putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
        if (Build.VERSION.SDK_INT >= 30) putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
    }
}
