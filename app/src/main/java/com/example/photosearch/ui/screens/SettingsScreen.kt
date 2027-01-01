package com.example.photosearch.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.provider.Settings
import com.example.photosearch.data.AppConfig
import com.example.photosearch.ml.VisionLanguageAnalyzer
import com.example.photosearch.ml.VlmEndpoint
import com.example.photosearch.search.MatchAccuracy
import kotlinx.coroutines.launch
import com.example.photosearch.search.VlmMode
import com.example.photosearch.ui.theme.*
import kotlin.math.roundToInt

/**
 * v3.11.0：把「启用云端 AI 分析」的单个开关升级为完整的大模型使用策略：
 * 可以选择使用 / 不使用，以及哪些照片交给大模型；并新增不依赖大模型的
 * 本地准确度增强开关。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    context: android.content.Context,
    onBack: () -> Unit,
    onOpenAbout: () -> Unit = {},
    onOpenHelp: () -> Unit = {},
    onBackgroundWatchChanged: (Boolean) -> Unit = {},
    onVlmConfigChanged: () -> Unit = {},
    // v3.12.1：换模型后提供「用新配置重新分析全部」入口，避免配置改了却不生效
    onReanalyzeAll: () -> Unit = {},
    // v3.16：作为底部标签页嵌入时隐藏独立 TopAppBar
    embedded: Boolean = false
) {
    var apiKey by remember { mutableStateOf(AppConfig.getApiKey(context)) }
    var apiProvider by remember { mutableStateOf(AppConfig.getApiProvider(context)) }
    // v3.12.0：接口地址与模型名可自由配置（覆盖预设或自定义任意 OpenAI 兼容服务）
    var apiBaseUrl by remember { mutableStateOf(AppConfig.getVlmBaseUrl(context)) }
    var modelName by remember { mutableStateOf(AppConfig.getVlmModel(context)) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    // v3.12.1：换模型后的「不会自动重跑」提示与全量重跑二次确认
    var configHint by remember { mutableStateOf<String?>(null) }
    var showReanalyzeConfirm by remember { mutableStateOf(false) }
    val testScope = rememberCoroutineScope()
    var modeId by remember { mutableStateOf(AppConfig.getVlmModeId(context)) }
    var thresholdPct by remember {
        mutableStateOf((AppConfig.getUncertainThreshold(context) * 100).toInt().toString())
    }
    var wifiOnly by remember { mutableStateOf(AppConfig.isVlmWifiOnly(context)) }
    var localEnhance by remember { mutableStateOf(AppConfig.isLocalEnhanceEnabled(context)) }
    // v3.13.0：大模型理解搜索意图（独立于照片分析的大模型开关）
    var llmIntentEnabled by remember { mutableStateOf(AppConfig.isLlmIntentEnabled(context)) }
    // v3.17.0：打开搜索结果时按需定位目标框
    var llmGroundingEnabled by remember { mutableStateOf(AppConfig.isLlmGroundingEnabled(context)) }
    // v3.11.4：搜索准确度（标签与关键字的匹配度门槛）
    var matchAccuracy by remember { mutableStateOf(AppConfig.getMatchAccuracy(context)) }
    var parallelism by remember { mutableStateOf(AppConfig.getAnalysisParallelism(context)) }
    var segmentSize by remember { mutableStateOf(AppConfig.getSegmentSize(context).toString()) }
    var autoResume by remember { mutableStateOf(AppConfig.isAutoResumeEnabled(context)) }
    var backgroundWatch by remember { mutableStateOf(AppConfig.isBackgroundWatchEnabled(context)) }
    var saved by remember { mutableStateOf(false) }

    val providers = VlmEndpoint.PRESETS
    val selectedProvider = VlmEndpoint.preset(apiProvider)
    val versionText = remember { appVersion(context) }
    val mode = VlmMode.fromId(modeId)
    val selectedCount = remember(modeId, saved) { AppConfig.getVlmSelectedIds(context).size }

    Scaffold(
        topBar = {
            if (!embedded) {
                TopAppBar(
                    title = { Text("设置", color = OnPrimary) },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.ArrowBack, "返回", tint = OnPrimary)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Primary)
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(if (embedded) PaddingValues(0.dp) else padding)
                .background(Background)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (embedded) {
                Text("设置", style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold, color = OnBackground)
                Text("云端模型、准确度与搜索意图", fontSize = 12.sp, color = Muted)
            }

            // ---------------- 大模型使用方式 ----------------
            Text(
                text = "大模型使用方式",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OnBackground
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "选择是否使用云端大模型，以及哪些照片交给它分析。关闭后完全走端侧识别，不联网、不消耗流量。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurface.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    VlmMode.values().forEach { m ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { modeId = m.id; saved = false }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = modeId == m.id,
                                onClick = { modeId = m.id; saved = false }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = m.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (modeId == m.id) FontWeight.Bold else FontWeight.Medium
                                )
                                if (modeId == m.id) {
                                    Text(
                                        text = m.hint,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = OnSurface.copy(alpha = 0.6f)
                                    )
                                }
                            }
                        }
                    }

                    // UNCERTAIN 专属：可信度阈值
                    if (mode == VlmMode.UNCERTAIN) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Divider()
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "识别可信度阈值（%）",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "端侧识别可信度低于此值的照片才会调用大模型。数值越大，交给大模型的照片越多。",
                            style = MaterialTheme.typography.bodySmall,
                            color = OnSurface.copy(alpha = 0.6f)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = thresholdPct,
                            onValueChange = { thresholdPct = it.filter { c -> c.isDigit() }.take(3); saved = false },
                            label = { Text("阈值 0 - 100") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )
                    }

                    // SELECTED 专属：手动选择说明
                    if (mode == VlmMode.SELECTED) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Divider()
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "当前待大模型分析的照片：$selectedCount 张",
                            style = MaterialTheme.typography.bodyMedium,
                            color = Primary,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "回到相册 → 右上角菜单「多选照片」→ 勾选后点底部「用大模型分析所选」。无论当前是哪种策略，手动勾选的照片都会被强制精修。",
                            style = MaterialTheme.typography.bodySmall,
                            color = OnSurface.copy(alpha = 0.6f)
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider()
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("仅 Wi-Fi 下使用大模型", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "开启后移动数据下自动跳过云端分析，避免偷跑流量；后台守护会在连上 Wi-Fi 后补上。",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurface.copy(alpha = 0.6f)
                            )
                        }
                        Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it; saved = false })
                    }
                }
            }

            // ---------------- 不依赖大模型的准确度增强 ----------------
            Text(
                text = "本地识别准确度（无需大模型）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OnBackground
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("启用本地准确度增强", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "把端侧已经算出但过去被浪费的信号（主色 / 明暗 / 横竖幅 / 人数 / 文字 / 多场景 / 低置信标签）编成中文标签，并在查询时扩展同义词。完全离线、不联网，升级后旧分析结果无需重跑即可生效。",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurface.copy(alpha = 0.6f)
                            )
                        }
                        Switch(checked = localEnhance, onCheckedChange = { localEnhance = it; saved = false })
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "关闭后检索行为与 v3.10.0 完全一致，可用于对比准确度。详细原理见「操作手册」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Secondary
                    )
                }
            }

            // ---------------- v3.13.0：大模型理解搜索意图 ----------------
            Text(
                text = "大模型理解搜索意图",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OnBackground
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("用大模型理解搜索词", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "搜索时只发 1 次纯文本请求（不传图片、不逐张分析照片），把口语化描述解析成时间、地点、核心词、同义词和排除词，再交给本地引擎秒级扫图。复用了下方配置的接口地址与 API Key，纯文本模型也可用；未配置 Key、超时或格式异常时自动降级到本地解析。",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurface.copy(alpha = 0.6f)
                            )
                        }
                        Switch(checked = llmIntentEnabled, onCheckedChange = { llmIntentEnabled = it; saved = false })
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "此开关与「大模型使用策略」互相独立：即使关闭了照片云端分析，也可以只让大模型帮忙理解搜索意图。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Secondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // ---------------- v3.17.0：搜索结果目标定位框 ----------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("搜索结果标出目标位置", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                "搜到照片后，点开详情会用视觉模型把搜索词对应的物体框出来（如搜「月亮」框出月亮），只在打开照片时发 1 次请求并缓存，不参与全库分析，不影响几万张照片的检索速度。缩略图会直接叠加已保存的本地对象框，零联网。",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurface.copy(alpha = 0.6f)
                            )
                        }
                        Switch(checked = llmGroundingEnabled, onCheckedChange = { llmGroundingEnabled = it; saved = false })
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "需要视觉模型与 API Key；若模型未返回坐标或请求失败，仍保留本地对象框与标签高亮，不影响搜索。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Secondary
                    )
                }
            }

            // ---------------- 搜索准确度（v3.11.4） ----------------
            Text(
                text = "搜索准确度（标签匹配门槛）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OnBackground
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "只有「综合匹配度」≥ 设定值时，照片才会出现在结果里。列表视图显示的「综合匹配度 XX%」就是用来和这个门槛比较的同一个数：显示 90% 就一定通过了 80% 的门槛。数值越高越严格、结果越少越精确。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurface.copy(alpha = 0.65f)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "当前：$matchAccuracy% · ${MatchAccuracy.labelOf(matchAccuracy)}",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Bold,
                        color = Primary
                    )
                    Text(
                        text = MatchAccuracy.summary(matchAccuracy),
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurface.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Slider(
                        value = matchAccuracy.toFloat(),
                        onValueChange = { matchAccuracy = it.roundToInt(); saved = false },
                        valueRange = MatchAccuracy.MIN_PERCENT.toFloat()..MatchAccuracy.MAX_PERCENT.toFloat(),
                        steps = (MatchAccuracy.MAX_PERCENT - MatchAccuracy.MIN_PERCENT) /
                                MatchAccuracy.STEP_PERCENT - 1,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MatchAccuracy.PRESETS.forEach { preset ->
                            FilterChip(
                                selected = matchAccuracy == preset.percent,
                                onClick = { matchAccuracy = preset.percent; saved = false },
                                label = { Text(preset.label) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "默认 50% 与旧版完全一致，只影响搜索结果、无需重新分析照片。注意：照片详情里标签角标的「置信 XX%」是模型识别置信度，与这里的综合匹配度是两种刻度，不能直接对照；时间 / 地点属于精确筛选，不参与匹配度判定。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Secondary
                    )
                }
            }

            // ---------------- 分析速度 / 后台持续分析（v3.11.2） ----------------
            Text(
                text = "分析速度（端侧识别）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OnBackground
            )

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        "v3.11.2 起滑动窗口真并发——固定 N 张同时分析，谁完成立刻补下一张；上限 8 路。熄屏持有 CPU 唤醒锁并做低频心跳对账，退到后台也持续分析。首页与通知栏提供「暂停 / 继续分析」。v3.11.3：照片超过 8000 张或可用内存偏小时会自动收敛并发，防止内存不足闪退；此时这里选的高档位是「上限」而非强制值。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurface.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            1 to "1 路（省电）",
                            2 to "2 路",
                            4 to "4 路（默认）",
                            8 to "8 路（极速）"
                        ).forEach { (p, label) ->
                            FilterChip(
                                selected = parallelism == p,
                                onClick = { parallelism = p; saved = false },
                                label = { Text(label) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "默认 4 路，2 万张以上相册会自动降到 2~4 路（内存保护，属正常现象）。只影响之后的分析速度，既有结果不受影响，与是否使用大模型无关。发热可退回 1 路。",
                        style = MaterialTheme.typography.bodySmall,
                        color = Secondary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(onClick = {
                        try {
                            context.startActivity(
                                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                            )
                        } catch (_: Exception) { }
                    }) {
                        Text("后台仍被系统限制？打开电池优化设置", fontSize = 12.sp)
                    }
                    Text(
                        "部分手机（尤其国产 ROM）会额外限制后台运行，请在系统设置里把本应用设为「不受电池优化限制 / 允许后台运行」。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurface.copy(alpha = 0.55f)
                    )
                }
            }

            // ---------------- 云端服务配置（v3.12.0：可自定义任意 OpenAI 兼容模型） ----------------
            if (mode != VlmMode.OFF) {
                Text(
                    text = "云端服务配置（可自定义任意模型）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = OnSurface
                )
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Surface),
                    border = BorderStroke(1.dp, Divider),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("选择 AI 服务", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(8.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            providers.forEach { provider ->
                                FilterChip(
                                    selected = apiProvider == provider.id,
                                    onClick = {
                                        apiProvider = provider.id
                                        // 选预设时自动填入该服务默认地址与模型名；选「自定义」保留当前填写以便微调
                                        if (provider.id != VlmEndpoint.PROVIDER_CUSTOM &&
                                            provider.baseUrl.isNotBlank()
                                        ) {
                                            apiBaseUrl = provider.baseUrl
                                            modelName = provider.modelName
                                        }
                                        testResult = null
                                        saved = false
                                    },
                                    label = {
                                        Text(
                                            text = provider.displayName,
                                            fontSize = if (apiProvider == provider.id)
                                                MaterialTheme.typography.bodyMedium.fontSize
                                            else MaterialTheme.typography.bodySmall.fontSize
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = selectedProvider.freeInfo,
                            style = MaterialTheme.typography.bodySmall,
                            color = Primary,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = apiBaseUrl,
                            onValueChange = { apiBaseUrl = it; testResult = null; saved = false },
                            label = { Text("接口地址（Base URL）") },
                            placeholder = { Text("https://api.siliconflow.cn/v1") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = modelName,
                            onValueChange = { modelName = it; testResult = null; saved = false },
                            label = { Text("模型名称") },
                            placeholder = { Text("Qwen/Qwen2.5-VL-7B-Instruct") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it; testResult = null; saved = false },
                            label = { Text("API Key") },
                            placeholder = { Text("粘贴你的 API Key") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "接口地址与模型名均可修改，填什么就用什么，不限制服务商。" +
                                if (selectedProvider.apiKeyUrl.isNotBlank())
                                    " 获取 API Key: ${selectedProvider.apiKeyUrl}"
                                else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = Primary
                        )
                        // v3.12.1：把模型类型与自动适配策略直接告诉用户
                        if (modelName.isNotBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = VlmEndpoint.describeModel(modelName),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (VlmEndpoint.isTextOnlyModel(modelName))
                                    MaterialTheme.colorScheme.error else OnSurface.copy(alpha = 0.7f)
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = {
                                    // 先用当前编辑内容落盘，确保「测试连接」与真实分析使用同一份配置
                                    AppConfig.setApiProvider(context, apiProvider)
                                    AppConfig.setVlmBaseUrl(context, apiBaseUrl)
                                    AppConfig.setVlmModel(context, modelName)
                                    AppConfig.setApiKey(context, apiKey)
                                    testing = true
                                    testResult = null
                                    testScope.launch {
                                        // v3.12.1：finally 保证任何异常 / 取消都会复位，
                                        // 不再出现「一直是测试中…」卡死
                                        try {
                                            val result = VisionLanguageAnalyzer(context).testConnection()
                                            testResult = result.success to
                                                (result.description.ifBlank { result.error ?: "连接失败" })
                                        } catch (e: Exception) {
                                            testResult = false to
                                                (VlmEndpoint.formatException(e))
                                        } finally {
                                            testing = false
                                        }
                                    }
                                },
                                enabled = !testing,
                                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = PrimaryDark),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    if (testing) "测试中…（最长 20 秒）" else "测试连接",
                                    fontSize = 12.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                "会带一张 112×112 小图片真实验证收图能力，出错直接显示原因",
                                fontSize = 10.sp,
                                color = OnSurface.copy(alpha = 0.55f),
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (testResult != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = (if (testResult!!.first) "✓ " else "✗ ") + testResult!!.second,
                                fontSize = 11.sp,
                                color = if (testResult!!.first) Primary
                                else MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "示例：硅基流动填 https://api.siliconflow.cn/v1 + Qwen/Qwen2.5-VL-7B-Instruct；" +
                                "智谱填 https://open.bigmodel.cn/api/paas/v4 + glm-4v-flash；" +
                                "本地 Ollama 填 http://127.0.0.1:11434/v1 + 视觉模型名。",
                            style = MaterialTheme.typography.bodySmall,
                            color = OnSurface.copy(alpha = 0.55f)
                        )
                    }
                }
            }

            // ---------------- 存储设置 ----------------
            Text(
                text = "存储设置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OnBackground
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("进度标记刷新间隔", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    Text(
                        text = "v3.9.0 起每张照片分析完立即单独保存，退出或中断都不会丢进度。此项只控制进度数字多久写一次，不影响安全性。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurface.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = segmentSize,
                        onValueChange = { segmentSize = it.filter { c -> c.isDigit() } },
                        label = { Text("分段大小") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp)
                    )
                }
            }

            // ---------------- 后台运行 ----------------
            Text(
                text = "后台运行",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OnBackground
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("后台自动分析（守护常驻）", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                text = "开启后分析服务在后台常驻并监听相册：新拍或新下载的照片会自动增量分析并保存结果，无需手动点「开始分析」。后台分析跑在低优先级线程、只增量更新，不会打断前端搜索。关闭后回到「手动开始 / 回到前台续跑」模式。",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurface.copy(alpha = 0.6f)
                            )
                        }
                        Switch(checked = backgroundWatch, onCheckedChange = {
                            backgroundWatch = it
                            saved = false
                            AppConfig.setBackgroundWatchEnabled(context, it)
                            onBackgroundWatchChanged(it)
                        })
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "系统通知栏会显示一条低优先级「后台守护」通知，可点「停止守护」随时关闭；开机后自动恢复（部分系统需打开一次应用）。云端 AI 开启时后台自动分析会消耗流量，请按需使用。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurface.copy(alpha = 0.6f)
                    )
                }
            }

            // ---------------- 分析进度 ----------------
            Text(
                text = "分析进度",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = OnBackground
            )
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("自动继续未完成的照片分析", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                text = "守护关闭时生效：回到应用从上次剩余的照片接着分析，不会从头开始。开启上面的「后台自动分析」后由守护自动接管（推荐）。",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnSurface.copy(alpha = 0.6f)
                            )
                        }
                        Switch(checked = autoResume, onCheckedChange = { autoResume = it; saved = false })
                    }
                }
            }

            // ---------------- 保存 ----------------
            Button(
                onClick = {
                    AppConfig.setVlmModeId(context, modeId)
                    AppConfig.setApiProvider(context, apiProvider)
                    AppConfig.setVlmBaseUrl(context, apiBaseUrl)
                    AppConfig.setVlmModel(context, modelName)
                    AppConfig.setApiKey(context, apiKey)
                    // v3.12.0：非 OFF 策略下配置不完整时立即提示，不让错误静默带到分析阶段
                    if (mode != VlmMode.OFF) {
                        VlmEndpoint.validate(apiKey, apiBaseUrl, modelName)?.let {
                            testResult = false to it
                        }
                    }
                    // v3.12.1：明确告知「保存不等于重跑」，这是「改了模型没效果」的根因
                    configHint = if (mode != VlmMode.OFF) {
                        "配置已保存。注意：已有照片的分析结果不会自动重跑。" +
                            "想先验证新模型，到首页多选几张 →「用大模型分析所选」；" +
                            "要让全部照片改用新模型，点下方「用新配置重新分析全部」。"
                    } else null
                    thresholdPct.toIntOrNull()?.let {
                        AppConfig.setUncertainThreshold(context, it.coerceIn(0, 100) / 100f)
                    }
                    AppConfig.setVlmWifiOnly(context, wifiOnly)
                    AppConfig.setLocalEnhanceEnabled(context, localEnhance)
                    AppConfig.setLlmIntentEnabled(context, llmIntentEnabled)
                    AppConfig.setLlmGroundingEnabled(context, llmGroundingEnabled)
                    // v3.11.4：保存后 onVlmConfigChanged() 会重跑一次检索，即时生效
                    AppConfig.setMatchAccuracy(context, matchAccuracy)
                    AppConfig.setAnalysisParallelism(context, parallelism)
                    AppConfig.setAutoResumeEnabled(context, autoResume)
                    AppConfig.setBackgroundWatchEnabled(context, backgroundWatch)
                    val size = segmentSize.toIntOrNull()
                    if (size != null && size > 0) AppConfig.setSegmentSize(context, size)
                    saved = true
                    onVlmConfigChanged()
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = OnPrimary),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text(if (saved) "已保存并生效 ✓" else "保存设置")
            }

            // ---------------- v3.12.1：换模型后的生效引导 ----------------
            if (configHint != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Surface),
                    border = BorderStroke(1.dp, Divider),
                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("让新模型生效", style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold, color = OnSurface)
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(configHint!!, style = MaterialTheme.typography.bodySmall,
                            color = OnSurface.copy(alpha = 0.75f))
                        Spacer(modifier = Modifier.height(10.dp))
                        Button(
                            onClick = { showReanalyzeConfirm = true },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = PrimaryDark),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("用新配置重新分析全部", fontSize = 12.sp)
                        }
                    }
                }
            }

            if (showReanalyzeConfirm) {
                AlertDialog(
                    onDismissRequest = { showReanalyzeConfirm = false },
                    title = { Text("用新配置重新分析全部照片？") },
                    text = {
                        Text("会清空已有分析结果并重新跑一遍，照片很多时耗时与云端调用量都较大；" +
                            "端侧识别也会重跑。只想验证模型是否可用时，建议先到首页多选几张 →「用大模型分析所选」。")
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showReanalyzeConfirm = false
                            onReanalyzeAll()
                            onBack()
                        }) { Text("开始重跑") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showReanalyzeConfirm = false }) { Text("取消") }
                    }
                )
            }

            // ---------------- 关于 ----------------
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("关于", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("智能相册搜索 $versionText", style = MaterialTheme.typography.bodyMedium)
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "ML Kit 端侧识别 + 本地视觉/语义增强，可按策略叠加云端大模型精修；两者都能独立工作。",
                        style = MaterialTheme.typography.bodySmall,
                        color = OnSurface.copy(alpha = 0.6f)
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = onOpenHelp) { Text("操作手册") }
                        TextButton(onClick = onOpenAbout) { Text("版本说明") }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

/** 从 PackageManager 读取真实版本号，避免设置页硬编码版本随迭代漂移。 */
@Suppress("DEPRECATION")
private fun appVersion(context: android.content.Context): String {
    return try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "v${info.versionName} (${info.versionCode})"
    } catch (e: Exception) {
        "v3.12.1"
    }
}
