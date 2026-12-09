@file:Suppress("TooManyFunctions")

package io.github.catlinux.keynexa.vault

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64

/** Why an `otpauth-migration://` URI did not give a usable batch of accounts. */
enum class MigrationInvalid { NOT_MIGRATION_URI, TOO_LARGE, BAD_BASE64, MALFORMED, TOO_MANY_ACCOUNTS }

/** Why one account of an export cannot become a TOTP configuration. */
enum class MigrationUnsupported { HOTP, ALGORITHM, DIGITS, BAD_SECRET }

/**
 * The result of reading an export. Neither branch prints, directly or through its parts, a secret, an account name
 * or an issuer.
 */
sealed interface MigrationResult {
    data class Ok(
        val batch: MigrationBatch,
    ) : MigrationResult {
        override fun toString(): String = "MigrationResult.Ok(accounts=${batch.accounts.size})"
    }

    data class Invalid(
        val reason: MigrationInvalid,
    ) : MigrationResult
}

/** A batch of accounts read from one QR code, with the counters that say how many more the export has. */
class MigrationBatch(
    val accounts: List<MigratedAccount>,
    val batchSize: Int?,
    val batchIndex: Int?,
    val batchId: Int?,
) {
    override fun toString(): String =
        "MigrationBatch(accounts=${accounts.size}, batchSize=$batchSize, " +
            "batchIndex=$batchIndex, batchId=$batchId)"

    override fun equals(other: Any?): Boolean =
        other is MigrationBatch &&
            accounts == other.accounts &&
            batchSize == other.batchSize &&
            batchIndex == other.batchIndex &&
            batchId == other.batchId

    override fun hashCode(): Int {
        var result = accounts.hashCode()
        result = HASH_MULTIPLIER * result + (batchSize?.hashCode() ?: 0)
        result = HASH_MULTIPLIER * result + (batchIndex?.hashCode() ?: 0)
        result = HASH_MULTIPLIER * result + (batchId?.hashCode() ?: 0)
        return result
    }
}

/** One account of an export. [config] is null exactly when the account cannot be used as a TOTP. */
class MigratedAccount(
    val config: TotpConfig?,
    val issuer: String?,
    val account: String?,
    val unsupported: MigrationUnsupported?,
) {
    override fun toString(): String =
        "MigratedAccount(config=${config != null}, issuer=redacted, " +
            "account=redacted, unsupported=$unsupported)"

    override fun equals(other: Any?): Boolean =
        other is MigratedAccount &&
            config == other.config &&
            issuer == other.issuer &&
            account == other.account &&
            unsupported == other.unsupported

    override fun hashCode(): Int {
        var result = config?.hashCode() ?: 0
        result = HASH_MULTIPLIER * result + (issuer?.hashCode() ?: 0)
        result = HASH_MULTIPLIER * result + (account?.hashCode() ?: 0)
        result = HASH_MULTIPLIER * result + (unsupported?.hashCode() ?: 0)
        return result
    }
}

/**
 * Reads the "Transfer accounts" URI Google Authenticator shows as a QR code:
 * `otpauth-migration://offline?data=<Base64 of a Protocol Buffers message>`.
 *
 * The format is undocumented, so this reader is strict and bounded: only the varint and length-delimited wire types,
 * a hand-checked size limit before and after decoding, and a bounded view for every nested message.
 */
object AuthenticatorMigration {
    /**
     * The accounts of [uri], or why they could not be read. Never throws: a hostile export is a value, not an
     * exception, and nothing returned ever prints a secret, an account name or an issuer.
     */
    @Suppress("SwallowedException", "TooGenericExceptionCaught")
    fun parse(uri: String): MigrationResult =
        try {
            parseMigration(uri.trim())
        } catch (failure: RuntimeException) {
            // A malformed export must never take the caller down with an unexpected exception.
            MigrationResult.Invalid(MigrationInvalid.MALFORMED)
        }
}

@Suppress("ReturnCount")
private fun parseMigration(uri: String): MigrationResult {
    if (uri.length > MAX_URI_CHARACTERS) return invalid(MigrationInvalid.TOO_LARGE)
    val query = migrationQueryOf(uri) ?: return invalid(MigrationInvalid.NOT_MIGRATION_URI)
    val data = dataParameterOf(query) ?: return invalid(MigrationInvalid.MALFORMED)
    val decoded = decodeData(data) ?: return invalid(MigrationInvalid.BAD_BASE64)
    // The decoded message holds every secret of the export in clear; the accounts keep their own copies.
    try {
        if (decoded.size > MAX_DATA_BYTES) return invalid(MigrationInvalid.TOO_LARGE)
        return readPayload(decoded)
    } finally {
        decoded.fill(0)
    }
}

