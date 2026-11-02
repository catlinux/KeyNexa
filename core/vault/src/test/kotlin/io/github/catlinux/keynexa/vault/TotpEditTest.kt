package io.github.catlinux.keynexa.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import java.util.UUID

/** Writing a TOTP into an entry, and reading back every format it may arrive in. */
class TotpEditTest {
    @Test
    fun aUriAndAConfigSurviveTheRoundTrip() {
        for (algorithm in TotpAlgorithm.entries) {
            for (digits in listOf(6, 8)) {
                val config = TotpConfig(ascii(SHA1_SECRET), algorithm, digits, PERIOD, ISSUER)

                val parsed = ok(config.toOtpAuthUri(ACCOUNT))

                assertEquals(config, parsed.config)
                assertEquals(ACCOUNT, parsed.account)
            }
        }
    }

    @Test
    fun theReparsedConfigsKeepTheRfc6238Vectors() {
        val vectors =
            listOf(
                Triple(SHA1_SECRET, TotpAlgorithm.SHA1, "94287082"),
                Triple(SHA256_SECRET, TotpAlgorithm.SHA256, "46119246"),
                Triple(SHA512_SECRET, TotpAlgorithm.SHA512, "90693936"),
            )

        for ((rawSecret, algorithm, expected) in vectors) {
            val original = requireNotNull(TotpConfig.fromBase32(base32Encode(ascii(rawSecret)), algorithm, digits = 8))

            val parsed = ok(original.toOtpAuthUri(ACCOUNT))

            assertEquals(original, parsed.config)
            assertEquals(expected, parsed.config.codeAt(Instant.ofEpochSecond(59)).code)
        }
    }

    @Test
    fun theUriOmitsTheDefaultsAndKeepsTheRest() {
        val defaults = TotpConfig(ascii(SHA1_SECRET))
        val changed = TotpConfig(ascii(SHA1_SECRET), TotpAlgorithm.SHA256, digits = 8, period = 60)

        val defaultUri = defaults.toOtpAuthUri(ACCOUNT)
        val changedUri = changed.toOtpAuthUri(ACCOUNT)

        assertFalse(defaultUri.contains("algorithm="))
        assertFalse(defaultUri.contains("digits="))
        assertFalse(defaultUri.contains("period="))
        assertTrue(changedUri.contains("algorithm=SHA256"))
        assertTrue(changedUri.contains("digits=8"))
        assertTrue(changedUri.contains("period=60"))
    }

    @Test
    fun withTotpLeavesOnlyTheKeePassXcField() {
        val config = TotpConfig(ascii(SHA1_SECRET), issuer = ISSUER)
        val withOtp =
            entry(
                "Title" to "Mail",
                OTP_FIELD to "otpauth://totp/Old?secret=JBSWY3DPEHPK3PXP",
                "Notes" to "note",
            )
        val withKeeTray =
            entry(
                "Title" to "Mail",
                TOTP_SEED_FIELD to "JBSWY3DPEHPK3PXP",
                TOTP_SETTINGS_FIELD to "30;6",
                "UserName" to "alice",
            )
        val withTimeOtp =
            entry(
                TIME_OTP_SECRET_FIELD to "clave-ñandú",
                "Title" to "Mail",
                TIME_OTP_LENGTH_FIELD to "8",
                TIME_OTP_PERIOD_FIELD to "60",
                TIME_OTP_ALGORITHM_FIELD to "HMAC-SHA-256",
            )

        val rewritten =
            listOf(
                withOtp.withTotp(config, ACCOUNT),
                withKeeTray.withTotp(config, ACCOUNT),
                withTimeOtp.withTotp(config, ACCOUNT),
            )

        assertEquals(listOf("Title", OTP_FIELD, "Notes"), rewritten[0].fields.keys.toList())
        assertEquals(listOf("Title", "UserName", OTP_FIELD), rewritten[1].fields.keys.toList())
        assertEquals(listOf("Title", OTP_FIELD), rewritten[2].fields.keys.toList())
        for (entry in rewritten) {
            val otp = requireNotNull(entry.fields[OTP_FIELD])
            assertTrue(otp.protected)
            assertEquals(config, entry.totp())
            assertEquals(ACCOUNT, ok(otp.value).account)
            assertEquals("Mail", entry.title)
        }
        assertEquals("note", rewritten[0].fields["Notes"]?.value)
        assertEquals("alice", rewritten[1].userName)
    }

    @Test
    fun withoutTotpRemovesEveryFormatAndKeepsTheOtherFields() {
        val withOtp = entry("Title" to "Mail", OTP_FIELD to "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP", "Notes" to "n")
        val withKeeTray = entry("Title" to "Mail", TOTP_SEED_FIELD to "JBSWY3DPEHPK3PXP", "UserName" to "alice")
        val withTimeOtp =
            entry(
                "Title" to "Mail",
                TIME_OTP_SECRET_FIELD to "abc",
                TIME_OTP_LENGTH_FIELD to "8",
                TIME_OTP_PERIOD_FIELD to "60",
            )

        for (entry in listOf(withOtp, withKeeTray, withTimeOtp).map { it.withoutTotp() }) {
            assertTrue(entry.fields.keys.none { it == OTP_FIELD || it.startsWith(TIME_OTP_PREFIX) })
            assertTrue(entry.fields.keys.none { it == TOTP_SEED_FIELD || it == TOTP_SETTINGS_FIELD })
            assertNull(entry.totp())
            assertEquals("Mail", entry.title)
        }
        assertEquals("n", withOtp.withoutTotp().fields["Notes"]?.value)
        assertEquals("alice", withKeeTray.withoutTotp().userName)
    }

