package com.jianyi.outfit.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jianyi.outfit.data.AppDependencies
import com.jianyi.outfit.data.SoundEffect
import com.jianyi.outfit.data.model.AlmanacDay
import com.jianyi.outfit.data.model.AstroInfo
import com.jianyi.outfit.data.model.ForecastDay
import com.jianyi.outfit.data.model.HistoricalEvent
import com.jianyi.outfit.data.model.Horoscope
import com.jianyi.outfit.data.model.HourlyForecast
import com.jianyi.outfit.data.model.LifeIndex
import com.jianyi.outfit.data.model.OutfitRecommendation
import com.jianyi.outfit.data.model.UserPreferences
import com.jianyi.outfit.data.model.WeatherDataSource
import com.jianyi.outfit.data.model.WeatherNow
import com.jianyi.outfit.data.repository.RateLimitedException
import com.jianyi.outfit.engine.AlmanacEngine
import com.jianyi.outfit.engine.AstroEngine
import com.jianyi.outfit.engine.HistoryTodayEngine
import com.jianyi.outfit.engine.HoroscopeEngine
import com.jianyi.outfit.engine.LifeIndexEngine
import com.jianyi.outfit.engine.OutfitRecommendationEngine
import com.jianyi.outfit.platform.currentTimeMillis
import com.jianyi.outfit.platform.currentEpochSeconds
import com.jianyi.outfit.platform.currentHourOfDay
import com.jianyi.outfit.platform.formatGeoKey
import com.jianyi.outfit.platform.todayCivilDate
import com.jianyi.outfit.platform.utcOffsetSeconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 定位来源：首页城市名旁的标识与 IP 降级提示依据 */
enum class LocationSource { GPS, IP, MANUAL }

/** 首页 UI 状态 */
data class HomeUiState(
    val isLoading: Boolean = false,        // 首次加载
    val isRefreshing: Boolean = false,     // 下拉/点击刷新
    val weather: WeatherNow? = null,
    /** 当前展示天气的来源；没有天气时为 null，避免启动页误报缓存状态 */
    val weatherSource: WeatherDataSource? = null,
    /** 当前展示天气写入缓存的毫秒时间戳；网络直出数据没有缓存时间 */
    val weatherCachedAt: Long? = null,
    val recommendation: OutfitRecommendation? = null,
    val lifeIndices: List<LifeIndex> = emptyList(),
    /**
     * 月相 / 月出月落 / 潮汐。
     *
     * 纯本地计算（[AstroEngine]），无加载态无失败态：
     * 只有实况带坐标时才有值，缺坐标则为 null、UI 整块不显示。
     */
    val astro: AstroInfo? = null,
    /**
     * 逐 3 小时预报。地址端点才有；经纬度定位下为空列表，
     * 原因写在 [hourlyNote] 里而不是静默留白。
     */
    val hourly: HourlyForecast = HourlyForecast(emptyList()),
    val hourlyNote: String? = null,
    /** 7 日预报，接口按省/市提供；经纬度定位拿不到时为空 */
    val forecast: List<ForecastDay> = emptyList(),
    /** 预报为什么没有内容（不静默吞掉，直接写在界面上） */
    val forecastNote: String? = null,
    val prefs: UserPreferences = UserPreferences(),
    val locationSource: LocationSource = LocationSource.MANUAL,
    val error: String? = null,
    val message: String? = null,           // 一次性提示（Snackbar 展示后消费）
    /**
     * 限流倒计时（秒）：>0 时首页展示限流卡片并倒数自动重试；
     * =0 表示自动重试已用过，仅提供手动重试；null 表示非限流状态。
     */
    val rateLimitRetryIn: Int? = null
)

/**
 * 首页 ViewModel：天气加载 + 推荐计算。
 * - 定位策略（按可靠性排序）：手动选择的城市缓存 → GPS 经纬度 → IP 兜底
 * - IP 定位依赖运营商 IP 库，存在跨城漂移（如同城邻近城市返回错误城市），
 *   因此仅在 GPS 不可用（未授权 / 无 Play Services / 定位服务关闭）时降级使用，
 *   并在 UI 上以来源标识 + 提示条告知用户可一键切换精确定位
 * - 当前城市变化 → 重新加载
 * - 偏好变化 → 用本地天气重算推荐（不发网络请求）
 *
 * 平台能力全部走 [AppDependencies] 抽象（定位、通知、推送调度），
 * 时间与时区走 platform 的 expect/actual，缓存 key 走 [formatGeoKey] ——
 * 因此这个文件对 Android 与 iOS 是同一份逻辑。
 */
