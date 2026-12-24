package com.bitchat.android.ui.media

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.bitchat.android.features.file.FileUtils
import com.bitchat.android.features.media.ImageUtils
import com.bitchat.android.lan.NoxLanEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private val AttachmentIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private const val BLE_SAFE_FILE_CAP_BYTES = com.bitchat.android.util.AppConstants.Media.MAX_FILE_SIZE_BYTES // ~9.87 MB without LAN

/**
 * Left-side paperclip attachment button:
 * - Фото (smart Telegram-style compression: 1600px, JPEG 88%, EXIF stripped)
 * - Камера (writes temp photo into cacheDir/camera_tmp, compresses & wipes temp)
 * - Видео (encrypted Wi-Fi LAN streaming up to 100 GB or pre-checked BLE/fallback)
 * - Без сжатия (any file/photo/video uncompressed, up to 100 GB over Wi-Fi LAN without RAM copy)
 */
@Composable
fun AttachmentPickerButton(
    peerID: String?,
    channel: String?,
    modifier: Modifier = Modifier,
    anchorTopY: Int? = null,
    onImageReady: (peerID: String?, channel: String?, path: String) -> Unit,
    onFileReady: (peerID: String?, channel: String?, path: String) -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    var capturedImagePath by rememberSaveable { mutableStateOf<String?>(null) }
    var forPeerID by rememberSaveable { mutableStateOf<String?>(null) }
    var forChannel by rememberSaveable { mutableStateOf<String?>(null) }

    val latestOnImageReady by rememberUpdatedState(onImageReady)
    val latestOnFileReady by rememberUpdatedState(onFileReady)

    fun captureTarget() {
        forPeerID = peerID
        forChannel = channel
    }

    fun querySize(ctx: Context, uri: Uri): Long {
        var size = -1L
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !c.isNull(idx)) size = c.getLong(idx)
                }
            }
        }
        if (size <= 0L) {
            size = runCatching {
                ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            }.getOrDefault(-1L)
        }
        return size
    }

    fun dispatchRawUri(uri: Uri) {
        val toPeer = forPeerID
        val toChan = forChannel
        val callback = latestOnFileReady
        AttachmentIoScope.launch {
            val lan = NoxLanEngine.getInstance(appContext)
            // Resolve canonical contact_<fp> to live 16-hex meshPeerID so Wi-Fi LAN matches in private chats
            val resolvedMeshPeerId = if (!toPeer.isNullOrBlank()) {
                com.bitchat.android.services.ContactDirectory.resolve(toPeer).meshPeerID ?: toPeer
            } else {
                null
            }
            val matchedPeer = if (!resolvedMeshPeerId.isNullOrBlank()) {
                lan.peers.value.firstOrNull { it.peerId.equals(resolvedMeshPeerId, ignoreCase = true) }
            } else {
                null
            }
            if (matchedPeer != null) {
                var lastPct = -1
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, "Шифрованная отправка по Wi-Fi LAN…", Toast.LENGTH_SHORT).show()
                }
                val result = lan.sendUriFile(matchedPeer, uri, expectedPeerId = resolvedMeshPeerId!!) { sent, total ->
                    val pct = if (total > 0L) ((sent * 100L) / total).toInt().coerceIn(0, 100) else 0
                    if (pct >= lastPct + 25 && pct < 100) {
                        lastPct = pct
                        AttachmentIoScope.launch(Dispatchers.Main) {
                            Toast.makeText(appContext, "Wi-Fi LAN: $pct%", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    if (result.isSuccess) {
                        Toast.makeText(appContext, "Файл отправлен по Wi-Fi LAN (100%)", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(appContext, "Ошибка LAN: ${result.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                    }
                }
            } else {
                // Pre-check file size BEFORE copying bytes to disk (prevents copying 50 MB / 5 GB into filesDir without LAN)
                val size = querySize(appContext, uri)
                if (size > BLE_SAFE_FILE_CAP_BYTES) {
                    val sizeText = FileUtils.formatFileSize(size)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(
                            appContext,
                            "Файл ($sizeText) больше 10 МБ (лимит без Wi-Fi LAN). Для файлов до 100 ГБ откройте чат с пиром в одной Wi-Fi сети.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    return@launch
                }
                val copied = FileUtils.copyFileForSending(appContext, uri)
                if (!copied.isNullOrBlank()) {
                    val copiedFile = File(copied)
                    if (copiedFile.length() > BLE_SAFE_FILE_CAP_BYTES) {
                        val sizeText = FileUtils.formatFileSize(copiedFile.length())
                        FileUtils.deleteStoredMediaPaths(appContext, listOf(copied))
                        withContext(Dispatchers.Main) {
                            Toast.makeText(
                                appContext,
                                "Файл ($sizeText) больше лимита без Wi-Fi LAN.",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                        return@launch
                    }
                    withContext(Dispatchers.Main) { callback(toPeer, toChan, copied) }
                } else {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(appContext, "Не удалось подготовить файл", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            val toPeer = forPeerID
            val toChan = forChannel
            val callback = latestOnImageReady
            AttachmentIoScope.launch {
                val outPath = ImageUtils.downscaleAndSaveToAppFiles(appContext, uri, maxDim = 1600, quality = 88)
                withContext(Dispatchers.Main) {
                    if (!outPath.isNullOrBlank()) {
                        callback(toPeer, toChan, outPath)
                    } else {
                        Toast.makeText(appContext, "Не удалось обработать фото", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) dispatchRawUri(uri)
    }

    val uncompressedFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) dispatchRawUri(uri)
    }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val path = capturedImagePath
        if (success && !path.isNullOrBlank()) {
            val toPeer = forPeerID
            val toChan = forChannel
            val callback = latestOnImageReady
            AttachmentIoScope.launch {
                val outPath = try {
                    ImageUtils.downscalePathAndSaveToAppFiles(appContext, path, maxDim = 1600, quality = 88)
                } finally {
                    FileUtils.deleteStoredMediaPaths(appContext, listOf(path))
                }
                withContext(Dispatchers.Main) {
                    if (!outPath.isNullOrBlank()) {
                        callback(toPeer, toChan, outPath)
                    } else {
                        Toast.makeText(appContext, "Не удалось сохранить снимок", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            path?.let { p ->
                AttachmentIoScope.launch { FileUtils.deleteStoredMediaPaths(appContext, listOf(p)) }
            }
        }
        capturedImagePath = null
    }

    fun startCamera() {
        runCatching {
            val dir = File(context.cacheDir, "camera_tmp").apply { mkdirs() }
            val file = File(dir, "cam_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            capturedImagePath = file.absolutePath
            takePictureLauncher.launch(uri)
        }.onFailure { err ->
            capturedImagePath = null
            Toast.makeText(context, "Камера недоступна: ${err.message}", Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            Toast.makeText(context, "Нужно разрешение на камеру", Toast.LENGTH_SHORT).show()
        }
    }

    MediaPickerOptions(
        modifier = modifier,
        anchorTopY = anchorTopY,
        onImagePick = {
            captureTarget()
            photoPicker.launch("image/*")
        },
        onVideoPick = {
            captureTarget()
            videoPicker.launch("video/*")
        },
        onCameraPick = {
            captureTarget()
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                startCamera()
            } else {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
        },
        onFilePick = {
            captureTarget()
            uncompressedFilePicker.launch(arrayOf("*/*"))
        },
    )
}
