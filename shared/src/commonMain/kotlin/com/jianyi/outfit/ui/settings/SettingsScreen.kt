package com.jianyi.outfit.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.collectAsState
import com.jianyi.outfit.data.HighFrameRateApi
import com.jianyi.outfit.data.LocalAppDependencies
import com.jianyi.outfit.data.model.Gender
import com.jianyi.outfit.data.model.GlassQuality
import com.jianyi.outfit.data.model.SceneryMode
import com.jianyi.outfit.data.model.StylePreference
import com.jianyi.outfit.data.model.TempUnit
import com.jianyi.outfit.data.model.ToleranceLevel
import com.jianyi.outfit.data.model.WindUnit
import com.jianyi.outfit.data.repository.ApiCredentials
import com.jianyi.outfit.platform.installedVersionName
import com.jianyi.outfit.engine.HoroscopeEngine
import com.jianyi.outfit.ui.glass.GlassEmphasis
import com.jianyi.outfit.ui.glass.GlassIconButton
import com.jianyi.outfit.ui.glass.GlassRole
import com.jianyi.outfit.ui.glass.GlassShapes
import com.jianyi.outfit.ui.glass.GlassSurface
import com.jianyi.outfit.ui.glass.glassMaterial
import com.jianyi.outfit.ui.glass.supportsRealtimeBlur
import com.jianyi.outfit.ui.theme.MotionSpecs
import com.jianyi.outfit.ui.scenery.LocalSceneryController
import com.jianyi.outfit.ui.scenery.SceneryGrid
import com.jianyi.outfit.ui.scenery.SceneryStrip
import com.jianyi.outfit.ui.sound.rememberTapFeedback
import com.jianyi.outfit.ui.sound.tapThen
import com.jianyi.outfit.ui.theme.LocalScenery
import kotlin.math.roundToInt

/** 可选的每日推送时刻（点整），与推送时间选择器一一对应 */
private val PUSH_HOUR_OPTIONS = listOf(6, 7, 8, 9)

