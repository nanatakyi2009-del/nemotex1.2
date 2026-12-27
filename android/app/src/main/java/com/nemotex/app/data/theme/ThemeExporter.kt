package com.nemotex.app.data.theme

import android.content.Context
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class ThemeExporter(private val context: Context) {
    private val json = Json {
        encodeDefaults = true
        prettyPrint = false
    }

    fun export(
        preset: CustomThemePreset,
        wallpaperAsset: WallpaperAsset?,
        includeWallpaper: Boolean,
        destination: File,
    ): Result<Unit> = runCatching {
        val wallpaperManager = WallpaperManager(context)
        val wallpaperBytes: ByteArray? = if (includeWallpaper && wallpaperAsset != null) {
            val file = wallpaperManager.fileFor(wallpaperAsset)
            if (!file.isFile) throw IllegalArgumentException("Wallpaper file is missing")
            val bytes = file.readBytes()
            if (bytes.size > WallpaperManager.MAX_OUTPUT_BYTES) {
                throw IllegalArgumentException("Wallpaper is too large")
            }
            if (!ThemeWebp.isWebp(bytes) || ThemeWebp.dimensions(bytes) == null) {
                throw IllegalArgumentException("Wallpaper is not a valid WebP file")
            }
            bytes
        } else {
            null
        }

        val manifest = ThemeExportManifest(
            formatVersion = 1,
            exportedAt = System.currentTimeMillis(),
            preset = ThemeExportPreset(
                name = preset.name,
                baseThemeId = preset.baseThemeId,
                mode = preset.mode,
                animationIntensity = preset.animationIntensity,
            ),
            wallpaper = wallpaperBytes?.let {
                ThemeExportWallpaper(
                    fileName = wallpaperAsset!!.fileName,
                    format = "webp",
                    width = wallpaperAsset.width,
                    height = wallpaperAsset.height,
                )
            },
        )

        destination.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(destination))).use { zos ->
            val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
            val manifestEntry = ZipEntry("manifest.json").apply {
                size = manifestBytes.size.toLong()
                method = ZipEntry.DEFLATED
            }
            zos.putNextEntry(manifestEntry)
            zos.write(manifestBytes)
            zos.closeEntry()

            if (wallpaperBytes != null) {
                val wallpaperEntry = ZipEntry("wallpaper.webp").apply {
                    size = wallpaperBytes.size.toLong()
                    method = ZipEntry.DEFLATED
                }
                zos.putNextEntry(wallpaperEntry)
                zos.write(wallpaperBytes)
                zos.closeEntry()
            }
        }
    }

}
