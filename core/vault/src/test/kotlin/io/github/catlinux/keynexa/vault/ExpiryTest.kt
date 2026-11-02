package io.github.catlinux.keynexa.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ExpiryTest {
    private val zone = ZoneId.of("Europe/Madrid")
    private val day = LocalDate.of(2027, 3, 15)

    @Test
    fun theExpiryDayRoundTripsAndEndsThatDay() {
        val times = withExpiryDate(Times(), day, zone)

        assertEquals(day, expiryDate(times, zone))
        assertTrue(isExpired(times, Instant.parse("2027-03-15T23:30:00Z")))
        assertFalse(isExpired(times, Instant.parse("2027-03-15T20:00:00Z")))
    }

    @Test
    fun noDateMeansItDoesNotExpire() {
        val times = withExpiryDate(withExpiryDate(Times(), day, zone), null, zone)

        assertNull(expiryDate(times, zone))
        assertFalse(isExpired(times, Instant.parse("2099-01-01T00:00:00Z")))
    }

    @Test
    fun parsesOnlyIsoDays() {
        assertEquals(day, parseExpiryDate(" 2027-03-15 "))
        assertNull(parseExpiryDate("15/03/2027"))
        assertNull(parseExpiryDate("2027-02-30"))
    }

    @Test
    fun anEditCanSetTheExpiryAndItIsRecordedInTheHistory() {
        val entry = testEntry(TestIds()(), "Entry")
        val vault = testVault(testGroup(ROOT_ID, VAULT_NAME, entries = listOf(entry)), VaultMeta(name = VAULT_NAME))

        val edited = VaultEditor().editEntry(vault, entry.id) { it.copy(times = withExpiryDate(it.times, day, zone)) }

        val after = requireNotNull(edited.root.findEntry(entry.id))
        assertEquals(day, expiryDate(after.times, zone))
        assertEquals(1, after.history.size)
    }
}
