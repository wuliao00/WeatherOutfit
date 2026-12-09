package com.jianyi.outfit.ui.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 开关接线的钉子测试。
 *
 * 钉的是一件**编译器不会报、但错了就是「点了没反应」**的事：
 * 点击回调到底有没有真的落到 `onCheckedChange`。
 *
 * v2.4.1 ~ v2.4.3 这三个版本里，设置页所有开关都点不动，原因就是回调从未执行
 * （详见 [toggleHandler] 的注释）。那三版都在验证「触摸事件有没有被遮挡」，
 * 而事件从来没被挡 —— 缺的正是一条「回调确实会执行」的断言。
 *
 * 用纯函数测而不是上 Compose UI 测试：本仓库没有配 UI 测试设施，
 * 而这个 bug 的本质在接线层，测接线就够。
 */
class ToggleHandlerTest {

    @Test
    fun 回调被调用时一定落到落盘() {
        val received = mutableListOf<Boolean>()
        val handler = toggleHandler(enabled = true, tap = {}, onCheckedChange = { received += it })

        handler(true)
        handler(false)

        assertEquals(listOf(true, false), received, "点几次就要落几次，且新状态原样传给 onCheckedChange")
    }

    @Test
    fun 先响音效再落盘() {
        val order = mutableListOf<String>()
        val handler = toggleHandler(
            enabled = true,
            tap = { order += "tap" },
            onCheckedChange = { order += "write" }
        )

        handler(true)

        assertEquals(listOf("tap", "write"), order, "音效在落盘之前：写入不该等音频播放")
    }

    @Test
    fun 置灰时不响音效但回调照旧交出去() {
        // 置灰由 Switch 自己的 enabled 参数拦，这里不该把回调吞掉 ——
        // 否则「关闭音频」类的开关会连写都写不进去
        val received = mutableListOf<Boolean>()
        var taps = 0
        val handler = toggleHandler(
            enabled = false,
            tap = { taps++ },
            onCheckedChange = { received += it }
        )

        handler(true)

        assertEquals(0, taps, "按了没反应的开关不该出声")
        assertEquals(listOf(true), received, "回调必须原样透传，不能因为不接音效就丢掉")
    }

    @Test
    fun 回调不会因为多次点击而丢失或错位() {
        // 防止「只处理第一次点击」这类写法蒙混过关
        val received = mutableListOf<Boolean>()
        val handler = toggleHandler(enabled = true, tap = {}, onCheckedChange = { received += it })

        repeat(5) { handler(it % 2 == 0) }

        assertEquals(listOf(true, false, true, false, true), received)
        assertTrue(received.size == 5, "5 次点击都要落盘")
    }
}
