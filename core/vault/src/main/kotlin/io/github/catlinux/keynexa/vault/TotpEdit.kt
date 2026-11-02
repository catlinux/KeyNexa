package io.github.catlinux.keynexa.vault

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private const val OTPAUTH_SCHEME = "otpauth"
private const val OTPAUTH_TOTP = "totp"
private const val SCHEME_SEPARATOR = "://"
private const val SECRET_PARAMETER = "secret"
private const val ISSUER_PARAMETER = "issuer"
private const val ALGORITHM_PARAMETER = "algorithm"
private const val DIGITS_PARAMETER = "digits"
private const val PERIOD_PARAMETER = "period"
private const val LABEL_SEPARATOR = ":"
private const val PARAMETER_SEPARATOR = "&"
private const val QUERY_SEPARATOR = "?"
private const val NAME_SEPARATOR = "="
private const val PATH_SEPARATOR = "/"
private const val ENCODED_SPACE = "%20"
private const val PLUS_SIGN = "+"

/**
 * The `otpauth://totp/` URI that KeePassXC stores in an entry's `otp` field.
 *
 * The label is `issuer:account` when both are given, and [account] or the issuer alone otherwise. Only the
 * parameters that differ from the defaults are written, so the URI stays as short as the usual one.
 */
fun TotpConfig.toOtpAuthUri(account: String?): String {
    val issuerValue = issuer?.takeIf { it.isNotBlank() }
    val query = StringBuilder()
    query.append(SECRET_PARAMETER).append(NAME_SEPARATOR).append(base32Encode(secret))
    if (issuerValue != null) {
        query
            .append(PARAMETER_SEPARATOR)
            .append(ISSUER_PARAMETER)
            .append(NAME_SEPARATOR)
            .append(encode(issuerValue))
    }
    if (algorithm != TotpAlgorithm.SHA1) {
        query
            .append(PARAMETER_SEPARATOR)
            .append(ALGORITHM_PARAMETER)
            .append(NAME_SEPARATOR)
            .append(algorithm.name)
    }
    if (digits != TOTP_DEFAULT_DIGITS) {
        query
            .append(PARAMETER_SEPARATOR)
            .append(DIGITS_PARAMETER)
            .append(NAME_SEPARATOR)
            .append(digits)
    }
    if (period != TOTP_DEFAULT_PERIOD) {
        query
            .append(PARAMETER_SEPARATOR)
            .append(PERIOD_PARAMETER)
            .append(NAME_SEPARATOR)
            .append(period)
    }
    val path = OTPAUTH_SCHEME + SCHEME_SEPARATOR + OTPAUTH_TOTP + PATH_SEPARATOR + encode(labelOf(account))
    return path + QUERY_SEPARATOR + query
}

private fun TotpConfig.labelOf(account: String?): String {
    val issuerValue = issuer?.takeIf { it.isNotBlank() }
    val accountValue = account?.takeIf { it.isNotBlank() }
    return when {
        issuerValue != null && accountValue != null -> issuerValue + LABEL_SEPARATOR + accountValue
        issuerValue != null -> issuerValue
        else -> accountValue.orEmpty()
    }
}

// URLEncoder is the one Java encoder that follows the UTF-8 form the format expects, but it writes a space as
// "+", which the URI syntax does not mean the same way.
private fun encode(text: String): String =
    URLEncoder.encode(text, StandardCharsets.UTF_8).replace(PLUS_SIGN, ENCODED_SPACE)

/**
 * This entry with its two-factor code replaced by [config], stored in the protected `otp` field as KeePassXC does.
 *
 * The KeeTrayTOTP and `TimeOtp-*` fields are removed, so the entry never holds two secrets that can drift apart;
 * every other field keeps its value and its place.
 */
fun Entry.withTotp(
    config: TotpConfig,
    account: String?,
): Entry {
    val otp = FieldValue(config.toOtpAuthUri(account), protected = true)
    val fields = LinkedHashMap<String, FieldValue>()
    this.fields.forEach { (name, value) ->
        when {
            name == OTP_FIELD -> fields[name] = otp
            isTotpField(name) -> Unit
            else -> fields[name] = value
        }
    }
    if (OTP_FIELD !in fields) fields[OTP_FIELD] = otp
    return copy(fields = fields)
}

/** This entry without its two-factor code: the `otp` field and both other formats go, every other field stays. */
fun Entry.withoutTotp(): Entry = copy(fields = fields.filterNot { (name, _) -> isTotpField(name) })

private fun isTotpField(name: String): Boolean = isTotpFieldName(name)

/**
 * True for the names of the fields that hold a two-factor code in any of the formats this code reads. An editor keeps
 * them out of its list of custom fields, because the code has a section of its own, and refuses them as new names.
 */
fun isTotpFieldName(name: String): Boolean =
    name == OTP_FIELD || name == TOTP_SEED_FIELD || name == TOTP_SETTINGS_FIELD || name.startsWith(TIME_OTP_PREFIX)

/** The account written in the entry's `otp` URI label, or null when the code is in another format or has none. */
fun Entry.totpAccount(): String? {
    val uri = fields[OTP_FIELD]?.value ?: return null
    return (parseOtpAuth(uri) as? TotpParse.Ok)?.account
}
