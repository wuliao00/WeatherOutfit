package com.jianyi.outfit.data.model

/**
 * 天文域模型：月相、月出月落、潮汐。
 *
 * 与天气模型分文件：这三样是**纯计算**而非观测，变更理由与数据源无关，
 * 混进 Models.kt 会让两个互不相干的改动抢同一个文件。
 *
 * 来源文案只以 companion 里的 SOURCE_LABEL 常量暴露、由 UI 直接读，不进构造参数 ——
 * 没有构造位点能塞进自编或错配的文案，「不把估算包装成官方数据」由编译器而非纪律保证。
 */

/** 月相八相 */
enum class MoonPhaseKind(val label: String) {
    NEW_MOON("新月"),
    WAXING_CRESCENT("蛾眉月"),
    FIRST_QUARTER("上弦月"),
    WAXING_GIBBOUS("盈凸月"),
    FULL_MOON("满月"),
    WANING_GIBBOUS("亏凸月"),
    LAST_QUARTER("下弦月"),
    WANING_CRESCENT("残月");

    /**
     * 是否处于「亮面在变多」的阶段。用于画月面时决定亮侧在左还是右。
     *
     * 新月本身照明为 0、看不出亮侧，归到「开始变亮」一侧，与 [FULL_MOON] 同侧 ——
     * 这样 UI 上「盈」与「亏」各占一半，不会出现新月摇摆不定的情况。
     */
    val waxing: Boolean get() = this == NEW_MOON || this == WAXING_CRESCENT ||
        this == FIRST_QUARTER || this == WAXING_GIBBOUS || this == FULL_MOON
}

/** 潮汐极值点：高潮或低潮 */
data class TidePoint(
    /** 极值时刻，Unix 秒（UTC） */
    val at: Long,
    /**
     * 相对幅度：正为高潮、负为低潮，绝对值 0.4~1.0。
     *
     * **不是潮高**。真实潮高取决于港湾形状与水深，需要实测调和常数，
     * 任何纯天文模型都算不出，所以这里只给相对强弱。
     */
    val strength: Double
) {
    val isHigh: Boolean get() = strength > 0
}

/** 当日潮汐 */
data class TideInfo(
    /** 当日的高潮与低潮时刻，按时间排序；半日潮一天通常 2 高 2 低 */
    val points: List<TidePoint>,
    /**
     * 大小潮系数 0~1：1 为大潮（朔望），0 为小潮（上下弦）。
     * 中间值即「中潮」。
     */
    val springNeap: Double
) {
    /** 潮型文案：大潮 / 中潮 / 小潮 */
    val typeLabel: String get() = when {
        springNeap >= 0.75 -> "大潮"
        springNeap <= 0.25 -> "小潮"
        else -> "中潮"
    }

    /** 下一次极值点；当日已无则为 null */
    fun nextAfter(nowEpochSeconds: Long): TidePoint? =
        points.firstOrNull { it.at > nowEpochSeconds }

    companion object {
        const val SOURCE_LABEL = "按月相与月球时角估算，非实测潮高"
    }
}

/** 天文信息：月相 + 月出月落 + 潮汐 */
data class AstroInfo(
    /** 月面照明比 0~1：0 为新月，1 为满月 */
    val illumination: Double,
    /** 月龄（天），0~29.53 */
    val moonAgeDays: Double,
    val phaseKind: MoonPhaseKind,
    /** 月出时刻，Unix 秒（UTC）；当日无月出时为 null */
    val moonriseAt: Long?,
    /** 月落时刻，Unix 秒（UTC）；当日无月落时为 null */
    val moonsetAt: Long?,
    val tide: TideInfo
) {
    /** 照明百分比文案，如「照明 76%」 */
    val illuminationPercent: Int get() = (illumination * 100).toInt()

    companion object {
        const val SOURCE_LABEL = "按天文算法估算，月出月落误差约 ±5 分钟"
    }
}
