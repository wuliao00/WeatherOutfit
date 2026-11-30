package com.jianyi.outfit.notification

import com.jianyi.outfit.data.repository.ApiException
import com.jianyi.outfit.data.repository.RateLimitedException
import java.io.IOException
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyPushPolicyTest {

    @Test
    fun `next delay uses the selected local hour`() {
        val now = Calendar.getInstance(TimeZone.getTimeZone("Asia/Shanghai")).apply {
            set(2026, Calendar.NOVEMBER, 30, 7, 15, 0)
            set(Calendar.MILLISECOND, 0)
        }
        assertEquals(TimeUnit.MINUTES.toMillis(45), DailyPushPolicy.initialDelayMillis(8, now))
        assertEquals(TimeUnit.MINUTES.toMillis(45), DailyPushPolicy.initialDelayMillis(8, now.clone() as Calendar))
    }

    @Test
    fun `DST spring forward and fall back keep local hour instead of fixed 24h`() {
        val zone = TimeZone.getTimeZone("America/New_York")
        val spring = Calendar.getInstance(zone).apply {
            set(2026, Calendar.MARCH, 7, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val autumn = Calendar.getInstance(zone).apply {
            set(2026, Calendar.OCTOBER, 31, 9, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        // 次日仍按本地 8 点：跳春日相距 22 小时，回秋日相距 24 小时。
        assertEquals(TimeUnit.HOURS.toMillis(22), DailyPushPolicy.initialDelayMillis(8, spring))
        assertEquals(TimeUnit.HOURS.toMillis(24), DailyPushPolicy.initialDelayMillis(8, autumn))
    }

    @Test
    fun `temporary failures retry at most three attempts including the first`() {
        assertTrue(DailyPushPolicy.shouldRetry(IOException("offline"), 0))
        assertTrue(DailyPushPolicy.shouldRetry(IOException("offline"), 1))
        assertFalse(DailyPushPolicy.shouldRetry(IOException("offline"), 2))
        assertFalse(DailyPushPolicy.shouldRetry(ApiException("invalid key"), 0))
        assertFalse(DailyPushPolicy.shouldRetry(RateLimitedException("busy", 30), 0))
        assertFalse(DailyPushPolicy.shouldRetry(IllegalStateException("local error"), 0))
    }
}