    @Test
    fun editingAnEntryWithATotpRecordsOneVersion() {
        val vault = editorVault()
        val config = TotpConfig(ascii(SHA1_SECRET), TotpAlgorithm.SHA256, digits = 8, issuer = ISSUER)

        val edited = editor().editEntry(vault, GITHUB_ID) { it.withTotp(config, ACCOUNT) }

        val entry = requireNotNull(edited.root.findEntry(GITHUB_ID))
        assertEquals(1, entry.history.size)
        assertEquals(vault.root.findEntry(GITHUB_ID), entry.history.single())
        assertEquals(config, entry.totp())
        assertEquals("GitHub", entry.title)
    }

    @Test
    fun parseOtpAuthAnswersTheReasonOfARejection() {
        val rejections =
            mapOf(
                "steam://open/1234" to TotpInvalid.NOT_OTPAUTH,
                "otpauth://hotp/x?secret=JBSWY3DPEHPK3PXP&counter=1" to TotpInvalid.NOT_TOTP,
                "otpauth://totp/x?secret=" to TotpInvalid.BAD_SECRET,
                "otpauth://totp/x?secret=!!!!!!!!" to TotpInvalid.BAD_SECRET,
                "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&period=0" to TotpInvalid.BAD_PERIOD,
                "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&period=abc" to TotpInvalid.BAD_PERIOD,
                "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&digits=5" to TotpInvalid.BAD_DIGITS,
                "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&digits=9" to TotpInvalid.BAD_DIGITS,
                "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&algorithm=MD5" to TotpInvalid.BAD_ALGORITHM,
                "otpauth://totp/x y?secret=JBSWY3DPEHPK3PXP" to TotpInvalid.MALFORMED,
            )

        for ((text, reason) in rejections) {
            assertEquals(text, TotpParse.Invalid(reason), parseOtpAuth(text))
        }
    }

    @Test
    fun parseOtpAuthReadsTheAccountOfTheLabel() {
        val plain = ok("otpauth://totp/Example:alice@example.com?secret=JBSWY3DPEHPK3PXP&issuer=Example")
        val encoded = ok("otpauth://totp/Example%3Aalice%40example.com?secret=JBSWY3DPEHPK3PXP&issuer=Example")
        val bare = ok("otpauth://totp/Example%3Aalice%40example.com?secret=JBSWY3DPEHPK3PXP")
        val empty = ok("otpauth://totp/?secret=JBSWY3DPEHPK3PXP")

        assertEquals("alice@example.com", plain.account)
        assertEquals("alice@example.com", encoded.account)
        assertEquals("Example:alice@example.com", bare.account)
        assertNull(empty.account)
        assertEquals(TotpConfig.fromBase32("JBSWY3DPEHPK3PXP", issuer = "Example"), plain.config)
    }

    @Test
    fun everyTimeOtpSecretEncodingGivesTheSameSecret() {
        val secret = "clave-ñandú".toByteArray(StandardCharsets.UTF_8)
        val encodings =
            listOf(
                TIME_OTP_SECRET_FIELD to "clave-ñandú",
                TIME_OTP_SECRET_HEX_FIELD to secret.joinToString("") { "%02x".format(it) },
                TIME_OTP_SECRET_BASE32_FIELD to base32Encode(secret),
                TIME_OTP_SECRET_BASE64_FIELD to Base64.getEncoder().encodeToString(secret),
            )

        for ((name, value) in encodings) {
            val config = requireNotNull(entry(name to value).totp())

            assertEquals(secret.toList(), config.secret.toList())
            assertEquals(TotpAlgorithm.SHA1, config.algorithm)
            assertEquals(6, config.digits)
            assertEquals(30, config.period)
        }
    }

    @Test
    fun theTimeOtpSettingsAreRead() {
        val entry =
            entry(
                TIME_OTP_SECRET_FIELD to "clave",
                TIME_OTP_LENGTH_FIELD to "8",
                TIME_OTP_PERIOD_FIELD to "60",
                TIME_OTP_ALGORITHM_FIELD to "hmac-sha-256",
            )

        val config = requireNotNull(entry.totp())

        assertEquals(8, config.digits)
        assertEquals(60, config.period)
        assertEquals(TotpAlgorithm.SHA256, config.algorithm)
    }

