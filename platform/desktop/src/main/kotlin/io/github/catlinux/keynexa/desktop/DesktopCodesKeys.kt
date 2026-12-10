package io.github.catlinux.keynexa.desktop

import io.github.catlinux.keynexa.platform.codes.CodesCrypto
import io.github.catlinux.keynexa.platform.codes.CodesKeyring
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStoreException
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.InvalidKeySpecException
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Outcome of creating the desktop key of a vault. */
sealed interface CodesKeyCreate {
    /** The pair is written and its private half sealed. */
    data object Created : CodesKeyCreate

    /** The user dismissed the Hello prompt; nothing was written. */
    data object Cancelled : CodesKeyCreate

    /** The pair could not be created or written; [reason] never carries secrets. */
    data class Failed(
        val reason: String,
    ) : CodesKeyCreate
}

/** Outcome of opening the desktop key of a vault. */
sealed interface CodesKeyUnwrap {
    /** A cipher ready to decrypt the copy; the caller owns it. */
    class Ready(
        val cipher: Cipher,
    ) : CodesKeyUnwrap

    /** The user dismissed the Hello prompt; the key is untouched. */
    data object Cancelled : CodesKeyUnwrap

    /** The key file is missing, damaged or sealed with another signature. */
    data object Unreadable : CodesKeyUnwrap

    /** Hello failed; [reason] never carries secrets and nothing is deleted. */
    data class Failed(
        val reason: String,
    ) : CodesKeyUnwrap
}

/**
 * The software RSA key pair of a vault's codes copy on the desktop (ADR-0017).
 *
 * The public half refreshes the copy without a prompt; the private half is sealed with AES-256-GCM under
 * HKDF-SHA256(signature, challenge, "KeyNexa codes key v1"), so opening it needs Windows Hello. The file is
 * `<alias>.key` next to the copy and is replaced atomically. [signer] blocks on the Hello prompt, so [create] and
 * [unwrap] must be called off the UI thread. Nothing here is logged.
 */
