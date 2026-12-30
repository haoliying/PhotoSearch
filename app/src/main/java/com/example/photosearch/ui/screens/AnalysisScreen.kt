package com.example.photosearch.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.photosearch.ui.theme.*

/**
 * v3.16：把分析进度、暂停/继续、断点续跑、后台守护与云端状态从相册页拆出，
 * 独立成「分析」标签页。所有回调与状态口径沿用既有 ViewModel，逻辑零改动。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnalysisScreen(
    photoCount: Int,
    isAnalyzing: Boolean,
    analysisProgress: Int,
    analysisTotal: Int,
    hasAnalyzed: Boolean,
    canResume: Boolean,
    doneCount: Int,
    pendingCount: Int,
    isExtractingExif: Boolean,
    exifProgress: Int,
    exifTotal: Int,
    backgroundWatchActive: Boolean,
    backgroundWatchEnabled: Boolean,
    autoAnalyzedCount: Int,
    analysisPaused: Boolean,
    batchReanalyzing: Boolean,
    batchProgress: Int,
    batchTotal: Int,
    vlmLastError: String?,
    onStartAnalysis: () -> Unit,
    onResumeAnalysis: () -> Unit,
    onRestartAnalysis: () -> Unit,
    onPauseAnalysis: () -> Unit,
    onContinueAnalysis: () -> Unit,
    onToggleWatch: () -> Unit,
    onOpenHelp: () -> Unit,
    onOpenSettings: () -> Unit
) {
    var dismissedError by remember { mutableStateOf<String?>(null) }
    var confirmRestart by remember { mutableStateOf(false) }
    val doneRatio = if (photoCount > 0) (doneCount.toFloat() / photoCount).coerceIn(0f, 1f) else 0f

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Background)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 页头
        Column {
            Text("分析中心", style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold, color = OnBackground)
            Spacer(Modifier.height(3.dp))
            Text("端侧识别 · 断点续跑 · 后台守护", fontSize = 12.sp, color = Muted)
        }

        // 总览卡
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = Surface),
            border = BorderStroke(1.dp, Divider),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$doneCount", fontSize = 30.sp, fontWeight = FontWeight.SemiBold,
                        color = OnBackground, lineHeight = 34.sp)
                    Spacer(Modifier.width(6.dp))
                    Text("/ $photoCount 张已分析", fontSize = 13.sp, color = Muted,
                        modifier = Modifier.padding(bottom = 5.dp))
                    Spacer(Modifier.weight(1f))
                    Text("${(doneRatio * 100).toInt()}%", fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold, color = Accent,
                        modifier = Modifier.padding(bottom = 5.dp))
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = doneRatio,
                    modifier = Modifier.fillMaxWidth().height(5.dp),
                    color = Accent,
                    trackColor = ProgressTrack
                )
                Spacer(Modifier.height(14.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCell("待分析", "$pendingCount", Modifier.weight(1f))
                    StatCell("自动分析", "$autoAnalyzedCount", Modifier.weight(1f))
                    StatCell("后台守护", if (backgroundWatchActive) "运行中" else "已停止",
                        Modifier.weight(1f))
                }
            }
        }

        // 当前状态与操作
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = Surface),
            border = BorderStroke(1.dp, Divider),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (analysisPaused || isAnalyzing) Icons.Default.Schedule else Icons.Default.AutoAwesome,
                        null, tint = Accent, modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            analysisPaused -> "分析已暂停"
                            isAnalyzing -> "正在分析照片"
                            isExtractingExif -> "正在读取照片信息"
                            canResume -> "有未完成的照片"
                            !hasAnalyzed && photoCount > 0 -> "尚未开始分析"
                            backgroundWatchActive -> "后台守护运行中"
                            else -> "分析已完成"
                        },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, color = OnBackground
                    )
                }
                Spacer(Modifier.height(8.dp))

                when {
                    analysisPaused -> {
                        Text("已完成 $analysisProgress / $analysisTotal。后台守护仍在，点继续从剩余照片续跑，不会从头开始。",
                            fontSize = 12.sp, color = OnSurface, lineHeight = 18.sp)
                        ActionRow(
                            primaryLabel = "继续分析",
                            primaryIcon = Icons.Default.PlayArrow,
                            onPrimary = onContinueAnalysis
                        )
                    }
                    isAnalyzing -> {
                        val remain = (analysisTotal - analysisProgress).coerceAtLeast(0)
                        Text(
                            if (remain > 0) "已完成 $analysisProgress / $analysisTotal，还剩 $remain 张；熄屏后台也会继续。"
                            else "正在收尾…",
                            fontSize = 12.sp, color = OnSurface, lineHeight = 18.sp
                        )
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = if (analysisTotal > 0)
                                (analysisProgress.toFloat() / analysisTotal).coerceIn(0f, 1f) else 0f,
                            modifier = Modifier.fillMaxWidth().height(5.dp),
                            color = Accent, trackColor = ProgressTrack
                        )
                        ActionRow(
                            primaryLabel = "暂停分析",
                            primaryIcon = Icons.Default.Pause,
                            onPrimary = onPauseAnalysis,
                            primaryFilled = false
                        )
                    }
                    isExtractingExif -> {
                        Text("正在读取拍摄时间、地点与相机信息 $exifProgress / $exifTotal",
                            fontSize = 12.sp, color = OnSurface)
                    }
                    canResume -> {
                        Text("已分析 $doneCount 张，还有 $pendingCount 张待分析。继续将从上次进度接着跑。",
                            fontSize = 12.sp, color = OnSurface, lineHeight = 18.sp)
                        ActionRow(
                            primaryLabel = "继续分析",
                            primaryIcon = Icons.Default.PlayArrow,
                            onPrimary = onResumeAnalysis,
                            secondaryLabel = "全部重来",
                            onSecondary = { confirmRestart = true }
                        )
                    }
                    !hasAnalyzed && photoCount > 0 -> {
                        Text("尚未分析照片内容，开启后可按标签、场景与 EXIF 搜索。",
                            fontSize = 12.sp, color = OnSurface, lineHeight = 18.sp)
                        ActionRow(
                            primaryLabel = "开始分析",
                            primaryIcon = Icons.Default.PlayArrow,
                            onPrimary = onStartAnalysis,
                            secondaryLabel = "怎么用",
                            onSecondary = onOpenHelp
                        )
                    }
                    else -> {
                        Text(
                            if (backgroundWatchActive)
                                "新增照片会自动识别，不影响前台搜索。"
                            else "照片已全部分析完成，后台自动分析当前已关闭。",
                            fontSize = 12.sp, color = OnSurface, lineHeight = 18.sp
                        )
                        ActionRow(
                            primaryLabel = "重新分析全部",
                            primaryIcon = Icons.Default.Refresh,
                            onPrimary = { confirmRestart = true },
                            primaryFilled = false,
                            secondaryLabel = "操作手册",
                            onSecondary = onOpenHelp
                        )
                    }
                }

                if (confirmRestart) {
                    Spacer(Modifier.height(10.dp))
                    Surface(shape = RoundedCornerShape(10.dp), color = AccentSoft,
                        border = BorderStroke(1.dp, Accent.copy(alpha = 0.35f))) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("重新分析全部会重跑已保存的标签（不会删除照片），确定继续吗？",
                                fontSize = 12.sp, color = OnSurface)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = { confirmRestart = false },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
                                    Text("取消", fontSize = 12.sp)
                                }
                                Button(onClick = { confirmRestart = false; onRestartAnalysis() },
                                    colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = OnPrimary),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                                    Text("确认重新分析", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 批量重分析进度
        if (batchReanalyzing) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("正在重新分析选中的照片…", fontSize = 13.sp, color = OnBackground,
                        fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = if (batchTotal > 0)
                            (batchProgress.toFloat() / batchTotal).coerceIn(0f, 1f) else 0f,
                        modifier = Modifier.fillMaxWidth().height(5.dp),
                        color = Accent, trackColor = ProgressTrack
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("$batchProgress / $batchTotal", fontSize = 11.sp, color = Muted)
                }
            }
        }

        // 后台守护独立设置卡
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = Surface),
            border = BorderStroke(1.dp, Divider),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.CloudDone, null, tint = Accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("后台自动分析", style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, color = OnBackground)
                    Spacer(Modifier.height(2.dp))
                    Text("监听相册新增照片并自动识别，结果本地保存，不影响搜索",
                        fontSize = 11.sp, color = Muted, lineHeight = 16.sp)
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = backgroundWatchEnabled,
                    onCheckedChange = { onToggleWatch() }
                )
            }
        }

        // 云端大模型错误直达
        if (vlmLastError != null && dismissedError != vlmLastError) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("大模型分析出错：$vlmLastError",
                        fontSize = 12.sp, color = MaterialTheme.colorScheme.onErrorContainer)
                    Spacer(Modifier.height(6.dp))
                    Row {
                        TextButton(onClick = { dismissedError = vlmLastError },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text("知道了", fontSize = 12.sp)
                        }
                        TextButton(onClick = onOpenSettings,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                            Text("去检查配置", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 说明
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(Icons.Default.Info, null, tint = Muted, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                "分析配置（云端模型、使用策略、并行数、准确度）在「设置」页调整。",
                fontSize = 11.sp, color = Muted, lineHeight = 16.sp,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onOpenSettings,
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                Text("去设置", fontSize = 11.sp)
            }
        }
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(10.dp), color = Background) {
        Column(modifier = modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
            Text(label, fontSize = 10.sp, color = Muted)
            Spacer(Modifier.height(2.dp))
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = OnBackground)
        }
    }
}

@Composable
private fun ActionRow(
    primaryLabel: String,
    primaryIcon: androidx.compose.ui.graphics.vector.ImageVector,
    onPrimary: () -> Unit,
    primaryFilled: Boolean = true,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null
) {
    Spacer(Modifier.height(12.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onPrimary,
            modifier = Modifier.then(if (secondaryLabel == null) Modifier.fillMaxWidth() else Modifier.weight(1f)),
            colors = if (primaryFilled)
                ButtonDefaults.buttonColors(containerColor = Primary, contentColor = OnPrimary)
            else ButtonDefaults.outlinedButtonColors(contentColor = Primary),
            border = if (primaryFilled) null else BorderStroke(1.dp, Divider),
            shape = RoundedCornerShape(10.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Icon(primaryIcon, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(primaryLabel, fontSize = 13.sp)
        }
        if (secondaryLabel != null && onSecondary != null) {
            OutlinedButton(
                onClick = onSecondary,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, Divider),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = OnSurface),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) { Text(secondaryLabel, fontSize = 13.sp) }
        }
    }
}