    @Test
    fun unusableTimeOtpFieldsAnswerNull() {
        val unusable =
            listOf(
                entry(TIME_OTP_SECRET_FIELD to "clave", TIME_OTP_SECRET_HEX_FIELD to "636c617665"),
                entry(TIME_OTP_SECRET_FIELD to ""),
                entry(TIME_OTP_SECRET_HEX_FIELD to "abc"),
                entry(TIME_OTP_SECRET_HEX_FIELD to "zz"),
                entry(TIME_OTP_SECRET_BASE32_FIELD to "not base32!"),
                entry(TIME_OTP_SECRET_BASE64_FIELD to "!!!!"),
                entry(TIME_OTP_SECRET_FIELD to "clave", TIME_OTP_LENGTH_FIELD to "5"),
                entry(TIME_OTP_SECRET_FIELD to "clave", TIME_OTP_LENGTH_FIELD to "9"),
                entry(TIME_OTP_SECRET_FIELD to "clave", TIME_OTP_LENGTH_FIELD to "abc"),
                entry(TIME_OTP_SECRET_FIELD to "clave", TIME_OTP_PERIOD_FIELD to "0"),
                entry(TIME_OTP_SECRET_FIELD to "clave", TIME_OTP_PERIOD_FIELD to "abc"),
                entry(TIME_OTP_SECRET_FIELD to "clave", TIME_OTP_ALGORITHM_FIELD to "HMAC-MD5"),
            )

        assertNull(entry().totp())
        for (entry in unusable) {
            assertNull(entry.totp())
        }
    }

    @Test
    fun theOtpFieldWinsOverTheOtherFormats() {
        val withOtp =
            entry(
                OTP_FIELD to "otpauth://totp/x?secret=JBSWY3DPEHPK3PXP&period=60",
                TIME_OTP_SECRET_FIELD to "clave",
                TIME_OTP_PERIOD_FIELD to "90",
            )
        val withKeeTray =
            entry(
                TOTP_SEED_FIELD to "JBSWY3DPEHPK3PXP",
                TOTP_SETTINGS_FIELD to "45;8",
                TIME_OTP_SECRET_FIELD to "clave",
                TIME_OTP_PERIOD_FIELD to "90",
            )
        val withTimeOtp = entry(TIME_OTP_SECRET_FIELD to "clave", TIME_OTP_PERIOD_FIELD to "90")

        assertEquals(60, requireNotNull(withOtp.totp()).period)
        assertEquals(45, requireNotNull(withKeeTray.totp()).period)
        assertEquals(8, requireNotNull(withKeeTray.totp()).digits)
        assertEquals(90, requireNotNull(withTimeOtp.totp()).period)
    }

    @Test
    fun nothingSecretIsPrinted() {
        val secret = ascii(SHA1_SECRET)
        val config = TotpConfig(secret, issuer = ISSUER)
        val valid = ok("otpauth://totp/Example:alice@example.com?secret=${base32Encode(secret)}&issuer=Example")
        val invalid = parseOtpAuth("otpauth://totp/x?secret=!!!!!!!!")

        assertTrue(invalid is TotpParse.Invalid)
        for (text in listOf(config.toString(), valid.toString(), invalid.toString())) {
            assertFalse(text.contains(base32Encode(secret)))
            assertFalse(text.contains(String(secret, StandardCharsets.UTF_8)))
        }
        assertFalse(valid.toString().contains("alice@example.com"))
        assertTrue(valid.toString().contains("account=redacted"))
        assertNotNull(invalid.toString())
    }

    @Test
    fun theTotpFieldNamesAreTheOnesEveryFormatUses() {
        val names = listOf("otp", "TOTP Seed", "TOTP Settings", "TimeOtp-Secret-Base32", "TimeOtp-Length")

        assertTrue(names.all(::isTotpFieldName))
        assertFalse(listOf("Title", "Password", "Recovery code", "otp2", "totp").any(::isTotpFieldName))
    }

    @Test
    fun theAccountIsReadBackFromTheOtpField() {
        val config = TotpConfig(ascii(SHA1_SECRET), issuer = ISSUER)
        val written = entry("Title" to "Mail").withTotp(config, ACCOUNT)

        assertEquals(ACCOUNT, written.totpAccount())
        assertNull(entry("Title" to "Mail").totpAccount())
        assertNull(entry("TOTP Seed" to base32Encode(ascii(SHA1_SECRET))).totpAccount())
    }

    private fun ok(text: String): TotpParse.Ok =
        requireNotNull(parseOtpAuth(text) as? TotpParse.Ok) { "The URI did not parse." }

    private fun entry(vararg fields: Pair<String, String>): Entry =
        Entry(
            id = UUID.randomUUID(),
            fields = fields.associate { (name, value) -> name to FieldValue(value) },
        )

    private fun ascii(text: String): ByteArray = text.toByteArray(StandardCharsets.US_ASCII)

    private companion object {
        const val PERIOD = 45
        const val ISSUER = "Example Servers"
        const val ACCOUNT = "ana:contraseña ñandú@example.com"
        const val SHA1_SECRET = "12345678901234567890"
        const val SHA256_SECRET = "12345678901234567890123456789012"
        const val SHA512_SECRET = "1234567890123456789012345678901234567890123456789012345678901234"
    }
}
