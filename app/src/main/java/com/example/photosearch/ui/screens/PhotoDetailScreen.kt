package com.example.photosearch.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.photosearch.data.LabelTranslator
import com.example.photosearch.data.PhotoExif
import com.example.photosearch.data.PhotoItem
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.data.SceneType
import com.example.photosearch.search.GroundingBox
import com.example.photosearch.search.GroundingMatcher
import com.example.photosearch.search.LabelReliability
import com.example.photosearch.ui.theme.*
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PhotoDetailScreen(
    photo: PhotoItem,
    onBack: () -> Unit,
    onShare: () -> Unit,
    onReanalyze: () -> Unit = {},
    isReanalyzing: Boolean = false,
    reanalyzeError: String? = null,
    exif: PhotoExif? = null,
    onSetPlaceLabel: (Long, String) -> Unit = { _, _ -> },
    // v3.17.0：搜索结果目标定位框
    groundingBoxes: List<GroundingBox> = emptyList(),
    groundingLoading: Boolean = false,
    groundingError: String? = null,
    searchQuery: String = "",
    llmGroundingEnabled: Boolean = true,
    onRefreshGrounding: () -> Unit = {}
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("照片详情", color = OnPrimary, style = MaterialTheme.typography.titleMedium)
                        Text("右滑可返回上一级", color = OnPrimary.copy(alpha = 0.72f), fontSize = 10.sp)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, "返回", tint = OnPrimary)
                    }
                },
                actions = {
                    IconButton(onClick = onShare) {
                        Icon(Icons.Default.Share, "分享", tint = OnPrimary)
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
        ) {
            // ---------- v3.17.0：图片 + 目标定位框 ----------
            val srcW = photo.metadata?.width?.takeIf { it > 0 } ?: photo.width
            val srcH = photo.metadata?.height?.takeIf { it > 0 } ?: photo.height
            val imageAspect = if (srcW > 0 && srcH > 0) srcW.toFloat() / srcH.toFloat() else 4f / 3f
            var canvasWidth by remember { mutableStateOf(0) }
            val canvasHeight = if (canvasWidth > 0)
                (canvasWidth / imageAspect).toInt().coerceAtMost(400) else 260

            Box(
                modifier = Modifier.fillMaxWidth()
                    .height(canvasHeight.dp)
                    .onSizeChanged { canvasWidth = it.width }
            ) {
                AsyncImage(
                    model = photo.uri,
                    contentDescription = photo.displayName,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.matchParentSize()
                )
                if (groundingBoxes.isNotEmpty() && canvasWidth > 0 && srcW > 0 && srcH > 0) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val stroke = 2.5.dp.toPx()
                        val radius = 6.dp.toPx()
                        val tagH = 18.dp.toPx()
                        val tagPad = 5.dp.toPx()
                        val boxPaint = android.graphics.Paint().apply { isAntiAlias = true }
                        val textPaint = android.graphics.Paint().apply {
                            color = android.graphics.Color.WHITE
                            textSize = 11.dp.toPx()
                            isAntiAlias = true
                        }
                        groundingBoxes.forEach { box ->
                            val r = GroundingMatcher.fitRect(
                                box, srcW, srcH, size.width.roundToInt(), size.height.roundToInt()
                            ) ?: return@forEach
                            val tl = Offset(r[0], r[1])
                            val sz = Size(r[2], r[3])
                            drawRoundRect(Accent.copy(alpha = 0.16f), tl, sz, CornerRadius(radius, radius))
                            drawRoundRect(
                                Accent, tl, sz, CornerRadius(radius, radius),
                                style = Stroke(width = stroke)
                            )
                            val label = box.label.ifBlank { searchQuery }
                            val text = "$label ${(box.confidence * 100).toInt()}%"
                            val tw = textPaint.measureText(text)
                            val tagY = (r[1] - tagH).coerceAtLeast(0f)
                            boxPaint.color = android.graphics.Color.parseColor("#141A22")
                            drawContext.canvas.nativeCanvas.drawRoundRect(
                                r[0], tagY, r[0] + tw + tagPad * 2, tagY + tagH,
                                radius, radius, boxPaint
                            )
                            drawContext.canvas.nativeCanvas.drawText(
                                text, r[0] + tagPad, tagY + tagH - 4.dp.toPx(), textPaint
                            )
                        }
                    }
                }
                if (searchQuery.isNotBlank() &&
                    (groundingLoading || groundingError != null || groundingBoxes.isNotEmpty())
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = PrimaryDark.copy(alpha = 0.86f),
                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            when {
                                groundingLoading -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(12.dp),
                                        strokeWidth = 1.5.dp, color = Accent
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text("正在定位「$searchQuery」…", fontSize = 10.sp, color = OnPrimary)
                                }
                                groundingError != null -> {
                                    Text(
                                        "定位失败：${groundingError.orEmpty().take(24)}",
                                        fontSize = 10.sp, color = OnPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = onRefreshGrounding,
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) { Text("重试", fontSize = 10.sp, color = Accent) }
                                }
                                else -> {
                                    Text("已标出 ${groundingBoxes.size} 处「$searchQuery」",
                                        fontSize = 10.sp, color = OnPrimary)
                                    if (llmGroundingEnabled) {
                                        Spacer(Modifier.width(4.dp))
                                        TextButton(
                                            onClick = onRefreshGrounding,
                                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                        ) { Text("重新定位", fontSize = 10.sp, color = Accent) }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = Surface),
                border = BorderStroke(1.dp, Divider),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = photo.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    val fallbackTime = if (photo.dateTaken > 0L && photo.dateTaken < 100_000_000_000L)
                        photo.dateTaken * 1000L else photo.dateTaken
                    val displayTime = if (exif != null && exif.hasTime) exif.dateTaken else fallbackTime
                    Text(
                        text = if (displayTime > 0L) dateFormat.format(Date(displayTime)) else "拍摄时间未知",
                        style = MaterialTheme.typography.bodyMedium,
                        color = OnSurface.copy(alpha = 0.6f)
                    )

                    // v3.6.0：EXIF 时间 / 地点信息与手动标注入口
                    if (exif != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Divider()
                        Spacer(modifier = Modifier.height(12.dp))

                        var showPlaceDialog by remember { mutableStateOf(false) }
                        var placeInput by remember(exif.manualLabel) {
                            mutableStateOf(exif.manualLabel)
                        }

                        Text(
                            "拍摄信息（EXIF）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = Primary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        InfoRow("时间来源", when (exif.dateSource) {
                            "exif" -> "照片 EXIF"
                            "filename" -> "文件名推断"
                            "mediastore" -> "系统相册记录"
                            else -> "未知"
                        })
                        Spacer(modifier = Modifier.height(6.dp))
                        if (exif.hasGps) {
                            InfoRow(
                                "GPS 坐标",
                                String.format(Locale.US, "%.4f, %.4f", exif.latitude!!, exif.longitude!!)
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }
                        InfoRow("地点来源", when (exif.placeSource) {
                            "geocoder" -> "系统逆地理编码"
                            "gps-city" -> "GPS 城市匹配"
                            "manual" -> "手动标注"
                            else -> "未记录"
                        })

                        // v3.7.0：EXIF 还能提取的相机 / 镜头 / 曝光 / 格式等信息
                        val paramRows = exif.exifInfoRows()
                        if (paramRows.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                "拍摄参数与文件信息",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Primary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            paramRows.forEach { (k, v) ->
                                InfoRow(k, v)
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                        }

                        val exifTags = exif.displayTags()
                        if (exifTags.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text("可检索标签", style = MaterialTheme.typography.labelMedium,
                                color = OnSurface.copy(alpha = 0.6f))
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                exifTags.forEach { tag ->
                                    Surface(shape = RoundedCornerShape(10.dp),
                                        color = ChipBackground,
                                        border = BorderStroke(1.dp, Divider)) {
                                        Text(tag, fontSize = 11.sp, color = ChipText,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                    }
                                }
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("拍摄地点", style = MaterialTheme.typography.bodySmall, color = OnSurface.copy(alpha = 0.6f))
                            TextButton(onClick = { showPlaceDialog = true }) {
                                Text(if (exif.hasPlace) "修改" else "+ 手动标注", fontSize = 12.sp)
                            }
                        }
                        Text(
                            text = if (exif.hasPlace) exif.placeLabel() else "未记录。手动标注后即可按地点搜索这张照片。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (exif.hasPlace) OnSurface else OnSurface.copy(alpha = 0.5f)
                        )

                        if (showPlaceDialog) {
                            AlertDialog(
                                onDismissRequest = { showPlaceDialog = false },
                                title = { Text("设置拍摄地点") },
                                text = {
                                    Column {
                                        Text(
                                            "用于按地点检索这张照片。手动标注会覆盖 GPS 解析结果；留空可清除标注。",
                                            fontSize = 12.sp,
                                            color = OnSurface.copy(alpha = 0.7f)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        OutlinedTextField(
                                            value = placeInput,
                                            onValueChange = { placeInput = it },
                                            placeholder = { Text("例如：杭州西湖 / 北京市朝阳区", fontSize = 12.sp) },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                },
                                confirmButton = {
                                    TextButton(onClick = {
                                        onSetPlaceLabel(photo.id, placeInput)
                                        showPlaceDialog = false
                                    }) { Text("保存") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { showPlaceDialog = false }) { Text("取消") }
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Divider()
                        Spacer(modifier = Modifier.height(12.dp))
                    }

                    val metadata = photo.metadata

                    if (metadata != null && metadata.isAnalyzed) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Divider()
                        Spacer(modifier = Modifier.height(12.dp))

                        // VLM description (highest priority info)
                        if (metadata.description.isNotBlank()) {
                            Text(
                                text = "AI 描述",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = Primary
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = metadata.description,
                                style = MaterialTheme.typography.bodyMedium,
                                color = OnSurface
                            )
                            Spacer(modifier = Modifier.height(8.dp))

                            // VLM keywords
                            if (metadata.vlmKeywords.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    LabelTranslator.toChineseLabels(metadata.vlmKeywords).forEach { kw ->
                                        Surface(
                                            shape = RoundedCornerShape(14.dp),
                                            color = Primary.copy(alpha = 0.1f)
                                        ) {
                                            Text(
                                                text = kw,
                                                fontSize = 12.sp,
                                                color = Primary,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                            Divider()
                            Spacer(modifier = Modifier.height(12.dp))
                        }

                        // Scene type
                        if (metadata.sceneType != SceneType.UNKNOWN) {
                            InfoRow("场景类型", sceneTypeName(metadata.sceneType))
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        // Outdoor/Indoor
                        metadata.isOutdoor?.let { isOutdoor ->
                            InfoRow("环境", if (isOutdoor) "户外" else "室内")
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        // Detected objects
                        if (metadata.detectedObjects.isNotEmpty()) {
                            Text(
                                text = "识别物体",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                metadata.detectedObjects.sortedByDescending { it.confidence }
                                    .mapNotNull { obj ->
                                        LabelTranslator.toChinese(obj.label)?.let { it to obj.confidence }
                                    }
                                    .distinctBy { it.first }
                                    .forEach { (text, confidence) ->
                                        LabelChip(text, confidence)
                                    }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        // Face info
                        if (metadata.faces.isNotEmpty()) {
                            InfoRow("人脸数量", "${metadata.faces.size} 张人脸")
                            metadata.faces.forEachIndexed { index, face ->
                                val details = buildList {
                                    if (face.smilingProbability > 0.5f) add("微笑")
                                    if (face.leftEyeOpenProbability > 0.5f) add("左眼睁开")
                                    if (face.rightEyeOpenProbability > 0.5f) add("右眼睁开")
                                }
                                if (details.isNotEmpty()) {
                                    InfoRow("人脸 ${index + 1}", details.joinToString("、"))
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        // Labels
                        val reliableLabels = LabelReliability.reliableLabels(metadata)
                        if (reliableLabels.isNotEmpty()) {
                            Text(
                                text = "内容标签（角标为识别置信度）",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                reliableLabels
                                    .mapNotNull { label ->
                                        LabelTranslator.toChinese(label.text)?.let { it to label.confidence }
                                    }
                                    .distinctBy { it.first }
                                    .forEach { (text, confidence) ->
                                        LabelChip(text, confidence)
                                    }
                            }
                        }

                        // Dominant colors
                        if (metadata.dominantColors.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "主色调",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                metadata.dominantColors.take(5).forEach { color ->
                                    Box(
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(color))
                                    )
                                }
                            }
                        }
                    } else if (photo.isAnalyzed) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "未识别到详细信息",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurface.copy(alpha = 0.5f)
                        )
                    } else {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "照片尚未分析，请先进行智能分析",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnSurface.copy(alpha = 0.5f)
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = onShare,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Primary, contentColor = OnPrimary),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Share, null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("分享此照片")
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onReanalyze,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isReanalyzing,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (isReanalyzing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("正在重新分析…")
                        } else {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("重新分析此照片")
                        }
                    }

                    if (reanalyzeError != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = reanalyzeError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = OnSurface.copy(alpha = 0.6f)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = OnSurface
        )
    }
}

@Composable
private fun LabelChip(text: String, confidence: Float) {
    val percentage = (confidence * 100).toInt()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = ChipBackground
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                fontSize = 13.sp,
                color = ChipText,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                // v3.11.5：明确标注这是「识别置信度」，不是搜索的综合匹配度，
                // 避免用户拿标签上的 90% 去对照设置页的「准确度 80%」产生误解。
                text = "置信 ${percentage}%",
                fontSize = 11.sp,
                color = ChipText.copy(alpha = 0.7f)
            )
        }
    }
}

private fun sceneTypeName(scene: SceneType): String = when (scene) {
    SceneType.OUTDOOR_NATURE -> "户外自然"
    SceneType.OUTDOOR_URBAN -> "城市建筑"
    SceneType.INDOOR_HOME -> "室内家居"
    SceneType.INDOOR_PUBLIC -> "室内公共场所"
    SceneType.INDOOR_EVENT -> "室内活动"
    SceneType.BEACH_SEA -> "海滩/海边"
    SceneType.MOUNTAIN_HILL -> "山景"
    SceneType.NIGHT_SCENE -> "夜景"
    SceneType.FOOD_DRINK -> "美食"
    SceneType.SPORT_EXERCISE -> "运动"
    SceneType.VEHICLE_SCENE -> "车辆"
    SceneType.ANIMAL_PET -> "动物/宠物"
    SceneType.PEOPLE_PORTRAIT -> "人物"
    SceneType.LANDSCAPE -> "风景"
    SceneType.UNKNOWN -> "未知"
}
