package com.example.photosearch.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.photosearch.ui.theme.*

/** v3.9.0：应用内版本说明。版本号从 PackageManager 读取，不硬编码。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val version = remember { currentVersion(context) }
    var expandedTag by remember { mutableStateOf<String?>(RELEASES.first().tag) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("版本说明", color = OnPrimary) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, "返回", tint = OnPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Primary)
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(Background)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 当前版本
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Row(modifier = Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(com.example.photosearch.R.mipmap.ic_launcher),
                        contentDescription = null,
                        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp))
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text("智能相册搜索", style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, color = OnBackground)
                        Spacer(Modifier.height(4.dp))
                        Text("当前版本  $version", fontSize = 13.sp, color = Accent,
                            fontWeight = FontWeight.Medium)
                    }
                }
                Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 0.dp).padding(bottom = 18.dp)) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "本地离线图像识别 + 可选云端 AI 描述，支持按内容、时间、地点进行自然语言检索。" +
                                "所有版本使用同一签名，下载新版 APK 可直接覆盖安装，无需卸载。",
                        fontSize = 12.sp, color = OnSurface.copy(alpha = 0.7f), lineHeight = 18.sp
                    )
                }
            }

            Text("版本历史", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, color = OnBackground)

            RELEASES.forEach { release ->
                ReleaseCard(
                    release = release,
                    expanded = expandedTag == release.tag,
                    onToggle = {
                        expandedTag = if (expandedTag == release.tag) null else release.tag
                    }
                )
            }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = ChipBackground)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("升级与降级", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ChipText)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "· 覆盖安装：直接安装新版 APK，已分析的结果、EXIF 缓存与手动标注地点都会保留。\n" +
                                "· 回退版本：安装旧版 APK 同样可覆盖；若提示签名不一致，请先卸载再安装。\n" +
                                "· 分析结果保存在应用私有目录，卸载应用会一并清除。",
                        fontSize = 12.sp, color = OnSurface.copy(alpha = 0.8f), lineHeight = 18.sp
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ReleaseCard(
    release: ReleaseInfo,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Surface),
        border = BorderStroke(1.dp, Divider),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${release.tag}  ${release.title}", fontSize = 14.sp,
                        fontWeight = FontWeight.Bold, color = OnSurface)
                    Text(release.date, fontSize = 11.sp, color = OnSurface.copy(alpha = 0.55f))
                }
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    if (expanded) "收起" else "展开",
                    tint = Primary
                )
            }
            if (expanded) {
                Spacer(Modifier.height(8.dp))
                Divider()
                Spacer(Modifier.height(8.dp))
                release.points.forEach { point ->
                    Row(modifier = Modifier.padding(vertical = 3.dp)) {
                        Text("· ", fontSize = 12.sp, color = Primary)
                        Text(point, fontSize = 12.sp, color = OnSurface.copy(alpha = 0.85f),
                            lineHeight = 18.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private data class ReleaseInfo(
    val tag: String,
    val date: String,
    val title: String,
    val points: List<String>
)

private val RELEASES = listOf(
    ReleaseInfo(
        "v3.17.0", "2027-01-01", "搜索结果目标定位框 · 按需框出月亮等搜索目标",
        listOf(
            "搜到照片后点开详情，会用已配置的视觉模型按搜索词定位目标并框出（例如搜「月亮」框出画面中的月亮），香槟金描边 + 中文标签与置信度",
            "采用按需定位：只在打开单张搜索结果时发 1 次请求并按「照片 + 搜索词」缓存，不参与全库分析与检索，几万张照片速度不受影响",
            "搜索结果缩略图直接叠加分析时已保存的本地对象框（猫、狗、车、人、杯子等），零联网即时可见",
            "定位失败或模型不支持坐标时自动降级为本地框与标签高亮，给出非阻塞提示与「重新定位」入口；设置页新增「搜索结果标出目标位置」开关",
            "检索、分析与后台守护逻辑零改动；同一签名覆盖安装即可，无需重新分析照片"
        )
    ),
    ReleaseInfo(
        "v3.16.0", "2026-12-30", "浅色极简图标 + 三标签架构 · 照片页真正重排",
        listOf(
            "启动图标重做为浅色极简：象牙白底 + 深墨圆角取景框与镜头 + 香槟金对焦点，单一强符号、无渐变无角标；提供自适应矢量前景与各密度 / 圆形图标",
            "新增底部三标签导航「照片 / 分析 / 设置」：首页只专注照片与搜索，分析进度、暂停继续、断点续跑与后台守护独立成「分析」页，配置集中在「设置」页",
            "照片页常驻搜索栏与「时间 / 地点 / 准确度」条件 Chip，准确度可直接快捷切换；照片去卡片化铺满画廊，列表项信息与匹配度徽章分层更清晰",
            "所有检索、分析、大模型与后台守护逻辑零改动；同一签名覆盖安装即可，无需重新分析照片"
        )
    ),
    ReleaseInfo(
        "v3.15.0", "2026-12-27", "专业视觉体系 · 启动图标与界面全面焕新",
        listOf(
            "启动图标重做：深墨径向底 + 香槟金/象牙白取景框、镜头与放大镜几何组合，移除旧版蓝绿渐变与「V3.2」角标；提供自适应矢量前景与各密度图标 / 圆形图标",
            "主题色板由默认蓝绿升级为「深墨蓝黑 + 香槟金 + 暖瓷白」：状态栏、顶栏、主按钮、进度条、选中态与细分隔线形成统一专业影像工具观感",
            "卡片细描边替代重阴影，Chip / 按钮 / 输入框圆角与排版层级统一；关于页顶部展示新品牌徽标",
            "仅调整视觉资源与主题样式，检索 / 分析 / 大模型 / 后台守护功能与性能完全不变；覆盖安装即可，无需重新分析"
        )
    ),
    ReleaseInfo(
        "v3.14.0", "2026-12-27", "修复单字搜索搜不到 · 独立中文单字查询全面生效",
        listOf(
            "现象：搜「牙齿」能搜到、搜「牙」却 0 结果；「书 / 伞 / 杯 / 桥 / 鱼 / 鸟」等词表外单字同样搜不到，而概念表内的「猫 / 狗 / 花 / 山 / 海」能搜到",
            "原因：全文检索的中文词元与索引打分硬性要求长度 >= 2，独立单字在切词阶段就被丢弃；只有概念词表收录的单字能靠概念通道命中",
            "修复：在内容层单独识别「独立中文单字」（含「有牙的照片」这类口语修饰），放行全文索引打分、排除条件与大模型意图中的单字；时间/地点剥离后的残留字与长查询拆出的单字 n-gram 仍严格拒绝，精确率不回退",
            "新增 V325Eval 32 项，全部 21 套离线评测通过；25000 张单字查询 272ms。覆盖安装即可，无需重新分析"
        )
    ),
    ReleaseInfo(
        "v3.13.0", "2026-12-27", "用大模型理解搜索意图 · 只调一次、不传图、失败自动降级",
        listOf(
            "设置中新增「用大模型理解搜索词」开关，复用已配置的接口地址与 API Key；每次搜索只发 1 次纯文本请求，把口语化描述解析成时间、地点、核心词、同义词、排除词和 AND/OR 逻辑，再由本地引擎秒级扫图",
            "时间 / 地点硬过滤只采信原话中确实出现的表达，杜绝大模型编造；响应支持代码块、<think> 思考块与尾逗号，格式异常或跑偏自动降级本地解析，无 Key 时零影响",
            "搜索结果栏展示「AI 理解：…」摘要；新增 V324Eval 36 项，全部 20 套离线评测通过"
        )
    ),
    ReleaseInfo(
        "v3.12.6", "2026-12-27", "修复「搜索一直转圈、没有结果」· 门控性能回到秒级",
        listOf(
            "v3.12.4 引入的标签门控对每张照片重复计算场景与别名正则，25000 张全库检索从 2 秒退化到 38.7 秒；改为每张照片一次场景解析 + O(1) 别名查表后回到 1.76 秒",
            "门控判定与 v3.12.5 逐位等价（4000 组随机对比零差异），雪山「自行车 70%」误判仍被阻断，室内/海滩正常召回不回退",
            "检索协程加入异常兜底：出错时复位「搜索中…」、显示具体错误并恢复全部照片；新增 V323Eval 21 项，19 套离线评测全绿"
        )
    ),
    ReleaseInfo(
        "v3.12.5", "2026-12-27", "修复 v3.12.4 门控过宽导致「搜索啥也不出来」",
        listOf(
            "门控由「全局冲突场景 + 全物体白名单」改为「场景类别 × 物体类别」精确矩阵：室内只约束车辆、海滩放行雨伞/船、荒野只约束车辆与室内物品；雪山「自行车 70%」误判仍被阻断",
            "冲突场景词移除中文单字「雪/冰/海」与英文单字 ice，避免上海/海鲜/冰淇淋误触发；端侧 ML Kit 阈值恢复 0.20，低置信弱证据通道重新生效",
            "覆盖安装即生效，不改写已保存结果，无需重新分析；新增 V322Eval 39 项，全部 18 套离线评测通过"
        )
    ),
    ReleaseInfo(
        "v3.12.4", "2026-12-27", "修复端侧误判标签污染（雪山照识别出自行车 70%）",
        listOf(
            "详情页「置信 70%」是端侧 ML Kit 图像标签的原始置信度，不是搜索匹配度；雪山冰川纹理会让通用分类器误判「自行车」，旧版把 0.30 以上标签当作独立检索证据并连带生成「车辆 / 汽车」场景标签",
            "新增 LabelReliability 场景上下文一致性门控：雪山 / 冰川 / 海滩 / 森林 / 室内等强冲突场景且无道路建筑上下文时，易混淆具体物体需 ≥0.80 或第二独立证据（对象检测 / VLM）才展示与检索",
            "普通场景维持 0.30 门槛，城市 / 街道 / 公园照片召回不回归；ML Kit 标签阈值 0.20 → 0.30；自行车不再触发车辆场景",
            "门控作用于读取与检索，存量缓存自动生效，覆盖安装即纠正，无需重新分析；新增 V321Eval 40 项，全部 17 套离线评测通过"
        )
    ),
    ReleaseInfo(
        "v3.12.3", "2026-12-27", "修复测试成功但重新分析提示连接超时 · 区分连接/响应超时",
        listOf(
            "修复「设置页测试连接成功，但照片详情页点重新分析提示连接超时」：测试只发 112×112 小图且只回 OK，真实分析要送最长边 1024 的图片并输出完整中文 JSON，思考型 Qwen3-VL 容易超过 45 秒读取超时",
            "区分两类超时：请求未发出即超时才报「连接超时」；请求已发出后等待超时改报「响应超时」，显示具体秒数并给出换非思考型模型等建议，不再误导去查网络",
            "按模型自适应分析负载：推理 / 思考型模型分析图最长边收敛到 768、读超时放宽到 75 秒；普通模型保持 1024 / 45 秒，兼顾速度与识别质量",
            "单张重分析即使云端超时也照常保存端侧识别结果；新增 V320Eval 35 项，全部 16 套离线评测通过，RecallEval F1=0.933 未回归"
        )
    ),
    ReleaseInfo(
        "v3.12.2", "2026-12-27", "修复 Qwen3-VL 图片尺寸过小 HTTP 400 · 极小图保护",
        listOf(
            "修复「请求参数或模型不被接受(HTTP 400): height(8) or width(8) must be larger than 28 for Qwen3 VL models」：v3.12.1 测试连接内置 8×8 JPEG，而 Qwen3-VL 要求宽高都大于 28，必然被拒绝",
            "测试图改为 112×112 JPEG（约 1KB）：大于 28 且同时是 28 / 16 / 14 的倍数，兼容 Qwen3-VL、Qwen2-VL、InternVL、LLaVA 等主流 VLM 的最小尺寸与 patch 对齐要求",
            "真实分析增加极小图保护：宽或高小于 112 的图片按比例放大后再送模型，避免缩略图 / 小图标触发同一个 400",
            "HTTP 400 诊断增强：识别「图片尺寸过小」并给出中文提示，不再只显示英文原文，也不误判为「模型不支持图片」",
            "新增 V319Eval 33 项，全部 15 套离线评测通过，RecallEval F1=0.933 未回归"
        )
    ),
    ReleaseInfo(
        "v3.12.1", "2026-12-27", "测试连接不再卡住 · 换模型后生效 · 兼容各种 VL 模型",
        listOf(
            "修复「设置好 qwen3vl 后点测试一直是测试中」：旧版测试连接发纯文本请求且只用 8 个 token，超时 30+60 秒无硬兜底，思考型视觉模型响应慢、token 被 reasoning 吃光后界面长时间卡住；设置页协程也没有 finally 保证状态复位",
            "测试连接改为带 8×8 极小图片的真实多模态请求，最长 20 秒（连接 8 秒 / 读取 15 秒 / 硬超时 20 秒）必定返回成功或具体原因，验证的是「该模型能否接收图片」",
            "支持各种 VL 模型：宽松识别 qwen3vl / Qwen3-VL 系列（含 Thinking）/ Qwen2.5-VL / glm-4v / glm-4.5v / internvl / llava / gpt-4o-vision 等，修正纯文本黑名单对 qwen-plus-vl 等 VL 变体的误伤",
            "推理 / 思考型模型自动放宽 token 预算（分析 4096、测试 768），响应支持 content 多段数组、reasoning_content 与 <think> 标签剥离；兼容只认 max_completion_tokens 的推理服务",
            "修复「保存后没效果」：保存只写配置不重新分析，已有描述的照片会被计划器跳过。设置页现在明确提示，并提供「用新配置重新分析全部」二次确认入口与「多选几张 → 用大模型分析所选」轻量验证路径",
            "新增 V318Eval 86 项，全部 14 套离线评测通过，RecallEval F1=0.933 未回归"
        )
    ),
    ReleaseInfo(
        "v3.12.0", "2026-12-26", "大模型自由配置 · 错误可见 · 一键测试连接",
        listOf(
            "修复「填入硅基流动的 Key 后分析时无法提示错误」：旧版后台把 AI 失败只写进 Logcat，界面只看到「AI错误:N」计数，看不到具体原因；鉴权失败 / 模型下线 / 地址错误时还会对几万张照片逐一重试",
            "新增 VlmEndpoint 诊断层：HTTP 状态码与服务端返回消息提炼成中文说明（401 Key 无效、403 无权限或欠费、404 模型或地址不存在、429 限流、400 不支持图片等），网络异常给出中文排查方向；响应体限长读取，finally 断开连接",
            "错误直达界面：后台分析把首条具体错误透传到首页错误提示条与通知栏，可一键跳转「设置 → 云端服务配置」；404/401/403 等配置类错误立即熔断本轮 AI 调用，连续失败 5 次降级为本地分析，不再空跑几万张",
            "支持自由配置任意 OpenAI 兼容服务：设置页新增「自定义」服务商、可编辑的接口地址（Base URL）与模型名称，选预设自动填充、可随时覆盖；支持硅基流动换模型、OpenAI、Ollama、vLLM、One API 等，地址支持完整端点或 Base URL、本机 http",
            "新增「测试连接」按钮：用与图片分析完全相同的地址 / 模型名 / Key 发一次极小请求，几秒内显示成功或具体错误原因，不必等启动分析",
            "已知纯文本模型（如 deepseek-chat）给出明确换模型提示；新增 V317Eval 覆盖 URL 规范化、校验、错误诊断与熔断判定，历史 12 套评测全部复跑通过"
        )
    ),
    ReleaseInfo(
        "v3.11.5", "2026-11-15", "修复严格档搜不到 · 匹配度口径统一",
        listOf(
            "修复用户反馈「设为严格档就检索不到，但查看图片有的是 90%，也查不到」：旧版存在三套互不相干的百分比 —— 详情页标签角标是原始识别置信度 90%，检索判定是压缩后的内部证据分 0.45+0.35×置信度（上限恰好 0.80），列表「综合匹配度」又是第三套口径",
            "根因：端侧标签证据上限 0.80 恰好等于严格档阈值，没开大模型的相册里几乎没有证据能达标，严格 / 极严格档返回 0 张；而用户拿详情页的 90% 去对照 80% 门槛，自然认为功能坏了",
            "统一口径：新增 MatchAccuracy.toPercent，把命中证据以「通道质量基线 = 50 分、端侧证据上限 0.80 = 100 分」重新标定成 50~100 的综合匹配度，0.90 置信度标签约 94 分，严格 80% 能正常筛出高置信度照片",
            "判定与展示同源：综合匹配度既是结果列表显示的数、也是 ≥ 准确度终判的数，出现的结果必然不低于当前准确度；以展示值为门槛重跑仍命中",
            "通道召回恢复 v3.11.3 固定质量基线（概念 0.50 / 全文 0.55 / 扩展 0.62），默认 50% 结果与旧版逐位一致，排序逻辑未改，调档只重跑一次检索、不重新分析照片",
            "详情页标签角标改为「置信 XX%」并注明「角标为识别置信度」，设置页与帮助第十四章说明两种刻度的区别，消除数值对照误解",
            "时间 / 地点纯筛选、纯排除条件查询仍按 100% 豁免；新增 V316Eval 66 项覆盖根因复现、一致性契约、刻度边界、单调性、各通道与组合，历史 11 套评测全部复跑通过"
        )
    ),
    ReleaseInfo(
        "v3.11.4", "2026-11-15", "搜索准确度可调 · 标签与关键字匹配度门槛",
        listOf(
            "新增「设置 → 搜索准确度」：50%~95% 滑杆 + 标准 / 较准 / 严格 / 极严格四档。只有照片标签、描述与搜索关键字的匹配度 ≥ 设定值才算命中并显示",
            "检索内核把原本写死的三组证据阈值（概念 0.50 / 全文 0.55 / 同义扩展 0.62）改为 max(通道质量基线, 用户准确度)：调高会同步抬高所有命中通道与多弱证据叠加的门槛，弱匹配被剔除，精确率提升",
            "刻意只收紧不放宽：准确度调低不会把 0.3 的噪声标签放进结果，避免出现明显不相关的照片；默认 50% 与 v3.11.3 逐位一致，升级后既有搜索结果不变",
            "时间 / 地点是结构化精确筛选、排除条件只做否决，二者不属于标签匹配度，不受准确度影响（否则调高后按时间筛选会直接 0 结果）；纯筛选结果按 100% 匹配度展示",
            "首页顶部结果栏显示当前准确度，列表视图每张结果新增「综合匹配度 XX%」，可直接对照门槛理解为什么某张照片被过滤",
            "准确度是查询期参数，改动后只重跑一次检索、无需重新分析照片、也不清空文档缓存，几万张下调档不卡顿；配置持久化到 SharedPreferences",
            "新增 V315Eval 覆盖阈值语义、单调性、边界、四通道、筛选豁免与默认兼容性；历史 9 套评测用新源码全部复跑通过"
        )
    ),
    ReleaseInfo(
        "v3.11.3", "2026-11-14", "修复大相册（2 万张以上）打开后闪退 · 内存保护",
        listOf(
            "定位「打开等一会儿就闪退」：默认守护一打开就自动拉起全量分析，旧版每批结果都对 25000 张做一次全表复制、每轮对账又重新解析 25000 行 JSON，叠加 4 路并发位图与双份元数据，峰值堆溢出后抛 OutOfMemoryError；而所有 catch 都只捕获 Exception，Error 直接冒泡杀掉进程",
            "前端改为「增量累积 + 阈值合并」：元数据与检索缓存仍即时更新（搜索不受影响），UI 列表全表合并由每 300ms 一次降到大相册每 1.5 秒或累计 200 张一次，分配量降低约一个数量级；分析收尾强制合并残余，结果不丢",
            "后台服务磁盘全量反序列化由「每轮」改为「仅首轮」，后续复用进程内元数据镜像；任务与结果通道由无界改为有界背压，任何时刻在途数量受控",
            "位图回收移入 finally：4 个检测器任一异常或内存不足时 768×768 位图也一定释放；并为解码、单张分析、整批分析、服务循环加 OutOfMemoryError 就地降级（自动降并发、不崩进程、结果按差集续跑）",
            "并发数按相册规模与可用堆自适应收敛（小堆 / 2 万张以上自动降路数），服务协程加全局异常兜底；通知栏刷新由 200ms 降到 900ms，减少高频 Binder 事务",
            "声明 largeHeap 作为大相册兜底；新增 V314Eval 覆盖内存预算、合并次数、背压容量、OOM 降级与「仅首轮读盘」；历史 9 套评测全部用新源码复跑通过"
        )
    ),
    ReleaseInfo(
        "v3.11.2", "2026-11-12", "真并发提速 · 后台持续分析 · 进度平滑 · 暂停/继续",
        listOf(
            "并发从「整块屏障」改为滑动窗口：固定 N 张同时分析，谁完成立刻补下一张，照片大小差异大时不再被最慢的一张拖住；上限由 4 提高到 8，默认 4 路",
            "分析改到低优先级专用固定线程池，与检索线程彻底隔离；解码最大边长 1024→768（ML Kit 内部本就会缩小推理，标签精度几乎不变），解码更快更省内存",
            "修复「退到后台就不分析了」：分析期间持有 CPU 唤醒锁，熄屏不再被系统冻结；空闲时每 60 秒做一次轻量心跳对账，即使相册监听没回调也能发现新照片并续跑",
            "修复「进度一次跳几百」：进度改为服务侧逐张原子累加的单一数据源，前端不再自己全库统计；数值单调不回退，200ms 时间节流且收尾必发最终值",
            "新增「暂停分析 / 继续分析」：首页状态条与通知栏都可操作，暂停状态持久化，服务被系统重建后仍保持；继续时按照片 id 差集从剩余部分续跑，不重复、不丢结果",
            "设置页并发改为 1 / 2 / 4 / 8 四档，并提供电池优化设置入口（部分国产 ROM 需手动允许后台运行）",
            "新增 V313Eval 离线评测覆盖滑动窗口完工时间、暂停状态机、进度单调与节流；历史 8 套评测全部用新源码复跑通过"
        )
    ),
    ReleaseInfo(
        "v3.11.1", "2026-11-12", "不用大模型时的分析速度大幅提升",
        listOf(
            "端侧分析由全局单线程串行改为多路并行：ML Kit 的标签 / 物体 / 人脸检测器本就线程安全，此前被逐张调度卡死，数万张照片全量分析要数小时",
            "设置页新增「分析速度（端侧识别）」：1~4 路并发可选，默认 2 路（吞吐翻倍）；1 路等价旧版逐张串行，随时可回退",
            "每张照片的文件打开由 3 次降到 1 次：EXIF 方向、量尺寸、解码共用一个文件描述符（lseek 归零复用），失败自动回退旧路径",
            "批量重分析（多选 → 重新分析）同样按并发数并行；既有断点续跑、增量事件、单张落盘契约全部保持",
            "并发下「手动选择交给大模型」的消费记录加互斥锁，防止 SharedPreferences 读改写竞态导致无限重试",
            "新增离线评测覆盖分块调度 / 方向映射 / 并发数收敛；历史 7 套评测全部通过"
        )
    ),
    ReleaseInfo(
        "v3.11.0", "2026-11-11", "大模型可以用 / 可以不用 / 可以挑照片用 · 本地准确度增强",
        listOf(
            "设置页「大模型使用方式」由单个开关升级为 5 种策略：不使用、全部照片、仅新增、仅识别不确定的照片（推荐）、仅手动选择的照片；可完全离线使用",
            "新增「识别可信度阈值」与「仅 Wi-Fi 下使用大模型」：把有限的大模型额度只花在端侧识别不确定的照片上，省流量",
            "相册多选照片后，底部新增「用大模型分析」按钮：只把勾选的照片交给大模型精修，任何非「不使用」策略下都强制生效，分析完自动消费",
            "不用大模型也能更准：把主色 / 明暗 / 横竖幅 / 人数 / 文字 / 多场景 / 低置信标签全部编成中文可检索标签，并加入同义词查询扩展与多弱证据叠加",
            "本地增强是纯函数、从已落盘字段实时推导：升级后历史分析结果无需重跑即刻生效；设置页可一键关闭，关闭后检索行为与 v3.10.0 完全一致",
            "修复后台对账在云端 AI 持续失败时对同一批照片原地无限重试的隐患；修正「截图」误召回有文字书页照片的精确率回归",
            "新增 63 项离线评测；历史 6 套评测全绿，召回评测 MACRO_F1 由 0.911 提升到 0.933，3 万张照片冷检索 372ms"
        )
    ),
    ReleaseInfo(
        "v3.10.0", "2026-11-10", "后台自动分析 · 相册监听 · 检索隔离",
        listOf(
            "智能分析改为后台常驻守护服务：跑完不退出，被系统回收后自动重启，开机 / 升级自动恢复，通知栏可随时停止",
            "监听系统相册变化：有新照片加入时自动增量分析并保存结果，已分析过的绝不重跑；新照片立即显示在相册里",
            "后台分析结果按批增量通知前端：只合并新增的几张、只失效这几张的索引缓存，绝不全量重算，搜索不受影响",
            "分析跑在低优先级独立线程、检索在独立线程池、主线程只更状态，三者互不抢占、无共享锁",
            "设置页可开关「后台自动分析」，关闭后回到手动开始 / 回到前台续跑模式；EXIF 也按增量提取",
            "磁盘仍是结果唯一权威，运行期事件丢失不影响正确性；新增离线评测验证增量合并与索引隔离"
        )
    ),
    ReleaseInfo(
        "v3.9.0", "2026-11-09", "断点续分析 · 版本说明与操作手册",
        listOf(
            "分析按 photoId 差集续跑：中断、退出、被系统终止后，下次只分析没跑过的照片，不再从头开始",
            "每张照片分析完立即单独落盘，最多丢当前一张；照片增删或排序变化也不会作废已有结果",
            "新增照片只增量分析；云端 AI 描述缺失的照片会在下次开启 AI 时自动补齐",
            "回到应用时可自动继续未完成的分析（设置里可关闭），首页显示「已分析 / 待分析」进度",
            "新增应用内「版本说明」与「操作手册」，设置页版本号改为动态读取",
            "新增离线评测：中断、续跑、新增照片、AI 补齐、重置全场景断言"
        )
    ),
    ReleaseInfo(
        "v3.8.0", "2026-11-09", "修复搜索假死 · 支持几万张照片",
        listOf(
            "搜索框改本地即时回显，检索 280ms 防抖后放后台线程并支持取消，输入不再丢字或 ANR",
            "检索索引跨查询 LRU 缓存复用、去掉逐次正则编译，3 万张照片冷启动检索从 17.5s 降到 2.2s",
            "EXIF 与分析结果改行式增量落盘，修掉每 25/200 张全量复制与全量 JSON 重写",
            "分析进度节流，分析期间只更新进度条；图片加载指定采样尺寸",
            "新增 3 万张照片性能基准评测（26 项断言）"
        )
    ),
    ReleaseInfo(
        "v3.7.0", "2026-11-08", "中文标签 · 界面重构",
        listOf(
            "AI 与本地识别标签全部中文化（约 300 条映射），检索仍兼容英文原词",
            "统一时间区间提示格式，支持 6 种日期写法与仅写年月的整月区间",
            "扩展 EXIF：相机/镜头/光圈/快门/ISO/焦距/闪光灯/白平衡/尺寸/格式等，生成中文可检索标签",
            "新增从左边缘右滑返回上一级，与系统返回键一致",
            "首页重构：查询条件收进折叠面板，照片区占满屏幕，支持缩略图网格与信息列表双视图"
        )
    ),
    ReleaseInfo(
        "v3.6.0", "2026-11-08", "EXIF 时间地点联动检索",
        listOf(
            "读取拍摄时间与 GPS，逆地理编码 + 内置城市表兜底，独立 EXIF 缓存不破坏 AI 结果",
            "支持时间区间、地点选择、地点模糊查询，时间与地点条件联动硬过滤",
            "详情页展示时间地点，无 GPS 照片可手动标注地点",
            "新增中文相对时间解析（最近三个月、去年夏天、国庆等）与约 80 个城市别名"
        )
    ),
    ReleaseInfo(
        "v3.5.2", "2026-11-07", "提升搜索成功率 / 召回率",
        listOf(
            "检索改概念通道 + 全文通道双路召回，中文 n-gram 与长词优先",
            "VLM 提示词改结构化 JSON 输出，修复 EXIF 旋转、失败状态与模型兼容",
            "首页新增「重新分析全部」，评测 F1 从 0.749 提升到 0.887"
        )
    ),
    ReleaseInfo(
        "v3.5.1", "2026-11-07", "修复相册照片不可见",
        listOf(
            "权限授权回调后重新扫描相册，修复换签名后权限清空导致列表为空",
            "增加 onResume 兜底重扫与「重新加载照片」「清除搜索」入口"
        )
    ),
    ReleaseInfo(
        "v3.5.0", "2026-11-07", "搜索准确度修复 · 首个签名发行版",
        listOf(
            "删除 2 字符模糊子串与双向 contains，改规范概念匹配，宏平均精确率 0.10 → 0.90",
            "修复排除条件反向加分、标签捏造等问题",
            "新增 GitHub Actions 自动构建签名 APK 与 Release 发布"
        )
    ),
    ReleaseInfo(
        "v3.1 及更早", "初始版本", "基础功能",
        listOf(
            "MediaStore 相册扫描、ML Kit 本地图像标签、可选云端大语言模型生成照片描述",
            "自然语言检索、时间与地点基础筛选、设置页与照片详情页"
        )
    )
)

/** 与设置页一致的动态版本号读取。 */
@Suppress("DEPRECATION")
private fun currentVersion(context: android.content.Context): String {
    return try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        "v${info.versionName} (${info.versionCode})"
    } catch (e: Exception) {
        "v3.17.0 (31)"
    }
}
