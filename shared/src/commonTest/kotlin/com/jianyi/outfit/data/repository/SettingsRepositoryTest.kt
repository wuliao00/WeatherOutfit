package com.jianyi.outfit.data.repository

import com.jianyi.outfit.data.model.SceneryMode
import com.jianyi.outfit.data.model.TempUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 设置仓库的"钉子"测试。
 *
 * 这层刚从 Android 的 DataStore 代码里拆出来，而它管的是**用户设置本身**：
 * 键名或值类型一旦改动，Android 老用户升级后就读不回原值，
 * 且读取异常会被后端的 catch 兜成"全部恢复默认" —— 不崩溃，只是悄悄丢设置。
 * 所以这里钉的不是业务逻辑，而是**落盘契约**：键名、类型、删键语义、默认值。
 *
 * 用假后端（内存 Map）跑，commonTest 里两端都能执行。
 */
class SettingsRepositoryTest {

    /** 与真实后端同语义的假实现：null 表示删键，整批改动一次生效 */
    private class FakeBackend(initial: Map<String, Any> = emptyMap()) : PreferenceBackend {
        val current = MutableStateFlow(initial)

        override val entries: MutableStateFlow<Map<String, Any>> = current

        override suspend fun edit(block: MutableMap<String, Any?>.() -> Unit) {
            val draft = current.value.toMutableMap<String, Any?>()
            draft.block()
            current.value = draft.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
        }
    }

    @Test
    fun 空偏好全部落到默认值() = runTest {
        val prefs = SettingsRepositoryImpl(FakeBackend()).preferences.first()
        assertEquals(TempUnit.CELSIUS, prefs.tempUnit, "温度默认摄氏")
        assertEquals(8, prefs.dailyPushHour, "默认推送时刻是 UserPreferences 里那个 8 点")
        assertTrue(prefs.extremeAlertEnabled, "极端天气预警默认开")
        assertTrue(prefs.parallaxEnabled && prefs.breathingEnabled && prefs.highFrameRateEnabled)
        assertFalse(prefs.dailyPushEnabled, "每日推送默认关（要先授权通知）")
    }

    @Test
    fun 生日成对落盘且清除是删键() = runTest {
        val backend = FakeBackend()
        val repo = SettingsRepositoryImpl(backend)

        // 没写过 = 未设置：卡片与推送都退回「当天太阳所在的星座」
        assertFalse(repo.preferences.first().hasBirthday, "空偏好下不该有生日")

        repo.setBirthday(10, 23)
        assertEquals(10, backend.current.value["birth_month"], "月按 Int 落盘，与既有键风格一致")
        assertEquals(23, backend.current.value["birth_day"])
        assertTrue(repo.preferences.first().hasBirthday)

        // 越界值就地夹住：脏数据不该进盘（12 月 31 日是合法上界）
        repo.setBirthday(13, 40)
        assertEquals(12, backend.current.value["birth_month"])
        assertEquals(31, backend.current.value["birth_day"])

        repo.clearBirthday()
        assertFalse("birth_month" in backend.current.value, "清除 = 删键（与 scenery_key 同语义）")
        assertFalse("birth_day" in backend.current.value)
        assertFalse(repo.preferences.first().hasBirthday)
    }

    @Test
    fun 只写了月份不算设置好生日() = runTest {
        // 盘上只有月份（历史脏数据或手改）时不能当已设置：只填月份定不了星座（星座跨月），
        // 拿它去推星座等于把半个月的人判错
        val prefs = SettingsRepositoryImpl(FakeBackend(mapOf("birth_month" to 10))).preferences.first()
        assertFalse(prefs.hasBirthday, "月日必须成对才算已设置")
    }

    @Test
    fun 写入用的是历史那套键名与值类型() = runTest {
        val backend = FakeBackend()
        val repo = SettingsRepositoryImpl(backend)
        repo.setTempUnit(TempUnit.FAHRENHEIT)
        repo.setDailyPushHour(7)
        repo.setDailyPush(true)
        repo.setSceneryMode(SceneryMode.FIXED)

        val saved = backend.current.value
        assertEquals("FAHRENHEIT", saved["temp_unit"], "键名与 Android 侧 stringPreferencesKey 时代一致")
        assertEquals(7, saved["daily_push_hour"], "推送时刻仍然是 Int —— 改成 Long 会换掉落盘字段类型")
        assertEquals(true, saved["daily_push"])
        assertEquals("FIXED", saved["scenery_mode"])
    }

    @Test
    fun 推送小时夹在零到二十三() = runTest {
        val backend = FakeBackend()
        SettingsRepositoryImpl(backend).apply {
            setDailyPushHour(25)
            setExtremeAlert(false)
        }
        assertEquals(23, backend.current.value["daily_push_hour"])
        SettingsRepositoryImpl(backend).setDailyPushHour(-4)
        assertEquals(0, backend.current.value["daily_push_hour"])
        assertFalse(backend.current.value["extreme_alert"] as Boolean)
    }

    @Test
    fun 空白凭证与空手选风景都是删键而不是写空串() = runTest {
        val backend = FakeBackend(
            mapOf(
                "api_id" to "123", "api_key" to "abc", "api_url" to "https://x/",
                "scenery_key" to "mountain_snow", "disclaimer_accepted" to true
            )
        )
        val repo = SettingsRepositoryImpl(backend)

        repo.setApiCredentials(id = "   ", key = "", apiUrl = "\t")
        assertFalse("api_id" in backend.current.value, "留空表示不覆盖内置默认，必须删键")
        assertFalse("api_key" in backend.current.value)
        assertFalse("api_url" in backend.current.value)

        repo.setSceneryKey(null)
        assertFalse("scenery_key" in backend.current.value, "清除手选风景 = 回到跟随天气")

        repo.setDisclaimerAccepted(false)
        assertFalse("disclaimer_accepted" in backend.current.value, "重置后下次启动要重新弹须知")

        repo.setDisclaimerAccepted(true)
        assertEquals(true, backend.current.value["disclaimer_accepted"])
    }