private fun invalid(reason: MigrationInvalid): MigrationResult = MigrationResult.Invalid(reason)

/** The query of a migration URI, "" when it has none, or null when the scheme or the host is not the expected one. */
@Suppress("ReturnCount")
private fun migrationQueryOf(uri: String): String? {
    val schemeEnd = uri.indexOf(SCHEME_SEPARATOR)
    if (schemeEnd <= 0) return null
    if (!uri.substring(0, schemeEnd).equals(MIGRATION_SCHEME, ignoreCase = true)) return null
    val authorityStart = schemeEnd + SCHEME_SEPARATOR.length
    val authorityEnd = firstIndexOf(uri, AUTHORITY_TERMINATORS, authorityStart)
    val host = uri.substring(authorityStart, authorityEnd).substringBefore(HOST_PORT_SEPARATOR)
    if (!host.equals(OFFLINE_HOST, ignoreCase = true)) return null
    val fragment = firstIndexOf(uri, FRAGMENT_SEPARATOR, authorityStart)
    val question = firstIndexOf(uri, QUERY_SEPARATOR, authorityStart)
    if (question >= fragment) return ""
    return uri.substring(question + 1, fragment)
}

/** The index of the first character of [text] that appears in [candidates], or the length of [text]. */
private fun firstIndexOf(
    text: String,
    candidates: String,
    from: Int,
): Int {
    for (index in from until text.length) {
        if (candidates.indexOf(text[index]) >= 0) return index
    }
    return text.length
}

/** The value of the single `data` parameter of [query]; a second one is a malformed URI, and none is a [null]. */
private fun dataParameterOf(query: String): String? {
    var value: String? = null
    for (parameter in query.split(PARAMETER_SEPARATOR)) {
        val separator = parameter.indexOf(NAME_SEPARATOR)
        val name = if (separator < 0) parameter else parameter.substring(0, separator)
        if (name != DATA_PARAMETER) continue
        if (value != null) throw MalformedPayload()
        value = if (separator < 0) "" else parameter.substring(separator + 1)
    }
    return value
}

/** The Base64 bytes of [text] after the URI escapes, or null when either step is invalid. */
private fun decodeData(text: String): ByteArray? {
    val unescaped = percentDecode(text) ?: return null
    return try {
        decodeBase64(unescaped)
    } finally {
        unescaped.fill(0)
    }
}

/** Declared strict on purpose: a `%` that does not start a two-digit hex escape rejects the whole URI. */
private fun percentDecode(text: String): ByteArray? {
    val out = ByteArrayOutputStream(text.length)
    var index = 0
    while (index < text.length) {
        val character = text[index]
        if (character != PERCENT_SIGN) {
            writeCharacter(out, character)
            index++
            continue
        }
        if (index + 2 >= text.length) return null
        val high = hexValue(text[index + 1])
        val low = hexValue(text[index + 2])
        if (high < 0 || low < 0) return null
        out.write((high shl NIBBLE_BITS) or low)
        index += HEX_ESCAPE_LENGTH
    }
    return out.toByteArray()
}

// ASCII only: Character.digit also accepts Unicode digits, which a URI escape must not.
private fun hexValue(character: Char): Int =
    when (character) {
        in '0'..'9' -> character - '0'
        in 'a'..'f' -> character - 'a' + DECIMAL_DIGITS
        in 'A'..'F' -> character - 'A' + DECIMAL_DIGITS
        else -> -1
    }

// Base64 is ASCII; anything else still goes to the decoder as bytes, which rejects it.
private fun writeCharacter(
    out: ByteArrayOutputStream,
    character: Char,
) {
    if (character.code < ASCII_LIMIT) {
        out.write(character.code)
    } else {
        out.write(character.toString().toByteArray(StandardCharsets.UTF_8))
    }
}

@Suppress("SwallowedException")
private fun decodeBase64(bytes: ByteArray): ByteArray? {
    val standard =
        try {
            Base64.getDecoder().decode(bytes)
        } catch (failure: IllegalArgumentException) {
            null
        }
    if (standard != null) return standard
    return try {
        Base64.getUrlDecoder().decode(bytes)
    } catch (failure: IllegalArgumentException) {
        null
    }
}

/** The batch in [bytes]; when the batch is rejected, the secrets of the accounts read so far are zeroed. */
private fun readPayload(bytes: ByteArray): MigrationResult {
    val accounts = ArrayList<MigratedAccount>()
    var result: MigrationResult? = null
    try {
        result = readAccounts(bytes, accounts)
        return result
    } finally {
        if (result !is MigrationResult.Ok) accounts.forEach { it.config?.secret?.fill(0) }
    }
}