/**
 * 设置页。
 *
 * 「背景与动效」「玻璃与性能」放在最前面：这两组直接决定用户看到的观感和
 * 手机跑不跑得动，比穿搭偏好更值得先被看到。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    viewModel: SettingsViewModel
) {
    val state by viewModel.uiState.collectAsState()
    val deps = LocalAppDependencies.current
    val controller = LocalSceneryController.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scenery = LocalScenery.current
    val dark = scenery.dark || isSystemInDarkTheme()
    var showBirthday by remember { mutableStateOf(false) }
    // 音频资源是异步加载的：加载完成前 available 为 false，读完会自动重组成可用状态
    val audioAvailable by deps.audio.available.collectAsState()

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    /**
     * 每日推送开关：开的时候才要通知权限。
     * 「Android 13 以下无需申请、以上没授予就弹窗、授予后才真正打开」
     * 全部收在 notificationGate 里，页面只写一条 requestPermission。
     */
    fun onDailyPushToggle(enabled: Boolean) {
        if (!enabled) {
            viewModel.setDailyPush(false)
            return
        }
        deps.notificationGate.requestPermission { granted -> viewModel.setDailyPush(granted) }
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(Modifier.statusBarsPadding().height(60.dp))

            // ===== 背景与动效 =====
            Section("背景与动效") {
                Text(
                    text = "选景方式",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Segments(
                    options = SceneryMode.entries.map { it.label },
                    selectedIndex = SceneryMode.entries.indexOf(state.prefs.sceneryMode),
                    dark = dark,
                    onSelect = { viewModel.setSceneryMode(SceneryMode.entries[it]) }
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = when (state.prefs.sceneryMode) {
                        SceneryMode.AUTO_WEATHER -> "跟随天气自动选景，也可以直接点一张固定下来"
                        SceneryMode.FIXED -> "固定使用下面选中的这一张"
                        SceneryMode.DAILY_ROTATE -> "每天自动轮换一张，与天气无关"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))

                // 固定模式用大图网格更直观；其他模式用胶片条省地方
                if (state.prefs.sceneryMode == SceneryMode.FIXED) {
                    SceneryGrid(
                        current = scenery,
                        onSelect = { picked ->
                            controller?.onUserSelect(picked)
                            viewModel.pinScenery(picked.key)
                        },
                        columns = 2,
                        modifier = Modifier.height(300.dp)
                    )
                } else {
                    SceneryStrip(
                        current = scenery,
                        onSelect = { picked ->
                            controller?.onUserSelect(picked)
                            viewModel.pinScenery(picked.key)
                        }
                    )
                }

                Spacer(Modifier.height(6.dp))
                SwitchRow(
                    title = "滚动视差",
                    subtitle = "背景随列表缓慢反向移动，产生远近层次",
                    checked = state.prefs.parallaxEnabled,
                    onCheckedChange = viewModel::setParallax,
                    dark = dark
                )
                SwitchRow(
                    title = "背景呼吸",
                    subtitle = "极缓慢的缩放漂移，画面更有空气感（略增功耗）",
                    checked = state.prefs.breathingEnabled,
                    onCheckedChange = viewModel::setBreathing,
                    dark = dark
                )
                SwitchRow(
                    title = "天气氛围",
                    subtitle = "按实时天气在背景上落下雨雪、闪烁星光或飘动飞花",
                    checked = state.prefs.atmosphereEnabled,
                    onCheckedChange = viewModel::setAtmosphere,
                    dark = dark
                )
            }

            // ===== 声音 =====
            // 默认关闭：背景音乐会持续占用音频焦点与电量，必须由用户主动开启
            Section("声音") {
                SwitchRow(
                    title = "背景音乐",
                    subtitle = if (audioAvailable) "随风景播放的轻音乐，循环播放（略增耗电）"
                    else "音频尚未就绪或当前设备不支持音频播放",
                    checked = state.prefs.musicEnabled,
                    onCheckedChange = viewModel::setMusic,
                    dark = dark,
                    enabled = audioAvailable
                )
                SwitchRow(
                    title = "操作音效",
                    subtitle = "点击按钮、开关时的轻点声，以及换景、刷新成功的提示音",
                    checked = state.prefs.soundEffectsEnabled,
                    onCheckedChange = viewModel::setSoundEffects,
                    dark = dark,
                    enabled = audioAvailable
                )
            }

            // ===== 玻璃与性能 =====
            Section("玻璃与性能") {
                Text(
                    text = "玻璃模糊档位",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Segments(
                    options = GlassQuality.entries.map { it.label },
                    selectedIndex = GlassQuality.entries.indexOf(state.prefs.glassQuality),
                    dark = dark,
                    onSelect = { viewModel.setGlassQuality(GlassQuality.entries[it]) }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (!supportsRealtimeBlur) {
                        "本机系统低于 Android 12，没有真实背景模糊能力，三档均为静态着色"
                    } else {
                        GlassQuality.entries[state.prefs.glassQuality.ordinal].desc
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(6.dp))
                SwitchRow(
                    title = "高帧率渲染",
                    // 申请通道要 Android 15+ 才有；旧系统上这个开关确实无效，
                    // 与其默默失效，不如直接说明，省得用户开了又疑惑为什么没变化
                    subtitle = frameRateSubtitle(deps.highFrameRate, state.prefs.highFrameRateEnabled),
                    checked = state.prefs.highFrameRateEnabled,
                    onCheckedChange = viewModel::setHighFrameRate,
                    dark = dark
                )
            }

            // ===== 今日信息 =====
            // 三行副标题复述来源性质（推算 / 自撰 / 无依据），与卡片角标同一立场：
            // 用户在这里就该知道要打开的是什么，而不是开了之后才发现。
            Section("今日信息") {
                SwitchRow(
                    title = "黄历",
                    subtitle = "农历 · 干支 · 宜忌，按传统历法推算",
                    checked = state.prefs.almanacCardEnabled,
                    onCheckedChange = viewModel::setAlmanacCard,
                    dark = dark
                )
                SwitchRow(
                    title = "历史上的今天",
                    subtitle = "每天 3 条，史料整理未逐条核实",
                    checked = state.prefs.historyCardEnabled,
                    onCheckedChange = viewModel::setHistoryCard,
                    dark = dark
                )
                SwitchRow(
                    title = "星座运势",
                    subtitle = "娱乐内容，无预测依据",
                    checked = state.prefs.horoscopeCardEnabled,
                    onCheckedChange = viewModel::setHoroscopeCard,
                    dark = dark
                )
                // 生日是可选项：填了卡片与推送就落到用户自己的星座，不填维持
                // 「当天太阳所在的星座」。它不是开关，是取值，所以不用 SwitchRow
                BirthdayRow(
                    month = state.prefs.birthMonth,
                    day = state.prefs.birthDay,
                    onClick = { showBirthday = true }
                )
            }

            // ===== 穿搭偏好 =====
            Section("穿搭偏好") {
                LabeledSegments(
                    label = "耐寒耐热程度",
                    options = ToleranceLevel.entries.map { it.label },
                    selectedIndex = ToleranceLevel.entries.indexOf(state.prefs.coldHeatTolerance),
                    dark = dark,
                    onSelect = { viewModel.setTolerance(ToleranceLevel.entries[it]) }
                )
                LabeledSegments(
                    label = "常用风格",
                    options = StylePreference.entries.map { it.label },
                    selectedIndex = StylePreference.entries.indexOf(state.prefs.style),
                    dark = dark,
                    onSelect = { viewModel.setStyle(StylePreference.entries[it]) }
                )
                LabeledSegments(
                    label = "性别",
                    options = Gender.entries.map { it.label },
                    selectedIndex = Gender.entries.indexOf(state.prefs.gender),
                    dark = dark,
                    onSelect = { viewModel.setGender(Gender.entries[it]) }
                )
            }

            // ===== 单位设置 =====
            Section("单位设置") {
                LabeledSegments(
                    label = "温度单位",
                    options = listOf("℃", "℉"),
                    selectedIndex = TempUnit.entries.indexOf(state.prefs.tempUnit),
                    dark = dark,
                    onSelect = { viewModel.setTempUnit(TempUnit.entries[it]) }
                )
                LabeledSegments(
                    label = "风力单位",
                    options = listOf("级", "m/s"),
                    selectedIndex = WindUnit.entries.indexOf(state.prefs.windUnit),
                    dark = dark,
                    onSelect = { viewModel.setWindUnit(WindUnit.entries[it]) }
                )
            }

            // ===== 通知设置 =====
            Section("通知设置") {
                SwitchRow(
                    title = "每日穿搭推送",
                    subtitle = "按下方设定的时刻每天提醒一次",
                    checked = state.prefs.dailyPushEnabled,
                    onCheckedChange = ::onDailyPushToggle,
                    dark = dark
                )
                LabeledSegments(
                    label = "推送时间",
                    options = PUSH_HOUR_OPTIONS.map { "${it}:00" },
                    selectedIndex = (state.prefs.dailyPushHour - PUSH_HOUR_OPTIONS.first())
                        .coerceIn(0, PUSH_HOUR_OPTIONS.lastIndex),
                    dark = dark,
                    onSelect = { viewModel.setDailyPushHour(PUSH_HOUR_OPTIONS[it]) }
                )
                SwitchRow(
                    title = "极端天气预警",
                    subtitle = "收到暴雨、高温等预警时立即提醒",
                    checked = state.prefs.extremeAlertEnabled,
                    onCheckedChange = viewModel::setExtremeAlert,
                    dark = dark
                )
            }

            // ===== 接口凭证（用户自填，留空回退内置默认） =====
            ApiCredentialsSection(
                credentials = state.apiCredentials,
                dark = dark,
                onSave = viewModel::saveApiCredentials
            )

            // ===== 关于 =====
            Section("关于") {
                TextButtonRow("重新查看使用须知", viewModel::resetDisclaimer)
                // 版本名向安装包要而不是写字面量：这里写死过一次，结果一路没跟上（界面 2.0.0，包已 2.2.0）。
                val versionName = installedVersionName()
                TextButtonRow(if (versionName == null) "版本未知" else "版本 $versionName", null)
                Text(
                    text = "生活指数与紫外线等级由本地规则估算，不是官方发布值。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }

            Spacer(Modifier.height(28.dp).navigationBarsPadding())
        }

        // 悬浮玻璃顶栏
        Box(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Box(
                Modifier
                    .matchParentSize()
                    .glassBar(dark)
            )
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                GlassIconButton(
                    icon = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    onClick = onBack,
                    dark = dark
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "设置",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        if (showBirthday) {
            BirthdayPickerDialog(
                month = state.prefs.birthMonth,
                day = state.prefs.birthDay,
                dark = dark,
                onConfirm = { m, d ->
                    viewModel.setBirthday(m, d)
                    showBirthday = false
                },
                onClear = {
                    viewModel.clearBirthday()
                    showBirthday = false
                },
                onDismiss = { showBirthday = false }
            )
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 10.dp)
        )
    }
}

/* ============ 局部组件 ============ */

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        emphasis = GlassEmphasis.REGULAR,
        role = GlassRole.CARD,
        dark = LocalScenery.current.dark || isSystemInDarkTheme(),
        contentPadding = PaddingValues(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium
            )
            content()
        }
    }
}

@Composable
private fun LabeledSegments(
    label: String,
    options: List<String>,
    selectedIndex: Int,
    dark: Boolean,
    onSelect: (Int) -> Unit
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(8.dp))
        Segments(options = options, selectedIndex = selectedIndex, dark = dark, onSelect = onSelect)
    }
}

