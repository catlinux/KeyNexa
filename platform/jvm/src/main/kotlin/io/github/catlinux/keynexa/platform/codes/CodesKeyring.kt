package io.github.catlinux.keynexa.platform.codes

import java.security.MessageDigest
import java.security.PublicKey

/** The key operations the codes copy needs, so its policy is tested on the JVM with a software key. */
interface CodesKeyring {
    /**
     * The public half of the key for [alias]. Android creates the pair when it is missing or no longer usable; the
     * desktop cannot without Windows Hello, so there a missing key throws a `GeneralSecurityException`.
     */
    fun publicKey(alias: String): PublicKey

    fun delete(alias: String)
}

/**
 * The alias of a vault's codes key: a hash of its location, never the location itself. It is also the name of the
 * copy's files and its associated data, so it cannot change: the copies already on a phone are named after it.
 */
fun codesAliasFor(location: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(location.toByteArray(Charsets.UTF_8))
    return CODES_ALIAS_PREFIX + digest.joinToString("") { "%02x".format(it) }.take(ALIAS_HEX_LENGTH)
}

private const val CODES_ALIAS_PREFIX = "keynexa.codes."
private const val ALIAS_HEX_LENGTH = 32
