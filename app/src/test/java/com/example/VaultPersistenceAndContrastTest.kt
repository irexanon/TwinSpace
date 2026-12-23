package com.example

import android.content.Context
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.test.core.app.ApplicationProvider
import com.example.domain.VaultPaths
import com.example.root.CompatibilityProbe
import com.example.ui.theme.TwinThemePresets
import com.example.ui.theme.toM3ColorScheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class VaultPersistenceAndContrastTest {

    @Test
    fun defaultVaultPaths_liveInsideRegisteredTwinSpacePackageNoBackupDir() {
        val defaults = VaultPaths.DEFAULT
        assertTrue(
            "CE vault must live inside com.irexanon.twinspace/no_backup/ so Android PackageManagerService never wipes it on reboot",
            defaults.ceVault.startsWith("/data/user/0/com.irexanon.twinspace/no_backup/")
        )
        assertTrue(
            "DE vault must live inside com.irexanon.twinspace/no_backup/ on /data/user_de/0",
            defaults.deVault.startsWith("/data/user_de/0/com.irexanon.twinspace/no_backup/")
        )
        assertFalse(defaults.ceVault.contains(".twinspace_vault"))
    }

    @Test
    fun loadProbeGate_invalidatesOldTopLevelVaultPath() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val gateFile = File(context.noBackupFilesDir, "probe_gate.json")
        gateFile.parentFile?.mkdirs()
        gateFile.writeText(
            JSONObject().apply {
                put("ceVaultPath", "/data/user/0/.twinspace_vault")
                put("deVaultPath", "/data/misc_de/0/twinspace")
                put("cePassed", true)
                put("dePassed", true)
                put("extPassed", true)
                put("rebootVerified", true)
                put("ceRebootOk", true)
                put("deRebootOk", true)
                put("extRebootOk", true)
            }.toString()
        )

        val gate = CompatibilityProbe.loadProbeGate(context)
        assertFalse("Old .twinspace_vault probe gate must be invalidated", gate.canMutateAccounts)
        assertFalse(gate.cePassed)
        assertFalse(gate.dePassed)
        assertFalse(gate.rebootVerified)
    }

    @Test
    fun loadRebootState_ignoresStaleSentinelsFromOldVaultPaths() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val persistFile = File(context.noBackupFilesDir, "probe_persist.json")
        persistFile.parentFile?.mkdirs()
        persistFile.writeText(
            JSONObject().apply {
                put("bootId", "boot-1")
                put("createdAtMs", 1234L)
                put(
                    "entries",
                    JSONArray().put(
                        JSONObject()
                            .put("key", "ce")
                            .put("label", "CE")
                            .put("parentPath", "/data/user/0/.twinspace_vault")
                            .put("sentinelDirPath", "/data/user/0/.twinspace_vault/.twinspace_persist_abc")
                            .put("sentinelFilePath", "/data/user/0/.twinspace_vault/.twinspace_persist_abc/marker.txt")
                            .put("createdParent", false)
                            .put("dirDev", 1L)
                            .put("dirIno", 2L)
                            .put("fileDev", 1L)
                            .put("fileIno", 3L)
                            .put("nonce", "abc")
                    )
                )
            }.toString()
        )

        assertNull("Stale reboot sentinel from old vault path must be ignored", CompatibilityProbe.loadRebootState(context))
    }

    @Test
    fun allThemePresets_maintainAccessiblePrimaryButtonContrast() {
        fun contrast(a: Color, b: Color): Float {
            val l1 = maxOf(a.luminance(), b.luminance())
            val l2 = minOf(a.luminance(), b.luminance())
            return (l1 + 0.05f) / (l2 + 0.05f)
        }

        for (preset in TwinThemePresets.all) {
            val darkScheme = preset.dark.toM3ColorScheme()
            val lightScheme = preset.light.toM3ColorScheme()
            val darkRatio = contrast(darkScheme.onPrimary, darkScheme.primary)
            val lightRatio = contrast(lightScheme.onPrimary, lightScheme.primary)
            assertTrue(
                "Preset ${preset.id} dark primary contrast too low: $darkRatio",
                darkRatio >= 4.5f
            )
            assertTrue(
                "Preset ${preset.id} light primary contrast too low: $lightRatio",
                lightRatio >= 4.5f
            )
        }
        val cleanDark = TwinThemePresets.byId("clean").dark.toM3ColorScheme()
        assertEquals(Color(0xFF0B1220), cleanDark.onPrimary)
    }
}
