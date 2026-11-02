package io.github.catlinux.keynexa.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import kotlin.random.Random

/**
 * The Google Authenticator export reader: batches built with a minimal protobuf encoder, every size limit, broken
 * Base64 and framing, truncation at every length, and a deterministic fuzz pass.
 */
@Suppress("LongParameterList")
class AuthenticatorMigrationTest {
    @Test
    fun threeTotpAccountsComeOutWithTheirSettingsAndCodes() {
        val data =
            payload(
                account(secret = ascii(SHA1_TEXT), name = "Example:alice", algorithm = 1, digits = 1),
                account(secret = ascii(SHA256_TEXT), name = "Bank:bob", algorithm = 2, digits = 2),
                account(secret = ascii(SHA512_TEXT), name = "Mail:carol", algorithm = 3, digits = 1),
            )
        val expected =
            listOf(
                TotpConfig(ascii(SHA1_TEXT), TotpAlgorithm.SHA1, 6, TOTP_PERIOD, "Example"),
                TotpConfig(ascii(SHA256_TEXT), TotpAlgorithm.SHA256, 8, TOTP_PERIOD, "Bank"),
                TotpConfig(ascii(SHA512_TEXT), TotpAlgorithm.SHA512, 6, TOTP_PERIOD, "Mail"),
            )

        val accounts = batchOf(uriOf(data)).accounts

        assertEquals(3, accounts.size)
        for ((account, config) in accounts.zip(expected)) {
            assertEquals(config, account.config)
            assertEquals(config.codeAt(INSTANT), account.config?.codeAt(INSTANT))
            assertNull(account.unsupported)
        }
        assertEquals(listOf("alice", "bob", "carol"), accounts.map { it.account })
        assertEquals(listOf("Example", "Bank", "Mail"), accounts.map { it.issuer })
    }

    @Test
    fun theBatchNumbersAreKept() {
        val data =
            payload(
                account(secret = ascii(SHA1_TEXT)),
                batchSize = 3,
                batchIndex = 1,
                batchId = 77,
            )

        val batch = batchOf(uriOf(data))

        assertEquals(3, batch.batchSize)
        assertEquals(1, batch.batchIndex)
        assertEquals(77, batch.batchId)
        assertEquals(1, batch.accounts.size)
    }

    @Test
    fun theNameSplitsIssuerAndAccount() {
        val cases: List<Triple<String?, String?, Pair<String?, String?>>> =
            listOf(
                Triple("Example:alice", null, "Example" to "alice"),
                Triple("  Example :  alice  ", "", "Example" to "alice"),
                Triple("alice", "Example", "Example" to "alice"),
                Triple("Example:alice", "Example", "Example" to "alice"),
                Triple("Other:alice", "Example", "Example" to "Other:alice"),
                Triple("alice", null, null to "alice"),
                Triple("Example:", null, "Example" to null),
                Triple(":", null, null to null),
                Triple(null, "Example", "Example" to null),
            )

        for ((name, issuer, expected) in cases) {
            val data = payload(account(secret = ascii(SHA1_TEXT), name = name, issuer = issuer))

            val account = batchOf(uriOf(data)).accounts.single()

            assertEquals("name=$name", expected.first, account.issuer)
            assertEquals("name=$name", expected.second, account.account)
        }
    }

    @Test
    fun unsupportedAccountsKeepTheirNamesWithoutAConfig() {
        val data =
            payload(
                account(secret = ascii(SHA1_TEXT), name = "Example:hotp", type = 1),
                account(secret = ascii(SHA1_TEXT), name = "Example:md5", algorithm = 4),
                account(secret = ascii(SHA1_TEXT), name = "Example:digits", digits = 3),
                account(secret = byteArrayOf(), name = "Example:empty"),
                account(secret = ByteArray(MAX_SECRET_BYTES + 1), name = "Example:long"),
                account(secret = null, name = "Example:absent"),
                account(secret = ascii(SHA1_TEXT), name = "Example:mixed", algorithm = 4, digits = 9),
            )

        val accounts = batchOf(uriOf(data)).accounts

        assertEquals(
            listOf(
                MigrationUnsupported.HOTP,
                MigrationUnsupported.ALGORITHM,
                MigrationUnsupported.DIGITS,
                MigrationUnsupported.BAD_SECRET,
                MigrationUnsupported.BAD_SECRET,
                MigrationUnsupported.BAD_SECRET,
                MigrationUnsupported.ALGORITHM,
            ),
            accounts.map { it.unsupported },
        )
        for (account in accounts) {
            assertNull(account.config)
            assertEquals("Example", account.issuer)
            assertNotNull(account.account)
        }
    }

