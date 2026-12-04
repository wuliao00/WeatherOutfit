package com.jianyi.outfit.audio

import com.jianyi.outfit.data.SoundEffect

/**
 * 音效加载闸门：某种音效「还没解码完就有人点了」时该怎么办。
 *
 * SoundPool 的 load() 是异步的：返回的 sampleId 在解码完成前拿去 play()
 * 不会出声，而且**之后也不会补播** —— 所以 2.4.1 里「每种音效的第一次点击
 * 必然是哑的」，用户看到的就是「点击按钮无反应」。
 *
 * 这个类把时序收回来：
 * - 点击到达时音效还没好 → 记一笔待播；
 * - 加载完成回调到达 → 还有人在等就补播一次。
 *
 * 纯 Kotlin、不碰 Android，时序逻辑可以在 JVM 单测里直接验证（见 EffectLoadGateTest）。
 * 所有方法都必须在主线程调用：状态没有任何同步，靠调用方串行保证。
 */
internal class EffectLoadGate<S>(
    /** 让某种音效开始解码。返回 SoundPool 的 sampleId；拿不到（没文件/写盘失败）返回 null */
    private val requestLoad: (SoundEffect) -> S?,
    /** 真的播一声（只有已解码完成的音效才会走到这里） */
    private val play: (S) -> Unit
) {
    /** 解码完成、可以直接播的：音效 → sampleId */
    private val ready = linkedMapOf<SoundEffect, S>()

    /** 解码失败，不再重试（继续重试只会每次点击都重新写文件、重新 load） */
    private val failed = linkedSetOf<SoundEffect>()

    /** 已请求过加载的（含进行中与已完成），保证 requestLoad 幂等 */
    private val requested = linkedSetOf<SoundEffect>()

    /** 加载完成前到达的点击：同一种音效只记一笔，避免连点后补播成一串 */
    private val waiting = linkedSetOf<SoundEffect>()

    /** 进行中的加载：sampleId → 是哪种音效（加载完成回调只给 id，要反查） */
    private val inFlight = linkedMapOf<S, SoundEffect>()

    /**
     * 用户点了一下，想要听到 [kind]。
     *
     * @return 立即播出了则 true；其余 false（在等加载，或这个音效用不了）
     */
    fun tap(kind: SoundEffect): Boolean {
        if (kind in failed) return false
        ready[kind]?.let {
            play(it)
            return true
        }
        waiting += kind
        startLoad(kind)
        return false
    }

    /**
     * 预热：开关打开时就把音效解码好，这样用户的第一下点击是即时的，
     * 而不是「点了、等解码、再补播」。
     */
    fun warmUp(kinds: Collection<SoundEffect>) {
        kinds.forEach(::startLoad)
    }

    /** 发起加载（幂等）。@return 本次新发起了一次加载则 true */
    private fun startLoad(kind: SoundEffect): Boolean {
        if (kind in requested) return false
        requested += kind
        val id = requestLoad(kind)
        if (id == null) {
            // 根本没法加载：别让这次点击永远等下去
            failed += kind
            waiting -= kind
            return false
        }
        inFlight[id] = kind
        return true
    }

    /**
     * SoundPool 的加载完成回调。
     *
     * @param status 0 表示成功；非 0 表示这个文件解不出来
     */
    fun onLoaded(sampleId: S, status: Int) {
        val kind = inFlight.remove(sampleId) ?: return
        if (status != 0) {
            failed += kind
            waiting -= kind
            return
        }
        ready[kind] = sampleId
        if (waiting.remove(kind)) play(sampleId)
    }

    /** 池子销毁后调用：一切归零，下次点击会重新加载 */
    fun reset() {
        ready.clear()
        failed.clear()
        requested.clear()
        waiting.clear()
        inFlight.clear()
    }

    /** 仅供测试与诊断：是否已解码可用 */
    fun isReady(kind: SoundEffect) = kind in ready
}
