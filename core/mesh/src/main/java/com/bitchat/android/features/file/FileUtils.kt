package com.bitchat.android.features.file

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.core.content.FileProvider
import com.bitchat.android.model.BitchatMessage
import com.bitchat.android.model.BitchatMessageType
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.*

object FileUtils {

    private const val TAG = "FileUtils"

    /**
     * Save a file from URI to app's file directory with unique filename
     */
    fun saveFileFromUri(
        context: Context,
        uri: Uri,
        originalName: String? = null
    ): String? {
        return try {
            val inputStream = context.contentResolver.openInputStream(uri)
            if (inputStream == null) {
                Log.e(TAG, "❌ Failed to open input stream for URI: $uri")
                return null
            }
            Log.d(TAG, "📂 Opened input stream successfully")

            // Determine file extension
            val extension = originalName?.substringAfterLast(".") ?: "bin"
            val fileName = "file_${System.currentTimeMillis()}.$extension"

            // Create incoming dir if needed
            val incomingDir = File(context.filesDir, "files/incoming").apply {
                if (!exists()) mkdirs()
            }

            val file = File(incomingDir, fileName)

            inputStream.use { input ->
                FileOutputStream(file).use { output ->
                    input.copyTo(output)
                }
            }

            Log.d(TAG, "Saved file to: ${file.absolutePath}")
            file.absolutePath

        } catch (e: Exception) {
            Log.e(TAG, "Failed to save file from URI", e)
            null
        }
    }

    /**
     * Copy file to app's outgoing directory for sending
     */
    fun copyFileForSending(context: Context, uri: Uri, originalName: String? = null): String? {
        var target: File? = null
        return try {
            val inputStream = context.contentResolver.openInputStream(uri)
            if (inputStream == null) {
                Log.e(TAG, "❌ Failed to open input stream for URI: $uri")
                return null
            }
            Log.d(TAG, "📂 Opened input stream successfully")

            // Determine original filename and extension if available
            val displayName = originalName ?: run {
                try {
                    context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIndex = cursor.getColumnIndex(android.provider.MediaStore.MediaColumns.DISPLAY_NAME)
                        if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
                    }
                } catch (_: Exception) { null }
            }
            val extension = displayName?.substringAfterLast('.', missingDelimiterValue = "")?.takeIf { it.isNotBlank() }
                ?: run {
                    // Try mime type to extension
                    val mime = try { context.contentResolver.getType(uri) } catch (_: Exception) { null }
                    android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime) ?: "bin"
                }
            // Preserve original filename (without artificial prefixes), ensure uniqueness
            val baseName = displayName?.substringBeforeLast('.')?.take(64)?.replace(Regex("[^A-Za-z0-9._-]"), "_")
                ?: "file"
            var fileName = if (extension.isNotBlank()) "$baseName.$extension" else baseName

            // Create outgoing dir if needed
            val outgoingDir = File(context.filesDir, "files/outgoing").apply {
                if (!exists()) mkdirs()
            }

            var dest = File(outgoingDir, fileName)
            if (dest.exists()) {
                var idx = 1
                val pureBase = baseName
                val dotExt = if (extension.isNotBlank()) ".${extension}" else ""
                while (dest.exists() && idx < 1000) {
                    fileName = "$pureBase ($idx)$dotExt"
                    dest = File(outgoingDir, fileName)
                    idx++
                }
            }
            target = dest

            inputStream.use { input ->
                FileOutputStream(dest).use { output ->
                    input.copyTo(output)
                }
            }