    @Test
    fun anyTypeThatIsNotTotpIsHotp() {
        val data =
            payload(
                account(secret = ascii(SHA1_TEXT), type = 0),
                account(secret = ascii(SHA1_TEXT), type = 1),
                account(secret = ascii(SHA1_TEXT), type = 3),
                account(secret = ascii(SHA1_TEXT), type = 99),
            )

        val accounts = batchOf(uriOf(data)).accounts

        assertNotNull(accounts.first().config)
        assertNull(accounts.first().unsupported)
        assertEquals(
            listOf(MigrationUnsupported.HOTP, MigrationUnsupported.HOTP, MigrationUnsupported.HOTP),
            accounts.drop(1).map { it.unsupported },
        )
    }

    @Test
    fun unknownFieldsAreSkipped() {
        val data =
            payload(
                account(
                    secret = ascii(SHA1_TEXT),
                    name = "Example:alice",
                    extra = { writer ->
                        writer.number(UNKNOWN_VARINT_FIELD, 9_999_999_999)
                        writer.bytes(UNKNOWN_BYTES_FIELD, byteArrayOf(1, 2, 3))
                        writer.tag(UNKNOWN_FIXED_32_FIELD, WIRE_FIXED_32).raw(byteArrayOf(4, 5, 6, 7))
                        writer.tag(UNKNOWN_FIXED_64_FIELD, WIRE_FIXED_64).raw(ByteArray(FIXED_64_BYTES))
                    },
                ),
                extra = { writer ->
                    writer.number(UNKNOWN_VARINT_FIELD, 1)
                    writer.bytes(UNKNOWN_BYTES_FIELD, byteArrayOf(9))
                    writer.tag(UNKNOWN_FIXED_64_FIELD, WIRE_FIXED_64).raw(ByteArray(FIXED_64_BYTES))
                },
            )

        val accounts = batchOf(uriOf(data)).accounts

        assertEquals(1, accounts.size)
        assertEquals("alice", accounts.single().account)
        assertNotNull(accounts.single().config)
    }

    @Test
    fun aWrongSchemeOrHostIsNotAMigrationUri() {
        val data = Base64.getEncoder().encodeToString(payload(account(secret = ascii(SHA1_TEXT))))

        assertEquals(MigrationInvalid.NOT_MIGRATION_URI, reasonOf("otpauth://offline?data=$data"))
        assertEquals(MigrationInvalid.NOT_MIGRATION_URI, reasonOf("https://example.com?data=$data"))
        assertEquals(MigrationInvalid.NOT_MIGRATION_URI, reasonOf("otpauth-migration://online?data=$data"))
        assertEquals(MigrationInvalid.NOT_MIGRATION_URI, reasonOf("not a uri"))
    }

    @Test
    fun theDataAcceptsStandardUrlSafeAndUnpaddedBase64() {
        val data =
            payload(
                account(
                    secret = byteArrayOf(0xFB.toByte(), 0xEF.toByte(), 0xBF.toByte()),
                    name = "Example:alice",
                ),
            )
        val standard = Base64.getEncoder().encodeToString(data)
        val urlSafe = Base64.getUrlEncoder().withoutPadding().encodeToString(data)

        assertEquals(1, batchOf(MIGRATION_PREFIX + escape(standard)).accounts.size)
        assertFalse(urlSafe.contains('='))
        assertEquals(1, batchOf(MIGRATION_PREFIX + urlSafe).accounts.size)
    }

    @Test
    fun badBase64AndBrokenEscapesAreRejected() {
        assertEquals(MigrationInvalid.BAD_BASE64, reasonOf(MIGRATION_PREFIX + "!!!!"))
        assertEquals(MigrationInvalid.BAD_BASE64, reasonOf(MIGRATION_PREFIX + "%zz"))
        assertEquals(MigrationInvalid.BAD_BASE64, reasonOf(MIGRATION_PREFIX + "%4"))
        assertEquals(MigrationInvalid.BAD_BASE64, reasonOf(MIGRATION_PREFIX + "%"))
    }

    @Test
    fun duplicatedOrMissingDataIsMalformed() {
        val data = Base64.getEncoder().encodeToString(payload(account(secret = ascii(SHA1_TEXT))))

        assertEquals(MigrationInvalid.MALFORMED, reasonOf("$MIGRATION_PREFIX$data&data=$data"))
        assertEquals(MigrationInvalid.MALFORMED, reasonOf("otpauth-migration://offline"))
        assertEquals(MigrationInvalid.MALFORMED, reasonOf("otpauth-migration://offline?other=$data"))
    }

