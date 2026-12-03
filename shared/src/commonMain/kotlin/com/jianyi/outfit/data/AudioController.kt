package com.jianyi.outfit.data

import kotlinx.coroutines.flow.StateFlow

/**
 * 背景音乐与操作音效的能力接口。
 *
 * 放在 AppDependencies 上而不是各页 ViewModel：音乐要跨页面连续播放，
 * 与 [com.jianyi.outfit.ui.scenery.SceneryController] 是同一种「容器级单例」。
 *
 * 实现必须遵守的四条：
 * 1. **[available] 为 false 时所有方法都是空操作**。没有音频资源（包里没带文件、
 *    平台解码失败）不能崩溃，也不能抛异常 —— 设置页据此把开关置灰。
 * 2. **播放与否只看 [musicOn] / [sfxOn]**，由偏好层驱动；不要自己再存一份开关，
 *    否则会出现「设置页显示已关、音乐还在响」的两份事实。
 * 3. 音频焦点被系统或其它 app 抢走时暂停，拿回焦点后**仅在 musicOn 仍为 true 时**恢复。
 * 4. **音频资源是异步加载的**，所以 [available] 是 StateFlow 而不是普通 Boolean：
 *    读资源是 suspend 操作，构造时还没读完。若做成普通属性，首页的音乐按钮会在
 *    加载完成后仍然不出现（UI 读到的是构造那一刻的 false，且不会重试）。
 */
interface AudioController {

    /**
     * 本机是否真的能出声（有音频文件且平台可解码）。
     * 初值 false，资源加载完成后变 true；包里没带音频文件则一直为 false。
     */
    val available: StateFlow<Boolean>

    /** 背景音乐当前是否应在播放（= 开关开 且 有焦点 且 应用在前台） */
    val musicPlaying: StateFlow<Boolean>

    /** 用户开关：背景音乐 */
    var musicOn: Boolean

    /** 用户开关：操作音效 */
    var sfxOn: Boolean

    /** 应用回到前台 */
    fun onResume()

    /** 应用退到后台：应立即停音乐，不要在后台继续占用音频 */
    fun onPause()

    /**
     * 播放一段音效。
     *
     * @param kind 哪种音效；实现可以只支持其中一部分，不认识的种类静默忽略
     */
    fun playEffect(kind: SoundEffect)

    /** 彻底释放：仅在进程级销毁时调用 */
    fun release()
}

/** 操作音效的种类。刻意用枚举而不是字符串：新增音效时编译器会提示各平台实现补齐 */
enum class SoundEffect {
    /** 横滑/手选换景成功 */
    SCENERY_CHANGE,

    /** 下拉刷新完成 */
    REFRESH_DONE,

    /** 轻点击（开关、切换分段） */
    TAP
}
