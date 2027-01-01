package com.example.photosearch.search

import com.example.photosearch.data.DetectedObject
import com.example.photosearch.data.LabelTranslator
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.ml.VlmEndpoint
import org.json.JSONArray
import org.json.JSONObject

/**
 * v3.17.0：搜索结果目标定位框。
 *
 * 坐标统一为 0..1 归一化，相对「完成 EXIF 旋转后的图片」，与显示方式解耦：
 *  - [Source.VLM]：打开搜索结果详情时按需调用多模态大模型，支持「月亮」「牙」等任意词；
 *  - [Source.LOCAL]：来自分析时已落盘的 ML Kit ObjectDetector boundingBox，零联网即时可用。
 */
data class GroundingBox(
    val label: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val confidence: Float = 1f,
    val source: Source = Source.VLM
) {
    enum class Source { VLM, LOCAL }

    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val area: Float get() = width * height
}

/**
 * 容错解析 VLM 返回的定位 JSON。支持：
 *  - `{"boxes":[{"label":"月亮","box":[x1,y1,x2,y2]}]}`（0..1000 或 0..1）
 *  - `bbox` / `coordinates` / `rect` 别名，`[x,y,w,h]` 或 `{"x","y","width","height"}` 对象形式
 *  - 代码块包裹、`<think>` 思考块、前后夹带解释文字、尾逗号
 */
object GroundingParser {
    const val MAX_BOXES = 5
    private const val MIN_SIDE = 0.005f
    private const val MAX_AREA = 0.95f

    fun parse(raw: String): List<GroundingBox> {
        if (raw.isBlank()) return emptyList()
        val cleaned = VlmEndpoint.stripThinking(raw)
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        if (start < 0 || end <= start) return emptyList()
        val candidate = cleaned.substring(start, end + 1).replace(Regex(""",\s*([}\]])"""), "$1")
        val obj = try { JSONObject(candidate) } catch (_: Exception) { return emptyList() }

        val arr = listOf("boxes", "objects", "results", "detections")
            .mapNotNull { obj.optJSONArray(it) }
            .firstOrNull() ?: return emptyList()

        val out = ArrayList<GroundingBox>()
        for (i in 0 until arr.length()) {
            if (out.size >= MAX_BOXES) break
            val item = arr.optJSONObject(i) ?: continue
            val label = listOf("label", "name", "object", "target")
                .mapNotNull { objStr(item, it) }
                .firstOrNull() ?: "目标"
            val rect = extractRect(item) ?: continue
            val conf = item.optDouble("confidence", item.optDouble("score", 1.0)).toFloat()
                .coerceIn(0f, 1f)
            val normalized = normalize(rect[0], rect[1], rect[2], rect[3]) ?: continue
            out += normalized.copy(label = label.take(24), confidence = conf, source = GroundingBox.Source.VLM)
        }
        return out.distinctBy { listOf(it.left, it.top, it.right, it.bottom) }
    }

    /** 把模型输出的原始坐标换算到 0..1；全部 <=1 视为 0..1，其余按提示词约定的 0..1000。 */
    fun normalize(l: Float, t: Float, r: Float, b: Float): GroundingBox? {
        if (!l.isFinite() || !t.isFinite() || !r.isFinite() || !b.isFinite()) return null
        val scale = if (maxOf(l, t, r, b) <= 1.0f && minOf(l, t, r, b) >= 0f) 1f else 1000f
        var x1 = (minOf(l, r) / scale).coerceIn(0f, 1f)
        var x2 = (maxOf(l, r) / scale).coerceIn(0f, 1f)
        var y1 = (minOf(t, b) / scale).coerceIn(0f, 1f)
        var y2 = (maxOf(t, b) / scale).coerceIn(0f, 1f)
        if (x2 <= x1 || y2 <= y1) return null
        if (x2 - x1 < MIN_SIDE || y2 - y1 < MIN_SIDE) return null
        if ((x2 - x1) * (y2 - y1) > MAX_AREA) return null
        return GroundingBox("", x1, y1, x2, y2)
    }

    private fun objStr(o: JSONObject, key: String): String? {
        val v = o.opt(key) ?: return null
        if (v is String && v.isNotBlank()) return v.trim()
        return null
    }

    /** 返回 [x1, y1, x2, y2] 原始数值；兼容数组和对象、x1y1x2y2 与 xywh。 */
    private fun extractRect(item: JSONObject): FloatArray? {
        for (key in listOf("box", "bbox", "coordinates", "rect", "box_2d")) {
            when (val v = item.opt(key)) {
                is JSONArray -> {
                    if (v.length() < 4) continue
                    val a = (0 until 4).map { v.optDouble(it, Double.NaN).toFloat() }
                    if (a.any { it.isNaN() }) continue
                    // 提示词明确约定角点 [x1,y1,x2,y2]；这里不做 xywh 回退，
                    // 否则模型偶尔输出角点顺序颠倒时会误判为宽高。xywh 仅支持对象形式。
                    return floatArrayOf(a[0], a[1], a[2], a[3])
                }
                is JSONObject -> {
                    val l = v.optDouble("left", v.optDouble("x1", v.optDouble("x", Double.NaN))).toFloat()
                    val t = v.optDouble("top", v.optDouble("y1", v.optDouble("y", Double.NaN))).toFloat()
                    val r = v.optDouble("right", v.optDouble("x2", Double.NaN)).toFloat()
                    val b = v.optDouble("bottom", v.optDouble("y2", Double.NaN)).toFloat()
                    if (!r.isNaN() && !b.isNaN()) return floatArrayOf(l, t, r, b)
                    val w = v.optDouble("width", v.optDouble("w", Double.NaN)).toFloat()
                    val h = v.optDouble("height", v.optDouble("h", Double.NaN)).toFloat()
                    if (!w.isNaN() && !h.isNaN()) return floatArrayOf(l, t, l + w, t + h)
                }
            }
        }
        return null
    }
}