@Suppress("ReturnCount")
private fun readAccounts(
    bytes: ByteArray,
    accounts: MutableList<MigratedAccount>,
): MigrationResult {
    val reader = ProtoReader(bytes, 0, bytes.size)
    var batchSize: Int? = null
    var batchIndex: Int? = null
    var batchId: Int? = null
    while (reader.hasRemaining()) {
        val key = reader.readVarint()
        val field = fieldOf(key)
        val wire = wireOf(key)
        when (field) {
            PAYLOAD_ACCOUNTS_FIELD -> {
                requireWire(wire, WIRE_LENGTH_DELIMITED)
                if (accounts.size == MAX_ACCOUNTS) return invalid(MigrationInvalid.TOO_MANY_ACCOUNTS)
                accounts.add(readAccount(reader.readMessage()))
            }
            PAYLOAD_VERSION_FIELD -> {
                requireWire(wire, WIRE_VARINT)
                reader.readVarint()
            }
            PAYLOAD_BATCH_SIZE_FIELD -> {
                requireWire(wire, WIRE_VARINT)
                batchSize = reader.readVarint().toInt()
            }
            PAYLOAD_BATCH_INDEX_FIELD -> {
                requireWire(wire, WIRE_VARINT)
                batchIndex = reader.readVarint().toInt()
            }
            PAYLOAD_BATCH_ID_FIELD -> {
                requireWire(wire, WIRE_VARINT)
                batchId = reader.readVarint().toInt()
            }
            else -> skipUnknown(reader, wire)
        }
    }
    return MigrationResult.Ok(MigrationBatch(accounts, batchSize, batchIndex, batchId))
}

private fun readAccount(reader: ProtoReader): MigratedAccount {
    var secret: ByteArray? = null
    var name = ""
    var issuer = ""
    var algorithm = ALGORITHM_UNSPECIFIED
    var digits = DIGITS_UNSPECIFIED
    var type = TYPE_UNSPECIFIED
    // A broken account still drops the secret it already read, zeroed.
    try {
        while (reader.hasRemaining()) {
            val key = reader.readVarint()
            val field = fieldOf(key)
            val wire = wireOf(key)
            when (field) {
                ACCOUNT_SECRET_FIELD -> {
                    requireWire(wire, WIRE_LENGTH_DELIMITED)
                    secret?.fill(0)
                    secret = reader.readBytes()
                }
                ACCOUNT_NAME_FIELD -> {
                    requireWire(wire, WIRE_LENGTH_DELIMITED)
                    name = readText(reader.readBytes())
                }
                ACCOUNT_ISSUER_FIELD -> {
                    requireWire(wire, WIRE_LENGTH_DELIMITED)
                    issuer = readText(reader.readBytes())
                }
                ACCOUNT_ALGORITHM_FIELD -> {
                    requireWire(wire, WIRE_VARINT)
                    algorithm = reader.readVarint()
                }
                ACCOUNT_DIGITS_FIELD -> {
                    requireWire(wire, WIRE_VARINT)
                    digits = reader.readVarint()
                }
                ACCOUNT_TYPE_FIELD -> {
                    requireWire(wire, WIRE_VARINT)
                    type = reader.readVarint()
                }
                ACCOUNT_COUNTER_FIELD -> {
                    requireWire(wire, WIRE_VARINT)
                    reader.readVarint()
                }
                else -> skipUnknown(reader, wire)
            }
        }
    } catch (failure: MalformedPayload) {
        secret?.fill(0)
        throw failure
    }
    return migratedAccount(secret, name, issuer, algorithm, digits, type)
}

@Suppress("LongParameterList")
private fun migratedAccount(
    secret: ByteArray?,
    name: String,
    issuer: String,
    algorithm: Long,
    digits: Long,
    type: Long,
): MigratedAccount {
    val (resolvedIssuer, resolvedAccount) = resolveNames(name, issuer)
    val reason = unsupportedReason(secret, algorithm, digits, type)
    val config = if (reason == null) configOf(secret, algorithm, digits, resolvedIssuer) else null
    val unsupported = reason ?: if (config == null) MigrationUnsupported.BAD_SECRET else null
    // An account that cannot be used keeps no secret.
    if (config == null) secret?.fill(0)
    return MigratedAccount(config, resolvedIssuer, resolvedAccount, unsupported)
}

