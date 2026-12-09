package com.jianyi.outfit.ui.glass

import com.jianyi.outfit.data.model.GlassQuality
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 流动高光的档位真值表。
 *
 * 与 [realtimeBlurFor] 分开测：模糊管「通透不通透」，流动管「动还是不动」，
 * 两条降级路径互不影响，被人改错一条不该连带另一条。
 */
class LiquidGlassPolicyTest {

    @Test
    fun 全实时档卡片与浮层都流动() {
        assertTrue(liquidMotionFor(GlassQuality.REALTIME, GlassRole.CARD, reduceMotion = false))
        assertTrue(liquidMotionFor(GlassQuality.REALTIME, GlassRole.BAR, reduceMotion = false))
    }

    @Test
    fun 均衡档只有浮层流动() {
        val card = liquidMotionFor(GlassQuality.BALANCED, GlassRole.CARD, reduceMotion = false)
        assertFalse(card, "均衡档卡片数量多，不该跑流动高光")
        assertTrue(liquidMotionFor(GlassQuality.BALANCED, GlassRole.BAR, reduceMotion = false))
    }

    @Test
    fun 流畅优先档只有浮层流动() {
        val card = liquidMotionFor(GlassQuality.PERFORMANCE, GlassRole.CARD, reduceMotion = false)
        assertFalse(card, "流畅优先档卡片不该跑流动高光")
        assertTrue(
            liquidMotionFor(GlassQuality.PERFORMANCE, GlassRole.BAR, reduceMotion = false),
            "浮层全屏只有一个，流畅优先档也跑得起"
        )
    }

    @Test
    fun 系统移除动画时一律不流动() {
        // 无障碍优先于任何档位
        GlassQuality.entries.forEach { quality ->
            GlassRole.entries.forEach { role ->
                val moving = liquidMotionFor(quality, role, reduceMotion = true)
                assertFalse(moving, "${quality.name}/${role.name} 在移除动画下仍流动")
            }
        }
    }

    @Test
    fun 流动与模糊的降级互不干扰() {
        // 均衡档：卡片不糊也不流动，浮层既糊又流动 —— 两条路径各自独立
        assertFalse(realtimeBlurFor(GlassQuality.BALANCED, GlassRole.CARD, canBlur = true))
        assertFalse(liquidMotionFor(GlassQuality.BALANCED, GlassRole.CARD, reduceMotion = false))
        assertTrue(realtimeBlurFor(GlassQuality.BALANCED, GlassRole.BAR, canBlur = true))
        assertTrue(liquidMotionFor(GlassQuality.BALANCED, GlassRole.BAR, reduceMotion = false))
    }
}
