package com.nemotex.app.data.theme

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.CRC32

object ThemeTestSupport {
    /** Valid 1x1 lossy WebP file. */
    val VALID_WEBP: ByteArray = Base64.getDecoder().decode(
        "UklGRiIAAABXRUJQVlA4IBYAAAAwAQCdASoBAAEADsD+JaQAA3AAAAAA",
    )

    fun manifestJson(
        name: String = "Imported",
        baseThemeId: String = "fantasy",
        mode: String = "DARK",
        animation: String = "LOW",
        withWallpaper: Boolean = false,
        formatVersion: Int = 1,
    ): String {
        val wallpaper = if (withWallpaper) {
            ""","wallpaper":{"fileName":"w.webp","format":"webp","width":1,"height":1}"""
        } else {
            ""
        }
        return """{"formatVersion":$formatVersion,"preset":{"name":"$name","baseThemeId":"$baseThemeId","mode":"$mode","animationIntensity":"$animation"}$wallpaper}"""
    }

    fun previewFor(
        name: String = "Imported",
        wallpaper: ByteArray? = VALID_WEBP,
        mode: ThemeMode = ThemeMode.DARK,
        animation: AnimationIntensity = AnimationIntensity.LOW,
        baseThemeId: String = "fantasy",
    ): ThemeImportPreview {
        val hasWallpaper = wallpaper != null
        val catalogBase = ThemeCatalog.byId(baseThemeId)
        val baseThemeFallback = catalogBase == null
        val baseDefinition = catalogBase ?: ThemeCatalog.default()
        val manifest = ThemeExportManifest(
            formatVersion = 1,
            preset = ThemeExportPreset(
                name = name,
                baseThemeId = baseThemeId,
                mode = mode,
                animationIntensity = animation,
            ),
            wallpaper = if (hasWallpaper) {
                ThemeExportWallpaper(fileName = "w.webp", format = "webp", width = 1, height = 1)
            } else {
                null
            },
        )
        return ThemeImportPreview(
            presetName = name,
            baseThemeId = baseDefinition.id,
            baseThemeName = baseDefinition.name,
            originalBaseThemeId = baseThemeId,
            baseThemeFallback = baseThemeFallback,
            mode = mode,
            animationIntensity = animation,
            hasWallpaper = hasWallpaper,
            wallpaperWidth = if (hasWallpaper) 1 else 0,
            wallpaperHeight = if (hasWallpaper) 1 else 0,
            wallpaperBytes = wallpaper,
            manifest = manifest,
        )
    }

    data class RawEntry(
        val name: String,
        val data: ByteArray,
        val method: Int = 0,
        val flags: Int = 0,
        val crcOverride: Long? = null,
    )

    /** Builds a ZIP file manually so tests can create malformed entries. */
    fun rawZip(vararg entries: RawEntry): ByteArray {
        val out = ByteArrayOutputStream()
        data class Central(
            val name: ByteArray,
            val flags: Int,
            val method: Int,
            val crc: Long,
            val size: Int,
            val offset: Int,
        )
        val centrals = mutableListOf<Central>()
        for (entry in entries) {
            val nameBytes = entry.name.toByteArray(Charsets.UTF_8)
            val crc = entry.crcOverride ?: CRC32().apply { update(entry.data) }.value
            val offset = out.size()
            le32(out, 0x04034B50L)
            le16(out, 20)
            le16(out, entry.flags)
            le16(out, entry.method)
            le16(out, 0)
            le16(out, 0)
            le32(out, crc)
            le32(out, entry.data.size.toLong())
            le32(out, entry.data.size.toLong())
            le16(out, nameBytes.size)
            le16(out, 0)
            out.write(nameBytes)
            out.write(entry.data)
            centrals.add(Central(nameBytes, entry.flags, entry.method, crc, entry.data.size, offset))
        }
        val cdStart = out.size()
        for (central in centrals) {
            le32(out, 0x02014B50L)
            le16(out, 20)
            le16(out, 20)
            le16(out, central.flags)
            le16(out, central.method)
            le16(out, 0)
            le16(out, 0)
            le32(out, central.crc)
            le32(out, central.size.toLong())
            le32(out, central.size.toLong())
            le16(out, central.name.size)
            le16(out, 0)
            le16(out, 0)
            le16(out, 0)
            le16(out, 0)
            le32(out, 0)
            le32(out, central.offset.toLong())
            out.write(central.name)
        }
        val cdSize = out.size() - cdStart
        le32(out, 0x06054B50L)
        le16(out, 0)
        le16(out, 0)
        le16(out, centrals.size)
        le16(out, centrals.size)
        le32(out, cdSize.toLong())
        le32(out, cdStart.toLong())
        le16(out, 0)
        return out.toByteArray()
    }

    private fun le16(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
    }

    private fun le32(out: ByteArrayOutputStream, value: Long) {
        out.write((value and 0xFF).toInt())
        out.write(((value ushr 8) and 0xFF).toInt())
        out.write(((value ushr 16) and 0xFF).toInt())
        out.write(((value ushr 24) and 0xFF).toInt())
    }
}
