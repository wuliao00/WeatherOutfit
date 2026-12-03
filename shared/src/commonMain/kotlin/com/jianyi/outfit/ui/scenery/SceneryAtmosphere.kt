package com.jianyi.outfit.ui.scenery

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.jianyi.outfit.ui.theme.LocalReduceMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * 背景氛围层：按真实天气在风景上叠一层「活的」粒子（雨/雪/星/流萤/飞花/流雾）。
 *
 * 性能约束（与 SceneryBackground 的呼吸层同一原则）：
 * - 动画相位是 State，只在 Canvas 的 draw lambda 里读 —— 每帧只重画一张 Canvas，
 *   不触发重组，也不重新记录 DisplayList。
 * - 粒子的随机参数在类加载时一次性生成（顶层 val），绘制期间零对象分配。
 * - [LocalReduceMotion] 为 true 时整层不绘制：系统「移除动画」偏好优先。
 * - 注意：本层必须画在模糊源（glassSource）**之外**。放进去的话每帧都会让
 *   Haze 的模糊缓存失效，退化成逐帧全屏高斯模糊。
 */
enum class Atmosphere { NONE, RAIN, SNOW, STARS, FIREFLIES, PETALS, MIST }

/**
 * 天气文字 → 氛围。返回 null 表示「天气没指定」，交由风景兜底。
 * 这样「下雨时手动选了海岸」也会真的下雨，而不是只看图片。
 */
fun atmosphereForCondition(condition: String, hour: Int): Atmosphere? {
    val text = condition.trim()
    val night = hour < 6 || hour >= 19
    return when {
        text.contains("雪") || text.contains("霰") || text.contains("冰粒") -> Atmosphere.SNOW
        text.contains("雨") || text.contains("雷") -> Atmosphere.RAIN
        text.contains("雾") || text.contains("霾") -> Atmosphere.MIST
        night -> Atmosphere.STARS
        else -> null
    }
}

/** 没有天气数据（手动选景 / 每日轮换）时，按风景气质兜底 */
fun Scenery.defaultAtmosphere(): Atmosphere = when (this) {
    Scenery.RAIN_HILLS, Scenery.BAMBOO_MIST -> Atmosphere.RAIN
    Scenery.SNOW_PINE -> Atmosphere.SNOW
    Scenery.NIGHT_STARS -> Atmosphere.STARS
    Scenery.FOREST_LIGHT -> Atmosphere.FIREFLIES
    Scenery.SPRING_MEADOW, Scenery.LAVENDER_FIELD -> Atmosphere.PETALS
    Scenery.SEA_OF_CLOUDS -> Atmosphere.MIST
    else -> Atmosphere.NONE
}

/* ============ 粒子参数（启动时生成一次） ============ */

private class Particle(
    val a: Float,   // 横向基准位置 0..1
    val b: Float,   // 纵向/相位基准 0..1
    val speed: Float,
    val size: Float,
    val drift: Float // 横向摆幅，-1..1
)

private fun particles(count: Int): List<Particle> = List(count) {
    Particle(
        a = Random.nextFloat(),
        b = Random.nextFloat(),
        speed = 0.55f + Random.nextFloat() * 0.9f,
        size = 0.6f + Random.nextFloat() * 1.5f,
        drift = (Random.nextFloat() - 0.5f) * 2f
    )
}

private val RAIN = particles(90)
private val SNOW = particles(70)
private val STARS = particles(64)
private val FIREFLIES = particles(26)
private val PETALS = particles(34)
private val MIST = particles(9)

/** 一个完整循环的时长：越长越慢、越安静 */
private fun Atmosphere.periodMs(): Int = when (this) {
    Atmosphere.RAIN -> 1_400
    Atmosphere.SNOW -> 14_000
    Atmosphere.STARS -> 6_000
    Atmosphere.FIREFLIES -> 7_000
    Atmosphere.PETALS -> 18_000
    Atmosphere.MIST -> 40_000
    Atmosphere.NONE -> 1
}

