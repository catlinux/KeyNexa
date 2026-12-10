package io.github.catlinux.keynexa.vault

import java.util.UUID

/** The `meta.customData` key that holds the order the user gave to the codes of the vault. */
const val CODES_ORDER_KEY = "KeyNexa.CodesOrder"

/** Separates the ids in a [CODES_ORDER_KEY] value. */
internal const val CODES_ORDER_SEPARATOR = ","

// Canonical form only: UUID.fromString alone also accepts shortened groups, which would let a damaged value through.
private val CANONICAL_UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/**
 * The codes of this vault in the order the user gave them, as kept in its custom data under [CODES_ORDER_KEY]; empty
 * when there is none.
 *
 * Fragments that are empty, malformed or repeated are left out, so a damaged or hand-edited value cannot break the
 * codes screen; a well-formed id that no longer names a code is returned as it is, and [codesSnapshot] ignores it.
 */
fun Vault.codesOrder(): List<UUID> =
    meta.customData[CODES_ORDER_KEY]
        ?.value
        ?.split(CODES_ORDER_SEPARATOR)
        ?.mapNotNull(::canonicalUuidOf)
        ?.distinct()
        .orEmpty()

/** The id written in [fragment], or null when it is not a UUID in canonical form. */
private fun canonicalUuidOf(fragment: String): UUID? =
    if (CANONICAL_UUID.matches(fragment)) UUID.fromString(fragment) else null
