package io.github.catlinux.keynexa.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.catlinux.keynexa.app.cloud.CloudBackupHook
import io.github.catlinux.keynexa.app.cloud.CloudSyncHook
import io.github.catlinux.keynexa.app.nav.Navigator
import io.github.catlinux.keynexa.app.nav.Screen
import io.github.catlinux.keynexa.app.security.AutoLock
import io.github.catlinux.keynexa.app.security.BiometricKeys
import io.github.catlinux.keynexa.app.security.BiometricStore
import io.github.catlinux.keynexa.app.security.BiometricUnlock
import io.github.catlinux.keynexa.app.security.CodesKeys
import io.github.catlinux.keynexa.app.security.LockTimer
import io.github.catlinux.keynexa.app.settings.AppSettings
import io.github.catlinux.keynexa.app.vault.KnownVaultsStore
import io.github.catlinux.keynexa.kdbx.KotpassKdbxEngine
import io.github.catlinux.keynexa.platform.FileBackupStore
import io.github.catlinux.keynexa.platform.FileMergedCopies
import io.github.catlinux.keynexa.platform.FileSaveJournal
import io.github.catlinux.keynexa.platform.SafStoragePort
import io.github.catlinux.keynexa.platform.SafVaultAccess
import io.github.catlinux.keynexa.platform.codes.CodesCopy
import io.github.catlinux.keynexa.platform.codes.CodesStore
import io.github.catlinux.keynexa.session.KnownVault
import io.github.catlinux.keynexa.session.SessionState
import io.github.catlinux.keynexa.session.SessionSyncLocal
import io.github.catlinux.keynexa.session.VaultReaders
import io.github.catlinux.keynexa.session.VaultSession
import io.github.catlinux.keynexa.sync.ConflictMerger
import io.github.catlinux.keynexa.sync.KeePassMerger
import io.github.catlinux.keynexa.sync.SafeSaver
import io.github.catlinux.keynexa.sync.SaveRecovery
import io.github.catlinux.keynexa.sync.SyncLocal
import io.github.catlinux.keynexa.sync.VaultReader
import io.github.catlinux.keynexa.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import java.io.File
import java.util.concurrent.Executors

/** Builds and holds the app's long-lived objects. Private data goes under `noBackupFilesDir`. */
class AppContainer(
    context: Context,
) {
    private val appContext = context.applicationContext

    val storage = SafStoragePort(appContext)
    val access = SafVaultAccess(appContext, storage)
    val knownVaults = KnownVaultsStore(appContext)
    val engine = KotpassKdbxEngine()

    val navigator = Navigator()
    val settings = AppSettings(appContext)
    val session: VaultSession

    val biometric =
        BiometricUnlock(
            context = appContext,
            keys = BiometricKeys(appContext),
            store = BiometricStore(File(appContext.noBackupFilesDir, "biometric"), now = System::currentTimeMillis),
            passwordDays = { settings.values.biometricPasswordDays },
        )

    private val codesScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val codesKeys = CodesKeys(appContext)

    val codesStore = CodesStore(File(appContext.noBackupFilesDir, "codes"))

    /** The encrypted copy of the codes (ADR-0017); the codes screen reads it with the fingerprint. */
    val codesCopy =
        CodesCopy(
            keys = codesKeys,
            store = codesStore,
            scope = codesScope,
            onChange = ::refreshCodesShortcut,
        )

    /** The vaults to choose from when the Codes shortcut or button found more than one with a copy. */
    var codesChoice by mutableStateOf<List<KnownVault>?>(null)
        private set

    /** True while the app is in front; the vault is only looked at for outside changes then. */
    var visible by mutableStateOf(false)

    private val lockTimer =
        object : LockTimer {
            private val handler = Handler(Looper.getMainLooper())

            override fun start(
                delayMillis: Long,
                action: () -> Unit,
            ) {
                cancel()
                handler.postDelayed({ action() }, delayMillis)
            }

            override fun cancel() {
                handler.removeCallbacksAndMessages(null)
            }
        }

    val autoLock =
        AutoLock(
            settings = { settings.values },
            now = SystemClock::elapsedRealtime,
            timer = lockTimer,
            lock = ::lockNow,
        )

    init {
        val privateDir = appContext.noBackupFilesDir
        val backups = FileBackupStore(File(privateDir, "backups"))
        val journal = FileSaveJournal(File(privateDir, "journal"))
        val mergedCopies = FileMergedCopies(File(privateDir, "merged-copies"))
        val keeper = KeePassMerger()
        val worker =
            Executors.newSingleThreadExecutor { task ->
                Thread(task, "keynexa-vault").apply { isDaemon = true }
            }
        session =
            VaultSession(
                storage = storage,
                engine = engine,
                readers =
                    VaultReaders(
                        patient = VaultReader(storage, engine),
                        quick = VaultReader(storage, engine, retryDelaysMillis = emptyList()),
                    ),
                recovery = SaveRecovery(storage, engine, backups, journal),
                saver = SafeSaver(storage, engine, backups, journal, merger = keeper),
                backups = backups,
                vaultMerger = keeper,
                conflicts = ConflictMerger(storage, engine, keeper, mergedCopies),
                afterSave = {
                    CloudBackupHook.onSaved(appContext, it) { storage.read(it.location) }
                    CloudSyncHook.onSaved(appContext, it, syncLocal())
                },
                executor = worker,
                now = System::currentTimeMillis,
            )
        followOpenVaults()
        refreshCodesShortcut()
    }

    /**
     * The shortcut exists only while a copy does. It runs after every change to a copy and at start, so the launcher
     * never offers a way to the codes that would find nothing.
     */
    private fun refreshCodesShortcut() {
        val any = knownVaults.all().any { codesCopy.hasCopy(it.location.value) }
        CodesShortcut.update(appContext, any)
    }

    /**
     * Opens the codes from outside any vault, as the launcher shortcut asks: with a single copy, its screen; with
     * several, the choice of vault; with none, the start screen. The screen itself asks for the fingerprint.
     */
    fun openCodes() {
        val vaults = knownVaults.all().filter { codesCopy.hasCopy(it.location.value) }
        navigator.reset()
        when (vaults.size) {
            0 -> Unit
            1 -> navigator.push(Screen.LockedCodes(vaults.single()))
            else -> codesChoice = vaults
        }
    }

    /** The user picked the vault of the pending choice. */
    fun chooseCodesVault(vault: KnownVault) {
        codesChoice = null
        navigator.reset()
        navigator.push(Screen.LockedCodes(vault))
    }

    fun dismissCodesChoice() {
        codesChoice = null
    }

    /**
     * Writes the codes copy whenever the open vault becomes a new object: a fresh open, a save that changed it or a
     * reload from disk. The identity check (not equality) avoids walking the whole vault on every state change.
     */
    private fun followOpenVaults() {
        var previous: Vault? = null
        val watched =
            session.state
                .onEach { state ->
                    if (state is SessionState.Open) {
                        if (state.current !== previous) {
                            previous = state.current
                            codesCopy.refresh(state.vault.location.value, state.current)
                        }
                    } else {
                        previous = null
                    }
                }
        watched.launchIn(codesScope)
    }

    /** The open vault as the cloud reconciler sees it; the screens' triggers pass it to [CloudSyncHook]. */
    fun syncLocal(): SyncLocal = SessionSyncLocal(session, storage)

    /** Locks an open vault: clears the clipboard, wipes the credentials and returns to the home screen. */
    fun lockNow() {
        if (session.state.value !is SessionState.Open) return
        ClipboardGuard.clearNow(appContext)
        session.lock()
        navigator.reset()
    }
}
