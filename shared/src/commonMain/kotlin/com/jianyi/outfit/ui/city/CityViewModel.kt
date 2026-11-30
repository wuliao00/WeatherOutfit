package com.jianyi.outfit.ui.city

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jianyi.outfit.data.AppDependencies
import com.jianyi.outfit.data.local.entity.CityEntity
import com.jianyi.outfit.data.model.WeatherDataSource
import com.jianyi.outfit.data.repository.RateLimitedException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 城市管理 UI 状态 */
data class CityUiState(
    val province: String = CityViewModel.PROVINCES.first(),
    val cityInput: String = "",
    val searching: Boolean = false,
    val locating: Boolean = false,
    val error: String? = null,
    val savedCities: List<CityEntity> = emptyList(),
    val currentCity: CityEntity? = null
)

/**
 * 城市管理 ViewModel：
 * - 手动搜索（省 + 市/区）
 * - GPS 自动定位（失败自动回退提示改用搜索/IP 定位）
 * - 历史城市快速切换与删除
 *
 * 依赖走 [AppDependencies] 而不是 Application：与首页/设置页同一套接缝，
 * 定位也只用 locationProvider 抽象（原来直接拿 Android 的 LocationUtil，
 * 返回的经纬度字段名与 GeoPoint 一致，所以调用处几乎没变）。
 */
class CityViewModel(private val deps: AppDependencies) : ViewModel() {
    private val _uiState = MutableStateFlow(CityUiState())
    val uiState: StateFlow<CityUiState> = _uiState.asStateFlow()

    /** 成功切换后仅当前页面收集一次；没有 replay，iOS 再次进入不会立即退出 */
    sealed interface Event {
        data object NavigateHome : Event
    }

    private val pendingEvent = MutableStateFlow<Event?>(null)

    /** 每个事件只消费一次；getAndUpdate 保证并发页面也不会重复导航。 */
    val events: Flow<Event> = pendingEvent.mapNotNull { event ->
        if (event == null) null else pendingEvent.getAndUpdate { null } ?: event
    }

    private fun navigateHome() {
        pendingEvent.value = Event.NavigateHome
    }

    companion object {
        /** 省份短名列表（接口约定 sheng 参数不带“省/市”后缀） */
        val PROVINCES = listOf(
            "北京", "天津", "上海", "重庆", "河北", "山西", "内蒙古", "辽宁",
            "吉林", "黑龙江", "江苏", "浙江", "安徽", "福建", "江西", "山东",
            "河南", "湖北", "湖南", "广东", "广西", "海南", "四川", "贵州",
            "云南", "西藏", "陕西", "甘肃", "青海", "宁夏", "新疆",
            "香港", "澳门", "台湾"
        )
    }

    init {
        viewModelScope.launch {
            deps.cityRepository.allCities.collect { list ->
                _uiState.update { it.copy(savedCities = list) }
            }
        }
        viewModelScope.launch {
            deps.cityRepository.currentCity.collect { city ->
                _uiState.update { it.copy(currentCity = city) }
            }
        }
    }

    fun onProvinceChange(province: String) {
        _uiState.update { it.copy(province = province) }
    }

    fun onCityInputChange(text: String) {
        _uiState.update { it.copy(cityInput = text) }
    }

    /** 地址搜索：仅在线验证成功才保存并退出，缓存快照不能冒充在线验证 */
    fun search() {
        val current = _uiState.value
        if (current.searching) return
        val city = current.cityInput.trim()
        if (city.isEmpty()) {
            _uiState.update { it.copy(error = "请输入城市或区县名称") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(searching = true, error = null) }
            deps.weatherRepository.byAddress(current.province, city, force = true).fold(
                onSuccess = { weather ->
                    if (weather.source != WeatherDataSource.NETWORK) {
                        val reason = if (weather.source == WeatherDataSource.STALE_CACHE) {
                            "网络不可用或接口繁忙，仅找到过期缓存，未能在线验证该城市；请联网后重试"
                        } else {
                            "当前命中有效缓存，未完成在线验证；请刷新网络后重试"
                        }
                        _uiState.update { it.copy(searching = false, error = reason) }
                    } else {
                        deps.cityRepository.switchTo(
                            province = weather.province.ifBlank { current.province },
                            city = weather.city,
                            source = "search"
                        )
                        _uiState.update { it.copy(searching = false) }
                        navigateHome()
                    }
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(searching = false, error = friendlyError(e, "查询失败，请确认省份与城市名"))
                    }
                }
            )
        }
    }

    /** GPS 定位（UI 层已确认定位权限） */
    fun locateByGps() {
        if (_uiState.value.locating) return
        viewModelScope.launch {
            _uiState.update { it.copy(locating = true, error = null) }
            val location = deps.locationProvider.lastKnown()
            if (location == null) {
                _uiState.update {
                    it.copy(
                        locating = false,
                        error = "定位失败，请确认系统定位已开启，或改用搜索 / IP 定位"
                    )
                }
                return@launch
            }
            deps.weatherRepository.byLatLon(location.latitude, location.longitude).fold(
                onSuccess = { weather ->
                    if (weather.source != WeatherDataSource.NETWORK) {
                        _uiState.update {
                            it.copy(locating = false, error = "网络不可用或接口繁忙，未能在线验证定位；请联网后重试")
                        }
                        return@fold
                    }
                    if (weather.province.isNotBlank()) {
                        deps.cityRepository.switchTo(
                            province = weather.province,
                            city = weather.city,
                            source = "gps"
                        )
                    } else {
                        // 经纬度数据源不含省份，无法持久化为地址查询；
                        // 清除手选城市，让首页走「GPS 优先」自动定位链
                        deps.cityRepository.clearCurrentSelection()
                    }
                    _uiState.update { it.copy(locating = false) }
                    navigateHome()
                },
                onFailure = { e ->
                    _uiState.update {
                        it.copy(locating = false, error = friendlyError(e, "定位查询失败，请稍后再试"))
                    }
                }
            )
        }
    }

    /** UI 层未授予/拒绝了定位权限时调用 */
    fun onLocationPermissionDenied() {
        _uiState.update {
            it.copy(locating = false, error = "未授予定位权限，无法使用 GPS 定位，可改用搜索")
        }
    }

    /** 城市页错误文案：限流错误附带等待秒数与个人凭证指引 */
    private fun friendlyError(e: Throwable, fallback: String): String =
        if (e is RateLimitedException) {
            "接口繁忙（公共凭证共享额度），约 ${e.retryAfterSec} 秒后可重试；" +
                "注册个人 API 凭证可获独享频次（见使用说明 3.1 节）"
        } else {
            e.message ?: fallback
        }

    /** 点击历史城市：切换为当前城市 */
    fun selectCity(city: CityEntity) {
        viewModelScope.launch {
            deps.cityRepository.switchTo(city.province, city.city, city.source)
            navigateHome()
        }
    }

    /** 左滑删除历史城市 */
    fun deleteCity(city: CityEntity) {
        viewModelScope.launch { deps.cityRepository.delete(city) }
    }

    fun consumeError() {
        _uiState.update { it.copy(error = null) }
    }
}
