package com.jianyi.outfit.data.remote

import com.jianyi.outfit.data.model.HourlyPoint
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 逐小时解析测试。
 *
 * ## 夹具来源
 * [HOURLY_FIXTURE_JSON] 是 2026-12-09 对
 * `tqyb.php?sheng=广东&place=广州&day=7&hourtype=1` 的**真实响应**（裁掉无关字段）。
 * 用真实数据而不是手写假数据：跨天拼接与去重的坑只有真实形状才会暴露。
 *
 * 实测要点（都写进断言）：
 * - `hourtime` = "2026-12-09 14:00:31"
 * - hour1 钟点序列 = 17/20/23/02/05/08/11/14 —— **跨过午夜**
 * - hour2..hour7 各自 08:00 → 次日 05:00，与 hour1 在 08/11/14 处重叠
 * - 数值全带单位：`18.8℃`、`92.3%`、`1011.4hPa`、`2.9m/s`、`0.4mm`/`无降水`
 * - `天气` 在 hour7 有 2 处为 null
 */
class HourlyParserTest {

    private val fixture: WeatherResponse by lazy {
        weatherJson.decodeFromString(WeatherResponse.serializer(), HOURLY_FIXTURE_JSON)
    }

    private val utcOffset = 8 * 3600

    /* ============ 基本形状 ============ */

    @Test
    fun 能解析出逐小时数据() {
        val forecast = HourlyParser.parse(fixture, utcOffset)
        assertTrue(forecast.points.isNotEmpty(), "应解析出数据点")
        assertTrue(forecast.points.size >= 40, "7 天 × 8 组去重后应不少于 40 点，实测 ${forecast.points.size}")
    }

    @Test
    fun 时间轴严格升序且无重复() {
        val points = HourlyParser.parse(fixture, utcOffset).points
        for (i in 1 until points.size) {
            assertTrue(
                points[i].at > points[i - 1].at,
                "时间应严格升序：第 $i 个 ${points[i].at} 不大于前一个 ${points[i - 1].at}"
            )
        }
    }

    @Test
    fun 相邻点间隔为三小时() {
        val points = HourlyParser.parse(fixture, utcOffset).points
        for (i in 1 until points.size) {
            val gapHours = (points[i].at - points[i - 1].at) / 3600.0
            assertTrue(abs(gapHours - 3.0) < 0.01, "相邻点应间隔 3 小时，实测 $gapHours")
        }
    }

    /* ============ 跨天拼接 ============ */

    @Test
    fun 第一组钟点序列跨午夜后落在次日() {
        val points = HourlyParser.parse(fixture, utcOffset).points
        val first = points.first()
        // 基准 14:00，首项应是当天 17:00
        assertEquals(17, localHourOf(first.at), "首项钟点应为 17 时")
        assertEquals(9, localDayOf(first.at), "首项应落在 12-09")
        // 序列里应同时存在当天 23 时与次日 2 时，且次日在前者之后
        val hour23 = points.firstOrNull { localHourOf(it.at) == 23 && localDayOf(it.at) == 9 }
        val hour02Next = points.firstOrNull { localHourOf(it.at) == 2 && localDayOf(it.at) == 10 }
        assertNotNull(hour23, "应存在 12-09 23 时")
        assertNotNull(hour02Next, "应存在 12-10 02 时（跨午夜）")
        assertTrue(hour02Next.at > hour23.at, "次日 02 时应晚于当天 23 时")
    }

    @Test
    fun 时间跨度覆盖五天以上() {
        val points = HourlyParser.parse(fixture, utcOffset).points
        val spanDays = (points.last().at - points.first().at) / 86400.0
        assertTrue(spanDays > 5.0, "7 组数据应覆盖 5 天以上，实测 $spanDays 天")
    }

    /* ============ 去单位 ============ */

    @Test
    fun 数值去掉单位后落在合理区间() {
        val points = HourlyParser.parse(fixture, utcOffset).points
        points.forEach { p ->
            assertTrue(p.temperatureC in -50.0..60.0, "气温应在合理区间，实测 ${p.temperatureC}")
            p.humidity?.let { assertTrue(it in 0..100, "湿度应在 0~100，实测 $it") }
            p.pressureHpa?.let { assertTrue(it in 850..1080, "气压应在合理区间，实测 $it") }
            p.cloudCover?.let { assertTrue(it in 0..100, "云量应在 0~100，实测 $it") }
            p.windSpeedMs?.let { assertTrue(it in 0.0..60.0, "风速应在合理区间，实测 $it") }
        }
    }

    @Test
    fun 首项数值与原始响应逐字对应() {
        // 夹具 hour1[0]：气温 18.8℃、湿度 92.3%、气压 1011.4hPa、风速 2.9m/s、云量 53.1%
        val first = HourlyParser.parse(fixture, utcOffset).points.first()
        assertEquals(18.8, first.temperatureC, 0.01, "气温应为 18.8")
        assertEquals(92, first.humidity, "湿度 92.3% 应四舍五入为 92")
        assertEquals(1011, first.pressureHpa, "气压 1011.4hPa 应四舍五入为 1011")
        assertEquals(2.9, first.windSpeedMs!!, 0.01, "风速应为 2.9")
        assertEquals(53, first.cloudCover, "云量 53.1% 应四舍五入为 53")
    }

