package io.github.catlinux.keynexa.platform.codes

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.security.KeyPair
import java.security.KeyPairGenerator
import javax.crypto.Cipher

/** The envelope encryption of the codes copy: round trips, associated data, truncation and every changed byte. */
class CodesCryptoTest {
    private val pair: KeyPair = newPair()
    private val aad: ByteArray = CodesCrypto.aadFor(ALIAS)

    @Test
    fun aCopyComesBackAsItWasSealed() {
        val plaintext = PLAINTEXT

        val opened = requireNotNull(CodesCrypto.open(CodesCrypto.seal(plaintext, pair.public, aad), decrypt(), aad))

        assertArrayEquals(plaintext, opened)
    }

    @Test
    fun anotherAssociatedDataIsRejected() {
        val sealed = CodesCrypto.seal(PLAINTEXT, pair.public, aad)

        assertNull(CodesCrypto.open(sealed, decrypt(), CodesCrypto.aadFor("keynexa.codes.other")))
        assertNull(CodesCrypto.open(sealed, decrypt(), ByteArray(0)))
    }

    @Test
    fun aByteChangedInTheWrappedKeyTheIvOrTheTextIsRejected() {
        val sealed = CodesCrypto.seal(PLAINTEXT, pair.public, aad)

        assertNull(CodesCrypto.open(flip(sealed, WRAPPED_KEY_OFFSET), decrypt(), aad))
        assertNull(CodesCrypto.open(flip(sealed, IV_OFFSET), decrypt(), aad))
        assertNull(CodesCrypto.open(flip(sealed, CIPHER_TEXT_OFFSET), decrypt(), aad))
        assertNull(CodesCrypto.open(flip(sealed, sealed.size - 1), decrypt(), aad))
    }

    @Test
    fun everyTruncationIsRejected() {
        val sealed = CodesCrypto.seal(PLAINTEXT, pair.public, aad)

        for (length in 0 until sealed.size) {
            assertNull(
                "a file truncated to $length bytes was read",
                CodesCrypto.open(sealed.copyOf(length), decrypt(), aad),
            )
        }
        assertNotNull(CodesCrypto.open(sealed, decrypt(), aad))
    }

    @Test
    fun anotherVersionIsRejected() {
        val sealed = CodesCrypto.seal(PLAINTEXT, pair.public, aad)

        assertNull(CodesCrypto.open(version(sealed, 0), decrypt(), aad))
        assertNull(CodesCrypto.open(version(sealed, 2), decrypt(), aad))
        assertNotNull(CodesCrypto.open(version(sealed, 1), decrypt(), aad))
    }

    @Test
    fun aTrailingByteIsRejected() {
        val sealed = CodesCrypto.seal(PLAINTEXT, pair.public, aad)

        assertNull(CodesCrypto.open(sealed + byteArrayOf(0), decrypt(), aad))
    }

    private fun decrypt(): Cipher =
        Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, pair.private, CodesCrypto.oaepSpec())
        }

    private fun newPair(): KeyPair =
        KeyPairGenerator
            .getInstance(ALGORITHM)
            .apply { initialize(KEY_BITS) }
            .generateKeyPair()

    private fun flip(
        bytes: ByteArray,
        index: Int,
    ): ByteArray = bytes.copyOf().also { it[index] = (it[index].toInt() xor BYTE_MASK).toByte() }

    private fun version(
        bytes: ByteArray,
        value: Int,
    ): ByteArray = bytes.copyOf().also { it[0] = value.toByte() }

    private companion object {
        const val ALIAS = "keynexa.codes.0123456789abcdef0123456789abcdef"
        const val ALGORITHM = "RSA"
        const val TRANSFORMATION = "RSA/ECB/OAEPPadding"
        const val KEY_BITS = 2048
        const val BYTE_MASK = 0xFF
        const val WRAPPED_KEY_OFFSET = 5
        const val IV_OFFSET = 5 + 256
        const val CIPHER_TEXT_OFFSET = 5 + 256 + 12
        val PLAINTEXT: ByteArray = "the two-factor codes of the test vault".toByteArray()
    }
}
