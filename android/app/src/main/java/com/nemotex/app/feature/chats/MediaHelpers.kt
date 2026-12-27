package com.nemotex.app.feature.chats

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Locale

/** Largest file the server accepts (25 MiB). */
const val MAX_ATTACHMENT_BYTES: Long = 25L * 1024 * 1024

data class PickedFile(val name: String, val bytes: ByteArray)

/** Reads a file chosen with the system picker. Returns the display name and bytes. */
fun readPickedFile(context: Context, uri: Uri): PickedFile? {
    var name: String? = null
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) name = cursor.getString(index)
                }
            }
    }
    val bytes = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val limited = input.readBytesLimited(MAX_ATTACHMENT_BYTES)
            limited
        }
    }.getOrNull() ?: return null
    return PickedFile(name ?: uri.lastPathSegment ?: "file", bytes)
}

private fun InputStream.readBytesLimited(limit: Long): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        val count = read(buffer)
        if (count == -1) break
        total += count
        if (total > limit) throw IOException("Selected file exceeds $limit bytes")
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

/** Records a voice note to a private cache file with MPEG-4 AAC. */
class VoiceRecorder(private val context: Context) {
    companion object {
        const val MAX_DURATION_MS = 5 * 60 * 1000
        private const val STALE_FILE_AGE_MS = 60 * 60 * 1000L
    }

    private var recorder: MediaRecorder? = null
    private var output: File? = null
    private var recordingStartedAt: Long = 0L
    var onMaxDurationReached: (() -> Unit)? = null
    var onError: (() -> Unit)? = null

    init {
        cleanupStaleRecordings()
    }

    @Suppress("DEPRECATION")
    fun start(): Boolean {
        cleanupStaleRecordings()
        val dir = File(context.cacheDir, "media").apply { mkdirs() }
        val file = File(dir, "record-${System.currentTimeMillis()}.m4a")
        var recorderInstance: MediaRecorder? = null
        return try {
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context)
            } else {
                MediaRecorder()
            }
            recorderInstance = r
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setAudioSamplingRate(44_100)
            r.setMaxDuration(MAX_DURATION_MS)
            r.setOutputFile(file.absolutePath)
            r.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                    onMaxDurationReached?.invoke()
                }
            }
            r.setOnErrorListener { _, _, _ ->
                runCatching { r.stop() }
                runCatching { r.release() }
                if (recorder === r) {
                    recorder = null
                }
                output?.delete()
                output = null
                onError?.invoke()
            }
            r.prepare()
            r.start()
            recorder = r
            output = file
            recordingStartedAt = System.currentTimeMillis()
            true
        } catch (_: Exception) {
            runCatching { recorderInstance?.release() }
            runCatching { recorder?.release() }
            recorder = null
            file.delete()
            false
        }
    }

    fun elapsedMs(): Long =
        if (recorder != null) (System.currentTimeMillis() - recordingStartedAt).coerceAtLeast(0L) else 0L

    /** Stops recording and returns the file. Returns null when the clip was too short. */
    suspend fun stop(): PickedFile? {
        val r = recorder ?: return null
        val file = output
        recorder = null
        output = null
        val stopped = runCatching { r.stop() }.isSuccess
        runCatching { r.release() }
        if (!stopped || file == null || !file.exists() || file.length() == 0L) {
            file?.delete()
            return null
        }
        val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val data = runCatching { file.readBytes() }.getOrNull()
            file.delete()
            data
        }
        if (bytes == null || bytes.isEmpty()) return null
        return PickedFile("voice-${System.currentTimeMillis()}.m4a", bytes)
    }

    fun cancel() {
        val r = recorder ?: return
        recorder = null
        runCatching { r.stop() }
        runCatching { r.release() }
        output?.delete()
        output = null
    }

    private fun cleanupStaleRecordings() {
        val dir = File(context.cacheDir, "media")
        if (!dir.exists()) return
        val now = System.currentTimeMillis()
        val active = output
        dir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.startsWith("record-") && f.name.endsWith(".m4a")) {
                if (f != active && now - f.lastModified() > STALE_FILE_AGE_MS) {
                    f.delete()
                }
            }
        }
    }
}

/** Plays one downloaded voice note. Release it when the composable leaves. */
class VoicePlayer(private val context: Context) {
    private var player: MediaPlayer? = null
    private var audioFile: File? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var legacyAudioFocusListener: AudioManager.OnAudioFocusChangeListener? = null
    private val audioManager: AudioManager =
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var onDoneCallback: (() -> Unit)? = null

    private fun releasePlayer(deleteFile: Boolean = true) {
        player?.let { mp ->
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        player = null
        abandonAudioFocus()
        if (deleteFile) {
            audioFile?.let { runCatching { it.delete() } }
        }
        audioFile = null
    }

    private fun finishPlayback() {
        val callback = onDoneCallback
        onDoneCallback = null
        releasePlayer(deleteFile = true)
        callback?.invoke()
    }

    private fun requestAudioFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener { focusChange ->
                    if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
                        focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                    ) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post { finishPlayback() }
                    }
                }
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            val listener = AudioManager.OnAudioFocusChangeListener { focusChange ->
                if (focusChange == AudioManager.AUDIOFOCUS_LOSS ||
                    focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
                ) {
                    android.os.Handler(android.os.Looper.getMainLooper()).post { finishPlayback() }
                }
            }
            legacyAudioFocusListener = listener
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                listener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            legacyAudioFocusListener?.let { listener ->
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(listener)
            }
            legacyAudioFocusListener = null
        }
        audioFocusRequest = null
    }

    suspend fun playFile(file: File, onDone: () -> Unit): Boolean {
        stop()
        if (!file.exists()) return false
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (!requestAudioFocus()) {
                abandonAudioFocus()
                runCatching { file.delete() }
                return@withContext false
            }
            try {
                val mp = MediaPlayer()
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                mp.setDataSource(file.absolutePath)
                mp.setOnPreparedListener { prepared ->
                    prepared.start()
                }
                mp.setOnCompletionListener {
                    finishPlayback()
                }
                mp.setOnErrorListener { _, _, _ ->
                    finishPlayback()
                    true
                }
                player = mp
                audioFile = file
                onDoneCallback = onDone
                mp.prepareAsync()
                true
            } catch (_: Exception) {
                finishPlayback()
                runCatching { file.delete() }
                false
            }
        }
    }

    fun stop() {
        onDoneCallback = null
        releasePlayer(deleteFile = true)
    }
}

/** Saves a downloaded file to the app cache and opens it with a viewer app. */
fun openDownloadedFile(context: Context, bytes: ByteArray, fileName: String, contentType: String) {
    val dir = File(context.cacheDir, "media").apply { mkdirs() }
    val safe = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "file" }
    val file = File(dir, safe)
    runCatching { file.writeBytes(bytes) }.onFailure { return }
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, contentType)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, fileName))
    }
}

/** Deletes NEMOTEX-owned media cache and temporary files. Safe if files are missing or in use. */
fun cleanupMediaCache(context: Context) {
    val dir = File(context.cacheDir, "media")
    if (!dir.exists()) return
    dir.listFiles()?.forEach { f ->
        if (f.isFile) {
            runCatching { f.delete() }
        } else if (f.isDirectory) {
            runCatching { f.deleteRecursively() }
        }
    }
}

fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}

fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}