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
 * **这里曾经有一个 `tapThen(tap) { ... }` 辅助函数，已删除，别再加回来。**
 *
 * 它的形状是「返回一个 lambda 的函数」，于是有两种写法长得几乎一样：
 *
 * ```kotlin
 * onClick = tapThen(tap) { doIt() }   // 对：返回的 lambda 被交给框架，点的时候执行
 * onClick = { tapThen(tap) { doIt() } }  // 错：函数体里只是**构造**了那个 lambda 就丢掉
 * ```
 *
 * 第二种写法里 `doIt()` 永远不执行，而 Kotlin 对「构造了 lambda 却不用」既不给警告也不给错误。
 * v2.4.1 接音效时正是把设置页的开关、分段选择器、文字按钮都写成了第二种，
 * 于是设置页**所有**点击回调静默失效，表现是开关纹丝不动 —— 与「触摸被遮挡」一模一样，
 * 排查了三版才定位到（因为每一版都在验证「事件有没有被挡住」，而事件从来没被挡）。
 *
 * 现在的约定：**直接把两句话写开，不给「返回 lambda 的函数」留生存空间**。
 *
 * ```kotlin
 * onClick = { tap(); doIt() }
 * ```
 *
 * 这样写漏掉调用在语法上就不成立（`tap(); doIt()` 少一句就是编译错误或明显的不完整），
 * 而且没有任何「先构造再决定要不要用」的中间态。
 */
