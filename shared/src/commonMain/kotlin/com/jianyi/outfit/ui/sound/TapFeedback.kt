package com.jianyi.outfit.ui.sound

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.jianyi.outfit.data.LocalAppDependencies
import com.jianyi.outfit.data.SoundEffect

/**
 * 轻点音效。
 *
 * 给按钮、开关、分段选择器的点击回调包一层，用户按下时播一声很短的提示音。
 *
 * 三条约定：
 * 1. **是否真的出声由播放器决定**：用户在设置里关掉「操作音效」、应用在后台、
 *    或者包里没有音频文件时，[com.jianyi.outfit.data.AudioController.playEffect] 自己就是空操作，
 *    这里不需要再判断一遍，也就不会出现两份开关。
 * 2. **只在「用户主动点」的地方调用**。自动发生的事（数据加载完、页面切换、
 *    定时任务到点）不要响 —— 用户没有做动作，却听到声音，只会觉得吵。
 * 3. 长按不在这里处理：长按是「按住不放」，松手时的那一下不属于轻点。
 */
@Composable
fun rememberTapFeedback(): () -> Unit {
    val audio = LocalAppDependencies.current.audio
    return remember(audio) { { audio.playEffect(SoundEffect.TAP) } }
}

/**
 * 返回「先响一声轻点，再执行 [onClick]」的回调。
 *
 * @param tap 由 [rememberTapFeedback] 提供
 */
inline fun tapThen(crossinline tap: () -> Unit, crossinline onClick: () -> Unit): () -> Unit = {
    tap()
    onClick()
}
