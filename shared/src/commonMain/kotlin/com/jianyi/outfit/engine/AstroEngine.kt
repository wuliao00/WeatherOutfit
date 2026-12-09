package com.jianyi.outfit.engine

import com.jianyi.outfit.data.model.AstroInfo
import com.jianyi.outfit.data.model.MoonPhaseKind
import com.jianyi.outfit.data.model.TideInfo
import com.jianyi.outfit.data.model.TidePoint
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

/**
 * 天文引擎：月相、月出月落、潮汐。
 *
 * ## 为什么全离线
 * 这三样都是**确定性天文计算**，不是观测数据：给定经纬度与时刻，结果唯一。
 * 走网络等于给一个永不失败的东西引入失败态，还要多背一个凭证与限流源
 * （与 [AlmanacEngine] 同一立场）。墨迹那套潮汐数据是 ToB 付费服务，
 * 个人接不到；而这里的精度对「今天宜不宜钓鱼、潮水大概几点到顶」够用。
 *
 * ## 精度说明（不要对外宣称「精确」）
 * - 月相照明比：误差 < 1%，足以区分八个月相。
 * - 月出月落：采用低精度月球轨道根数（ Meeus 简化式 ），误差约 ±5 分钟；
 *   另加地平视差与大气折射修正。UI 上应显示到「分」，但它本质是估算。
 * - 潮汐：半日潮简化模型（太阴半日分潮 M2 为主），**不含地形与港湾共振**，
 *   因此只能给出「相对高低潮的时刻与相对幅度」，不能给真实潮高（米）。
 *   各地实际潮时与本模型可差 1 小时以上，UI 必须标注「估算」。
 *
 * 纯 Kotlin，不碰平台 API，时间与经纬度从外面传进来 —— 可直接单测。
 */
object AstroEngine {

    /** 朔望月（新月到新月）平均长度，单位天 */
    private const val SYNODIC_MONTH = 29.530588853

    private const val DEG = PI / 180.0

    /**
     * 高潮间隙：月球过中天到实际高潮的时角差（度）。
     *
     * 1.5 小时 × 14.49°/小时 ≈ 21.7°。真实值各地不同（港口迟滞），
     * 青岛约 4 小时、厦门约 2 小时；这里取一个折中值，UI 上必须标「估算」。
     */
    private const val TIDE_LAG_DEGREES = 21.7

    /**
     * 计算指定时刻与位置的月相、月出月落与潮汐。
     *
     * @param epochSeconds Unix 秒（UTC）。传当前时间即可
     * @param lat 纬度，十进制度，北纬为正
     * @param lon 经度，十进制度，东经为正
     * @param utcOffsetSeconds 本地时区偏移（东八区为 28800），用于把结果换算成本地时刻
     */
    fun compute(
        epochSeconds: Long,
        lat: Double,
        lon: Double,
        utcOffsetSeconds: Int
    ): AstroInfo {
        val jd = epochSeconds / 86400.0 + 2440587.5
        val phase = moonPhaseAt(jd)
        val (rise, set) = moonRiseSet(epochSeconds, lat, lon, utcOffsetSeconds)
        return AstroInfo(
            illumination = phase.illumination,
            moonAgeDays = phase.ageDays,
            phaseKind = phase.kind,
            moonriseAt = rise,
            moonsetAt = set,
            tide = tideOf(epochSeconds, lat, lon, utcOffsetSeconds, phase.elongation)
        )
    }

    /* ============ 月相 ============ */

