package com.jianyi.outfit.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/**
 * [runViewModelTest] 在 iOS / Kotlin-Native 上的实现。
 *
 * 与 Android 那份逐行相同 —— 这是刻意的：它只用到 kotlinx-coroutines-test 的
 * 多平台 API（runTest / setMain / UnconfinedTestDispatcher / resetMain），
 * 没有任何平台专属逻辑。分成两份文件只是因为 expect/actual 的规则要求
 * 每个平台各给一份声明，并不是两边的做法不同。
 *
 * ## 为什么会缺这一份
 * commonTest 里声明了 expect，但过去只给 androidUnitTest 写了 actual。
 * expect 放在 commonTest 就意味着「每个平台都必须实现」，于是 iOS 的测试
 * 源集一直编译不过；而生产代码能编过，所以这个缺口长期被挡在
 * `compileTestKotlinIosSimulatorArm64` 这一步，没人注意。
 *
 * ## 补上之后意味着什么
 * HomeViewModelTest、CityViewModelTest 等用例从此会在 iOS 模拟器上**真的执行**，
 * 不再只是「Android 上跑过」。它们此前从未在 Native 上跑过，
 * 如果暴露出平台差异（主线程调度、时间源等），那正是该被看见的问题。
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal actual fun runViewModelTest(testBody: suspend TestScope.() -> Unit) = runTest {
    Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
    try {
        testBody()
    } finally {
        Dispatchers.resetMain()
    }
}
