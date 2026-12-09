package com.jianyi.outfit.engine

import com.jianyi.outfit.data.model.AstroInfo
import com.jianyi.outfit.data.model.LifeIndex
import com.jianyi.outfit.data.model.UserPreferences
import com.jianyi.outfit.data.model.WeatherNow
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 生活指数推导引擎。
 *
 * 数据源接口不提供这些指数，全部由实况（温度 / 湿度 / 降水 / 风 / 紫外线）本地算出。
 * 因此 UI 必须标注「本地估算」——把估算包装成官方数据是这个 App 最不该做的事。
 *
 * 纯 Kotlin，不依赖 Android 框架，可直接单测。
 */
object LifeIndexEngine {

    /**
     * @param astro 天文信息（月相与潮汐）。为 null 时「钓鱼」一项只按天气估算，
     *              不因缺少潮汐数据而消失 —— 界面少一项比缺一项数据更突兀
     */
    fun compute(
        weather: WeatherNow,
        prefs: UserPreferences,
        astro: AstroInfo? = null
    ): List<LifeIndex> {
        // 与穿搭引擎用同一套耐寒/耐热修正，避免「穿衣建议说冷、运动指数说不冷」的自相矛盾
        val rawFeels = weather.feelsLike ?: weather.temperature
        val feelsLike = rawFeels + when (prefs.coldHeatTolerance) {
            com.jianyi.outfit.data.model.ToleranceLevel.LOW -> -2.0
            com.jianyi.outfit.data.model.ToleranceLevel.HIGH -> 2.0
            com.jianyi.outfit.data.model.ToleranceLevel.MEDIUM -> 0.0
        }
        val windScale = OutfitRecommendationEngine.parseWindScale(
            weather.windScaleText, weather.windSpeedMs
        )
        val rainy = OutfitRecommendationEngine.hasPrecipitation(weather)
        val snowy = weather.condition.contains("雪")
        val humidity = weather.humidity ?: 50

        return listOf(
            clothing(feelsLike, rainy, snowy, windScale),
            sunscreen(weather),
            cold(feelsLike, weather, humidity),
            carWash(rainy, snowy, windScale, weather.condition),
            exercise(feelsLike, rainy, snowy, windScale, weather.uvIndex),
            fishing(weather, windScale, astro),
            allergy(weather, windScale, humidity),
            drying(weather, rainy, humidity, windScale),
            travel(weather, feelsLike, windScale, rainy, snowy)
        )
    }

    /* ============ 原有五项 ============ */

    private fun clothing(feels: Double, rainy: Boolean, snowy: Boolean, wind: Int): LifeIndex {
        val (score, advice) = when {
            snowy || feels <= 0 -> 1 to "积雪或零度以下，必须羽绒服加围巾手套，别指望靠走路取暖。"
            feels < 8 -> 2 to "偏冷，建议外套里面加一层保暖，重点护住脖子和脚踝。"
            feels < 16 -> 3 to "早晚凉、午后暖，最省事的办法是叠穿一件能随时脱的外套。"
            feels < 24 -> 5 to "温度舒服，单层长袖加薄外套就够，穿脱都方便。"
            feels < 30 -> 4 to "有点热，短袖加透气长裤，选浅色更凉快。"
            else -> 2 to "高温闷热，尽量短袖短裤并主动补水，正午少出门。"
        }
        val extra = when {
            rainy -> " 有降水，记得带伞。"
            wind >= 5 -> " 风大，少穿宽松敞口的衣物。"
            else -> ""
        }
        return LifeIndex("clothing", "穿衣", LifeIndex.levelText(score), score, advice + extra)
    }

    private fun sunscreen(weather: WeatherNow): LifeIndex {
        val (score, advice) = when (weather.uvIndex) {
            in 0..2 -> 5 to "紫外线很弱，不需要特别防晒。"
            in 3..4 -> 4 to "紫外线偏弱，长时间在外抹一层轻薄防晒即可。"
            in 5..6 -> 3 to "中等强度，建议涂防晒并戴帽子。"
            in 7..9 -> 2 to "强度高，防晒霜加墨镜加遮阳帽，尽量走阴凉处。"
            else -> 1 to "紫外线很强，正午时段尽量避免露天活动。"
        }
        return LifeIndex("sunscreen", "防晒", LifeIndex.levelText(score), score, advice)
    }

