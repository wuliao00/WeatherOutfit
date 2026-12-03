package com.jianyi.outfit.ui.scenery

import com.jianyi.outfit.platform.currentMonth

/**
 * 天气 → 风景的映射规则。
 *
 * 设计原则：先按「有没有极端天气」决定基调（雪/雨/夜），再看温度与风力，
 * 最后用时段和月份做细化。规则从上到下短路，越靠前优先级越高，
 * 保证「下暴雨的中午」不会被判成「晴天的海岸」。
 *
 * 规则本身不依赖 Compose，也不依赖平台时钟 —— month 是入参，
 * 只有它的**默认值**走 expect/actual 拿当前月份（见 platform/PlatformTime.kt）。
 * 单测一律显式传 month，所以结果与宿主时区无关。
 */
data class SceneryPick(val scenery: Scenery, val reason: String)

object SceneryResolver {

    /**
     * @param condition 天气现象文字，如「多云」「中雨」
     * @param tempC     当前气温（℃）
     * @param hour      24 小时制小时
     * @param windScale 蒲福风级
     * @param month     1~12 月，用于季节换装感
     */
    fun pick(
        condition: String,
        tempC: Double,
        hour: Int,
        windScale: Int = 2,
        month: Int = currentMonth()
    ): SceneryPick {
        val night = hour < 6 || hour >= 19
        val text = condition.trim()

        fun pick(scenery: Scenery, reason: String) = SceneryPick(scenery, reason)

        // 1) 夜间优先：夜里看什么天气都不该是烈日海岸
        if (night) return pick(Scenery.NIGHT_STARS, "${hour} 时已是夜晚")

        // 2) 固态降水 / 极寒
        if (text.contains("雪") || text.contains("霰") || text.contains("冰粒")) {
            return pick(Scenery.SNOW_PINE, "有降雪")
        }
        if (tempC <= 2.0) return pick(Scenery.SNOW_PINE, "气温 ${tempC.toInt()}℃，接近冰点")

        // 3) 液态降水与低能见度
        if (text.contains("雨") || text.contains("雷")) {
            // 细雨且不冷：江南竹径；中到大雨、以及**任何雷雨**：烟雨青峦。
            // 「雷阵雨」里虽然有「阵雨」二字，但它是短时强降水，不能当细雨看，
            // 所以先排除带「雷」的，再判断是不是温和降水。
            val thundery = text.contains("雷")
            val gentle = text.contains("小雨") || text.contains("阵雨") || text.contains("毛毛")
            return if (!thundery && gentle && tempC >= 12.0) {
                pick(Scenery.BAMBOO_MIST, "细雨，竹径湿凉")
            } else {
                pick(Scenery.RAIN_HILLS, "有降水")
            }
        }
        if (text.contains("雾") || text.contains("霾")) {
            return if (hour in 5..10 && tempC >= 10.0) pick(Scenery.SPRING_MEADOW, "晨雾未散")
            else pick(Scenery.SEA_OF_CLOUDS, "能见度偏低")
        }

        // 4) 高温
        if (tempC >= 35.0) return pick(Scenery.DESERT_DUSK, "气温 ${tempC.toInt()}℃，暑气灼人")
        if (tempC >= 32.0) return pick(Scenery.COAST_SUNSET, "气温 ${tempC.toInt()}℃，暑气重")

        // 5) 大风
        if (windScale >= 6) return pick(Scenery.AUTUMN_VALLEY, "风力 ${windScale} 级")

        // 6) 晴：按时段给不同光感
        if (text.contains("晴")) {
            return when (hour) {
                in 5..8 -> pick(Scenery.DAWN_RIDGE, "清晨有阳光")
                in 16..18 -> pick(Scenery.COAST_SUNSET, "傍晚有阳光")
                else -> pick(Scenery.ALPINE_LAKE, "白天晴好")
            }
        }

        // 7) 秋季加成：温度舒适 + 秋天，用层林点出季节感
        if (month in 9..11 && tempC in 8.0..20.0) {
            return pick(Scenery.AUTUMN_VALLEY, "秋季舒适温度")
        }

        // 7.5) 春季加成：温度舒适 + 春天，用花田点出季节感
        if (month in 3..5 && tempC in 12.0..24.0) {
            return pick(Scenery.LAVENDER_FIELD, "春季舒适温度")
        }

        // 8) 多云 / 阴：温和天气交给森林与静湖
        if (text.contains("多云") || text.contains("少云")) {
            return if (tempC in 12.0..26.0) pick(Scenery.FOREST_LIGHT, "多云且温度舒适")
            else pick(Scenery.ALPINE_LAKE, "多云")
        }
        if (text.contains("阴")) return pick(Scenery.INK_MOUNTAINS, "阴天，远山如墨")

        return pick(Scenery.DEFAULT, "未匹配到特定天气，使用默认景")
    }
}
