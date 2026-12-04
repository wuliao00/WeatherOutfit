package com.jianyi.outfit.audio

import com.jianyi.outfit.data.SoundEffect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 音效加载闸门的时序测试。
 *
 * 这组用例守的是 2.4.1 那个「点击按钮无反应」的 bug：
 * SoundPool 的 load() 是异步的，旧代码拿到 sampleId 就立刻 play()，
 * 解码还没完成 —— 这一下必然是哑的，而且之后也不会补播。
 */
class EffectLoadGateTest {

    private val tapSfx = SoundEffect.TAP
    private val refreshSfx = SoundEffect.REFRESH_DONE

    /** 记录闸门发出的每次加载请求与每次播放。第一个 sampleId 是 101 */
    private class Recorder {
        var nextId = 100
        val loadRequests = mutableListOf<SoundEffect>()
        val plays = mutableListOf<Int>()
        /** 设为 true 模拟「文件写不出来 / 池子没建好」 */
        var loadUnavailable = false
    }

    private fun gate(r: Recorder) = EffectLoadGate<Int>(
        requestLoad = { kind ->
            r.loadRequests += kind
            if (r.loadUnavailable) null else ++r.nextId
        },
        play = { id -> r.plays += id }
    )

    @Test
    fun firstTapWaitsForDecodeInsteadOfPlayingSilently() {
        val r = Recorder()
        val g = gate(r)
        // 用户点了第一下：此刻还没解码
        assertFalse(g.tap(tapSfx), "未解码完成时不应报告已播出")
        assertTrue(r.plays.isEmpty(), "解码前绝不能播 —— 播了也是哑的")
        assertEquals(listOf(tapSfx), r.loadRequests, "点击应触发一次加载")
    }

    @Test
    fun decodeCompletesAndReplaysTheWaitingTap() {
        val r = Recorder()
        val g = gate(r)
        g.tap(tapSfx)
        // SoundPool 回调：sampleId=101 解码成功
        g.onLoaded(101, 0)
        assertEquals(listOf(101), r.plays, "加载完成后必须把等待中的那一下补播出来")
        assertTrue(g.isReady(tapSfx))
    }

    @Test
    fun rapidTapsBeforeDecodeReplayExactlyOnce() {
        val r = Recorder()
        val g = gate(r)
        repeat(5) { g.tap(tapSfx) }
        g.onLoaded(101, 0)
        assertEquals(listOf(101), r.plays, "连点 5 下只补播一次，不能补成一串")
        // 之后就是正常即时播放
        g.tap(tapSfx)
        assertEquals(2, r.plays.size)
    }

    @Test
    fun afterReadyEveryTapPlaysImmediately() {
        val r = Recorder()
        val g = gate(r)
        g.tap(tapSfx)
        g.onLoaded(101, 0)
        g.tap(tapSfx)
        g.tap(tapSfx)
        assertEquals(listOf(101, 101, 101), r.plays)
    }

    @Test
    fun differentEffectsLoadIndependently() {
        val r = Recorder()
        val g = gate(r)
        g.tap(tapSfx)          // -> id 101
        g.tap(refreshSfx)      // -> id 102
        g.onLoaded(102, 0)     // 刷新音效先解码完
        assertEquals(listOf(102), r.plays, "各自独立补播，不应互相等待")
        g.onLoaded(101, 0)
        assertEquals(listOf(102, 101), r.plays)
    }

    @Test
    fun decodeFailureIsNotRetriedForever() {
        val r = Recorder()
        val g = gate(r)
        g.tap(tapSfx)
        g.onLoaded(101, 999)   // 解码失败
        assertTrue(r.plays.isEmpty(), "解不出来的文件不该尝试播放")
        g.tap(tapSfx)
        g.tap(tapSfx)
        assertEquals(1, r.loadRequests.size, "解码失败后不该每次点击都重新加载")
    }

    @Test
    fun unloadableEffectDoesNotLeaveATapWaitingForever() {
        val r = Recorder().apply { loadUnavailable = true }
        val g = gate(r)
        g.tap(tapSfx)
        // 就算之后来了个来历不明的加载完成回调，也不该补播
        g.onLoaded(101, 0)
        assertTrue(r.plays.isEmpty(), "没成功发起加载的点击不该被补播")
    }

    @Test
    fun warmUpMakesTheFirstTapImmediate() {
        val r = Recorder()
        val g = gate(r)
        g.warmUp(listOf(tapSfx, refreshSfx))
        assertEquals(listOf(tapSfx, refreshSfx), r.loadRequests, "预热应发起加载")
        assertTrue(r.plays.isEmpty(), "预热本身不出声")
        g.onLoaded(101, 0)
        g.onLoaded(102, 0)
        assertTrue(r.plays.isEmpty(), "没人点击时不该补播")
        assertTrue(g.tap(tapSfx), "预热后第一下就是即时的")
        assertEquals(listOf(101), r.plays)
    }

    @Test
    fun resetClearsEverythingSoNextTapReloads() {
        val r = Recorder()
        val g = gate(r)
        g.tap(tapSfx)
        g.onLoaded(101, 0)
        g.reset()
        assertFalse(g.isReady(tapSfx))
        g.tap(tapSfx)
        assertEquals(2, r.loadRequests.size, "reset 后应重新加载")
    }
}
