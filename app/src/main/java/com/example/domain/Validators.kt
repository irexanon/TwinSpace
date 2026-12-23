package com.example.domain

/**
 * Strict validation for package names, slot IDs, trash IDs, display labels,
 * and archive relative paths. Rejects traversal, symlinks, NULs, and leading dashes.
 */
object Validators {

    private val PACKAGE_REGEX =
        Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

    private val SLOT_ID_REGEX = Regex("^[a-z][a-z0-9_]{0,39}$")

    private val TRASH_ID_REGEX = Regex("^trash_[0-9]+_[a-z0-9]{4,16}$")

    fun validatePackageName(pkg: String): String {
        require(pkg.length in 3..200) { "Invalid package name length" }
        require(!pkg.contains("..") && !pkg.contains('/') && !pkg.contains('\u0000')) {
            "Invalid package name characters"
        }
        require(PACKAGE_REGEX.matches(pkg)) { "Invalid package name: $pkg" }
        return pkg
    }

    fun isValidPackageName(pkg: String): Boolean =
        pkg.length in 3..200 &&
            !pkg.contains("..") &&
            PACKAGE_REGEX.matches(pkg)

    fun validateSlotId(slotId: String): String {
        require(SLOT_ID_REGEX.matches(slotId)) { "Invalid slot id: $slotId" }
        return slotId
    }

    fun isValidSlotId(slotId: String): Boolean = SLOT_ID_REGEX.matches(slotId)

    fun validateTrashId(trashId: String): String {
        require(TRASH_ID_REGEX.matches(trashId)) { "Invalid trash id: $trashId" }
        return trashId
    }

    fun sanitizeDisplayName(raw: String, fallback: String): String {
        val cleaned = raw
            .replace(Regex("[\\u0000-\\u001F\\u007F]"), "")
            .trim()
            .take(32)
        return cleaned.ifEmpty { fallback.take(32) }
    }

    /**
     * Validates a relative path extracted from a backup archive or copied tree.
     * Rejects absolute paths, traversal (`..`), backslashes, NUL bytes, empty segments, and `.`.
     */
    fun validateRelativePath(rel: String): String {
        require(rel.isNotEmpty() && rel.length <= 2048) { "Invalid archive path length" }
        require(!rel.startsWith('/') && !rel.startsWith('\\')) { "Absolute path rejected: $rel" }
        require(!rel.contains('\\') && !rel.contains('\u0000')) { "Forbidden char in path: $rel" }
        require(!Regex("^[a-zA-Z]:").containsMatchIn(rel)) { "Drive prefix rejected: $rel" }
        val parts = rel.split('/')
        for (part in parts) {
            require(part.isNotEmpty() && part != "." && part != "..") {
                "Path traversal or empty segment rejected: $rel"
            }
        }
        return rel
    }

    /**
     * Validates that a symlink target stored inside a backup/restore tree cannot escape [rootDir].
     */
    fun isSafeSymlinkTarget(rootDir: String, linkRelPath: String, target: String): Boolean {
        if (target.isEmpty() || target.contains('\u0000')) return false
        if (target.startsWith('/')) {
            // Only allow absolute symlinks pointing strictly inside rootDir.
            val normRoot = rootDir.trimEnd('/') + "/"
            return target.startsWith(normRoot) && !target.split('/').any { it == ".." }
        }
        // Compute normalized depth starting from link's parent directory relative to root.
        val parentParts = linkRelPath.split('/').dropLast(1).toMutableList()
        for (seg in target.split('/')) {
            when (seg) {
                "", "." -> continue
                ".." -> {
                    if (parentParts.isEmpty()) return false // escapes root!
                    parentParts.removeAt(parentParts.lastIndex)
                }
                else -> parentParts.add(seg)
            }
        }
        return true
    }

    /**
     * Returns true ONLY if [path] is strictly inside a TwinSpace `trash/` directory
     * or is a `.part` staging directory inside a TwinSpace vault root.
     */
    fun isPurgeableTrashOrPartPath(path: String, paths: VaultPaths): Boolean {
        if (path.contains("..") || path.contains('\u0000')) return false
        val clean = path.trimEnd('/')
        val trashRoots = listOf(
            "${paths.ceVault}/trash/",
            "${paths.deVault}/trash/",
            "${paths.extVault}/trash/",
            "${paths.bindVault}/trash/"
        )
        if (trashRoots.any { clean.startsWith(it) && clean.length > it.length }) {
            return true
        }
        val vaultRoots = listOf(
            "${paths.ceVault}/apps/",
            "${paths.deVault}/apps/",
            "${paths.extVault}/apps/",
            "${paths.bindVault}/apps/"
        )
        if (vaultRoots.any { clean.startsWith(it) } && clean.endsWith(".part")) {
            return true
        }
        val bindAppsPrefix = "${paths.bindVault}/apps/"
        if (clean.startsWith(bindAppsPrefix)) {
            val rel = clean.removePrefix(bindAppsPrefix)
            if (rel.split('/').any { it.endsWith(".part") }) {
                return true
            }
        }
        return false
    }
}
