package io.github.catlinux.keynexa.platform.codes

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.ProviderException
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec

/**
 * The envelope encryption of the codes copy (ADR-0017), pure JCA so it is tested on the JVM.
 *
 * Writing generates a fresh AES-256 key and 12-byte IV, encrypts the snapshot with AES-GCM (128-bit tag and the
 * associated data of [aadFor]) and wraps the key with the public half of the vault's RSA-2048 key. Reading needs a
 * cipher already initialised to decrypt with the private half, which in the app is authorised by a biometric prompt.
 *
 * The file, version 1, every number big-endian: a version byte `1`, the wrapped key as an int32 length followed by
 * its bytes (256 for RSA-2048), the 12-byte IV and the ciphertext with its tag.
 */
object CodesCrypto {
    /**
     * The content of the file for [plaintext], encrypted for [publicKey] and bound to [aad]. The data key is zeroed
     * before returning, also when the encryption fails.
     */
    fun seal(
        plaintext: ByteArray,
        publicKey: PublicKey,
        aad: ByteArray,
    ): ByteArray {
        val dataKey = ByteArray(AES_KEY_BYTES).also(RANDOM::nextBytes)
        val iv = ByteArray(IV_BYTES).also(RANDOM::nextBytes)
        try {
            val cipherText = aesCipher(Cipher.ENCRYPT_MODE, dataKey, iv, aad).doFinal(plaintext)
            return fileOf(wrapKey(dataKey, publicKey), iv, cipherText)
        } finally {
            dataKey.fill(0)
        }
    }

    /**
     * The plaintext in [file], or null when it is not a complete version 1 file, when the structure is wrong or when
     * the data cannot be unwrapped or decrypted. Never throws: a damaged file is rejected as a whole, and so is a key
     * whose use fails (for example, without a valid authentication). The data key is zeroed before returning.
     */
    @Suppress("SwallowedException")
    fun open(
        file: ByteArray,
        unwrap: Cipher,
        aad: ByteArray,
    ): ByteArray? {
        val sealed = parse(file) ?: return null
        var dataKey: ByteArray? = null
        return try {
            dataKey = unwrap.doFinal(sealed.wrappedKey)
            if (dataKey.size != AES_KEY_BYTES) {
                null
            } else {
                aesCipher(Cipher.DECRYPT_MODE, dataKey, sealed.iv, aad).doFinal(sealed.cipherText)
            }
        } catch (failure: GeneralSecurityException) {
            null
        } catch (failure: ProviderException) {
            null
        } catch (failure: IllegalStateException) {
            null
        } finally {
            dataKey?.fill(0)
        }
    }

    /** The associated data of an [alias]: the fixed prefix and then the alias, in UTF-8. */
    fun aadFor(alias: String): ByteArray =
        AAD_PREFIX.toByteArray(StandardCharsets.UTF_8) + alias.toByteArray(StandardCharsets.UTF_8)

    /** The OAEP parameters of the codes key: SHA-256 with MGF1-SHA-1, which the Android Keystores accept. */
    fun oaepSpec(): OAEPParameterSpec =
        OAEPParameterSpec(OAEP_DIGEST, OAEP_MGF1, MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)

    private fun wrapKey(
        dataKey: ByteArray,
        publicKey: PublicKey,
    ): ByteArray =
        Cipher
            .getInstance(WRAP_TRANSFORMATION)
            .apply { init(Cipher.ENCRYPT_MODE, publicKey, oaepSpec()) }
            .doFinal(dataKey)

    private fun aesCipher(
        mode: Int,
        dataKey: ByteArray,
        iv: ByteArray,
        aad: ByteArray,
    ): Cipher =
        Cipher.getInstance(AES_TRANSFORMATION).apply {
            init(mode, SecretKeySpec(dataKey, AES_ALGORITHM), GCMParameterSpec(TAG_BITS, iv))
            updateAAD(aad)
        }

    private fun fileOf(
        wrappedKey: ByteArray,
        iv: ByteArray,
        cipherText: ByteArray,
    ): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER_BYTES + wrappedKey.size + iv.size + cipherText.size)
        buffer.put(FORMAT_VERSION.toByte())
        buffer.putInt(wrappedKey.size)
        buffer.put(wrappedKey)
        buffer.put(iv)
        buffer.put(cipherText)
        return buffer.array()
    }

    private fun parse(file: ByteArray): SealedFile? {
        if (file.size < HEADER_BYTES + WRAPPED_KEY_BYTES + IV_BYTES + TAG_BYTES) return null
        val buffer = ByteBuffer.wrap(file)
        if (buffer.get().toInt() and BYTE_MASK != FORMAT_VERSION) return null
        val wrappedLength = buffer.int
        if (wrappedLength != WRAPPED_KEY_BYTES) return null
        if (buffer.remaining() < wrappedLength + IV_BYTES + TAG_BYTES) return null
        val wrappedKey = ByteArray(wrappedLength)
        buffer.get(wrappedKey)
        val iv = ByteArray(IV_BYTES)
        buffer.get(iv)
        val cipherText = ByteArray(buffer.remaining())
        buffer.get(cipherText)
        return SealedFile(wrappedKey, iv, cipherText)
    }

    /** The fields of a version 1 file, already checked for their lengths. */
    private class SealedFile(
        val wrappedKey: ByteArray,
        val iv: ByteArray,
        val cipherText: ByteArray,
    )

    private val RANDOM = SecureRandom()

    private const val FORMAT_VERSION = 1
    private const val BYTE_MASK = 0xFF
    private const val AES_ALGORITHM = "AES"
    private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val AES_KEY_BYTES = 32
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val TAG_BYTES = TAG_BITS / 8
    private const val WRAP_TRANSFORMATION = "RSA/ECB/OAEPPadding"
    private const val WRAPPED_KEY_BYTES = 256
    private const val OAEP_DIGEST = "SHA-256"
    private const val OAEP_MGF1 = "MGF1"
    private const val AAD_PREFIX = "KeyNexa codes v1"
    private const val INT_BYTES = 4
    private const val HEADER_BYTES = 1 + INT_BYTES
}
