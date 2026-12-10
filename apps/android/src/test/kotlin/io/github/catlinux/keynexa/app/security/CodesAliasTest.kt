package io.github.catlinux.keynexa.app.security

import io.github.catlinux.keynexa.platform.codes.codesAliasFor
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The alias moved with the codes copy, and the copies on a phone are named after it: it must stay the one the
 * biometric store derives for the same vault.
 */
class CodesAliasTest {
    @Test
    fun theAliasIsTheOneTheBiometricStoreDerives() {
        for (location in LOCATIONS) {
            assertEquals(
                "alias of \"$location\"",
                BiometricStore.aliasFor(location, CODES_PREFIX),
                codesAliasFor(location),
            )
        }
    }

    private companion object {
        const val CODES_PREFIX = "keynexa.codes."

        val LOCATIONS: List<String> =
            listOf(
                "content://com.android.externalstorage.documents/tree/primary%3AKeys/" +
                    "document/primary%3AKeys%2Fmain.kdbx",
                "C:\\Users\\Ana Gómez\\Documentos\\Bóveda de prueba.kdbx",
                "",
            )
    }
}
