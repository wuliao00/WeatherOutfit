package com.jianyi.outfit.ui.home

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jianyi.outfit.data.model.LifeIndex
import com.jianyi.outfit.ui.sound.rememberTapFeedback
import com.jianyi.outfit.ui.sound.tapThen
import com.jianyi.outfit.ui.theme.HighTempOrange
import com.jianyi.outfit.ui.theme.LowTempBlue
import com.jianyi.outfit.ui.theme.MotionSpecs
import kotlinx.coroutines.delay

/**
 * 生活指数九宫格。
 *
 * ## 为什么从纵向列表改成 3×3
 * 指数从 5 项扩到 9 项后，纵向列表会把首页拉长一大截，
 * 用户要滚很久才能看到下面的黄历与预报 —— 而这 9 项的价值是「一眼扫完」，
 * 不是「逐条细读」。所以做成九宫格：名称 + 等级两行即可，
 * 建议全文在点开某一格时才显示。
 *
 * 每项仍用 5 个点表示适宜度，而不是画一根进度条：
 * 指数本身是分级结论，用连续条会暗示「3.4 分」这种并不存在的精度。
 */
@Composable
fun LifeIndexList(
    indices: List<LifeIndex>,
    modifier: Modifier = Modifier,
    dark: Boolean = false
) {
    // 点开的格子；同一时刻只展开一项，点别处即切换
    var expandedKey by remember { mutableStateOf<String?>(null) }
    val expanded = indices.firstOrNull { it.key == expandedKey }

    Column(modifier = modifier.fillMaxWidth()) {
        indices.chunked(3).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                row.forEach { index ->
                    LifeIndexCell(
                        index = index,
                        selected = index.key == expandedKey,
                        dark = dark,
                        onClick = {
                            expandedKey = if (index.key == expandedKey) null else index.key
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                // 末行不足 3 个时补空位，保持网格对齐
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
            Spacer(Modifier.height(8.dp))
        }

        // 建议全文：点开哪格显示哪格，不点就都不显示（首页保持紧凑）
        expanded?.let { index ->
            Spacer(Modifier.height(4.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.08f))
                    .padding(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = index.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(Modifier.width(8.dp))
                    ScoreDots(score = index.score, dark = dark)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = index.advice,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 九宫格的一格：名称 + 等级。点按展开建议 */
@Composable
private fun LifeIndexCell(
    index: LifeIndex,
    selected: Boolean,
    dark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tap = rememberTapFeedback()
    Column(
        modifier = modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .background(
                if (selected) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.07f)
                }
            )
            .clickable(onClick = tapThen(tap) { onClick() })
            .padding(vertical = 10.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = index.name,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = index.level,
            style = MaterialTheme.typography.titleSmall,
            color = when {
                index.score >= 4 -> if (dark) LowTempBlue else MaterialTheme.colorScheme.primary
                index.score <= 2 -> HighTempOrange
                else -> MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1
        )
    }
}

/** 五个点：前 score 个实心，其余半透明。逐个错开点亮，视线会自然跟着数过去 */
@Composable
private fun ScoreDots(score: Int, dark: Boolean) {
    val color = if (dark) LowTempBlue else MaterialTheme.colorScheme.primary
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        (1..5).forEach { i ->
            val on = i <= score
            val t = remember { Animatable(0f) }
            LaunchedEffect(on) {
                // 整体不到 130ms：快到人不会觉得「卡」，但能感觉到是一串而不是同时炸开
                delay((i - 1) * 26L)
                t.animateTo(if (on) 1f else 0f, MotionSpecs.follow())
            }
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(
                        color.copy(alpha = if (on) 0.35f + 0.6f * t.value else 0.18f)
                    )
            )
        }
    }
}

/** 「本地估算」角标：这些指数不是接口给的，必须说清楚 */
@Composable
fun EstimatedBadge(modifier: Modifier = Modifier) {
    Text(
        text = "本地估算",
        style = MaterialTheme.typography.labelSmall,
        fontSize = 10.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f))
            .padding(horizontal = 7.dp, vertical = 2.dp)
    )
}