    @Test
    fun oversizedInputIsTooLarge() {
        assertTrue(MIGRATION_PREFIX.length + 70_000 > MAX_URI_CHARACTERS)
        assertEquals(MigrationInvalid.TOO_LARGE, reasonOf(MIGRATION_PREFIX + "A".repeat(70_000)))

        val hugeData = Base64.getEncoder().encodeToString(ByteArray(MAX_DATA_BYTES + 1))
        assertTrue(Base64.getDecoder().decode(hugeData).size > MAX_DATA_BYTES)
        assertEquals(MigrationInvalid.TOO_LARGE, reasonOf(MIGRATION_PREFIX + hugeData))
    }

    @Test
    fun moreThanOneHundredAccountsAreRejected() {
        val accounts = Array(MAX_ACCOUNTS + 1) { index -> account(secret = ascii("$SHA1_TEXT-$index")) }

        assertEquals(MigrationInvalid.TOO_MANY_ACCOUNTS, reasonOf(uriOf(payload(*accounts))))
        assertEquals(MAX_ACCOUNTS, batchOf(uriOf(payload(*accounts.take(MAX_ACCOUNTS).toTypedArray()))).accounts.size)
    }

    @Test
    fun everyTruncationIsSafe() {
        val original =
            payload(
                account(secret = ascii(SHA1_TEXT), name = "Example:alice", algorithm = 1, digits = 1),
                account(secret = ascii(SHA256_TEXT), name = "Bank:bob", algorithm = 2, digits = 2),
                account(secret = ascii(SHA512_TEXT), name = "Mail:carol", algorithm = 3, digits = 1),
            )
        val originalAccounts = batchOf(uriOf(original)).accounts.size

        for (length in 0 until original.size) {
            val result = AuthenticatorMigration.parse(uriOf(original.copyOf(length)))

            if (result is MigrationResult.Ok) {
                assertTrue(result.batch.accounts.size <= originalAccounts)
            }
        }
    }

    @Test
    fun brokenFramingIsMalformed() {
        val tenByteVarint = byteArrayOf(LENGTH_DELIMITED_KEY) + ByteArray(10) { 0xFF.toByte() }
        val elevenByteVarint =
            byteArrayOf(LENGTH_DELIMITED_KEY) + ByteArray(10) { 0x80.toByte() } + byteArrayOf(0x01)
        val reservedWireTypes = listOf(3, 4, 6, 7)

        assertEquals(MigrationInvalid.MALFORMED, reasonOf(uriOf(tenByteVarint)))
        assertEquals(MigrationInvalid.MALFORMED, reasonOf(uriOf(elevenByteVarint)))
        for (wire in reservedWireTypes) {
            assertEquals(MigrationInvalid.MALFORMED, reasonOf(uriOf(rawPayload(wireKey(wire)))))
        }
    }

    @Test
    fun invalidUtf8AndOverlongTextsAreMalformed() {
        val invalidUtf8 =
            account(
                secret = ascii(SHA1_TEXT),
                extra = { writer -> writer.bytes(FIELD_ACCOUNT_NAME, byteArrayOf(0xC3.toByte())) },
            )
        val overlongName = account(secret = ascii(SHA1_TEXT), name = "a".repeat(MAX_TEXT_CHARACTERS + 1))
        val overlongIssuer = account(secret = ascii(SHA1_TEXT), issuer = "b".repeat(MAX_TEXT_CHARACTERS + 1))

        assertEquals(MigrationInvalid.MALFORMED, reasonOf(uriOf(payload(invalidUtf8))))
        assertEquals(MigrationInvalid.MALFORMED, reasonOf(uriOf(payload(overlongName))))
        assertEquals(MigrationInvalid.MALFORMED, reasonOf(uriOf(payload(overlongIssuer))))
    }

    @Test
    fun nothingSecretIsPrinted() {
        val secretText = SHA1_TEXT
        val data = payload(account(secret = ascii(secretText), name = "Example:alice", issuer = "Example"))
        val uri = uriOf(data)
        val result = AuthenticatorMigration.parse(uri)
        assertTrue(result is MigrationResult.Ok)
        val batch = (result as MigrationResult.Ok).batch
        val account = batch.accounts.single()

        for (text in listOf(result.toString(), batch.toString(), account.toString())) {
            assertFalse(text.contains(secretText))
            assertFalse(text.contains(base32Encode(ascii(secretText))))
            assertFalse(text.contains("alice"))
            assertFalse(text.contains("Example"))
            assertFalse(text.contains(uri))
        }
        assertTrue(account.toString().contains("unsupported=null"))
    }

