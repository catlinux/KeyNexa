package io.github.catlinux.keynexa.desktop

import io.github.catlinux.keynexa.platform.codes.CodesCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The desktop codes key: the round trip through the copy, the key file bounds, the Hello outcomes and the wipes. The
 * signer is a deterministic HMAC stand-in, so no credential is needed.
 */
class DesktopCodesKeysTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val dir: File by lazy { folder.newFolder() }
    private val aad: ByteArray = CodesCrypto.aadFor(ALIAS)

    @Test
    fun createdKeySealsAndOpensTheCopy() {
        val keys = keys()

        assertEquals(CodesKeyCreate.Created, keys.create(ALIAS))

        val sealed = CodesCrypto.seal(PLAINTEXT, keys.publicKey(ALIAS), aad)
        val unwrapped = keys.unwrap(ALIAS)

        assertTrue(unwrapped is CodesKeyUnwrap.Ready)
        val opened = CodesCrypto.open(sealed, (unwrapped as CodesKeyUnwrap.Ready).cipher, aad)
        assertArrayEquals(PLAINTEXT, opened)
    }

    @Test
    fun cancellingCreateWritesNothing() {
        val keys = keys(HmacSigner(KEY_ONE).apply { mode = HmacSigner.Mode.Cancel })

        assertEquals(CodesKeyCreate.Cancelled, keys.create(ALIAS))

        assertFalse(keys.has(ALIAS))
        assertFalse(keyFile().exists())
        assertFalse(tempFile().exists())
    }

    @Test
    fun aFailedCreateWritesNothing() {
        val keys = keys(HmacSigner(KEY_ONE).apply { mode = HmacSigner.Mode.Fail })

        val result = keys.create(ALIAS)

        assertTrue(result is CodesKeyCreate.Failed)
        assertEquals("hello error", (result as CodesKeyCreate.Failed).reason)
        assertFalse(keys.has(ALIAS))
        assertFalse(keyFile().exists())
    }

    @Test
    fun aCancelledOrFailedCreateKeepsThePreviousKey() {
        val keys = keys()
        assertEquals(CodesKeyCreate.Created, keys.create(ALIAS))
        val before = keyFile().readBytes()

        val cancelling = keys(HmacSigner(KEY_ONE).apply { mode = HmacSigner.Mode.Cancel })
        assertEquals(CodesKeyCreate.Cancelled, cancelling.create(ALIAS))
        assertArrayEquals(before, keyFile().readBytes())

        val failing = keys(HmacSigner(KEY_ONE).apply { mode = HmacSigner.Mode.Fail })
        assertTrue(failing.create(ALIAS) is CodesKeyCreate.Failed)
        assertArrayEquals(before, keyFile().readBytes())
    }

    @Test
    fun anotherSignatureCannotOpenTheKey() {
        assertEquals(CodesKeyCreate.Created, keys().create(ALIAS))

        assertEquals(CodesKeyUnwrap.Unreadable, keys(HmacSigner(KEY_TWO)).unwrap(ALIAS))
    }

    @Test
    fun aTruncatedFileIsUnreadable() {
        val valid = createdFile()

        for (length in 0 until valid.size) {
            keyFile().writeBytes(valid.copyOf(length))

            assertEquals(
                "a file truncated to $length bytes was read",
                CodesKeyUnwrap.Unreadable,
                keys().unwrap(ALIAS),
            )
        }
    }

    @Test
    fun aFileWithAnotherVersionIsUnreadable() {
        val valid = createdFile()

        keyFile().writeBytes(version(valid, 2))

        assertEquals(CodesKeyUnwrap.Unreadable, keys().unwrap(ALIAS))
        assertThrows(GeneralSecurityException::class.java) { keys().publicKey(ALIAS) }
    }

    @Test
    fun aPublicLengthOutOfRangeIsRejected() {
        val valid = createdFile()

        for (length in intArrayOf(0, 2000)) {
            keyFile().writeBytes(publicLength(valid, length))

            assertEquals(CodesKeyUnwrap.Unreadable, keys().unwrap(ALIAS))
            assertThrows(GeneralSecurityException::class.java) { keys().publicKey(ALIAS) }
        }
    }

    @Test
    fun aFileOverTheSizeLimitIsRejected() {
        val valid = createdFile()

        keyFile().writeBytes(valid + ByteArray(9000 - valid.size))

        assertEquals(CodesKeyUnwrap.Unreadable, keys().unwrap(ALIAS))
        assertThrows(GeneralSecurityException::class.java) { keys().publicKey(ALIAS) }
    }

    @Test
    fun aTruncatedFileCannotGiveAPublicKey() {
        val valid = createdFile()

        for (length in intArrayOf(0, 1, 5, 200)) {
            keyFile().writeBytes(valid.copyOf(length))

            assertThrows(GeneralSecurityException::class.java) { keys().publicKey(ALIAS) }
        }
    }

    @Test
    fun aPublicKeyReplacedByAnotherPairIsUnreadable() {
        val valid = createdFile()
        val otherPair = newPair()

        keyFile().writeBytes(withPublic(valid, otherPair.public.encoded))

        assertEquals(CodesKeyUnwrap.Unreadable, keys().unwrap(ALIAS))
    }

    @Test
    fun aChangedCiphertextByteIsUnreadable() {
        val valid = createdFile()
        val publicLength = ByteBuffer.wrap(valid).getInt(1)
        val cipherTextStart = HEADER_BYTES + publicLength + CHALLENGE_SIZE + IV_SIZE
        val changed = valid.copyOf().also { it[cipherTextStart] = (it[cipherTextStart].toInt() xor BYTE_MASK).toByte() }

        keyFile().writeBytes(changed)

        assertEquals(CodesKeyUnwrap.Unreadable, keys().unwrap(ALIAS))
    }

    @Test
    fun aHelloFailureInUnwrapKeepsTheKey() {
        assertEquals(CodesKeyCreate.Created, keys().create(ALIAS))
        val before = keyFile().readBytes()

        val result = keys(HmacSigner(KEY_ONE).apply { mode = HmacSigner.Mode.Fail }).unwrap(ALIAS)

        assertTrue(result is CodesKeyUnwrap.Failed)
        assertEquals("hello error", (result as CodesKeyUnwrap.Failed).reason)
        assertArrayEquals(before, keyFile().readBytes())
    }

    @Test
    fun theSignatureIsWipedAfterCreateAndUnwrap() {
        val signer = HmacSigner(KEY_ONE)
        val keys = keys(signer)

        assertEquals(CodesKeyCreate.Created, keys.create(ALIAS))
        assertTrue(requireNotNull(signer.lastSignature).all { it == ZERO })

        assertTrue(keys.unwrap(ALIAS) is CodesKeyUnwrap.Ready)
        assertTrue(requireNotNull(signer.lastSignature).all { it == ZERO })
    }

    @Test
    fun deleteRemovesTheKeyAndHasSaysSo() {
        val keys = keys()
        assertEquals(CodesKeyCreate.Created, keys.create(ALIAS))
        assertTrue(keys.has(ALIAS))

        keys.delete(ALIAS)

        assertFalse(keys.has(ALIAS))
        assertFalse(keyFile().exists())
        assertEquals(CodesKeyUnwrap.Unreadable, keys.unwrap(ALIAS))
    }

    @Test
    fun publicKeyOfAMissingFileThrows() {
        assertThrows(GeneralSecurityException::class.java) { keys().publicKey(ALIAS) }
    }

    private fun keys(signer: HelloSigner = HmacSigner(KEY_ONE)): DesktopCodesKeys = DesktopCodesKeys(dir, signer)

    private fun createdFile(): ByteArray {
        assertEquals(CodesKeyCreate.Created, keys().create(ALIAS))
        return keyFile().readBytes()
    }

    private fun keyFile(): File = File(dir, ALIAS + KEY_SUFFIX)

    private fun tempFile(): File = File(dir, ALIAS + TEMP_SUFFIX)

    private fun newPair() =
        KeyPairGenerator
            .getInstance(RSA_ALGORITHM)
            .apply { initialize(RSA_BITS) }
            .generateKeyPair()

    private fun version(
        bytes: ByteArray,
        value: Int,
    ): ByteArray = bytes.copyOf().also { it[0] = value.toByte() }

    private fun publicLength(
        bytes: ByteArray,
        length: Int,
    ): ByteArray = bytes.copyOf().also { ByteBuffer.wrap(it).putInt(1, length) }

    private fun withPublic(
        bytes: ByteArray,
        publicBytes: ByteArray,
    ): ByteArray {
        val originalLength = ByteBuffer.wrap(bytes).getInt(1)
        val rest = bytes.copyOfRange(HEADER_BYTES + originalLength, bytes.size)
        val header =
            ByteBuffer
                .allocate(HEADER_BYTES)
                .apply {
                    put(bytes[0])
                    putInt(publicBytes.size)
                }.array()
        return header + publicBytes + rest
    }

    private companion object {
        const val ALIAS = "keynexa.codes.0123456789abcdef0123456789abcdef"
        const val KEY_SUFFIX = ".key"
        const val TEMP_SUFFIX = ".key.tmp"
        const val RSA_ALGORITHM = "RSA"
        const val RSA_BITS = 2048
        const val BYTE_MASK = 0xFF
        const val HEADER_BYTES = 5
        const val CHALLENGE_SIZE = 32
        const val IV_SIZE = 12
        const val ZERO = 0.toByte()
        val KEY_ONE = ByteArray(32) { 1 }
        val KEY_TWO = ByteArray(32) { 2 }
        val PLAINTEXT: ByteArray = "the two-factor codes of the test vault".toByteArray()
    }
}

/** A deterministic stand-in for Windows Hello: HMAC-SHA256 of the challenge, or a cancel or a failure on demand. */
private class HmacSigner(
    private val key: ByteArray,
    var mode: Mode = Mode.Sign,
) : HelloSigner {
    enum class Mode {
        Sign,
        Cancel,
        Fail,
    }

    /** The array handed to the caller; it must be all zeroes once the caller has wiped it. */
    var lastSignature: ByteArray? = null
        private set

    override fun sign(challenge: ByteArray): HelloResult =
        when (mode) {
            Mode.Sign -> {
                val signature =
                    Mac
                        .getInstance(HMAC_ALGORITHM)
                        .apply { init(SecretKeySpec(key, HMAC_ALGORITHM)) }
                        .doFinal(challenge)
                lastSignature = signature
                HelloResult.Signed(signature)
            }
            Mode.Cancel -> HelloResult.Cancelled
            Mode.Fail -> HelloResult.Failed("hello error")
        }

    private companion object {
        const val HMAC_ALGORITHM = "HmacSHA256"
    }
}
