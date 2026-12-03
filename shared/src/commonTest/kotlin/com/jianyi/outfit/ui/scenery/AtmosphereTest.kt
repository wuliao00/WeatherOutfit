package com.jianyi.outfit.ui.scenery

import com.jianyi.outfit.engine.HoroscopeEngine
import com.jianyi.outfit.ui.home.signBadgeFor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

/**
 * 天气氛围映射的规则测试。
 *
 * 氛围决定背景上飘的是雨、雪还是星，判错的后果是「下着雪却满屏星星」——
 * 很显眼，而且与自动选景是同一类「优先级顺序容易被改坏」的规则，所以钉住。
 */
class AtmosphereTest {

    private fun atmosphereFor(condition: String, hour: Int = 13) =
        atmosphereForCondition(condition, hour)

    @Test
    fun 降水与雾的判定优先于昼夜() {
        assertEquals(Atmosphere.SNOW, atmosphereFor("中雪"))
        assertEquals(Atmosphere.SNOW, atmosphereFor("雨夹雪"), "含雪即雪")
        assertEquals(Atmosphere.RAIN, atmosphereFor("雷阵雨"))
        assertEquals(Atmosphere.RAIN, atmosphereFor("小雨"))
        assertEquals(Atmosphere.MIST, atmosphereFor("大雾"))
        // 夜里的雨仍然是雨，不能因为「是晚上」就变成满天星
        assertEquals(Atmosphere.RAIN, atmosphereFor("中雨", hour = 23))
    }

    @Test
    fun 夜间无降水时给星空() {
        assertEquals(Atmosphere.STARS, atmosphereFor("晴", hour = 22))
        assertEquals(Atmosphere.STARS, atmosphereFor("多云", hour = 4))
    }

    @Test
    fun 白天且无特殊天气时不指定氛围() {
        // 返回 null 而不是 NONE：调用方据此回退到「按风景兜底」
        assertNull(atmosphereFor("晴", hour = 13))
        assertNull(atmosphereFor("多云", hour = 10))
    }

    @Test
    fun 新风景都有符合气质的兜底氛围() {
        assertEquals(Atmosphere.RAIN, Scenery.BAMBOO_MIST.defaultAtmosphere(), "竹径听雨")
        assertEquals(Atmosphere.PETALS, Scenery.SPRING_MEADOW.defaultAtmosphere(), "春野飞花")
        assertEquals(Atmosphere.PETALS, Scenery.LAVENDER_FIELD.defaultAtmosphere(), "薰衣草田飞花")
        assertEquals(Atmosphere.MIST, Scenery.SEA_OF_CLOUDS.defaultAtmosphere(), "云海流雾")
    }

    @Test
    fun 风景总数已扩充到十四张且键值唯一() {
        assertEquals(14, Scenery.ordered.size, "原 8 张 + 新增 6 张")
        assertEquals(
            Scenery.ordered.size,
            Scenery.ordered.map { it.key }.distinct().size,
            "键值必须唯一：scenery_key 靠它反查"
        )
    }

    @Test
    fun 新增六张风景可按键值反查() {
        assertEquals(Scenery.DESERT_DUSK, Scenery.fromKey("desert_dusk"))
        assertEquals(Scenery.SEA_OF_CLOUDS, Scenery.fromKey("sea_of_clouds"))
        assertEquals(Scenery.SPRING_MEADOW, Scenery.fromKey("spring_meadow"))
        assertEquals(Scenery.LAVENDER_FIELD, Scenery.fromKey("lavender_field"))
        assertEquals(Scenery.INK_MOUNTAINS, Scenery.fromKey("ink_mountains"))
        assertEquals(Scenery.BAMBOO_MIST, Scenery.fromKey("bamboo_mist"))
    }
}

/**
 * 星座徽章映射的不变量。
 *
 * 徽章靠「与引擎同一份 SIGN_ORDER 的下标」取图。这里钉住两件事：
 * 表长必须正好是 12（少一张就有一个星座取不到徽章），且每个星座都要有非空的键。
 */
class SignBadgeAlignmentTest {

    @Test
    fun 引擎的星座表正好十二个且互不重复() {
        val order = HoroscopeEngine.SIGN_ORDER
        assertEquals(12, order.size, "徽章按这张表的下标取图，长度必须正好 12")
        assertEquals(12, order.distinct().size, "重名会让两个星座抢同一张徽章")
    }

    @Test
    fun 每个星座都能拿到自己的下标() {
        HoroscopeEngine.SIGN_ORDER.forEachIndexed { index, name ->
            assertEquals(index, HoroscopeEngine.signIndex(name), "「$name」应能反查到自己的下标")
        }
    }

    @Test
    fun 不在表内的名字查不到下标() {
        assertEquals(-1, HoroscopeEngine.signIndex("天秤座"), "带「座」后缀不是库里的写法")
        assertEquals(-1, HoroscopeEngine.signIndex(""))
        assertEquals(-1, HoroscopeEngine.signIndex("天蝎堂"), "错一个字就查不到")
    }

    @Test
    fun 十二个星座的徽章互不相同() {
        // 全量取一遍：任何一个为 null 都说明表与引擎错位了
        val badges = HoroscopeEngine.SIGN_ORDER.map { signBadgeFor(it) }
        badges.forEachIndexed { index, badge ->
            assertNotEquals(null, badge, "「${HoroscopeEngine.SIGN_ORDER[index]}」没有徽章")
        }
        assertEquals(12, badges.distinct().size, "每个星座一张独立的图")
    }

    @Test
    fun 未知星座名不返回徽章而不是崩() {
        assertNull(signBadgeFor("天秤座"))
        assertNull(signBadgeFor("不存在的星座"))
    }
}
