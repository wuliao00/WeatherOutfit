package com.jianyi.outfit.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jianyi.outfit.data.model.AstroInfo
import com.jianyi.outfit.data.model.MoonPhaseKind
import com.jianyi.outfit.data.model.TideInfo
import com.jianyi.outfit.platform.currentEpochSeconds
import com.jianyi.outfit.platform.localClockText
import com.jianyi.outfit.ui.theme.HighTempOrange
import com.jianyi.outfit.ui.theme.LowTempBlue
import com.jianyi.outfit.ui.theme.MotionSpecs
import com.jianyi.outfit.util.Formatters

/**
 * 天文卡片：日出日落进度条 + 月相 + 月出月落 + 潮汐。
 *
 * ## 为什么必须整块标注「估算」
 * 日出日落来自接口（实测），月出月落与潮汐是本地天文算法算的。
 * 两者放在同一张卡里，如果只标一次「估算」，用户会以为日出日落也是估算；
 * 所以每一样各自带来源，见 [AstroInfo.SOURCE_LABEL] 与 [TideInfo.SOURCE_LABEL]。
 *
 * ## 潮汐只给时刻不给潮高
 * 真实潮高取决于港湾形状与水深，需要实测调和常数，纯天文模型算不出。
 * 这里只画相对强弱，UI 上用「高潮/低潮」而不出现任何米数。
 */
