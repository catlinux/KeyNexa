package io.github.catlinux.keynexa.vault

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

/** The day an entry expires, in [zone], or null when it does not expire. */
fun expiryDate(
    times: Times,
    zone: ZoneId = ZoneId.systemDefault(),
): LocalDate? = if (times.expires) times.expiry?.atZone(zone)?.toLocalDate() else null

/** [times] expiring at the end of [date] in [zone], or not expiring at all when [date] is null. */
fun withExpiryDate(
    times: Times,
    date: LocalDate?,
    zone: ZoneId = ZoneId.systemDefault(),
): Times {
    if (date == null) return times.copy(expires = false)
    val lastMoment = date.atTime(LocalTime.MAX).atZone(zone).toInstant()
    val end: Instant = lastMoment.truncatedTo(ChronoUnit.SECONDS)
    return times.copy(expires = true, expiry = end)
}

/** Reads a day written `YYYY-MM-DD`; null when [text] is not one. */
fun parseExpiryDate(text: String): LocalDate? =
    try {
        LocalDate.parse(text.trim())
    } catch (failure: DateTimeParseException) {
        null
    }

/** True when the entry has an expiry that is already behind [now]. */
fun isExpired(
    times: Times,
    now: Instant,
): Boolean = times.expires && times.expiry?.isBefore(now) == true
