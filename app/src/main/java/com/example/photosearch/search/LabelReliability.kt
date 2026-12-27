package com.example.photosearch.search

import com.example.photosearch.data.PhotoLabel
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.data.SceneType

/**
 * v3.12.4 引入端侧标签「场景上下文一致性」门控，修复雪山冰川照被误判成「自行车 70%」；
 * v3.12.5 修复门控过宽导致的「搜索啥也不出来」回归。
 *
 * v3.12.4 的问题：
 *  1. 把室内、海滩一并当成「强冲突场景」，且 20 多个常见物体词族（椅子、桌子、杯子、
 *     笔记本电脑、书、猫狗、雨伞、船……）全部套用 0.80 高门槛 —— 室内照片里的家具、
 *     海滩照片里的遮阳伞/船全被从检索索引抹掉，搜「椅子」「杯子」直接 0 结果；
 *  2. 冲突场景词包含中文单字「雪」「冰」「海」，导致「上海」「海鲜」「冰淇淋」误触发门控；
 *  3. 同期把 ML Kit 标签阈值 0.20 → 0.30，切断了 [LocalVisualTags] 的 0.15~0.30
 *     低置信弱证据通道（远景小车、遮挡物体靠多弱证据叠加召回）。
 *
 * v3.12.5 改为「场景类别 × 物体类别」精确配对：
 *  - 荒野自然（雪山 / 冰川 / 森林 / 沙漠）：只约束车辆 / 交通工具与室内家具电子设备；
 *  - 海滩海洋：只约束车辆与室内家具电子设备，放行雨伞、船、气球等海滩常见物；
 *  - 室内：只约束车辆 / 交通工具，家具、物品、宠物、人物一律放行；
 *  - 冲突场景词去掉中文单字，避免城市/地名/食物误触发；
 *  - 所有规则施加在读取与检索阶段，不改写已保存结果，存量缓存自动生效。
 *
 * 纯 Kotlin，无 Android 依赖，可直接进入离线评测。
 */
object LabelReliability {

    /** 端侧标签进入检索/展示的最低置信度（与检索侧既有 0.30 门槛对齐）。 */
    const val MIN_DISPLAY_CONFIDENCE = 0.30f

    /** 冲突类别在冲突场景下单独成为证据所需的最低置信度。 */
    const val SINGLE_LABEL_MIN_CONFIDENCE = 0.80f

    /** 第二独立证据（对象检测）的最低置信度。 */
    const val CORROBORATION_MIN_CONFIDENCE = 0.40f

    /** 构成「强冲突场景」所需的标签置信度。 */
    const val CONFLICT_SCENE_MIN_CONFIDENCE = 0.50f

    private val ASCII_WORD = Regex("^[a-z0-9 ]+$")

    /** 物体类别：决定它在哪种场景下需要额外证据。 */
    private enum class ObjectGroup {
        VEHICLE,        // 车辆 / 交通工具：荒野、海滩、室内均不应凭单个弱标签判定
        WATERCRAFT,     // 船：海滩常见，荒野与室内仍受门控
        INDOOR_ITEM,    // 室内家具 / 电子设备：荒野、海滩不应凭单个弱标签判定
        OUTDOOR_ITEM,   // 雨伞 / 气球等户外物品：海滩很常见，不参与冲突门控
        ANIMAL,         // 猫狗鸟等：雪山、海滩、室内都可能出现，不参与冲突门控
        OTHER
    }

    /** 强冲突场景类别。 */
    private enum class SceneFamily {
        WILD_NATURE,    // 雪山 / 冰川 / 森林 / 沙漠
        SEA,            // 海滩 / 海洋
        INDOOR          // 室内
    }

