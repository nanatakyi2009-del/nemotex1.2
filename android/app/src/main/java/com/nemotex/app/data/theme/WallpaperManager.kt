package com.nemotex.app.data.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class WallpaperManager(private val context: Context) {
    private val directory: File
        get() = File(context.filesDir, "themes/wallpapers").also { it.mkdirs() }

    private val activeTempFiles = ConcurrentHashMap.newKeySet<String>()

    fun importWallpaper(uri: Uri, currentCount: Int = -1): Result<WallpaperAsset> = runCatching {
        val mime = context.contentResolver.getType(uri)?.lowercase()
            ?: throw IllegalArgumentException("Unknown image type")
        if (mime !in SUPPORTED_MIME_TYPES) {
            throw IllegalArgumentException("Unsupported image type")
        }

        val effectiveCount = if (currentCount >= 0) currentCount else countImportedFiles()
        if (effectiveCount >= MAX_WALLPAPERS) {
            throw IllegalArgumentException("Wallpaper limit reached")
        }

        val bytes = readInputBytes(uri)
        if (bytes.size > MAX_INPUT_BYTES) {
            throw IllegalArgumentException("Image is too large")
        }
        val detected = detectMime(bytes)
        if (detected != null && detected !in SUPPORTED_MIME_TYPES) {
            throw IllegalArgumentException("Unsupported image type")
        }

        val decoded = decodeBitmap(uri) ?: throw IllegalArgumentException("Image cannot be decoded")
        val scaled = scaleDown(decoded, MAX_DIMENSION)
        if (scaled !== decoded) decoded.recycle()

        val id = UUID.randomUUID().toString()
        val fileName = "$id.webp"
        val target = File(directory, fileName)
        val temp = File.createTempFile("import-", ".tmp", directory)
        activeTempFiles.add(temp.name)
        try {
            var quality = 85
            var output: ByteArray
            while (true) {
                val out = java.io.ByteArrayOutputStream()
                @Suppress("DEPRECATION")
                val ok = scaled.compress(Bitmap.CompressFormat.WEBP, quality, out)
                if (!ok) throw IllegalStateException("Cannot encode image")
                output = out.toByteArray()
                if (output.size <= MAX_OUTPUT_BYTES || quality <= 40) break
                quality -= 15
            }
            if (output.size > MAX_OUTPUT_BYTES) {
                throw IllegalArgumentException("Image is too large after compression")
            }
            FileOutputStream(temp).use { it.write(output) }
            if (!temp.renameTo(target)) {
                throw IllegalStateException("Cannot save image")
            }
            WallpaperAsset(
                id = id,
                fileName = fileName,
                format = "webp",
                width = scaled.width,
                height = scaled.height,
            )
        } catch (error: Throwable) {
            temp.delete()
            target.delete()
            throw error
        } finally {
            activeTempFiles.remove(temp.name)
            scaled.recycle()
        }
    }

    fun fileFor(asset: WallpaperAsset): File = File(directory, asset.fileName)

    fun loadWallpaperThumbnail(fileName: String, maxDimension: Int): android.graphics.Bitmap? {
        val file = File(directory, fileName)
        if (!file.isFile) return null
        return runCatching {
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
            val options = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
            }
            android.graphics.BitmapFactory.decodeFile(file.absolutePath, options)
        }.getOrNull()
    }

    fun exists(asset: WallpaperAsset): Boolean = fileFor(asset).isFile

    fun deleteFile(asset: WallpaperAsset): Boolean {
        val file = fileFor(asset)
        return !file.exists() || file.delete()
    }

    fun loadBitmap(asset: WallpaperAsset, maxDimension: Int = 1024): Bitmap? {
        val file = fileFor(asset)
        if (!file.isFile) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxDimension)
            }
            BitmapFactory.decodeFile(file.absolutePath, options)
        }.getOrNull()
    }

    /**
     * Removes files that are not referenced by preferences or presets.
     * Call this outside import and save operations.
     */
    fun cleanupOrphans(referencedIds: Set<String>, wallpapers: List<WallpaperAsset>) {
        val referencedFiles = wallpapers
            .filter { it.id in referencedIds }
            .map { it.fileName }
            .toSet()
        val files = directory.listFiles() ?: return
        for (file in files) {
            if (file.name in referencedFiles) continue
            if (file.name in activeTempFiles) continue
            val safeName = UUID_PATTERN.matches(file.name) || file.name.startsWith("import-")
            if (safeName) file.delete()
        }
    }

    private fun countImportedFiles(): Int {
        return directory.listFiles()?.count { UUID_PATTERN.matches(it.name) } ?: 0
    }

    private fun readInputBytes(uri: Uri): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        context.contentResolver.openInputStream(uri)?.use { input ->
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_INPUT_BYTES) {
                    throw IllegalArgumentException("Image is too large")
                }
                output.write(buffer, 0, read)
            }
        } ?: throw IllegalArgumentException("Cannot read image")
        return output.toByteArray()
    }

    private fun detectMime(bytes: ByteArray): String? {
        if (bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()) {
            return "image/jpeg"
        }
        if (bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() && bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) {
            return "image/png"
        }
        if (bytes.size >= 12 && bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() && bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() && bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
        ) {
            return "image/webp"
        }
        return null
    }

    private fun decodeBitmap(uri: Uri): Bitmap? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val width = info.size.width
                val height = info.size.height
                val scale = minOf(1f, MAX_DIMENSION.toFloat() / maxOf(width, height).toFloat())
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (width * scale).toInt().coerceAtLeast(1),
                        (height * scale).toInt().coerceAtLeast(1),
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            decodeLegacy(uri)
        }
    }

    private fun decodeLegacy(uri: Uri): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, MAX_DIMENSION)
        }
        val bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: return null
        val orientation = context.contentResolver.openInputStream(uri)?.use {
            runCatching { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
                .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        } ?: ExifInterface.ORIENTATION_NORMAL
        return rotateForOrientation(bitmap, orientation)
    }

    private fun rotateForOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    private fun scaleDown(bitmap: Bitmap, maxDimension: Int): Bitmap {
        val longest = maxOf(bitmap.width, bitmap.height)
        if (longest <= maxDimension) return bitmap
        val scale = maxDimension.toFloat() / longest.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * scale).toInt().coerceAtLeast(1),
            (bitmap.height * scale).toInt().coerceAtLeast(1),
            true,
        )
    }

    private fun sampleSize(width: Int, height: Int, maxDimension: Int): Int {
        var sample = 1
        var longest = maxOf(width, height)
        while (longest / 2 >= maxDimension) {
            sample *= 2
            longest /= 2
        }
        return sample
    }

    companion object {
        const val MAX_INPUT_BYTES = 10L * 1024L * 1024L
        const val MAX_OUTPUT_BYTES = 2L * 1024L * 1024L
        const val MAX_DIMENSION = 2048
        const val MAX_WALLPAPERS = 12
        val SUPPORTED_MIME_TYPES = setOf("image/jpeg", "image/jpg", "image/png", "image/webp")
        private val UUID_PATTERN = Regex("^[0-9a-fA-F-]{36}\\.webp$")
    }
}
