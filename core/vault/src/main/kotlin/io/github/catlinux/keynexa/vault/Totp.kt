@file:Suppress("TooManyFunctions")

package io.github.catlinux.keynexa.vault

import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URISyntaxException
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal const val OTP_FIELD = "otp"
internal const val TOTP_SEED_FIELD = "TOTP Seed"
internal const val TOTP_SETTINGS_FIELD = "TOTP Settings"

/** Every field KeePass 2.47+ writes for its own TOTP settings starts with this. */
internal const val TIME_OTP_PREFIX = "TimeOtp-"
internal const val TIME_OTP_SECRET_FIELD = TIME_OTP_PREFIX + "Secret"
internal const val TIME_OTP_SECRET_HEX_FIELD = TIME_OTP_PREFIX + "Secret-Hex"
internal const val TIME_OTP_SECRET_BASE32_FIELD = TIME_OTP_PREFIX + "Secret-Base32"
internal const val TIME_OTP_SECRET_BASE64_FIELD = TIME_OTP_PREFIX + "Secret-Base64"
internal const val TIME_OTP_LENGTH_FIELD = TIME_OTP_PREFIX + "Length"
internal const val TIME_OTP_PERIOD_FIELD = TIME_OTP_PREFIX + "Period"
internal const val TIME_OTP_ALGORITHM_FIELD = TIME_OTP_PREFIX + "Algorithm"

private val TIME_OTP_SECRET_FIELDS =
    listOf(TIME_OTP_SECRET_FIELD, TIME_OTP_SECRET_HEX_FIELD, TIME_OTP_SECRET_BASE32_FIELD, TIME_OTP_SECRET_BASE64_FIELD)

internal const val TOTP_DEFAULT_PERIOD = 30
internal const val TOTP_DEFAULT_DIGITS = 6
internal const val MIN_DIGITS = 6
internal const val MAX_DIGITS = 8
private const val SETTINGS_SEPARATOR = ';'
private const val PARAMETER_SEPARATOR = '&'
private const val NAME_SEPARATOR = '='
private const val LABEL_PREFIX = '/'
private const val ISSUER_SEPARATOR = ':'
private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
private const val BASE32_BITS = 5
private const val BASE32_MASK = 0x1F
private const val BYTE_BITS = 8
private const val COUNTER_BYTES = 8
private const val BYTE_MASK = 0xFF
private const val LOW_NIBBLE_MASK = 0x0F
private const val SIGN_BIT_MASK = 0x7F
private const val SHIFT_24 = 24
private const val SHIFT_16 = 16
private const val SHIFT_8 = 8
private const val LAST_TRUNCATION_INDEX = 3
private const val DECIMAL_BASE = 10
private const val HEX_RADIX = 16
private const val HEX_DIGITS_PER_BYTE = 2
private const val NIBBLE_BITS = 4

/** The HMAC hash RFC 6238 allows; the enum name is also the value used in an `otpauth` URI. */
enum class TotpAlgorithm(
    internal val macName: String,
) {
    SHA1("HmacSHA1"),
    SHA256("HmacSHA256"),
    SHA512("HmacSHA512"),
}

/** Why an `otpauth` URI did not give a usable configuration. */
enum class TotpInvalid { NOT_OTPAUTH, NOT_TOTP, BAD_SECRET, BAD_PERIOD, BAD_DIGITS, BAD_ALGORITHM, MALFORMED }

/** The result of reading an `otpauth://totp/...` URI. Neither branch prints the secret. */
sealed interface TotpParse {
    data class Ok(
        val config: TotpConfig,
        val account: String?,
    ) : TotpParse {
        override fun toString(): String = "TotpParse.Ok(config=$config, account=redacted)"
    }

    data class Invalid(
        val reason: TotpInvalid,
    ) : TotpParse {
        override fun toString(): String = "TotpParse.Invalid(reason=$reason)"
    }
}

/** A TOTP code and how long it stays valid. Its [toString] never prints the code. */
data class TotpCode(
    val code: String,
    val secondsRemaining: Int,
    val period: Int,
) {
    override fun toString(): String = "TotpCode(code=redacted, secondsRemaining=$secondsRemaining, period=$period)"
}

/**
 * The TOTP settings of an entry: the shared secret and how to derive the code. The secret is never printed.
 */