/**
 * 自绘分段选择器。
 *
 * 没用 Material3 的 SingleChoiceSegmentedButtonRow，是因为它在半透明玻璃上
 * 分隔线会和填充色互相打架；这里改成「一块滑块 + 若干标签」，
 * 滑块位置由弹簧驱动连续位移 —— 切换时是滑过去的，不是跳过去的。
 */
@Composable
private fun Segments(
    options: List<String>,
    selectedIndex: Int,
    dark: Boolean,
    onSelect: (Int) -> Unit
) {
    var trackWidth by remember { mutableIntStateOf(0) }
    val slider = remember { Animatable(0f) }
    val tap = rememberTapFeedback()
    LaunchedEffect(selectedIndex, options.size) {
        slider.animateTo(selectedIndex.toFloat(), MotionSpecs.follow())
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .onSizeChanged { trackWidth = it.width }
    ) {
        if (trackWidth > 0) {
            val segPx = trackWidth / options.size.toFloat()
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .fillMaxWidth(1f / options.size)
                    .fillMaxHeight()
                    .graphicsLayer { translationX = slider.value * segPx }
                    .padding(3.dp)
                    .glassCard(dark)
            )
        }
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { index, option ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxSize()
                        .clickable { tapThen(tap) { onSelect(index) } },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = option,
                        style = MaterialTheme.typography.titleSmall,
                        fontSize = 13.sp,
                        fontWeight = if (index == selectedIndex) FontWeight.Medium else FontWeight.Normal,
                        color = if (index == selectedIndex) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}



/**
 * 高帧率开关的说明文案：把「平台到底收下了哪条通道」直接写出来。
 *
 * 只写"已开启"不够 —— 帧率请求是可以被系统整个否决的，用户看到写着开启、
 * 系统浮层却显示 90Hz 时无从判断是开关没生效、还是系统根本不给。
 * 数字一律取自 FrameRate 读回来的状态，不在这里重新算 peak()：
 * 申请发生在 MainActivity 的 SideEffect 里，现算会把"以为会发的"当成"已经发的"。
 */
@Composable
private fun frameRateSubtitle(api: HighFrameRateApi, enabled: Boolean): String {
    if (!api.isSupported) {
        return "本机系统未提供帧率申请通道（需 Android 12+），此项暂不生效"
    }
    if (!enabled) return "已关闭：把刷新率选择权交回系统（更省电）"
    val exact = api.requestedHz.roundToInt()
    val locked = api.lockedHz.roundToInt()
    return when {
        api.exactChannelAccepted && api.lockedModeId != 0 ->
            "已锁档并向系统申请 ${exact}Hz（面板顶档）；最终档位仍由系统裁决，" +
                "省电模式与机身温度会把它压回去"

        api.lockedModeId != 0 ->
            "已锁定 ${locked}Hz 面板档位；本机精确帧率通道未开放，锁档是唯一生效的那条"

        api.usedCategoryFallback ->
            "已申请高帧率类别档（本机读不到面板档位，具体 Hz 交由系统翻译）"

        else ->
            "已请求高帧率，等待系统裁决（这一帧还没读到面板档位）"
    }
}

/** 顶栏玻璃 */
@Composable
private fun Modifier.glassBar(dark: Boolean): Modifier = glassMaterial(
    shape = GlassShapes.bar,
    emphasis = GlassEmphasis.THIN,
    role = GlassRole.BAR,
    dark = dark,
    bodyAlpha = 0.72f
)

/** 输入框在玻璃上要透明底，否则会露出一块不透明的白矩形 */
@Composable
private fun glassFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
    unfocusedBorderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
    focusedContainerColor = Color.Transparent,
    unfocusedContainerColor = Color.Transparent,
    cursorColor = MaterialTheme.colorScheme.primary
)

