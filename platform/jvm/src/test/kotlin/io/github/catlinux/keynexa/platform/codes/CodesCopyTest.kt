package io.github.catlinux.keynexa.platform.codes

import io.github.catlinux.keynexa.vault.CodesSnapshot
import io.github.catlinux.keynexa.vault.Entry
import io.github.catlinux.keynexa.vault.FieldValue
import io.github.catlinux.keynexa.vault.FormatVersion
import io.github.catlinux.keynexa.vault.Group
import io.github.catlinux.keynexa.vault.Kdf
import io.github.catlinux.keynexa.vault.TotpConfig
import io.github.catlinux.keynexa.vault.Vault
import io.github.catlinux.keynexa.vault.VaultFormat
import io.github.catlinux.keynexa.vault.VaultMeta
import io.github.catlinux.keynexa.vault.toOtpAuthUri
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStoreException
import java.security.PublicKey
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Executors
import javax.crypto.Cipher
import kotlin.coroutines.CoroutineContext
import io.github.catlinux.keynexa.vault.Cipher as VaultCipher

/**
 * The policy of the codes copy: nothing without the option, a copy the private key opens when it is on, and every
 * trace deleted with the option or with the vault. The key is a software RSA pair and the files a temporary folder.
 */
class CodesCopyTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val location = "content://example/tree/codes.kdbx"
    private val alias = codesAliasFor(location)
    private val sentinel = "content://example/tree/sentinel.kdbx"
    private val writtenAt: Instant = Instant.ofEpochSecond(WRITTEN_AT_SECONDS)
    private val dir: File by lazy { folder.newFolder() }

    @Test
    fun withoutTheOptionNothingIsWritten() {
        val store = store()
        val copy = copy(store)

        copy.refresh(location, vault())

        assertFalse(store.enabled(alias))
        assertNull(store.read(alias))
        assertNull(copy.problem.value)
    }

    @Test
    fun enablingWritesACopyThatThePrivateKeyOpens() {
        val keys = SoftwareKeyring()
        val store = store()
        val copy = copy(store, keys)

        copy.enable(location, vault())

        assertTrue(store.enabled(alias))
        assertNull(copy.problem.value)
        val snapshot = decode(store.read(alias), keys)
        assertEquals(writtenAt, snapshot.writtenAt)
        assertEquals(listOf("GitHub"), snapshot.items.map { it.title })
        assertEquals(listOf("ana"), snapshot.items.map { it.account })
        val item = snapshot.items.single()
        assertArrayEquals(SECRET, item.config.secret)
        snapshot.wipe()
    }

    @Test
    fun refreshingRewritesTheCopyWhenTheOptionIsOn() {
        val keys = SoftwareKeyring()
        val store = store()
        val copy = copy(store, keys)
        copy.enable(location, vault(title = "GitHub"))

        copy.refresh(location, vault(title = "GitHub again"))

        val snapshot = decode(store.read(alias), keys)
        assertEquals(listOf("GitHub again"), snapshot.items.map { it.title })
        snapshot.wipe()
    }

    @Test
    fun theFileNeverHoldsTheSecretInClear() {
        val store = store()
        copy(store).enable(location, vault())

        val file = requireNotNull(store.read(alias))

        assertFalse(contains(file, SECRET))
        assertFalse(contains(file, "GitHub".toByteArray()))
        assertFalse(contains(file, "ana".toByteArray()))
    }

    @Test
    fun disablingDeletesTheCopyTheMarkAndTheKey() {
        val keys = SoftwareKeyring()
        val store = store()
        val copy = copy(store, keys)
        copy.enable(location, vault())

        copy.disable(location)

        assertFalse(store.enabled(alias))
        assertNull(store.read(alias))
        assertTrue(alias in keys.deleted)
    }

    @Test
    fun forgettingDeletesTheCopyTheMarkAndTheKey() {
        val keys = SoftwareKeyring()
        val store = store()
        val copy = copy(store, keys)
        copy.enable(location, vault())

        copy.forget(location)

        assertFalse(store.enabled(alias))
        assertNull(store.read(alias))
        assertTrue(alias in keys.deleted)
    }

    @Test
    fun aFailedKeyKeepsThePreviousCopyAndPublishesTheProblem() {
        val store = store()
        copy(store).enable(location, vault())
        val previous = requireNotNull(store.read(alias))
        val broken = copy(store, SoftwareKeyring(KeyStoreException("unavailable")))

        broken.refresh(location, vault(title = "Another"))

        assertEquals(CodesCopyProblem.KeyUnavailable, broken.problem.value)
        assertArrayEquals(previous, requireNotNull(store.read(alias)))
    }

    @Test
    fun anUndeclaredFailureIsReportedAndTheQueueGoesOn() {
        val store = store()
        val failing =
            object : CodesKeyring {
                override fun publicKey(alias: String): PublicKey = error("vendor keystore")

                override fun delete(alias: String) = Unit
            }
        val copy = copy(store, failing)

        copy.enable(location, vault())

        assertEquals(CodesCopyProblem.KeyUnavailable, copy.problem.value)
        copy.disable(location)
        assertFalse(store.enabled(alias))
        assertNull(copy.problem.value)
    }

    @Test
    fun hasCopyNeedsTheOptionOnAndTheFile() {
        val store = store()
        val copy = copy(store)

        assertFalse(copy.hasCopy(location))

        copy.enable(location, vault())
        assertTrue(copy.hasCopy(location))

        store.deleteCopy(alias)
        assertFalse(copy.hasCopy(location))
    }

    @Test
    fun openingTheCopyWithTheAuthorisedKeyGivesTheSnapshot() {
        val keys = SoftwareKeyring()
        val store = store()
        copy(store, keys).enable(location, vault())

        val result = copy(store, keys).open(location, keys.decryptCipher())

        val opened = result as CodesOpen.Ok
        assertEquals(writtenAt, opened.snapshot.writtenAt)
        assertEquals(listOf("GitHub"), opened.snapshot.items.map { it.title })
        val item = opened.snapshot.items.single()
        assertArrayEquals(SECRET, item.config.secret)
        opened.snapshot.wipe()
    }

    @Test
    fun anAlteredCopyCannotBeOpened() {
        val keys = SoftwareKeyring()
        val store = store()
        copy(store, keys).enable(location, vault())
        val file = File(dir, alias + COPY_SUFFIX)
        val bytes = file.readBytes()
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        file.writeBytes(bytes)

        val result = copy(store, keys).open(location, keys.decryptCipher())

        assertEquals(CodesOpen.Unreadable, result)
    }

    /**
     * A key that can no longer be used, or a copy that does not open, is deleted with its key, but the option stays on:
     * the next unlock with the master password writes the copy again, because the key is created when it is asked for.
     */
    @Test
    fun invalidatingKeepsTheOptionOnAndTheNextRefreshWritesTheCopyAgain() {
        val keys = SoftwareKeyring()
        val store = store()
        val copy = copy(store, keys)
        copy.enable(location, vault())

        copy.invalidate(location)

        assertFalse(store.hasCopy(alias))
        assertTrue(store.enabled(alias))
        assertTrue(alias in keys.deleted)
        assertNull(copy.problem.value)

        copy.refresh(location, vault())
        assertTrue(store.hasCopy(alias))
        val snapshot = decode(store.read(alias), keys)
        assertEquals(writtenAt, snapshot.writtenAt)
        snapshot.wipe()
    }

    /**
     * The queue runs on a real dispatcher, so an enable and the disable sent right after it would race were they not
     * serialised. The copy of [sentinel], sent last, marks that both have finished.
     */
    @Test
    fun enablingAndThenDisablingLeavesTheOptionOffWithoutCopy() {
        val dispatcher = Executors.newFixedThreadPool(THREADS).asCoroutineDispatcher()
        try {
            val store = store()
            val copy = copy(store, dispatcher = dispatcher)

            copy.enable(location, vault())
            copy.disable(location)
            copy.enable(sentinel, vault())
            awaitCopy(store, codesAliasFor(sentinel))

            assertFalse(store.enabled(alias))
            assertNull(store.read(alias))
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun disablingAndThenEnablingLeavesTheOptionOnWithCopy() {
        val dispatcher = Executors.newFixedThreadPool(THREADS).asCoroutineDispatcher()
        try {
            val store = store()
            val copy = copy(store, dispatcher = dispatcher)

            copy.disable(location)
            copy.enable(location, vault())
            copy.enable(sentinel, vault())
            awaitCopy(store, codesAliasFor(sentinel))

            assertTrue(store.enabled(alias))
            assertNotNull(store.read(alias))
        } finally {
            dispatcher.close()
        }
    }

    /** Waits, with a limit, for the copy of [alias] to be on disk: everything submitted before it is done. */
    private fun awaitCopy(
        store: CodesStore,
        alias: String,
    ) {
        val deadline = System.nanoTime() + AWAIT_TIMEOUT_NANOS
        // On Windows the file can be held for a moment right after the rename (an antivirus scan, for instance).
        while (runCatching { store.read(alias) }.getOrNull() == null) {
            check(System.nanoTime() < deadline) { "The queued copy was not written in time" }
            Thread.sleep(AWAIT_STEP_MILLIS)
        }
    }

    private fun store(): CodesStore = CodesStore(dir)

    private fun copy(
        store: CodesStore,
        keys: CodesKeyring = SoftwareKeyring(),
        dispatcher: CoroutineDispatcher = InlineDispatcher,
    ): CodesCopy =
        CodesCopy(
            keys = keys,
            store = store,
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            now = { writtenAt },
            dispatcher = dispatcher,
        )

    private fun decode(
        file: ByteArray?,
        keys: SoftwareKeyring,
    ): CodesSnapshot {
        val plain =
            requireNotNull(
                CodesCrypto.open(requireNotNull(file), keys.decryptCipher(), CodesCrypto.aadFor(alias)),
            )
        try {
            return requireNotNull(CodesSnapshot.decode(plain))
        } finally {
            plain.fill(0)
        }
    }

    private fun vault(title: String = "GitHub"): Vault {
        val entry =
            Entry(
                id = ENTRY_ID,
                fields =
                    mapOf(
                        Entry.TITLE to FieldValue(title),
                        Entry.USER_NAME to FieldValue("user"),
                        OTP_FIELD to FieldValue(TotpConfig(SECRET.copyOf(), issuer = "GitHub").toOtpAuthUri("ana")),
                    ),
            )
        return Vault(
            format = VaultFormat(FormatVersion(4, 0), VaultCipher.Aes256, Kdf.AesKdf(KDF_ROUNDS)),
            meta = VaultMeta(name = "Test"),
            root = Group(id = ROOT_ID, name = "Root", entries = listOf(entry)),
        )
    }

    private fun contains(
        haystack: ByteArray,
        needle: ByteArray,
    ): Boolean =
        (0..haystack.size - needle.size).any { start ->
            needle.indices.all { offset -> haystack[start + offset] == needle[offset] }
        }

    /** Runs the task in the calling thread, so the serialised queue is drained before the operation returns. */
    private object InlineDispatcher : CoroutineDispatcher() {
        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) = block.run()
    }

    /** The codes key in software: a pair whose public half encrypts and whose private half opens. */
    private class SoftwareKeyring(
        private val failure: GeneralSecurityException? = null,
    ) : CodesKeyring {
        private val pair: KeyPair =
            KeyPairGenerator
                .getInstance(ALGORITHM)
                .apply { initialize(KEY_BITS) }
                .generateKeyPair()

        val deleted: MutableSet<String> = mutableSetOf()

        override fun publicKey(alias: String): PublicKey {
            failure?.let { throw it }
            return pair.public
        }

        override fun delete(alias: String) {
            deleted += alias
        }

        fun decryptCipher(): Cipher =
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, pair.private, CodesCrypto.oaepSpec())
            }
    }

    private companion object {
        const val OTP_FIELD = "otp"
        const val ALGORITHM = "RSA"
        const val TRANSFORMATION = "RSA/ECB/OAEPPadding"
        const val COPY_SUFFIX = ".codes"
        const val KEY_BITS = 2048
        const val KDF_ROUNDS = 1000L
        const val WRITTEN_AT_SECONDS = 1_766_000_000L
        const val THREADS = 4
        const val AWAIT_STEP_MILLIS = 10L
        const val AWAIT_TIMEOUT_NANOS = 10_000_000_000L
        val SECRET: ByteArray = "codes-test-secret-0123456789".toByteArray()
        val ENTRY_ID: UUID = UUID(1, 2)
        val ROOT_ID: UUID = UUID(3, 4)
    }
}
