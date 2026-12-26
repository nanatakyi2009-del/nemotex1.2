package com.nemotex.app.data.theme

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemePackageTest {
    private val context: Context = RuntimeEnvironment.getApplication()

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
        assertEquals(ThemeMode.DARK, preview.mode)
        assertEquals(AnimationIntensity.LOW, preview.animationIntensity)
        file.delete()
    }

    @Test
    fun malformedJsonIsRejected() {
        val bytes = "not a zip".toByteArray()
        val importer = ThemeImporter(context)
        val result = importer.parse(ByteArrayInputStream(bytes))
        assertTrue(result is ThemeImportResult.Error)
    }

    @Test
    fun invalidVersionIsRejected() {
        val dir = File(context.cacheDir, "themes").apply { mkdirs() }
        val file = File(dir, "v.nemotextheme")
        ZipOutputStream(file.outputStream()).use { zos ->
            val manifest = """{"formatVersion":2,"preset":{"name":"X","baseThemeId":"fantasy","mode":"SYSTEM","animationIntensity":"MEDIUM"}}"""
            val e = ZipEntry("manifest.json")
            zos.putNextEntry(e)
            zos.write(manifest.toByteArray())
            zos.closeEntry()
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun pathTraversalIsRejected() {
        val dir = File(context.cacheDir, "themes").apply { mkdirs() }
        val file = File(dir, "pt.nemotextheme")
        ZipOutputStream(file.outputStream()).use { zos ->
            val e = ZipEntry("../evil.txt")
            zos.putNextEntry(e)
            zos.write("x".toByteArray())
            zos.closeEntry()
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun unexpectedEntryIsRejected() {
        val dir = File(context.cacheDir, "themes").apply { mkdirs() }
        val file = File(dir, "extra.nemotextheme")
        ZipOutputStream(file.outputStream()).use { zos ->
            val manifest = """{"formatVersion":1,"preset":{"name":"X","baseThemeId":"fantasy","mode":"SYSTEM","animationIntensity":"MEDIUM"}}"""
            var e = ZipEntry("manifest.json")
            zos.putNextEntry(e)
            zos.write(manifest.toByteArray())
            zos.closeEntry()
            e = ZipEntry("extra.txt")
            zos.putNextEntry(e)
            zos.write("x".toByteArray())
            zos.closeEntry()
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun invalidWebpIsRejected() {
        val dir = File(context.cacheDir, "themes").apply { mkdirs() }
        val file = File(dir, "badwebp.nemotextheme")
        ZipOutputStream(file.outputStream()).use { zos ->
            val manifest = """{"formatVersion":1,"preset":{"name":"X","baseThemeId":"fantasy","mode":"SYSTEM","animationIntensity":"MEDIUM"},"wallpaper":{"fileName":"w.webp","format":"webp","width":10,"height":10}}"""
            var e = ZipEntry("manifest.json")
            zos.putNextEntry(e)
            zos.write(manifest.toByteArray())
            zos.closeEntry()
            e = ZipEntry("wallpaper.webp")
            zos.putNextEntry(e)
            zos.write("not an image".toByteArray())
            zos.closeEntry()
        }
        val result = ThemeImporter(context).parse(file.inputStream())
        assertTrue(result is ThemeImportResult.Error)
        file.delete()
    }

    @Test
    fun missingManifestIsRejected() {
        val dir = File(context.cacheDir, "themes").apply { mkdirs() }
        val file = File(dir, "nomanifest.nemotextheme")
        ZipOutputStream(file.outputStream()).use { zos ->
            val e = ZipEntry("wallpaper.webp")
            zos.putNextEntry(e)
            zos.write(ByteArray(12))
            zos.closeEntry()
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
}