private fun resolveNames(
    name: String,
    issuer: String,
): Pair<String?, String?> {
    val givenIssuer = issuer.takeIf { it.isNotEmpty() }
    if (givenIssuer == null) {
        val separator = name.indexOf(ISSUER_SEPARATOR)
        if (separator < 0) return null to name.takeIf { it.isNotEmpty() }
        val issuerPart = name.substring(0, separator).trim().takeIf { it.isNotEmpty() }
        val accountPart = name.substring(separator + 1).trim().takeIf { it.isNotEmpty() }
        return issuerPart to accountPart
    }
    val prefix = givenIssuer + ISSUER_SEPARATOR
    val accountPart = if (name.startsWith(prefix)) name.removePrefix(prefix) else name
    return givenIssuer to accountPart.takeIf { it.isNotEmpty() }
}

private fun unsupportedReason(
    secret: ByteArray?,
    algorithm: Long,
    digits: Long,
    type: Long,
): MigrationUnsupported? =
    when {
        type != TYPE_UNSPECIFIED && type != TYPE_TOTP -> MigrationUnsupported.HOTP
        algorithmOf(algorithm) == null -> MigrationUnsupported.ALGORITHM
        digitsOf(digits) == null -> MigrationUnsupported.DIGITS
        secret == null || secret.size !in 1..MAX_SECRET_BYTES -> MigrationUnsupported.BAD_SECRET
        else -> null
    }

private fun configOf(
    secret: ByteArray?,
    algorithm: Long,
    digits: Long,
    issuer: String?,
): TotpConfig? {
    val algorithmValue = algorithmOf(algorithm) ?: return null
    val digitsValue = digitsOf(digits) ?: return null
    val secretValue = secret?.takeIf { it.size in 1..MAX_SECRET_BYTES } ?: return null
    return TotpConfig(secretValue, algorithmValue, digitsValue, TOTP_DEFAULT_PERIOD, issuer)
}

private fun algorithmOf(value: Long): TotpAlgorithm? =
    when (value) {
        ALGORITHM_UNSPECIFIED, ALGORITHM_SHA1 -> TotpAlgorithm.SHA1
        ALGORITHM_SHA256 -> TotpAlgorithm.SHA256
        ALGORITHM_SHA512 -> TotpAlgorithm.SHA512
        else -> null
    }

private fun digitsOf(value: Long): Int? =
    when (value) {
        DIGITS_UNSPECIFIED, DIGITS_SIX -> TOTP_DEFAULT_DIGITS
        DIGITS_EIGHT -> EIGHT_DIGITS
        else -> null
    }

