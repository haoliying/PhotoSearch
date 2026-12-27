package com.example.photosearch.search

import com.example.photosearch.data.PhotoLabel
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.data.SceneType

/**
 * v3.12.4：端侧标签「场景上下文一致性」门控。
 *
 * 背景：端侧 ML Kit 图像标签本质是基于 ImageNet 类数据的通用分类器，
 * 在「雪山 / 冰川 / 海面 / 室内」等与训练分布差异大的画面上，局部纹理、
 * 肢体姿态或明暗轮廓常会激活某个具体物体类别，给出 0.6~0.75 的假阳性
 * （例如雪山冰川照被判成「自行车 置信 70%」）。旧版只要置信度 >= 0.30
 * 就把它当成独立证据：
 *  - 详情页直接展示「自行车 置信 70%」；
 *  - 概念通道折算 0.45+0.35×0.70 = 0.695 > MIN_EVIDENCE(0.5)，
 *    于是搜「自行车」会召回雪山照片，并显示 ~89 分综合匹配度；
 *  - 全文通道折算 0.55+0.25×0.70 = 0.725，同样命中。
 *
 * 修复策略（不改原始分析结果，存量缓存自动生效，且不影响城市/道路场景召回）：
 *  1. 所有端侧标签：< [MIN_DISPLAY_CONFIDENCE] (0.30) 一律视为噪声；
 *  2. 当照片处于「强冲突场景」（雪山 / 冰川 / 海滩海洋 / 森林 / 室内等，
 *     且没有道路、街道、停车场、建筑等车辆共现上下文）时，易混淆的具体物体 /
 *     交通工具标签必须 >= [SINGLE_LABEL_MIN_CONFIDENCE] (0.80)，或存在
 *     **第二独立证据**（对象检测同词、VLM 关键词或 VLM 描述同词）才允许
 *     进入检索索引与界面展示；
 *  3. 普通场景（城市、街道、公园、无强冲突标签）维持原有 0.30 门槛，
 *     保证既有召回率与准确度档位评测不回归。
 *
 * 纯 Kotlin，无 Android 依赖，可直接进入离线评测。
 */
object LabelReliability {

    /** 端侧标签进入检索/展示的最低置信度（与检索侧既有 0.30 门槛对齐）。 */
    const val MIN_DISPLAY_CONFIDENCE = 0.30f

    /** 冲突场景下易混淆物体标签单独成为证据所需的最低置信度。 */
    const val SINGLE_LABEL_MIN_CONFIDENCE = 0.80f

    /** 第二独立证据（对象检测）的最低置信度。 */
    const val CORROBORATION_MIN_CONFIDENCE = 0.40f

    /** 构成「强冲突场景」所需的标签置信度。 */
    const val CONFLICT_SCENE_MIN_CONFIDENCE = 0.50f

    private val ASCII_WORD = Regex("^[a-z0-9 ]+$")

    /** 与车辆/具体物体明显不共存的强场景词。 */
    private val CONFLICT_SCENE_WORDS: Set<String> = setOf(
        "snow", "snowy", "ice", "glacier", "icicle", "avalanche", "雪", "雪山", "雪景", "冰川", "冰",
        "sea", "ocean", "beach", "sand", "wave", "coast", "shore", "海", "大海", "海滩", "沙滩", "海浪",
        "forest", "woods", "jungle", "desert", "森林", "树林", "沙漠",
        "indoor", "room", "bedroom", "kitchen", "living room", "ceiling", "floor", "wall",
        "室内", "房间", "卧室", "厨房", "客厅", "天花板", "地板", "墙壁"
    )

    /** 车辆共现环境上下文：出现这些词说明画面里可能有路/建筑，不再触发冲突门控。
     *  注意：不能包含待检验的物体词本身（car / bicycle / 汽车 / 自行车），
     *  否则一个误判标签会反过来给自己「背书」。 */
    private val VEHICLE_CONTEXT_WORDS: Set<String> = setOf(
        "road", "street", "highway", "driveway", "sidewalk", "parking", "garage",
        "bridge", "building", "city", "urban", "traffic",
        "道路", "公路", "马路", "街道", "停车场", "车库", "桥梁", "建筑", "城市", "交通"
    )

    private val CONFLICT_SCENE_TYPES: Set<SceneType> = setOf(
        SceneType.BEACH_SEA, SceneType.INDOOR_HOME,
        SceneType.INDOOR_PUBLIC, SceneType.INDOOR_EVENT
    )

