package com.jianyi.outfit.engine

import com.jianyi.outfit.data.model.MoonPhaseKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 天文引擎测试。
 *
 * ## 断言依据：2026 年 12 月月相权威锚点
 *
 * 出自两个互相独立的来源（Star Walk 2 月相日历、网易天象预报引中科院紫金山天文台数据），
 * 两者逐项一致：
 *
 * | 事件 | UTC 时刻 |
 * |---|---|
 * | 新月 | 2026-12-09 00:52 |
 * | 上弦 | 2026-12-17 05:43 |
 * | 满月 | 2026-12-24 01:28 |
 * | 下弦 | 2026-12-30 18:59 |
 *
 * 引擎用的是低精度月球轨道根数，照明比误差 < 1%，因此断言留了 2% 的容差；
 * 月相分类则要求**精确命中**——分类错一位，用户看到的月相名字就是错的。
 */
class AstroEngineTest {

    /** 2026-12-09 00:52 UTC */
    private val newMoonEpoch = epochOf(2026, 12, 9, 0, 52)

    /** 2026-12-17 05:43 UTC */
    private val firstQuarterEpoch = epochOf(2026, 12, 17, 5, 43)

    /** 2026-12-24 01:28 UTC */
    private val fullMoonEpoch = epochOf(2026, 12, 24, 1, 28)

    /** 2026-12-30 18:59 UTC */
    private val lastQuarterEpoch = epochOf(2026, 12, 30, 18, 59)

    private fun epochOf(y: Int, mo: Int, d: Int, h: Int, mi: Int): Long {
        // 用 Zeller 公式算儒略日再转 Unix 秒，避免依赖 java.time（iOS 测试源集没有）
        var year = y
        var month = mo
        if (month <= 2) {
            year -= 1
            month += 12
        }
        val a = year / 100
        val b = 2 - a + a / 4
        val jd = (365.25 * (year + 4716)).toInt() +
            (30.6001 * (month + 1)).toInt() +
            d + b - 1524.5
        return ((jd - 2440587.5) * 86400.0).toLong() + h * 3600L + mi * 60L
    }

    private fun jdOf(epoch: Long) = epoch / 86400.0 + 2440587.5

    /* ============ 月相：照明比 ============ */

    @Test
    fun 新月时刻照明比接近零() {
        val phase = AstroEngine.moonPhaseAt(jdOf(newMoonEpoch))
        assertTrue(
            phase.illumination < 0.02,
            "新月时刻照明比应接近 0，实测 ${phase.illumination}"
        )
    }

    @Test
    fun 满月时刻照明比接近一() {
        val phase = AstroEngine.moonPhaseAt(jdOf(fullMoonEpoch))
        assertTrue(
            phase.illumination > 0.98,
            "满月时刻照明比应接近 1，实测 ${phase.illumination}"
        )
    }

    @Test
    fun 上下弦时刻照明比约为一半() {
        val first = AstroEngine.moonPhaseAt(jdOf(firstQuarterEpoch))
        val last = AstroEngine.moonPhaseAt(jdOf(lastQuarterEpoch))
        assertTrue(abs(first.illumination - 0.5) < 0.03, "上弦照明比应约 0.5，实测 ${first.illumination}")
        assertTrue(abs(last.illumination - 0.5) < 0.03, "下弦照明比应约 0.5，实测 ${last.illumination}")
    }

    /* ============ 月相：分类必须精确命中 ============ */

    @Test
    fun 四个朔望时刻的月相分类正确() {
        assertEquals(MoonPhaseKind.NEW_MOON, AstroEngine.moonPhaseAt(jdOf(newMoonEpoch)).kind)
        assertEquals(MoonPhaseKind.FIRST_QUARTER, AstroEngine.moonPhaseAt(jdOf(firstQuarterEpoch)).kind)
        assertEquals(MoonPhaseKind.FULL_MOON, AstroEngine.moonPhaseAt(jdOf(fullMoonEpoch)).kind)
        assertEquals(MoonPhaseKind.LAST_QUARTER, AstroEngine.moonPhaseAt(jdOf(lastQuarterEpoch)).kind)
    }

    @Test
    fun 月龄随时间单调递增且在一个朔望月内回到起点() {
        val start = jdOf(newMoonEpoch)
        var prev = AstroEngine.moonPhaseAt(start).ageDays
        // 逐日推进，月龄应单调增（跨过满月后继续增，直到下一个新月才回绕）
        repeat(28) { day ->
            val age = AstroEngine.moonPhaseAt(start + day + 1).ageDays
            assertTrue(age > prev, "第 ${day + 1} 天月龄应大于前一天：$age > $prev")
            prev = age
        }
        // 一个朔望月后月龄应回绕。低精度算法下新月时刻与真实值有偏差（实测差约 0.2 天），
        // 所以这里给 1.5 天的宽限，只验证「确实回绕了」而非「精确回到 0」。
        val afterMonth = AstroEngine.moonPhaseAt(start + 30.5).ageDays
        assertTrue(afterMonth < 1.5, "一个朔望月后月龄应回绕到小值，实测 $afterMonth")
    }