    /* ============ 缺字段容错 ============ */

    @Test
    fun 天气字段缺失时填未知而不是崩溃() {
        val points = HourlyParser.parse(fixture, utcOffset).points
        // 夹具里 hour7 有 2 处天气为 null
        assertTrue(
            points.any { it.condition == "未知" },
            "天气缺失的点应标记为「未知」"
        )
        assertTrue(
            points.none { it.condition.isBlank() },
            "不应出现空白的天气文字"
        )
    }

    @Test
    fun 无逐小时数据时返回空序列() {
        val empty = WeatherResponse(code = 200)
        val forecast = HourlyParser.parse(empty, utcOffset)
        assertTrue(forecast.isEmpty, "没有 hour1..hour7 时应返回空序列")
    }

    @Test
    fun 基准时刻缺失时返回空序列而不是错时间() {
        val noBase = fixture.copy(hourtime = null)
        val forecast = HourlyParser.parse(noBase, utcOffset)
        assertTrue(forecast.isEmpty, "基准时刻缺失时宁可不给数据也不给错时间")
    }

    @Test
    fun 基准时刻格式非法时返回空序列() {
        listOf("", "乱码", "2026-13-45 99:99:99", "2026-12-09").forEach { bad ->
            val forecast = HourlyParser.parse(fixture.copy(hourtime = bad), utcOffset)
            assertTrue(forecast.isEmpty, "基准时刻「$bad」非法时应返回空序列")
        }
    }

    @Test
    fun 钟点格式非法的那一项被跳过() {
        val broken = onlyFirstGroup(
            HourlyItem(time = "乱码", temperature = "18.8℃"),
            HourlyItem(time = "17:00", temperature = "18.8℃")
        )
        val points = HourlyParser.parse(broken, utcOffset).points
        assertEquals(1, points.size, "钟点非法的项应被跳过，只留合法项")
    }

    @Test
    fun 气温缺失的那一项被跳过() {
        val broken = onlyFirstGroup(
            HourlyItem(time = "17:00", temperature = null),
            HourlyItem(time = "20:00", temperature = "18.8℃")
        )
        val points = HourlyParser.parse(broken, utcOffset).points
        assertEquals(1, points.size, "气温缺失的项应被跳过")
    }

    /** 只保留 hour1 的响应，其余组清空 —— 避免其它组的数据干扰「跳过非法项」的计数 */
    private fun onlyFirstGroup(vararg items: HourlyItem) = WeatherResponse(
        code = 200,
        hourtime = fixture.hourtime,
        hour1 = items.toList()
    )

    /* ============ 时区 ============ */

    @Test
    fun 时区偏移把本地钟点换算成正确的绝对时间() {
        // 夹具钟点是**本地时间**：基准 14:00、首项 17:00。
        // 东八区下首项应是 12-09 17:00 CST = 09:00 UTC。
        val east8 = HourlyParser.parse(fixture, 8 * 3600).points.first()
        assertEquals(17, localHourOf(east8.at, 8 * 3600), "东八区本地钟点应为 17 时")

        val sameLocalAsUtc = HourlyParser.parse(fixture, 0).points.first()
        assertEquals(17, localHourOf(sameLocalAsUtc.at, 0), "零时区本地钟点同样应为 17 时")
        // 同一本地钟点，东八区先到：本地 17:00 CST = 09:00 UTC，而本地 17:00 UTC 就是 17:00 UTC，
        // 所以东八区的绝对时间**早** 8 小时。
        assertEquals(-8 * 3600L, east8.at - sameLocalAsUtc.at, "东八区绝对时间应早 8 小时")
    }

    @Test
    fun 取前八点用于曲线时按时间顺序() {
        val forecast = HourlyParser.parse(fixture, utcOffset)
        val now = forecast.points.first().at
        val slice = forecast.fromNow(now, count = 8)
        assertEquals(8, slice.size, "应能取出 8 个点")
        assertEquals(now, slice.first().at, "首项应是当前时刻之后最近的一点")
    }

    /* ============ 工具 ============ */

    private fun localHourOf(epoch: Long, offsetSeconds: Int = utcOffset): Int {
        val local = epoch + offsetSeconds
        return ((((local % 86400L) + 86400L) % 86400L) / 3600L).toInt()
    }

    private fun localDayOf(epoch: Long): Int {
        // 2026-12-09 的本地零点
        val base = HourlyParser.parse(fixture, utcOffset).points.first().at
        val baseLocal = base + utcOffset
        val baseDayStart = baseLocal - (((baseLocal % 86400L) + 86400L) % 86400L)
        val local = epoch + utcOffset
        val dayStart = local - (((local % 86400L) + 86400L) % 86400L)
        return 9 + ((dayStart - baseDayStart) / 86400L).toInt()
    }
}