    private fun exercise(
        feels: Double, rainy: Boolean, snowy: Boolean, wind: Int, uv: Int
    ): LifeIndex {
        var score = 5
        val reasons = mutableListOf<String>()

        if (rainy || snowy) {
            score -= 3
            reasons += if (snowy) "有降雪，路面湿滑" else "有降水"
        }
        when {
            feels >= 33 -> { score -= 2; reasons += "体感偏热，容易中暑" }
            feels <= 3 -> { score -= 2; reasons += "体感偏冷，热身时间要拉长" }
            feels in 4.0..9.0 -> { score -= 1; reasons += "偏凉，注意起跑后及时加衣" }
        }
        if (wind >= 6) { score -= 1; reasons += "风力较大" }
        if (uv >= 7) { score -= 1; reasons += "紫外线强" }

        val advice = if (reasons.isEmpty()) {
            "天气条件很适合户外运动，傍晚比正午更舒适。"
        } else {
            "${reasons.joinToString("、")}，建议改成室内或缩短时长。"
        }
        val final = score.coerceIn(1, 5)
        return LifeIndex("exercise", "运动", LifeIndex.levelText(final), final, advice)
    }

    private fun carWash(rainy: Boolean, snowy: Boolean, wind: Int, condition: String): LifeIndex {
        val (score, advice) = when {
            rainy || snowy -> 1 to "近期有降水，洗完很快又会脏，建议等天晴。"
            condition.contains("雾") || condition.contains("霾") ->
                2 to "空气湿度大且有颗粒物，洗车后容易附着脏污。"
            wind >= 5 -> 2 to "风大，沙尘会很快把车重新弄脏。"
            else -> 5 to "天气干燥稳定，洗车后能保持较久。"
        }
        return LifeIndex("carwash", "洗车", LifeIndex.levelText(score), score, advice)
    }

    private fun cold(feels: Double, weather: WeatherNow, humidity: Int): LifeIndex {
        val diff = if (weather.dayHigh != null && weather.dayLow != null) {
            abs(weather.dayHigh!! - weather.dayLow!!)
        } else 0.0

        var score = 5
        val reasons = mutableListOf<String>()
        if (feels <= 8) { score -= 2; reasons += "气温低" }
        if (diff >= 10) { score -= 2; reasons += "一天之内温差 ${diff.roundToInt()}℃" }
        else if (diff >= 8) { score -= 1; reasons += "温差接近 ${diff.roundToInt()}℃" }
        if (humidity >= 80 && feels <= 16) { score -= 1; reasons += "湿冷明显" }

        val advice = when {
            reasons.isEmpty() -> "气温平稳，感冒风险不高。"
            else -> "${reasons.joinToString("、")}，注意颈部与脚踝保暖，出汗后别立刻吹风。"
        }
        val final = score.coerceIn(1, 5)
        return LifeIndex("cold", "感冒", LifeIndex.levelText(final), final, advice)
    }

    /* ============ 新增四项 ============ */

    /**
     * 钓鱼：先看天气，再看潮汐。
     *
     * 有 [astro] 时把潮型与月相算进来：涨落潮交替的时段鱼口最好，
     * 大潮期潮差大、鱼群活跃；满月与新月的大潮、夜间有月光时更容易钓到。
     * 但**潮汐是估算值**，所以建议里只说「潮水涨落」不说具体潮高，
     * 并且这一项的分数主要由天气决定，潮汐只做微调 —— 天气不好时再好的潮也白搭。
     */
    private fun fishing(weather: WeatherNow, wind: Int, astro: AstroInfo?): LifeIndex {
        var score = 4
        val reasons = mutableListOf<String>()

        if (OutfitRecommendationEngine.hasPrecipitation(weather)) {
            score -= 2
            reasons += "有降水"
        }
        if (wind >= 6) {
            score -= 2
            reasons += "风力过大，抛竿与看漂都受影响"
        } else if (wind >= 4) {
            score -= 1
            reasons += "有风，水面起浪"
        }
        if (weather.temperature <= 0) {
            score -= 1
            reasons += "气温在零度以下"
        }
        // 气压骤降常伴随阴雨，鱼口会变差；这里只做定性判断
        val pressure = weather.pressureHpa
        if (pressure != null && pressure < 1005) {
            score -= 1
            reasons += "气压偏低（${pressure}hPa）"
        }

        val tideNote = astro?.let { info ->
            val tide = info.tide
            when {
                tide.springNeap >= 0.75 -> "正值${tide.typeLabel}，潮差大、水流活，鱼口通常更好。"
                tide.springNeap <= 0.25 -> "正值${tide.typeLabel}，潮差小、水流缓，鱼口相对一般。"
                else -> "潮型为${tide.typeLabel}。"
            }
        } ?: ""

        val advice = if (reasons.isEmpty()) {
            "天气适合出钓，$tideNote" + "涨落潮交替的那两三个小时最值得守。"
        } else {
            "${reasons.joinToString("、")}，建议改期或换到避风处。$tideNote"
        }
        val final = score.coerceIn(1, 5)
        return LifeIndex("fishing", "钓鱼", LifeIndex.levelText(final), final, advice)
    }

