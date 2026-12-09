package com.jianyi.outfit.ui.glass

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.jianyi.outfit.data.model.GlassQuality
import com.jianyi.outfit.ui.theme.LocalReduceMotion
import com.jianyi.outfit.ui.theme.MotionSpecs
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 液态玻璃的「动」的那一半。
 *
 * 静态的玻璃质感（本体色、模糊、方向性描边）在 [Glass.kt]；这里只负责三件事：
 *
 * 1. **边缘高光沿轮廓游走**（[liquidRim]）—— 一道很窄的亮带绕着圆角边缓慢旋转，
 *    像光源在动而不是玻璃在动。
 * 2. **入场弹性形变**（[liquidReveal]）—— 卡片浮现时纵向略微拉长再回落，
 *    不用位移抢戏。
 * 3. **按压时高光增强** —— 已经在 [Glass.kt] 的 pressFollow 里做缩放，这里不重复。
 *
 * ## 性能上的硬约束（120Hz 下跑得动的关键）
 *
 * - 动画状态全部放进 [Animatable]，并且**只在 draw lambda / graphicsLayer 里读**。
 *   每帧只重新执行绘制，不触发重组 —— 这是 [com.jianyi.outfit.ui.motion.Follow] 定下的
 *   同一套约定。
 * - **不新增离屏层**。边缘高光是 `drawOutline` + 线性渐变，直接画在卡片自己的
 *   clip 区域内，不需要 saveLayer、不需要 blur。
 * - **降级路径**：流畅优先档的卡片与「移除动画」系统开关下，这层完全不跑
 *   （见 [liquidMotionFor]），退化成 [Glass.kt] 的静态玻璃。
 */
private const val LIQUID_PERIOD_MS = 9_000

/**
 * 该不该跑流动高光。
 *
 * 抽成纯函数并把 `reduceMotion` 作为入参，是为了能单测这张真值表 ——
 * 「流畅优先档的卡片不跑」这条一旦被改错，低端机上就是白给 CPU 加负担。
 */
internal fun liquidMotionFor(
    quality: GlassQuality,
    role: GlassRole,
    reduceMotion: Boolean
): Boolean {
    if (reduceMotion) return false
    return when (role) {
        // 顶栏 / 底部浮层全屏只有一个，任何档位都跑得起
        GlassRole.BAR -> true
        // 卡片数量多，只有全实时档才跑
        GlassRole.CARD -> quality == GlassQuality.REALTIME
    }
}

/**
 * 边缘流动高光。
 *
 * 画法：一道线性渐变，其方向绕卡片中心匀速旋转；渐变里只在中段有一小段不透明，
 * 所以亮带只出现在它与轮廓相交的那两小段上 —— 高光天然贴着边缘，不会铺满卡片。
 *
 * 亮带宽度占渐变行程的 16%，alpha 峰值取 [GlassEmphasis.rimAlpha] 的 0.9 倍：
 * 比静态上下缘受光略弱一点，叠上去才是「高光在流动」而不是「边框在闪」。
 *
 * 放在 [Modifier.glassMaterial] 的链尾（描边之后），这样它不会被本体色盖掉。
 */
@Composable
fun Modifier.liquidRim(
    shape: Shape = GlassShapes.card,
    emphasis: GlassEmphasis = GlassEmphasis.REGULAR,
    role: GlassRole = GlassRole.CARD,
    dark: Boolean = false
): Modifier {
    val host = LocalGlassHost.current
    val quality = host?.quality ?: GlassQuality.PERFORMANCE
    val reduceMotion = LocalReduceMotion.current
    val enabled = liquidMotionFor(quality, role, reduceMotion)

    val phase = remember { Animatable(0f) }
    LaunchedEffect(enabled) {
        if (!enabled) {
            phase.snapTo(0f)
            return@LaunchedEffect
        }
        // 无限循环：animateTo 在 infiniteRepeatable 下不会返回
        phase.animateTo(
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(LIQUID_PERIOD_MS, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            )
        )
    }

    val peak = emphasis.rimAlpha * if (dark) 0.9f else 0.72f

    return this.drawWithContent {
        drawContent()
        if (!enabled) return@drawWithContent

        val p = phase.value
        val angle = p * 2f * PI.toFloat()
        val dx = cos(angle)
        val dy = sin(angle)
        val center = Offset(size.width / 2f, size.height / 2f)
        // 行程取对角线长度：任何角度下渐变都能覆盖整个轮廓
        val radius = size.width.coerceAtLeast(size.height)
        val start = Offset(center.x - dx * radius, center.y - dy * radius)
        val end = Offset(center.x + dx * radius, center.y + dy * radius)

        val glow = Brush.linearGradient(
            0f to Color.Transparent,
            0.42f to Color.Transparent,
            0.5f to Color.White.copy(alpha = peak),
            0.58f to Color.Transparent,
            1f to Color.Transparent,
            start = start,
            end = end
        )
        drawOutline(
            outline = shape.createOutline(size, layoutDirection, this),
            brush = glow,
            style = Stroke(width = 1.5.dp.toPx())
        )
    }
}

/**
 * 入场弹性形变：卡片出现时纵向拉长一点再回落。
 *
 * 不做位移 —— 首页已经在竖向滚动列表里，卡片再带一段位移会和滚动抢方向感。
 * 只用 scaleY / alpha。
 *
 * @param delayMs 列表里靠后的卡片延迟出现，形成自上而下的依次浮现
 */
@Composable
fun Modifier.liquidReveal(delayMs: Int = 0): Modifier {
    val reduceMotion = LocalReduceMotion.current
    val anim = remember { Animatable(if (reduceMotion) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (reduceMotion) return@LaunchedEffect
        if (delayMs > 0) kotlinx.coroutines.delay(delayMs.toLong())
        anim.animateTo(1f, MotionSpecs.reveal())
    }
    return graphicsLayer {
        val v = anim.value
        // 入场时纵向压扁到 0.94，回弹到 1；配合 alpha 淡入
        val stretch = 0.94f + 0.06f * v
        scaleY = stretch
        scaleX = 1f + (1f - stretch) * 0.5f
        alpha = v.coerceIn(0f, 1f)
    }
}
