package com.nemotex.app.data.theme

import android.content.Context
import com.nemotex.app.feature.theme.ThemeViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.UUID

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ThemeImportTransactionTest {
    private class Env(
        val context: Context,
        val controller: ThemeController,
        val viewModel: ThemeViewModel,
        val store: ThemePreferencesStore,
    )

    private fun cleanup(context: Context) {
        context.getSharedPreferences("nemotex_theme", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "themes").deleteRecursively()
        File(context.cacheDir, "themes").deleteRecursively()
        // FileProvider keeps a static root cache across tests.
        runCatching {
            val field = Class.forName("androidx.core.content.FileProvider")
                .getDeclaredField("sCache")
            field.isAccessible = true
            (field.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    private fun buildEnv(
        dispatcher: CoroutineDispatcher,
        seed: (ThemeController) -> Unit = {},
    ): Env {
        val context = RuntimeEnvironment.getApplication()
        cleanup(context)
        val store = ThemePreferencesStore(context)
        val controller = ThemeController(store, WallpaperManager(context), context)
        seed(controller)
        val viewModel = ThemeViewModel(controller)
        viewModel.ioDispatcher = dispatcher
        return Env(context, controller, viewModel, store)
    }

    private fun runThemeTest(
        seed: (ThemeController) -> Unit = {},
        block: suspend TestScope.(Env) -> Unit,
    ) = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val env = buildEnv(dispatcher, seed)
            block(env)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun addWallpaperFile(context: Context): WallpaperAsset {
        val id = UUID.randomUUID().toString()
        val dir = File(context.filesDir, "themes/wallpapers").apply { mkdirs() }
        File(dir, "$id.webp").writeBytes(ThemeTestSupport.VALID_WEBP)
        return WallpaperAsset(
            id = id,
            fileName = "$id.webp",
            format = "webp",
            width = 1,
            height = 1,
        )
    }

    private fun preset(id: String, name: String, wallpaperId: String? = null): CustomThemePreset =
        CustomThemePreset(
            id = id,
            name = name,
            baseThemeId = "fantasy",
            mode = ThemeMode.LIGHT,
            animationIntensity = AnimationIntensity.MEDIUM,
            wallpaperId = wallpaperId,
            createdAt = 100L,
            updatedAt = 100L,
        )

    private fun wallpaperFiles(context: Context): List<File> {
        val dir = File(context.filesDir, "themes/wallpapers")
        return dir.listFiles()?.filter { it.name.endsWith(".webp") } ?: emptyList()
    }

    private fun isValidUuid(value: String): Boolean =
        runCatching { UUID.fromString(value) }.isSuccess

    private fun exportTempFiles(context: Context): List<File> {
        val dir = File(context.cacheDir, "themes")
        return dir.listFiles()?.filter { it.name.startsWith("export-") } ?: emptyList()
    }

    @Test
    fun newImportCreatesPresetAndWallpaperWithNewUuids() = runThemeTest { env ->
        val preview = ThemeTestSupport.previewFor(name = "Fresh Theme")
        env.viewModel.presentImportPreview(preview)
        assertTrue(env.viewModel.state.value.showImportPreview)
        assertFalse(env.viewModel.state.value.importDuplicate)

        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNull(state.importError)
        assertEquals("Theme imported", state.message)
        assertFalse(state.showImportPreview)
        assertFalse(state.importInProgress)
        assertEquals(1, state.presets.size)
        val created = state.presets.first()
        assertEquals("Fresh Theme", created.name)
        assertEquals("fantasy", created.baseThemeId)
        assertTrue(isValidUuid(created.id))
        assertNotNull(created.wallpaperId)
        assertTrue(isValidUuid(created.wallpaperId!!))
        assertNotEquals(created.id, created.wallpaperId)
        val asset = state.wallpapers.first { it.id == created.wallpaperId }
        assertEquals("${asset.id}.webp", asset.fileName)
        assertTrue(File(env.context.filesDir, "themes/wallpapers/${asset.fileName}").isFile)
        assertTrue(
            File(env.context.filesDir, "themes/wallpapers/${asset.fileName}")
                .readBytes().contentEquals(ThemeTestSupport.VALID_WEBP),
        )
        // Persisted to the store.
        assertEquals(created, env.store.loadPresets().single())
        assertEquals(asset, env.store.loadWallpapers().single())
    }

    @Test
    fun importWithUnknownBaseThemeUsesDefaultAndPreservesPresetFields() = runThemeTest { env ->
        val preview = ThemeTestSupport.previewFor(
            name = "Future Preset",
            mode = ThemeMode.LIGHT,
            animation = AnimationIntensity.OFF,
            baseThemeId = "does-not-exist",
        )
        assertTrue(preview.baseThemeFallback)
        assertEquals(DEFAULT_THEME_ID, preview.baseThemeId)
        env.viewModel.presentImportPreview(preview)
        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNull(state.importError)
        val created = state.presets.single()
        assertEquals(DEFAULT_THEME_ID, created.baseThemeId)
        assertEquals("Future Preset", created.name)
        assertEquals(ThemeMode.LIGHT, created.mode)
        assertEquals(AnimationIntensity.OFF, created.animationIntensity)
        assertEquals(DEFAULT_THEME_ID, env.store.loadPresets().single().baseThemeId)
    }

    @Test
    fun duplicateSkipLeavesStateUnchanged() = runThemeTest(
        seed = { controller ->
            controller.savePresets(listOf(preset("preset-1", "Same Name")))
        },
    ) { env ->
        val beforeFiles = wallpaperFiles(env.context)
        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "same name"))
        assertTrue(env.viewModel.state.value.importDuplicate)

        env.viewModel.confirmImport(ThemeImportResolution.SKIP)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNull(state.importError)
        assertEquals("Import skipped", state.message)
        assertEquals(listOf("preset-1"), state.presets.map { it.id })
        assertEquals(beforeFiles, wallpaperFiles(env.context))
        assertEquals(listOf("preset-1"), env.store.loadPresets().map { it.id })
    }

    @Test
    fun duplicateRenameCreatesNewPresetWithNewName() = runThemeTest(
        seed = { controller ->
            controller.savePresets(listOf(preset("preset-1", "Same Name")))
        },
    ) { env ->
        env.viewModel.presentImportPreview(
            ThemeTestSupport.previewFor(name = "Same Name", wallpaper = null),
        )
        env.viewModel.onImportRenameChange("Renamed Copy")
        env.viewModel.confirmImport(ThemeImportResolution.RENAME)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNull(state.importError)
        assertEquals(2, state.presets.size)
        assertTrue(state.presets.any { it.id == "preset-1" && it.name == "Same Name" })
        val renamed = state.presets.first { it.id != "preset-1" }
        assertEquals("Renamed Copy", renamed.name)
    }

    @Test
    fun duplicateRenameToExistingNameFailsWithoutChanges() = runThemeTest(
        seed = { controller ->
            controller.savePresets(
                listOf(preset("preset-1", "One"), preset("preset-2", "Two")),
            )
        },
    ) { env ->
        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "One", wallpaper = null))
        env.viewModel.onImportRenameChange("Two")
        env.viewModel.confirmImport(ThemeImportResolution.RENAME)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNotNull(state.importError)
        assertEquals(listOf("One", "Two"), state.presets.map { it.name })
        assertTrue(state.showImportPreview)
    }

    @Test
    fun duplicateOverwriteKeepsPresetIdAndSelectedReferences() = runThemeTest(
        seed = { controller ->
            val oldAsset = addWallpaperFile(RuntimeEnvironment.getApplication())
            controller.saveWallpapers(listOf(oldAsset))
            controller.savePresets(listOf(preset("preset-1", "Same Name", oldAsset.id)))
            controller.savePreferences(
                ThemePreferences(
                    selectedThemeId = "fantasy",
                    selectedPresetId = "preset-1",
                    wallpaperId = oldAsset.id,
                ),
            )
        },
    ) { env ->
        val oldAsset = env.controller.wallpapers.value.single()
        val oldFile = File(env.context.filesDir, "themes/wallpapers/${oldAsset.fileName}")
        assertTrue(oldFile.isFile)

        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "Same Name"))
        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNull(state.importError)
        assertEquals(1, state.presets.size)
        val updated = state.presets.single()
        assertEquals("preset-1", updated.id)
        assertEquals(100L, updated.createdAt)
        assertEquals("fantasy", updated.baseThemeId)
        assertNotNull(updated.wallpaperId)
        assertNotEquals(oldAsset.id, updated.wallpaperId)
        assertEquals("preset-1", state.preferences.selectedPresetId)
        assertEquals(updated.wallpaperId, state.preferences.wallpaperId)
        assertEquals("preset-1", env.store.loadPreferences().selectedPresetId)
        assertEquals(updated.wallpaperId, env.store.loadPreferences().wallpaperId)
        assertEquals(listOf(updated.wallpaperId), state.wallpapers.map { it.id })
        // Old unreferenced wallpaper is removed only after the commit succeeds.
        assertFalse(oldFile.exists())
        val newFile = File(env.context.filesDir, "themes/wallpapers/${updated.wallpaperId}.webp")
        assertTrue(newFile.isFile)
    }

    @Test
    fun existingWallpaperFileKeptWhenAnotherPresetReferencesIt() = runThemeTest(
        seed = { controller ->
            val oldAsset = addWallpaperFile(RuntimeEnvironment.getApplication())
            controller.saveWallpapers(listOf(oldAsset))
            controller.savePresets(
                listOf(
                    preset("preset-1", "Same Name", oldAsset.id),
                    preset("preset-2", "Other", oldAsset.id),
                ),
            )
            controller.savePreferences(ThemePreferences(wallpaperId = oldAsset.id))
        },
    ) { env ->
        val oldAsset = env.controller.wallpapers.value.single()
        val oldFile = File(env.context.filesDir, "themes/wallpapers/${oldAsset.fileName}")

        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "Same Name"))
        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNull(state.importError)
        assertTrue(oldFile.isFile)
        assertTrue(state.wallpapers.any { it.id == oldAsset.id })
        val overwritten = state.presets.first { it.id == "preset-1" }
        val other = state.presets.first { it.id == "preset-2" }
        assertEquals(oldAsset.id, other.wallpaperId)
        assertNotEquals(oldAsset.id, overwritten.wallpaperId)
    }

    @Test
    fun rollbackWhenWallpaperWriteFails() = runThemeTest(
        seed = { controller ->
            val oldAsset = addWallpaperFile(RuntimeEnvironment.getApplication())
            controller.saveWallpapers(listOf(oldAsset))
            controller.savePresets(listOf(preset("preset-1", "Same Name", oldAsset.id)))
            controller.savePreferences(
                ThemePreferences(selectedPresetId = "preset-1", wallpaperId = oldAsset.id),
            )
        },
    ) { env ->
        val oldAsset = env.controller.wallpapers.value.single()
        val oldFile = File(env.context.filesDir, "themes/wallpapers/${oldAsset.fileName}")
        env.viewModel.importFailureHook = { stage ->
            if (stage == ThemeViewModel.ImportStage.WRITE_WALLPAPER) throw IllegalStateException("disk full")
        }
        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "Same Name"))
        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertEquals("disk full", state.importError)
        assertFalse(state.importInProgress)
        assertEquals(listOf("preset-1"), state.presets.map { it.id })
        assertEquals(oldAsset, state.wallpapers.single())
        assertEquals(oldAsset.id, state.preferences.wallpaperId)
        assertTrue(oldFile.isFile)
        assertEquals(listOf(oldFile.name), wallpaperFiles(env.context).map { it.name })
        assertEquals("preset-1", env.store.loadPresets().single().id)
        assertEquals(oldAsset.id, env.store.loadPreferences().wallpaperId)
        assertTrue(state.showImportPreview)
    }

    @Test
    fun rollbackWhenSavingWallpapersFailsDeletesNewFileAndKeepsOld() = runThemeTest(
        seed = { controller ->
            val oldAsset = addWallpaperFile(RuntimeEnvironment.getApplication())
            controller.saveWallpapers(listOf(oldAsset))
            controller.savePresets(listOf(preset("preset-1", "Same Name", oldAsset.id)))
            controller.savePreferences(
                ThemePreferences(selectedPresetId = "preset-1", wallpaperId = oldAsset.id),
            )
        },
    ) { env ->
        val oldAsset = env.controller.wallpapers.value.single()
        val oldFile = File(env.context.filesDir, "themes/wallpapers/${oldAsset.fileName}")
        env.viewModel.importFailureHook = { stage ->
            if (stage == ThemeViewModel.ImportStage.SAVE_WALLPAPERS) throw IllegalStateException("save failed")
        }
        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "Same Name"))
        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertEquals("save failed", state.importError)
        assertEquals(oldAsset, state.wallpapers.single())
        assertEquals(listOf("preset-1"), state.presets.map { it.id })
        assertTrue(oldFile.isFile)
        assertEquals(listOf(oldFile.name), wallpaperFiles(env.context).map { it.name })
        assertEquals(listOf(oldAsset), env.store.loadWallpapers())
        assertEquals(listOf("preset-1"), env.store.loadPresets().map { it.id })
    }

    @Test
    fun rollbackWhenSavingPresetsFailsRestoresStoreAndDeletesNewFile() = runThemeTest(
        seed = { controller ->
            val oldAsset = addWallpaperFile(RuntimeEnvironment.getApplication())
            controller.saveWallpapers(listOf(oldAsset))
            controller.savePresets(listOf(preset("preset-1", "Same Name", oldAsset.id)))
            controller.savePreferences(
                ThemePreferences(selectedPresetId = "preset-1", wallpaperId = oldAsset.id),
            )
        },
    ) { env ->
        val oldAsset = env.controller.wallpapers.value.single()
        val oldFile = File(env.context.filesDir, "themes/wallpapers/${oldAsset.fileName}")
        env.viewModel.importFailureHook = { stage ->
            if (stage == ThemeViewModel.ImportStage.SAVE_PRESETS) throw IllegalStateException("preset save failed")
        }
        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "Same Name"))
        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertEquals("preset save failed", state.importError)
        assertEquals(oldAsset, state.wallpapers.single())
        assertEquals(oldAsset, env.controller.wallpapers.value.single())
        assertEquals(listOf(oldAsset), env.store.loadWallpapers())
        assertEquals("preset-1", env.store.loadPresets().single().id)
        assertEquals(oldAsset.id, env.store.loadPreferences().wallpaperId)
        assertTrue(oldFile.isFile)
        assertEquals(listOf(oldFile.name), wallpaperFiles(env.context).map { it.name })
    }

    @Test
    fun rollbackWhenSavingPreferencesFailsRestoresPreferences() = runThemeTest(
        seed = { controller ->
            val oldAsset = addWallpaperFile(RuntimeEnvironment.getApplication())
            controller.saveWallpapers(listOf(oldAsset))
            controller.savePresets(listOf(preset("preset-1", "Same Name", oldAsset.id)))
            controller.savePreferences(
                ThemePreferences(
                    selectedThemeId = "fantasy",
                    selectedPresetId = "preset-1",
                    mode = ThemeMode.LIGHT,
                    wallpaperId = oldAsset.id,
                ),
            )
        },
    ) { env ->
        val oldAsset = env.controller.wallpapers.value.single()
        val oldPrefs = env.controller.preferences.value
        val oldFile = File(env.context.filesDir, "themes/wallpapers/${oldAsset.fileName}")
        env.viewModel.importFailureHook = { stage ->
            if (stage == ThemeViewModel.ImportStage.SAVE_PREFERENCES) {
                throw IllegalStateException("prefs save failed")
            }
        }
        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "Same Name"))
        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertEquals("prefs save failed", state.importError)
        assertEquals(oldPrefs, env.controller.preferences.value)
        assertEquals(oldPrefs, env.store.loadPreferences())
        assertEquals(oldPrefs, state.preferences)
        assertEquals("preset-1", state.presets.single().id)
        assertEquals(oldAsset.id, state.presets.single().wallpaperId)
        assertEquals(oldAsset, state.wallpapers.single())
        assertEquals(listOf(oldAsset), env.store.loadWallpapers())
        assertTrue(oldFile.isFile)
        assertEquals(listOf(oldFile.name), wallpaperFiles(env.context).map { it.name })
    }

    @Test
    fun importFailureDuringNewImportLeavesNoOrphanFiles() = runThemeTest { env ->
        env.viewModel.importFailureHook = { stage ->
            if (stage == ThemeViewModel.ImportStage.SAVE_PRESETS) throw IllegalStateException("fail")
        }
        env.viewModel.presentImportPreview(ThemeTestSupport.previewFor(name = "Fresh"))
        env.viewModel.confirmImport(ThemeImportResolution.OVERWRITE)
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNotNull(state.importError)
        assertTrue(state.presets.isEmpty())
        assertTrue(state.wallpapers.isEmpty())
        assertTrue(wallpaperFiles(env.context).isEmpty())
        assertTrue(env.store.loadPresets().isEmpty())
        assertTrue(env.store.loadWallpapers().isEmpty())
    }

    @Test
    fun exportShowsPrivacyWarningAndCancelClearsIt() = runThemeTest(
        seed = { controller ->
            val asset = addWallpaperFile(RuntimeEnvironment.getApplication())
            controller.saveWallpapers(listOf(asset))
            controller.savePresets(listOf(preset("preset-1", "With Image", asset.id)))
        },
    ) { env ->
        env.viewModel.requestExport("preset-1")
        val warning = env.viewModel.state.value
        assertTrue(warning.showPrivacyWarning)
        assertEquals("export", warning.privacyWarningAction)
        assertEquals("preset-1", warning.privacyWarningTargetId)
        assertNull(warning.pendingExportPresetId)

        env.viewModel.cancelPrivacyWarning()
        val canceled = env.viewModel.state.value
        assertFalse(canceled.showPrivacyWarning)
        assertNull(canceled.pendingExportPresetId)
    }

    @Test
    fun exportConfirmStartsExportForPreset() = runThemeTest(
        seed = { controller ->
            controller.savePresets(listOf(preset("preset-1", "No Image")))
        },
    ) { env ->
        env.viewModel.requestExport("preset-1")
        assertTrue(env.viewModel.state.value.showPrivacyWarning)
        env.viewModel.confirmPrivacyWarning()
        val state = env.viewModel.state.value
        assertFalse(state.showPrivacyWarning)
        assertEquals("preset-1", state.pendingExportPresetId)
    }

    @Test
    fun shareShowsPrivacyWarningAndCancelPreventsSharing() = runThemeTest(
        seed = { controller ->
            val asset = addWallpaperFile(RuntimeEnvironment.getApplication())
            controller.saveWallpapers(listOf(asset))
            controller.savePresets(listOf(preset("preset-1", "With Image", asset.id)))
        },
    ) { env ->
        env.viewModel.requestShare("preset-1")
        assertTrue(env.viewModel.state.value.showPrivacyWarning)
        assertEquals("share", env.viewModel.state.value.privacyWarningAction)
        assertNull(env.viewModel.state.value.pendingShareUri)

        env.viewModel.cancelPrivacyWarning()
        env.viewModel.clearPendingShare()
        advanceUntilIdle()
        assertFalse(env.viewModel.state.value.showPrivacyWarning)
        assertNull(env.viewModel.state.value.pendingShareUri)
    }

    @Test
    fun shareConfirmCreatesShareUri() = runThemeTest(
        seed = { controller ->
            controller.savePresets(listOf(preset("preset-1", "No Image")))
        },
    ) { env ->
        env.viewModel.requestShare("preset-1")
        assertTrue(env.viewModel.state.value.showPrivacyWarning)
        env.viewModel.confirmPrivacyWarning()
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertFalse(state.showPrivacyWarning)
        assertNotNull(state.pendingShareUri)
        val shareFile = File(env.context.cacheDir, "themes")
            .listFiles()?.firstOrNull { it.name.endsWith(".nemotextheme") }
        assertNotNull(shareFile)
        val parsed = ThemeImporter(env.context).parse(shareFile!!.inputStream())
        assertTrue(parsed is ThemeImportResult.Preview)
    }

    @Test
    fun exportToNullOutputStreamFailsAndCleansUpTempFile() = runThemeTest(
        seed = { controller ->
            controller.savePresets(listOf(preset("preset-1", "No Image")))
        },
    ) { env ->
        env.viewModel.exportStreamOpener = { null }
        env.viewModel.exportToUri(android.net.Uri.parse("content://test/export"), "preset-1")
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertEquals("Export failed", state.message)
        assertFalse(state.importInProgress)
        assertNull(state.pendingExportPresetId)
        assertTrue(exportTempFiles(env.context).isEmpty())
    }

    @Test
    fun exportReportsFailureWhenCloseFailsAndCleansUpTempFile() = runThemeTest(
        seed = { controller ->
            controller.savePresets(listOf(preset("preset-1", "No Image")))
        },
    ) { env ->
        env.viewModel.exportStreamOpener = {
            object : OutputStream() {
                override fun write(b: Int) {}
                override fun close() {
                    throw IOException("close failed")
                }
            }
        }
        env.viewModel.exportToUri(android.net.Uri.parse("content://test/export"), "preset-1")
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertEquals("Export failed", state.message)
        assertNull(state.pendingExportPresetId)
        assertTrue(exportTempFiles(env.context).isEmpty())
    }

    @Test
    fun exportToUriWritesCompletePackageAndCleansUpTempFile() = runThemeTest(
        seed = { controller ->
            controller.savePresets(listOf(preset("preset-1", "No Image")))
        },
    ) { env ->
        val outFile = File(env.context.cacheDir, "export-target.nemotextheme")
        env.viewModel.exportStreamOpener = { outFile.outputStream() }
        env.viewModel.exportToUri(android.net.Uri.parse("content://test/export"), "preset-1")
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertEquals("Theme exported", state.message)
        assertTrue(outFile.isFile)
        assertTrue(ThemeImporter(env.context).parse(outFile.inputStream()) is ThemeImportResult.Preview)
        assertTrue(exportTempFiles(env.context).isEmpty())
        outFile.delete()
    }

    @Test
    fun shareWithMissingWallpaperReferenceExportsWithoutWallpaper() = runThemeTest(
        seed = { controller ->
            controller.savePresets(listOf(preset("preset-1", "Broken Ref", "missing-id")))
        },
    ) { env ->
        env.viewModel.requestShare("preset-1")
        assertTrue(env.viewModel.state.value.showPrivacyWarning)
        env.viewModel.confirmPrivacyWarning()
        advanceUntilIdle()

        val state = env.viewModel.state.value
        assertNull(state.importError)
        assertNotNull("message=${state.message} presets=${state.presets}", state.pendingShareUri)
        val shareFile = File(env.context.cacheDir, "themes")
            .listFiles()?.firstOrNull { it.name.endsWith(".nemotextheme") }
        assertNotNull(shareFile)
        val parsed = ThemeImporter(env.context).parse(shareFile!!.inputStream())
        assertTrue(parsed is ThemeImportResult.Preview)
        assertFalse((parsed as ThemeImportResult.Preview).preview.hasWallpaper)
    }
}