@Suppress("SwallowedException")
private fun readText(bytes: ByteArray): String {
    val text =
        try {
            StandardCharsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (failure: CharacterCodingException) {
            throw MalformedPayload()
        }
    if (text.length > MAX_TEXT_CHARACTERS) throw MalformedPayload()
    return text
}

/** Reads a field key and rejects the field numbers and the wire types this format cannot contain. */
private fun fieldOf(key: Long): Long {
    val field = key ushr FIELD_NUMBER_SHIFT
    if (field < 1 || field > MAX_FIELD_NUMBER) throw MalformedPayload()
    return field
}

private fun wireOf(key: Long): Int {
    val wire = (key and WIRE_TYPE_MASK.toLong()).toInt()
    when (wire) {
        WIRE_VARINT, WIRE_FIXED_64, WIRE_LENGTH_DELIMITED, WIRE_FIXED_32 -> Unit
        else -> throw MalformedPayload()
    }
    return wire
}

private fun requireWire(
    actual: Int,
    expected: Int,
) {
    if (actual != expected) throw MalformedPayload()
}

private fun skipUnknown(
    reader: ProtoReader,
    wire: Int,
) {
    when (wire) {
        WIRE_VARINT -> reader.readVarint()
        WIRE_LENGTH_DELIMITED -> reader.skip(reader.readLength())
        WIRE_FIXED_64 -> reader.skip(FIXED_64_BYTES)
        WIRE_FIXED_32 -> reader.skip(FIXED_32_BYTES)
        else -> throw MalformedPayload()
    }
}

/**
 * Unwinds a broken message without a stack trace, so hostile input stays cheap to reject; [AuthenticatorMigration.parse]
 * turns it into [MigrationInvalid.MALFORMED].
 */
private class MalformedPayload : RuntimeException() {
    override fun fillInStackTrace(): Throwable = this
}

/**
 * A cursor over [bytes] that never leaves `position until limit`: a nested message receives the end of its own
 * length-delimited field as the limit, so no read can see data outside it.
 */
private class ProtoReader(
    private val bytes: ByteArray,
    private var position: Int,
    private val limit: Int,
) {
    fun hasRemaining(): Boolean = position < limit

    fun readVarint(): Long {
        var value = 0L
        var shift = 0
        var index = 0
        while (true) {
            if (position >= limit || index == MAX_VARINT_BYTES) throw MalformedPayload()
            val byte = bytes[position++].toInt() and BYTE_MASK
            if (index == LAST_VARINT_INDEX && byte > LAST_VARINT_VALUE) throw MalformedPayload()
            value = value or ((byte and VARINT_VALUE_MASK).toLong() shl shift)
            if ((byte and VARINT_CONTINUATION_MASK) == 0) return value
            shift += VARINT_BITS_PER_GROUP
            index++
        }
    }

    fun readLength(): Int {
        val value = readVarint()
        val remaining = (limit - position).toLong()
        if (value < 0 || value > remaining) throw MalformedPayload()
        return value.toInt()
    }

    fun readBytes(): ByteArray = copyBytes(readLength())

    fun readMessage(): ProtoReader {
        val length = readLength()
        val start = position
        position += length
        return ProtoReader(bytes, start, position)
    }

    fun skip(count: Int) {
        if (count < 0 || count > limit - position) throw MalformedPayload()
        position += count
    }

    private fun copyBytes(length: Int): ByteArray {
        val start = position
        position += length
        return bytes.copyOfRange(start, position)
    }
}

private const val MIGRATION_SCHEME = "otpauth-migration"
private const val OFFLINE_HOST = "offline"
private const val SCHEME_SEPARATOR = "://"
private const val HOST_PORT_SEPARATOR = ':'
private const val QUERY_SEPARATOR = "?"
private const val FRAGMENT_SEPARATOR = "#"
private const val AUTHORITY_TERMINATORS = "/?#"
private const val PARAMETER_SEPARATOR = "&"
private const val NAME_SEPARATOR = "="
private const val DATA_PARAMETER = "data"
private const val PERCENT_SIGN = '%'
private const val ISSUER_SEPARATOR = ':'
private const val DECIMAL_DIGITS = 10
private const val HEX_ESCAPE_LENGTH = 3
private const val NIBBLE_BITS = 4
private const val ASCII_LIMIT = 0x80
private const val BYTE_MASK = 0xFF
private const val HASH_MULTIPLIER = 31
private const val EIGHT_DIGITS = 8

private const val MAX_URI_CHARACTERS = 65_536
private const val MAX_DATA_BYTES = 49_152
private const val MAX_ACCOUNTS = 100
private const val MAX_SECRET_BYTES = 128
private const val MAX_TEXT_CHARACTERS = 512

private const val WIRE_VARINT = 0
private const val WIRE_FIXED_64 = 1
private const val WIRE_LENGTH_DELIMITED = 2
private const val WIRE_FIXED_32 = 5
private const val WIRE_TYPE_MASK = 0x7
private const val FIELD_NUMBER_SHIFT = 3
private const val MAX_FIELD_NUMBER = 536_870_911L
private const val MAX_VARINT_BYTES = 10
private const val LAST_VARINT_INDEX = 9
private const val LAST_VARINT_VALUE = 1
private const val VARINT_VALUE_MASK = 0x7F
private const val VARINT_CONTINUATION_MASK = 0x80
private const val VARINT_BITS_PER_GROUP = 7
private const val FIXED_64_BYTES = 8
private const val FIXED_32_BYTES = 4

private const val PAYLOAD_ACCOUNTS_FIELD = 1L
private const val PAYLOAD_VERSION_FIELD = 2L
private const val PAYLOAD_BATCH_SIZE_FIELD = 3L
private const val PAYLOAD_BATCH_INDEX_FIELD = 4L
private const val PAYLOAD_BATCH_ID_FIELD = 5L

private const val ACCOUNT_SECRET_FIELD = 1L
private const val ACCOUNT_NAME_FIELD = 2L
private const val ACCOUNT_ISSUER_FIELD = 3L
private const val ACCOUNT_ALGORITHM_FIELD = 4L
private const val ACCOUNT_DIGITS_FIELD = 5L
private const val ACCOUNT_TYPE_FIELD = 6L
private const val ACCOUNT_COUNTER_FIELD = 7L

private const val TYPE_UNSPECIFIED = 0L
private const val TYPE_TOTP = 2L
private const val ALGORITHM_UNSPECIFIED = 0L
private const val ALGORITHM_SHA1 = 1L
private const val ALGORITHM_SHA256 = 2L
private const val ALGORITHM_SHA512 = 3L
private const val DIGITS_UNSPECIFIED = 0L
private const val DIGITS_SIX = 1L
private const val DIGITS_EIGHT = 2L
