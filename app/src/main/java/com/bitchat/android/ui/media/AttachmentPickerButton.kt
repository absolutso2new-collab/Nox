package com.bitchat.android.ui.media

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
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

/**
 * Left-side paperclip attachment button for the chat composer:
 * - Фото (smart Telegram-style compression: 1600px, JPEG 88%)
 * - Видео (smart LAN streaming up to 100 GB or fallback)
 * - Камера (smart compressed capture)
 * - Без сжатия (any file/photo/video uncompressed, up to 100 GB over Wi-Fi LAN without RAM copy)
 */
@Composable
fun AttachmentPickerButton(
    peerID: String?,
    channel: String?,
    modifier: Modifier = Modifier,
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

    fun dispatchRawUri(uri: Uri) {
        val toPeer = forPeerID
        val toChan = forChannel
        val callback = latestOnFileReady
        AttachmentIoScope.launch {
            val lan = NoxLanEngine.getInstance(appContext)
            val lanPeers = lan.peers.value
            val matchedPeer = if (!toPeer.isNullOrBlank()) {
                lanPeers.firstOrNull { it.peerId.equals(toPeer.take(8), ignoreCase = true) }
            } else {
                lanPeers.firstOrNull()
            }
            if (matchedPeer != null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, "Отправка по Wi-Fi LAN (${matchedPeer.serviceName})…", Toast.LENGTH_SHORT).show()
                }
                val result = lan.sendUriFile(matchedPeer, uri)
                withContext(Dispatchers.Main) {
                    if (result.isSuccess) {
                        Toast.makeText(appContext, "Файл отправлен по Wi-Fi LAN", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(appContext, "Ошибка LAN: ${result.exceptionOrNull()?.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                val copied = FileUtils.copyFileForSending(appContext, uri)
                if (!copied.isNullOrBlank()) {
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
                if (!outPath.isNullOrBlank()) {
                    withContext(Dispatchers.Main) { callback(toPeer, toChan, outPath) }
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
                    runCatching { File(path).delete() }
                }
                if (!outPath.isNullOrBlank()) {
                    withContext(Dispatchers.Main) { callback(toPeer, toChan, outPath) }
                }
            }
        } else {
            path?.let { runCatching { File(it).delete() } }
        }
        capturedImagePath = null
    }

    fun startCamera() {
        runCatching {
            val dir = File(context.filesDir, "images/outgoing").apply { mkdirs() }
            val file = File(dir, "camera_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
            capturedImagePath = file.absolutePath
            takePictureLauncher.launch(uri)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startCamera()
    }

    MediaPickerOptions(
        modifier = modifier,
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
