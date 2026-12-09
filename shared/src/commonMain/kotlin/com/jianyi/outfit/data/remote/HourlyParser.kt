package com.jianyi.outfit.data.remote

import com.jianyi.outfit.data.model.HourlyForecast
import com.jianyi.outfit.data.model.HourlyPoint
import kotlin.math.roundToInt

/**
 * 逐 3 小时预报解析器。
 *
 * 接口给的是「中文键 + 带单位字符串 + 只有钟点没有日期」的原始形态，
 * 这里把它变成能直接画曲线的时间轴。三件事必须做对：
 *
 * 1. **去单位**：气温 "18.8℃" → 18.8；降水 "无降水" → 0。
 * 2. **拼日期**：钟点 "17:00" 要靠 [WeatherResponse.hourtime] 基准时刻推算成绝对时间，
 *    并且必须处理跨午夜（hour1 实测是 17:00 → 次日 14:00）。
 * 3. **去重排序**：hour1..hour7 相邻数组的时间有重叠，直接拼会出现重复点。
 *
 * 纯函数、无平台依赖，可直接单测（见 HourlyParserTest）。
 */
object HourlyParser {

    /**
     * @param response 地址端点带 `hourtype=1` 的响应
     * @param utcOffsetSeconds 本地时区偏移（东八区 28800），用于把本地钟点换成 Unix 秒
     * @return 按时间升序、去重后的预报；接口没给逐小时数据时返回空序列
     */
    fun parse(
        response: WeatherResponse,
        utcOffsetSeconds: Int
    ): HourlyForecast {
        val groups = listOfNotNull(
            response.hour1, response.hour2, response.hour3, response.hour4,
            response.hour5, response.hour6, response.hour7
        )
        if (groups.isEmpty()) return HourlyForecast(emptyList())

        // 基准时刻缺失时无法拼日期，宁可不给数据也不给错时间
        val base = parseBaseEpoch(response.hourtime, utcOffsetSeconds)
            ?: return HourlyForecast(emptyList())

        val byTime = LinkedHashMap<Long, HourlyPoint>()
        groups.forEachIndexed { index, group ->
            // 实测（基准 2026-12-09 14:00）：hour1 覆盖 12-09 17:00 → 12-10 14:00，
            // hour2..hour7 各自从当天 08:00 到次日 05:00，且整体逐组 +1 天。
            // 所以第 N 组的起始日偏移 = N - 1；组内钟点回退（跨午夜）再 +1 天。
            var dayOffset = index * 86400L
            var prevHour = -1
            for (item in group) {
                val hour = hourOf(item.time) ?: continue
                if (prevHour >= 0 && hour < prevHour) dayOffset += 86400L
                prevHour = hour

                val temperature = numberOf(item.temperature) ?: continue
                val at = resolveEpoch(base, hour, dayOffset, utcOffsetSeconds)
                // 先到先得：相邻组在交界处取值实测一致，保留先到的即可
                if (byTime.containsKey(at)) continue
                byTime[at] = HourlyPoint(
                    at = at,
                    temperatureC = temperature,
                    condition = item.weather?.takeIf { it.isNotBlank() } ?: "未知",
                    pressureHpa = numberOf(item.pressure)?.roundToInt(),
                    humidity = numberOf(item.humidity)?.roundToInt(),
                    cloudCover = numberOf(item.cloudCover)?.roundToInt(),
                    windSpeedMs = numberOf(item.windSpeed),
                    windDirectionDeg = null, // 地址端点只给文字风向，没有角度
                    visibilityM = null        // 地址端点不给能见度
                )
            }
        }
        return HourlyForecast(byTime.entries.sortedBy { it.key }.map { it.value })
    }

    /**
     * 把钟点（小时数）加上已推算出的天数偏移，解析成绝对时间。
     *
     * @param dayOffset 从基准日零点起往后推的天数（组内跨午夜时累加）
     */
    private fun resolveEpoch(
        base: Long,
        hour: Int,
        dayOffset: Long,
        utcOffsetSeconds: Int
    ): Long {
        val baseLocal = base + utcOffsetSeconds
        val dayStartLocal = baseLocal - (((baseLocal % 86400L) + 86400L) % 86400L)
        return dayStartLocal + dayOffset + hour * 3600L - utcOffsetSeconds
    }

    /** 从 "17:00" 取小时数；格式不对返回 null */
    private fun hourOf(time: String?): Int? {
        val text = time?.trim() ?: return null
        val colon = text.indexOf(':')
        if (colon <= 0) return null
        return text.substring(0, colon).toIntOrNull()?.takeIf { it in 0..23 }
    }

    /**
     * 解析基准时刻 "2026-12-09 14:00:31"（本地时间）为 Unix 秒。
     *
     * 不依赖 java.time（iOS 测试源集没有），自己按天数算。
     */
    private fun parseBaseEpoch(text: String?, utcOffsetSeconds: Int): Long? {
        val raw = text?.trim() ?: return null
        val parts = raw.split(' ')
        if (parts.size < 2) return null
        val dateParts = parts[0].split('-')
        val timeParts = parts[1].split(':')
        if (dateParts.size != 3 || timeParts.size < 2) return null
        val year = dateParts[0].toIntOrNull() ?: return null
        val month = dateParts[1].toIntOrNull() ?: return null
        val day = dateParts[2].toIntOrNull() ?: return null
        val hour = timeParts[0].toIntOrNull() ?: return null
        val minute = timeParts[1].toIntOrNull() ?: return null
        if (month !in 1..12 || day !in 1..31 || hour !in 0..23 || minute !in 0..59) return null

        val days = daysFromCivil(year, month, day)
        return days * 86400L + hour * 3600L + minute * 60L - utcOffsetSeconds
    }

    /**
     * 距 1970-01-01 的天数（Howard Hinnant 的 civil-from-days 逆算法）。
     *
     * 用整数运算避开浮点与时区库，iOS 与 Android 结果逐位一致。
     */
    private fun daysFromCivil(y: Int, m: Int, d: Int): Long {
        val year = if (m <= 2) y - 1 else y
        val era = (if (year >= 0) year else year - 399) / 400
        val yoe = year - era * 400
        val doy = (153 * (if (m > 2) m - 3 else m + 9) + 2) / 5 + d - 1
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        return era.toLong() * 146097L + doe.toLong() - 719468L
    }

    /**
     * 从带单位的字符串里取数值：'18.8℃' → 18.8，'92.3%' → 92.3，
     * '1011.4hPa' → 1011.4，'无降水' → 0。
     *
     * 前导符号与小数点保留，其余非数字字符一律丢弃后转 Double。
     * 整串没有数字时返回 null（如 "无降水" 之外的纯文字）。
     */
    private fun numberOf(raw: String?): Double? {
        val text = raw?.trim() ?: return null
        if (text.isEmpty()) return null
        // 「无降水」等纯文字：约定为 0，只有降水用得到，但其它字段出现纯文字时不该当 0
        if (text == "无降水") return 0.0
        val numeric = buildString {
            for (ch in text) {
                if (ch.isDigit() || ch == '.' || ch == '-') append(ch)
                else if (ch.isLetter() && length > 0) break
            }
        }
        if (numeric.isEmpty()) return null
        return numeric.toDoubleOrNull()
    }
}
