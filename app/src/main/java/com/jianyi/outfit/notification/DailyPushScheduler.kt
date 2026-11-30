package com.jianyi.outfit.notification

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * 每日推送调度器：每次只保存一个 OneTimeWorkRequest，由 Worker 续排下一次。
 * WorkManager 负责持久化与开机恢复；本地整点由 Calendar 按当时时区重新计算。
 */
object DailyPushScheduler {

    private const val WORK_NAME = "daily_outfit_push"
    private const val INTERNAL_PREFS = "internal_state"
    private const val ONE_TIME_CHAIN_MIGRATED = "one_time_chain_migrated"

    /** 一次性取消旧 24 小时周期任务，并按现有设置建立新链；失败则下次启动重试。 */
    fun migrateLegacyScheduleIfNeeded(context: Context, enabled: Boolean, pushHour: Int) {
        val state = context.getSharedPreferences(INTERNAL_PREFS, Context.MODE_PRIVATE)
        if (state.getBoolean(ONE_TIME_CHAIN_MIGRATED, false)) return
        if (enabled) schedule(context, pushHour) else cancel(context)
        // commit 在 IO 协程中执行；落盘失败不能错误跳过下一次迁移。
        state.edit().putBoolean(ONE_TIME_CHAIN_MIGRATED, true).commit()
    }

    /** 用户开启推送或修改时刻：取消旧链并从新的本地整点重新开始。 */
    fun schedule(context: Context, pushHour: Int) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request(pushHour)
        )
    }

    /**
     * 当前 Worker 完成后续排。
     *
     * 必须使用 APPEND_OR_REPLACE 而不是 REPLACE：续排时当前 Worker 仍在 RUNNING，
     * REPLACE 会取消并删除包含自己的整条链。APPEND_OR_REPLACE 会等当前 Worker 返回后
     * 再执行下一次，并在前置失败/取消时另起新链；这里不调用任何 cancel 方法。
     */
    fun reschedule(context: Context, pushHour: Int) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request(pushHour)
        )
    }

    /** 用户关闭推送时由设置入口取消；Worker 续排永不调用此方法。 */
    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    /** 保留可注入 Calendar 的纯 JVM 测试入口。 */
    fun initialDelayMillis(pushHour: Int, now: Calendar = Calendar.getInstance()): Long =
        DailyPushPolicy.initialDelayMillis(pushHour, now)

    private fun request(pushHour: Int): OneTimeWorkRequest =
        OneTimeWorkRequestBuilder<DailyOutfitWorker>()
            .setInitialDelay(initialDelayMillis(pushHour), TimeUnit.MILLISECONDS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
}
