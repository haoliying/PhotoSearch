import com.example.photosearch.data.DetectedObject
import com.example.photosearch.data.LabelTranslator
import com.example.photosearch.data.PhotoItem
import com.example.photosearch.data.PhotoLabel
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.data.SceneType
import com.example.photosearch.data.chineseDisplayTags
import com.example.photosearch.search.Concept
import com.example.photosearch.search.ConceptRegistry
import com.example.photosearch.search.LabelReliability
import com.example.photosearch.search.SearchEngine

/**
 * v3.12.4 离线评测：「雪山冰川照识别出自行车，置信度 70%」。
 *
 * 覆盖：
 *  A. 场景上下文一致性门控的触发条件
 *  B. 用户原场景（雪山 + bicycle 0.70）不再展示、不再进检索索引
 *  C. 高置信度 / 双证据真阳性仍正常命中，普通场景不回归
 *  D. 存量缓存（无需重分析）自动生效，搜索引擎终判正确
 */
private var passed = 0
private var total = 0

private fun check(name: String, cond: Boolean, detail: String = "") {
    total++
    if (cond) {
        passed++
        println("  PASS  $name" + if (detail.isEmpty()) "" else "  ($detail)")
    } else {
        println("  FAIL  $name" + if (detail.isEmpty()) "" else "  ($detail)")
    }
}

private fun M(
    labels: List<PhotoLabel> = emptyList(),
    objects: List<DetectedObject> = emptyList(),
    vlmKeywords: List<String> = emptyList(),
    description: String = "",
    scene: SceneType = SceneType.MOUNTAIN_HILL,
    sceneTags: List<String> = emptyList()
): PhotoMetadata = PhotoMetadata(
    photoId = 1,
    labels = labels,
    detectedObjects = objects,
    vlmKeywords = vlmKeywords,
    description = description,
    sceneType = scene,
    sceneTags = sceneTags,
    isAnalyzed = true
)

private fun L(vararg pairs: Pair<String, Float>): List<PhotoLabel> =
    pairs.map { PhotoLabel(it.first, it.second) }

private fun O(vararg pairs: Pair<String, Float>): List<DetectedObject> =
    pairs.map { DetectedObject(it.first, it.second) }

