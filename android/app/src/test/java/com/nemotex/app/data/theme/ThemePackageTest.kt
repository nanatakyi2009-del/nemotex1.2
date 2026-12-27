package com.nemotex.app.data.theme

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePackageTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun zipFile(name: String, build: (ZipOutputStream) -> Unit): File {
        val dir = File(context.cacheDir, "themes").apply { mkdirs() }
        val file = File(dir, name)
        ZipOutputStream(file.outputStream()).use { zos -> build(zos) }
        return file
    }

    private fun writeEntry(zos: ZipOutputStream, name: String, bytes: ByteArray) {
        val entry = ZipEntry(name)
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun parse(bytes: ByteArray): ThemeImportResult =
        ThemeImporter(context).parse(ByteArrayInputStream(bytes))

    @Test
    fun validRoundTripProducesPreview() {
        val preset = CustomThemePreset(
            id = UUID.randomUUID().toString(),
            name = "Round Trip",
            baseThemeId = "fantasy",
            mode = ThemeMode.DARK,
            animationIntensity = AnimationIntensity.LOW,
            wallpaperId = null,
            createdAt = 1L,
            updatedAt = 2L,
        )
        val dir = File(context.cacheDir, "themes").apply { mkdirs() }
        val file = File(dir, "rt.nemotextheme")
        val exporter = ThemeExporter(context)
        assertTrue(exporter.export(preset, null, false, file).isSuccess)

        val importer = ThemeImporter(context)
        val result = importer.parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Preview)
        val preview = (result as ThemeImportResult.Preview).preview
        assertEquals("Round Trip", preview.presetName)
        assertEquals("fantasy", preview.baseThemeId)
        assertEquals("Fantasy", preview.baseThemeName)
        assertEquals("fantasy", preview.originalBaseThemeId)
        assertFalse(preview.baseThemeFallback)
        assertEquals(ThemeMode.DARK, preview.mode)
        assertEquals(AnimationIntensity.LOW, preview.animationIntensity)
        assertFalse(preview.hasWallpaper)
        file.delete()
    }

    @Test
    fun malformedJsonIsRejected() {
        val result = parse("not a zip".toByteArray())
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun invalidVersionIsRejected() {
        val file = zipFile("v.nemotextheme") { zos ->
            writeEntry(zos, "manifest.json", ThemeTestSupport.manifestJson(formatVersion = 2).toByteArray())
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun pathTraversalIsRejected() {
        val file = zipFile("pt.nemotextheme") { zos ->
            writeEntry(zos, "../evil.txt", "x".toByteArray())
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun unexpectedEntryIsRejected() {
        val file = zipFile("extra.nemotextheme") { zos ->
            writeEntry(zos, "manifest.json", ThemeTestSupport.manifestJson().toByteArray())
            writeEntry(zos, "extra.txt", "x".toByteArray())
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun invalidWebpIsRejected() {
        val file = zipFile("badwebp.nemotextheme") { zos ->
            writeEntry(zos, "manifest.json", ThemeTestSupport.manifestJson(withWallpaper = true).toByteArray())
            writeEntry(zos, "wallpaper.webp", "not an image".toByteArray())
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun fakeWebpWithRiffMagicIsRejected() {
        val fake = "RIFF".toByteArray() + ByteArray(4) { 0x40 } +
            "WEBP".toByteArray() + "VP8 ".toByteArray() + ByteArray(4) { 0x01 }
        val file = zipFile("fakewebp.nemotextheme") { zos ->
            writeEntry(zos, "manifest.json", ThemeTestSupport.manifestJson(withWallpaper = true).toByteArray())
            writeEntry(zos, "wallpaper.webp", fake)
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun missingManifestIsRejected() {
        val file = zipFile("nomanifest.nemotextheme") { zos ->
            writeEntry(zos, "wallpaper.webp", ByteArray(12))
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun oversizedPackageIsRejected() {
        val importer = ThemeImporter(context)
        val big = ByteArray(6 * 1024 * 1024)
        val result = importer.parse(ByteArrayInputStream(big))
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun decompressionBombIsRejectedWhileStreaming() {
        val manifest = ThemeTestSupport.manifestJson().toByteArray()
        val bomb = ByteArray(4 * 1024 * 1024)
        var zipBytes = ByteArray(0)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            writeEntry(zos, "manifest.json", manifest)
            writeEntry(zos, "bomb.bin", bomb)
        }
        zipBytes = out.toByteArray()
        // The compressed package is small, but the uncompressed entry exceeds the limit.
        assertTrue(zipBytes.size < ThemeImporter.MAX_PACKAGE_BYTES)
        val result = parse(zipBytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun duplicateZipEntriesAreRejected() {
        val manifest = ThemeTestSupport.manifestJson().toByteArray()
        val bytes = ThemeTestSupport.rawZip(
            ThemeTestSupport.RawEntry("manifest.json", manifest),
            ThemeTestSupport.RawEntry("manifest.json", manifest),
        )
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun corruptedCrcIsRejected() {
        val manifest = ThemeTestSupport.manifestJson().toByteArray()
        val bytes = ThemeTestSupport.rawZip(
            ThemeTestSupport.RawEntry("manifest.json", manifest, crcOverride = 0xDEADBEEF),
        )
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun encryptedArchiveIsRejected() {
        val manifest = ThemeTestSupport.manifestJson().toByteArray()
        val bytes = ThemeTestSupport.rawZip(
            ThemeTestSupport.RawEntry("manifest.json", manifest, flags = 0x1),
        )
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun unsupportedCompressionMethodIsRejected() {
        val manifest = ThemeTestSupport.manifestJson().toByteArray()
        val bytes = ThemeTestSupport.rawZip(
            ThemeTestSupport.RawEntry("manifest.json", manifest, method = 12),
        )
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun truncatedArchiveIsRejected() {
        val manifest = ThemeTestSupport.manifestJson().toByteArray()
        val valid = ThemeTestSupport.rawZip(ThemeTestSupport.RawEntry("manifest.json", manifest))
        val truncated = valid.copyOf(valid.size / 2)
        val result = parse(truncated)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun missingWallpaperFileIsRejected() {
        val manifest = ThemeTestSupport.manifestJson(withWallpaper = true).toByteArray()
        val bytes = ThemeTestSupport.rawZip(ThemeTestSupport.RawEntry("manifest.json", manifest))
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun undeclaredWallpaperEntryIsRejected() {
        val manifest = ThemeTestSupport.manifestJson(withWallpaper = false).toByteArray()
        val bytes = ThemeTestSupport.rawZip(
            ThemeTestSupport.RawEntry("manifest.json", manifest),
            ThemeTestSupport.RawEntry("wallpaper.webp", ThemeTestSupport.VALID_WEBP),
        )
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun blankPresetNameIsRejected() {
        val manifest = ThemeTestSupport.manifestJson(name = "   ").toByteArray()
        val bytes = ThemeTestSupport.rawZip(ThemeTestSupport.RawEntry("manifest.json", manifest))
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun invalidJsonInsideZipIsRejected() {
        val bytes = ThemeTestSupport.rawZip(
            ThemeTestSupport.RawEntry("manifest.json", "{not json".toByteArray()),
        )
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun knownBaseThemeIsPreserved() {
        val manifest = ThemeTestSupport.manifestJson(
            name = "Known Base",
            baseThemeId = "cyberpunk",
            mode = "LIGHT",
            animation = "OFF",
        ).toByteArray()
        val bytes = ThemeTestSupport.rawZip(ThemeTestSupport.RawEntry("manifest.json", manifest))
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Preview)
        val preview = (result as ThemeImportResult.Preview).preview
        assertEquals("cyberpunk", preview.baseThemeId)
        assertEquals("Cyberpunk", preview.baseThemeName)
        assertEquals("cyberpunk", preview.originalBaseThemeId)
        assertFalse(preview.baseThemeFallback)
        assertEquals("Known Base", preview.presetName)
        assertEquals(ThemeMode.LIGHT, preview.mode)
        assertEquals(AnimationIntensity.OFF, preview.animationIntensity)
    }

    @Test
    fun unknownBaseThemeFallsBackToDefaultAndPreservesFields() {
        val manifest = ThemeTestSupport.manifestJson(
            name = "Future Preset",
            baseThemeId = "does-not-exist",
            mode = "LIGHT",
            animation = "OFF",
        ).toByteArray()
        val bytes = ThemeTestSupport.rawZip(ThemeTestSupport.RawEntry("manifest.json", manifest))
        val result = parse(bytes)
        assertTrue(result is ThemeImportResult.Preview)
        val preview = (result as ThemeImportResult.Preview).preview
        assertEquals("does-not-exist", preview.originalBaseThemeId)
        assertTrue(preview.baseThemeFallback)
        assertEquals(DEFAULT_THEME_ID, preview.baseThemeId)
        assertEquals("NEMOTEX", preview.baseThemeName)
        assertEquals("Future Preset", preview.presetName)
        assertEquals(ThemeMode.LIGHT, preview.mode)
        assertEquals(AnimationIntensity.OFF, preview.animationIntensity)
    }

    @Test
    fun wallpaperRoundTripKeepsBytesAndDimensions() {
        val context = RuntimeEnvironment.getApplication()
        val dir = File(context.filesDir, "themes/wallpapers").apply { mkdirs() }
        val wallpaperId = UUID.randomUUID().toString()
        val wallpaper = WallpaperAsset(
            id = wallpaperId,
            fileName = "$wallpaperId.webp",
            format = "webp",
            width = 1,
            height = 1,
        )
        File(dir, wallpaper.fileName).writeBytes(ThemeTestSupport.VALID_WEBP)
        val preset = CustomThemePreset(
            id = UUID.randomUUID().toString(),
            name = "With Wallpaper",
            baseThemeId = "cyberpunk",
            mode = ThemeMode.LIGHT,
            animationIntensity = AnimationIntensity.OFF,
            wallpaperId = wallpaperId,
            createdAt = 3L,
            updatedAt = 4L,
        )
        val file = File(File(context.cacheDir, "themes").apply { mkdirs() }, "wp.nemotextheme")
        assertTrue(ThemeExporter(context).export(preset, wallpaper, true, file).isSuccess)

        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Preview)
        val preview = (result as ThemeImportResult.Preview).preview
        assertTrue(preview.hasWallpaper)
        assertEquals(1, preview.wallpaperWidth)
        assertEquals(1, preview.wallpaperHeight)
        assertTrue(preview.wallpaperBytes!!.contentEquals(ThemeTestSupport.VALID_WEBP))
        assertEquals("With Wallpaper", preview.presetName)
        assertFalse(preview.baseThemeFallback)
        file.delete()
    }
}