    /**
     * 过敏：看风力、湿度与天气现象。
     *
     * 没有花粉浓度数据，所以这一项**只能给定性提示**，分数不代表「过敏指数」——
     * 真正决定过敏的是当地花粉与污染物浓度，那需要专门的数据源。
     * 有风时花粉扩散范围更大，干燥时粉尘更多，雨后则被冲刷干净。
     */
    private fun allergy(weather: WeatherNow, wind: Int, humidity: Int): LifeIndex {
        var score = 5
        val reasons = mutableListOf<String>()

        val rainy = OutfitRecommendationEngine.hasPrecipitation(weather)
        when {
            rainy -> {
                score += 0
                reasons += "降水把空气中的花粉与粉尘冲刷掉了"
            }
            wind >= 5 -> {
                score -= 2
                reasons += "风力大，花粉与粉尘扩散范围更广"
            }
            wind >= 3 -> {
                score -= 1
                reasons += "有风，花粉容易飘散"
            }
        }
        if (humidity <= 35) {
            score -= 1
            reasons += "空气干燥，粉尘与皮屑更易悬浮"
        }
        if (weather.condition.contains("霾") || weather.condition.contains("沙")) {
            score -= 2
            reasons += "有颗粒物"
        }

        val advice = if (reasons.isEmpty()) {
            "空气湿度与风力都适中，敏感人群正常外出即可。"
        } else {
            "${reasons.joinToString("、")}。敏感人群外出可戴口罩，回家后清洗鼻腔与面部。"
        }
        val final = score.coerceIn(1, 5)
        return LifeIndex("allergy", "过敏", LifeIndex.levelText(final), final, advice)
    }

    /**
     * 晾晒：看降水、湿度与风。
     *
     * 湿度高且无风时衣物干得极慢，阴天日照不足同样影响。
     * 这一项对「今天能不能晒被子」比看气温更有用。
     */
    private fun drying(weather: WeatherNow, rainy: Boolean, humidity: Int, wind: Int): LifeIndex {
        var score = 5
        val reasons = mutableListOf<String>()

        if (rainy) {
            score -= 4
            reasons += "有降水"
        }
        if (humidity >= 85) {
            score -= 2
            reasons += "湿度高达 $humidity%，衣物难干"
        } else if (humidity >= 70) {
            score -= 1
            reasons += "湿度偏高"
        }
        if (wind >= 5) {
            score += 1
            reasons += "风大，蒸发快但容易吹落"
        }
        val overcast = weather.condition.contains("阴") || weather.condition.contains("云")
        if (overcast && !rainy) {
            score -= 1
            reasons += "云层遮挡，日照不足"
        }

        val advice = when {
            score <= 2 -> "${reasons.joinToString("、")}，不适合晾晒。"
            reasons.isEmpty() -> "日照足、湿度低、风力适中，晾晒条件很好。"
            else -> "${reasons.joinToString("、")}。可以晾，但要多留一两个小时。"
        }
        val final = score.coerceIn(1, 5)
        return LifeIndex("drying", "晾晒", LifeIndex.levelText(final), final, advice)
    }

    /**
     * 出行：综合能见度、降水、结冰与极端温度。
     *
     * 与「运动」的区别：运动看的是能不能练，出行看的是路上顺不顺
     * （能见度、路面、风吹），所以这里会用到能见度与气温临界点。
     */
    private fun travel(
        weather: WeatherNow,
        feels: Double,
        wind: Int,
        rainy: Boolean,
        snowy: Boolean
    ): LifeIndex {
        var score = 5
        val reasons = mutableListOf<String>()

        val visibility = weather.visibilityM
        if (visibility != null) {
            when {
                visibility < 1000 -> {
                    score -= 3
                    reasons += "能见度不足 1 公里"
                }
                visibility < 5000 -> {
                    score -= 1
                    reasons += "能见度偏低"
                }
            }
        }
        if (snowy) {
            score -= 3
            reasons += "降雪，路面结冰风险高"
        } else if (rainy) {
            score -= 1
            reasons += "降水，路面湿滑"
        }
        if (wind >= 7) {
            score -= 2
            reasons += "风力很强，步行与骑行都困难"
        }
        if (feels >= 35) {
            score -= 2
            reasons += "体感酷热"
        } else if (feels <= -5) {
            score -= 2
            reasons += "体感严寒"
        }

        val advice = if (reasons.isEmpty()) {
            "能见度与路面条件良好，出行顺畅。"
        } else {
            "${reasons.joinToString("、")}，出行请预留时间并注意安全。"
        }
        val final = score.coerceIn(1, 5)
        return LifeIndex("travel", "出行", LifeIndex.levelText(final), final, advice)
    }
}