class HomeViewModel(private val deps: AppDependencies) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    /**
     * 今日黄历：由设置开关 almanacCardEnabled 启停，关闭时置 null ——
     * 这样「关」只由 ViewModel 一处表达，UI 层不再重复判开关。
     * 纯离线一次算出：无加载态、无失败态，日期越界等异常已在引擎内收敛为 null。
     */
    private val _almanac = MutableStateFlow<AlmanacDay?>(null)
    val almanac: StateFlow<AlmanacDay?> = _almanac.asStateFlow()

    /** 今日星座：语义与 [almanac] 相同，开关为 horoscopeCardEnabled */
    private val _horoscope = MutableStateFlow<Horoscope?>(null)
    val horoscope: StateFlow<Horoscope?> = _horoscope.asStateFlow()

    /**
     * 今日历史事件：语义与 [almanac] 相同，开关为 historyCardEnabled，关闭时为空列表。
     * 数据集打进包，只 [HistoryTodayEngine.ensureLoaded] 一次并常驻，之后取数无 IO。
     */
    private val _historyToday = MutableStateFlow<List<HistoricalEvent>>(emptyList())
    val historyToday: StateFlow<List<HistoricalEvent>> = _historyToday.asStateFlow()

    /** 已加载的数据源 key（与仓库缓存 key 同构），防止 Flow 重放触发重复请求；详情页复用其读缓存 */
    private var loadedKey: String? = null

    /** 定位 + 天气请求；切城市/刷新时整链取消，收集 currentCity 的协程不被定位挂起 */
    private var weatherJob: Job? = null

    /** 当前天气请求对应的预报请求 */
    private var forecastJob: Job? = null

    /** 当前天气请求对应的逐小时请求 */
    private var hourlyJob: Job? = null

    /** 每次定位或天气加载递增；所有成功、失败、预报提交都必须属于当前代 */
    private var generation = 0L

    /** 已通知的预警按代次去重；过期缓存只在页面展示，不发系统通知 */
    private val notifiedAlarms = mutableSetOf<String>()

    /** 详情页跳转用的天气缓存 key（与 loadedKey 同步，UI 层经导航参数传递） */
    val currentCacheKey: String? get() = loadedKey

    /** 自动定位去重标记：currentCity 连续发射 null 时避免重复触发定位链 */
    private var autoResolved = false

    /** 刷新节流：两次手动请求的最小间隔（防止连点触发接口限流） */
    private var lastRequestAt = 0L

    companion object {
        private const val MIN_REQUEST_INTERVAL_MS = 10_000L

        /** IP 自动定位的数据源 key，与仓库缓存 key 同构 */
        private const val IP_KEY = "ip"
    }

    /** 限流自动重试仅允许一次，避免公共凭证持续饱和时无限循环 */
    private var rateLimitAutoRetried = false

    /** 手动刷新节流检查：间隔不足时 Snackbar 提示剩余等待秒数 */
    private fun throttleCheck(): Boolean {
        val now = currentTimeMillis()
        val elapsed = now - lastRequestAt
        if (elapsed >= MIN_REQUEST_INTERVAL_MS) {
            lastRequestAt = now
            return true
        }
        val wait = ((MIN_REQUEST_INTERVAL_MS - elapsed) / 1000).toInt() + 1
        _uiState.update { it.copy(message = "操作太快，请 ${wait} 秒后再试") }
        return false
    }

    init {
        viewModelScope.launch {
            deps.currentCity.collect { city ->
                if (city == null) {
                    // 去重：仅首次 null 触发定位链，后续 null 发射（其他行变更）不再重复请求
                    if (!autoResolved) {
                        autoResolved = true
                        startAutoLocation(force = false)
                    }
                } else {
                    autoResolved = false
                    val key = "addr|${city.province}|${city.city}"
                    if (key != loadedKey) {
                        startLoad(key, LocationSource.MANUAL) {
                            deps.weatherRepository.byAddress(city.province, city.city)
                        }
                    }
                }
            }
        }
        viewModelScope.launch {
            deps.settingsRepository.preferences.collect { prefs ->
                _uiState.update { state ->
                    val weather = state.weather
                    // 天文信息只随天气/日期变，偏好变化时复用已有的，别每换一次偏好重算一遍
                    val astro = state.astro ?: weather?.let { computeAstro(it) }
                    state.copy(
                        prefs = prefs,
                        recommendation = weather
                            ?.let { OutfitRecommendationEngine.recommend(it, prefs) },
                        lifeIndices = weather?.let { LifeIndexEngine.compute(it, prefs, astro) }
                            ?: emptyList(),
                        astro = astro
                    )
                }
            }
        }
        viewModelScope.launch {
            // 「今天」在收集开始时取一次：跨午夜不刷新是有意取舍；
            // 若放进 collect 内，每次偏好发射都会白算一遍同一个日期
            val today = todayCivilDate()
            deps.settingsRepository.preferences.collect { prefs ->
                // 引擎是纯函数且无 IO，开关开合时直接重算即可，无需缓存上次结果
                _almanac.value = if (prefs.almanacCardEnabled) AlmanacEngine.of(today) else null
                // 填过生日就按「我的星座」出内容；没填则退回当天太阳星座（既有行为）。
                // 取星座在开关分支内算，关着的时候不做无用功
                val mySign = if (prefs.hasBirthday) {
                    HoroscopeEngine.signForBirthday(prefs.birthMonth, prefs.birthDay)
                } else {
                    null
                }
                _horoscope.value =
                    if (prefs.horoscopeCardEnabled) HoroscopeEngine.of(today, mySign) else null
                // 数据集 93KB / 1098 条，只在开关打开时才读并解析（spec 5 节：开关为关时不计算也不组合）。
                // 也不能放在 collect 之前：那样会用它挡住另两张卡的首帧，而它默认是关的。
                _historyToday.value = if (prefs.historyCardEnabled) {
                    HistoryTodayEngine.ensureLoaded()
                    HistoryTodayEngine.eventsFor(today.month, today.day)
                } else emptyList()
            }
        }
    }

    /**
     * 自动定位链（无手动选择城市时）：GPS 优先 → IP 兜底 → 都失败提示手动选择。
     * GPS 仅在权限已授予时静默尝试，未授权不弹窗打扰，直接走 IP。
     */
    private suspend fun resolveAutoLocation(force: Boolean, token: Long) {
        if (deps.locationProvider.hasPermission()) {
            val location = deps.locationProvider.lastKnown()
            if (token != generation) throw CancellationException("已切换到更新地点")
            if (location != null) {
                load(
                    formatGeoKey(location.latitude, location.longitude),
                    LocationSource.GPS,
                    token
                ) {
                    deps.weatherRepository.byLatLon(location.latitude, location.longitude, force)
                }
                return
            }
        }
        load(IP_KEY, LocationSource.IP, token) { deps.weatherRepository.byIp(force = force) }
    }

    /** 自动定位与天气同属于一次可取消请求，后续城市发射不会被挂起的定位阻塞 */
    private fun startAutoLocation(force: Boolean) {
        beginRequest { token -> resolveAutoLocation(force, token) }
    }

    /** 下拉/点击刷新：10 秒节流后跳过缓存强制走网络 */
    fun refresh() {
        if (!throttleCheck()) return
        forceReload()
    }

    /**
     * 顶栏音乐按钮：开关取反后**只写偏好**，不直接碰播放器。
     * 偏好是唯一事实来源，播放器由偏好驱动（见 MainActivity 的 LaunchedEffect）——
     * 两边各改各的就会出现「按钮显示已关、音乐还在响」。
     */
    fun toggleMusic() {
        viewModelScope.launch {
            val next = !deps.settingsRepository.preferences.first().musicEnabled
            deps.settingsRepository.setMusicEnabled(next)
        }
    }

    /** 限流倒计时结束的自动重试（仅一次，之后转为手动模式） */
    fun onRateLimitCountdownEnd() {
        if (rateLimitAutoRetried) return
        rateLimitAutoRetried = true
        lastRequestAt = 0L   // 自动重试不受手动节流限制
        forceReload()
    }

    /** 强制走网络重新加载（手动刷新 / 限流自动重试共用） */
    private fun forceReload() {
        lastRequestAt = currentTimeMillis()
        // 在挂起读取 currentCity 之前先作废旧请求；读取期间切城也会由收集器再次作废旧代。
        beginRequest { token ->
            _uiState.updateIfCurrent(token) {
                it.copy(isRefreshing = true, error = null, rateLimitRetryIn = null)
            }
            val city = deps.currentCity.first()
            if (token != generation) return@beginRequest
            if (city != null) {
                load("addr|${city.province}|${city.city}", LocationSource.MANUAL, token) {
                    deps.weatherRepository.byAddress(city.province, city.city, force = true)
                }
            } else {
                resolveAutoLocation(force = true, token = token)
            }
        }
    }

    /** 首页「使用精确定位」：GPS 定位并强制刷新（UI 层已确认权限，同样受节流保护） */
    fun locateByGps() {
        if (_uiState.value.isRefreshing) return
        if (!throttleCheck()) return
        beginRequest { token ->
            val location = deps.locationProvider.lastKnown()
            if (token != generation) return@beginRequest
            if (location == null) {
                _uiState.updateIfCurrent(token) {
                    it.copy(isRefreshing = false, message = "定位失败，请确认系统定位已开启，或点击城市名手动搜索")
                }
            } else {
                load(
                    formatGeoKey(location.latitude, location.longitude),
                    LocationSource.GPS,
                    token
                ) {
                    deps.weatherRepository.byLatLon(location.latitude, location.longitude, force = true)
                }
            }
        }
    }

    /** 首页申请定位权限被拒：继续使用 IP 粗略定位并告知 */
    fun onLocationPermissionDenied() {
        _uiState.update {
            it.copy(message = "未授予定位权限，将继续使用 IP 粗略定位，可稍后在系统设置中开启")
        }
    }

    /** 长按推荐卡片：保存当前推荐方案为个人穿搭模板 */
    fun saveCurrentAsTemplate() {
        val state = _uiState.value
        val weather = state.weather ?: return
        val plan = state.recommendation?.plans?.firstOrNull() ?: return
        viewModelScope.launch {
            deps.templateRepository.saveFromPlan(
                plan = plan,
                minTemp = (weather.dayLow ?: (weather.temperature - 3)).roundToInt(),
                maxTemp = (weather.dayHigh ?: (weather.temperature + 3)).roundToInt()
            )
            _uiState.update { it.copy(message = "已保存「${plan.scene}」推荐方案，可在详情页查看") }
        }
    }

    /** 消费一次性提示 */
    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }

    /**
     * 开启新一代请求并同时取消定位/天气与预报。
     * generation 是提交结果的硬校验：即使仓库实现不响应取消，旧代也无法提交。
     */
    private fun beginRequest(request: suspend (Long) -> Unit) {
        val token = ++generation
        weatherJob?.cancel()
        forecastJob?.cancel()
        hourlyJob?.cancel()
        weatherJob = viewModelScope.launch { request(token) }
    }

    /**
     * 算天文信息（月相 / 月出月落 / 潮汐）。
     *
     * 纯函数、无 IO、无异常路径：缺坐标就返回 null，
     * 调用方据此让 UI 整块不显示，而不是摆一排「--」。
     */
    private fun computeAstro(weather: WeatherNow): AstroInfo? {
        val lat = weather.latitude ?: return null
        val lon = weather.longitude ?: return null
        return AstroEngine.compute(
            epochSeconds = currentEpochSeconds(),
            lat = lat,
            lon = lon,
            utcOffsetSeconds = utcOffsetSeconds()
        )
    }

    private fun startLoad(key: String, source: LocationSource, fetch: suspend () -> Result<WeatherNow>) {
        beginRequest { token -> load(key, source, token, fetch) }
    }

    private inline fun MutableStateFlow<HomeUiState>.updateIfCurrent(
        token: Long,
        crossinline transform: (HomeUiState) -> HomeUiState
    ) {
        if (token != generation) return
        update { state -> if (token == generation) transform(state) else state }
    }

    /** 统一加载入口；定位、天气、错误状态都受同一个 generation 保护 */
    private suspend fun load(
        key: String,
        source: LocationSource,
        token: Long,
        fetch: suspend () -> Result<WeatherNow>
    ) {
        if (token != generation) return
        val refreshing = _uiState.value.isRefreshing
        _uiState.updateIfCurrent(token) {
            it.copy(
                isLoading = it.weather == null && !refreshing,
                isRefreshing = refreshing,
                forecast = emptyList(),
                forecastNote = null,
                error = null
            )
        }
        val result = try {
            fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
        result.fold(
            onSuccess = { weather ->
                if (token != generation) return@fold
                loadedKey = key
                rateLimitAutoRetried = false
                _uiState.updateIfCurrent(token) { state ->
                    val astro = computeAstro(weather)
                    state.copy(
                        isLoading = false,
                        isRefreshing = false,
                        weather = weather,
                        weatherSource = weather.source,
                        weatherCachedAt = weather.cachedAt,
                        error = null,
                        rateLimitRetryIn = null,
                        locationSource = source,
                        recommendation = OutfitRecommendationEngine.recommend(weather, state.prefs),
                        lifeIndices = LifeIndexEngine.compute(weather, state.prefs, astro),
                        astro = astro,
                        hourly = HourlyForecast(emptyList()),
                        hourlyNote = null
                    )
                }
                if (token != generation) return@fold
                // 实况到手才可能选景，所以换景必须挂在这里而不是页面里
                notifyScenery(weather)
                // 「刷新完成」只在用户主动下拉且真的拿到了数据时响一声：
                // 失败、限流、过期缓存回退都走不到这里，所以不会出现「报错了还叮一下」。
                if (refreshing) deps.audio.playEffect(SoundEffect.REFRESH_DONE)
                loadForecast(weather, token)
                loadHourly(weather, token)
                notifyExtremeWeatherIfNeeded(weather, token)
            },
            onFailure = { e ->
                if (token != generation || e is CancellationException) return@fold
                loadedKey = key
                val hasContent = _uiState.value.weather != null
                if (e is RateLimitedException) {
                    when {
                        // 屏上已有数据：不打断浏览，Snackbar 说明即可
                        hasContent -> _uiState.updateIfCurrent(token) {
                            it.copy(
                                isLoading = false, isRefreshing = false,
                                message = "接口繁忙，当前展示的是缓存数据，稍后可下拉刷新"
                            )
                        }
                        // 首次限流失败：展示倒计时卡片，到点自动重试一次
                        !rateLimitAutoRetried -> _uiState.updateIfCurrent(token) {
                            it.copy(
                                isLoading = false, isRefreshing = false, error = null,
                                rateLimitRetryIn = e.retryAfterSec.coerceIn(5, 60)
                            )
                        }
                        // 自动重试已用过：卡片转为手动重试模式
                        else -> _uiState.updateIfCurrent(token) {
                            it.copy(
                                isLoading = false, isRefreshing = false, error = null,
                                rateLimitRetryIn = 0
                            )
                        }
                    }
                } else {
                    val text = e.message ?: "天气加载失败，请下拉重试，或点击城市名手动选择城市"
                    _uiState.updateIfCurrent(token) { state ->
                        if (hasContent) {
                            // 屏上已有数据时错误降级为 Snackbar，避免误伤正在浏览的内容
                            state.copy(isLoading = false, isRefreshing = false, message = text)
                        } else {
                            state.copy(isLoading = false, isRefreshing = false, error = text)
                        }
                    }
                }
            }
        )
    }

    /** 把实况交给风景控制器，由它决定是否需要换景 */
    private fun notifyScenery(weather: WeatherNow) {
        val controller = deps.sceneryController
        val before = controller.scenery
        controller.onWeather(
            condition = weather.condition,
            tempC = weather.feelsLike ?: weather.temperature,
            hour = currentHourOfDay(),
            windScale = OutfitRecommendationEngine.parseWindScale(
                weather.windScaleText, weather.windSpeedMs
            )
        )
        // 只在风景**真的换了**时响一下：每次刷新都响会变成噪音
        if (controller.scenery != before) {
            deps.audio.playEffect(SoundEffect.SCENERY_CHANGE)
        }
    }

    /**
     * 加载 7 日预报。
     *
     * 接口只在「省 + 市」维度提供逐日数据，经纬度端点拿不到省份，
     * 这种情况下不猜、也不静默留空，而是把原因写在卡片上。
     */
    private fun loadForecast(weather: WeatherNow, token: Long) {
        if (token != generation) return
        forecastJob?.cancel()
        if (weather.province.isBlank()) {
            _uiState.updateIfCurrent(token) {
                it.copy(
                    forecast = emptyList(),
                    forecastNote = "当前为经纬度定位，数据源不提供该地逐日预报"
                )
            }
            return
        }
        forecastJob = viewModelScope.launch {
            val result = try {
                deps.weatherRepository.forecast(weather.province, weather.city)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            result.fold(
                onSuccess = { days ->
                    _uiState.updateIfCurrent(token) {
                        it.copy(
                            forecast = days,
                            forecastNote = if (days.isEmpty()) {
                                "接口未返回逐日数据，稍后下拉刷新可再试"
                            } else null
                        )
                    }
                },
                onFailure = { e ->
                    if (e is CancellationException) return@fold
                    _uiState.updateIfCurrent(token) { it.copy(forecastNote = friendly(e.message)) }
                }
            )
        }
    }

    /**
     * 加载逐 3 小时预报。
     *
     * 与逐日预报同源（地址端点），所以经纬度定位下同样拿不到 ——
     * 沿用逐日预报的处理：把原因写在卡片上，不猜、不静默留白。
     */
    private fun loadHourly(weather: WeatherNow, token: Long) {
        if (token != generation) return
        hourlyJob?.cancel()
        if (weather.province.isBlank()) {
            _uiState.updateIfCurrent(token) {
                it.copy(
                    hourly = HourlyForecast(emptyList()),
                    hourlyNote = "当前为经纬度定位，数据源不提供该地逐小时预报"
                )
            }
            return
        }
        hourlyJob = viewModelScope.launch {
            val result = try {
                deps.weatherRepository.hourly(
                    weather.province,
                    weather.city,
                    utcOffsetSeconds()
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Result.failure(e)
            }
            result.fold(
                onSuccess = { forecast ->
                    _uiState.updateIfCurrent(token) {
                        it.copy(
                            hourly = forecast,
                            hourlyNote = if (forecast.isEmpty) {
                                "接口未返回逐小时数据，稍后下拉刷新可再试"
                            } else null
                        )
                    }
                },
                onFailure = { e ->
                    if (e is CancellationException) return@fold
                    _uiState.updateIfCurrent(token) { it.copy(hourlyNote = friendly(e.message)) }
                }
            )
        }
    }

    /**
     * 把上游错误整理成能给人看的一句话。
     *
     * 数据源在限流时会返回「…或购买钻石会员！该开发者最高频次限制为 329 次/分钟…」
     * 这类带推销话术的原文。它是真的，但不该出现在一个免费无广告的应用界面上：
     * 既误导（用户以为要付费才能用本应用），又和整体语气冲突。
     * 这里识别出限流语义后换成中性表述，其余错误保留原文以免掩盖真实故障。
     */
    private fun friendly(raw: String?): String {
        val text = raw.orEmpty()
        return when {
            text.contains("频次") || text.contains("过快") || text.contains("会员") ->
                "接口调用频次受限，稍后下拉刷新可再试"
            text.isBlank() -> "七日预报加载失败"
            else -> text
        }
    }

    /** 在线/新鲜缓存可通知；过期缓存只展示页面预警，绝不重复发系统通知 */
    private suspend fun notifyExtremeWeatherIfNeeded(weather: WeatherNow, token: Long) {
        if (weather.source == WeatherDataSource.STALE_CACHE) return
        val prefs = deps.settingsRepository.preferences.first()
        if (token != generation) return
        val alarm = weather.alarms.firstOrNull() ?: return
        val alarmKey = "${alarm.title}|${alarm.effective}"
        if (prefs.extremeAlertEnabled && notifiedAlarms.add(alarmKey)) {
            deps.extremeAlerter.show(
                title = alarm.title,
                text = "生效时间：${alarm.effective.ifBlank { "见官方信息" }}"
            )
        }
    }
}
