package com.jianyi.outfit.ui.home

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jianyi.outfit.engine.HoroscopeEngine
import com.jianyi.outfit.shared.res.Res
import com.jianyi.outfit.shared.res.card_almanac
import com.jianyi.outfit.shared.res.card_history
import com.jianyi.outfit.shared.res.card_starlight
import com.jianyi.outfit.shared.res.sign_aquarius
import com.jianyi.outfit.shared.res.sign_aries
import com.jianyi.outfit.shared.res.sign_cancer
import com.jianyi.outfit.shared.res.sign_capricorn
import com.jianyi.outfit.shared.res.sign_gemini
import com.jianyi.outfit.shared.res.sign_leo
import com.jianyi.outfit.shared.res.sign_libra
import com.jianyi.outfit.shared.res.sign_pisces
import com.jianyi.outfit.shared.res.sign_sagittarius
import com.jianyi.outfit.shared.res.sign_scorpio
import com.jianyi.outfit.shared.res.sign_taurus
import com.jianyi.outfit.shared.res.sign_virgo
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/** 今日三卡的头图：与徽章同一套「深蓝夜空 + 金线」视觉语言 */
enum class TodayCardArt(val resId: DrawableResource, val contentDescription: String) {
    ALMANAC(Res.drawable.card_almanac, "卷轴与罗盘插画"),
    HISTORY(Res.drawable.card_history, "怀表与古地图插画"),
    STARLIGHT(Res.drawable.card_starlight, "星盘插画")
}

/**
 * 星座徽章。
 *
 * 顺序**逐项对齐** [HoroscopeEngine.SIGN_ORDER]，靠同一个 index 取图，
 * 而不是在这里再写一遍十二个中文名 —— 那份名单错一个字就会让某张徽章永远取不到。
 * 名字不在表内时返回 null，由调用方决定不显示徽章（而不是崩溃或显示错的星座）。
 */
private val SIGN_BADGES: List<DrawableResource> = listOf(
    Res.drawable.sign_aries,       // 白羊
    Res.drawable.sign_taurus,      // 金牛
    Res.drawable.sign_gemini,      // 双子
    Res.drawable.sign_cancer,      // 巨蟹
    Res.drawable.sign_leo,         // 狮子
    Res.drawable.sign_virgo,       // 处女
    Res.drawable.sign_libra,       // 天秤
    Res.drawable.sign_scorpio,     // 天蝎
    Res.drawable.sign_sagittarius, // 射手
    Res.drawable.sign_capricorn,   // 摩羯
    Res.drawable.sign_aquarius,    // 水瓶
    Res.drawable.sign_pisces       // 双鱼
)

/** 按星座短名取徽章；未知名字返回 null */
fun signBadgeFor(constellation: String): DrawableResource? {
    val index = HoroscopeEngine.signIndex(constellation)
    return SIGN_BADGES.getOrNull(index)
}

/**
 * 卡片头图：上方一条圆角横幅，底边渐隐融进卡片。
 *
 * 插画本身是深蓝底，所以渐隐只做「向下压暗」：它不写死任何具体底色 ——
 * 卡片是玻璃材质，底色随风景变，写死色值会在浅色风景上露出一条色边。
 */
@Composable
fun TodayCardBanner(
    art: TodayCardArt,
    modifier: Modifier = Modifier,
    height: Dp = 116.dp
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(18.dp))
    ) {
        Image(
            painter = painterResource(art.resId),
            contentDescription = art.contentDescription,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.5f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.35f)
                    )
                )
        )
    }
}

/** 圆形星座徽章（金色圆环由底图自带） */
@Composable
fun SignBadge(
    resId: DrawableResource,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp
) {
    Image(
        painter = painterResource(resId),
        contentDescription = contentDescription,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .size(size)
            .clip(CircleShape)
    )
}