    /** 与具体物体明显不共存的强场景词。
     *  v3.12.5：移除中文单字「雪」「冰」「海」，改为双字以上词，
     *  避免「上海」「海鲜」「冰淇淋」「雪碧」误触发门控。 */
    private val CONFLICT_SCENE_WORDS: Set<String> = setOf(
        "snow", "snowy", "iceberg", "glacier", "icicle", "avalanche",
        "雪山", "雪景", "雪地", "雪峰", "冰川", "冰雪", "积雪", "滑雪", "雪原",
        "sea", "ocean", "beach", "sand", "wave", "coast", "shore",
        "大海", "海滩", "海边", "沙滩", "海面", "海浪", "海岸",
        "forest", "woods", "jungle", "desert", "森林", "树林", "沙漠",
        "indoor", "room", "bedroom", "kitchen", "living room", "ceiling", "floor", "wall",
        "室内", "房间", "卧室", "厨房", "客厅", "天花板", "地板", "墙壁"
    )

    private val SEA_SCENE_WORDS: Set<String> = setOf(
        "sea", "ocean", "beach", "sand", "wave", "coast", "shore",
        "大海", "海滩", "海边", "沙滩", "海面", "海浪", "海岸"
    )

    private val INDOOR_SCENE_WORDS: Set<String> = setOf(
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

    private val SEA_SCENE_TYPES: Set<SceneType> = setOf(SceneType.BEACH_SEA)
    private val INDOOR_SCENE_TYPES: Set<SceneType> = setOf(
        SceneType.INDOOR_HOME, SceneType.INDOOR_PUBLIC, SceneType.INDOOR_EVENT
    )
    private val CONFLICT_SCENE_TYPES: Set<SceneType> = SEA_SCENE_TYPES + INDOOR_SCENE_TYPES

    private data class FamilyDef(val group: ObjectGroup, val words: Set<String>)

    /** 同义词族：同族内互为佐证，跨族不互相佐证
     * （例如「汽车」的对象检测不能给「自行车」标签背书）。 */
    private val FAMILY_DEFS: List<FamilyDef> = listOf(
        FamilyDef(ObjectGroup.VEHICLE, setOf(
            "bicycle", "bike", "cycling", "自行车", "单车", "脚踏车", "骑行")),
        FamilyDef(ObjectGroup.VEHICLE, setOf(
            "car", "automobile", "sedan", "suv", "jeep", "truck", "van", "taxi",
            "汽车", "轿车", "小汽车", "卡车", "货车", "面包车", "越野车", "跑车")),
        FamilyDef(ObjectGroup.VEHICLE, setOf("vehicle", "车辆", "交通工具", "机动车")),
        FamilyDef(ObjectGroup.VEHICLE, setOf("motorcycle", "摩托车", "电动车")),
        FamilyDef(ObjectGroup.VEHICLE, setOf("bus", "coach", "minibus", "公交车", "大巴", "巴士")),
        FamilyDef(ObjectGroup.VEHICLE, setOf("train", "火车", "火车站")),
        FamilyDef(ObjectGroup.VEHICLE, setOf("airplane", "aircraft", "plane", "飞机")),
        FamilyDef(ObjectGroup.WATERCRAFT, setOf("boat", "ship", "船", "小船")),
        FamilyDef(ObjectGroup.ANIMAL, setOf("dog", "puppy", "狗", "犬")),
        FamilyDef(ObjectGroup.ANIMAL, setOf("cat", "kitten", "猫")),
        FamilyDef(ObjectGroup.ANIMAL, setOf("bird", "鸟")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("laptop", "computer", "笔记本电脑", "电脑")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("book", "书", "书本", "书籍")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("coffee", "咖啡")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("cup", "杯子", "咖啡杯")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("chair", "椅子")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("table", "桌子")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("phone", "手机")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("camera", "相机")),
        FamilyDef(ObjectGroup.INDOOR_ITEM, setOf("bottle", "瓶子", "水瓶")),
        FamilyDef(ObjectGroup.OUTDOOR_ITEM, setOf("umbrella", "雨伞")),
        FamilyDef(ObjectGroup.OUTDOOR_ITEM, setOf("balloon", "气球"))
    )

    /** 保持 [familyOf] 返回值引用稳定，供离线评测与佐证逻辑比对。 */
    private val FAMILIES: List<Set<String>> = FAMILY_DEFS.map { it.words }

    /**
     * 判断一条端侧标签是否可信到可以进入检索与展示。
     * 只有「物体类别 × 当前场景」确实语义冲突时才需要 0.80 或第二独立证据。
     */
    fun isReliable(label: PhotoLabel, metadata: PhotoMetadata = PhotoMetadata(photoId = 0)): Boolean {
        if (label.confidence < MIN_DISPLAY_CONFIDENCE) return false
        val family = familyOf(label.text) ?: return true
        val scene = conflictSceneOf(metadata) ?: return true
        if (!needsGate(groupOf(family), scene)) return true
        if (label.confidence >= SINGLE_LABEL_MIN_CONFIDENCE) return true
        return hasIndependentEvidence(family, metadata)
    }

    /** 返回照片上可靠的端侧标签（按置信度降序，供详情页与展示标签复用）。 */
    fun reliableLabels(metadata: PhotoMetadata): List<PhotoLabel> =
        metadata.labels.filter { isReliable(it, metadata) }.sortedByDescending { it.confidence }

    /** 是否处于「与车辆 / 具体物体明显冲突」的强场景（保留 v3.12.4 公开接口）。 */
    fun isContextConflict(metadata: PhotoMetadata): Boolean =
        conflictSceneOf(metadata) != null

    /** 场景 × 物体类别的精确冲突矩阵。 */
    private fun needsGate(group: ObjectGroup, scene: SceneFamily): Boolean = when (scene) {
        SceneFamily.WILD_NATURE ->
            group == ObjectGroup.VEHICLE || group == ObjectGroup.WATERCRAFT ||
                group == ObjectGroup.INDOOR_ITEM
        SceneFamily.SEA ->
            group == ObjectGroup.VEHICLE || group == ObjectGroup.INDOOR_ITEM
        SceneFamily.INDOOR ->
            group == ObjectGroup.VEHICLE
    }

    private fun groupOf(family: Set<String>): ObjectGroup =
        FAMILY_DEFS.firstOrNull { it.words === family }?.group ?: ObjectGroup.OTHER

    /**
     * 识别强冲突场景类别。需要同时满足：高置信冲突场景信号 + 无道路/城市共现上下文。
     * 室内场景只用于约束车辆，不约束室内本身的家具与物品。
     */
    private fun conflictSceneOf(m: PhotoMetadata): SceneFamily? {
        val labelsText = m.labels.filter { it.confidence >= CONFLICT_SCENE_MIN_CONFIDENCE }
            .map { it.text.lowercase() }
        val tagsText = m.sceneTags.map { it.lowercase() }
        val strongConflict = labelsText.any { hasWord(it, CONFLICT_SCENE_WORDS) } ||
            tagsText.any { hasWord(it, CONFLICT_SCENE_WORDS) } ||
            m.sceneType in CONFLICT_SCENE_TYPES
        if (!strongConflict) return null

        val hasVehicleContext =
            m.labels.any { hasWord(it.text.lowercase(), VEHICLE_CONTEXT_WORDS) } ||
            tagsText.any { hasWord(it, VEHICLE_CONTEXT_WORDS) } ||
            m.detectedObjects.any { hasWord(it.label.lowercase(), VEHICLE_CONTEXT_WORDS) } ||
            m.vlmKeywords.any { hasWord(it.lowercase(), VEHICLE_CONTEXT_WORDS) } ||
            hasWord(m.description.lowercase(), VEHICLE_CONTEXT_WORDS)
        if (hasVehicleContext) return null

        return when {
            m.sceneType in INDOOR_SCENE_TYPES ||
                tagsText.any { hasWord(it, INDOOR_SCENE_WORDS) } ||
                labelsText.any { hasWord(it, INDOOR_SCENE_WORDS) } -> SceneFamily.INDOOR
            m.sceneType in SEA_SCENE_TYPES ||
                tagsText.any { hasWord(it, SEA_SCENE_WORDS) } ||
                labelsText.any { hasWord(it, SEA_SCENE_WORDS) } -> SceneFamily.SEA
            else -> SceneFamily.WILD_NATURE
        }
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

    private fun hasWord(lowerText: String, words: Set<String>): Boolean =
        words.any { w -> containsTerm(lowerText, w) }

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