private fun Atmosphere.tint(): Color = when (this) {
    Atmosphere.RAIN -> Color(0xFFD6E6F2)
    Atmosphere.SNOW -> Color(0xFFFFFFFF)
    Atmosphere.STARS -> Color(0xFFFFF4D6)
    Atmosphere.FIREFLIES -> Color(0xFFFFE9A8)
    Atmosphere.PETALS -> Color(0xFFFFE1EC)
    Atmosphere.MIST -> Color(0xFFFFFFFF)
    Atmosphere.NONE -> Color.Transparent
}

/** 把 0..1 的相位折成「来回」波形：比线性往复平滑，折返点不会顿 */
private fun pingpong(t: Float, offset: Float): Float {
    val x = (t + offset) % 1f
    return if (x < 0.5f) x * 2f else (1f - x) * 2f
}

@Composable
fun SceneryAtmosphereLayer(
    atmosphere: Atmosphere,
    enabled: Boolean,
    modifier: Modifier = Modifier
) {
    val reduceMotion = LocalReduceMotion.current
    if (!enabled || reduceMotion || atmosphere == Atmosphere.NONE) return

    val transition = rememberInfiniteTransition(label = "atmosphere")
    val phase: State<Float> = transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(atmosphere.periodMs(), easing = LinearEasing)),
        label = "atmospherePhase"
    )
    val density = LocalDensity.current.density
    val tint = atmosphere.tint()

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val t = phase.value
        when (atmosphere) {
            Atmosphere.RAIN -> drawRain(t, w, h, density, tint)
            Atmosphere.SNOW -> drawSnow(t, w, h, density, tint)
            Atmosphere.STARS -> drawStars(t, w, h, density, tint)
            Atmosphere.FIREFLIES -> drawFireflies(t, w, h, density, tint)
            Atmosphere.PETALS -> drawPetals(t, w, h, density, tint)
            Atmosphere.MIST -> drawMist(t, w, h, tint)
            Atmosphere.NONE -> Unit
        }
    }
}

/* ============ 各类粒子 ============ */

/** 雨：细长的斜线，快速下落。x 由 y 反推，保证倾斜角恒定 */
private fun DrawScope.drawRain(t: Float, w: Float, h: Float, d: Float, tint: Color) {
    val streak = 22f * d
    val slant = 0.18f
    for (p in RAIN) {
        val fall = (p.b + t * p.speed) % 1f
        val y = fall * (h + streak) - streak
        val x = ((p.a - fall * slant) % 1f).let { if (it < 0f) it + 1f else it } * w
        val alpha = (0.14f + 0.16f * p.size).coerceAtMost(0.42f)
        drawLine(
            color = tint.copy(alpha = alpha),
            start = Offset(x, y),
            end = Offset(x + slant * streak, y + streak),
            strokeWidth = 1f * d
        )
    }
}

/** 雪：圆点，慢速飘落并左右摇摆，近大远小 */
private fun DrawScope.drawSnow(t: Float, w: Float, h: Float, d: Float, tint: Color) {
    for (p in SNOW) {
        val fall = (p.b + t * p.speed * 0.6f) % 1f
        val y = fall * (h + 20f * d) - 10f * d
        val sway = sin((t * 2f + p.a * 6f) * PI.toFloat()) * 18f * d * p.drift
        val x = p.a * w + sway
        val r = p.size * 2.2f * d
        val alpha = (0.45f + 0.4f * p.size).coerceAtMost(1f)
        drawCircle(color = tint.copy(alpha = alpha), radius = r, center = Offset(x, y))
    }
}

