package com.example.domain

/**
 * Single source of truth for all TwinSpace vault, live app, trash, journal, and legacy paths.
 * Overridable in unit tests so [FakeFileSystem] runs in an isolated sandbox prefix.
 */
data class VaultPaths(
    val liveCeRoot: String = "/data/user/0",
    val liveDeRoot: String = "/data/user_de/0",
    val liveExtRoot: String = "/data/media/0/Android/data",
    val ceVault: String = "/data/user/0/com.irexanon.twinspace/no_backup/vault",
    val deVault: String = "/data/user_de/0/com.irexanon.twinspace/no_backup/vault",
    val extVault: String = "/data/media/0/.twinspace",
    val legacyVault: String = "/data/adb/twinspace/containers"
) {
    companion object {
        val DEFAULT = VaultPaths()
    }

    fun journalFile(): String = "$ceVault/journal.json"
    fun migrationStateFile(): String = "$ceVault/migration_state.json"

    fun liveCe(pkg: String): String = "$liveCeRoot/${Validators.validatePackageName(pkg)}"
    fun liveDe(pkg: String): String = "$liveDeRoot/${Validators.validatePackageName(pkg)}"
    fun liveExt(pkg: String): String = "$liveExtRoot/${Validators.validatePackageName(pkg)}"

    fun appDirCe(pkg: String): String = "$ceVault/apps/${Validators.validatePackageName(pkg)}"
    fun appDirDe(pkg: String): String = "$deVault/apps/${Validators.validatePackageName(pkg)}"
    fun appDirExt(pkg: String): String = "$extVault/apps/${Validators.validatePackageName(pkg)}"

    fun metaFile(pkg: String): String = "${appDirCe(pkg)}/meta.json"

    fun slotsDirCe(pkg: String): String = "${appDirCe(pkg)}/slots"
    fun slotsDirDe(pkg: String): String = "${appDirDe(pkg)}/slots"
    fun slotsDirExt(pkg: String): String = "${appDirExt(pkg)}/slots"

    fun slotCe(pkg: String, slotId: String): String =
        "${slotsDirCe(pkg)}/${Validators.validateSlotId(slotId)}"
    fun slotDe(pkg: String, slotId: String): String =
        "${slotsDirDe(pkg)}/${Validators.validateSlotId(slotId)}"
    fun slotExt(pkg: String, slotId: String): String =
        "${slotsDirExt(pkg)}/${Validators.validateSlotId(slotId)}"

    fun slotCeTmp(pkg: String, slotId: String): String =
        "${slotsDirCe(pkg)}/${Validators.validateSlotId(slotId)}.swap_tmp"
    fun slotDeTmp(pkg: String, slotId: String): String =
        "${slotsDirDe(pkg)}/${Validators.validateSlotId(slotId)}.swap_tmp"
    fun slotExtTmp(pkg: String, slotId: String): String =
        "${slotsDirExt(pkg)}/${Validators.validateSlotId(slotId)}.swap_tmp"

    fun slotCePart(pkg: String, slotId: String): String =
        "${slotsDirCe(pkg)}/${Validators.validateSlotId(slotId)}.part"
    fun slotDePart(pkg: String, slotId: String): String =
        "${slotsDirDe(pkg)}/${Validators.validateSlotId(slotId)}.part"
    fun slotExtPart(pkg: String, slotId: String): String =
        "${slotsDirExt(pkg)}/${Validators.validateSlotId(slotId)}.part"

    fun trashRootCe(): String = "$ceVault/trash"
    fun trashRootDe(): String = "$deVault/trash"
    fun trashRootExt(): String = "$extVault/trash"

    fun trashDirCe(trashId: String): String = "${trashRootCe()}/${Validators.validateTrashId(trashId)}"
    fun trashDirDe(trashId: String): String = "${trashRootDe()}/${Validators.validateTrashId(trashId)}"
    fun trashDirExt(trashId: String): String = "${trashRootExt()}/${Validators.validateTrashId(trashId)}"
    fun trashManifest(trashId: String): String = "${trashDirCe(trashId)}/trash_meta.json"

    fun legacyAppDir(pkg: String): String = "$legacyVault/${Validators.validatePackageName(pkg)}"
    fun legacyMetaFile(pkg: String): String = "${legacyAppDir(pkg)}/meta.json"
    fun legacySlotDir(pkg: String, slotId: String): String =
        "${legacyAppDir(pkg)}/slots/${Validators.validateSlotId(slotId)}"
}
