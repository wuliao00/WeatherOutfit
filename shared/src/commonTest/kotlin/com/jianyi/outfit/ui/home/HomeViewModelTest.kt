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
}
