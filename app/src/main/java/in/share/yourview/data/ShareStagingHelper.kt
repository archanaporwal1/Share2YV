package `in`.share.yourview.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class StagedFileItem(
    val id: String = UUID.randomUUID().toString(),
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val localFilePath: String,
    val previewSnippet: String? = null
)

object ShareStagingHelper {

    private const val BUFFER_SIZE = 64 * 1024
    private const val MAX_FILE_NAME_LEN = 140
    private const val STALE_CACHE_AGE_MS = 24L * 60L * 60L * 1000L

    private fun stagedDir(context: Context): File {
        return File(context.cacheDir, "staged_uploads").apply { mkdirs() }
    }

    /**
     * Removes orphaned temporary upload/capture files older than 24 hours so app cache stays lean.
     */
    suspend fun cleanupStaleCache(context: Context) = withContext(Dispatchers.IO) {
        val cutoff = System.currentTimeMillis() - STALE_CACHE_AGE_MS
        listOf(
            File(context.cacheDir, "staged_uploads"),
            File(context.cacheDir, "wa_blobs")
        ).forEach { dir ->
            if (!dir.exists() || !dir.isDirectory) return@forEach
            dir.listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() < cutoff) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    /**
     * Copies a content:// or file:// URI into app-private staged cache immediately
     * so WorkManager has durable access even after external Share Sheet URI grants expire.
     */
    suspend fun stageUri(context: Context, uri: Uri): StagedFileItem? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val resolvedName = resolveDisplayName(context, uri)
        val mimeType = resolver.getType(uri)
            ?: inferMimeType(resolvedName)
            ?: "application/octet-stream"

        val safeName = sanitizeFileName(resolvedName)
        val destFile = File(stagedDir(context), "${UUID.randomUUID()}_$safeName")

        runCatching {
            resolver.openInputStream(uri)?.use { input ->
                BufferedOutputStream(FileOutputStream(destFile), BUFFER_SIZE).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            } ?: return@withContext null

            val actualSize = destFile.length().coerceAtLeast(resolveDeclaredSize(context, uri))
            StagedFileItem(
                displayName = safeName,
                mimeType = mimeType,
                sizeBytes = actualSize,
                localFilePath = destFile.absolutePath
            )
        }.getOrElse {
            destFile.delete()
            null
        }
    }

    suspend fun stageTextNote(context: Context, rawText: String): StagedFileItem = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "yv_note_$stamp.txt"
        val destFile = File(stagedDir(context), "${UUID.randomUUID()}_$fileName")
        val bytes = rawText.toByteArray(Charsets.UTF_8)
        destFile.writeBytes(bytes)
        val snippet = rawText.trim().replace('\n', ' ').take(120)
        StagedFileItem(
            displayName = fileName,
            mimeType = "text/plain",
            sizeBytes = bytes.size.toLong(),
            localFilePath = destFile.absolutePath,
            previewSnippet = snippet
        )
    }

    suspend fun bundleAsZip(
        context: Context,
        items: List<StagedFileItem>
    ): StagedFileItem = withContext(Dispatchers.IO) {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val zipName = "share2yv_bundle_$stamp.zip"
        val zipFile = File(stagedDir(context), "${UUID.randomUUID()}_$zipName")
        val usedEntryNames = HashSet<String>()
        val buffer = ByteArray(BUFFER_SIZE)

        runCatching {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(zipFile), BUFFER_SIZE)).use { zos ->
                for (item in items) {
                    val srcFile = File(item.localFilePath)
                    if (!srcFile.exists()) continue

                    val uniqueName = deduplicateName(item.displayName, usedEntryNames)
                    usedEntryNames.add(uniqueName)

                    zos.putNextEntry(ZipEntry(uniqueName))
                    BufferedInputStream(FileInputStream(srcFile), BUFFER_SIZE).use { bis ->
                        var count: Int
                        while (bis.read(buffer).also { count = it } != -1) {
                            zos.write(buffer, 0, count)
                        }
                    }
                    zos.closeEntry()
                }
                zos.finish()
            }

            if (usedEntryNames.isEmpty()) {
                error("No readable files available to bundle")
            }
        }.onFailure {
            zipFile.delete()
        }.getOrThrow()

        // Remove individual temp files once safely archived
        items.forEach { runCatching { File(it.localFilePath).delete() } }

        StagedFileItem(
            displayName = zipName,
            mimeType = "application/zip",
            sizeBytes = zipFile.length(),
            localFilePath = zipFile.absolutePath
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        if (uri.scheme == "file") {
            return uri.lastPathSegment ?: "shared_file"
        }
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) {
                            val name = cursor.getString(idx)
                            if (!name.isNullOrBlank()) return name
                        }
                    }
                }
        }
        val ext = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val fallbackBase = uri.lastPathSegment?.substringAfterLast('/') ?: "shared_item"
        return if (ext != null && !fallbackBase.contains('.')) "$fallbackBase.$ext" else fallbackBase
    }

    private fun resolveDeclaredSize(context: Context, uri: Uri): Long {
        if (uri.scheme == "file") {
            return uri.path?.let { File(it).length() } ?: 0L
        }
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (idx >= 0 && !cursor.isNull(idx)) {
                            return cursor.getLong(idx)
                        }
                    }
                }
        }
        return 0L
    }

    private fun inferMimeType(fileName: String): String? {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.US)
        if (ext.isBlank()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }

    fun sanitizeFileName(raw: String): String {
        val cleaned = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { "shared_file" }
        if (cleaned.length <= MAX_FILE_NAME_LEN) return cleaned
        val dot = cleaned.lastIndexOf('.')
        return if (dot > 0 && cleaned.length - dot <= 12) {
            val ext = cleaned.substring(dot)
            val stemLen = (MAX_FILE_NAME_LEN - ext.length).coerceAtLeast(1)
            cleaned.substring(0, stemLen) + ext
        } else {
            cleaned.take(MAX_FILE_NAME_LEN)
        }
    }

    private fun deduplicateName(name: String, used: Set<String>): String {
        if (name !in used) return name
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var counter = 2
        while (true) {
            val candidate = "${stem}_$counter$ext"
            if (candidate !in used) return candidate
            counter++
        }
    }
}
