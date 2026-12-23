package com.example.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidatorsTest {

    @Test
    fun packageNameValidation() {
        assertTrue(Validators.isValidPackageName("com.whatsapp"))
        assertTrue(Validators.isValidPackageName("org.telegram.messenger"))
        assertFalse(Validators.isValidPackageName("com.bad;rm -rf /"))
        assertFalse(Validators.isValidPackageName("../etc"))
        assertFalse(Validators.isValidPackageName("single"))
        assertFalse(Validators.isValidPackageName(""))
        assertFalse(Validators.isValidPackageName("123.bad"))
    }

    @Test
    fun slotIdAndTrashIdValidation() {
        assertTrue(Validators.isValidSlotId("main"))
        assertTrue(Validators.isValidSlotId("slot_ab12cd34"))
        assertFalse(Validators.isValidSlotId("../main"))
        assertFalse(Validators.isValidSlotId("slot with space"))
        assertFalse(Validators.isValidSlotId("a".repeat(60)))

        assertEquals("trash_1700000000_ab12cd34", Validators.validateTrashId("trash_1700000000_ab12cd34"))
        assertTrue(runCatching { Validators.validateTrashId("..") }.isFailure)
        assertTrue(runCatching { Validators.validateTrashId("foo/bar") }.isFailure)
    }

    @Test
    fun relativePathRejectsTraversalAndWindowsSeparators() {
        assertEquals("shared_prefs/prefs.xml", Validators.validateRelativePath("shared_prefs/prefs.xml"))
        assertEquals("files/a/b.txt", Validators.validateRelativePath("files/a/b.txt"))

        val badPaths = listOf(
            "",
            "/etc/passwd",
            "../evil",
            "files/../../evil",
            "files\\windows",
            "files/nul\u0000byte",
            "."
        )
        for (p in badPaths) {
            val failed = runCatching { Validators.validateRelativePath(p) }.isFailure
            assertTrue("Expected path to be rejected: '$p'", failed)
        }
    }

    @Test
    fun symlinkEscapeDetection() {
        val base = "/data/misc_ce/0/twinspace/apps/com.example.app/slots/s1.part"
        assertTrue(Validators.isSafeSymlinkTarget(base, "files/link", "target.txt"))
        assertTrue(Validators.isSafeSymlinkTarget(base, "files/sub/link", "../ok.txt"))
        assertFalse(Validators.isSafeSymlinkTarget(base, "files/link", "/data/user/0/other/secret"))
        assertFalse(Validators.isSafeSymlinkTarget(base, "files/link", "../../escape"))
        assertFalse(Validators.isSafeSymlinkTarget(base, "link", "../outside"))
    }

    @Test
    fun purgeGuardAllowsOnlyTrashAndPartInsideVault() {
        val paths = VaultPaths.DEFAULT
        assertTrue(Validators.isPurgeableTrashOrPartPath("${paths.trashRootCe()}/trash_123_abcd/data", paths))
        assertTrue(Validators.isPurgeableTrashOrPartPath("${paths.ceVault}/apps/com.foo/slots/s1.part", paths))
        assertFalse(Validators.isPurgeableTrashOrPartPath("/data/user/0/com.foo", paths))
        assertFalse(Validators.isPurgeableTrashOrPartPath("${paths.ceVault}/apps/com.foo/slots/s1", paths))
        assertFalse(Validators.isPurgeableTrashOrPartPath("${paths.trashRootCe()}/../escape", paths))
        assertFalse(Validators.isPurgeableTrashOrPartPath("/data/adb/twinspace/containers/com.foo", paths))
    }
}