/** 星：只在画面上半部闪烁的小点，各自独立的呼吸节奏 */
private fun DrawScope.drawStars(t: Float, w: Float, h: Float, d: Float, tint: Color) {
    for (p in STARS) {
        val x = p.a * w
        val y = p.b * h * 0.62f
        // 闪烁：正弦呼吸，相位与频率每颗不同
        val tw = 0.5f + 0.5f * sin((t * 3f + p.b * 9f) * PI.toFloat())
        val alpha = (0.18f + 0.62f * tw) * (0.35f + 0.65f * p.speed)
        val r = p.size * 1.25f * d * (0.8f + 0.4f * tw)
        drawCircle(color = tint.copy(alpha = alpha.coerceIn(0f, 1f)), radius = r, center = Offset(x, y))
        // 亮星加一道十字光，更像真的在闪
        if (p.size > 1.7f) {
            val len = r * 3.2f
            val c = tint.copy(alpha = alpha * 0.35f)
            drawLine(c, Offset(x - len, y), Offset(x + len, y), strokeWidth = 0.8f * d)
            drawLine(c, Offset(x, y - len), Offset(x, y + len), strokeWidth = 0.8f * d)
        }
    }
}

/** 流萤：林间的暖黄光点，缓慢游走、忽明忽暗，只在下半屏活动 */
private fun DrawScope.drawFireflies(t: Float, w: Float, h: Float, d: Float, tint: Color) {
    for (p in FIREFLIES) {
        val cx = p.a * w + sin((t + p.b) * 2f * PI.toFloat()) * 22f * d * p.drift
        val cy = h * (0.38f + 0.6f * p.b) + cos((t * 1.3f + p.a * 4f) * PI.toFloat()) * 18f * d
        val glow = 0.5f + 0.5f * sin((t * 2f + p.b * 7f) * PI.toFloat())
        val alpha = (glow * glow) * 0.85f
        val r = p.size * 2.4f * d
        // 外圈光晕
        drawCircle(color = tint.copy(alpha = alpha * 0.22f), radius = r * 3.4f, center = Offset(cx, cy))
        drawCircle(color = tint.copy(alpha = alpha), radius = r, center = Offset(cx, cy))
    }
}

/** 飞花：粉白小瓣，一边下落一边打转 */
private fun DrawScope.drawPetals(t: Float, w: Float, h: Float, d: Float, tint: Color) {
    for (p in PETALS) {
        val fall = (p.b + t * p.speed * 0.45f) % 1f
        val y = fall * (h + 16f * d) - 8f * d
        val x = p.a * w + sin((t * 2f + p.b * 5f) * PI.toFloat()) * 34f * d * p.drift
        val rot = (t * 2f + p.b) * PI.toFloat() * p.speed
        val rw = p.size * 4.2f * d
        val rh = rw * 0.55f
        val c = Offset(x, y)
        // 用旋转后的粗线段近似花瓣：沿主轴的两端点，线宽即花瓣厚度
        val dx = cos(rot) * rw * 0.5f
        val dy = sin(rot) * rw * 0.5f
        val col = tint.copy(alpha = (0.55f + 0.3f * p.size).coerceAtMost(1f))
        drawLine(col, Offset(c.x - dx, c.y - dy), Offset(c.x + dx, c.y + dy), strokeWidth = rh)
    }
}

/** 流雾：几条极淡的宽横向雾带，极慢地左右漂 */
private fun DrawScope.drawMist(t: Float, w: Float, h: Float, tint: Color) {
    for (p in MIST) {
        val y = h * (0.18f + 0.72f * p.b)
        val travel = (pingpong(t, p.a) - 0.5f) * w * 0.5f * p.drift
        val cx = w * 0.5f + travel
        val bandH = h * (0.035f + 0.045f * p.size / 2.1f)
        drawOval(
            color = tint.copy(alpha = 0.045f + 0.035f * p.speed / 1.45f),
            topLeft = Offset(cx - w * 0.55f, y - bandH),
            size = androidx.compose.ui.geometry.Size(w * 1.1f, bandH * 2f)
        )
    }
}