/** 本地对象检测框与搜索词匹配、以及 Fit / Crop 显示坐标映射。 */
object GroundingMatcher {
    private val GENERIC_QUERY = setOf("照片", "图片", "相片", "画面", "找到", "搜", "所有", "的", "photo", "picture", "image")

    /** 从已保存的本地对象检测框里挑出匹配搜索词的部分（归一化到 0..1）。 */
    fun localBoxes(metadata: PhotoMetadata?, query: String): List<GroundingBox> {
        if (metadata == null || metadata.width <= 0 || metadata.height <= 0) return emptyList()
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val w = metadata.width.toFloat()
        val h = metadata.height.toFloat()
        val out = ArrayList<GroundingBox>()
        for (obj in metadata.detectedObjects) {
            if (!matches(obj, q)) continue
            val bb = obj.boundingBox ?: continue
            val box = GroundingParser.normalize(
                bb.left.toFloat() / w,
                bb.top.toFloat() / h,
                (bb.left + bb.width).toFloat() / w,
                (bb.top + bb.height).toFloat() / h
            ) ?: continue
            out += box.copy(
                label = LabelTranslator.toChinese(obj.label) ?: obj.label,
                confidence = obj.confidence,
                source = GroundingBox.Source.LOCAL
            )
        }
        return out.take(GroundingParser.MAX_BOXES)
    }

    /** 中英文双向包含匹配；中文放行独立单字（与 v3.14.0 单字检索口径一致）。 */
    fun matches(obj: DetectedObject, query: String): Boolean {
        val cn = LinkedHashSet<String>()
        LabelTranslator.toChinese(obj.label)?.let { cn += it.lowercase() }
        LabelTranslator.toChineseTags(obj.label).forEach { cn += it.lowercase() }
        val en = obj.label.lowercase().trim()
        val tokens = query.lowercase()
            .split(Regex("""[\s,，、;；。！？!?/|()（）\[\]「」"':：]+"""))
            .map { it.trim() }
            .filter { it.isNotBlank() && it !in GENERIC_QUERY }
        for (token in tokens) {
            val cjk = token.any { it in '\u4e00'..'\u9fff' }
            if (cjk) {
                if (token.length == 1) {
                    if (cn.any { it.contains(token) }) return true
                } else if (cn.any { it.contains(token) || token.contains(it) && it.length >= 2 }) {
                    return true
                }
            } else if (token.length >= 2 && (en == token || en.contains(token) || token.contains(en))) {
                return true
            }
        }
        return false
    }

    /** 合并本地框与 VLM 框：VLM 优先，重叠度高的本地框去重。 */
    fun merge(vlm: List<GroundingBox>, local: List<GroundingBox>): List<GroundingBox> {
        if (vlm.isEmpty()) return local
        val out = ArrayList(vlm)
        for (lb in local) {
            if (out.none { iou(it, lb) >= 0.45f }) out += lb
        }
        return out.take(GroundingParser.MAX_BOXES)
    }

    fun iou(a: GroundingBox, b: GroundingBox): Float {
        val x1 = maxOf(a.left, b.left)
        val y1 = maxOf(a.top, b.top)
        val x2 = minOf(a.right, b.right)
        val y2 = minOf(a.bottom, b.bottom)
        if (x2 <= x1 || y2 <= y1) return 0f
        val inter = (x2 - x1) * (y2 - y1)
        return inter / (a.area + b.area - inter).coerceAtLeast(0.0001f)
    }

    /**
     * ContentScale.Fit 下的像素矩形 [x, y, width, height]。
     * 图片按原比例缩放至容器内居中，返回 null 表示容器或图片尺寸无效。
     */
    fun fitRect(
        box: GroundingBox, imageW: Int, imageH: Int, containerW: Int, containerH: Int
    ): FloatArray? {
        if (imageW <= 0 || imageH <= 0 || containerW <= 0 || containerH <= 0) return null
        val aspect = imageW.toFloat() / imageH.toFloat()
        val dw = minOf(containerW.toFloat(), containerH.toFloat() * aspect)
        val dh = dw / aspect
        val ox = (containerW - dw) / 2f
        val oy = (containerH - dh) / 2f
        return floatArrayOf(
            ox + box.left * dw, oy + box.top * dh,
            box.width * dw, box.height * dh
        )
    }

    /** ContentScale.Crop 下（方形缩略图居中裁切）的像素矩形 [x, y, width, height]。 */
    fun cropRect(
        box: GroundingBox, imageW: Int, imageH: Int, containerW: Int, containerH: Int
    ): FloatArray? {
        if (imageW <= 0 || imageH <= 0 || containerW <= 0 || containerH <= 0) return null
        val scale = maxOf(containerW.toFloat() / imageW, containerH.toFloat() / imageH)
        val dw = imageW * scale
        val dh = imageH * scale
        val ox = (containerW - dw) / 2f
        val oy = (containerH - dh) / 2f
        return floatArrayOf(
            ox + box.left * dw, oy + box.top * dh,
            box.width * dw, box.height * dh
        )
    }
}