class TotpConfig(
    val secret: ByteArray,
    val algorithm: TotpAlgorithm = TotpAlgorithm.SHA1,
    val digits: Int = TOTP_DEFAULT_DIGITS,
    val period: Int = TOTP_DEFAULT_PERIOD,
    val issuer: String? = null,
) {
    override fun toString(): String =
        "TotpConfig(algorithm=$algorithm, digits=$digits, period=$period, issuer=$issuer, secret=redacted)"

    override fun equals(other: Any?): Boolean =
        other is TotpConfig &&
            secret.contentEquals(other.secret) &&
            algorithm == other.algorithm &&
            digits == other.digits &&
            period == other.period &&
            issuer == other.issuer

    override fun hashCode(): Int {
        var result = secret.contentHashCode()
        result = 31 * result + algorithm.hashCode()
        result = 31 * result + digits
        result = 31 * result + period
        result = 31 * result + (issuer?.hashCode() ?: 0)
        return result
    }

    /** The code for [instant], with leading zeros and the seconds it stays valid (1 to [period]). */
    fun codeAt(instant: Instant): TotpCode {
        val seconds = instant.epochSecond
        val counter = seconds / period
        val hash = hmac(counter)
        val offset = hash.last().toInt() and LOW_NIBBLE_MASK
        val binary =
            ((hash[offset].toInt() and SIGN_BIT_MASK) shl SHIFT_24) or
                ((hash[offset + 1].toInt() and BYTE_MASK) shl SHIFT_16) or
                ((hash[offset + 2].toInt() and BYTE_MASK) shl SHIFT_8) or
                (hash[offset + LAST_TRUNCATION_INDEX].toInt() and BYTE_MASK)
        val code = (binary % decimalModulus(digits)).toString().padStart(digits, '0')
        val elapsed = (seconds % period).toInt()
        val secondsRemaining = if (elapsed == 0) period else period - elapsed
        return TotpCode(code, secondsRemaining, period)
    }

    private fun hmac(counter: Long): ByteArray {
        val mac = Mac.getInstance(algorithm.macName)
        mac.init(SecretKeySpec(secret, algorithm.macName))
        return mac.doFinal(counterBytes(counter))
    }

    private fun counterBytes(counter: Long): ByteArray {
        val bytes = ByteArray(COUNTER_BYTES)
        var value = counter
        for (index in bytes.indices.reversed()) {
            bytes[index] = (value and BYTE_MASK.toLong()).toByte()
            value = value ushr BYTE_BITS
        }
        return bytes
    }

    private fun decimalModulus(digits: Int): Int {
        var modulus = 1
        repeat(digits) { modulus *= DECIMAL_BASE }
        return modulus
    }

    companion object {
        /**
         * A configuration from a Base32 secret (case-insensitive, spaces and hyphens ignored), or null when the
         * secret cannot be decoded or is empty, [digits] is outside 6..8, or [period] is not positive.
         */
        fun fromBase32(
            secret: String,
            algorithm: TotpAlgorithm = TotpAlgorithm.SHA1,
            digits: Int = TOTP_DEFAULT_DIGITS,
            period: Int = TOTP_DEFAULT_PERIOD,
            issuer: String? = null,
        ): TotpConfig? {
            val decoded = base32Decode(secret)?.takeIf { it.isNotEmpty() } ?: return null
            if (digits !in MIN_DIGITS..MAX_DIGITS || period <= 0) return null
            return TotpConfig(decoded, algorithm, digits, period, issuer?.takeIf { it.isNotBlank() })
        }
    }
}

/**
 * The TOTP configuration of this entry, or null when it has none this code understands.
 *
 * A KeePassXC `otp` field (an `otpauth://totp/...` URI) takes priority, and an unusable one is not replaced by
 * another format; otherwise the KeeTrayTOTP fields (`TOTP Seed` and, optionally, `TOTP Settings`), and otherwise
 * the `TimeOtp-*` fields KeePass 2.47+ writes. Anything else (another URI scheme, HOTP, a bad secret or an
 * out-of-range parameter) answers null and never throws.
 */
fun Entry.totp(): TotpConfig? {
    fields[OTP_FIELD]?.let { return (parseOtpAuth(it.value) as? TotpParse.Ok)?.config }
    fields[TOTP_SEED_FIELD]?.let { seed ->
        return parseKeeTrayTotp(seed.value, fields[TOTP_SETTINGS_FIELD]?.value)
    }
    return parseTimeOtp(fields)
}

/**
 * Reads an `otpauth://totp/...` URI and never throws: every rejection carries its [TotpInvalid] reason. The account
 * comes from the URI label, without the optional `issuer:` prefix, and is null when it is blank.
 */
