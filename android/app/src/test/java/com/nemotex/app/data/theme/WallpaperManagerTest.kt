package com.nemotex.app.data.theme

import android.content.Context
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WallpaperManagerTest {
    @Test
    fun missingFileReturnsNullBitmap() {
        val context = RuntimeEnvironment.getApplication()
        val manager = WallpaperManager(context)
        val asset = WallpaperAsset(
            id = "missing",
            fileName = "missing.webp",
            format = "webp",
            width = 10,
            height = 10,
        )
        assertFalse(manager.exists(asset))
        org.junit.Assert.assertNull(manager.loadBitmap(asset))
    }

    @Test
    fun cleanupRemovesUnreferencedFiles() {
        val context = RuntimeEnvironment.getApplication()
        val manager = WallpaperManager(context)
        val dir = File(context.filesDir, "themes/wallpapers").apply { mkdirs() }
        val orphan = File(dir, "00000000-0000-0000-0000-000000000000.webp").apply { writeText("x") }
        assertTrue(orphan.exists())
        manager.cleanupOrphans(emptySet(), emptyList())
        assertFalse(orphan.exists())
    }

    @Test
    fun cleanupKeepsReferencedFiles() {
        val context = RuntimeEnvironment.getApplication()
        val manager = WallpaperManager(context)
        val asset = WallpaperAsset(
            id = "keep",
            fileName = "keep.webp",
            format = "webp",
            width = 10,
            height = 10,
        )
        val dir = File(context.filesDir, "themes/wallpapers").apply { mkdirs() }
        val file = File(dir, asset.fileName).apply { writeText("x") }
        manager.cleanupOrphans(setOf(asset.id), listOf(asset))
        assertTrue(file.exists())
        file.delete()
    }
}