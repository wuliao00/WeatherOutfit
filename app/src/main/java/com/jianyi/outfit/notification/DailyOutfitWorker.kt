package com.jianyi.outfit.notification

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.jianyi.outfit.WeatherOutfitApp
import com.jianyi.outfit.engine.HoroscopeEngine
import com.jianyi.outfit.engine.OutfitRecommendationEngine
import com.jianyi.outfit.platform.todayCivilDate
import com.jianyi.outfit.util.Formatters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** 每日穿搭推送：开关与权限检查 → 天气与建议 → 通知 → 按最新开关续排。 */
class DailyOutfitWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as WeatherOutfitApp).container
        return try {
            val prefs = container.settingsRepository.preferences.first()
            val pushEnabled = prefs.dailyPushEnabled
            if (pushEnabled && container.notificationGate.hasPermission()) {
                notifyDaily()
            }
            // 关闭或无权限只跳过本次；推送开关仍开启时保留下一次本地整点任务。
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (DailyPushPolicy.shouldRetry(e, runAttemptCount)) {
                Result.retry()
            } else {
                Result.failure()
            }
        } finally {
            // 最后读取设置；即使本轮失败或跳发，也按产品开关决定是否续排。
            withContext(NonCancellable) {
                runCatching {
                    val latest = container.settingsRepository.preferences.first()
                    if (latest.dailyPushEnabled) {
                        DailyPushScheduler.reschedule(applicationContext, latest.dailyPushHour)
                    }
                }
            }
        }
    }

    private suspend fun notifyDaily() {
        val container = (applicationContext as WeatherOutfitApp).container
        val prefs = container.settingsRepository.preferences.first()
        // 发布前再次检查，避免用户在本轮等待天气期间关闭开关或通知。
        if (!prefs.dailyPushEnabled || !container.notificationGate.hasPermission()) return

        val current = container.cityRepository.currentCity.first()
        val result = if (current != null) {
            container.weatherRepository.byAddress(current.province, current.city)
        } else {
            container.weatherRepository.byIp()
        }
        val weather = result.getOrThrow()
        val recommendation = OutfitRecommendationEngine.recommend(weather, prefs)
        val mine = if (prefs.hasBirthday) {
            HoroscopeEngine.signForBirthday(prefs.birthMonth, prefs.birthDay)
                ?.let { HoroscopeEngine.of(todayCivilDate(), it) }
        } else {
            null
        }
        val title = "今日穿搭建议 · ${weather.city}"
        val text = Formatters.dailyPushText(recommendation.summary, mine)
        // 网络结束后、真正发布前再读一次开关，覆盖等待天气期间用户关闭推送的竞态。
        val latest = container.settingsRepository.preferences.first()
        if (!latest.dailyPushEnabled || !container.notificationGate.hasPermission()) return
        // Notifier 异常由 doWork 当作不可重试的本地失败，不会再次请求天气。
        Notifier.showDaily(applicationContext, title = title, text = text)
    }
}