    /** A fixed seed, as in `DecoderMutationFuzzTest`: if it ever fails, the same input comes back on every run. */
    @Test
    fun randomInputsNeverThrow() {
        val random = Random(SEED)
        val valid =
            payload(
                account(secret = ascii(SHA1_TEXT), name = "Example:alice"),
                account(secret = ascii(SHA256_TEXT), name = "Bank:bob", algorithm = 2, digits = 2),
            )

        repeat(FUZZ_ITERATIONS) { index ->
            val data = if (index % 2 == 0) randomBytes(random) else mutate(valid, random)
            val result = AuthenticatorMigration.parse(uriOf(data))

            if (result is MigrationResult.Ok) {
                assertTrue(result.batch.accounts.size <= MAX_ACCOUNTS)
            }
        }
    }

    private fun batchOf(uri: String): MigrationBatch {
        val result = AuthenticatorMigration.parse(uri)
        assertTrue("expected Ok, got $result", result is MigrationResult.Ok)
        return (result as MigrationResult.Ok).batch
    }

    private fun reasonOf(uri: String): MigrationInvalid {
        val result = AuthenticatorMigration.parse(uri)
        assertTrue("expected Invalid, got $result", result is MigrationResult.Invalid)
        return (result as MigrationResult.Invalid).reason
    }

    private fun uriOf(data: ByteArray): String = MIGRATION_PREFIX + escape(Base64.getEncoder().encodeToString(data))

    private fun escape(text: String): String = text.replace("+", "%2B").replace("/", "%2F").replace("=", "%3D")

    private fun ascii(text: String): ByteArray = text.toByteArray(StandardCharsets.US_ASCII)

    private fun account(
        secret: ByteArray? = null,
        name: String? = null,
        issuer: String? = null,
        algorithm: Long = ALGORITHM_UNSPECIFIED,
        digits: Long = DIGITS_UNSPECIFIED,
        type: Long = TYPE_TOTP,
        counter: Long = 0,
        extra: (ProtoWriter) -> Unit = {},
    ): ByteArray {
        val writer = ProtoWriter()
        secret?.let { writer.bytes(FIELD_ACCOUNT_SECRET, it) }
        name?.let { writer.text(FIELD_ACCOUNT_NAME, it) }
        issuer?.let { writer.text(FIELD_ACCOUNT_ISSUER, it) }
        writer.number(FIELD_ACCOUNT_ALGORITHM, algorithm)
        writer.number(FIELD_ACCOUNT_DIGITS, digits)
        writer.number(FIELD_ACCOUNT_TYPE, type)
        writer.number(FIELD_ACCOUNT_COUNTER, counter)
        extra(writer)
        return writer.build()
    }

    private fun payload(
        vararg accounts: ByteArray,
        batchSize: Int? = null,
        batchIndex: Int? = null,
        batchId: Int? = null,
        version: Int = 1,
        extra: (ProtoWriter) -> Unit = {},
    ): ByteArray {
        val writer = ProtoWriter()
        accounts.forEach { writer.bytes(FIELD_PAYLOAD_ACCOUNT, it) }
        writer.number(FIELD_PAYLOAD_VERSION, version.toLong())
        batchSize?.let { writer.number(FIELD_PAYLOAD_BATCH_SIZE, it.toLong()) }
        batchIndex?.let { writer.number(FIELD_PAYLOAD_BATCH_INDEX, it.toLong()) }
        batchId?.let { writer.number(FIELD_PAYLOAD_BATCH_ID, it.toLong()) }
        extra(writer)
        return writer.build()
    }

    private fun rawPayload(vararg parts: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        parts.forEach { output.write(it) }
        return output.toByteArray()
    }

    private fun wireKey(wire: Int): ByteArray = byteArrayOf(((1 shl FIELD_SHIFT) or wire).toByte(), 0)

    private fun randomBytes(random: Random): ByteArray =
        ByteArray(random.nextInt(MAX_RANDOM_BYTES)) { random.nextInt(BYTE_VALUES).toByte() }

    private fun mutate(
        original: ByteArray,
        random: Random,
    ): ByteArray {
        val changed = original.copyOf()
        return when (random.nextInt(MUTATION_KINDS)) {
            CHANGE -> {
                if (changed.isNotEmpty()) changed[random.nextInt(changed.size)] = random.nextInt(BYTE_VALUES).toByte()
                changed
            }
            INSERT -> insert(changed, random)
            else -> delete(changed, random)
        }
    }