    /**
     * 月相：照明比、月龄、所属月相。
     *
     * 照明比用「日月黄经差」的余弦算，而不是简单的「月龄 / 29.53 线性」——
     * 后者会把上弦月算成 50% 以外的值，且满月前后不对称。这里先算太阳与月球的视黄经，
     * 相减得日月角距，再用 (1 - cos) / 2 得照明比。
     */
    internal fun moonPhaseAt(jd: Double): MoonPhase {
        val sunLon = sunApparentLongitude(jd)
        val moonLon = moonApparentLongitude(jd)
        // 归一到 0~360
        var elongation = (moonLon - sunLon) % 360.0
        if (elongation < 0) elongation += 360.0

        val illumination = (1.0 - cos(elongation * DEG)) / 2.0
        val ageDays = elongation / 360.0 * SYNODIC_MONTH
        return MoonPhase(illumination, ageDays, elongation, kindOf(elongation))
    }

    /**
     * 月相分类：按日月角距八等分。
     *
     * 边界取「以 0/45/90…为中心 ±22.5°」，即新月占 [-22.5°, 22.5°)。
     * 这样「新月」不会把刚过 22.5° 的蛾眉月吞掉，也符合常见的八相划分。
     */
    private fun kindOf(elongation: Double): MoonPhaseKind {
        val index = floor((elongation + 22.5) / 45.0).toInt().mod(8)
        return when (index) {
            0 -> MoonPhaseKind.NEW_MOON
            1 -> MoonPhaseKind.WAXING_CRESCENT
            2 -> MoonPhaseKind.FIRST_QUARTER
            3 -> MoonPhaseKind.WAXING_GIBBOUS
            4 -> MoonPhaseKind.FULL_MOON
            5 -> MoonPhaseKind.WANING_GIBBOUS
            6 -> MoonPhaseKind.LAST_QUARTER
            else -> MoonPhaseKind.WANING_CRESCENT
        }
    }

    /* ============ 月出月落 ============ */

    /**
     * 月出月落时刻（Unix 秒，本地时区）。当日无月出或无月落时对应项为 null
     * （每天最多各一次，但高纬度地区会出现「整日在地平线上/下」）。
     *
     * 做法：以 5 分钟为步长扫当天的本地时间，逐点算月球高度角，
     * 找到由负转正（升起）与由正转负（落下）的区间，再用二分法收敛到分钟级。
     * 步进扫描比解析法更稳：解析法在极区会算出不存在解而需要特判，
     * 扫描法则自然给出「今天没有月出」这个结论。
     */
    private fun moonRiseSet(
        epochSeconds: Long,
        lat: Double,
        lon: Double,
        utcOffsetSeconds: Int
    ): Pair<Long?, Long?> {
        val dayStart = localDayStart(epochSeconds, utcOffsetSeconds)
        val step = 300L
        var rise: Long? = null
        var set: Long? = null

        var prevT = dayStart
        var prevAlt = altitudeAt(prevT, lat, lon)
        var t = dayStart + step
        while (t <= dayStart + 86400L) {
            val alt = altitudeAt(t, lat, lon)
            if (rise == null && prevAlt < 0.0 && alt >= 0.0) {
                rise = bisect(prevT, t, lat, lon, rising = true)
            }
            if (set == null && prevAlt >= 0.0 && alt < 0.0) {
                set = bisect(prevT, t, lat, lon, rising = false)
            }
            prevT = t
            prevAlt = alt
            t += step
        }
        return rise to set
    }

    /** 在 [lo, hi] 之间二分找高度角过零的时刻 */
    private fun bisect(lo: Long, hi: Long, lat: Double, lon: Double, rising: Boolean): Long {
        var a = lo
        var b = hi
        var aAlt = altitudeAt(a, lat, lon)
        // 60 次足够把 5 分钟收敛到秒级
        repeat(40) {
            val mid = (a + b) / 2
            val midAlt = altitudeAt(mid, lat, lon)
            if ((midAlt < 0.0) == (aAlt < 0.0)) {
                a = mid
                aAlt = midAlt
            } else {
                b = mid
            }
        }
        val result = (a + b) / 2
        return result
    }

