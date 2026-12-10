@file:Suppress("LongParameterList")

package io.github.catlinux.keynexa.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID
import kotlin.random.Random

/**
 * The binary copy of the codes for the codes screen: round trips, the limits applied both ways, every truncation, and a
 * deterministic fuzz pass that may only answer null or a snapshot.
 */
class CodesSnapshotTest {
    @Test
    fun aSnapshotComesBackAsItWasWritten() {
        val items =
            listOf(
                codeItem(
                    id(1),
                    "GitHub",
                    "ana@example.org",
                    "ana",
                    SHA1_SECRET,
                    TotpAlgorithm.SHA1,
                    digits = 6,
                    period = 30,
                    issuer = "GitHub",
                ),
                codeItem(
                    id(2),
                    "Banco Peña",
                    "José Núñez",
                    "josé",
                    SHA256_SECRET,
                    TotpAlgorithm.SHA256,
                    digits = 8,
                    period = 60,
                    issuer = null,
                ),
                codeItem(
                    id(3),
                    "Correo — 日本",
                    "",
                    null,
                    SHA512_SECRET,
                    TotpAlgorithm.SHA512,
                    digits = 8,
                    period = 45,
                    issuer = "Correo — 日本",
                ),
            )
        val snapshot = CodesSnapshot(WRITTEN_AT, items)

        val decoded = requireNotNull(CodesSnapshot.decode(snapshot.encode()))

        assertEquals(WRITTEN_AT, decoded.writtenAt)
        assertEquals(items, decoded.items)
        assertEquals("ana", decoded.items.first().account)
        assertEquals(TotpAlgorithm.SHA256, decoded.items[1].config.algorithm)
        assertEquals(60, decoded.items[1].config.period)
        assertEquals(items[2].config.codeAt(INSTANT), decoded.items[2].config.codeAt(INSTANT))
    }

    @Test
    fun anEmptySnapshotComesBackEmpty() {
        val decoded = requireNotNull(CodesSnapshot.decode(CodesSnapshot(WRITTEN_AT, emptyList()).encode()))

        assertEquals(WRITTEN_AT, decoded.writtenAt)
        assertTrue(decoded.items.isEmpty())
        assertEquals(HEADER_BYTES, CodesSnapshot(WRITTEN_AT, emptyList()).encode().size)
    }

    @Test
    fun theCopyHasOnlyTheCodesOutsideTheRecycleBinInOrderByTitle() {
        val binned = entryWithCode(id(50), "binned")
        val deepBinned = entryWithCode(id(51), "deep binned")
        val bin =
            testGroup(
                id(90),
                "Recycle Bin",
                groups = listOf(testGroup(id(91), "Inner", entries = listOf(deepBinned))),
                entries = listOf(binned),
            )
        val alpha = entryWithCode(id(12), "alpha", account = "first")
        val upperAlpha = entryWithCode(id(13), "Alpha", account = "second")
        val mail = entryWithCode(id(14), "mail", issuer = "Mail", account = "ana")
        val nested = entryWithCode(id(15), "Ñandú", issuer = "Accents", account = "ñ")
        val noCode = testEntry(id(16), "Beta")
        val brokenCode =
            testEntry(
                id(17),
                "Broken",
                fields = mapOf(OTP_FIELD to FieldValue("not an otpauth URI", protected = true)),
            )
        val vault =
            testVault(
                testGroup(
                    ROOT_ID,
                    VAULT_NAME,
                    groups =
                        listOf(
                            bin,
                            testGroup(id(92), "Internet", entries = listOf(mail, nested)),
                        ),
                    entries = listOf(noCode, alpha, upperAlpha, brokenCode),
                ),
                VaultMeta(name = VAULT_NAME, recycleBinGroup = bin.id),
            )

        val snapshot = vault.codesSnapshot(WRITTEN_AT)

        assertEquals(WRITTEN_AT, snapshot.writtenAt)
        assertEquals(listOf(alpha.id, upperAlpha.id, mail.id, nested.id), snapshot.items.map { it.entryId })
        assertEquals(listOf("alpha", "Alpha", "mail", "Ñandú"), snapshot.items.map { it.title })
        assertEquals(listOf("first", "second", "ana", "ñ"), snapshot.items.map { it.account })
        assertEquals(listOf("Example", "Example", "Mail", "Accents"), snapshot.items.map { it.config.issuer })
        assertEquals("user-alpha", snapshot.items.first().userName)
        assertTrue(binned.id !in snapshot.items.map { it.entryId })
        assertTrue(deepBinned.id !in snapshot.items.map { it.entryId })
        assertTrue(noCode.id !in snapshot.items.map { it.entryId })
    }

