package com.jianyi.outfit.ui

import com.jianyi.outfit.data.AppDependencies
import com.jianyi.outfit.data.AudioController
import com.jianyi.outfit.data.CitySelection
import com.jianyi.outfit.data.ExtremeAlerter
import com.jianyi.outfit.data.GeoPoint
import com.jianyi.outfit.data.HighFrameRateApi
import com.jianyi.outfit.data.LocationProvider
import com.jianyi.outfit.data.NotificationGate
import com.jianyi.outfit.data.PushScheduler
import com.jianyi.outfit.data.SoundEffect
import com.jianyi.outfit.data.local.entity.CityEntity
import com.jianyi.outfit.data.model.CustomOutfitTemplate
import com.jianyi.outfit.data.model.ForecastDay
import com.jianyi.outfit.data.model.HourlyForecast
import com.jianyi.outfit.data.model.OutfitPlan
import com.jianyi.outfit.data.model.UserPreferences
import com.jianyi.outfit.data.model.WeatherDataSource
import com.jianyi.outfit.data.model.WeatherNow
import com.jianyi.outfit.data.repository.CityRepository
import com.jianyi.outfit.data.repository.OutfitTemplateRepository
import com.jianyi.outfit.data.repository.PreferenceBackend
import com.jianyi.outfit.data.repository.SettingsRepository
import com.jianyi.outfit.data.repository.SettingsRepositoryImpl
import com.jianyi.outfit.data.repository.WeatherRepository
import com.jianyi.outfit.ui.scenery.SceneryController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

@OptIn(ExperimentalCoroutinesApi::class)
internal expect fun runViewModelTest(testBody: suspend TestScope.() -> Unit)

internal fun testWeather(
    city: String,
    province: String = "测试省",
    source: WeatherDataSource = WeatherDataSource.NETWORK,
    cachedAt: Long? = null,
    latitude: Double? = null,
    longitude: Double? = null
) = WeatherNow(
    province = province,
    city = city,
    temperature = 20.0,
    feelsLike = 20.0,
    humidity = 50,
    condition = "晴",
    iconUrl = null,
    windDirection = null,
    windScaleText = "微风",
    windSpeedMs = null,
    precipitation = null,
    dayHigh = 25.0,
    dayLow = 15.0,
    uvIndex = 1,
    uvLevel = "弱",
    updateTime = "2026-01-01 10:00:00",
    alarms = emptyList(),
    source = source,
    cachedAt = cachedAt,
    latitude = latitude,
    longitude = longitude
)

/** 不响应协程取消的调用：即使旧 Job 已 cancel，测试仍能提交旧结果来验证 generation。 */
internal class ControlledCall<T>(
    val city: String,
    private val continuation: Continuation<Result<T>>
) {
    fun complete(result: Result<T>) = continuation.resume(result)
}

internal class ControlledWeatherRepository : WeatherRepository {
    val addressResults = mutableMapOf<String, Result<WeatherNow>>()
    val addressCalls = mutableListOf<ControlledCall<WeatherNow>>()
    val forecastCalls = mutableListOf<ControlledCall<List<ForecastDay>>>()
    var ipResult: Result<WeatherNow>? = null
    var latLonResult: Result<WeatherNow>? = null

    override suspend fun byIp(ip: String?, force: Boolean): Result<WeatherNow> =
        ipResult ?: Result.failure(IllegalStateException("未配置 IP 天气"))

    override suspend fun byAddress(
        province: String,
        city: String,
        force: Boolean
    ): Result<WeatherNow> {
        addressResults.remove(city)?.let { return it }
        return suspendCoroutine { addressCalls += ControlledCall(city, it) }
    }

    override suspend fun byLatLon(lat: Double, lon: Double, force: Boolean): Result<WeatherNow> =
        latLonResult ?: Result.failure(IllegalStateException("不应请求旧定位天气"))

    override suspend fun forecast(province: String, city: String): Result<List<ForecastDay>> =
        suspendCoroutine { forecastCalls += ControlledCall(city, it) }

    /** 现有 ViewModel 测试不涉及逐小时，默认回空序列而不是挂起，避免拖住别的用例 */
    var hourlyResult: Result<HourlyForecast> = Result.success(HourlyForecast(emptyList()))

    override suspend fun hourly(
        province: String,
        city: String,
        utcOffsetSeconds: Int
    ): Result<HourlyForecast> = hourlyResult

    override suspend fun cachedWeather(cacheKey: String): WeatherNow? = null
}

