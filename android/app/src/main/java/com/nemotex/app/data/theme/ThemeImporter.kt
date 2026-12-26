package com.nemotex.app.data.theme

import android.content.Context
import android.graphics.BitmapFactory
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

data class ThemeImportPreview(
    val presetName: String,
    val baseThemeId: String,
    val baseThemeName: String,
    val mode: ThemeMode,
    val animationIntensity: AnimationIntensity,
    val hasWallpaper: Boolean,
    val wallpaperWidth: Int,
    val wallpaperHeight: Int,
    val wallpaperBytes: ByteArray?,
    val manifest: ThemeExportManifest,
)

sealed class ThemeImportResult {
    data class Preview(val preview: ThemeImportPreview) : ThemeImportResult()
    data class Error(val message: String) : ThemeImportResult()
}

class ThemeImporter(private val context: Context) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun parse(inputStream: java.io.InputStream): ThemeImportResult {
        val packageBytes = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = inputStream.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_PACKAGE_BYTES) {
                return ThemeImportResult.Error("Package is too large")
            }
            packageBytes.write(buffer, 0, read)
        }
        val bytes = packageBytes.toByteArray()

        if (bytes.size < 4 ||
            bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte() ||
            bytes[2] != 0x03.toByte() || bytes[3] != 0x04.toByte()
        ) {
            return ThemeImportResult.Error("Unsupported archive format")
        }

        val zipInput = ZipInputStream(ByteArrayInputStream(bytes))
        var entryCount = 0
        var totalUncompressed = 0L
        var manifestBytes: ByteArray? = null
        var wallpaperBytes: ByteArray? = null
        var manifestSeen = false
        var wallpaperSeen = false
        var duplicateEntry = false

        try {
            var entry: ZipEntry? = zipInput.nextEntry
            while (entry != null) {
                entryCount++
                if (entryCount > MAX_ENTRIES) {
                    zipInput.closeEntry()
                    return ThemeImportResult.Error("Too many archive entries")
                }
                val name = entry.name
                if (name.isEmpty() || name.startsWith("/") || name.contains("\\") ||
                    name.contains("..") || name.contains("/")
                ) {
                    zipInput.closeEntry()
                    return ThemeImportResult.Error("Invalid entry path")
                }
                if (entry.isDirectory) {
                    zipInput.closeEntry()
                    return ThemeImportResult.Error("Directories are not allowed")
                }
                if (entry.method != ZipEntry.DEFLATED && entry.method != ZipEntry.STORED) {
                    zipInput.closeEntry()
                    return ThemeImportResult.Error("Unsupported compression method")
                }

                val entryBytes = try {
                    readEntryWithLimit(zipInput, MAX_ENTRY_UNCOMPRESSED_BYTES)
                } catch (e: Exception) {
                    zipInput.closeEntry()
                    return ThemeImportResult.Error("Archive entry is too large")
                }
                totalUncompressed += entryBytes.size
                if (totalUncompressed > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                    zipInput.closeEntry()
                    return ThemeImportResult.Error("Archive is too large when unpacked")
                }

                when (name) {
                    "manifest.json" -> {
                        if (manifestSeen) {
                            duplicateEntry = true
                        } else {
                            manifestBytes = entryBytes
                            manifestSeen = true
                        }
                    }
                    "wallpaper.webp" -> {
                        if (wallpaperSeen) {
                            duplicateEntry = true
                        } else {
                            wallpaperBytes = entryBytes
                            wallpaperSeen = true
                        }
                    }
                    else -> {
                        zipInput.closeEntry()
                        return ThemeImportResult.Error("Unexpected archive entry: $name")
                    }
                }

                try {
                    zipInput.closeEntry()
                } catch (e: Exception) {
                    return ThemeImportResult.Error("Invalid or corrupted archive")
                }
                entry = zipInput.nextEntry
            }
        } catch (e: Exception) {
            return ThemeImportResult.Error("Invalid or corrupted archive")
        } finally {
            runCatching { zipInput.close() }
        }

        if (duplicateEntry) {
            return ThemeImportResult.Error("Duplicate archive entries are not allowed")
        }
        if (!manifestSeen || manifestBytes == null) {
            return ThemeImportResult.Error("Missing manifest.json")
        }

        val manifest = try {
            json.decodeFromString<ThemeExportManifest>(manifestBytes.toString(Charsets.UTF_8))
        } catch (e: Exception) {
            return ThemeImportResult.Error("Invalid manifest")
        }

        if (manifest.formatVersion != 1) {
            return ThemeImportResult.Error("Unsupported format version")
        }
        val preset = manifest.preset
        if (preset.name.trim().isEmpty()) {
            return ThemeImportResult.Error("Preset name is missing")
        }
        if (!isValidPresetName(preset.name)) {
            return ThemeImportResult.Error("Preset name is invalid")
        }
        if (preset.baseThemeId.isBlank()) {
            return ThemeImportResult.Error("Base theme is missing")
        }

        var wallpaperWidth = 0
        var wallpaperHeight = 0
        if (wallpaperBytes != null) {
            if (wallpaperBytes.size > WallpaperManager.MAX_OUTPUT_BYTES) {
                return ThemeImportResult.Error("Wallpaper is too large")
            }
            if (!isWebp(wallpaperBytes)) {
                return ThemeImportResult.Error("Wallpaper is not a valid WebP file")
            }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(wallpaperBytes, 0, wallpaperBytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return ThemeImportResult.Error("Cannot decode wallpaper")
            }
            if (bounds.outWidth > WallpaperManager.MAX_DIMENSION ||
                bounds.outHeight > WallpaperManager.MAX_DIMENSION
            ) {
                return ThemeImportResult.Error("Wallpaper dimensions are too large")
            }
            wallpaperWidth = bounds.outWidth
            wallpaperHeight = bounds.outHeight
        } else if (manifest.wallpaper != null) {
            return ThemeImportResult.Error("Missing wallpaper file")
        }

        val baseThemeName = ThemeCatalog.byId(preset.baseThemeId)?.name ?: preset.baseThemeId

        val preview = ThemeImportPreview(
            presetName = preset.name.trim(),
            baseThemeId = preset.baseThemeId,
            baseThemeName = baseThemeName,
            mode = preset.mode,
            animationIntensity = preset.animationIntensity,
            hasWallpaper = wallpaperBytes != null,
            wallpaperWidth = wallpaperWidth,
            wallpaperHeight = wallpaperHeight,
            wallpaperBytes = wallpaperBytes,
            manifest = manifest,
        )
        return ThemeImportResult.Preview(preview)
    }

    private fun readEntryWithLimit(zis: ZipInputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = zis.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw IllegalArgumentException("Entry too large")
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun isValidPresetName(name: String): Boolean {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) return false
        if (trimmed.any { it.isISOControl() }) return false
        return true
    }

    private fun isWebp(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        return bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x45.toByte() &&
            bytes[10] == 0x42.toByte() && bytes[11] == 0x50.toByte()
    }

    companion object {
        const val MAX_PACKAGE_BYTES = 5L * 1024 * 1024
        const val MAX_ENTRY_UNCOMPRESSED_BYTES = 3L * 1024 * 1024
        const val MAX_TOTAL_UNCOMPRESSED_BYTES = 10L * 1024 * 1024
        const val MAX_ENTRIES = 3
    }
}