    @Test
    fun everyTruncationIsRejected() {
        val encoded = twoItemSnapshot().encode()

        for (length in 0 until encoded.size) {
            assertNull("a copy truncated to $length bytes was read", CodesSnapshot.decode(encoded.copyOf(length)))
        }
        assertNotNull(CodesSnapshot.decode(encoded))
    }

    @Test
    fun aByteLeftOverIsRejected() {
        val encoded = twoItemSnapshot().encode()

        assertNull(CodesSnapshot.decode(encoded + byteArrayOf(0)))
        assertNull(CodesSnapshot.decode(encoded + ByteArray(HEADER_BYTES)))
    }

    @Test
    fun anotherVersionIsRejected() {
        val encoded = twoItemSnapshot().encode()

        assertNull(CodesSnapshot.decode(byteArrayOf(0) + encoded.copyOfRange(1, encoded.size)))
        assertNull(CodesSnapshot.decode(byteArrayOf(2) + encoded.copyOfRange(1, encoded.size)))
        assertNotNull(CodesSnapshot.decode(byteArrayOf(1) + encoded.copyOfRange(1, encoded.size)))
    }

    @Test
    fun lengthsThatDoNotFitAreRejected() {
        assertEquals(HEADER_BYTES, emptySnapshotBytes().size)
        assertNull(CodesSnapshot.decode(snapshotBytes(count = -1)))
        assertNull(CodesSnapshot.decode(snapshotBytes(count = MAX_ITEMS + 1)))

        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(titleLength = Int.MAX_VALUE) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(titleLength = MAX_TEXT_BYTES + 1) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(titleLength = -2) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(titleLength = -1) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(secret = ByteArray(0)) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(secret = ByteArray(MAX_SECRET_BYTES + 1)) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(secretLength = Int.MAX_VALUE) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(secretLength = -2) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(digits = 5) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(digits = 9) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(period = 0) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(period = -30) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(algorithm = 3) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(algorithm = 0xFF) }))
    }

    @Test
    fun textsThatAreNotValidUtf8OrTooLongAreRejected() {
        assertNull(CodesSnapshot.decode(itemWithTitleBytes(byteArrayOf(0xC3.toByte()))))
        assertNull(CodesSnapshot.decode(itemWithTitleBytes(byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte()))))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(title = "a".repeat(MAX_TEXT_CHARACTERS + 1)) }))
        assertNull(CodesSnapshot.decode(snapshotBytes { fullItem(account = "b".repeat(MAX_TEXT_CHARACTERS + 1)) }))
        assertNull(CodesSnapshot.decode(itemWithTitleBytes(ByteArray(MAX_TEXT_BYTES + 1))))
        assertNotNull(CodesSnapshot.decode(snapshotBytes { fullItem(title = "a".repeat(MAX_TEXT_CHARACTERS)) }))
        assertNotNull(CodesSnapshot.decode(snapshotBytes { fullItem(title = "ñ".repeat(MAX_TEXT_CHARACTERS)) }))
    }

    @Test
    fun moreThanOneThousandItemsAreCapped() {
        val items = (1..(MAX_ITEMS + 1)).map { number -> codeItem(id(number.toLong()), "Entry $number") }

        val encoded = CodesSnapshot(WRITTEN_AT, items).encode()
        val decoded = requireNotNull(CodesSnapshot.decode(encoded))

        assertEquals(MAX_ITEMS, decoded.items.size)
        assertEquals("Entry 1", decoded.items.first().title)
        assertEquals("Entry $MAX_ITEMS", decoded.items.last().title)
        assertNull(CodesSnapshot.decode(snapshotBytes(count = MAX_ITEMS + 1)))
    }

    @Test
    fun itemsThatBreakALimitAreLeftOutInsteadOfTruncated() {
        val valid = codeItem(id(1), "Valid")
        val emptySecret = codeItem(id(2), "Empty", secret = ByteArray(0))
        val longSecret = codeItem(id(3), "Long", secret = ByteArray(MAX_SECRET_BYTES + 1))
        val tooFewDigits = codeItem(id(4), "Digits", digits = 5)
        val zeroPeriod = codeItem(id(5), "Period", period = 0)
        val tooLongTitle = codeItem(id(6), "t".repeat(MAX_TEXT_CHARACTERS + 1))
        val unpairedSurrogate = codeItem(id(7), "Half \uD800")
        val snapshot =
            CodesSnapshot(
                WRITTEN_AT,
                listOf(emptySecret, longSecret, tooFewDigits, zeroPeriod, tooLongTitle, unpairedSurrogate, valid),
            )

        val decoded = requireNotNull(CodesSnapshot.decode(snapshot.encode()))

        assertEquals(listOf(valid), decoded.items)
    }

    @Test
    fun wipeZeroesEverySecret() {
        val first = SHA1_SECRET.copyOf()
        val second = SHA512_SECRET.copyOf()
        val one = codeItem(id(1), "One", secret = first)
        val two = codeItem(id(2), "Two", secret = second)

        CodesSnapshot(WRITTEN_AT, listOf(one, two)).wipe()

        assertArrayEquals(ByteArray(first.size), first)
        assertArrayEquals(ByteArray(second.size), second)
    }

    @Test
    fun nothingSecretIsPrinted() {
        val secret = SHA1_SECRET
        val item = codeItem(id(1), "My mailbox", "ana@example.org", "ana", secret)
        val snapshot = CodesSnapshot(WRITTEN_AT, listOf(item))

        for (text in listOf(item.toString(), snapshot.toString(), item.config.toString())) {
            assertFalse(text.contains(base32Encode(secret)))
            assertFalse(text.contains(hexOf(secret)))
            assertFalse(text.contains("mailbox"))
            assertFalse(text.contains("example.org"))
            assertFalse(text.contains("account=ana"))
        }
        assertTrue(item.toString().contains("secret=redacted"))
        assertTrue(snapshot.toString().contains("items=1"))
    }

    /** A fixed seed, as in `AuthenticatorMigrationTest`: if it ever fails, the same input comes back on every run. */
    @Test
    fun randomInputsNeverThrow() {
        val random = Random(SEED)
        val valid = twoItemSnapshot().encode()

        repeat(FUZZ_ITERATIONS) { index ->
            val data = if (index % 2 == 0) randomBytes(random) else mutate(valid, random)

            val decoded = CodesSnapshot.decode(data)

            if (decoded != null) {
                assertTrue(decoded.items.size <= MAX_ITEMS)
            }
        }
    }

    private fun twoItemSnapshot(): CodesSnapshot =
        CodesSnapshot(
            WRITTEN_AT,
            listOf(
                codeItem(id(1), "GitHub", "ana@example.org", "ana", SHA1_SECRET),
                codeItem(
                    id(2),
                    "Banco",
                    "bob",
                    null,
                    SHA256_SECRET,
                    TotpAlgorithm.SHA256,
                    digits = 8,
                    period = 60,
                    issuer = null,
                ),
            ),
        )

    private fun snapshotBytes(item: Writer.() -> Unit): ByteArray =
        Writer()
            .byte(VERSION)
            .long(WRITTEN_AT.toEpochMilli())
            .int(1)
            .apply(item)
            .build()

    private fun snapshotBytes(count: Int): ByteArray =
        Writer()
            .byte(VERSION)
            .long(WRITTEN_AT.toEpochMilli())
            .int(count)
            .build()

    private fun emptySnapshotBytes(): ByteArray = snapshotBytes(count = 0)

    /** A whole item whose title is [title], so a test can give the reader bytes that are not valid UTF-8. */
    private fun itemWithTitleBytes(title: ByteArray): ByteArray =
        Writer()
            .byte(VERSION)
            .long(WRITTEN_AT.toEpochMilli())
            .int(1)
            .long(0L)
            .long(1L)
            .rawText(title)
            .text("ana")
            .text("ana")
            .text("GitHub")
            .byte(0)
            .byte(6)
            .int(30)
            .int(SHA1_SECRET.size)
            .raw(SHA1_SECRET)
            .build()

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

