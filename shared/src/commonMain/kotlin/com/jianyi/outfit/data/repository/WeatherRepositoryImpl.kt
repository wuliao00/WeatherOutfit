package com.jianyi.outfit.data.repository

import com.jianyi.outfit.data.local.dao.WeatherCacheDao
import com.jianyi.outfit.data.local.entity.WeatherCacheEntity
import com.jianyi.outfit.data.model.ForecastDay
import com.jianyi.outfit.data.model.HourlyForecast
import com.jianyi.outfit.data.model.WeatherAlarm
import com.jianyi.outfit.data.model.WeatherDataSource
import com.jianyi.outfit.data.model.WeatherNow
import com.jianyi.outfit.data.remote.DEFAULT_BASE_URL
import com.jianyi.outfit.data.remote.HourlyParser
import com.jianyi.outfit.data.remote.LatLonWeatherResponse
import com.jianyi.outfit.data.remote.WeatherApi
import com.jianyi.outfit.data.remote.WeatherApiClient
import com.jianyi.outfit.data.remote.WeatherCacheCodec
import com.jianyi.outfit.data.remote.WeatherEnvelope
import com.jianyi.outfit.data.remote.WeatherResponse
import com.jianyi.outfit.engine.OutfitRecommendationEngine
import com.jianyi.outfit.platform.currentTimeMillis
import com.jianyi.outfit.platform.currentHourOfDay
import com.jianyi.outfit.platform.formatGeoKey
import com.jianyi.outfit.platform.hourOfDayFromEpochSeconds
import com.jianyi.outfit.platform.localDateHourText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.roundToInt

/**
 * 天气数据仓库实现。
 * 凭证解析：用户在设置页自填的 id/key/apiUrl 优先，留空回退内置默认；
 * 客户端按 baseUrl 缓存复用（Ktor 的 HttpClient 内部持有连接池，一个地址一个实例）。
 *
 * 「内置默认」以前直接读 BuildConfig，现在改成构造参数 ——
 * BuildConfig 是 Android 产物里生成的类，commonMain 拿不到。Android 侧由
 * AppContainer 把 BuildConfig.WEATHER_API_ID / KEY 传进来（值不变），
 * iOS 侧没有预置凭证这回事，传空串即可，用户必须自己在设置页填。
 *
 * 接口与异常类型在同一个包里的 WeatherRepository.kt（同包，无需 import）。
 */