    /**
     * 月球地平高度角（度）。含地平视差与大气折射修正。
     *
     * 视差：月球离地球很近，地面观测者的视线与地心视线有夹角，最大约 0.95°；
     * 忽略它会让月出算得偏晚约 2 分钟。
     * 折射：地平线上约 0.57°，忽略它同样会偏晚约 2 分钟。
     * 两者方向相反但量级相近，这里都保留。
     */
    internal fun altitudeAt(epochSeconds: Long, lat: Double, lon: Double): Double {
        val jd = epochSeconds / 86400.0 + 2440587.5
        val (ra, dec, parallax) = moonEquatorial(jd)
        val gmst = greenwichMeanSiderealTime(jd)
        // 本地时角
        var hourAngle = (gmst + lon - ra) % 360.0
        if (hourAngle < -180.0) hourAngle += 360.0
        if (hourAngle > 180.0) hourAngle -= 360.0

        val latRad = lat * DEG
        val decRad = dec * DEG
        val haRad = hourAngle * DEG
        val sinAlt = sin(latRad) * sin(decRad) +
            cos(latRad) * cos(decRad) * cos(haRad)
        var alt = asin(sinAlt.coerceIn(-1.0, 1.0)) / DEG

        // 地平视差修正：视高度 = 真高度 - 视差 * cos(高度)
        alt -= parallax * cos(alt * DEG)
        // 大气折射（Bennett 公式的地平附近近似）
        if (alt > -1.0) {
            val r = 1.02 / tan((alt + 10.3 / (alt + 5.11)) * DEG) / 60.0
            alt += r
        }
        return alt
    }

    /* ============ 潮汐 ============ */

    /**
     * 潮汐：当日的高潮/低潮时刻与大潮小潮类型。
     *
     * 模型：以太阴半日分潮（M2，周期 12.42 小时）为主，
     * 相位由「月球过中天时刻」决定 —— 月球过当地子午线时引潮力最大，
     * 高潮出现在过中天后约 1~2 小时（这里取港口迟滞 1.5 小时）。
     * 幅度按月相调制：新月与满月（朔望）时日月引潮力叠加成大潮，
     * 上下弦时互相抵消成小潮。
     *
     * **只给时刻与相对幅度，不给潮高**。真实潮高取决于港湾形状与水深，
     * 那是需要实测调和常数的，任何纯天文模型都算不出。
     */
    private fun tideOf(
        epochSeconds: Long,
        lat: Double,
        lon: Double,
        utcOffsetSeconds: Int,
        elongation: Double
    ): TideInfo {
        val dayStart = localDayStart(epochSeconds, utcOffsetSeconds)
        val step = 300L
        val points = mutableListOf<TidePoint>()
        // 大小潮系数当日视为常量：日月角距一天变化不到 13°，系数变化 < 3%
        val springNeap = springNeapFactor(elongation)

        var prevT = dayStart
        var prevV = tideLevelAt(prevT, lat, lon)
        var prevTrend = 0.0
        var t = dayStart + step
        while (t <= dayStart + 86400L) {
            val v = tideLevelAt(t, lat, lon)
            val trend = v - prevV
            // 趋势变号即为极值点（高潮或低潮）
            if (prevTrend != 0.0 && (trend > 0.0) != (prevTrend > 0.0)) {
                val peak = (prevT - step / 2)
                val isHigh = prevTrend > 0.0
                points += TidePoint(
                    at = peak,
                    // 相对幅度 0~1：按月相调制，大潮接近 1，小潮接近 0.4
                    strength = (if (isHigh) 1.0 else -1.0) * (0.4 + 0.6 * springNeap)
                )
            }
            prevTrend = trend
            prevT = t
            prevV = v
            t += step
        }

        return TideInfo(
            points = points.take(6),
            springNeap = springNeap
        )
    }

