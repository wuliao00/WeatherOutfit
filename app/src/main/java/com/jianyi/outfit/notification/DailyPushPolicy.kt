package com.jianyi.outfit.notification

import com.jianyi.outfit.data.repository.ApiException
import com.jianyi.outfit.data.repository.RateLimitedException
import java.io.IOException
import java.util.Calendar

/** 每日推送中与 Android framework 无关的调度及失败决策。 */
internal object DailyPushPolicy {

    const val MAX_ATTEMPTS = 3

    internal enum class FailureKind {
        TEMPORARY_NETWORK,
        RATE_LIMITED,
        API,
        OTHER
    }

    /**
     * 距下一个本地 pushHour 点整的毫秒数。Calendar 会按时区规则处理夏令时，
     * 不用固定 24 小时作为相邻两次推送的间隔。
     */
    fun initialDelayMillis(pushHour: Int, now: Calendar = Calendar.getInstance()): Long {
        val next = (now.clone() as Calendar).apply {
            set(Calendar.HOUR_OF_DAY, pushHour.coerceIn(0, 23))
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now.timeInMillis) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return next.timeInMillis - now.timeInMillis
    }

    fun failureKind(error: Throwable): FailureKind = when (error) {
        is RateLimitedException -> FailureKind.RATE_LIMITED
        is ApiException -> FailureKind.API
        is IOException -> FailureKind.TEMPORARY_NETWORK
        else -> FailureKind.OTHER
    }

    /** 仅临时网络错误有限重试；接口拒绝及通知等本地异常不重试。 */
    fun shouldRetry(error: Throwable, runAttemptCount: Int): Boolean =
        runAttemptCount >= 0 &&
            runAttemptCount < MAX_ATTEMPTS - 1 &&
            failureKind(error) == FailureKind.TEMPORARY_NETWORK
}
