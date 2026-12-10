package io.github.catlinux.keynexa.platform.codes

import io.github.catlinux.keynexa.vault.CodesSnapshot
import io.github.catlinux.keynexa.vault.Vault
import io.github.catlinux.keynexa.vault.codesSnapshot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.time.Instant
import javax.crypto.Cipher

/** What opening the copy gave: the snapshot for the screen, or the fact that it could not be read. */
sealed interface CodesOpen {
    class Ok(
        val snapshot: CodesSnapshot,
    ) : CodesOpen

    data object Unreadable : CodesOpen
}

/** The last problem with the copy, in terms a screen can explain: never a value from the vault. */
enum class CodesCopyProblem {
    /** The codes key could not be created or used. */
    KeyUnavailable,

    /** The copy could not be written; the previous one is still there. */
    WriteFailed,
}

/**
 * The encrypted copy of a vault's codes (ADR-0017): whether the option is on, when the copy is written and when it
 * is forgotten. Every write runs off the main thread, one at a time and in the order it was submitted; a failure keeps
 * the previous copy and is published in [problem] without a value. Nothing here is logged.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("TooManyFunctions")
class CodesCopy(
    private val keys: CodesKeyring,
    private val store: CodesStore,
    private val scope: CoroutineScope,
    private val now: () -> Instant = Instant::now,
    dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onChange: () -> Unit = {},
) {
    /** One task at a time, in submission order: an enable and the disable after it cannot end swapped. */
    private val serial = dispatcher.limitedParallelism(1)
    private val mutableProblem = MutableStateFlow<CodesCopyProblem?>(null)

    /** The last problem, or null after the last operation went well. */
    val problem: StateFlow<CodesCopyProblem?> = mutableProblem.asStateFlow()

    fun isEnabled(location: String): Boolean = store.enabled(codesAliasFor(location))

    /** There is a copy to open for [location]: the option is on and the file is there. */
    fun hasCopy(location: String): Boolean {
        val alias = codesAliasFor(location)
        return store.enabled(alias) && store.hasCopy(alias)
    }

    /**
     * The codes in the copy of [location], decrypted with [cipher] already authorised by the biometric prompt. The
     * plaintext bytes are zeroed before returning; a damaged copy, or a cipher that does not open it, gives
     * [CodesOpen.Unreadable].
     */
    fun open(
        location: String,
        cipher: Cipher,
    ): CodesOpen {
        val alias = codesAliasFor(location)
        var plain: ByteArray? = null
        return try {
            val file = store.read(alias) ?: return CodesOpen.Unreadable
            plain = CodesCrypto.open(file, cipher, CodesCrypto.aadFor(alias)) ?: return CodesOpen.Unreadable
            CodesSnapshot.decode(plain)?.let(CodesOpen::Ok) ?: CodesOpen.Unreadable
        } catch (failure: IOException) {
            CodesOpen.Unreadable
        } finally {
            plain?.fill(0)
        }
    }

    /**
     * The copy no longer opens (new fingerprints, unreadable file): the copy and the key are deleted, the option stays
     * on, and the next unlock with the master password writes it again. Nothing of the copy is reported.
     */
    fun invalidate(location: String) {
        val alias = codesAliasFor(location)
        submit {
            runCatching { keys.delete(alias) }
            store.deleteCopy(alias)
            mutableProblem.value = null
            onChange()
        }
    }

    /** Turns the option on for [location] and writes the first copy. */
    fun enable(
        location: String,
        vault: Vault,
    ) {
        val alias = codesAliasFor(location)
        submit {
            store.setEnabled(alias, true)
            writeCopy(alias, vault)
        }
    }

    /** Turns the option off: the copy, the mark and the key are deleted. */
    fun disable(location: String) = discard(location)

    /** The vault left the list: the copy, the mark and the key are deleted. */
    fun forget(location: String) = discard(location)

    /** Writes a fresh copy when the option is on; without the option, nothing is written. */
    fun refresh(
        location: String,
        vault: Vault,
    ) {
        val alias = codesAliasFor(location)
        submit { writeCopy(alias, vault) }
    }

    private fun discard(location: String) {
        val alias = codesAliasFor(location)
        submit {
            runCatching { keys.delete(alias) }
            store.delete(alias)
            mutableProblem.value = null
            onChange()
        }
    }

    // The Keystore, the files and the launcher's shortcuts can fail in ways no signature declares. Uncaught, such a
    // failure would end the process, and again at every unlock, which refreshes the copy.
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private fun submit(block: () -> Unit) {
        scope.launch(serial) {
            try {
                block()
            } catch (unexpected: RuntimeException) {
                mutableProblem.value = CodesCopyProblem.KeyUnavailable
            }
        }
    }

    @Suppress("SwallowedException")
    private fun writeCopy(
        alias: String,
        vault: Vault,
    ) {
        if (!store.enabled(alias)) return
        val snapshot = vault.codesSnapshot(now())
        var plain: ByteArray? = null
        try {
            plain = snapshot.encode()
            val sealed = CodesCrypto.seal(plain, keys.publicKey(alias), CodesCrypto.aadFor(alias))
            store.write(alias, sealed)
            mutableProblem.value = null
        } catch (failure: GeneralSecurityException) {
            mutableProblem.value = CodesCopyProblem.KeyUnavailable
        } catch (unavailable: ProviderException) {
            mutableProblem.value = CodesCopyProblem.KeyUnavailable
        } catch (failure: IOException) {
            mutableProblem.value = CodesCopyProblem.WriteFailed
        } finally {
            plain?.fill(0)
            snapshot.wipe()
            onChange()
        }
    }
}
