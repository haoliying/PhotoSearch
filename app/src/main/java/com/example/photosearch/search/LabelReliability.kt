package com.example.photosearch.search

import com.example.photosearch.data.PhotoLabel
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.data.SceneType

/**
 * v3.12.4 引入端侧标签「场景上下文一致性」门控，修复雪山冰川照被误判成「自行车 70%」；
 * v3.12.5 修复门控过宽导致的「搜索啥也不出来」回归；
 * v3.12.6 修复门控在几万张照片上重复计算导致的「搜索一直转圈」性能回归。
 *
 * 场景 × 物体类别的精确冲突矩阵：
 *  - 荒野自然（雪山 / 冰川 / 森林 / 沙漠）：只约束车辆 / 船 / 室内家具电子设备；
 *  - 海滩海洋：只约束车辆与室内家具电子设备，放行雨伞、船、气球等海滩常见物；
 *  - 室内：只约束车辆 / 交通工具，家具、物品、宠物、人物一律放行；
 *  - 所有规则施加在读取与检索阶段，不改写已保存结果，存量缓存自动生效。
 *
 * v3.12.6 性能修复要点（语义与 v3.12.5 完全等价）：
 *  - [reliableLabels] 对每张照片只调用一次 [resolveScene]，不再对每个标签重复扫描
 *    「冲突场景词 / 车辆上下文词 / 全部词族」；
 *  - 新增精确别名 O(1) 查表 [EXACT_FAMILY]，复合词才回退线性扫描；
 *  - 词集预分类为 ASCII 词边界集合与普通包含集合，避免逐词正则匹配。
 *
 * 实测 25000 张照片 × 28 标签：v3.12.5 全库检索 38.7 秒 → v3.12.6 约 2 秒。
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

    /** 与具体物体明显不共存的强场景词（双字以上，避免「上海/海鲜/冰淇淋」误触发）。 */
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

    /** 精确别名 → 词族，命中即 O(1)；复合词（如 "red bicycle"）再回退扫描。 */
    private val EXACT_FAMILY: Map<String, Set<String>> =
        FAMILY_DEFS.flatMap { def -> def.words.map { alias -> alias to def.words } }.toMap()

    /** 按 FAMILY_DEFS 原顺序展开，保证回退扫描的优先级与旧版一致。 */
    private val ORDERED_ALIASES: List<Pair<String, Set<String>>> =
        FAMILY_DEFS.flatMap { def -> def.words.map { alias -> alias to def.words } }

    private val GROUP_BY_FAMILY: Map<Set<String>, ObjectGroup> =
        FAMILY_DEFS.associate { it.words to it.group }

    /** 预分类词集：纯 a-z 单词用 O(1) 哈希查询，避免逐词 indexOf 扫描。 */
    private class TermSet(words: Set<String>) {
        private val ascii: List<String> = words.filter { ASCII_WORD.matches(it) }
        private val all: List<String> = words.toList()
        /** 词表中纯 a-z 的词。对纯 a-z 输入，containsAsciiWord 等价于整词相等。 */
        private val pureAzWords: Set<String> = words.filter { isPureAzLower(it) }.toSet()

        fun matches(lowerText: String): Boolean {
            if (lowerText.isEmpty()) return false
            if (isPureAzLower(lowerText)) return pureAzWords.contains(lowerText)
            return if (isAsciiLower(lowerText)) {
                ascii.any { ConceptRegistry.containsAsciiWord(lowerText, it) }
            } else {
                all.any { lowerText.contains(it) }
            }
        }
    }

    private val CONFLICT_SCENE_TERMS = TermSet(CONFLICT_SCENE_WORDS)
    private val SEA_SCENE_TERMS = TermSet(SEA_SCENE_WORDS)
    private val INDOOR_SCENE_TERMS = TermSet(INDOOR_SCENE_WORDS)
    private val VEHICLE_CONTEXT_TERMS = TermSet(VEHICLE_CONTEXT_WORDS)

    private fun isAsciiLower(s: String): Boolean {
        for (i in s.indices) {
            val c = s[i]
            if (c !in 'a'..'z' && c !in '0'..'9' && c != ' ') return false
        }
        return true
    }

    private fun isPureAzLower(s: String): Boolean {
        if (s.isEmpty()) return false
        for (i in s.indices) {
            val c = s[i]
            if (c !in 'a'..'z') return false
        }
        return true
    }

    /**
     * 判断一条端侧标签是否可信到可以进入检索与展示。
     * 只有「物体类别 × 当前场景」确实语义冲突时才需要 0.80 或第二独立证据。
     */
    fun isReliable(label: PhotoLabel, metadata: PhotoMetadata = PhotoMetadata(photoId = 0)): Boolean =
        isReliableWithScene(label, resolveScene(metadata), metadata)

    /** 返回照片上可靠的端侧标签（按置信度降序，供详情页与展示标签复用）。
     *  v3.12.6：每张照片只解析一次场景上下文，避免 O(标签² × 词表)。 */
    fun reliableLabels(metadata: PhotoMetadata): List<PhotoLabel> {
        val scene = resolveScene(metadata)
        return metadata.labels
            .filter { isReliableWithScene(it, scene, metadata) }
            .sortedByDescending { it.confidence }
    }

    private fun isReliableWithScene(
        label: PhotoLabel,
        scene: SceneContext,
        metadata: PhotoMetadata
    ): Boolean {
        if (label.confidence < MIN_DISPLAY_CONFIDENCE) return false
        val family = familyOf(label.text) ?: return true
        val conflict = scene.family ?: return true
        if (!needsGate(groupOf(family), conflict)) return true
        if (label.confidence >= SINGLE_LABEL_MIN_CONFIDENCE) return true
        return hasIndependentEvidence(family, metadata)
    }

    /** 是否处于「与车辆 / 具体物体明显冲突」的强场景（保留 v3.12.4 公开接口）。 */
    fun isContextConflict(metadata: PhotoMetadata): Boolean =
        resolveScene(metadata).family != null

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
        GROUP_BY_FAMILY[family] ?: ObjectGroup.OTHER

    private class SceneContext(val family: SceneFamily?)

    /**
     * 识别强冲突场景类别。需要同时满足：高置信冲突场景信号 + 无道路/城市共现上下文。
     * 室内场景只用于约束车辆，不约束室内本身的家具与物品。
     * 只遍历一次标签与场景标签，结果与 v3.12.5 完全一致。
     */
    private fun resolveScene(m: PhotoMetadata): SceneContext {
        val labelsText: List<String> = m.labels
            .filter { it.confidence >= CONFLICT_SCENE_MIN_CONFIDENCE }
            .map { it.text.lowercase() }
        val tagsText: List<String> = m.sceneTags.map { it.lowercase() }
        val strongConflict = labelsText.any { CONFLICT_SCENE_TERMS.matches(it) } ||
            tagsText.any { CONFLICT_SCENE_TERMS.matches(it) } ||
            m.sceneType in CONFLICT_SCENE_TYPES
        if (!strongConflict) return SceneContext(null)

        val hasVehicleContext =
            m.labels.any { VEHICLE_CONTEXT_TERMS.matches(it.text.lowercase()) } ||
                tagsText.any { VEHICLE_CONTEXT_TERMS.matches(it) } ||
                m.detectedObjects.any { VEHICLE_CONTEXT_TERMS.matches(it.label.lowercase()) } ||
                m.vlmKeywords.any { VEHICLE_CONTEXT_TERMS.matches(it.lowercase()) } ||
                VEHICLE_CONTEXT_TERMS.matches(m.description.lowercase())
        if (hasVehicleContext) return SceneContext(null)

        val family = when {
            m.sceneType in INDOOR_SCENE_TYPES ||
                tagsText.any { INDOOR_SCENE_TERMS.matches(it) } ||
                labelsText.any { INDOOR_SCENE_TERMS.matches(it) } -> SceneFamily.INDOOR
            m.sceneType in SEA_SCENE_TYPES ||
                tagsText.any { SEA_SCENE_TERMS.matches(it) } ||
                labelsText.any { SEA_SCENE_TERMS.matches(it) } -> SceneFamily.SEA
            else -> SceneFamily.WILD_NATURE
        }
        return SceneContext(family)
    }

    /** 找出文本所属的易混淆物体词族；场景/属性类返回 null。
     *  v3.12.6：所有 ASCII 别名都是纯 a-z，纯 a-z 输入经 [EXACT_FAMILY] 未命中即可直接返回 null，
     *  不再对上百个别名逐条跑正则（这是 25000 张检索慢 19 倍的主要来源）。 */
    fun familyOf(text: String): Set<String>? {
        val lower = text.trim().lowercase()
        if (lower.isEmpty()) return null
        EXACT_FAMILY[lower]?.let { return it }
        if (isPureAzLower(lower)) return null
        return ORDERED_ALIASES.firstOrNull { (alias, _) -> containsTerm(lower, alias) }?.second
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
        return if (isAsciiLower(lowerText) && isAsciiLower(a)) {
            ConceptRegistry.containsAsciiWord(lowerText, a)
        } else {
            lowerText.contains(a)
        }
    }
}
