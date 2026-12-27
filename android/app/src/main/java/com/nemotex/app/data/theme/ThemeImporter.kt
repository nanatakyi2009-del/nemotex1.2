package com.nemotex.app.data.theme

import android.content.Context
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

data class ThemeImportPreview(
    val presetName: String,
    val baseThemeId: String,
    val baseThemeName: String,
    val originalBaseThemeId: String,
    val baseThemeFallback: Boolean,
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

    fun parse(inputStream: InputStream): ThemeImportResult {
        return try {
            parseInternal(inputStream)
        } catch (e: Throwable) {
            ThemeImportResult.Error("Invalid or corrupted archive")
        }
    }

    private fun parseInternal(inputStream: InputStream): ThemeImportResult {
        // Read the whole package with a hard size limit.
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

        // Magic check: ZIP local file header.
        if (bytes.size < 4 ||
            bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte() ||
            bytes[2] != 0x03.toByte() || bytes[3] != 0x04.toByte()
        ) {
            return ThemeImportResult.Error("Unsupported archive format")
        }

        // Inspect the central directory before streaming: reject encrypted
        // entries, unsupported methods, too many entries and malformed zips.
        when (val scan = scanCentralDirectory(bytes)) {
            is ZipScan.Error -> return ThemeImportResult.Error(scan.message)
            is ZipScan.Ok -> Unit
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
                    return ThemeImportResult.Error("Too many archive entries")
                }
                val name = entry.name
                if (name.isEmpty() || name.startsWith("/") || name.contains("\\") ||
                    name.contains("..") || name.contains("/")
                ) {
                    return ThemeImportResult.Error("Invalid entry path")
                }
                if (entry.isDirectory) {
                    return ThemeImportResult.Error("Directories are not allowed")
                }
                if (entry.method != ZipEntry.DEFLATED && entry.method != ZipEntry.STORED) {
                    return ThemeImportResult.Error("Unsupported compression method")
                }

                val entryBytes = try {
                    readEntryWithLimit(zipInput, MAX_ENTRY_UNCOMPRESSED_BYTES)
                } catch (e: EntryTooLargeException) {
                    return ThemeImportResult.Error("Archive entry is too large")
                }

                val expectedCrc = entry.crc
                if (expectedCrc != -1L) {
                    val crc = CRC32().apply { update(entryBytes) }.value
                    if (crc != expectedCrc) {
                        return ThemeImportResult.Error("Invalid archive checksum")
                    }
                }

                totalUncompressed += entryBytes.size
                if (totalUncompressed > MAX_TOTAL_UNCOMPRESSED_BYTES) {
                    return ThemeImportResult.Error("Archive is too large when unpacked")
                }

                when (name) {
                    "manifest.json" -> {
                        if (manifestSeen) duplicateEntry = true else {
                            manifestBytes = entryBytes
                            manifestSeen = true
                        }
                    }
                    "wallpaper.webp" -> {
                        if (wallpaperSeen) duplicateEntry = true else {
                            wallpaperBytes = entryBytes
                            wallpaperSeen = true
                        }
                    }
                    else -> return ThemeImportResult.Error("Unexpected archive entry: $name")
                }

                zipInput.closeEntry()
                entry = zipInput.nextEntry
            }
        } catch (e: Throwable) {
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
        } catch (e: Throwable) {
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
        // An unknown base theme from a newer app version falls back to the
        // default built-in theme instead of rejecting the whole package.
        val catalogBase = ThemeCatalog.byId(preset.baseThemeId)
        val baseThemeFallback = catalogBase == null
        val baseDefinition = catalogBase ?: ThemeCatalog.default()

        val declaredWallpaper = manifest.wallpaper
        if (declaredWallpaper == null && wallpaperBytes != null) {
            return ThemeImportResult.Error("Wallpaper entry is not declared in manifest")
        }
        if (declaredWallpaper != null && wallpaperBytes == null) {
            return ThemeImportResult.Error("Missing wallpaper file")
        }
        if (declaredWallpaper != null && !declaredWallpaper.format.equals("webp", ignoreCase = true)) {
            return ThemeImportResult.Error("Unsupported wallpaper format")
        }
        if (declaredWallpaper != null && declaredWallpaper.entryName != "wallpaper.webp") {
            return ThemeImportResult.Error("Unexpected wallpaper entry name")
        }

        var wallpaperWidth = 0
        var wallpaperHeight = 0
        if (wallpaperBytes != null) {
            if (wallpaperBytes.size > WallpaperManager.MAX_OUTPUT_BYTES) {
                return ThemeImportResult.Error("Wallpaper is too large")
            }
            val dimensions = ThemeWebp.dimensions(wallpaperBytes)
                ?: return ThemeImportResult.Error("Wallpaper is not a valid WebP file")
            val width = dimensions.first
            val height = dimensions.second
            if (width <= 0 || height <= 0) {
                return ThemeImportResult.Error("Cannot decode wallpaper")
            }
            if (width > WallpaperManager.MAX_DIMENSION || height > WallpaperManager.MAX_DIMENSION) {
                return ThemeImportResult.Error("Wallpaper dimensions are too large")
            }
            wallpaperWidth = width
            wallpaperHeight = height
        }

        val preview = ThemeImportPreview(
            presetName = preset.name.trim(),
            baseThemeId = baseDefinition.id,
            baseThemeName = baseDefinition.name,
            originalBaseThemeId = preset.baseThemeId,
            baseThemeFallback = baseThemeFallback,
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

    private class EntryTooLargeException : Exception()

    private fun readEntryWithLimit(zis: ZipInputStream, limit: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = zis.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw EntryTooLargeException()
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

    private sealed class ZipScan {
        data class Ok(val entryCount: Int) : ZipScan()
        data class Error(val message: String) : ZipScan()
    }

    private fun scanCentralDirectory(bytes: ByteArray): ZipScan {
        if (bytes.size < 22) return ZipScan.Error("Invalid or corrupted archive")
        var eocd = -1
        val min = maxOf(0, bytes.size - 22 - 0xFFFF)
        for (i in bytes.size - 22 downTo min) {
            if (u32(bytes, i) == 0x06054B50L) {
                val commentLen = u16(bytes, i + 20)
                if (i + 22 + commentLen == bytes.size) {
                    eocd = i
                    break
                }
            }
        }
        if (eocd < 0) return ZipScan.Error("Invalid or corrupted archive")
        val entryCount = u16(bytes, eocd + 10)
        val cdSize = u32(bytes, eocd + 12)
        val cdOffset = u32(bytes, eocd + 16)
        if (entryCount == 0) return ZipScan.Error("Archive has no entries")
        if (entryCount > MAX_ENTRIES) return ZipScan.Error("Too many archive entries")
        if (cdOffset < 0 || cdSize < 0 || cdOffset + cdSize > bytes.size.toLong()) {
            return ZipScan.Error("Invalid or corrupted archive")
        }
        var pos = cdOffset.toInt()
        var seen = 0
        while (seen < entryCount) {
            if (pos < 0 || pos + 46 > bytes.size || u32(bytes, pos) != 0x02014B50L) {
                return ZipScan.Error("Invalid or corrupted archive")
            }
            val flags = u16(bytes, pos + 8)
            val method = u16(bytes, pos + 10)
            if (flags and 0x1 != 0) return ZipScan.Error("Encrypted archives are not supported")
            if (method != 0 && method != 8) return ZipScan.Error("Unsupported compression method")
            val nameLen = u16(bytes, pos + 28)
            val extraLen = u16(bytes, pos + 30)
            val commentLen = u16(bytes, pos + 32)
            pos += 46 + nameLen + extraLen + commentLen
            seen++
        }
        return ZipScan.Ok(entryCount)
    }

    private fun u16(bytes: ByteArray, offset: Int): Int {
        return (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8)
    }

    private fun u32(bytes: ByteArray, offset: Int): Long {
        return (u16(bytes, offset).toLong()) or
            (u16(bytes, offset + 2).toLong() shl 16)
    }

    companion object {
        const val MAX_PACKAGE_BYTES = 5L * 1024 * 1024
        const val MAX_ENTRY_UNCOMPRESSED_BYTES = 3L * 1024 * 1024
        const val MAX_TOTAL_UNCOMPRESSED_BYTES = 10L * 1024 * 1024
        const val MAX_ENTRIES = 3
    }
}