            dest.absolutePath

        } catch (e: Exception) {
            runCatching { target?.delete() }
            Log.e(TAG, "Failed to copy file for sending: ${e.javaClass.simpleName}")
            null
        }
    }

    /**
     * Get MIME type for a file based on extension
     */
    fun getMimeTypeFromExtension(fileName: String): String {
        return when (fileName.substringAfterLast(".", "").lowercase()) {
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "txt" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "application/xml"
            "csv" -> "text/csv"
            "html", "htm" -> "text/html"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "svg" -> "image/svg+xml"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "m4a", "aac" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "flac" -> "audio/flac"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp" -> "video/3gpp"
            "mpeg", "mpg" -> "video/mpeg"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            else -> "application/octet-stream"
        }
    }

    /**
     * Format file size for display
     */
    fun formatFileSize(bytes: Long): String {
        val units = arrayOf("B", "KB", "MB", "GB")
        var size = bytes.toDouble()
        var unitIndex = 0
        while (size >= 1024 && unitIndex < units.size - 1) {
            size /= 1024.0
            unitIndex++
        }
        return "%.1f %s".format(size, units[unitIndex])
    }

    /**
     * Check if file is viewable in system viewer
     */
    fun isFileViewable(fileName: String): Boolean {
        val extension = fileName.substringAfterLast(".", "").lowercase()
        return extension in listOf(
            "pdf", "txt", "json", "xml", "html", "htm", "csv",
            "jpg", "jpeg", "png", "gif", "bmp", "webp", "svg"
        )
    }

    /**
     * Save an incoming file packet to app storage and return absolute path.
     * Mirrors existing behavior used in MessageHandler (preserves names and folders).
     */
    fun saveIncomingFile(
        context: Context,
        file: com.bitchat.android.model.BitchatFilePacket
    ): String {
        val lowerMime = file.mimeType.lowercase()
        val isImage = lowerMime.startsWith("image/")
        // FIX: Use cacheDir instead of filesDir to prevent storage exhaustion attacks (Issue #592)
        // Files in cacheDir are eligible for automatic system cleanup when space is low
        val baseDir = context.cacheDir
        val subdir = if (isImage) "images/incoming" else "files/incoming"
        val dir = java.io.File(baseDir, subdir).apply { mkdirs() }

        fun extFromMime(m: String): String = when (m.lowercase()) {
            "image/jpeg", "image/jpg" -> ".jpg"
            "image/png" -> ".png"
            "image/webp" -> ".webp"
            "image/heic" -> ".heic"
            "image/heif" -> ".heif"
            "video/mp4" -> ".mp4"
            "video/x-matroska" -> ".mkv"
            "video/webm" -> ".webm"
            "video/quicktime" -> ".mov"
            "video/3gpp" -> ".3gp"
            "audio/mp4", "audio/aac", "audio/x-m4a" -> ".m4a"
            "audio/mpeg" -> ".mp3"
            "audio/ogg", "audio/opus" -> ".ogg"
            "audio/wav" -> ".wav"
            "application/pdf" -> ".pdf"
            "text/plain" -> ".txt"
            else -> if (isImage) ".jpg" else ".bin"
        }

        // Prefer transmitted original name; ensure uniqueness to avoid overwrites
        val baseName = (file.fileName.takeIf { it.isNotBlank() }
            ?: (if (isImage) "img" else "file"))
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('.')
            .take(120)
            .ifBlank { if (isImage) "img" else "file" }
        val ext = extFromMime(lowerMime)
        var safeName = if (baseName.contains('.')) baseName else baseName + ext
        val canonicalDir = dir.canonicalFile
        var idx = 1
        while (java.io.File(canonicalDir, safeName).exists() && idx < 1000) {
            val dot = safeName.lastIndexOf('.')
            safeName = if (dot > 0) {
                val b = safeName.substring(0, dot)
                val e = safeName.substring(dot)
                "$b ($idx)$e"
            } else {
                "$safeName ($idx)"
            }
            idx++
        }

        return try {
            val out = java.io.File(canonicalDir, safeName).canonicalFile
            if (out.parentFile != canonicalDir) throw SecurityException("Path traversal blocked")
            out.outputStream().use { it.write(file.content) }
            out.absolutePath
        } catch (_: Exception) {
            val fallbackDir = java.io.File(context.cacheDir, subdir).apply { mkdirs() }
            val fallbackFile = java.io.File(
                fallbackDir,
                "${if (isImage) "img_" else "file_"}${System.currentTimeMillis()}_${java.util.UUID.randomUUID().toString().take(6)}$ext"
            )
            fallbackFile.outputStream().use { it.write(file.content) }
            fallbackFile.absolutePath
        }
    }

    /**
     * Classify BitchatMessageType from MIME string used in file messages.
     */
    fun messageTypeForMime(mime: String): com.bitchat.android.model.BitchatMessageType {
        val lower = mime.lowercase()
        return when {
            lower.startsWith("image/") -> com.bitchat.android.model.BitchatMessageType.Image
            lower.startsWith("audio/") -> com.bitchat.android.model.BitchatMessageType.Audio
            else -> com.bitchat.android.model.BitchatMessageType.File
        }
    }

    /**
     * Recursively delete all media files (incoming and outgoing)
     * Used for Panic Mode cleanup
     */
    /** Returns true only when every media directory and the cache directory are gone. */
    fun clearAllMedia(context: Context): Boolean {
        var cleared = true
        try {
            // Clear files dir subdirectories (legacy storage and outgoing)
            val filesDir = context.filesDir
            val dirsToClear = listOf(
                "files/incoming",
                "files/outgoing",
                "images/incoming",
                "images/outgoing",
                "voicenotes"
            )

            dirsToClear.forEach { subDir ->
                val dir = File(filesDir, subDir)
                if (dir.exists()) {
                    if (dir.deleteRecursively()) {
                        Log.d(TAG, "Deleted media directory from filesDir: $subDir")
                    } else {
                        Log.e(TAG, "Failed to delete media directory from filesDir: $subDir")
                        cleared = false
                    }
                }
            }
            
            // Clear cache dir subdirectories (new incoming storage)
            // Note: cacheDir.deleteRecursively() below would handle this, but being explicit ensures these
            // specific media folders are targeted even if full cache clear fails or is modified later.
            val cacheDir = context.cacheDir
            val cacheDirsToClear = listOf(
                "files/incoming",
                "images/incoming",
                "camera_tmp",
                "apk_share"
            )
            
            cacheDirsToClear.forEach { subDir ->
                val dir = File(cacheDir, subDir)
                if (dir.exists()) {
                    if (dir.deleteRecursively()) {
                        Log.d(TAG, "Deleted media directory from cacheDir: $subDir")
                    } else {
                        Log.e(TAG, "Failed to delete media directory from cacheDir: $subDir")
                        cleared = false
                    }
                }
            }
            
            // Clear children of cacheDir instead of deleting root cacheDir itself (Android forbids deleting root cacheDir)
            cacheDir.listFiles()?.forEach { child ->
                if (!child.deleteRecursively()) {
                    Log.e(TAG, "Failed to clear cache entry: ${child.name}")
                    cleared = false
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to clear media files", e)
            cleared = false
        }
        return cleared
    }

    /**
     * Delete app-owned media referenced only by the conversation being removed.
     *
     * Canonical-path checks prevent message content from turning this into an arbitrary-file
     * deletion primitive. Shared paths remain intact while any retained message still references
     * them.
     */
    fun deleteConversationMedia(
        context: Context,
        deletedMessages: Collection<BitchatMessage>,
        retainedMessages: Collection<BitchatMessage>
    ) {
        val mediaTypes = setOf(
            BitchatMessageType.Audio,
            BitchatMessageType.Image,
            BitchatMessageType.File
        )
        val roots = listOf(context.filesDir, context.cacheDir)
            .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
        val retainedPaths = retainedMessages
            .asSequence()
            .filter { it.type in mediaTypes }
            .mapNotNull { message ->
                runCatching { File(message.content.trim()).canonicalPath }.getOrNull()
            }
            .toSet()

        deletedMessages
            .asSequence()
            .filter { it.type in mediaTypes }
            .mapNotNull { message ->
                runCatching { File(message.content.trim()).canonicalFile }.getOrNull()
            }
            .distinctBy(File::getPath)
            .filter { file ->
                file.path !in retainedPaths &&
                    roots.any { root ->
                        file.path == root.path ||
                            file.path.startsWith(root.path + File.separator)
                    }
            }
            .forEach { file ->
                runCatching {
                    if (file.isFile && !file.delete()) {
                        Log.w(TAG, "Unable to delete conversation media")
                    }
                }
            }
    }

    /**
     * Deletes paths proven by the conversation database to have no remaining message reference.
     * The same canonical-root boundary as explicit conversation deletion prevents arbitrary paths
     * from being removed even if persisted metadata is malformed.
     */
    fun deleteStoredMediaPaths(context: Context, paths: Collection<String>) {
        val roots = listOf(context.filesDir, context.cacheDir)
            .mapNotNull { runCatching { it.canonicalFile }.getOrNull() }
        paths.asSequence()
            .mapNotNull { runCatching { File(it).canonicalFile }.getOrNull() }
            .distinctBy(File::getPath)
            .filter { file ->
                roots.any { root ->
                    file.path == root.path ||
                        file.path.startsWith(root.path + File.separator)
                }
            }
            .forEach { file ->
                runCatching {
                    if (file.isFile) {
                        // Secure wipe: overwrite up to 4 MB with zeros, sync and truncate before unlinking
                        runCatching {
                            java.io.RandomAccessFile(file, "rws").use { raf ->
                                val len = raf.length()
                                val toWipe = minOf(len, 4L * 1024L * 1024L)
                                val zeros = ByteArray(64 * 1024)
                                var written = 0L
                                raf.seek(0L)
                                while (written < toWipe) {
                                    val chunk = minOf(zeros.size.toLong(), toWipe - written).toInt()
                                    raf.write(zeros, 0, chunk)
                                    written += chunk
                                }
                                raf.setLength(0L)
                                raf.fd.sync()
                            }
                        }
                        if (!file.delete()) {
                            Log.w(TAG, "Unable to delete unreferenced conversation media")
                        }
                    }
                }
            }
    }
}
