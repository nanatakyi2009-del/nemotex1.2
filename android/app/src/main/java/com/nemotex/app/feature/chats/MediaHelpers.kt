package com.nemotex.app.feature.chats

import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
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
    private var recorder: MediaRecorder? = null
    private var output: File? = null

    @Suppress("DEPRECATION")
    fun start(): Boolean {
        val dir = File(context.cacheDir, "media").apply { mkdirs() }
        val file = File(dir, "record-${System.currentTimeMillis()}.m4a")
        return try {
            val r = MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setAudioSamplingRate(44_100)
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            output = file
            true
        } catch (_: Exception) {
            runCatching { recorder?.release() }
            recorder = null
            file.delete()
            false
        }
    }

    /** Stops recording and returns the file. Returns null when the clip was too short. */
    fun stop(): PickedFile? {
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
        val bytes = runCatching { file.readBytes() }.getOrNull()
        file.delete()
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
}

/** Plays one downloaded voice note. Release it when the composable leaves. */
class VoicePlayer(private val context: Context) {
    private var player: MediaPlayer? = null

    fun play(bytes: ByteArray, fileName: String, onDone: () -> Unit): Boolean {
        stop()
        val dir = File(context.cacheDir, "media").apply { mkdirs() }
        val safe = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "voice.m4a" }
        val file = File(dir, "play-${System.nanoTime()}-$safe")
        return try {
            file.writeBytes(bytes)
            val mp = MediaPlayer()
            mp.setDataSource(file.absolutePath)
            mp.setOnCompletionListener {
                stop()
                onDone()
            }
            mp.prepare()
            mp.start()
            player = mp
            true
        } catch (_: Exception) {
            stop()
            file.delete()
            false
        }
    }

    fun stop() {
        player?.let { mp ->
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        player = null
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
