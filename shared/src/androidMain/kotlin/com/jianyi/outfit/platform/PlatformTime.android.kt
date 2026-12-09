package com.jianyi.outfit.platform

import java.util.Calendar
import java.util.TimeZone

actual fun currentTimeMillis(): Long = System.currentTimeMillis()

actual fun currentEpochSeconds(): Long = System.currentTimeMillis() / 1000L

/**
 * 必须每次现取：用户跨时区飞行或系统改时区后，缓存的偏移就是错的。
 * 夏令时地区在切换点前后取值不同，所以不能记在常量里。
 */
actual fun utcOffsetSeconds(): Int =
    TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000

/** Calendar.MONTH 是 0 基，这里 +1 统一成 1~12 */
actual fun currentMonth(): Int = Calendar.getInstance().get(Calendar.MONTH) + 1

actual fun currentHourOfDay(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)

actual fun currentDayOfYear(): Int = Calendar.getInstance().get(Calendar.DAY_OF_YEAR)
