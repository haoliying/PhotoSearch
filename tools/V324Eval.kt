import android.net.Uri
import com.example.photosearch.data.DetectedObject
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
 * v3.13.0 离线评测：大模型搜索意图解析。
 *
 * 覆盖：
 *  - 容错 JSON 提取与受控 Spec 解析（代码块 / <think> / 废话 / 尾逗号 / 非法输入）；
 *  - 结构化意图构造（时间 / 地点 / 核心词 + 同义词 / 排除词 / AND / OR / RANK）；
 *  - 防幻觉与防跑偏（不采信模型编造的时间地点，跑偏时降级）；
 *  - 与 SearchEngine 联合检索的正确性与 25000 张性能。
 */
private var passed = 0
private var total = 0
private val NOW = 1704067200000L // 2024-01-01 00:00 UTC，固定时间避免评测漂移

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
    sceneTags: List<String> = emptyList()
): PhotoMetadata = PhotoMetadata(
    photoId = 1,
    labels = labels,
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
    dateTaken = 1672531200000L, // 2023-01-01
    displayName = "$id.jpg",
    labels = m.labels
)

fun main() {
    println("== A. 容错 JSON 提取与 Spec 解析 ==")
    val standard = """{"time":"2023年","place":"北京","terms":[{"word":"汽车","synonyms":["轿车","car"]}],"exclude":["自行车"],"logic":"AND","summary":"2023年北京有汽车"}"""
    val s1 = SearchIntentLlm.parseResponse(standard)
    check("A1 标准 JSON 解析成功", s1 != null && s1.terms.size == 1 && s1.terms[0].word == "汽车")
    check("A2 时间/地点/排除词/逻辑/摘要全解析",
        s1?.timeHint == "2023年" && s1.place == "北京" && s1.exclude == listOf("自行车") &&
            s1.logic == "AND" && s1.summary == "2023年北京有汽车")

    val fenced = "```json\n$standard\n```"
    check("A3 支持 ```json 代码块包裹", SearchIntentLlm.parseResponse(fenced)?.terms?.size == 1)

    val thinking = "<think>我先分析一下用户到底想找什么……</think>\n$standard"
    check("A4 剥离 <think> 思考块", SearchIntentLlm.parseResponse(thinking)?.terms?.size == 1)

    val chatty = "好的，以下是解析结果：$standard 希望能帮到你。"
    check("A5 支持前后说明文字", SearchIntentLlm.parseResponse(chatty)?.terms?.size == 1)

    val trailing = """{"terms":[{"word":"汽车","synonyms":["轿车",]}],"exclude":[],}"""
    check("A6 容忍尾逗号", SearchIntentLlm.parseResponse(trailing)?.terms?.firstOrNull()?.word == "汽车")

    check("A7 非法 JSON 返回 null", SearchIntentLlm.parseResponse("这不是 JSON") == null)
    check("A8 空意图返回 null", SearchIntentLlm.parseResponse("""{"time":"","place":"","terms":[],"exclude":[]}""") == null)
    check("A9 花括号不匹配 / 无 JSON 对象时解析返回 null",
        SearchIntentLlm.parseResponse("""{"terms":[{"word":"汽车"}]""") == null &&
            SearchIntentLlm.parseResponse("没有 JSON 对象") == null)

    val mixed = """{"terms":["海滩",{"word":"小狗","synonyms":["小狗","dog"]},{"word":"的"},{"word":"杯"}],"exclude":["人物","海滩"]}"""
    val s2 = SearchIntentLlm.parseResponse(mixed)
    check("A10 字符串/对象混合 + 停用词过滤，保留单字实词",
        s2?.terms?.map { it.word } == listOf("海滩", "小狗", "杯"), "terms=${s2?.terms?.map { it.word }}")
    check("A11 排除词与正向词重叠时剔除", s2?.exclude == listOf("人物"), "exclude=${s2?.exclude}")

    val flat = """{"positive":["咖啡"],"synonyms":["coffee","美式"],"negative":["茶叶"],"logic":"OR"}"""
    val s3 = SearchIntentLlm.parseResponse(flat)
    check("A12 兼容扁平 positive/synonyms/negative 格式",
        s3?.terms?.firstOrNull()?.word == "咖啡" &&
            s3.terms[0].synonyms.contains("coffee") && s3.exclude == listOf("茶叶") && s3.logic == "OR",
        "s3=$s3")

    val longSummary = """{"terms":[{"word":"猫咪"}],"summary":"${"很长的摘要".repeat(20)}"}"""
    check("A13 摘要限长", (SearchIntentLlm.parseResponse(longSummary)?.summary?.length ?: 999) <= SearchIntentLlm.MAX_SUMMARY)

    println("== B. 结构化意图构造 ==")
    val q1 = "2023年在北京拍的汽车，不要自行车"
    val spec1 = SearchIntentLlm.parseResponse(standard)!!
    val intent1 = SearchIntentLlm.toSearchIntent(spec1, q1, nowMillis = NOW)
    val tr1 = intent1.timeRange
    check("B1 时间短语正确解析为 2023 年",
        tr1 != null && tr1.label.contains("2023"),
        "time=$tr1")
    check("B2 地点识别为北京", intent1.locationQuery?.normalized == "北京", "${intent1.locationQuery}")
    val pos1 = intent1.conditions.filter { !it.negated }
    val neg1 = intent1.conditions.filter { it.negated }
    check("B3 正向 CAR 条件含同义词", pos1.any { it.concept == com.example.photosearch.search.Concept.CAR && it.expandedKeywords.contains("car") })
    check("B4 排除 BICYCLE 生效", neg1.any { it.concept == com.example.photosearch.search.Concept.BICYCLE })
    check("B5 默认 AND 逻辑", intent1.logicOperator == LogicOperator.AND)

    val specOr = SearchIntentLlm.parseResponse("""{"terms":[{"word":"海滩","synonyms":["沙滩","beach"]},{"word":"雪景","synonyms":["雪山","snow"]}],"logic":"OR"}""")!!
    val intentOr = SearchIntentLlm.toSearchIntent(specOr, "海滩或者雪景", nowMillis = NOW)
    check("B6 OR 逻辑保留", intentOr.logicOperator == LogicOperator.OR)
    check("B7 OR 双概念条件", intentOr.conditions.mapNotNull { it.concept }.toSet().containsAll(
        listOf(com.example.photosearch.search.Concept.BEACH, com.example.photosearch.search.Concept.SNOW)))

    val specFree = SearchIntentLlm.parseResponse("""{"terms":[{"word":"咖啡","synonyms":["coffee"]}]}""")!!
    val intentFree = SearchIntentLlm.toSearchIntent(specFree, "咖啡", nowMillis = NOW)
    check("B8 词表外自由词走 RANK", intentFree.logicOperator == LogicOperator.RANK)
    check("B9 自由词包含英文同义词", intentFree.conditions.any { it.expandedKeywords.contains("coffee") })

    val specHallucinate = SearchIntentLlm.parseResponse("""{"time":"2025年","place":"上海","terms":[{"word":"汽车"}]}""")!!
    val intentHallucinate = SearchIntentLlm.toSearchIntent(specHallucinate, "有汽车的照片", nowMillis = NOW)
    check("B10 不采信模型编造的时间", intentHallucinate.timeRange == null)
    check("B11 不采信模型编造的地点", intentHallucinate.locationQuery == null)

    val specOnlyTime = SearchIntentLlm.parseResponse("""{"time":"2023年"}""")!!
    val intentOnlyTime = SearchIntentLlm.toSearchIntent(specOnlyTime, "2023年", nowMillis = NOW)
    check("B12 纯时间意图为 filtersOnly", intentOnlyTime.filtersOnly && intentOnlyTime.timeRange != null)

    val specPick = SearchIntentLlm.parseResponse("""{"time":"2023年","terms":[{"word":"汽车"}]}""")!!
    val intentPick = SearchIntentLlm.toSearchIntent(
        specPick, "2023年拍的汽车", nowMillis = NOW,
        baseTimeRange = com.example.photosearch.search.TimeRange(NOW - 1000L, NOW + 1000L, "筛选面板")
    )
    check("B13 筛选面板时间优先于模型", intentPick.timeRange?.label == "筛选面板")

    val offTopic = SearchIntentLlm.parseResponse("""{"terms":[{"word":"天空","synonyms":["cloud"]}]}""")!!
    check("B14 识别跑偏意图（汽车查询返回天空）",
        SearchIntentLlm.looksOffTopic(offTopic, "有汽车的照片", emptySet(), NOW))
    val onTopic = SearchIntentLlm.parseResponse("""{"terms":[{"word":"轿车","synonyms":["car"]}]}""")!!
    check("B15 不误判同义意图为跑偏",
        !SearchIntentLlm.looksOffTopic(onTopic, "有汽车的照片", emptySet(), NOW))

    check("B16 摘要带 AI 理解前缀", SearchIntentLlm.displaySummary(s1!!).startsWith("AI 理解："))

    println("== C. 与 SearchEngine 联合检索 ==")
    val photos = listOf(
        tripleOf(1L, M(vlmKeywords = listOf("汽车", "轿车"), description = "白色轿车停在路边")),
        tripleOf(2L, M(labels = L("car" to .90f, "vehicle" to .82f), scene = SceneType.VEHICLE_SCENE)),
        tripleOf(3L, M(vlmKeywords = listOf("自行车"), labels = L("bicycle" to .92f))),
        tripleOf(4L, M(vlmKeywords = listOf("猫"), labels = L("cat" to .91f))),
        tripleOf(5L, M(vlmKeywords = listOf("汽车", "猫"), description = "一只猫趴在汽车旁"))
    )
    val items = photos.map { it.first }
    val meta = photos.associate { it.first.id to it.second }
    val cache = ConceptRegistry.SearchDocCache()

    val carOnly = SearchIntentLlm.toSearchIntent(
        SearchIntentLlm.parseResponse("""{"terms":[{"word":"汽车","synonyms":["car","vehicle","轿车"]}],"exclude":["自行车"]}""")!!,
        "汽车，不要自行车", nowMillis = NOW
    )
    val carHits = SearchEngine.search(carOnly, items, meta, cache = cache, accuracyPercent = 50).map { it.photo.id }
    check("C1 搜汽车命中 VLM 关键词与英文标签照片", carHits.containsAll(listOf(1L, 2L, 5L)), "hits=$carHits")
    check("C2 排除自行车照", !carHits.contains(3L))
    check("C3 排除纯猫照", !carHits.contains(4L))

    val catOnly = SearchIntentLlm.toSearchIntent(
        SearchIntentLlm.parseResponse("""{"terms":[{"word":"猫咪","synonyms":["cat","小猫"]}]}""")!!,
        "猫咪", nowMillis = NOW
    )
    val catHits = SearchEngine.search(catOnly, items, meta, cache = cache, accuracyPercent = 50).map { it.photo.id }
    check("C4 搜猫命中猫照并排除汽车照", catHits.containsAll(listOf(4L, 5L)) && !catHits.contains(1L), "hits=$catHits")

    val localIntent = IntentParser.parse("汽车", nowMillis = NOW)
    val llmCar = SearchIntentLlm.toSearchIntent(
        SearchIntentLlm.parseResponse("""{"terms":[{"word":"汽车","synonyms":["car","vehicle"]}]}""")!!,
        "汽车", nowMillis = NOW
    )
    val localHits = SearchEngine.search(localIntent, items, meta, cache = cache, accuracyPercent = 50).map { it.photo.id }
    val llmHits = SearchEngine.search(llmCar, items, meta, cache = cache, accuracyPercent = 50).map { it.photo.id }
    check("C5 与本地解析在简单查询上一致", localHits == llmHits, "local=$localHits llm=$llmHits")

    println("== D. 25000 张性能 ==")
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
    val bigItems = ArrayList<PhotoItem>(n)
    val bigMeta = HashMap<Long, PhotoMetadata>(n)
    for (i in 0 until n) {
        val labels = words.map { PhotoLabel(it.first, it.second) }
        val m = PhotoMetadata(photoId = i.toLong(), labels = labels,
            sceneType = scenes[i % scenes.size], sceneTags = listOf("户外", "室内"), isAnalyzed = true)
        bigMeta[i.toLong()] = m
        bigItems.add(itemOf(i.toLong(), m))
    }
    val bigCache = ConceptRegistry.SearchDocCache()
    val bigIntent = SearchIntentLlm.toSearchIntent(
        SearchIntentLlm.parseResponse("""{"terms":[{"word":"自行车","synonyms":["单车","bicycle"]}],"exclude":["咖啡"]}""")!!,
        "自行车，不要咖啡", nowMillis = NOW
    )
    var bigCount = 0
    val ms = measureTimeMillis {
        bigCount = SearchEngine.search(bigIntent, bigItems, bigMeta, cache = bigCache, accuracyPercent = 50).size
    }
    check("D1 AI 意图在 25000 张上秒级完成", ms < 6000L, "${ms}ms")
    check("D2 有结果返回", bigCount > 0, "$bigCount 张")

    println("---- V324Eval: $passed / $total passed ----")
    if (passed != total) throw AssertionError("V324Eval failed: ${total - passed} assertions")
}

private fun tripleOf(id: Long, m: PhotoMetadata): Triple<PhotoItem, PhotoMetadata, DetectedObject> =
    Triple(itemOf(id, m), m, DetectedObject("x", 0f))