class DesktopCodesKeys(
    private val dir: File,
    private val signer: HelloSigner,
    private val random: SecureRandom = SecureRandom(),
) : CodesKeyring {
    /**
     * The public half in `<alias>.key`, read and validated without Hello. A missing or damaged file throws a
     * `GeneralSecurityException`: unlike Android, the desktop cannot recreate the pair silently.
     */
    @Suppress("SwallowedException")
    override fun publicKey(alias: String): PublicKey {
        val content =
            try {
                keyFile(alias).readBytes()
            } catch (failure: IOException) {
                throw KeyStoreException(MISSING_KEY)
            }
        val parsed = parse(content) ?: throw InvalidKeySpecException(MALFORMED_KEY)
        return parsePublic(parsed.publicBytes) ?: throw InvalidKeySpecException(MALFORMED_KEY)
    }

    /** Deletes the key and any temporary file being written. */
    override fun delete(alias: String) {
        keyFile(alias).delete()
        tempFile(alias).delete()
    }

    /** True when the key file exists; it may still be damaged. */
    fun has(alias: String): Boolean = keyFile(alias).isFile

    /**
     * Generates a pair, signs a fresh challenge with Hello and writes the sealed private half.
     *
     * A cancel or a Hello failure writes nothing and keeps any previous file. An I/O failure while writing reports
     * "write failed" and removes the temporary file, so the previous key survives.
     */
    @Suppress("SwallowedException")
    fun create(alias: String): CodesKeyCreate {
        val pair =
            try {
                newPair(random)
            } catch (failure: GeneralSecurityException) {
                return CodesKeyCreate.Failed(CREATION_FAILED)
            }
        val privateBytes = pair.private.encoded ?: return CodesKeyCreate.Failed(CREATION_FAILED)
        val publicBytes = pair.public.encoded ?: return CodesKeyCreate.Failed(CREATION_FAILED)
        val challenge = ByteArray(CHALLENGE_SIZE).also { random.nextBytes(it) }
        var signature: ByteArray? = null
        var key: ByteArray? = null
        var content: ByteArray? = null
        return try {
            when (val result = signer.sign(challenge)) {
                HelloResult.Cancelled -> CodesKeyCreate.Cancelled
                is HelloResult.Failed -> CodesKeyCreate.Failed(result.reason)
                is HelloResult.Signed -> {
                    signature = result.bytes
                    val derived = Hkdf.sha256(result.bytes, challenge, INFO_TEXT.toByteArray(UTF_8), KEY_SIZE)
                    key = derived
                    val sealedFile = sealPrivateKey(derived, challenge, publicBytes, privateBytes, alias)
                    content = sealedFile
                    write(alias, sealedFile)
                    CodesKeyCreate.Created
                }
            }
        } catch (failure: GeneralSecurityException) {
            CodesKeyCreate.Failed(CREATION_FAILED)
        } catch (failure: IOException) {
            CodesKeyCreate.Failed(WRITE_FAILED)
        } finally {
            challenge.fill(0)
            signature?.fill(0)
            key?.fill(0)
            content?.fill(0)
            privateBytes.fill(0)
        }
    }

    /**
     * Signs the challenge in `<alias>.key` with Hello and opens the sealed private half into a decrypting cipher.
     *
     * A missing or damaged file is unreadable without a prompt. A cancel or a Hello failure deletes nothing; only a
     * GCM check that fails with the held signature, or a file that cannot be read, reports [CodesKeyUnwrap.Unreadable].
     */
    @Suppress("SwallowedException")
    fun unwrap(alias: String): CodesKeyUnwrap {
        val content =
            try {
                keyFile(alias).readBytes()
            } catch (failure: IOException) {
                return CodesKeyUnwrap.Unreadable
            }
        val parsed = parse(content) ?: return CodesKeyUnwrap.Unreadable
        if (parsePublic(parsed.publicBytes) == null) return CodesKeyUnwrap.Unreadable
        var signature: ByteArray? = null
        var key: ByteArray? = null
        var privateBytes: ByteArray? = null
        return try {
            when (val result = signer.sign(parsed.challenge)) {
                HelloResult.Cancelled -> CodesKeyUnwrap.Cancelled
                is HelloResult.Failed -> CodesKeyUnwrap.Failed(result.reason)
                is HelloResult.Signed -> {
                    signature = result.bytes
                    val derived = Hkdf.sha256(result.bytes, parsed.challenge, INFO_TEXT.toByteArray(UTF_8), KEY_SIZE)
                    key = derived
                    val opened = openPrivateKey(derived, parsed, alias)
                    if (opened == null) {
                        CodesKeyUnwrap.Unreadable
                    } else {
                        privateBytes = opened
                        CodesKeyUnwrap.Ready(privateCipher(opened))
                    }
                }
            }
        } catch (failure: GeneralSecurityException) {
            CodesKeyUnwrap.Unreadable
        } finally {
            parsed.challenge.fill(0)
            signature?.fill(0)
            key?.fill(0)
            privateBytes?.fill(0)
        }
    }

    private fun write(
        alias: String,
        content: ByteArray,
    ) {
        dir.mkdirs()
        val temp = tempFile(alias)
        try {
            temp.writeBytes(content)
            moveAtomically(temp, keyFile(alias))
        } catch (failure: IOException) {
            temp.delete()
            throw failure
        }
    }

    private fun keyFile(alias: String): File = File(dir, alias + KEY_SUFFIX)

    private fun tempFile(alias: String): File = File(dir, alias + TEMP_SUFFIX)

    /** Seals the PKCS#8 private key with [key] and packs the version 1 file; the caller zeroes [privateBytes]. */
    private fun sealPrivateKey(
        key: ByteArray,
        challenge: ByteArray,
        publicBytes: ByteArray,
        privateBytes: ByteArray,
        alias: String,
    ): ByteArray {
        val iv = ByteArray(IV_SIZE).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(AES_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, AES_ALGORITHM), GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(associatedData(alias, publicBytes))
        val sealedPrivate = cipher.doFinal(privateBytes)
        val size = HEADER_BYTES + publicBytes.size + CHALLENGE_SIZE + IV_SIZE + sealedPrivate.size
        val buffer = ByteBuffer.allocate(size)
        buffer.put(FORMAT_VERSION.toByte())
        buffer.putInt(publicBytes.size)
        buffer.put(publicBytes)
        buffer.put(challenge)
        buffer.put(iv)
        buffer.put(sealedPrivate)
        sealedPrivate.fill(0)
        return buffer.array()
    }
}

/** The fields of a version 1 key file, already checked for their lengths. */
private class ParsedKeyFile(
    val publicBytes: ByteArray,
    val challenge: ByteArray,
    val iv: ByteArray,
    val cipherText: ByteArray,
)

/** The public key of the file, or null when its DER is not an RSA X.509 key. */
@Suppress("SwallowedException")
private fun parsePublic(publicBytes: ByteArray): PublicKey? =
    try {
        KeyFactory.getInstance(RSA_ALGORITHM).generatePublic(X509EncodedKeySpec(publicBytes))
    } catch (failure: GeneralSecurityException) {
        null
    }