/**
 * 接口凭证表单：自填 appid / appkey / apiurl 覆盖内置公共凭证。
 *
 * 留空即回退内置默认。三个输入框的本地态只在首次拿到凭证时初始化，
 * 否则用户每敲一个字都会被 DataStore 回流覆盖回去。
 */
@Composable
private fun ApiCredentialsSection(
    credentials: ApiCredentials?,
    dark: Boolean,
    onSave: (id: String, key: String, apiUrl: String) -> Unit
) {
    var idText by rememberSaveable { mutableStateOf("") }
    var keyText by rememberSaveable { mutableStateOf("") }
    var urlText by rememberSaveable { mutableStateOf("") }
    var initialized by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(credentials) {
        if (credentials != null && !initialized) {
            initialized = true
            idText = credentials.id
            keyText = credentials.key
            urlText = credentials.apiUrl
        }
    }

    Section("接口凭证（可选）") {
        Text(
            text = "留空使用内置公共测试凭证（全站共享频次）；" +
                "在 apihz.cn 注册后自填个人 id / key 可获独享频次。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        OutlinedTextField(
            value = idText,
            onValueChange = { idText = it },
            singleLine = true,
            label = { Text("appid (id)") },
            placeholder = { Text("默认内置") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            colors = glassFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = keyText,
            onValueChange = { keyText = it },
            singleLine = true,
            label = { Text("appkey (key)") },
            placeholder = { Text("默认内置") },
            colors = glassFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = urlText,
            onValueChange = { urlText = it },
            singleLine = true,
            label = { Text("接口地址 (apiurl)") },
            placeholder = { Text("https://cn.apihz.cn/") },
            colors = glassFieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        Text(
            text = "保存凭证",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onSave(idText, keyText, urlText) }
                .padding(vertical = 8.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}

/** 卡片玻璃 */
@Composable
private fun Modifier.glassCard(dark: Boolean): Modifier = glassMaterial(
    shape = RoundedCornerShape(15.dp),
    emphasis = GlassEmphasis.ULTRA_THIN,
    role = GlassRole.CARD,
    dark = dark
)

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    dark: Boolean,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.5f)
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f)
            )
        }
        Spacer(Modifier.width(10.dp))
        // 开关被置灰时不接音效：按了没反应的开关不该出声
        val tap = rememberTapFeedback()
        val onToggle: (Boolean) -> Unit =
            if (enabled) ({ next -> tapThen(tap) { onCheckedChange(next) } })
            else onCheckedChange
        Switch(
            checked = checked,
            onCheckedChange = onToggle,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                // 轨道在半透明玻璃上要够重才看得出边界
                uncheckedTrackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.32f),
                checkedTrackColor = MaterialTheme.colorScheme.primary
            )
        )
    }
}