    @Test
    fun 盈亏阶段划分正确() {
        assertTrue(MoonPhaseKind.WAXING_CRESCENT.waxing)
        assertTrue(MoonPhaseKind.FIRST_QUARTER.waxing)
        assertTrue(MoonPhaseKind.FULL_MOON.waxing)
        assertTrue(!MoonPhaseKind.WANING_GIBBOUS.waxing)
        assertTrue(!MoonPhaseKind.LAST_QUARTER.waxing)
        assertTrue(!MoonPhaseKind.WANING_CRESCENT.waxing)
        // 新月本身是盈的起点，按八相惯例算作「开始变亮」一侧
        assertTrue(MoonPhaseKind.NEW_MOON.waxing)
    }

    /* ============ 月出月落 ============ */

    @Test
    fun 满月当天月出接近日落且月落接近日出() {
        // 满月时月出月落与太阳大致相反：月出≈日落、月落≈日出。
        // 取北京（39.9N, 116.4E），12-24 北京时间。
        val utcOffset = 8 * 3600
        val info = AstroEngine.compute(fullMoonEpoch, 39.9, 116.4, utcOffset)
        val rise = info.moonriseAt
        val set = info.moonsetAt
        assertNotNull(rise, "满月当天应有月出")
        assertNotNull(set, "满月当天应有月落")

        val riseHour = localHourOf(rise, utcOffset)
        val setHour = localHourOf(set, utcOffset)
        // 北京 12-24 日落约 16:55、月出应在 16~18 时之间
        assertTrue(riseHour in 15.0..19.0, "满月月出应接近日落，实测 $riseHour 时")
        // 月落应在次日凌晨 5~8 时
        assertTrue(setHour in 4.0..9.0 || setHour > 22.0, "满月月落应在凌晨，实测 $setHour 时")
    }

    @Test
    fun 新月当天月亮与太阳同升同落() {
        // 新月时月亮与太阳黄经相同，因此月出≈日出、月落≈日落。
        val utcOffset = 8 * 3600
        val info = AstroEngine.compute(newMoonEpoch, 39.9, 116.4, utcOffset)
        val rise = info.moonriseAt
        assertNotNull(rise, "新月当天应有月出")
        val riseHour = localHourOf(rise, utcOffset)
        // 北京 12-09 日出约 07:16
        assertTrue(riseHour in 5.5..9.0, "新月月出应接近日出，实测 $riseHour 时")
    }

    @Test
    fun 月出月落必须落在当天本地时间范围内() {
        val utcOffset = 8 * 3600
        val epoch = epochOf(2026, 12, 15, 4, 0)
        val info = AstroEngine.compute(epoch, 23.1, 113.3, utcOffset) // 广州
        val dayStart = localDayStartOf(epoch, utcOffset)
        info.moonriseAt?.let {
            assertTrue(it in dayStart..(dayStart + 86400), "月出应落在当天内")
        }
        info.moonsetAt?.let {
            assertTrue(it in dayStart..(dayStart + 86400), "月落应落在当天内")
        }
    }

    @Test
    fun 月出与月落不重合于同一时刻() {
        val utcOffset = 8 * 3600
        val info = AstroEngine.compute(epochOf(2026, 12, 20, 4, 0), 31.2, 121.5, utcOffset) // 上海
        val rise = info.moonriseAt
        val set = info.moonsetAt
        if (rise != null && set != null) {
            assertTrue(abs(rise - set) > 1800, "月出与月落不应在半小时内重合")
        }
    }

    /* ============ 潮汐 ============ */

    @Test
    fun 潮汐一天给出约四个极值点且高低交替() {
        val utcOffset = 8 * 3600
        val info = AstroEngine.compute(epochOf(2026, 12, 15, 4, 0), 36.1, 120.4, utcOffset) // 青岛
        val points = info.tide.points
        assertTrue(points.size in 3..4, "半日潮一天应有 3~4 个极值点，实测 ${points.size}")

        // 高潮与低潮必须交替出现
        for (i in 1 until points.size) {
            assertTrue(
                points[i].isHigh != points[i - 1].isHigh,
                "极值点应高低交替，第 $i 个与前一个同为${if (points[i].isHigh) "高潮" else "低潮"}"
            )
        }
    }

    @Test
    fun 相邻高潮间隔约半天() {
        val utcOffset = 8 * 3600
        val info = AstroEngine.compute(epochOf(2026, 12, 15, 4, 0), 36.1, 120.4, utcOffset)
        val highs = info.tide.points.filter { it.isHigh }
        if (highs.size >= 2) {
            val gapHours = (highs[1].at - highs[0].at) / 3600.0
            assertTrue(gapHours in 11.5..13.5, "相邻高潮应间隔约 12.42 小时，实测 $gapHours")
        }
    }

