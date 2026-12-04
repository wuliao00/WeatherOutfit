package com.jianyi.outfit.ui.scenery

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 背景几何：视差 + 预放大 + 呼吸三者叠加后，图片必须始终盖满屏幕。
 *
 * 这里不复刻整条变换链，只验证 [parallaxShift] 的上限是否与
 * 「预放大留出的余量 − 呼吸吃掉的余量」严格相等。
 *
 * 背景：2.4.0 的视差没有上限，首页内容比一屏长得多，滚动量乘 0.35 之后
 * 远远超过预放大留出的 5%，图片被整块推出屏幕 —— 用户看到「背景没显示全」。
 */
class SceneryParallaxTest {

    /** 几种真实屏高（px）：小屏手机 / 主流 / 2K 高分屏 */
    private val heights = listOf(1600f, 2400f, 2760f)

    @Test
    fun `视差位移有上限且恰好吃满安全余量`() {
        heights.forEach { h ->
            val overscanHalf = h * SCENERY_OVERSCAN * 0.5f
            val breathMargin = h * (1f + SCENERY_OVERSCAN) * BREATH_SCALE * 0.5f + BREATH_DRIFT_PX
            val cap = overscanHalf - breathMargin
            // 符号约定：滚动量为正（内容向上滚）时背景向下让 → 位移为负
            assertEquals(-cap, parallaxShift(h, scrollPx = 1_000_000f), 0.01f, "屏高 $h：正向触顶")
            assertEquals(cap, parallaxShift(h, scrollPx = -1_000_000f), 0.01f, "屏高 $h：反向触顶")
        }
    }

    @Test
    fun `未触顶时按滚动量的固定比例反向移动`() {
        // 注意用小滚动量：最矮屏上约 178px 就触顶，1000px 早已超出线性区
        assertEquals(-3.5f, parallaxShift(1600f, scrollPx = 10f), 0.001f, "10px × 0.35")
        assertEquals(-17.5f, parallaxShift(1600f, scrollPx = 50f), 0.001f, "50px × 0.35")
        assertEquals(0f, parallaxShift(2400f, scrollPx = 0f), 0.0001f, "未滚动不动")
    }

    @Test
    fun `极限组合下图片不露边`() {
        // 把「预放大 → 呼吸缩放平移 → 视差平移」这条链算一遍，
        // 检查图片上下沿都在屏幕之外（余量 ≥ 0）。
        fun marginTop(h: Float, shift: Float, wave: Float): Float {
            val half = h * (1f + SCENERY_OVERSCAN) * 0.5f * (1f + BREATH_SCALE * wave)
            val center = shift + wave * BREATH_DRIFT_PX
            return center - (h * 0.5f - half)
        }
        fun marginBottom(h: Float, shift: Float, wave: Float): Float {
            val half = h * (1f + SCENERY_OVERSCAN) * 0.5f * (1f + BREATH_SCALE * wave)
            val center = shift + wave * BREATH_DRIFT_PX
            return (h * 0.5f + half) - (center + h)
        }
        var worst = Float.MAX_VALUE
        heights.forEach { h ->
            // 滚动量扫到远超触顶点；呼吸相位扫满一个周期
            val scrolls = (0..8_000 step 50).map { it.toFloat() } + 1_000_000f
            val waves = (-20..20).map { it / 20f }
            scrolls.forEach { s ->
                val shift = parallaxShift(h, s)
                waves.forEach { w ->
                    worst = minOf(worst, marginTop(h, shift, w), marginBottom(h, shift, w))
                }
            }
        }
        assertTrue(worst >= -0.01f, "最差余量 $worst px，图片露边了")
    }

    @Test
    fun `触顶后继续滚动背景不再移动`() {
        val h = 2400f
        val atCap = parallaxShift(h, 10_000f)
        val farBeyond = parallaxShift(h, 100_000f)
        assertEquals(atCap, farBeyond, 0.0001f)
        assertTrue(abs(atCap) > 0f, "上限不该是 0：否则等于关掉了视差")
    }

    @Test
    fun `预放大必须大于零且呼吸不能把余量吃光`() {
        // 防止以后有人把预放大调小、或把呼吸幅度调大，悄悄让上限变成 0（视差静默失效）
        assertTrue(SCENERY_OVERSCAN > 0f, "预放大比例必须为正")
        val cap = abs(parallaxShift(1600f, 1_000_000f))
        assertTrue(cap > 40f, "最矮屏上视差上限只剩 $cap px，太小等于没有视差")
    }
}
