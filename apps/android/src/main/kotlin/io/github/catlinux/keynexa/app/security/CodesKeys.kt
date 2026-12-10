package io.github.catlinux.keynexa.app.security

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.KeyStoreException
import java.security.ProviderException
import java.security.PublicKey
import javax.crypto.Cipher

/** The Keystore operations the codes copy needs, so its policy is tested on the JVM with a software key. */
interface CodesKeyring {
    /** The public half of the key for [alias], creating the pair when it is missing or no longer usable. */
    fun publicKey(alias: String): PublicKey

    fun delete(alias: String)
}

/** The alias of a vault's codes key: a hash of its location, never the location itself. */
internal fun codesAliasFor(location: String): String = BiometricStore.aliasFor(location, CODES_ALIAS_PREFIX)

private const val CODES_ALIAS_PREFIX = "keynexa.codes."

/**
 * The Keystore key of a vault's codes copy (ADR-0017): an RSA-2048 pair whose private half can only decrypt right
 * after a strong biometric authentication, is invalidated when new biometrics are enrolled and never leaves the
 * secure hardware. The public half encrypts in software, so a refresh needs no prompt. Copy of the pattern and the
 * fallbacks of [BiometricKeys].
 */
class CodesKeys(
    private val context: Context,
) : CodesKeyring {
    private val keyStore: KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    override fun publicKey(alias: String): PublicKey {
        val existing = usablePublicKey(alias)
        if (existing != null) return existing
        delete(alias)
        return create(alias).public
    }

    override fun delete(alias: String) {
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    fun has(alias: String): Boolean = keyStore.containsAlias(alias)

    /**
     * A cipher ready to decrypt with the key of [alias], to hand to a `BiometricPrompt.CryptoObject`.
     *
     * @throws KeyPermanentlyInvalidatedException if new biometrics were enrolled or the screen lock was removed.
     * @throws GeneralSecurityException if the key is missing or unusable.
     */
    fun decryptCipher(alias: String): Cipher {
        val entry = keyStore.getEntry(alias, null) as? KeyStore.PrivateKeyEntry ?: throw KeyStoreException("no key")
        return Cipher.getInstance(WRAP_TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, entry.privateKey, CodesCrypto.oaepSpec())
        }
    }

    // Initialising a cipher with the private key does not ask for the biometric; only doFinal would. An invalidated
    // key fails here, and the pair is then created again.
    @Suppress("SwallowedException")
    private fun usablePublicKey(alias: String): PublicKey? =
        try {
            val entry = keyStore.getEntry(alias, null) as? KeyStore.PrivateKeyEntry ?: return null
            Cipher.getInstance(WRAP_TRANSFORMATION).init(Cipher.DECRYPT_MODE, entry.privateKey, CodesCrypto.oaepSpec())
            entry.certificate.publicKey
        } catch (invalidated: KeyPermanentlyInvalidatedException) {
            null
        } catch (unusable: GeneralSecurityException) {
            null
        }

    // StrongBox when the device has it; a device that advertises it but fails falls back to the TEE.
    @Suppress("SwallowedException")
    private fun create(alias: String): KeyPair {
        val strongBox =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        return try {
            generate(alias, strongBox)
        } catch (unavailable: ProviderException) {
            // StrongBoxUnavailableException (API 28+) is a ProviderException; it cannot be named on API 26-27.
            if (!strongBox) throw unavailable
            runCatching { delete(alias) }
            generate(alias, false)
        }
    }

    private fun generate(
        alias: String,
        strongBox: Boolean,
    ): KeyPair =
        KeyPairGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER)
            .apply { initialize(spec(alias, strongBox)) }
            .generateKeyPair()

    private fun spec(
        alias: String,
        strongBox: Boolean,
    ): KeyGenParameterSpec =
        KeyGenParameterSpec
            .Builder(alias, KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
            // SHA-1 is for MGF1, which the Keystores of older devices still require.
            .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
            .apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
                } else {
                    // -1 means authentication for every single use.
                    @Suppress("DEPRECATION")
                    setUserAuthenticationValidityDurationSeconds(-1)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    setUnlockedDeviceRequired(true)
                    setIsStrongBoxBacked(strongBox)
                }
            }.build()

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val WRAP_TRANSFORMATION = "RSA/ECB/OAEPPadding"
        const val KEY_BITS = 2048
    }
}