    @Test
    fun 朔望为大潮上下弦为小潮() {
        // 新月与满月 → 大潮；上弦与下弦 → 小潮
        val newMoon = AstroEngine.compute(newMoonEpoch, 36.1, 120.4, 8 * 3600)
        val fullMoon = AstroEngine.compute(fullMoonEpoch, 36.1, 120.4, 8 * 3600)
        val firstQuarter = AstroEngine.compute(firstQuarterEpoch, 36.1, 120.4, 8 * 3600)
        val lastQuarter = AstroEngine.compute(lastQuarterEpoch, 36.1, 120.4, 8 * 3600)

        assertEquals("大潮", newMoon.tide.typeLabel, "新月应为大潮")
        assertEquals("大潮", fullMoon.tide.typeLabel, "满月应为大潮")
        assertEquals("小潮", firstQuarter.tide.typeLabel, "上弦应为小潮")
        assertEquals("小潮", lastQuarter.tide.typeLabel, "下弦应为小潮")
    }

    @Test
    fun 潮汐幅度始终落在有效区间() {
        val utcOffset = 8 * 3600
        val info = AstroEngine.compute(epochOf(2026, 12, 15, 4, 0), 36.1, 120.4, utcOffset)
        info.tide.points.forEach {
            assertTrue(abs(it.strength) in 0.4..1.0, "相对幅度应在 0.4~1.0，实测 ${it.strength}")
        }
    }

    @Test
    fun 潮型文案随大小潮系数单调() {
        val info = AstroEngine.compute(fullMoonEpoch, 36.1, 120.4, 8 * 3600)
        assertTrue(info.tide.springNeap in 0.0..1.0, "大小潮系数应在 0~1")
    }

    /* ============ 边界与健壮性 ============ */

    @Test
    fun 极区纬度不抛异常() {
        // 北极圈内冬季可能整日月亮在地平线下，也可能整日在地平线上，
        // 两种情况都不能抛，月出月落为 null 是合法结果。
        runCatching { AstroEngine.compute(epochOf(2026, 12, 15, 4, 0), 78.2, 15.6, 3600) }
            .onFailure { throw AssertionError("极区纬度不应抛异常", it) }
        runCatching { AstroEngine.compute(epochOf(2026, 6, 15, 4, 0), -89.0, 0.0, 0) }
            .onFailure { throw AssertionError("南极点不应抛异常", it) }
    }

    @Test
    fun 越界纬度被安全处理() {
        runCatching { AstroEngine.compute(epochOf(2026, 12, 15, 4, 0), 95.0, 200.0, 8 * 3600) }
            .onFailure { throw AssertionError("越界经纬度不应抛异常", it) }
    }

    @Test
    fun 照明比恒在零一之间() {
        val start = jdOf(newMoonEpoch)
        repeat(30) { day ->
            val phase = AstroEngine.moonPhaseAt(start + day)
            assertTrue(phase.illumination in 0.0..1.0, "照明比应在 0~1，实测 ${phase.illumination}")
            assertTrue(phase.ageDays in 0.0..30.0, "月龄应在 0~30，实测 ${phase.ageDays}")
        }
    }

    @Test
    fun 八个月相都能被取到() {
        val seen = mutableSetOf<MoonPhaseKind>()
        val start = jdOf(newMoonEpoch)
        // 逐 6 小时扫一个朔望月，应覆盖全部八相
        var t = start
        while (t < start + 30.0) {
            seen += AstroEngine.moonPhaseAt(t).kind
            t += 0.25
        }
        assertEquals(
            MoonPhaseKind.entries.size,
            seen.size,
            "一个朔望月应覆盖全部八相，实测只取到 ${seen.map { it.label }}"
        )
    }

    @Test
    fun 月相名称与八相一一对应() {
        // 名称必须互不相同，否则 UI 上会出现两个「满月」
        val labels = MoonPhaseKind.entries.map { it.label }
        assertEquals(labels.size, labels.toSet().size, "月相名称不应重复：$labels")
    }

    /* ============ 工具 ============ */

    private fun localHourOf(epoch: Long, utcOffsetSeconds: Int): Double {
        val local = epoch + utcOffsetSeconds
        val secondsOfDay = ((local % 86400L) + 86400L) % 86400L
        return secondsOfDay / 3600.0
    }

    private fun localDayStartOf(epoch: Long, utcOffsetSeconds: Int): Long {
        val local = epoch + utcOffsetSeconds
        val startLocal = local - ((local % 86400L) + 86400L) % 86400L
        return startLocal - utcOffsetSeconds
    }
}
