package io.eksoda.feature.scan.imports

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * When an import waiting after an error tries again, as its row says it. The schedule waits up to
 * a day, so the day is named whenever it is not today: "at 14:20" alone could mean tomorrow.
 */
internal sealed interface RetryTime {
    /** Due already: it runs as soon as it can (a connection, the scheduler, a "Try now"). */
    data object Soon : RetryTime

    data class Today(val time: LocalTime) : RetryTime

    data class Tomorrow(val time: LocalTime) : RetryTime

    /** Further away than tomorrow (the phone's clock or zone changed): the date is shown. */
    data class OnDay(val date: LocalDate, val time: LocalTime) : RetryTime
}

private const val MILLIS_PER_MINUTE = 60_000L

/** How long from [now] to the start of the next minute (a whole minute when [now] starts one). */
internal fun millisToNextMinute(now: Instant): Long =
    MILLIS_PER_MINUTE - Math.floorMod(now.toEpochMilli(), MILLIS_PER_MINUTE)

/** When a job due [at] tries again, seen [now] in [zone]. */
internal fun retryTime(at: Instant, now: Instant, zone: ZoneId): RetryTime {
    if (!at.isAfter(now)) return RetryTime.Soon
    val local = at.atZone(zone)
    val today = now.atZone(zone).toLocalDate()
    val time = local.toLocalTime()
    return when (local.toLocalDate()) {
        today -> RetryTime.Today(time)
        today.plusDays(1) -> RetryTime.Tomorrow(time)
        else -> RetryTime.OnDay(local.toLocalDate(), time)
    }
}