    /**
     * 大小潮系数 0~1：1 为大潮（朔望），0 为小潮（上下弦）。
     *
     * 用**日月角距的两倍**做余弦，而不是月龄：
     * 月龄是角距的线性换算，cos(2π × 月龄/朔望月) 在新月（角距 0°）为 +1、
     * 在满月（角距 180°）为 -1 —— 满月会被算成小潮，这正是第一版写错的地方，
     * 由单测「朔望为大潮上下弦为小潮」抓到。
     * 改用 cos(2 × 角距) 后：0° 与 180° 同为 +1（大潮），90° 与 270° 同为 -1（小潮）。
     *
     * @param elongation 日月角距（度，0~360），由 [moonPhaseAt] 给出
     */
    private fun springNeapFactor(elongation: Double): Double {
        val c = cos(2.0 * elongation * DEG)
        return ((c + 1.0) / 2.0).coerceIn(0.0, 1.0)
    }

    /**
     * 潮位相对值（-1~1 的余弦）：相位由月球时角决定。
     *
     * 月球时角每小时转约 14.49°，半日潮周期 12.42 小时，
     * 所以「时角 × 2」正好对应一个潮周期：时角 0（月球过中天）时为高潮相位。
     * 再减去一个固定的高潮间隙（取 1.5 小时 = 22.5° 时角）——
     * 真实高潮出现在过中天之后，因为海水有惯性。
     */
    private fun tideLevelAt(epochSeconds: Long, lat: Double, lon: Double): Double {
        val jd = epochSeconds / 86400.0 + 2440587.5
        val (ra, _, _) = moonEquatorial(jd)
        val gmst = greenwichMeanSiderealTime(jd)
        var hourAngle = (gmst + lon - ra) % 360.0
        if (hourAngle < 0) hourAngle += 360.0
        val phase = 2.0 * (hourAngle - TIDE_LAG_DEGREES) * DEG
        return cos(phase)
    }

    /* ============ 天文基础量 ============ */

    /** 太阳视黄经（度）。低精度式，误差约 0.01°，对月相足够 */
    private fun sunApparentLongitude(jd: Double): Double {
        val t = (jd - 2451545.0) / 36525.0
        val l0 = 280.46646 + 36000.76983 * t
        val m = 357.52911 + 35999.05029 * t
        val c = (1.914602 - 0.004817 * t) * sin(m * DEG) +
            0.019993 * sin(2.0 * m * DEG)
        val trueLon = l0 + c
        // 减去章动与光行差（约 0.0057°）
        return trueLon - 0.00569 - 0.00478 * sin(125.04 - 1934.136 * t)
    }

    /** 月球视黄经（度）。Meeus 简化式的主要项，误差约 0.3°，照明比误差 < 1% */
    private fun moonApparentLongitude(jd: Double): Double {
        val t = (jd - 2451545.0) / 36525.0
        val lp = 218.3164477 + 481267.88123421 * t
        val d = 297.8501921 + 445267.1114034 * t
        val m = 357.5291092 + 35999.0502909 * t
        val mp = 134.9633964 + 477198.8675055 * t
        val f = 93.2720950 + 483202.0175233 * t

        val lon = lp +
            6.288774 * sin(mp * DEG) +
            1.274027 * sin((2.0 * d - mp) * DEG) +
            0.658314 * sin(2.0 * d * DEG) +
            0.213618 * sin(2.0 * mp * DEG) -
            0.185116 * sin(m * DEG) -
            0.114332 * sin(2.0 * f * DEG) +
            0.058793 * sin((2.0 * d - 2.0 * mp) * DEG) +
            0.057066 * sin((2.0 * d - m - mp) * DEG) +
            0.053322 * sin((2.0 * d + mp) * DEG) +
            0.045758 * sin((2.0 * d - m) * DEG)
        return lon
    }

