package com.jianyi.outfit.platform

import com.jianyi.outfit.data.AudioController
import com.jianyi.outfit.data.SoundEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * iOS 音频：**当前为诚实的降级实现，不出声**。
 *
 * [available] 恒为 false，于是设置页的两个声音开关自动置灰、首页不出现音乐按钮 ——
 * 用户看到的是「此设备暂不支持」，而不是一个按了没反应的假开关。
 *
 * 为什么不直接接 AVAudioPlayer：
 * 1. 本项目所有 iOS 代码只有 CI 编译验证、没有真机跑过（见本文件其它类的注释）；
 *    而这个 Kotlin/Native 版本的平台库有多个「只有 CI 才知道取不取得到名字」的坑，
 *    本文件里就记录过一次为此白烧 CI 的教训。
 * 2. `AVAudioPlayer.initWithData(...)` 在 K/N 里的构造签名、`NSData` 与 `ByteArray` 的互转
 *    都无法在 Windows 上验证。盲写一旦解析不到，红的是整条 iOS 构建。
 *
 * 接口与 Android 实现都已就位：要启用 iOS 声音，只需用真实实现替换这个类，
 * 数据源用 `com.jianyi.outfit.data.AudioAssets.readMusic()`（两端同一份字节）。
 */
class IosAudioController : AudioController {

    // 恒为 false 的 StateFlow：接口要求它是流（资源异步加载，UI 要订阅）。
    // 这个降级实现永远不加载资源，所以没有「稍后变 true」这回事，值直接固定。
    override val available: StateFlow<Boolean> = MutableStateFlow(false).asStateFlow()

    private val playing = MutableStateFlow(false)
    override val musicPlaying: StateFlow<Boolean> = playing.asStateFlow()

    // 开关照常可写：偏好与接线逻辑在 iOS 上也走同一条路径，以后换真实实现时不必再改调用方
    override var musicOn: Boolean = false
    override var sfxOn: Boolean = false

    override fun onResume() = Unit
    override fun onPause() = Unit
    override fun playEffect(kind: SoundEffect) = Unit
    override fun release() = Unit
}
