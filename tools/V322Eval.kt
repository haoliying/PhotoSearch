import com.example.photosearch.data.DetectedObject
import com.example.photosearch.data.PhotoItem
import com.example.photosearch.data.PhotoLabel
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.data.SceneType
import com.example.photosearch.data.chineseDisplayTags
import com.example.photosearch.search.Concept
import com.example.photosearch.search.ConceptRegistry
import com.example.photosearch.search.LabelReliability
import com.example.photosearch.search.LocalVisualTags
import com.example.photosearch.search.SearchEngine

/**
 * v3.12.5 离线评测：修复 v3.12.4 门控过宽导致的「搜索啥也不出来」回归，
 * 同时保留「雪山照识别出自行车 70%」的误判修复。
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
    scene: SceneType = SceneType.UNKNOWN,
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

private fun item(id: Long, m: PhotoMetadata): PhotoItem = PhotoItem(
    id, android.net.Uri("p$id"), 0L, "p$id.jpg", metadata = m, isAnalyzed = true
)

fun main() {
    println("== V322Eval: 场景×类别精确门控 / 搜索召回恢复 ==")

    // ------------------------------------------------------------------
    println("== A. 室内照片家具/物品不再被误杀 ==")
    val indoorDesk = M(
        labels = L(
            "desk" to .82f, "chair" to .76f, "laptop" to .72f, "cup" to .68f,
            "book" to .65f, "phone" to .62f, "wall" to .90f, "room" to .88f,
            "indoor" to .85f, "cat" to .70f
        ),
        scene = SceneType.INDOOR_HOME,
        sceneTags = listOf("室内", "室内照")
    )
    check("A1 室内识别为冲突场景（只约束车辆）", LabelReliability.isContextConflict(indoorDesk))
    check("A2 chair 0.76 可靠", LabelReliability.isReliable(PhotoLabel("chair", .76f), indoorDesk))
    check("A3 laptop 0.72 可靠", LabelReliability.isReliable(PhotoLabel("laptop", .72f), indoorDesk))
    check("A4 cup 0.68 可靠", LabelReliability.isReliable(PhotoLabel("cup", .68f), indoorDesk))
    check("A5 book 0.65 可靠", LabelReliability.isReliable(PhotoLabel("book", .65f), indoorDesk))
    check("A6 cat 0.70 可靠", LabelReliability.isReliable(PhotoLabel("cat", .70f), indoorDesk))
    val indoorIndex = ConceptRegistry.buildSearchIndex(indoorDesk)
    for (q in listOf("椅子", "笔记本电脑", "杯子", "书桌", "手机")) {
        check("A7 全文索引命中「$q」", indoorIndex.score(q) >= 0.55f,
            "score=${indoorIndex.score(q)}")
    }
    val indoorItem = item(1L, indoorDesk)
    for (q in listOf("椅子", "笔记本电脑", "杯子", "书本", "手机")) {
        check("A8 搜索「$q」召回室内照片",
            SearchEngine.quickSearch(q, listOf(indoorItem), mapOf(1L to indoorDesk)).isNotEmpty())
    }
    check("A9 室内 Car 0.70 仍受门控（不该凭单弱标签判定有车）",
        !LabelReliability.isReliable(PhotoLabel("car", .70f), indoorDesk))
    check("A10 室内 Car 0.85 可靠",
        LabelReliability.isReliable(PhotoLabel("car", .85f), indoorDesk))

    // ------------------------------------------------------------------
    println("== B. 海滩照片雨伞/船等常见物恢复 ==")
    val beach = M(
        labels = L(
            "sea" to .95f, "beach" to .92f, "sand" to .88f, "wave" to .80f,
            "umbrella" to .70f, "boat" to .62f, "balloon" to .58f,
            "person" to .75f, "chair" to .66f
        ),
        scene = SceneType.BEACH_SEA,
        sceneTags = listOf("海滩", "海边", "沙滩", "海景")
    )
    check("B1 umbrella 0.70 可靠", LabelReliability.isReliable(PhotoLabel("umbrella", .70f), beach))
    check("B2 boat 0.62 可靠", LabelReliability.isReliable(PhotoLabel("boat", .62f), beach))
    check("B3 balloon 0.58 可靠", LabelReliability.isReliable(PhotoLabel("balloon", .58f), beach))
    check("B4 chair 0.66 在海滩受门控（室内家具不应出现在沙滩）",
        !LabelReliability.isReliable(PhotoLabel("chair", .66f), beach))
    check("B5 car 0.70 在海滩受门控",
        !LabelReliability.isReliable(PhotoLabel("car", .70f), beach))
    val beachIndex = ConceptRegistry.buildSearchIndex(beach)
    check("B6 全文索引命中「雨伞」", beachIndex.score("雨伞") >= 0.55f)
    check("B7 全文索引命中「小船」", beachIndex.score("小船") >= 0.55f)
    check("B8 全文索引不命中「汽车」", beachIndex.score("汽车") == 0f)

    // ------------------------------------------------------------------
    println("== C. 雪山误判修复不回归 ==")
    val snowPhoto = M(
        labels = L(
            "snow" to .96f, "mountain" to .93f, "sky" to .91f, "ice" to .85f,
            "person" to .88f, "jacket" to .72f, "Bicycle" to .70f, "laptop" to .60f
        ),
        scene = SceneType.MOUNTAIN_HILL,
        sceneTags = listOf("山景", "登山", "爬山")
    )
    check("C1 雪山 Bicycle 0.70 仍不可靠",
        !LabelReliability.isReliable(PhotoLabel("Bicycle", .70f), snowPhoto))
    check("C2 雪山 laptop 0.60 仍不可靠",
        !LabelReliability.isReliable(PhotoLabel("laptop", .60f), snowPhoto))
    check("C3 雪山 person / jacket 正常保留",
        LabelReliability.isReliable(PhotoLabel("person", .88f), snowPhoto) &&
            LabelReliability.isReliable(PhotoLabel("jacket", .72f), snowPhoto))
    check("C4 中文展示标签不含「自行车」", "自行车" !in snowPhoto.chineseDisplayTags())
    val snowIndex = ConceptRegistry.buildSearchIndex(snowPhoto)
    check("C5 全文索引不命中「自行车」", snowIndex.score("自行车") == 0f)
    check("C6 全文索引仍命中「雪景」/「山峰」",
        snowIndex.score("雪景") > 0f && snowIndex.score("山峰") > 0f)
    val snowItem = item(2L, snowPhoto)
    check("C7 搜「自行车」不召回雪山照",
        SearchEngine.quickSearch("自行车", listOf(snowItem), mapOf(2L to snowPhoto)).isEmpty())
    check("C8 搜「雪山」仍召回雪山照",
        SearchEngine.quickSearch("雪山", listOf(snowItem), mapOf(2L to snowPhoto)).isNotEmpty())

    // ------------------------------------------------------------------
    println("== D. 中文单字冲突词不再误触发 ==")
    val cityShanghai = M(labels = L("shanghai" to .90f, "seafood" to .78f, "car" to .72f),
        scene = SceneType.OUTDOOR_URBAN)
    val iceCream = M(labels = L("ice cream" to .85f, "dessert" to .80f, "cup" to .65f),
        scene = SceneType.FOOD_DRINK)
    val skiing = M(labels = L("skiing" to .90f, "snowboard" to .82f, "bicycle" to .68f),
        scene = SceneType.SPORT_EXERCISE)
    check("D1 海鲜/上海不触发冲突门控", !LabelReliability.isContextConflict(cityShanghai))
    check("D2 冰淇淋不触发冲突门控", !LabelReliability.isContextConflict(iceCream))
    check("D3 滑雪不触发冲突门控", !LabelReliability.isContextConflict(skiing))
    check("D4 城市 Car 0.72 正常可靠",
        LabelReliability.isReliable(PhotoLabel("car", .72f), cityShanghai))

    // ------------------------------------------------------------------
    println("== E. 低置信弱证据通道恢复 ==")
    val weakLabels = L("car" to .26f, "wheel" to .28f, "vehicle" to .24f)
    val weakPhoto = M(labels = weakLabels, scene = SceneType.OUTDOOR_URBAN)
    val weakTags = LocalVisualTags.build(weakPhoto, null)
    check("E1 0.20~0.30 低置信标签进入弱证据通道",
        weakTags.any { it.tag.equals("car", ignoreCase = true) },
        "tags=${weakTags.size}")

    println("---- V322Eval: $passed / $total passed ----")
    if (passed != total) throw AssertionError("V322Eval failed: ${total - passed} assertions")
}