    /**
     * 月球赤经（度）、赤纬（度）、地平视差（度）。
     *
     * 赤经赤纬由黄经黄纬换算而来，黄纬取主要项（最大约 5.1°），
     * 忽略它会让月出月落时刻偏差十几分钟 —— 这在「月亮几点出来」上是明显的。
     */
    private fun moonEquatorial(jd: Double): Triple<Double, Double, Double> {
        val t = (jd - 2451545.0) / 36525.0
        val lp = 218.3164477 + 481267.88123421 * t
        val d = 297.8501921 + 445267.1114034 * t
        val m = 357.5291092 + 35999.0502909 * t
        val mp = 134.9633964 + 477198.8675055 * t
        val f = 93.2720950 + 483202.0175233 * t

        val lon = lp +
            6.288774 * sin(mp * DEG) +
            1.274027 * sin((2.0 * d - mp) * DEG) +
            0.658314 * sin(2.0 * d * DEG) +
            0.213618 * sin(2.0 * mp * DEG) -
            0.185116 * sin(m * DEG) -
            0.114332 * sin(2.0 * f * DEG) +
            0.058793 * sin((2.0 * d - 2.0 * mp) * DEG) +
            0.057066 * sin((2.0 * d - m - mp) * DEG) +
            0.053322 * sin((2.0 * d + mp) * DEG) +
            0.045758 * sin((2.0 * d - m) * DEG)

        val lat = 5.128122 * sin(f * DEG) +
            0.280602 * sin((mp + f) * DEG) +
            0.277693 * sin((mp - f) * DEG) +
            0.173237 * sin((2.0 * d - f) * DEG)

        // 地平视差：平均 0.9507°，随月地距离变化
        val parallax = 0.9507 +
            0.0518 * cos(mp * DEG) +
            0.0095 * cos((2.0 * d - mp) * DEG) +
            0.0078 * cos(2.0 * d * DEG)

        // 黄道坐标 → 赤道坐标。取黄赤交角 23.439°
        val eps = 23.439291 * DEG
        val lonRad = lon * DEG
        val latRad = lat * DEG
        val ra = atan2(
            sin(lonRad) * cos(eps) - tan(latRad) * sin(eps),
            cos(lonRad)
        ) / DEG
        val dec = asin(
            (sin(latRad) * cos(eps) + cos(latRad) * sin(eps) * sin(lonRad))
                .coerceIn(-1.0, 1.0)
        ) / DEG

        return Triple(if (ra < 0) ra + 360.0 else ra, dec, parallax)
    }

    /** 格林尼治平恒星时（度） */
    private fun greenwichMeanSiderealTime(jd: Double): Double {
        val t = (jd - 2451545.0) / 36525.0
        var gmst = 280.46061837 + 360.98564736629 * (jd - 2451545.0) +
            0.000387933 * t * t
        gmst %= 360.0
        if (gmst < 0) gmst += 360.0
        return gmst
    }

    /** 本地当天的 0 点（Unix 秒） */
    private fun localDayStart(epochSeconds: Long, utcOffsetSeconds: Int): Long {
        val local = epochSeconds + utcOffsetSeconds
        val startLocal = local - ((local % 86400L) + 86400L) % 86400L
        return startLocal - utcOffsetSeconds
    }

    /** 月相中间结果 */
    internal data class MoonPhase(
        val illumination: Double,
        val ageDays: Double,
        /** 日月角距（度，0~360）：新月 0、满月 180。潮汐的大小潮系数要用它 */
        val elongation: Double,
        val kind: MoonPhaseKind
    )

    /** 调试/单测用：把 Unix 秒转成「本地时区的 HH:mm」 */
    internal fun formatLocalTime(epochSeconds: Long, utcOffsetSeconds: Int): String {
        val local = epochSeconds + utcOffsetSeconds
        val minutesOfDay = (((local % 86400L) + 86400L) % 86400L) / 60L
        val h = (minutesOfDay / 60).toInt()
        val m = (minutesOfDay % 60).toInt()
        return "${if (h < 10) "0$h" else "$h"}:${if (m < 10) "0$m" else "$m"}"
    }
}
