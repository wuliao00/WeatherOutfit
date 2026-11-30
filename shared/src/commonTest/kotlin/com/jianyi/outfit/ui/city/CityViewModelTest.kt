package com.jianyi.outfit.ui.city

import com.jianyi.outfit.data.model.WeatherDataSource
import com.jianyi.outfit.ui.ControlledWeatherRepository
import com.jianyi.outfit.ui.FakeAppDependencies
import com.jianyi.outfit.ui.FakeCityRepository
import com.jianyi.outfit.ui.runViewModelTest
import com.jianyi.outfit.ui.testWeather
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CityViewModelTest {

    @Test
    fun staleCacheSearch_showsErrorWithoutSavingOrNavigating() = runViewModelTest {
        val weather = ControlledWeatherRepository().apply {
            addressResults["旧缓存城"] = Result.success(
                testWeather("旧缓存城", "测试省", WeatherDataSource.STALE_CACHE, 123_000L)
            )
        }
        val cities = FakeCityRepository()
        val deps = FakeAppDependencies(weather, cityRepository = cities)
        val viewModel = CityViewModel(deps)
        var navigations = 0
        val collector = launch { viewModel.events.collect { navigations++ } }
        advanceUntilIdle()

        viewModel.onProvinceChange("测试省")
        viewModel.onCityInputChange("旧缓存城")
        viewModel.search()
        advanceUntilIdle()

        assertTrue(cities.switchCalls.isEmpty())
        assertEquals(0, navigations)
        assertFalse(viewModel.uiState.value.searching)
        val error = assertNotNull(viewModel.uiState.value.error)
        assertTrue("过期缓存" in error && "在线验证" in error)
        collector.cancel()
    }
}