fun main() {
    println("== V321Eval: 端侧标签上下文门控 / 雪山照自行车误判修复 ==")

    // ------------------------------------------------------------------
    println("== A. 场景上下文一致性门控 ==")
    val snowContext = M(labels = L("snow" to 0.96f, "ice" to 0.85f, "mountain" to 0.93f))
    val plainContext = M(labels = L("sky" to 0.90f, "cloud" to 0.80f), scene = SceneType.UNKNOWN)
    val streetContext = M(labels = L("snow" to 0.90f, "road" to 0.85f, "building" to 0.70f))
    check("A1 雪山冰川触发冲突门控", LabelReliability.isContextConflict(snowContext))
    check("A2 普通天空场景不触发门控", !LabelReliability.isContextConflict(plainContext))
    check("A3 雪景 + 道路/建筑上下文不触发门控", !LabelReliability.isContextConflict(streetContext))
    check("A4 <0.30 噪声标签一律不可靠",
        !LabelReliability.isReliable(PhotoLabel("bicycle", 0.29f), snowContext))
    check("A5 场景/属性标签 0.30 即可靠",
        LabelReliability.isReliable(PhotoLabel("snow", 0.30f), snowContext))
    check("A6 冲突场景下自行车 0.70 不可靠",
        !LabelReliability.isReliable(PhotoLabel("Bicycle", 0.70f), snowContext))
    check("A7 冲突场景下自行车 0.79 不可靠",
        !LabelReliability.isReliable(PhotoLabel("Bicycle", 0.79f), snowContext))
    check("A8 冲突场景下自行车 0.80 可靠",
        LabelReliability.isReliable(PhotoLabel("Bicycle", 0.80f), snowContext))
    check("A9 普通场景下 Car 0.70 维持原门槛（不回归）",
        LabelReliability.isReliable(PhotoLabel("Car", 0.70f), plainContext))
    check("A10 普通场景下 Car 0.32 维持原门槛（不回归）",
        LabelReliability.isReliable(PhotoLabel("Car", 0.32f), plainContext))
    check("A11 中文标签「自行车」同样受门控",
        !LabelReliability.isReliable(PhotoLabel("自行车", 0.70f), snowContext))
    check("A12 大小写不敏感",
        !LabelReliability.isReliable(PhotoLabel("BICYCLE", 0.70f), snowContext))
    check("A13 词族识别：bicycle / 单车 同族",
        LabelReliability.familyOf("bicycle") === LabelReliability.familyOf("单车"))
    check("A14 词族隔离：bicycle 与 car 不同族",
        LabelReliability.familyOf("bicycle") !== LabelReliability.familyOf("car"))
    check("A15 词族隔离：car 与 vehicle 不同族",
        LabelReliability.familyOf("car") !== LabelReliability.familyOf("vehicle"))
    check("A16 英文词边界：car 不命中 card",
        LabelReliability.familyOf("card") == null)

    // ------------------------------------------------------------------
    println("== B. 用户原场景：雪山冰川 + bicycle 0.70 ==")
    val snowPhoto = M(
        labels = L(
            "snow" to 0.96f, "mountain" to 0.93f, "sky" to 0.91f,
            "ice" to 0.85f, "person" to 0.88f, "jacket" to 0.72f,
            "Bicycle" to 0.70f
        ),
        scene = SceneType.MOUNTAIN_HILL,
        sceneTags = listOf("山景", "登山", "爬山")
    )
    check("B1 bicycle 0.70 被判定不可靠",
        !LabelReliability.isReliable(PhotoLabel("Bicycle", 0.70f), snowPhoto))
    check("B2 可靠标签中不含自行车",
        LabelReliability.reliableLabels(snowPhoto).none { it.text.lowercase().contains("bicycle") })
    check("B3 中文展示标签不含「自行车」",
        "自行车" !in snowPhoto.chineseDisplayTags())
    check("B4 概念证据不含 BICYCLE",
        Concept.BICYCLE !in ConceptRegistry.fromMetadata(snowPhoto))
    check("B5 雪山/山/人概念仍完整保留",
        setOf(Concept.SNOW, Concept.MOUNTAIN, Concept.PERSON).all {
            it in ConceptRegistry.fromMetadata(snowPhoto)
        })
    val index = ConceptRegistry.buildSearchIndex(snowPhoto)
    check("B6 全文索引不命中「自行车」", index.score("自行车") == 0f)
    check("B7 全文索引不命中「bicycle」", index.score("bicycle") == 0f)
    check("B8 全文索引仍命中「雪景」", index.score("雪景") > 0f)
    check("B9 全文索引仍命中「山峰」", index.score("山峰") > 0f)
    check("B10 展示标签保留雪/山/人/外套", run {
        val tags = snowPhoto.chineseDisplayTags()
        listOf("雪", "山", "人").all { tags.contains(it) } && "自行车" !in tags
    })
    check("B11 翻译表本身未误改",
        LabelTranslator.toChinese("bicycle") == "自行车")

    // ------------------------------------------------------------------
    println("== C. 双证据与真阳性不回归 ==")
    val trueBikeHigh = M(
        labels = L("snow" to 0.92f, "Bicycle" to 0.85f),
        scene = SceneType.MOUNTAIN_HILL
    )
    check("C1 冲突场景下真自行车 0.85 标签可靠",
        LabelReliability.isReliable(PhotoLabel("Bicycle", 0.85f), trueBikeHigh))
    check("C2 真自行车 0.85 命中 BICYCLE 概念",
        Concept.BICYCLE in ConceptRegistry.fromMetadata(trueBikeHigh))
    check("C3 真自行车 0.85 全文索引可检索",
        ConceptRegistry.buildSearchIndex(trueBikeHigh).score("自行车") > 0f)

    val trueBikeObj = M(
        labels = L("snow" to 0.92f, "Bicycle" to 0.70f),
        objects = O("bicycle" to 0.60f),
        scene = SceneType.MOUNTAIN_HILL
    )
    check("C4 冲突场景下 0.70 + 对象检测同词 = 双证据可靠",
        LabelReliability.isReliable(PhotoLabel("Bicycle", 0.70f), trueBikeObj))
    check("C5 双证据命中 BICYCLE 概念",
        Concept.BICYCLE in ConceptRegistry.fromMetadata(trueBikeObj))

    val trueBikeVlm = M(
        labels = L("snow" to 0.92f, "Bicycle" to 0.70f),
        vlmKeywords = listOf("自行车", "户外"),
        scene = SceneType.MOUNTAIN_HILL
    )
    check("C6 0.70 + VLM 中文关键词 = 双证据可靠",
        LabelReliability.isReliable(PhotoLabel("Bicycle", 0.70f), trueBikeVlm))

    val trueBikeDesc = M(
        labels = L("snow" to 0.92f, "Bicycle" to 0.70f),
        description = "一个人在雪地里骑着自行车",
        scene = SceneType.MOUNTAIN_HILL
    )
    check("C7 0.70 + VLM 中文描述 = 双证据可靠",
        LabelReliability.isReliable(PhotoLabel("Bicycle", 0.70f), trueBikeDesc))

    val falseCarCorroboration = M(
        labels = L("snow" to 0.92f, "Bicycle" to 0.70f),
        objects = O("car" to 0.80f),
        scene = SceneType.MOUNTAIN_HILL
    )
    check("C8 汽车对象检测不能给自行车背书（跨族不佐证）",
        !LabelReliability.isReliable(PhotoLabel("Bicycle", 0.70f), falseCarCorroboration))

    val weakObject = M(
        labels = L("snow" to 0.92f, "Bicycle" to 0.70f),
        objects = O("bicycle" to 0.30f),
        scene = SceneType.MOUNTAIN_HILL
    )
    check("C9 低置信对象检测(<0.40)不作佐证",
        !LabelReliability.isReliable(PhotoLabel("Bicycle", 0.70f), weakObject))

    // ------------------------------------------------------------------
    println("== D. 存量缓存与搜索结果 ==")
    val snowItem = PhotoItem(
        1L, android.net.Uri("p1"), 0L, "p1.jpg", metadata = snowPhoto, isAnalyzed = true)
    val bikeItem = PhotoItem(
        2L, android.net.Uri("p2"), 0L, "p2.jpg", metadata = trueBikeHigh, isAnalyzed = true)
    val snowHits = SearchEngine.quickSearch("自行车", listOf(snowItem), mapOf(1L to snowPhoto))
    check("D1 搜「自行车」不再召回雪山照片", snowHits.isEmpty(),
        "hits=${snowHits.size}")
    val bikeHits = SearchEngine.quickSearch("自行车", listOf(bikeItem), mapOf(2L to trueBikeHigh))
    check("D2 搜「自行车」仍召回真自行车照片", bikeHits.isNotEmpty(),
        "hits=${bikeHits.size}")
    val snowSearchHits = SearchEngine.quickSearch("雪山", listOf(snowItem), mapOf(1L to snowPhoto))
    check("D3 搜「雪山」正常召回雪山照片", snowSearchHits.isNotEmpty(),
        "hits=${snowSearchHits.size}")
    check("D4 存量缓存未改动原始 labels（可回退/重分析）",
        snowPhoto.labels.any { it.text.equals("Bicycle", ignoreCase = true) && it.confidence == 0.70f })

    println("---- V321Eval: $passed / $total passed ----")
    if (passed != total) throw AssertionError("V321Eval failed: ${total - passed} assertions")
}
