package app.ojapp

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Test

class StatusPillsClockTest {
    private val utc = TimeZone.getTimeZone("UTC")
    @Test fun midnight() = assertEquals("00:00", StatusPills.clockText(0L, utc))
    @Test fun bangkok() = assertEquals("07:00", StatusPills.clockText(0L, TimeZone.getTimeZone("Asia/Bangkok")))
    @Test fun noSeconds() = assertEquals("13:05", StatusPills.clockText(13 * 3600_000L + 5 * 60_000L + 59_000L, utc))
}
