package io.github.catlinux.keynexa.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.UUID

/**
 * The order the user gives to the codes: where it is kept in the vault's metadata, what a damaged value reads as, and
 * how the copy of the codes follows it.
 */
class CodesOrderTest {
    @Test
    fun withoutAnOrderTheCodesStaySortedByTitle() {
        val vault = vaultWithCodes()

        assertTrue(vault.codesOrder().isEmpty())
        assertEquals(listOf(ALPHA, BETA, DELTA, GAMMA), vault.codeIds())
    }

    @Test
    fun aCompleteOrderIsRespected() {
        val vault = vaultWithCodes(orderValue(GAMMA, BETA, DELTA, ALPHA))

        assertEquals(listOf(GAMMA, BETA, DELTA, ALPHA), vault.codesOrder())
        assertEquals(listOf(GAMMA, BETA, DELTA, ALPHA), vault.codeIds())
    }

    @Test
    fun aPartialOrderPutsTheOtherCodesBehindByTitle() {
        val vault = vaultWithCodes(orderValue(GAMMA, ALPHA))

        assertEquals(listOf(GAMMA, ALPHA, BETA, DELTA), vault.codeIds())
    }

    @Test
    fun unknownRepeatedAndMalformedIdsAreIgnored() {
        val value = listOf(GAMMA, "junk", GAMMA.toString(), UNKNOWN.toString(), "1-2-3-4-5", "", BETA).joinToString(",")
        val vault = vaultWithCodes(value)

        assertEquals(listOf(GAMMA, UNKNOWN, BETA), vault.codesOrder())
        assertEquals(listOf(GAMMA, BETA, ALPHA, DELTA), vault.codeIds())
    }

    @Test
    fun idsInTheOrderThatNoLongerNameACodeAreIgnored() {
        val binned = id(91)
        val withoutCode = id(16)
        val vault = vaultWithCodes(orderValue(binned, withoutCode, DELTA, BETA))

        assertEquals(listOf(DELTA, BETA, ALPHA, GAMMA), vault.codeIds())
    }

    @Test
    fun reorderCodesChangesOnlyTheOrderInTheMetadata() {
        val other = CustomDataValue("kept", FIXTURE_TIME)
        val vault = vaultWithCodes(other = other)
        val editor = VaultEditor(TestClock(ORDERED_AT_WITH_MILLIS), TestIds())

        val edited = editor.reorderCodes(vault, listOf(GAMMA, GAMMA, ALPHA))

        val stored = requireNotNull(edited.meta.customData[CODES_ORDER_KEY])
        assertEquals("$GAMMA,$ALPHA", stored.value)
        assertEquals(ORDERED_AT, stored.lastModified)
        assertEquals(other, edited.meta.customData["Other"])
        assertEquals(vault.root, edited.root)
        assertEquals(vault.meta.copy(customData = edited.meta.customData), edited.meta)
    }

    @Test
    fun anEmptyOrderRemovesTheKeyAndKeepsTheRestOfTheCustomData() {
        val other = CustomDataValue("kept", FIXTURE_TIME)
        val vault = vaultWithCodes(orderValue(GAMMA), other)

        val edited = VaultEditor(TestClock(), TestIds()).reorderCodes(vault, emptyList())

        assertNull(edited.meta.customData[CODES_ORDER_KEY])
        assertEquals(other, edited.meta.customData["Other"])
        assertEquals(vault.root, edited.root)
    }

    @Test
    fun theStoredOrderReachesTheCopyOfTheCodes() {
        val vault = vaultWithCodes()

        val edited = VaultEditor(TestClock(), TestIds()).reorderCodes(vault, listOf(DELTA, ALPHA))

        assertEquals(listOf(DELTA, ALPHA, BETA, GAMMA), edited.codeIds())
    }

    private fun Vault.codeIds(): List<UUID> = codesSnapshot(WRITTEN_AT).items.map { it.entryId }

    private fun orderValue(vararg ids: UUID): String = ids.joinToString(",")
}

/**
 * The tree of every test: alpha, Beta and gamma in the root, delta nested, a code in the recycle bin and one entry
 * without a code.
 */
private fun vaultWithCodes(
    order: String? = null,
    other: CustomDataValue? = null,
): Vault {
    val bin = testGroup(RECYCLE_BIN_ID, RECYCLE_BIN_GROUP_NAME, entries = listOf(entryWithCode(id(91), "binned")))
    val root =
        testGroup(
            ROOT_ID,
            VAULT_NAME,
            groups =
                listOf(
                    bin,
                    testGroup(INTERNET_ID, "Internet", entries = listOf(entryWithCode(DELTA, "delta"))),
                ),
            entries =
                listOf(
                    entryWithCode(ALPHA, "alpha"),
                    entryWithCode(BETA, "Beta"),
                    entryWithCode(GAMMA, "gamma"),
                    testEntry(id(16), "no code"),
                ),
        )
    val customData =
        buildMap {
            if (order != null) put(CODES_ORDER_KEY, CustomDataValue(order, FIXTURE_TIME))
            if (other != null) put("Other", other)
        }
    return testVault(root, VaultMeta(name = VAULT_NAME, recycleBinGroup = bin.id, customData = customData))
}

private fun entryWithCode(
    entryId: UUID,
    title: String,
): Entry {
    val uri = TotpConfig(CODE_SECRET, issuer = "Example").toOtpAuthUri("ana")
    return testEntry(entryId, title, fields = mapOf(OTP_FIELD to FieldValue(uri, protected = true)))
}

private val ALPHA: UUID = id(12)
private val BETA: UUID = id(13)
private val GAMMA: UUID = id(14)
private val DELTA: UUID = id(15)
private val UNKNOWN: UUID = id(99)
private val CODE_SECRET: ByteArray = "codes-order-test-secret".toByteArray(Charsets.US_ASCII)
private val WRITTEN_AT: Instant = Instant.parse("2026-03-01T12:00:00Z")
private val ORDERED_AT_WITH_MILLIS: Instant = Instant.parse("2026-03-01T12:00:00.789Z")
private val ORDERED_AT: Instant = Instant.parse("2026-03-01T12:00:00Z")
