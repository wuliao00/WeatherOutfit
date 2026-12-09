package com.jianyi.outfit.data.model

/**
 * 逐小时（每 3 小时）预报领域模型。
 *
 * 与实况分文件：实况是「此刻的一个点」，逐小时是「一条时间轴」，
 * 两者变更理由不同（换数据源 / 改曲线展示），混在一个文件里会互相牵连。
 */

/**
 * 逐 3 小时预报的一个点。
 *
 * 时间一律用 [at]（Unix 秒，UTC），**不用接口返回的 `time` 字符串** ——
 * 实测（2026-12-09，广州）该字符串等于 `dt` 的 UTC 值而非北京时间，
 * 与接口文档「返回时间均为当地标准时间」的说法不符；直接显示它会让整条曲线
 * 偏 8 小时。时间戳则与同响应里的 `sunrise`/`sunset` 口径一致，可安全换算。
 */
data class HourlyPoint(
    /** 预报时刻，Unix 秒（UTC） */
    val at: Long,
    /** 气温（℃）。接口给的是开氏度，已在此换算 */
    val temperatureC: Double,
    /** 天气现象，如「中雨」「阴，多云」 */
    val condition: String,
    /** 气压（hPa） */
    val pressureHpa: Int?,
    /** 相对湿度（%） */
    val humidity: Int?,
    /** 云量（%） */
    val cloudCover: Int?,
    /** 风速（m/s） */
    val windSpeedMs: Double?,
    /** 风向角度（0~360） */
    val windDirectionDeg: Int?,
    /** 能见度（米） */
    val visibilityM: Int?
)

/**
 * 逐 3 小时预报序列。
 *
 * 每天 8 组、5 天共 40 组（实测 cnt=40，间隔恒为 3 小时）。
 */
data class HourlyForecast(
    val points: List<HourlyPoint>
) {
    val isEmpty: Boolean get() = points.isEmpty()

    /** 温度最高点；空序列返回 null */
    val maxPoint: HourlyPoint? get() = points.maxByOrNull { it.temperatureC }

    /** 温度最低点；空序列返回 null */
    val minPoint: HourlyPoint? get() = points.minByOrNull { it.temperatureC }

    /**
     * 从 [nowEpochSeconds] 起向后取 [count] 个点，用于画首页曲线。
     *
     * 不做插值：3 小时粒度直接连线即可，插值出来的中间值是假的，
     * 用户会把「9 点 15 分 18.7℃」当成实测预报。
     */
    fun fromNow(nowEpochSeconds: Long, count: Int = 8): List<HourlyPoint> =
        points.filter { it.at >= nowEpochSeconds - 1800 }.take(count)

    companion object {
        /** 数据来源说明，UI 直接引用 */
        const val SOURCE_LABEL = "中国气象局逐 3 小时预报"
    }
}