    @Test
    fun 无法识别的枚举值回退默认而不抛() = runTest {
        // 模拟"版本回退"或用户数据被外部改坏：值存在但不是任何合法枚举名
        val backend = FakeBackend(mapOf("temp_unit" to "开尔文", "glass_quality" to "ULTRA"))
        val prefs = SettingsRepositoryImpl(backend).preferences.first()
        assertEquals(TempUnit.CELSIUS, prefs.tempUnit)
        assertEquals("REALTIME", prefs.glassQuality.name)
    }

    @Test
    fun 改过的设置在重新读取时保持一致() = runTest {
        val backend = FakeBackend()
        val repo = SettingsRepositoryImpl(backend)
        repo.setTempUnit(TempUnit.FAHRENHEIT)
        repo.setSceneryKey("sea_sunset")
        repo.setApiCredentials("id1", "key1", "https://api.example/")

        val creds = repo.apiCredentials.first()
        assertEquals("id1" to "key1", creds.id to creds.key)
        assertEquals("https://api.example/", creds.apiUrl)

        val prefs = repo.preferences.first()
        assertEquals(TempUnit.FAHRENHEIT, prefs.tempUnit)
        assertEquals("sea_sunset", prefs.sceneryKey)
    }

    @Test
    fun 三张卡开关默认全开且互不影响() = runTest {
        val repo = SettingsRepositoryImpl(FakeBackend())
        val defaults = repo.preferences.first()
        assertTrue(defaults.almanacCardEnabled, "三张卡默认开：首页信息不该藏在设置里")
        assertTrue(defaults.historyCardEnabled)
        assertTrue(defaults.horoscopeCardEnabled)

        repo.setAlmanacCardEnabled(false)
        repo.setHistoryCardEnabled(false)

        val after = repo.preferences.first()
        assertFalse(after.almanacCardEnabled)
        assertFalse(after.historyCardEnabled)
        assertTrue(after.horoscopeCardEnabled, "三个开关互相独立")
    }

    /**
     * 显式关过的人不能被新默认值顶回去。
     *
     * 这是改默认值时最容易踩的坑：把 `?: false` 改成 `?: true` 之后，
     * 只有「盘上根本没这个键」的用户吃到新默认；写过 `false` 的键会被原样读回。
     * 老用户当年主动关掉过这三张卡，升级后必须还是关的 —— 否则等于替他做了决定。
     */
    @Test
    fun 显式关过的三张卡升级后仍是关的() = runTest {
        val repo = SettingsRepositoryImpl(FakeBackend())
        repo.setAlmanacCardEnabled(false)
        repo.setHistoryCardEnabled(false)
        repo.setHoroscopeCardEnabled(false)

        // 模拟升级：重新建一个仓库读同一个盘
        val afterUpgrade = SettingsRepositoryImpl(FakeBackend(
            mapOf("card_almanac" to false, "card_history" to false, "card_horoscope" to false)
        )).preferences.first()

        assertFalse(afterUpgrade.almanacCardEnabled, "盘上写着 false 就必须读到 false，不能被新默认覆盖")
        assertFalse(afterUpgrade.historyCardEnabled)
        assertFalse(afterUpgrade.horoscopeCardEnabled)
    }

    @Test
    fun 三张卡开关的落盘键名与值类型钉死() = runTest {
        val backend = FakeBackend()
        val repo = SettingsRepositoryImpl(backend)
        repo.setAlmanacCardEnabled(true)
        repo.setHistoryCardEnabled(true)
        repo.setHoroscopeCardEnabled(true)

        val saved = backend.current.value
        assertEquals(true, saved["card_almanac"], "发过版后再改名换型，老用户的开关会静默回到关")
        assertEquals(true, saved["card_history"])
        assertEquals(true, saved["card_horoscope"])
    }

    @Test
    fun 氛围粒子默认开而声音默认关() = runTest {
        val defaults = SettingsRepositoryImpl(FakeBackend()).preferences.first()
        // 氛围是这次升级的主要内容，且只是画面效果，默认开
        assertTrue(defaults.atmosphereEnabled, "氛围粒子默认开")
        // 会出声的东西不该升级后凭空响起：两个声音开关默认都必须是关
        assertFalse(defaults.musicEnabled, "背景音乐默认关：老用户升级后不能突然响音乐")
        assertFalse(defaults.soundEffectsEnabled, "操作音效默认关")
    }

    @Test
    fun 氛围与声音的落盘键名与值类型钉死() = runTest {
        val backend = FakeBackend()
        val repo = SettingsRepositoryImpl(backend)
        repo.setAtmosphereEnabled(false)
        repo.setMusicEnabled(true)
        repo.setSoundEffectsEnabled(true)

        val saved = backend.current.value
        assertEquals(false, saved["atmosphere"], "发过版后改名换型，老用户的设置会静默回到默认")
        assertEquals(true, saved["music"])
        assertEquals(true, saved["sound_effects"])

        val prefs = repo.preferences.first()
        assertFalse(prefs.atmosphereEnabled)
        assertTrue(prefs.musicEnabled && prefs.soundEffectsEnabled)
    }
}
