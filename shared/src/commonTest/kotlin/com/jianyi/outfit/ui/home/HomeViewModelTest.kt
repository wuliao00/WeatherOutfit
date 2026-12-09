package com.jianyi.outfit.ui.home

import com.jianyi.outfit.data.CitySelection
import com.jianyi.outfit.data.GeoPoint
import com.jianyi.outfit.data.model.ForecastDay
import com.jianyi.outfit.data.model.WeatherDataSource
import com.jianyi.outfit.ui.ControlledWeatherRepository
import com.jianyi.outfit.ui.FakeAppDependencies
import com.jianyi.outfit.ui.FakeLocationProvider
import com.jianyi.outfit.ui.runViewModelTest
import com.jianyi.outfit.ui.testWeather
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    @Test
    fun aSlowBFast_alwaysLeavesBAndDoesNotLetOldFailureEndRefresh() = runViewModelTest {
        val weather = ControlledWeatherRepository()
        val deps = FakeAppDependencies(weather, CitySelection("甲省", "A城"))
        val viewModel = HomeViewModel(deps)
        advanceUntilIdle()

        val a = weather.addressCalls.single { it.city == "A城" }
        deps.currentCityState.value = CitySelection("乙省", "B城")
        advanceUntilIdle()
        val b = weather.addressCalls.single { it.city == "B城" }
        assertTrue(viewModel.uiState.value.forecast.isEmpty())

        // B 已成功，A 随后失败；失败既不覆盖城市，也不能重新打开刷新态。
        b.complete(Result.success(testWeather("B城", "乙省")))
        advanceUntilIdle()
        viewModel.refresh()
        advanceUntilIdle()
        val bRefresh = weather.addressCalls.last { it.city == "B城" }
        a.complete(Result.failure(IllegalStateException("A 的旧失败")))
        advanceUntilIdle()
        assertEquals("B城", viewModel.uiState.value.weather?.city)
        assertTrue(viewModel.uiState.value.isRefreshing)
        assertNull(viewModel.uiState.value.message)

        bRefresh.complete(Result.success(testWeather("B城", "乙省")))
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isRefreshing)
        assertEquals("B城", viewModel.uiState.value.weather?.city)
    }

    @Test
    fun oldForecastCannotCommitAfterCityChanges() = runViewModelTest {
        val weather = ControlledWeatherRepository()
        val deps = FakeAppDependencies(weather, CitySelection("甲省", "A城"))
        val viewModel = HomeViewModel(deps)
        advanceUntilIdle()
        weather.addressCalls.single { it.city == "A城" }
            .complete(Result.success(testWeather("A城", "甲省")))
        advanceUntilIdle()
        val oldForecast = weather.forecastCalls.single { it.city == "A城" }

        deps.currentCityState.value = CitySelection("乙省", "B城")
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.forecast.isEmpty())
        assertNull(viewModel.uiState.value.forecastNote)

        weather.addressCalls.single { it.city == "B城" }
            .complete(Result.success(testWeather("B城", "乙省")))
        advanceUntilIdle()
        val newForecast = weather.forecastCalls.single { it.city == "B城" }
        newForecast.complete(Result.success(listOf(ForecastDay("2026-01-02", "晴", 10, 20))))
        advanceUntilIdle()
        assertEquals("晴", viewModel.uiState.value.forecast.single().condition)

        oldForecast.complete(Result.success(listOf(ForecastDay("2025-12-01", "暴雪", -20, -10))))
        advanceUntilIdle()
        assertEquals("B城", viewModel.uiState.value.weather?.city)
        assertEquals("晴", viewModel.uiState.value.forecast.single().condition)
    }

    @Test
    fun suspendedOldLocationCannotOverwriteNewCity() = runViewModelTest {
        val pendingLocations = mutableListOf<Continuation<GeoPoint?>>()
        val location = FakeLocationProvider(permission = true)
        val suspendingLocation = object : com.jianyi.outfit.data.LocationProvider by location {
            override suspend fun lastKnown(): GeoPoint? =
                suspendCoroutine { pendingLocations += it }
        }
        val weather = ControlledWeatherRepository()
        val deps = FakeAppDependencies(
            weather,
            initialCity = null,
            locationProvider = suspendingLocation
        )
        val viewModel = HomeViewModel(deps)
        advanceUntilIdle()
        assertEquals(1, pendingLocations.size, "自动链停在旧 GPS 定位，不能阻塞城市收集器")

        deps.currentCityState.value = CitySelection("新省", "新城")
        advanceUntilIdle()
        weather.addressCalls.single { it.city == "新城" }
            .complete(Result.success(testWeather("新城", "新省")))
        advanceUntilIdle()
        assertEquals("新城", viewModel.uiState.value.weather?.city)

        // 定位 fake 不响应取消，模拟平台回调极晚返回；generation 必须拦住旧天气。
        pendingLocations.single().resume(GeoPoint(1.0, 2.0))
        advanceUntilIdle()
        assertEquals("新城", viewModel.uiState.value.weather?.city)
        assertTrue(weather.latLonResult == null)
        assertEquals(0, weather.addressCalls.count { it.city == "旧GPS城" })
    }

    @Test
    fun staleCacheRemainsVisibleAndDoesNotSendExtremeAlert() = runViewModelTest {
        val weather = ControlledWeatherRepository().apply {
            addressResults["缓存城"] = Result.success(
                testWeather("缓存城", source = WeatherDataSource.STALE_CACHE, cachedAt = 123_000L)
            )
        }
        val deps = FakeAppDependencies(weather, CitySelection("测试省", "缓存城"))
        val viewModel = HomeViewModel(deps)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(WeatherDataSource.STALE_CACHE, state.weatherSource)
        assertEquals(123_000L, state.weatherCachedAt)
        assertFalse(state.isLoading)
        assertNull(state.error)
        assertEquals(0, (deps.extremeAlerter as com.jianyi.outfit.ui.RecordingAlerter).alerts.size)
    }

    /* ============ 天文信息 ============ */

    @Test
    fun 缺坐标时不产出天文信息() = runViewModelTest {
        // 默认 testWeather 不带坐标：astro 必须为 null，UI 据此整块不显示
        val weather = ControlledWeatherRepository().apply {
            addressResults["无坐标城"] = Result.success(testWeather("无坐标城"))
        }
        val deps = FakeAppDependencies(weather, CitySelection("测试省", "无坐标城"))
        val viewModel = HomeViewModel(deps)
        advanceUntilIdle()

        assertNull(viewModel.uiState.value.astro, "缺坐标不该产出天文信息")
        // 生活指数仍应齐全（钓鱼项按天气单独估算，不因缺潮汐而消失）
        assertEquals(9, viewModel.uiState.value.lifeIndices.size)
    }

    @Test
    fun 有坐标时产出天文信息且潮汐为估算() = runViewModelTest {
        val weather = ControlledWeatherRepository().apply {
            addressResults["广州"] = Result.success(
                testWeather("广州", province = "广东", latitude = 23.21, longitude = 113.48)
            )
        }
        val deps = FakeAppDependencies(weather, CitySelection("广东", "广州"))
        val viewModel = HomeViewModel(deps)
        advanceUntilIdle()

        val astro = viewModel.uiState.value.astro
        assertNotNull(astro, "有坐标应产出天文信息")
        assertTrue(astro.illumination in 0.0..1.0, "照明比越界：${astro.illumination}")
        assertTrue(astro.moonAgeDays in 0.0..29.6, "月龄越界：${astro.moonAgeDays}")
        assertTrue(astro.tide.springNeap in 0.0..1.0, "大小潮系数越界")
        assertTrue(astro.tide.typeLabel in listOf("大潮", "中潮", "小潮"))
    }

    /* ============ 逐小时预报 ============ */

    @Test
    fun 地址定位会拉取逐小时预报() = runViewModelTest {
        val weather = ControlledWeatherRepository().apply {
            addressResults["有省城"] = Result.success(testWeather("有省城", province = "测试省"))
            hourlyResult = Result.success(
                com.jianyi.outfit.data.model.HourlyForecast(
                    listOf(
                        com.jianyi.outfit.data.model.HourlyPoint(
                            at = 1_800_000_000L,
                            temperatureC = 21.5,
                            condition = "多云",
                            pressureHpa = 1011,
                            humidity = 60,
                            cloudCover = 40,
                            windSpeedMs = 2.0,
                            windDirectionDeg = 180,
                            visibilityM = 10_000
                        )
                    )
                )
            )
        }
        val deps = FakeAppDependencies(weather, CitySelection("测试省", "有省城"))
        val viewModel = HomeViewModel(deps)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(1, state.hourly.points.size, "逐小时数据应写入状态")
        assertNull(state.hourlyNote, "拿到数据时不该有说明文案")
    }

    @Test
    fun 省份为空时不拉逐小时但写明原因() = runViewModelTest {
        // 经纬度端点拿不到省份（WeatherNow.province 为空）→ 不猜、不静默留白，把原因写在界面上。
        // 这里用地址端点喂一个 province="" 的实况来触发同一分支：
        // 自动定位链要先有 GPS 权限才会走 byLatLon，绕开它直接测「省份为空」这个判断本身。
        val weather = ControlledWeatherRepository().apply {
            addressResults["无省城"] = Result.success(testWeather("无省城", province = ""))
        }
        val deps = FakeAppDependencies(weather, CitySelection("", "无省城"))
        val viewModel = HomeViewModel(deps)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertTrue(state.hourly.isEmpty, "省份为空时逐小时应为空")
        assertNotNull(state.hourlyNote, "必须写明为什么没有逐小时数据")
    }
}
