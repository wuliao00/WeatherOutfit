package com.jianyi.outfit.ui.settings

/**
 * 开关的点击接线：返回一个「收到新状态就落盘」的回调。
 *
 * 抽成函数是为了让「回调到底会不会被调用」变成**可单测的行为**，
 * 而不是只能靠人读代码确认。
 *
 * 背景（v2.4.1 → v2.4.3 三个版本没修好的那个 bug）：
 * 当时这里写成
 * ```
 * if (enabled) ({ next -> tapThen(tap) { onCheckedChange(next) } }) else onCheckedChange
 * ```
 * 而 `tapThen` 是**返回** lambda 的函数，所以 lambda 体里只是构造了一个 lambda 就丢掉，
 * `onCheckedChange(next)` 从不执行。Kotlin 不对「构造了 lambda 却不用」报错，
 * 于是设置页所有开关点了纹丝不动 —— 而 Switch 是受控组件，
 * 状态不写它就不动，表现和「触摸事件被遮挡」一模一样。
 * 那三版每版都在验证「事件有没有被挡」，事件从来没被挡。
 *
 * 约定：`enabled = false` 时**不接音效**（按了没反应的开关不该出声），
 * 但仍要把回调原样交出去 —— 置灰由 Switch 自己的 `enabled` 参数负责。
 */
internal fun toggleHandler(
    enabled: Boolean,
    tap: () -> Unit,
    onCheckedChange: (Boolean) -> Unit
): (Boolean) -> Unit = if (enabled) {
    { next ->
        tap()
        onCheckedChange(next)
    }
} else {
    onCheckedChange
}