class WeatherRepositoryImpl(
    private val credentials: Flow<ApiCredentials>,
    private val cacheDao: WeatherCacheDao,
    private val defaultApiId: String,
    private val defaultApiKey: String,
    private val defaultApiUrl: String = DEFAULT_BASE_URL,
    private val apiFactory: (String) -> WeatherApi = { WeatherApiClient(it) }
) : WeatherRepository {

    companion object {
        /** 缓存有效期：30 分钟 */
        private const val CACHE_TTL_MS = 30 * 60 * 1000L

        /**
         * 缓存物理清理阈值：7 天。
         * 30 分钟内过期数据仍作为弱网 / 限流回退保留，超过 7 天才真正删除，
         * 既保证「断网回退过期缓存」可用，又避免 weather_cache 只增不清。
         */
        private const val CACHE_RETENTION_MS = 7 * 24 * 60 * 60 * 1000L

        /** 限流单次退避重试的最长等待（接口建议值超过则封顶，避免长时间卡住加载） */
        private const val RATE_LIMIT_RETRY_CAP_SEC = 10L
    }

    /** 是否为限流错误（公共凭证高峰期常见，msg 含「频次/过快」） */
    private fun isRateLimited(msg: String?): Boolean =
        msg?.contains("频次") == true || msg?.contains("过快") == true

    /**
     * Ktor 客户端按 baseUrl 复用（凭证变更仅影响请求参数，无需重建）。
     *
     * 以前是 ConcurrentHashMap，这里换成「Mutex + 普通 MutableMap」：
     * commonMain 没有 java.util.concurrent，而线程安全不能靠"反正 K/N 新内存模型
     * 不会崩"糊过去 —— 并发的 getOrPut 真会让两个调用各自建一个 HttpClient，
     * 每个客户端底下各有一套连接池与线程，泄漏是静默的。
     * 锁只圈住取/建这一步，网络请求本身在锁外。
     */
    private val apiCache = mutableMapOf<String, WeatherApi>()
    private val apiCacheLock = Mutex()

    /** 解析当前生效凭证（用户配置优先）并取对应服务 */
    private suspend fun apiContext(): Pair<WeatherApi, ApiCredentials> {
        val resolved = credentials.first().resolve(
            defaultId = defaultApiId,
            defaultKey = defaultApiKey,
            defaultUrl = defaultApiUrl
        )
        val api = apiCacheLock.withLock {
            apiCache.getOrPut(resolved.apiUrl) { apiFactory(resolved.apiUrl) }
        }
        return api to resolved
    }

    override suspend fun byIp(ip: String?, force: Boolean): Result<WeatherNow> {
        val (api, creds) = apiContext()
        return fetchOrCache("ip", force, tag = null) { api.queryByIp(creds.id, creds.key, ip) }
    }

    override suspend fun byAddress(province: String, city: String, force: Boolean): Result<WeatherNow> {
        val (api, creds) = apiContext()
        return fetchOrCache("addr|$province|$city", force, tag = null) {
            api.queryByAddress(creds.id, creds.key, province, city)
        }
    }

    override suspend fun byLatLon(lat: Double, lon: Double, force: Boolean): Result<WeatherNow> {
        val (api, creds) = apiContext()
        return fetchOrCache(formatGeoKey(lat, lon), force, tag = "latlon") {
            api.queryByLatLon(creds.id, creds.key, lat, lon)
        }.map { weather ->
            // 经纬度端点的响应里不带坐标（它就是请求参数），但天文计算要用。
            // 在这里补而不是改 toDomain 签名：只有这一个调用点知道请求时的坐标，
            // 塞进 DTO 会让「坐标从哪来」变得不可见。
            weather.copy(latitude = lat, longitude = lon)
        }
    }

    override suspend fun forecast(province: String, city: String): Result<List<ForecastDay>> {
        return try {
            val (api, creds) = apiContext()
            val response = api.queryByAddress(creds.id, creds.key, province, city, day = 7, hourType = 1)
            if (!response.isSuccess) throw ApiException(response.msg ?: "预报查询失败")
            Result.success(response.toForecast())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun cachedWeather(cacheKey: String): WeatherNow? =
        readCache(cacheKey, ignoreTtl = true)

    override suspend fun hourly(
        province: String,
        city: String,
        utcOffsetSeconds: Int
    ): Result<HourlyForecast> {
        return try {
            val (api, creds) = apiContext()
            // 与 forecast 同一个端点、同一组参数；逐小时数组就挂在同一响应里
            val response = api.queryByAddress(creds.id, creds.key, province, city, day = 7, hourType = 1)
            if (!response.isSuccess) throw ApiException(response.msg ?: "逐小时预报查询失败")
            Result.success(HourlyParser.parse(response, utcOffsetSeconds))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /* ============ 内部实现 ============ */

    /**
     * 统一的取数策略：新鲜缓存 → 网络 → 过期缓存回退（force = true 跳过缓存读取）。
     * tag 非空时缓存写入带类型包装（经纬度响应 DTO 与其他端点不同）。
     */
    private suspend fun <T : WeatherEnvelope> fetchOrCache(
        cacheKey: String,
        force: Boolean,
        tag: String?,
        networkCall: suspend () -> T
    ): Result<WeatherNow> {
        if (!force) {
            readCache(cacheKey, ignoreTtl = false)?.let { return Result.success(it) }
        }

        val response: T
        try {
            response = fetchNetwork(networkCall)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return staleCacheOrFailure(cacheKey, e)
        }

        if (!response.isSuccess) {
            return if (isRateLimited(response.msg)) {
                staleCacheOrFailure(
                    cacheKey,
                    RateLimitedException(
                        "接口调用频次受限（公共凭证共享额度），请稍后重试",
                        response.s?.toInt() ?: 30
                    )
                )
            } else {
                Result.failure(ApiException(response.msg ?: "天气查询失败（code=${response.code}）"))
            }
        }

        val weather = try {
            response.toWeather()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return staleCacheOrFailure(cacheKey, e)
        }

        // 持久化是尽力而为：写库或清理失败都不能让刚获取的有效网络数据丢失。
        try {
            val now = currentTimeMillis()
            val payload = WeatherCacheCodec.encode(response, tag)
            cacheDao.put(WeatherCacheEntity(cacheKey, payload, now))
            try {
                cacheDao.deleteStale(now - CACHE_RETENTION_MS)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        return Result.success(weather)
    }

    /** 仅处理网络阶段；调用方单独处理缓存读写，避免数据库异常被误判为断网。 */
    private suspend fun <T : WeatherEnvelope> fetchNetwork(networkCall: suspend () -> T): T {
        var response = networkCall()
        if (!response.isSuccess && isRateLimited(response.msg)) {
            val waitSec = response.s?.coerceIn(1L, RATE_LIMIT_RETRY_CAP_SEC) ?: 6L
            delay((waitSec + 1) * 1000L)
            response = networkCall()
        }
        return response
    }

    private suspend fun staleCacheOrFailure(cacheKey: String, error: Exception): Result<WeatherNow> =
        readCache(cacheKey, ignoreTtl = true, forceStale = true)?.let { Result.success(it) }
            ?: Result.failure(error)

    /** 读取并解析缓存；ignoreTtl = true 时忽略 30 分钟有效期，取消始终向上传播。 */
    private suspend fun readCache(
        cacheKey: String,
        ignoreTtl: Boolean,
        forceStale: Boolean = false
    ): WeatherNow? {
        val cached = try {
            cacheDao.get(cacheKey)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        // 未来时间戳或时钟回拨不能视为新鲜缓存；否则旧数据可能永久挡住网络请求。
        val age = currentTimeMillis() - cached.cachedAt
        val fresh = age in 0 until CACHE_TTL_MS
        if (!fresh && !ignoreTtl) return null
        val response = WeatherCacheCodec.decode(cached.payloadJson)?.takeIf { it.isSuccess } ?: return null
        val weather = try {
            response.toWeather()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        }
        return weather.copy(
            source = if (fresh && !forceStale) WeatherDataSource.FRESH_CACHE else WeatherDataSource.STALE_CACHE,
            cachedAt = cached.cachedAt
        )
    }

    /** 按响应实际类型转换为领域模型，拒绝缺字段的响应与损坏的缓存。 */
    private fun WeatherEnvelope.toWeather(): WeatherNow {
        // 先检查原始 DTO：toDomain 对缺失值有占位默认，不能让占位冒充有效天气。
        val rawTemperature: Double
        val rawCondition: String?
        val rawCity: String?
        when (this) {
            is WeatherResponse -> {
                rawTemperature = requireNotNull(nowinfo?.temperature ?: wd1?.toDoubleOrNull()) {
                    "天气响应缺少气温"
                }
                rawCondition = weather1
                rawCity = name ?: shi
            }
            is LatLonWeatherResponse -> {
                rawTemperature = requireNotNull(temph ?: temp?.minus(273.15)) { "天气响应缺少气温" }
                rawCondition = weather
                rawCity = name
            }
            else -> throw IllegalStateException("未知响应类型")
        }
        require(rawTemperature.isFinite() && rawTemperature in -100.0..70.0) { "天气响应气温无效" }
        require(!rawCondition.isNullOrBlank() && !rawCity.isNullOrBlank()) { "天气响应缺少天气或城市" }
        return when (this) {
            is WeatherResponse -> toDomain()
            is LatLonWeatherResponse -> toDomain()
            else -> throw IllegalStateException("未知响应类型")
        }
    }
}

/* ============ DTO → 领域模型转换 ============ */

/** 实况响应转换为领域模型 */
fun WeatherResponse.toDomain(): WeatherNow {
    val condition = weather1 ?: "未知"
    val updateTimeText = nowinfo?.uptime ?: uptime ?: ""
    return WeatherNow(
        province = sheng ?: "",
        city = name ?: shi ?: "未知城市",
        temperature = nowinfo?.temperature ?: wd1?.toDoubleOrNull() ?: 0.0,
        feelsLike = nowinfo?.feelst,
        humidity = nowinfo?.humidity,
        condition = condition,
        iconUrl = weather1img,
        windDirection = nowinfo?.windDirection ?: winddirection1,
        windScaleText = nowinfo?.windScale ?: windleve1,
        windSpeedMs = nowinfo?.windSpeed,
        precipitation = nowinfo?.precipitation,
        dayHigh = wd1?.toDoubleOrNull(),
        dayLow = wd2?.toDoubleOrNull(),
        uvIndex = OutfitRecommendationEngine.estimateUvIndex(condition, parseHour(updateTimeText)),
        uvLevel = "", // 由下方扩展属性按 uvIndex 计算
        updateTime = updateTimeText,
        alarms = (alarm ?: emptyList()).mapNotNull { item ->
            item.title?.let {
                WeatherAlarm(
                    title = it,
                    signalType = item.signaltype ?: "",
                    signalLevel = item.signallevel ?: "",
                    effective = item.effective ?: ""
                )
            }
        },
        // 地址/IP 端点只在 nowinfo 里给气压，能见度与云量不提供
        pressureHpa = nowinfo?.pressure,
        // 坐标取响应顶层的 lat/lon（实测 2026-12-09 广州返回 "23.210" / "113.480"），
        // 天文计算（月出月落、潮汐）靠它；解析失败就留 null，UI 整块不显示而不是拿 0,0 硬算
        latitude = lat?.toDoubleOrNull(),
        longitude = lon?.toDoubleOrNull()
    ).let { weather ->
        // 紫外线等级文案依赖指数，构建后回填
        weather.copy(uvLevel = OutfitRecommendationEngine.uvLevelText(weather.uvIndex))
    }
}

/**
 * 解析 7 天预报。
 *
 * **优先新形态**：`weatherday2`..`weatherday7` 结构化元素（2026-10-12 实测，接口已把逐日数据
 * 从 day1~day7 竖线串挪到这里）。老形态的竖线串保留兜底——缓存里可能还有老行，也不能排除
 * 别的端点/套餐仍给那种。两种都没有就返回空列表，交给 UI 说明原因，不猜。
 */
fun WeatherResponse.toForecast(): List<ForecastDay> {
    val structured = listOf(
        weatherday1, weatherday2, weatherday3, weatherday4,
        weatherday5, weatherday6, weatherday7
    ).mapNotNull { it }
    if (structured.isNotEmpty()) {
        return structured.map { d ->
            ForecastDay(
                // 归一到 “yyyy-MM-dd”：接口给的是 “2026/10/13”，而日期标签/短日期都按
                // 短横线解析，原样传下去会在卡片上把整串画出来
                date = d.date?.replace('/', '-'),
                condition = d.weather1?.takeIf { it.isNotBlank() },
                lowTemp = d.wd2,
                highTemp = d.wd1
            )
        }
    }

    // 兜底：day1~day7 为「日期|天气|低温|高温|风向|风力」竖线分隔字符串
    return listOf(day1, day2, day3, day4, day5, day6, day7).filterNotNull().map { day ->
        val parts = day.split("|")
        ForecastDay(
            date = parts.getOrNull(0),
            condition = parts.getOrNull(1),
            lowTemp = parts.getOrNull(2)?.toDoubleOrNull()?.roundToInt(),
            highTemp = parts.getOrNull(3)?.toDoubleOrNull()?.roundToInt()
        )
    }
}

/** 从更新时间文字中解析小时（如“2026-08-22 12:00:29”→12），失败时取系统当前小时 */
private fun parseHour(timeText: String): Int {
    runCatching { timeText.substring(11, 13).toInt() }.getOrNull()?.let { return it }
    return currentHourOfDay()
}

/**
 * 经纬度响应转换为领域模型。
 * 该端点无省份 / 昼夜温度 / 预警 / 体感温度：
 * - 体感温度缺省为 null，推荐引擎自动回退使用气温
 * - 风力无文字等级，仅保留风速（m/s），引擎按蒲福风级换算
 * - 城市名为拼音（接口为全球数据源）
 */
fun LatLonWeatherResponse.toDomain(): WeatherNow {
    val condition = weather ?: "未知"
    // dt 声明在另一个模块，Kotlin 不做跨模块 smart cast，先落本地变量
    val dtSec = dt
    // 时区换算走 platform/PlatformClock：Android 侧的实现就是原来那两行
    // Calendar + SimpleDateFormat(Locale.US)，逐字搬过去，展示格式不变
    val hour = if (dtSec != null) hourOfDayFromEpochSeconds(dtSec) else currentHourOfDay()
    val updateTimeText = if (dtSec != null) localDateHourText(dtSec) else ""
    return WeatherNow(
        province = "",
        city = name ?: "当前位置",
        temperature = temph ?: temp?.minus(273.15) ?: 0.0,
        feelsLike = null,
        humidity = humidity,
        condition = condition,
        iconUrl = null,
        windDirection = degToDirection(deg),
        windScaleText = null,
        windSpeedMs = speed,
        precipitation = null,
        dayHigh = null,
        dayLow = null,
        uvIndex = OutfitRecommendationEngine.estimateUvIndex(condition, hour),
        uvLevel = "",
        updateTime = updateTimeText,
        alarms = emptyList(),
        pressureHpa = pressure,
        visibilityM = visibility,
        cloudCover = clouds,
        sunriseAt = sunrise,
        sunsetAt = sunset
    ).let { weather ->
        weather.copy(uvLevel = OutfitRecommendationEngine.uvLevelText(weather.uvIndex))
    }
}

/** 风向角度转八方位中文（0°为正北，顺时针） */
private fun degToDirection(deg: Int?): String {
    if (deg == null) return ""
    val names = arrayOf("北风", "东北风", "东风", "东南风", "南风", "西南风", "西风", "西北风")
    return names[(((deg % 360) + 360 + 22) % 360) / 45]
}