@Composable
fun AstroCard(
    weather: com.jianyi.outfit.data.model.WeatherNow,
    astro: AstroInfo,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "日月与潮汐",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(Modifier.height(12.dp))

        // 日出日落：接口给的才是实测；缺就不画这条
        if (weather.sunriseAt != null && weather.sunsetAt != null) {
            SunProgressBar(
                sunriseAt = weather.sunriseAt,
                sunsetAt = weather.sunsetAt,
                now = currentEpochSeconds()
            )
            Spacer(Modifier.height(16.dp))
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MoonDisc(
                kind = astro.phaseKind,
                illumination = astro.illumination,
                modifier = Modifier.size(46.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = "${astro.phaseKind.label} · 照明 ${astro.illuminationPercent}%",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "月龄 ${astro.moonAgeDays.toInt()} 天 · " +
                        "月出 ${astro.moonriseAt?.let { localClockText(it) } ?: "今日无"} · " +
                        "月落 ${astro.moonsetAt?.let { localClockText(it) } ?: "今日无"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(Modifier.height(6.dp))
        Text(
            text = AstroInfo.SOURCE_LABEL,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Spacer(Modifier.height(14.dp))
        TideSection(tide = astro.tide)
    }
}

/**
 * 日出日落进度条：太阳沿弧线走，已过去的部分点亮。
 *
 * 夜里（现在不在日出日落之间）不画进度，只标两个时刻 ——
 * 画一个「停在起点」的弧线会被读成「太阳还没出来」的错误状态。
 */
@Composable
private fun SunProgressBar(
    sunriseAt: Long,
    sunsetAt: Long,
    now: Long,
    modifier: Modifier = Modifier
) {
    val isDay = now in sunriseAt..sunsetAt
    val progress = if (isDay) {
        ((now - sunriseAt).toDouble() / (sunsetAt - sunriseAt).toDouble()).toFloat()
            .coerceIn(0f, 1f)
    } else 0f

    val anim = remember(sunriseAt, sunsetAt) { Animatable(0f) }
    LaunchedEffect(progress) { anim.animateTo(progress, MotionSpecs.settle()) }

    val track = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val sun = HighTempOrange

    Column(modifier.fillMaxWidth()) {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(54.dp)
        ) {
            val w = size.width
            val h = size.height
            val stroke = 2.dp.toPx()
            // 弧：上凸的半椭圆，从左下到右下
            val path = Path().apply {
                moveTo(0f, h)
                cubicTo(w * 0.25f, -h * 0.55f, w * 0.75f, -h * 0.55f, w, h)
            }
            drawPath(path, color = track, style = Stroke(width = stroke))

            // 已过去的部分：按进度裁切
            if (anim.value > 0f) {
                drawPath(
                    path = path,
                    brush = Brush.horizontalGradient(listOf(sun.copy(alpha = 0.5f), sun)),
                    style = Stroke(width = stroke * 1.4f),
                    alpha = 1f
                )
            }

            if (isDay) {
                // 太阳位置：参数方程，t 从 0..1 对应左端到右端
                val t = anim.value
                val x = w * t
                val y = h - (h * 1.1f) * (1f - (2f * t - 1f) * (2f * t - 1f))
                drawCircle(color = sun, radius = 5.dp.toPx(), center = Offset(x, y))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text(
                    text = "日出",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = Formatters.clock(sunriseAt),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "日落",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = Formatters.clock(sunsetAt),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/**
 * 月相盘。
 *
 * 画法：先铺暗盘，再按照明比裁出一个亮区。
 * 亮区形状用两段圆弧围成 —— 这是月相的标准画法（terminator 线），
 * 不是「圆 + 半边遮罩」那种在上下弦时明显不对的简化。
 *
 * @param waxing 决定亮侧在右（北半球上弦）还是左
 */
@Composable
private fun MoonDisc(
    kind: MoonPhaseKind,
    illumination: Double,
    modifier: Modifier = Modifier
) {
    val lit = Color(0xFFF4F1DE)
    val dark = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)
    val waxing = kind.waxing

    Canvas(modifier) {
        val r = size.minDimension / 2f
        val center = Offset(size.width / 2f, size.height / 2f)
        drawCircle(color = dark, radius = r, center = center)

        val k = illumination.coerceIn(0.0, 1.0)
        if (k <= 0.001) return@Canvas

        val path = Path()
        // 上下两个极点是所有月相的公共端点
        val top = Offset(center.x, center.y - r)
        val bottom = Offset(center.x, center.y + r)
        path.moveTo(top.x, top.y)

        // 半圆侧：亮的一侧
        val outerRight = waxing
        path.arcTo(
            rect = androidx.compose.ui.geometry.Rect(
                center.x - r, center.y - r, center.x + r, center.y + r
            ),
            startAngleDegrees = -90f,
            sweepAngleDegrees = if (outerRight) 180f else -180f,
            forceMoveTo = false
        )
        path.lineTo(bottom.x, bottom.y)

        // 晨昏线：照明比决定它的横轴长度，方向与外侧相反
        val terminatorHalfWidth = r * (2.0 * k - 1.0).toFloat()
        val sweep = if (terminatorHalfWidth >= 0f) {
            if (outerRight) -180f else 180f
        } else {
            if (outerRight) 180f else -180f
        }
        val termRx = kotlin.math.abs(terminatorHalfWidth)
        path.arcTo(
            rect = androidx.compose.ui.geometry.Rect(
                center.x - termRx, center.y - r, center.x + termRx, center.y + r
            ),
            startAngleDegrees = 90f,
            sweepAngleDegrees = sweep,
            forceMoveTo = false
        )
        path.close()

        drawPath(path = path, color = lit)
    }
}

/** 潮汐：高潮/低潮时刻 + 潮型 */
@Composable
private fun TideSection(tide: TideInfo, modifier: Modifier = Modifier) {
    val now = currentEpochSeconds()
    val next = tide.nextAfter(now)

    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "潮汐 · ${tide.typeLabel}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            next?.let {
                Text(
                    text = "下次${if (it.isHigh) "高潮" else "低潮"} ${localClockText(it.at)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        if (tide.points.isEmpty()) {
            Text(
                text = "今日无潮汐极值点",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                tide.points.take(4).forEach { point ->
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (point.isHigh) LowTempBlue else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                )
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (point.isHigh) "高潮" else "低潮",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = localClockText(point.at),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = TideInfo.SOURCE_LABEL,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