@Composable
private fun TextButtonRow(text: String, onClick: (() -> Unit)?) {
    val tap = rememberTapFeedback()
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = if (onClick != null) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .clickable(enabled = onClick != null) { onClick?.let { handler -> tapThen(tap) { handler() } } }
            .padding(vertical = 8.dp)
    )
}

/* ============ 生日（我的星座） ============ */

/**
 * 生日行：不是开关、是取值，所以不用 SwitchRow。
 * 副标题直接给出**推算出来的星座**（与星座卡同一套 tyme4kt 边界），填过才有「我的星座」。
 */
@Composable
private fun BirthdayRow(month: Int, day: Int, onClick: () -> Unit) {
    val sign = if (month in 1..12 && day in 1..31) HoroscopeEngine.signForBirthday(month, day) else null
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = "我的星座",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                // 未设置时不写「未设置」三个字了事：顺带说清填了有什么用
                text = if (sign != null) {
                    "${sign}座 · ${month}月${day}日"
                } else {
                    "未设置 · 填出生日期后，卡片与每日推送按你的星座出内容"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = "修改",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary
        )
    }
}

/**
 * 生日选择：月、日两组 chip。
 *
 * 只给月份是不够的——星座跨月（10月23日仍是天秤、10月24日才是天蝎），
 * 所以必须让用户选到日；日的上限随月份变（2 月放到 29，闰年那天也归双鱼）。
 * 不填也能用（退回当天太阳星座），所以留「清除」。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BirthdayPickerDialog(
    month: Int,
    day: Int,
    dark: Boolean,
    onConfirm: (Int, Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    // 默认给一个有效初值：这里只是选择器的起点，不是对用户的猜测（不点确定就不会落盘）
    var m by remember { mutableIntStateOf(if (month in 1..12) month else 10) }
    var d by remember { mutableIntStateOf(if (day in 1..31) day else 12) }
    val maxDay = daysInMonth(m)
    if (d > maxDay) d = maxDay

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.Center
    ) {
        GlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            emphasis = GlassEmphasis.REGULAR,
            role = GlassRole.CARD,
            dark = dark
        ) {
            Text(
                text = "我的星座",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "只填月份定不了星座（星座跨月），所以月和日都要",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "月",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                (1..12).forEach { i ->
                    PickerChip(text = "$i", selected = i == m, dark = dark) { m = i }
                }
            }
            Text(
                text = "日",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                (1..maxDay).forEach { i ->
                    PickerChip(text = "$i", selected = i == d, dark = dark) { d = i }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PickerChip(text = "清除", selected = false, dark = dark, onClick = onClear)
                Spacer(Modifier.weight(1f))
                val sign = HoroscopeEngine.signForBirthday(m, d)
                if (sign != null) {
                    Text(
                        text = "${sign}座",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                PickerChip(text = "确定", selected = true, dark = dark) { onConfirm(m, d) }
            }
        }
    }
}

/** 选择器里的小胶囊：选中态用一层稍厚的玻璃，未选中用极薄，靠「厚度」而不是描边区分 */
@Composable
private fun PickerChip(
    text: String,
    selected: Boolean,
    dark: Boolean,
    onClick: () -> Unit
) {
    GlassSurface(
        emphasis = if (selected) GlassEmphasis.THIN else GlassEmphasis.ULTRA_THIN,
        shape = GlassShapes.bar,
        role = GlassRole.BAR,
        dark = dark,
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 某月的天数：2 月按 29 放（闰日出生的用户不该被这个选择器挡住） */
private fun daysInMonth(month: Int): Int = when (month) {
    1, 3, 5, 7, 8, 10, 12 -> 31
    4, 6, 9, 11 -> 30
    else -> 29
}
