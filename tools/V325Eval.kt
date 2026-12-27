import android.net.Uri
import com.example.photosearch.data.PhotoItem
import com.example.photosearch.data.PhotoLabel
import com.example.photosearch.data.PhotoMetadata
import com.example.photosearch.data.SceneType
import com.example.photosearch.search.ConceptRegistry
import com.example.photosearch.search.IntentParser
import com.example.photosearch.search.LogicOperator
import com.example.photosearch.search.SearchEngine
import com.example.photosearch.search.SearchIntentLlm
import kotlin.system.measureTimeMillis

/**
 * v3.14.0 离线评测：修复独立中文单字查询（「牙」搜不到「牙齿」）。
 *
 * 核心约束：
 *  - 独立单字查询放行，长查询仍只生成 2~4 gram，绝不拆出单字参与匹配；
 *  - 概念通道、全文通道、排除条件、大模型意图解析与准确度门槛全部一致；
 *  - 25,000 张照片的单字查询保持秒级。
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
    vlmKeywords: List<String> = emptyList(),
    description: String = "",
    scene: SceneType = SceneType.UNKNOWN,
    localTags: List<String> = emptyList(),
    sceneTags: List<String> = emptyList()
): PhotoMetadata = PhotoMetadata(
    photoId = 1,
    labels = labels,
    vlmKeywords = vlmKeywords,
    description = description,
    sceneType = scene,
    localTags = localTags,
    sceneTags = sceneTags,
    isAnalyzed = true
)

private fun L(vararg p: Pair<String, Float>): List<PhotoLabel> =
    p.map { PhotoLabel(it.first, it.second) }

private fun itemOf(id: Long, dateTaken: Long = 1672531200000L, labels: List<PhotoLabel> = emptyList()): PhotoItem = PhotoItem(
    id = id,
    uri = Uri("content://media/$id"),
    dateTaken = dateTaken,
    displayName = "$id.jpg",
    labels = labels
)

private fun hits(
    query: String,
    photos: List<PhotoItem>,
    metaMap: Map<Long, PhotoMetadata>,
    accuracy: Int = 50,
    localEnhance: Boolean = true
): List<Long> = SearchEngine.search(
    intent = IntentParser.parse(query),
    photos = photos,
    metadataMap = metaMap,
    accuracyPercent = accuracy,
    localEnhance = localEnhance
).map { it.photo.id }

fun main() {
    println("== A. 切词与单字边界 ==")
    check("A1 独立单字「牙」在内容层识别，常规切词仍不产单字",
        ConceptRegistry.singleCjkTerm("牙") == "牙" && ConceptRegistry.tokenizeQuery("牙").isEmpty())
    check("A2 双字「牙齿」不拆出单字",
        ConceptRegistry.singleCjkTerm("牙齿") == null &&
            ConceptRegistry.tokenizeQuery("牙齿") == listOf("牙齿"),
        "tokens=${ConceptRegistry.tokenizeQuery("牙齿")}")
    check("A3 长中文串不产生单字 n-gram",
        ConceptRegistry.tokenizeQuery("一杯咖啡").none { it.length == 1 })
    check("A4 去停用词后单字「有牙的照片」保留「牙」",
        ConceptRegistry.singleCjkTerm("有牙的照片") == "牙",
        "single=${ConceptRegistry.singleCjkTerm("有牙的照片")}")
    check("A5 英文 1~2 字母仍不放行",
        ConceptRegistry.singleCjkTerm("a") == null &&
            ConceptRegistry.tokenizeQuery("a").isEmpty() &&
            ConceptRegistry.tokenizeQuery("ai").isEmpty() &&
            ConceptRegistry.tokenizeQuery("tooth").contains("tooth"))
    check("A6 单字判定仅认 CJK 汉字",
        ConceptRegistry.isSingleCjk("牙") && !ConceptRegistry.isSingleCjk("a") &&
            !ConceptRegistry.isSingleCjk("牙齿") && !ConceptRegistry.isSingleCjk(" "))
    check("A7 描述摘要保留单字关键词",
        IntentParser.getDescription("牙")?.contains("关键词 牙") == true,
        "desc=${IntentParser.getDescription("牙")}")
    check("A8 时间/地点残留单字不误当内容词",
        ConceptRegistry.singleCjkTerm("年") == null &&
            ConceptRegistry.singleCjkTerm("在") == null &&
            IntentParser.parse("2023年", emptySet(), 1704067200000L).filtersOnly &&
            IntentParser.parse("2023年 北京", setOf("北京"), 1704067200000L).filtersOnly,
        "p4=${IntentParser.parse("2023年", emptySet(), 1704067200000L)}")

    println("== B. 全文索引与单字打分 ==")
    val toothIdx = ConceptRegistry.buildSearchIndex(M(labels = L("牙齿" to 0.90f)))
    check("B1 「牙齿」标签索引可被「牙」命中", toothIdx.score("牙") > 0f && toothIdx.score("牙齿") > 0f,
        "score=${toothIdx.score("牙")}")
    val descIdx = ConceptRegistry.buildSearchIndex(M(description = "_closeup 露出洁白的牙齿"))
    check("B2 VLM 描述索引可被「牙」命中", descIdx.score("牙") > 0f)
    val singleIdx = ConceptRegistry.buildSearchIndex(M(labels = L("牙" to 0.80f)))
    check("B3 单字标签本身也能编入索引", singleIdx.score("牙") > 0f,
        "score=${singleIdx.score("牙")}")
    val snowIdx = ConceptRegistry.buildSearchIndex(M(labels = L("雪山" to 0.90f), scene = SceneType.MOUNTAIN_HILL))
    check("B4 无关照片不命中「牙」", snowIdx.score("牙") == 0f)
    check("B5 「牙」命中证据不弱于全文基线", toothIdx.score("牙") >= 0.55f)

    println("== C. 端到端检索：单字召回与精确率 ==")
    val photos = listOf(
        itemOf(1, labels = L("牙齿" to 0.90f)),          // 牙齿
        itemOf(2, dateTaken = 1704067200000L, labels = L("牙膏" to 0.85f)), // 2024 年，只含「牙」不含「牙齿」
        itemOf(3, labels = L("书本" to 0.90f)),          // 书
        itemOf(4, labels = L("雨伞" to 0.85f)),          // 伞
        itemOf(5, labels = L("杯子" to 0.88f)),          // 杯
        itemOf(6, labels = L("桥梁" to 0.80f)),          // 桥
        itemOf(7, labels = L("金鱼" to 0.90f)),          // 鱼
        itemOf(8, labels = L("小鸟" to 0.90f)),          // 鸟
        itemOf(9, labels = L("雪山" to 0.95f)),
        itemOf(10, labels = L("汽车" to 0.95f)),
        itemOf(11, labels = L("猫" to 0.90f)),           // 概念表单字仍生效
        itemOf(12, dateTaken = 1704067200000L, labels = L("牙齿" to 0.90f)) // 2024 年牙齿
    )
    val metaMap = photos.associate { p ->
        p.id to when (p.id) {
            1L -> M(labels = L("牙齿" to 0.90f))
            2L -> M(labels = L("牙膏" to 0.85f))
            3L -> M(labels = L("书本" to 0.90f))
            4L -> M(labels = L("雨伞" to 0.85f))
            5L -> M(labels = L("杯子" to 0.88f))
            6L -> M(labels = L("桥梁" to 0.80f))
            7L -> M(labels = L("金鱼" to 0.90f))
            8L -> M(labels = L("小鸟" to 0.90f))
            9L -> M(labels = L("雪山" to 0.95f), scene = SceneType.MOUNTAIN_HILL)
            10L -> M(labels = L("汽车" to 0.95f), scene = SceneType.VEHICLE_SCENE)
            11L -> M(labels = L("猫" to 0.90f))
            else -> M(labels = L("牙齿" to 0.90f))
        }
    }

    val toothHits = hits("牙", photos, metaMap)
    check("C1 搜「牙」召回牙齿照片", 1L in toothHits && 12L in toothHits, "hits=$toothHits")
    check("C2 搜「牙」不误召雪山/汽车", 9L !in toothHits && 10L !in toothHits, "hits=$toothHits")
    check("C3 搜「牙齿」同样召回牙齿照片", hits("牙齿", photos, metaMap).containsAll(listOf(1L, 12L)))
    check("C4 「牙齿」不召回「牙膏」，「牙」召回「牙膏」",
        2L !in hits("牙齿", photos, metaMap) && 2L in toothHits)
    val singleWords = mapOf(3L to "书", 4L to "伞", 5L to "杯", 6L to "桥", 7L to "鱼", 8L to "鸟")
    val c5Detail = singleWords.map { (id, w) -> "$w:$id->${hits(w, photos, metaMap)}" }.joinToString(" ")
    check("C5 词表外单字「书/伞/杯/桥/鱼/鸟」均可召回",
        singleWords.all { (id, w) -> hits(w, photos, metaMap).contains(id) }, c5Detail)
    check("C6 概念表单字「猫」仍生效", hits("猫", photos, metaMap) == listOf(11L),
        "hits=${hits("猫", photos, metaMap)}")
    check("C7 单字查询「牙」不串召回其它物体",
        toothHits.none { it in listOf(3L, 4L, 5L, 6L, 7L, 8L, 9L, 10L, 11L) }, "hits=$toothHits")
    check("C8 严格档 80% / 90% 下「牙」仍可召回高置信标签",
        hits("牙", photos, metaMap, accuracy = 80).contains(1L) &&
            hits("牙", photos, metaMap, accuracy = 90).contains(1L))
    check("C9 关闭本地增强后单字查询仍可召回",
        hits("牙", photos, metaMap, localEnhance = false).contains(1L))
    check("C10 单字与时间硬过滤联动（2023）",
        hits("牙 2023年", photos, metaMap) == listOf(1L),
        "hits=${hits("牙 2023年", photos, metaMap)}")
    check("C11 排除条件「不要牙」能否决「牙齿」照片",
        1L !in hits("书 不要牙", photos, metaMap) && 3L in hits("书 不要牙", photos, metaMap),
        "hits=${hits("书 不要牙", photos, metaMap)}")
    check("C12 独立单字查询的 COMPOSITE 条件与 RANK 逻辑正确",
        IntentParser.parse("牙").conditions.size == 1 &&
            IntentParser.parse("牙").logicOperator == LogicOperator.RANK)
    check("C13 结果栏摘要标注单字关键词",
        IntentParser.getDescription("牙").orEmpty().contains("牙"))

    println("== D. 大模型意图解析中的单字 ==")
    val spec = SearchIntentLlm.parseResponse("""{"terms":[{"word":"牙","synonyms":["牙齿"]}],"summary":"找牙"}""")
    check("D1 模型输出单字词「牙」被保留", spec?.terms?.firstOrNull()?.word == "牙", "spec=$spec")
    check("D2 单字停用词「的」仍被过滤",
        SearchIntentLlm.parseResponse("""{"terms":["的"]}""") == null)
    val llmIntent = spec?.let { SearchIntentLlm.toSearchIntent(it, "牙") }
    check("D3 模型意图构造的关键词包含「牙」",
        llmIntent?.conditions?.firstOrNull()?.keywords?.contains("牙") == true,
        "intent=$llmIntent")
    val llmHits = llmIntent?.let {
        SearchEngine.search(it, photos, metaMap).map { r -> r.photo.id }
    }.orEmpty()
    check("D4 模型意图检索结果能召回「牙齿」照片", llmHits.contains(1L), "hits=$llmHits")
    check("D5 单字查询不被误判跑偏",
        spec != null && !SearchIntentLlm.looksOffTopic(spec, "牙", emptySet(), 1704067200000L))

    println("== E. 性能：25,000 张单字查询 ==")
    val bigPhotos = ArrayList<PhotoItem>(25000)
    val bigMeta = HashMap<Long, PhotoMetadata>(25000)
    val tagPool = listOf("牙齿", "雪山", "汽车", "书本", "雨伞", "杯子", "森林", "海滩", "夜景", "蛋糕")
    for (i in 1L..25000L) {
        val m = M(labels = L(tagPool[(i % tagPool.size).toInt()] to 0.85f))
        bigPhotos += itemOf(i)
        bigMeta[i] = m
    }
    val bigCache = ConceptRegistry.SearchDocCache()
    var bigCount = 0
    val elapsed = measureTimeMillis {
        bigCount = SearchEngine.search(
            intent = IntentParser.parse("牙"),
            photos = bigPhotos,
            metadataMap = bigMeta,
            cache = bigCache
        ).size
    }
    check("E1 25,000 张单字查询秒级完成", elapsed < 5000L && bigCount > 0,
        "${elapsed}ms, hits=$bigCount")

    println("---- V325Eval: $passed / $total passed ----")
    if (passed != total) throw AssertionError("V325Eval failed: $passed / $total")
}