private fun newPair(random: SecureRandom): KeyPair =
    KeyPairGenerator
        .getInstance(RSA_ALGORITHM)
        .apply { initialize(RSA_BITS, random) }
        .generateKeyPair()

/**
 * The version 1 file: version byte, int32 length of the public key and its X.509 DER, the challenge, the IV and the
 * private key sealed with its tag. Every number is big-endian.
 */
private fun parse(content: ByteArray): ParsedKeyFile? {
    if (content.size > MAX_FILE_BYTES) return null
    if (content.size < MIN_FILE_BYTES) return null
    val buffer = ByteBuffer.wrap(content)
    val version = buffer.get().toInt() and BYTE_MASK
    val publicLength = buffer.int
    if (version != FORMAT_VERSION || publicLength !in MIN_PUBLIC_BYTES..MAX_PUBLIC_BYTES) return null
    if (buffer.remaining() < publicLength + CHALLENGE_SIZE + IV_SIZE + TAG_BYTES) return null
    val publicBytes = ByteArray(publicLength)
    buffer.get(publicBytes)
    val challenge = ByteArray(CHALLENGE_SIZE)
    buffer.get(challenge)
    val iv = ByteArray(IV_SIZE)
    buffer.get(iv)
    val cipherText = ByteArray(buffer.remaining())
    buffer.get(cipherText)
    return ParsedKeyFile(publicBytes, challenge, iv, cipherText)
}

/** The decrypted PKCS#8 bytes, or null when the tag does not verify or the parameters are unusable. */
@Suppress("SwallowedException")
private fun openPrivateKey(
    key: ByteArray,
    parsed: ParsedKeyFile,
    alias: String,
): ByteArray? =
    try {
        Cipher
            .getInstance(AES_TRANSFORMATION)
            .apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, AES_ALGORITHM), GCMParameterSpec(TAG_BITS, parsed.iv))
                updateAAD(associatedData(alias, parsed.publicBytes))
            }.doFinal(parsed.cipherText)
    } catch (failure: GeneralSecurityException) {
        null
    } catch (failure: IllegalArgumentException) {
        null
    }

/** The RSA cipher that decrypts the copy once the private key is open. */
private fun privateCipher(privateBytes: ByteArray): Cipher {
    val privateKey = KeyFactory.getInstance(RSA_ALGORITHM).generatePrivate(PKCS8EncodedKeySpec(privateBytes))
    return Cipher.getInstance(RSA_TRANSFORMATION).apply {
        init(Cipher.DECRYPT_MODE, privateKey, CodesCrypto.oaepSpec())
    }
}

/** The fixed text, the alias and the public key: the file cannot be moved to another vault or another public key. */
private fun associatedData(
    alias: String,
    publicBytes: ByteArray,
): ByteArray = INFO_TEXT.toByteArray(UTF_8) + alias.toByteArray(UTF_8) + publicBytes

@Suppress("SwallowedException")
private fun moveAtomically(
    source: File,
    target: File,
) {
    try {
        Files.move(
            source.toPath(),
            target.toPath(),
            StandardCopyOption.REPLACE_EXISTING,
            StandardCopyOption.ATOMIC_MOVE,
        )
    } catch (unsupported: AtomicMoveNotSupportedException) {
        Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

private const val FORMAT_VERSION = 1
private const val BYTE_MASK = 0xFF
private const val RSA_ALGORITHM = "RSA"
private const val RSA_BITS = 2048
private const val RSA_TRANSFORMATION = "RSA/ECB/OAEPPadding"
private const val AES_ALGORITHM = "AES"
private const val AES_TRANSFORMATION = "AES/GCM/NoPadding"
private const val TAG_BITS = 128
private const val TAG_BYTES = TAG_BITS / 8
private const val CHALLENGE_SIZE = 32
private const val KEY_SIZE = 32
private const val IV_SIZE = 12
private const val INT_BYTES = 4
private const val HEADER_BYTES = 1 + INT_BYTES
private const val MIN_PUBLIC_BYTES = 1
private const val MAX_PUBLIC_BYTES = 1024
private const val MAX_FILE_BYTES = 8192
private const val MIN_FILE_BYTES = HEADER_BYTES + MIN_PUBLIC_BYTES + CHALLENGE_SIZE + IV_SIZE + TAG_BYTES
private const val KEY_SUFFIX = ".key"
private const val TEMP_SUFFIX = ".key.tmp"
private const val INFO_TEXT = "KeyNexa codes key v1"
private const val MISSING_KEY = "codes key missing"
private const val MALFORMED_KEY = "codes key malformed"
private const val CREATION_FAILED = "key creation failed"
private const val WRITE_FAILED = "write failed"
