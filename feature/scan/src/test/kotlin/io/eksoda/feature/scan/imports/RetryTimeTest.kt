package io.eksoda.feature.scan.imports

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The day a waiting import's row names: "at 09:12" alone could mean tomorrow. */
class RetryTimeTest {
    private val zone = ZoneId.of("Europe/Athens")
    private val now = LocalDateTime.of(2026, 12, 4, 21, 30).atZone(zone).toInstant()

    private fun at(text: String) = LocalDateTime.parse(text).atZone(zone).toInstant()

    @Test
    fun `a time already passed, or now, is soon`() {
        assertThat(retryTime(now, now, zone)).isEqualTo(RetryTime.Soon)
        assertThat(retryTime(at("2026-12-04T21:00"), now, zone)).isEqualTo(RetryTime.Soon)
        assertThat(retryTime(at("2026-12-01T08:00"), now, zone)).isEqualTo(RetryTime.Soon)
    }

    @Test
    fun `later today is the time alone`() {
        assertThat(retryTime(at("2026-12-04T23:59"), now, zone))
            .isEqualTo(RetryTime.Today(LocalTime.of(23, 59)))
    }

    @Test
    fun `after midnight in the phone's zone is tomorrow`() {
        assertThat(retryTime(at("2026-12-05T00:00"), now, zone))
            .isEqualTo(RetryTime.Tomorrow(LocalTime.MIDNIGHT))
        // The schedule's longest wait, a day.
        assertThat(retryTime(at("2026-12-05T21:30"), now, zone))
            .isEqualTo(RetryTime.Tomorrow(LocalTime.of(21, 30)))
    }

    @Test
    fun `further away names the date`() {
        assertThat(retryTime(at("2026-12-06T07:05"), now, zone))
            .isEqualTo(RetryTime.OnDay(LocalDate.of(2026, 12, 6), LocalTime.of(7, 5)))
    }

    @Test
    fun `the label is read again at the start of each minute`() {
        val minute = Instant.parse("2026-12-04T19:30:00Z")
        assertThat(millisToNextMinute(minute)).isEqualTo(60_000L)
        assertThat(millisToNextMinute(minute.plusMillis(1))).isEqualTo(59_999L)
        assertThat(millisToNextMinute(minute.plusSeconds(59).plusMillis(999))).isEqualTo(1L)
    }

    @Test
    fun `the day is the phone's, not UTC's`() {
        // 23:30 UTC on the 4th is 01:30 on the 5th in Athens.
        val utcLateEvening = LocalDateTime.of(2026, 12, 4, 23, 30).atZone(ZoneId.of("UTC"))
        assertThat(retryTime(utcLateEvening.toInstant(), now, zone))
            .isEqualTo(RetryTime.Tomorrow(LocalTime.of(1, 30)))
    }
}
