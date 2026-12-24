package com.example.data

import android.content.Context
import com.example.domain.BackupEngine
import com.example.domain.DuplicateEngine
import com.example.domain.FileSystem
import com.example.domain.JournalStore
import com.example.domain.MetadataStore
import com.example.domain.MigrationEngine
import com.example.domain.ProbeGateState
import com.example.domain.RecoveryEngine
import com.example.domain.SwitchEngineMode
import com.example.domain.SwitchStateMachine
import com.example.domain.TrashManager
import com.example.domain.VaultPaths
import com.example.root.CompatibilityProbe
import com.example.root.RealFileSystem
import com.example.root.RootClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class VaultEngineBundle(
    val fs: FileSystem,
    val paths: VaultPaths,
    val globalLock: Mutex,
    val journalStore: JournalStore,
    val metadataStore: MetadataStore,
    val trashManager: TrashManager,
    val recoveryEngine: RecoveryEngine,
    val switchMachine: SwitchStateMachine,
    val duplicateEngine: DuplicateEngine,
    val migrationEngine: MigrationEngine,
    val backupEngine: BackupEngine,
    val probeGateProvider: () -> ProbeGateState
)

/**
 * Single process-wide owner of the global vault [Mutex] and engine instances.
 * Guarantees no two vault operations (including boot recovery) ever execute concurrently.
 */
object TwinSpaceEngineProvider {

    const val LEGACY_PACKAGE_NAME = "com.example"

    private val initMutex = Mutex()
    private val globalVaultLock = Mutex()

    @Volatile
    private var cachedBundle: VaultEngineBundle? = null
    @Volatile
    private var cachedBinder: android.os.IBinder? = null

    suspend fun acquire(context: Context): VaultEngineBundle? {
        val appContext = context.applicationContext
        val service = RootClient.getService(appContext).getOrNull() ?: return null
        val binder = service.asBinder()
        cachedBundle?.let { existing ->
            if (cachedBinder === binder && binder.isBinderAlive) {
                return existing
            }
        }
        runCatching { appContext.noBackupFilesDir.mkdirs() }
        runCatching { appContext.createDeviceProtectedStorageContext().noBackupFilesDir.mkdirs() }
        return initMutex.withLock {
            cachedBundle?.let { existing ->
                if (cachedBinder === binder && binder.isBinderAlive) {
                    return@withLock existing
                }
            }
            val fs = RealFileSystem(appContext, service)
            val paths = VaultPaths.DEFAULT
            val gateProvider = { CompatibilityProbe.loadProbeGate(appContext) }
            val journalStore = JournalStore(fs, paths)
            val metadataStore = MetadataStore(fs, paths)
            val trashManager = TrashManager(fs, paths)
            val recoveryEngine = RecoveryEngine(fs, paths, journalStore, metadataStore, trashManager)
            val switchMachine = SwitchStateMachine(
                fs = fs,
                paths = paths,
                globalLock = globalVaultLock,
                journalStore = journalStore,
                metadataStore = metadataStore,
                trashManager = trashManager,
                recoveryEngine = recoveryEngine,
                probeGateProvider = gateProvider
            )
            val duplicateEngine = DuplicateEngine(
                fs = fs,
                paths = paths,
                globalLock = globalVaultLock,
                journalStore = journalStore,
                metadataStore = metadataStore,
                recoveryEngine = recoveryEngine,
                probeGateProvider = gateProvider
            )
            val migrationEngine = MigrationEngine(
                fs = fs,
                paths = paths,
                globalLock = globalVaultLock,
                journalStore = journalStore,
                metadataStore = metadataStore,
                recoveryEngine = recoveryEngine,
                probeGateProvider = gateProvider
            )
            val backupEngine = BackupEngine(
                fs = fs,
                paths = paths,
                globalLock = globalVaultLock,
                journalStore = journalStore,
                metadataStore = metadataStore,
                recoveryEngine = recoveryEngine,
                probeGateProvider = gateProvider,
                defaultSwitchModeProvider = { SwitchEngineMode.BIND_MOUNT }
            )
            VaultEngineBundle(
                fs = fs,
                paths = paths,
                globalLock = globalVaultLock,
                journalStore = journalStore,
                metadataStore = metadataStore,
                trashManager = trashManager,
                recoveryEngine = recoveryEngine,
                switchMachine = switchMachine,
                duplicateEngine = duplicateEngine,
                migrationEngine = migrationEngine,
                backupEngine = backupEngine,
                probeGateProvider = gateProvider
            ).also {
                cachedBinder = binder
                cachedBundle = it
            }
        }
    }

    fun isLegacyComExampleInstalled(context: Context): Boolean {
        if (context.packageName == LEGACY_PACKAGE_NAME) return false
        return runCatching {
            context.packageManager.getPackageInfo(LEGACY_PACKAGE_NAME, 0)
            true
        }.getOrDefault(false)
    }
}