internal class FakeCityRepository : CityRepository {
    val cities = MutableStateFlow<List<CityEntity>>(emptyList())
    val selectedCity = MutableStateFlow<CityEntity?>(null)
    val switchCalls = mutableListOf<Triple<String, String, String>>()
    var clearCount = 0

    override val allCities: Flow<List<CityEntity>> = cities
    override val currentCity: Flow<CityEntity?> = selectedCity

    override suspend fun switchTo(province: String, city: String, source: String) {
        switchCalls += Triple(province, city, source)
        val selected = CityEntity(
            id = city.hashCode().toLong(),
            province = province,
            city = city,
            isCurrent = true,
            source = source
        )
        selectedCity.value = selected
        cities.value = cities.value.filterNot { it.city == city } + selected
    }

    override suspend fun clearCurrentSelection() {
        clearCount++
        selectedCity.value = null
    }

    override suspend fun delete(city: CityEntity) {
        cities.value = cities.value.filterNot { it.id == city.id }
    }
}

internal class FakeLocationProvider(
    var permission: Boolean = false,
    var location: GeoPoint? = null
) : LocationProvider {
    override fun hasPermission(): Boolean = permission
    override suspend fun lastKnown(): GeoPoint? = location
    override fun requestPermission(onResult: (Boolean) -> Unit) = onResult(permission)
}

internal class RecordingAlerter : ExtremeAlerter {
    val alerts = mutableListOf<Pair<String, String>>()
    override fun show(title: String, text: String) {
        alerts += title to text
    }
}

internal class FakeAppDependencies(
    override val weatherRepository: WeatherRepository,
    initialCity: CitySelection? = null,
    override val cityRepository: CityRepository = FakeCityRepository(),
    override val locationProvider: LocationProvider = FakeLocationProvider()
) : AppDependencies {
    val currentCityState = MutableStateFlow(initialCity)
    val preferences = MutableStateFlow(UserPreferences())
    override val currentCity: Flow<CitySelection?> = currentCityState
    override val settingsRepository: SettingsRepository = SettingsRepositoryImpl(InMemoryPreferences())
    override val templateRepository: OutfitTemplateRepository = NoOpTemplateRepository()
    override val pushScheduler: PushScheduler = NoOpPushScheduler
    override val notificationGate: NotificationGate = NoOpNotificationGate
    override val extremeAlerter: ExtremeAlerter = RecordingAlerter()
    override val highFrameRate: HighFrameRateApi = NoOpHighFrameRate
    override val sceneryController: SceneryController = SceneryController()
    override val audio: AudioController = NoOpAudioController

    private inner class InMemoryPreferences : PreferenceBackend {
        override val entries = MutableStateFlow<Map<String, Any>>(emptyMap())
        override suspend fun edit(block: MutableMap<String, Any?>.() -> Unit) {
            val draft = entries.value.toMutableMap<String, Any?>()
            draft.block()
            entries.value = draft.mapNotNull { (key, value) -> value?.let { key to it } }.toMap()
        }
    }
}

private class NoOpTemplateRepository : OutfitTemplateRepository {
    override val templates: Flow<List<CustomOutfitTemplate>> = MutableStateFlow(emptyList())
    override suspend fun save(template: CustomOutfitTemplate): Long = 0L
    override suspend fun saveFromPlan(plan: OutfitPlan, minTemp: Int, maxTemp: Int): Long = 0L
    override suspend fun delete(id: Long) = Unit
}

private object NoOpPushScheduler : PushScheduler {
    override fun ensureScheduled(pushHour: Int) = Unit
    override fun cancel() = Unit
}

private object NoOpNotificationGate : NotificationGate {
    override fun hasPermission(): Boolean = true
    override fun requestPermission(onResult: (Boolean) -> Unit) = onResult(true)
}

private object NoOpHighFrameRate : HighFrameRateApi {
    override val isSupported: Boolean = false
    override val requestedHz: Float = 0f
    override val lockedHz: Float = 0f
    override val lockedModeId: Int = 0
    override val exactChannelAccepted: Boolean = false
    override val usedCategoryFallback: Boolean = false
}

/** 测试里不出声：开关照常可写，便于断言「偏好 → 开关」的接线 */
private object NoOpAudioController : AudioController {
    override val available: StateFlow<Boolean> = MutableStateFlow(false)
    private val playing = MutableStateFlow(false)
    override val musicPlaying: StateFlow<Boolean> = playing
    override var musicOn: Boolean = false
    override var sfxOn: Boolean = false
    override fun onResume() = Unit
    override fun onPause() = Unit
    override fun playEffect(kind: SoundEffect) = Unit
    override fun release() = Unit
}