private fun codeItem(
    entryId: UUID = id(1),
    title: String = "GitHub",
    userName: String = "ana@example.org",
    account: String? = "ana",
    secret: ByteArray = SHA1_SECRET,
    algorithm: TotpAlgorithm = TotpAlgorithm.SHA1,
    digits: Int = 6,
    period: Int = 30,
    issuer: String? = "GitHub",
): CodeItem = CodeItem(entryId, title, userName, account, TotpConfig(secret, algorithm, digits, period, issuer))

private fun entryWithCode(
    entryId: UUID,
    title: String,
    account: String? = "ana",
    issuer: String? = "Example",
): Entry =
    testEntry(
        entryId,
        title,
        fields =
            mapOf(
                Entry.USER_NAME to FieldValue("user-$title"),
                OTP_FIELD to
                    FieldValue(TotpConfig(SHA1_SECRET, issuer = issuer).toOtpAuthUri(account), protected = true),
            ),
    )

private fun hexOf(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

/**
 * Writes a copy field by field, so a test can break exactly one length, version or value. [fullItem] writes an item
 * the reader accepts, and each parameter can override one of its fields or lengths to make it invalid.
 */
private class Writer {
    private val out = ByteArrayOutputStream()

    fun byte(value: Int): Writer = apply { out.write(value) }

    fun int(value: Int): Writer =
        apply {
            byte(value ushr SHIFT_24)
            byte(value ushr SHIFT_16)
            byte(value ushr SHIFT_8)
            byte(value)
        }

    fun long(value: Long): Writer =
        apply {
            byte((value ushr SHIFT_56).toInt())
            byte((value ushr SHIFT_48).toInt())
            byte((value ushr SHIFT_40).toInt())
            byte((value ushr SHIFT_32).toInt())
            byte((value ushr SHIFT_24).toInt())
            byte((value ushr SHIFT_16).toInt())
            byte((value ushr SHIFT_8).toInt())
            byte(value.toInt())
        }

    fun text(value: String?): Writer =
        apply {
            if (value == null) {
                int(NULL_LENGTH)
            } else {
                val encoded = value.toByteArray(StandardCharsets.UTF_8)
                int(encoded.size)
                raw(encoded)
            }
        }

    fun raw(value: ByteArray): Writer = apply { out.write(value) }

    /** A text whose length says [bytes] but that a test may fill with invalid content under another length. */
    fun rawText(bytes: ByteArray): Writer =
        apply {
            int(bytes.size)
            raw(bytes)
        }

    fun fullItem(
        entryId: UUID = id(1),
        title: String = "GitHub",
        userName: String = "ana",
        account: String? = "ana",
        issuer: String? = "GitHub",
        algorithm: Int = 0,
        digits: Int = 6,
        period: Int = 30,
        secret: ByteArray = SHA1_SECRET,
        titleLength: Int = title.toByteArray(StandardCharsets.UTF_8).size,
        secretLength: Int = secret.size,
    ): Writer =
        apply {
            long(entryId.mostSignificantBits)
            long(entryId.leastSignificantBits)
            int(titleLength)
            raw(title.toByteArray(StandardCharsets.UTF_8))
            text(userName)
            text(account)
            text(issuer)
            byte(algorithm)
            byte(digits)
            int(period)
            int(secretLength)
            raw(secret)
        }

    fun build(): ByteArray = out.toByteArray()
}

private const val VERSION = 1
private const val NULL_LENGTH = -1
private const val MAX_ITEMS = 1000
private const val MAX_SECRET_BYTES = 128
private const val MAX_TEXT_CHARACTERS = 512
private const val MAX_TEXT_BYTES = 2048
private const val HEADER_BYTES = 13
private const val SHIFT_56 = 56
private const val SHIFT_48 = 48
private const val SHIFT_40 = 40
private const val SHIFT_32 = 32
private const val SHIFT_24 = 24
private const val SHIFT_16 = 16
private const val SHIFT_8 = 8
private const val SEED = 20261210
private const val FUZZ_ITERATIONS = 20_000
private const val MAX_RANDOM_BYTES = 400
private const val BYTE_VALUES = 256
private const val MUTATION_KINDS = 3
private const val CHANGE = 0
private const val INSERT = 1

private const val INSTANT_SECONDS = 1_766_000_000L
private val INSTANT: Instant = Instant.ofEpochSecond(INSTANT_SECONDS)
private val WRITTEN_AT: Instant = Instant.ofEpochMilli(INSTANT_SECONDS * 1000 + 123)

private val SHA1_SECRET: ByteArray = "codes-test-sha1-secret".toByteArray(StandardCharsets.US_ASCII)
private val SHA256_SECRET: ByteArray = "codes-test-sha256-secret-0123456789".toByteArray(StandardCharsets.US_ASCII)
private val SHA512_SECRET: ByteArray =
    "codes-test-sha512-secret-0123456789012345678901234567890123456789".toByteArray(StandardCharsets.US_ASCII)