@Suppress("CyclomaticComplexMethod", "ReturnCount", "SwallowedException")
fun parseOtpAuth(text: String): TotpParse {
    val uri =
        try {
            URI(text.trim())
        } catch (failure: URISyntaxException) {
            return TotpParse.Invalid(TotpInvalid.MALFORMED)
        }
    if (!OTPAUTH_SCHEME.equals(uri.scheme, ignoreCase = true)) return TotpParse.Invalid(TotpInvalid.NOT_OTPAUTH)
    if (!OTPAUTH_TOTP.equals(uri.host, ignoreCase = true)) return TotpParse.Invalid(TotpInvalid.NOT_TOTP)
    val parameters = queryParameters(uri.rawQuery)
    val secret =
        parameters[SECRET_PARAMETER]?.let(::base32Decode)?.takeIf { it.isNotEmpty() }
            ?: return TotpParse.Invalid(TotpInvalid.BAD_SECRET)
    val period =
        parameters[PERIOD_PARAMETER]?.let { parameter ->
            parameter.toIntOrNull() ?: return TotpParse.Invalid(TotpInvalid.BAD_PERIOD)
        } ?: TOTP_DEFAULT_PERIOD
    if (period <= 0) return TotpParse.Invalid(TotpInvalid.BAD_PERIOD)
    val digits =
        parameters[DIGITS_PARAMETER]?.let { parameter ->
            parameter.toIntOrNull() ?: return TotpParse.Invalid(TotpInvalid.BAD_DIGITS)
        } ?: TOTP_DEFAULT_DIGITS
    if (digits !in MIN_DIGITS..MAX_DIGITS) return TotpParse.Invalid(TotpInvalid.BAD_DIGITS)
    val algorithm =
        parameters[ALGORITHM_PARAMETER]?.let { parameter ->
            parseAlgorithm(parameter) ?: return TotpParse.Invalid(TotpInvalid.BAD_ALGORITHM)
        } ?: TotpAlgorithm.SHA1
    val issuer = parameters[ISSUER_PARAMETER]?.takeIf { it.isNotBlank() }
    return TotpParse.Ok(TotpConfig(secret, algorithm, digits, period, issuer), accountOf(uri.rawPath, issuer))
}

@Suppress("ReturnCount")
private fun parseKeeTrayTotp(
    seed: String,
    settings: String?,
): TotpConfig? {
    val secret = base32Decode(seed)?.takeIf { it.isNotEmpty() } ?: return null
    var period = TOTP_DEFAULT_PERIOD
    var digits = TOTP_DEFAULT_DIGITS
    if (!settings.isNullOrBlank()) {
        val parts = settings.split(SETTINGS_SEPARATOR)
        parts.getOrNull(0)?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
            period = text.toIntOrNull() ?: return null
        }
        parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.let { text ->
            digits = text.toIntOrNull() ?: return null
        }
        if (period <= 0 || digits !in MIN_DIGITS..MAX_DIGITS) return null
    }
    return TotpConfig(secret, TotpAlgorithm.SHA1, digits, period)
}

@Suppress("ReturnCount")
private fun parseTimeOtp(fields: Map<String, FieldValue>): TotpConfig? {
    val secretField = TIME_OTP_SECRET_FIELDS.filter { fields.containsKey(it) }.singleOrNull() ?: return null
    val secret = decodeTimeOtpSecret(secretField, requireNotNull(fields[secretField]).value) ?: return null
    val digits =
        fields[TIME_OTP_LENGTH_FIELD]?.value?.let { text ->
            text.trim().toIntOrNull() ?: return null
        } ?: TOTP_DEFAULT_DIGITS
    if (digits !in MIN_DIGITS..MAX_DIGITS) return null
    val period =
        fields[TIME_OTP_PERIOD_FIELD]?.value?.let { text ->
            text.trim().toIntOrNull() ?: return null
        } ?: TOTP_DEFAULT_PERIOD
    if (period <= 0) return null
    val algorithm =
        fields[TIME_OTP_ALGORITHM_FIELD]?.value?.let { text ->
            parseTimeOtpAlgorithm(text) ?: return null
        } ?: TotpAlgorithm.SHA1
    return TotpConfig(secret, algorithm, digits, period)
}

private fun decodeTimeOtpSecret(
    field: String,
    value: String,
): ByteArray? =
    when (field) {
        TIME_OTP_SECRET_FIELD -> value.toByteArray(StandardCharsets.UTF_8)
        TIME_OTP_SECRET_HEX_FIELD -> decodeHex(value)
        TIME_OTP_SECRET_BASE32_FIELD -> base32Decode(value)
        TIME_OTP_SECRET_BASE64_FIELD -> decodeBase64(value)
        else -> null
    }?.takeIf { it.isNotEmpty() }

