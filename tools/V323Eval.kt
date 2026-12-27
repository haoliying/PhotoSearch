import android.net.Uri
import com.example.photosearch.data.DetectedObject
import com.example.photosearch.data.PhotoItem
import com.example.photosearch.data.PhotoLabel
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.data.SceneType
import com.example.photosearch.data.chineseDisplayTags
import com.example.photosearch.search.ConceptRegistry
import com.example.photosearch.search.IntentParser
import com.example.photosearch.search.LabelReliability
import com.example.photosearch.search.SearchEngine
import kotlin.system.measureTimeMillis

/**
 * v3.12.6 离线评测：修复 v3.12.4/v3.12.5 门控重复计算导致的「搜索一直转圈」。
 *
 * 背景：v3.12.5 的 reliableLabels 对每个标签都重算 conflictSceneOf，
 * 并对非词族标签逐条跑 100+ 别名正则，25000 张 × 28 标签全库检索耗时 38.7 秒；
 * v3.12.6 改为每张照片一次场景解析 + 纯 a-z 别名 O(1) 查表，回到 1.99 秒。
 *
 * 本评测同时锁定：
 *  - 门控语义与 v3.12.5 完全等价（雪山自行车误判仍被阻断，室内/海滩正常召回）；
 *  - 25000 张大相册检索在秒级完成（不再停在「搜索中…」）。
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

private fun L(vararg p: Pair<String, Float>): List<PhotoLabel> =
    p.map { PhotoLabel(it.first, it.second) }

private fun itemOf(id: Long, m: PhotoMetadata): PhotoItem = PhotoItem(
    id = id,
    uri = Uri("content://media/$id"),
    dateTaken = 1_700_000_000_000L,
    displayName = "$id.jpg",
    labels = m.labels,
    metadata = m,
    isAnalyzed = true
)

fun main() {
    println("== V323Eval · 门控性能与语义等价 ==")

    val snowBike = M(
        labels = L("snow" to .96f, "mountain" to .93f, "sky" to .91f,
            "ice" to .85f, "person" to .88f, "Bicycle" to .70f),
        scene = SceneType.MOUNTAIN_HILL,
        sceneTags = listOf("山景", "登山", "爬山")
    )
    val snowBikeHigh = M(
        labels = L("snow" to .96f, "mountain" to .93f, "Bicycle" to .86f),
        scene = SceneType.MOUNTAIN_HILL
    )
    val snowBikeCorroborated = M(
        labels = L("snow" to .96f, "mountain" to .93f, "Bicycle" to .70f),
        objects = listOf(DetectedObject("bicycle", .72f)),
        scene = SceneType.MOUNTAIN_HILL
    )
    val indoorDesk = M(
        labels = L("desk" to .82f, "chair" to .76f, "laptop" to .72f, "cup" to .68f,
            "book" to .65f, "wall" to .90f, "room" to .88f, "indoor" to .85f, "car" to .62f),
        scene = SceneType.INDOOR_HOME,
        sceneTags = listOf("室内", "室内照")
    )
    val beach = M(
        labels = L("sea" to .95f, "beach" to .92f, "sand" to .88f, "umbrella" to .70f,
            "boat" to .62f, "person" to .75f, "car" to .60f),
        scene = SceneType.BEACH_SEA,
        sceneTags = listOf("海滩", "海边", "沙滩")
    )
    val cityCar = M(
        labels = L("building" to .90f, "street" to .86f, "car" to .78f, "person" to .83f),
        scene = SceneType.OUTDOOR_URBAN,
        sceneTags = listOf("城市", "街道")
    )
    val shanghaiFood = M(
        labels = L("building" to .88f, "food" to .80f, "ice cream" to .75f, "car" to .72f),
        scene = SceneType.OUTDOOR_URBAN,
        sceneTags = listOf("上海", "海鲜", "美食")
    )

    println("== A. 门控语义与 v3.12.5 等价 ==")
    check("A1 雪山 Bicycle 0.70 仍被阻断",
        LabelReliability.reliableLabels(snowBike).none { it.text.equals("Bicycle", true) })
    check("A2 雪山 Bicycle 0.86 高置信放行",
        LabelReliability.reliableLabels(snowBikeHigh).any { it.text.equals("Bicycle", true) })
    check("A3 雪山 Bicycle 0.70 + 对象检测佐证放行",
        LabelReliability.reliableLabels(snowBikeCorroborated).any { it.text.equals("Bicycle", true) })
    check("A4 室内家具/电子设备照常放行",
        listOf("chair", "laptop", "cup", "book").all { q ->
            LabelReliability.reliableLabels(indoorDesk).any { it.text.equals(q, true) }
        })
    check("A5 室内 car 0.62 仍被阻断",
        LabelReliability.reliableLabels(indoorDesk).none { it.text.equals("car", true) })
    check("A6 海滩雨伞/小船照常放行",
        listOf("umbrella", "boat").all { q ->
            LabelReliability.reliableLabels(beach).any { it.text.equals(q, true) }
        })
    check("A7 海滩 car 0.60 仍被阻断",
        LabelReliability.reliableLabels(beach).none { it.text.equals("car", true) })
    check("A8 城市街道 car 0.78 放行",
        LabelReliability.reliableLabels(cityCar).any { it.text.equals("car", true) })
    check("A9 上海/海鲜/冰淇淋不误触发门控",
        LabelReliability.reliableLabels(shanghaiFood).any { it.text.equals("car", true) })
    check("A10 类别查询 O(1) 精确匹配", LabelReliability.familyOf("Bicycle") === LabelReliability.familyOf("bicycle"))
    check("A11 复合词回退扫描", LabelReliability.familyOf("red bicycle") === LabelReliability.familyOf("bicycle"))
    check("A12 纯英文非物体词直接返回 null", LabelReliability.familyOf("mountain") == null)
    check("A13 中文别名命中", LabelReliability.familyOf("自行车") === LabelReliability.familyOf("bicycle"))
    check("A14 场景词边界不误伤 card", LabelReliability.familyOf("card") == null)
    check("A15 展示标签保留雪山正确标签",
        snowBike.chineseDisplayTags().any { it.contains("雪") } &&
            snowBike.chineseDisplayTags().none { it.contains("自行车") })

    println("== B. 搜索链路与召回 ==")
    val cache = ConceptRegistry.SearchDocCache()
    val photos = listOf(
        itemOf(1L, snowBike), itemOf(2L, indoorDesk),
        itemOf(3L, beach), itemOf(4L, cityCar), itemOf(5L, shanghaiFood)
    )
    val meta = photos.associate { it.id to it.metadata!! }

    val bikeIntent = IntentParser.parse("自行车")
    val bikeHits = SearchEngine.search(bikeIntent, photos, meta, cache = cache)
    check("B1 搜「自行车」不召回雪山照", bikeHits.none { it.photo.id == 1L },
        "hits=${bikeHits.map { it.photo.id }}")
    val chairIntent = IntentParser.parse("椅子")
    val chairHits = SearchEngine.search(chairIntent, photos, meta, cache = cache)
    check("B2 搜「椅子」正常召回室内桌面照", chairHits.any { it.photo.id == 2L },
        "hits=${chairHits.map { it.photo.id }}")
    val umbrellaIntent = IntentParser.parse("雨伞")
    val umbrellaHits = SearchEngine.search(umbrellaIntent, photos, meta, cache = cache)
    check("B3 搜「雨伞」正常召回海滩照", umbrellaHits.any { it.photo.id == 3L },
        "hits=${umbrellaHits.map { it.photo.id }}")
    val carIntent = IntentParser.parse("汽车")
    val carHits = SearchEngine.search(carIntent, photos, meta, cache = cache)
    check("B4 搜「汽车」召回城市与上海街道照",
        carHits.any { it.photo.id == 4L } && carHits.any { it.photo.id == 5L },
        "hits=${carHits.map { it.photo.id }}")

    println("== C. 大相册性能（25000 张 × 28 标签） ==")
    val words = listOf(
        "sky" to .95f, "ground" to .90f, "tree" to .85f, "person" to .78f,
        "building" to .74f, "cloud" to .82f, "grass" to .70f, "road" to .68f,
        "car" to .65f, "chair" to .62f, "cup" to .58f, "book" to .55f,
        "laptop" to .52f, "Bicycle" to .70f, "wall" to .88f, "room" to .86f,
        "indoor" to .84f, "snow" to .92f, "mountain" to .90f, "sea" to .91f,
        "beach" to .89f, "dog" to .60f, "flower" to .64f, "water" to .80f,
        "shadow" to .57f, "window" to .66f, "door" to .63f, "table" to .61f
    )
    val scenes = listOf(SceneType.OUTDOOR_NATURE, SceneType.INDOOR_HOME, SceneType.BEACH_SEA,
        SceneType.MOUNTAIN_HILL, SceneType.OUTDOOR_URBAN, SceneType.PEOPLE_PORTRAIT)
    val n = 25000
    val bigPhotos = ArrayList<PhotoItem>(n)
    val bigMeta = HashMap<Long, PhotoMetadata>(n)
    for (i in 0 until n) {
        val labels = words.map { PhotoLabel(it.first, it.second) }
        val m = PhotoMetadata(photoId = i.toLong(), labels = labels,
            sceneType = scenes[i % scenes.size], sceneTags = listOf("户外", "室内"), isAnalyzed = true)
        bigMeta[i.toLong()] = m
        bigPhotos.add(PhotoItem(i.toLong(), Uri("content://x/$i"), 1000L, "a.jpg", labels = labels))
    }
    val bigCache = ConceptRegistry.SearchDocCache()
    var resultCount = 0
    val elapsed = measureTimeMillis {
        resultCount = SearchEngine.search(bikeIntent, bigPhotos, bigMeta, cache = bigCache,
            accuracyPercent = 50).size
    }
    println("  25000 张检索耗时 ${elapsed}ms，结果 $resultCount 张")
    check("C1 25000 张全库检索在 6 秒内完成（v3.12.5 为 38.7 秒）", elapsed < 6000L,
        "${elapsed}ms")
    check("C2 25000 张检索确有结果返回", resultCount > 0, "$resultCount 张")

    println("---- V323Eval: $passed / $total passed ----")
    if (passed != total) throw AssertionError("V323Eval failed: ${total - passed} assertions")
}
