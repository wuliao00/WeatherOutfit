package com.jianyi.outfit.ui.scenery

import androidx.compose.ui.graphics.Color
import com.jianyi.outfit.shared.res.*
import org.jetbrains.compose.resources.DrawableResource

/**
 * 内置风景主题：每一套都对应一种天气/时段气质。
 *
 * sky / ground / accent 三个颜色是从对应图片上、中、下三段实测采样得到的
 * （见 tools/scenery_colors.py），不是手调的近似值——这样状态栏底色、
 * 玻璃描边色和背景不会出现「色差边」。
 *
 * resId 从 Android 的 @DrawableRes Int 换成了 CMP 的 DrawableResource：
 * 图片也从 app/src/main/res/drawable-nodpi/ 搬到了
 * shared/src/commonMain/composeResources/drawable/，两端共用同一份资源与同一份表。
 */
enum class Scenery(
    val key: String,
    val resId: DrawableResource,
    val label: String,
    val poetic: String,
    val sky: Color,
    val ground: Color,
    val accent: Color,
    /** 深色调风景：前景文字走亮色，遮罩方向也要反过来 */
    val dark: Boolean
) {
    DAWN_RIDGE(
        key = "dawn_ridge",
        resId = Res.drawable.bg_dawn_ridge,
        label = "晨山云海",
        poetic = "天光初开，山脊浮在云上",
        sky = Color(0xFFD8DCD6),
        ground = Color(0xFF9B9B94),
        accent = Color(0xFFE4CDB4),
        dark = false
    ),
    ALPINE_LAKE(
        key = "alpine_lake",
        resId = Res.drawable.bg_alpine_lake,
        label = "高山静湖",
        poetic = "水面如镜，山色倒映",
        sky = Color(0xFFBDCFC6),
        ground = Color(0xFFA3B9B5),
        accent = Color(0xFF72A5BE),
        dark = false
    ),
    FOREST_LIGHT(
        key = "forest_light",
        resId = Res.drawable.bg_forest_light,
        label = "林间晨光",
        poetic = "光落在针叶林里",
        sky = Color(0xFF6B7268),
        ground = Color(0xFF4D5548),
        accent = Color(0xFF9AA484),
        dark = true
    ),
    COAST_SUNSET(
        key = "coast_sunset",
        resId = Res.drawable.bg_coast_sunset,
        label = "海岸暮色",
        poetic = "潮线退去，余温未散",
        sky = Color(0xFFD0B4AA),
        ground = Color(0xFFBDA08F),
        accent = Color(0xFFDDAA88),
        dark = false
    ),
    RAIN_HILLS(
        key = "rain_hills",
        resId = Res.drawable.bg_rain_hills,
        label = "烟雨青峦",
        poetic = "雨雾在岭间流动",
        sky = Color(0xFF869BA4),
        ground = Color(0xFF3E4E46),
        accent = Color(0xFF829AA9),
        dark = true
    ),
    SNOW_PINE(
        key = "snow_pine",
        resId = Res.drawable.bg_snow_pine,
        label = "雪原松林",
        poetic = "落雪无声，天地一色",
        sky = Color(0xFFD9E1E0),
        ground = Color(0xFFC2CACA),
        accent = Color(0xFFBBCDD2),
        dark = false
    ),
    NIGHT_STARS(
        key = "night_stars",
        resId = Res.drawable.bg_night_stars,
        label = "星野银河",
        poetic = "夜色沉在山脊背后",
        sky = Color(0xFF0F2234),
        ground = Color(0xFF2F5C82),
        accent = Color(0xFF3F7EB0),
        dark = true
    ),
    AUTUMN_VALLEY(
        key = "autumn_valley",
        resId = Res.drawable.bg_autumn_valley,
        label = "秋谷层林",
        poetic = "层林染透，风里有凉意",
        sky = Color(0xFFB2A89A),
        ground = Color(0xFF604937),
        accent = Color(0xFF8D643B),
        dark = true
    ),
    DESERT_DUSK(
        key = "desert_dusk",
        resId = Res.drawable.bg_desert_dusk,
        label = "大漠落日",
        poetic = "沙脊蜿蜒，暮色被风抹平",
        sky = Color(0xFF8794B2),
        ground = Color(0xFF83634F),
        accent = Color(0xFFEBA174),
        dark = false
    ),
    SEA_OF_CLOUDS(
        key = "sea_of_clouds",
        resId = Res.drawable.bg_sea_of_clouds,
        label = "峰顶云海",
        poetic = "云涛漫过峰顶，只余一线天光",
        sky = Color(0xFFD1E0EB),
        ground = Color(0xFF344048),
        accent = Color(0xFF416477),
        dark = false
    ),
    SPRING_MEADOW(
        key = "spring_meadow",
        resId = Res.drawable.bg_spring_meadow,
        label = "春野晨雾",
        poetic = "雾还没散，花已经开了",
        sky = Color(0xFFC2CDE5),
        ground = Color(0xFF536347),
        accent = Color(0xFF9FB3D5),
        dark = false
    ),
    LAVENDER_FIELD(
        key = "lavender_field",
        resId = Res.drawable.bg_lavender_field,
        label = "薰衣草暮田",
        poetic = "紫色一直铺到天边",
        sky = Color(0xFFB59ED7),
        ground = Color(0xFF261F34),
        accent = Color(0xFF8980CA),
        dark = true
    ),
    INK_MOUNTAINS(
        key = "ink_mountains",
        resId = Res.drawable.bg_ink_mountains,
        label = "水墨江山",
        poetic = "远山如黛，湖面替天空留白",
        sky = Color(0xFFF6F3EF),
        ground = Color(0xFF939F9E),
        accent = Color(0xFF56777D),
        dark = false
    ),
    BAMBOO_MIST(
        key = "bamboo_mist",
        resId = Res.drawable.bg_bamboo_mist,
        label = "竹径听雨",
        poetic = "石板路湿了，竹叶还在滴水",
        sky = Color(0xFF607467),
        ground = Color(0xFF414F49),
        accent = Color(0xFF536C3F),
        dark = true
    );

    companion object {
        /** 兜底主题：数据未加载时展示 */
        val DEFAULT = ALPINE_LAKE

        val ordered: List<Scenery> = entries.toList()

        fun fromKey(key: String?): Scenery? =
            entries.firstOrNull { it.key == key }

        /** 用于「每日轮换」：同一天内结果稳定，跨天自动换景 */
        fun forDay(dayOfYear: Int): Scenery =
            ordered[((dayOfYear % ordered.size) + ordered.size) % ordered.size]
    }
}