private fun decodeHex(text: String): ByteArray? {
    val cleaned = text.trim()
    if (cleaned.isEmpty() || cleaned.length % HEX_DIGITS_PER_BYTE != 0) return null
    val bytes = ByteArray(cleaned.length / HEX_DIGITS_PER_BYTE)
    for (index in bytes.indices) {
        val high = Character.digit(cleaned[index * HEX_DIGITS_PER_BYTE], HEX_RADIX)
        val low = Character.digit(cleaned[index * HEX_DIGITS_PER_BYTE + 1], HEX_RADIX)
        if (high < 0 || low < 0) return null
        bytes[index] = ((high shl NIBBLE_BITS) or low).toByte()
    }
    return bytes
}

@Suppress("SwallowedException")
private fun decodeBase64(text: String): ByteArray? =
    try {
        Base64.getDecoder().decode(text.trim())
    } catch (failure: IllegalArgumentException) {
        null
    }

private fun parseTimeOtpAlgorithm(value: String): TotpAlgorithm? =
    when (value.trim().uppercase()) {
        "HMAC-SHA-1" -> TotpAlgorithm.SHA1
        "HMAC-SHA-256" -> TotpAlgorithm.SHA256
        "HMAC-SHA-512" -> TotpAlgorithm.SHA512
        else -> null
    }

private fun accountOf(
    rawPath: String?,
    issuer: String?,
): String? {
    val label = decodeParameter(rawPath.orEmpty().removePrefix(LABEL_PREFIX.toString()))
    val withoutIssuer =
        if (issuer != null && label.startsWith(issuer + ISSUER_SEPARATOR)) {
            label.removePrefix(issuer + ISSUER_SEPARATOR)
        } else {
            label
        }
    return withoutIssuer.takeIf { it.isNotBlank() }
}

private fun queryParameters(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrEmpty()) return emptyMap()
    val result = LinkedHashMap<String, String>()
    rawQuery.split(PARAMETER_SEPARATOR).forEach { part ->
        val separator = part.indexOf(NAME_SEPARATOR)
        if (separator < 0) return@forEach
        val name = decodeParameter(part.substring(0, separator))
        if (name.isEmpty() || result.containsKey(name)) return@forEach
        result[name] = decodeParameter(part.substring(separator + 1))
    }
    return result
}

// A malformed percent escape keeps the text as written: parsing never throws.
@Suppress("SwallowedException")
private fun decodeParameter(value: String): String =
    try {
        URLDecoder.decode(value, StandardCharsets.UTF_8)
    } catch (failure: IllegalArgumentException) {
        value
    }

private fun parseAlgorithm(value: String): TotpAlgorithm? =
    TotpAlgorithm.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }

/** RFC 4648 Base32: letters are case-insensitive, spaces and hyphens are ignored, padding is optional. */
private fun base32Decode(text: String): ByteArray? {
    val cleaned = text.filter { !it.isWhitespace() && it != BASE32_SEPARATOR }
    if (cleaned.isEmpty()) return null
    val out = ByteArrayOutputStream()
    var buffer = 0
    var bits = 0
    for (character in cleaned) {
        if (character == BASE32_PADDING) continue
        val index = BASE32_ALPHABET.indexOf(character.uppercaseChar())
        if (index < 0) return null
        buffer = (buffer shl BASE32_BITS) or index
        bits += BASE32_BITS
        if (bits >= BYTE_BITS) {
            bits -= BYTE_BITS
            out.write((buffer shr bits) and BYTE_MASK)
            buffer = buffer and ((1 shl bits) - 1)
        }
    }
    return out.toByteArray()
}

/** RFC 4648 Base32 of [bytes]: uppercase letters, no padding, and "" for no bytes. */
fun base32Encode(bytes: ByteArray): String {
    val text = StringBuilder()
    var buffer = 0
    var bits = 0
    for (byte in bytes) {
        buffer = (buffer shl BYTE_BITS) or (byte.toInt() and BYTE_MASK)
        bits += BYTE_BITS
        while (bits >= BASE32_BITS) {
            bits -= BASE32_BITS
            text.append(BASE32_ALPHABET[(buffer shr bits) and BASE32_MASK])
        }
        buffer = buffer and ((1 shl bits) - 1)
    }
    if (bits > 0) text.append(BASE32_ALPHABET[(buffer shl (BASE32_BITS - bits)) and BASE32_MASK])
    return text.toString()
}

private const val OTPAUTH_SCHEME = "otpauth"
private const val OTPAUTH_TOTP = "totp"
private const val SECRET_PARAMETER = "secret"
private const val PERIOD_PARAMETER = "period"
private const val DIGITS_PARAMETER = "digits"
private const val ALGORITHM_PARAMETER = "algorithm"
private const val ISSUER_PARAMETER = "issuer"
private const val BASE32_SEPARATOR = '-'
private const val BASE32_PADDING = '='
