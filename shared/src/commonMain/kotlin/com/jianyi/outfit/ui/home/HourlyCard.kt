package com.jianyi.outfit.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jianyi.outfit.data.model.HourlyForecast
import com.jianyi.outfit.data.model.HourlyPoint
import com.jianyi.outfit.data.model.TempUnit
import com.jianyi.outfit.platform.currentEpochSeconds
import com.jianyi.outfit.platform.localClockText
import com.jianyi.outfit.ui.theme.HighTempOrange
import com.jianyi.outfit.ui.theme.LowTempBlue
import com.jianyi.outfit.ui.theme.MotionSpecs
import com.jianyi.outfit.util.Formatters

/**
 * 逐 3 小时温度曲线。
 *
 * ## 为什么画曲线而不是一排数字
 * 一排数字要用户自己心算趋势；曲线一眼给出「什么时候最热、什么时候会掉下来」。
 * 这正是参考图里最上面那块的价值。
 *
 * ## 三条硬规矩
 * 1. **只连点，不插值**。3 小时粒度直接连线，中间值是假的 ——
 *    用户会把「9 点 15 分 18.7℃」当成实测预报。
 * 2. **不补数据**。点数少于 2 就不画曲线（一个点没有「趋势」可言）。
 * 3. **来源必须标**。[HourlyForecast.SOURCE_LABEL] 直接由这里引用。
 */
@Composable
fun HourlyCard(
    hourly: HourlyForecast,
    note: String?,
    tempUnit: TempUnit,
    modifier: Modifier = Modifier
) {
    // 「现在」在组合时取一次：曲线不该随每帧时间漂移
    val points = remember(hourly) {
        hourly.fromNow(currentEpochSeconds(), count = 8)
    }

    if (points.isEmpty()) {
        // 有原因就把原因写出来；没原因（还没加载完）就整块不显示
        if (note != null) {
            Text(
                text = note,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = modifier.fillMaxWidth()
            )
        }
        return
    }

    val maxPoint = points.maxByOrNull { it.temperatureC }
    val minPoint = points.minByOrNull { it.temperatureC }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "逐小时预报",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = HourlyForecast.SOURCE_LABEL,
                style = MaterialTheme.typography.labelSmall,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(12.dp))

        HourlyChart(
            points = points,
            maxAt = maxPoint?.at,
            minAt = minPoint?.at,
            tempUnit = tempUnit,
            modifier = Modifier
                .fillMaxWidth()
                .height(96.dp)
        )

        Spacer(Modifier.height(6.dp))

        // 钟点：只标首尾与中间，每格都标会挤成一团
        Row(Modifier.fillMaxWidth()) {
            points.forEachIndexed { index, point ->
                val show = index == 0 || index == points.lastIndex || index == points.size / 2
                Text(
                    text = if (show) localClockText(point.at) else "",
                    style = MaterialTheme.typography.labelSmall,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        note?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 温度折线 + 面积渐变。
 *
 * 曲线用三次贝塞尔平滑，但**只改变形状不改变高度**：控制点的 y 取相邻两点的 y，
 * 所以曲线不会越过任何实测点，也不会凭空造出更高/更低的峰。
 */
@Composable
private fun HourlyChart(
    points: List<HourlyPoint>,
    maxAt: Long?,
    minAt: Long?,
    tempUnit: TempUnit,
    modifier: Modifier = Modifier
) {
    val line = MaterialTheme.colorScheme.primary
    val onColor = MaterialTheme.colorScheme.onSurface
    if (points.size < 2) {
        // 一个点画不出趋势：直接给数字，不假装有曲线
        Column(
            modifier = modifier,
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = Formatters.temp(points.first().temperatureC, tempUnit),
                style = MaterialTheme.typography.titleMedium,
                color = onColor
            )
            Text(
                text = localClockText(points.first().at),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val minT = points.minOf { it.temperatureC }
    val maxT = points.maxOf { it.temperatureC }
    // 全天温度一样时留出余量，否则除零
    val span = (maxT - minT).coerceAtLeast(1.0)

    val reveal = remember(points) { Animatable(0f) }
    LaunchedEffect(points) { reveal.animateTo(1f, MotionSpecs.settle()) }

    Canvas(modifier) {
        val stepX = size.width / (points.size - 1).toFloat()
        // 上下各留 18dp：给最高/最低标注留位置，曲线顶到边会看不清
        val pad = 18.dp.toPx()
        val usable = (size.height - pad * 2).coerceAtLeast(1f)

        fun yOf(t: Double): Float =
            pad + usable * (1f - ((t - minT) / span).toFloat())

        val pts = points.mapIndexed { i, p ->
            Offset(i * stepX, yOf(p.temperatureC))
        }

        val path = Path().apply {
            moveTo(pts.first().x, pts.first().y)
            for (i in 0 until pts.size - 1) {
                val a = pts[i]
                val b = pts[i + 1]
                val midX = (a.x + b.x) / 2f
                // 控制点 y 固定为端点 y：平滑但不越界
                cubicTo(midX, a.y, midX, b.y, b.x, b.y)
            }
        }

        // 面积渐变：让曲线「有分量」，冷色在下、暖色在上
        val area = Path().apply {
            addPath(path)
            lineTo(pts.last().x, size.height)
            lineTo(pts.first().x, size.height)
            close()
        }
        drawPath(
            path = area,
            brush = Brush.verticalGradient(
                listOf(line.copy(alpha = 0.26f), line.copy(alpha = 0.02f))
            )
        )

        // 入场：按进度裁切，像是从左往右「写」出来
        val visibleWidth = size.width * reveal.value
        drawPath(
            path = path,
            brush = Brush.horizontalGradient(
                listOf(LowTempBlue, line, HighTempOrange)
            ),
            style = Stroke(width = 2.5.dp.toPx()),
            alpha = if (reveal.value >= 0.999f) 1f else 0.9f
        )

        // 数据点：只标最高与最低，其余点不画圆点（8 个点全画会像散点图）
        points.forEachIndexed { i, p ->
            val isExtreme = p.at == maxAt || p.at == minAt
            if (!isExtreme) return@forEachIndexed
            if (pts[i].x > visibleWidth) return@forEachIndexed
            drawCircle(
                color = if (p.at == maxAt) HighTempOrange else LowTempBlue,
                radius = 3.5.dp.toPx(),
                center = pts[i]
            )
        }
    }

    // 最高/最低温标注放在曲线下方一行，不叠在曲线上（叠上去在小屏上必然撞字）
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        maxPointText(points, maxAt, tempUnit, HighTempOrange)
        minPointText(points, minAt, tempUnit, LowTempBlue)
    }
}

@Composable
private fun maxPointText(
    points: List<HourlyPoint>,
    at: Long?,
    unit: TempUnit,
    color: Color
) {
    val p = points.firstOrNull { it.at == at } ?: return
    Text(
        text = "最高 ${Formatters.temp(p.temperatureC, unit)} · ${localClockText(p.at)}",
        style = MaterialTheme.typography.labelSmall,
        fontSize = 11.sp,
        color = color
    )
}

@Composable
private fun minPointText(
    points: List<HourlyPoint>,
    at: Long?,
    unit: TempUnit,
    color: Color
) {
    val p = points.firstOrNull { it.at == at } ?: return
    Text(
        text = "最低 ${Formatters.temp(p.temperatureC, unit)} · ${localClockText(p.at)}",
        style = MaterialTheme.typography.labelSmall,
        fontSize = 11.sp,
        color = color
    )
}