    private fun insert(
        original: ByteArray,
        random: Random,
    ): ByteArray {
        if (original.size >= MAX_RANDOM_BYTES) return original
        val position = random.nextInt(original.size + 1)
        val result = original.copyOf(original.size + 1)
        for (index in result.size - 1 downTo position + 1) {
            result[index] = result[index - 1]
        }
        result[position] = random.nextInt(BYTE_VALUES).toByte()
        return result
    }

    private fun delete(
        original: ByteArray,
        random: Random,
    ): ByteArray {
        if (original.isEmpty()) return original
        val position = random.nextInt(original.size)
        return original.copyOf(position) + original.copyOfRange(position + 1, original.size)
    }
}

/** A minimal Protocol Buffers writer: only the varint and length-delimited forms this format uses. */
private class ProtoWriter {
    private val output = ByteArrayOutputStream()

    fun tag(
        field: Int,
        wire: Int,
    ): ProtoWriter {
        varint(((field shl FIELD_SHIFT) or wire).toLong())
        return this
    }

    fun varint(value: Long): ProtoWriter {
        var remaining = value
        while (true) {
            val chunk = (remaining and VARINT_VALUE_MASK).toInt()
            remaining = remaining ushr VARINT_SHIFT
            if (remaining == 0L) {
                output.write(chunk)
                return this
            }
            output.write(chunk or VARINT_CONTINUATION_MASK)
        }
    }

    fun raw(value: ByteArray): ProtoWriter {
        output.write(value)
        return this
    }

    fun bytes(
        field: Int,
        value: ByteArray,
    ): ProtoWriter = tag(field, WIRE_LENGTH_DELIMITED).varint(value.size.toLong()).raw(value)

    fun text(
        field: Int,
        value: String,
    ): ProtoWriter = bytes(field, value.toByteArray(StandardCharsets.UTF_8))

    fun number(
        field: Int,
        value: Long,
    ): ProtoWriter = tag(field, WIRE_VARINT).varint(value)

    fun build(): ByteArray = output.toByteArray()
}

private const val MIGRATION_PREFIX = "otpauth-migration://offline?data="
private const val SEED = 20261102
private const val FUZZ_ITERATIONS = 20_000
private const val MAX_RANDOM_BYTES = 400
private const val BYTE_VALUES = 256
private const val MAX_ACCOUNTS = 100
private const val MAX_SECRET_BYTES = 128
private const val MAX_URI_CHARACTERS = 65_536
private const val MAX_DATA_BYTES = 49_152
private const val MAX_TEXT_CHARACTERS = 512
private const val TOTP_PERIOD = 30
private const val INSTANT_SECONDS = 1_234_567_890L
private val INSTANT: Instant = Instant.ofEpochSecond(INSTANT_SECONDS)

private const val SHA1_TEXT = "migration-test-sha1-secret"
private const val SHA256_TEXT = "migration-test-sha256-secret-0123456789"
private const val SHA512_TEXT = "migration-test-sha512-secret-0123456789012345678901234567890123456789"

private const val WIRE_VARINT = 0
private const val WIRE_FIXED_64 = 1
private const val WIRE_LENGTH_DELIMITED = 2
private const val WIRE_FIXED_32 = 5
private const val FIELD_SHIFT = 3
private const val VARINT_VALUE_MASK = 0x7FL
private const val VARINT_CONTINUATION_MASK = 0x80
private const val VARINT_SHIFT = 7
private const val FIXED_64_BYTES = 8

private const val FIELD_PAYLOAD_ACCOUNT = 1
private const val FIELD_PAYLOAD_VERSION = 2
private const val FIELD_PAYLOAD_BATCH_SIZE = 3
private const val FIELD_PAYLOAD_BATCH_INDEX = 4
private const val FIELD_PAYLOAD_BATCH_ID = 5

private const val FIELD_ACCOUNT_SECRET = 1
private const val FIELD_ACCOUNT_NAME = 2
private const val FIELD_ACCOUNT_ISSUER = 3
private const val FIELD_ACCOUNT_ALGORITHM = 4
private const val FIELD_ACCOUNT_DIGITS = 5
private const val FIELD_ACCOUNT_TYPE = 6
private const val FIELD_ACCOUNT_COUNTER = 7

private const val UNKNOWN_VARINT_FIELD = 15
private const val UNKNOWN_BYTES_FIELD = 16
private const val UNKNOWN_FIXED_32_FIELD = 17
private const val UNKNOWN_FIXED_64_FIELD = 18

private const val TYPE_TOTP = 2L
private const val ALGORITHM_UNSPECIFIED = 0L
private const val DIGITS_UNSPECIFIED = 0L

private const val MUTATION_KINDS = 3
private const val CHANGE = 0
private const val INSERT = 1
private const val LENGTH_DELIMITED_KEY: Byte = 0x0A