    /**
     * 同义词族：同族内互为佐证，跨族不互相佐证
     * （例如「汽车」的对象检测不能给「自行车」标签背书）。
     */
    private val FAMILIES: List<Set<String>> = listOf(
        setOf("bicycle", "bike", "cycling", "自行车", "单车", "脚踏车", "骑行"),
        setOf("car", "automobile", "sedan", "suv", "jeep", "truck", "van", "taxi",
            "汽车", "轿车", "小汽车", "卡车", "货车", "面包车", "越野车", "跑车"),
        setOf("vehicle", "车辆", "交通工具", "机动车"),
        setOf("motorcycle", "摩托车", "电动车"),
        setOf("bus", "coach", "minibus", "公交车", "大巴", "巴士"),
        setOf("train", "火车", "火车站"),
        setOf("airplane", "aircraft", "plane", "飞机"),
        setOf("boat", "ship", "船", "小船"),
        setOf("dog", "puppy", "狗", "犬"),
        setOf("cat", "kitten", "猫"),
        setOf("bird", "鸟"),
        setOf("laptop", "computer", "笔记本电脑", "电脑"),
        setOf("book", "书", "书本", "书籍"),
        setOf("coffee", "咖啡"),
        setOf("cup", "杯子", "咖啡杯"),
        setOf("chair", "椅子"),
        setOf("table", "桌子"),
        setOf("phone", "手机"),
        setOf("camera", "相机"),
        setOf("bottle", "瓶子", "水瓶"),
        setOf("umbrella", "雨伞"),
        setOf("balloon", "气球")
    )

    /** 判断一条端侧标签是否可信到可以进入检索与展示。 */
    fun isReliable(label: PhotoLabel, metadata: PhotoMetadata = PhotoMetadata(photoId = 0)): Boolean {
        if (label.confidence < MIN_DISPLAY_CONFIDENCE) return false
        val family = familyOf(label.text) ?: return true
        if (!isContextConflict(metadata)) return true
        if (label.confidence >= SINGLE_LABEL_MIN_CONFIDENCE) return true
        return hasIndependentEvidence(family, metadata)
    }

    /** 返回照片上可靠的端侧标签（按置信度降序，供详情页与展示标签复用）。 */
    fun reliableLabels(metadata: PhotoMetadata): List<PhotoLabel> =
        metadata.labels.filter { isReliable(it, metadata) }.sortedByDescending { it.confidence }

    /**
     * 是否处于「与车辆/具体物体明显冲突」的强场景。
     * 需要同时满足：有高置信冲突场景信号 + 无道路/城市等车辆共现上下文。
     */
    fun isContextConflict(metadata: PhotoMetadata): Boolean {
        val strongConflict = metadata.labels.any {
            it.confidence >= CONFLICT_SCENE_MIN_CONFIDENCE &&
                CONFLICT_SCENE_WORDS.any { w -> containsTerm(it.text.lowercase(), w) }
        } || metadata.sceneTags.any { tag ->
            CONFLICT_SCENE_WORDS.any { w -> containsTerm(tag.lowercase(), w) }
        } || metadata.sceneType in CONFLICT_SCENE_TYPES
        if (!strongConflict) return false

        val hasVehicleContext =
            metadata.labels.any { VEHICLE_CONTEXT_WORDS.any { w -> containsTerm(it.text.lowercase(), w) } } ||
            metadata.sceneTags.any { VEHICLE_CONTEXT_WORDS.any { w -> containsTerm(it.lowercase(), w) } } ||
            metadata.detectedObjects.any { VEHICLE_CONTEXT_WORDS.any { w -> containsTerm(it.label.lowercase(), w) } } ||
            metadata.vlmKeywords.any { VEHICLE_CONTEXT_WORDS.any { w -> containsTerm(it.lowercase(), w) } } ||
            VEHICLE_CONTEXT_WORDS.any { w -> containsTerm(metadata.description.lowercase(), w) }
        return !hasVehicleContext
    }

    /** 找出文本所属的易混淆物体词族；场景/属性类返回 null。 */
    fun familyOf(text: String): Set<String>? {
        val lower = text.trim().lowercase()
        if (lower.isBlank()) return null
        return FAMILIES.firstOrNull { family -> family.any { alias -> containsTerm(lower, alias) } }
    }

    private fun hasIndependentEvidence(family: Set<String>, metadata: PhotoMetadata): Boolean {
        // 1. 对象检测通道（独立模型）
        if (metadata.detectedObjects.any { obj ->
                obj.confidence >= CORROBORATION_MIN_CONFIDENCE &&
                    familyOf(obj.label) === family
            }
        ) return true

        // 2. VLM 结构化关键词（云端通道）
        if (metadata.vlmKeywords.any { familyOf(it) === family }) return true

        // 3. VLM 中文描述（云端通道）
        val desc = metadata.description.trim().lowercase()
        if (desc.isNotEmpty() && family.any { alias -> containsTerm(desc, alias) }) return true

        return false
    }

    /** 英文用词边界、中文用包含匹配，避免 "car" 命中 "card" 之类误伤。 */
    private fun containsTerm(lowerText: String, alias: String): Boolean {
        val a = alias.lowercase()
        return if (ASCII_WORD.matches(lowerText) && ASCII_WORD.matches(a)) {
            ConceptRegistry.containsAsciiWord(lowerText, a)
        } else {
            lowerText.contains(a)
        }
    }
}
