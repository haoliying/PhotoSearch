package com.example.photosearch.search

/**
 * 查询解析器。
 *
 * v3.5.2：中文切词、每个条件带查询词元、词表外词不丢弃。
 * v3.6.0：先从查询里剥离时间 / 地点短语，生成结构化 TimeRange / LocationQuery；
 *         剩余文本再做内容检索。三者按 AND 联动：
 *         「2023年在北京拍的汽车」= 2023 年 AND 北京 AND 含汽车。
 *         只有时间/地点、没有内容词时，所有通过硬过滤的照片都返回。
 */
object IntentParser {

    private val OR_SPLIT = Regex("""\s*(?:或者|或|\bor\b|\|)\s*""")
    private val AND_SPLIT = Regex("""\s*(?:并且|和|与|\band\b|&|，|,)\s*""")

    private val NEG_PATTERNS = listOf(
        Regex("""(?:没有|不含|不要|排除)\s*(.+?)(?=和|与|或者|或|,|，|$)"""),
        Regex("""(?:without|excluding|no)\s+(.+?)(?=\band\b|,|$)""", RegexOption.IGNORE_CASE)
    )

    /**
     * @param knownPlaces 当前时间区间内实际存在的地点标签，用于识别非内置城市
     *                    （Geocoder 结果、用户手动标注）。
     */
    fun parse(
        query: String,
        knownPlaces: Set<String> = emptySet(),
        nowMillis: Long = System.currentTimeMillis()
    ): SearchIntent {
        val raw = query.trim()
        if (raw.isBlank()) return SearchIntent(query, emptyList())

        // 1) 时间短语
        val (timeRange, afterTime) = TimeQueryParser.parse(raw, nowMillis)
        // 2) 地点短语
        val (locationQuery, afterLocation) = LocationMatcher.extract(afterTime, knownPlaces)
        // 3) 剩余文本做内容检索
        val content = LocationMatcher.cleanup(afterLocation)

        // v3.14.0：独立中文单字查询（「牙」「书」「伞」）。
        // 仅当剥离时间/地点与停用词后恰好剩一个实词汉字时才走此通道，
        // 既修复「牙齿能搜到、牙搜不到」，又不让时间/地点残留字污染筛选查询。
        val singleCjk = ConceptRegistry.singleCjkTerm(content)
        if (singleCjk != null) {
            val concepts = ConceptRegistry.normalize(singleCjk)
            val conditions = if (concepts.isNotEmpty()) {
                concepts.map { c -> SearchCondition(type = typeFor(c), concept = c) }
            } else {
                listOf(SearchCondition(type = ConditionType.COMPOSITE, keywords = listOf(singleCjk)))
            }
            return SearchIntent(
                rawQuery = query,
                conditions = conditions,
                logicOperator = LogicOperator.RANK,
                confidence = if (concepts.isNotEmpty()) 0.9f else 0.5f,
                timeRange = timeRange,
                locationQuery = locationQuery
            )
        }

        val (positive, negations) = extractNegations(content)

        val orParts = positive.split(OR_SPLIT).map { it.trim() }.filter { it.isNotBlank() }
        val isOr = orParts.size > 1
        val parts = if (isOr) orParts else positive.split(AND_SPLIT).map { it.trim() }.filter { it.isNotBlank() }

        val conditions = mutableListOf<SearchCondition>()
        for (part in parts) {
            val terms = ConceptRegistry.tokenizeQuery(part)
            val concepts = ConceptRegistry.normalize(part)
            // v3.11.0：只对「已归一到规范概念」的条件启用同义词扩展。
            // 词表外自由词（咖啡、笔记本电脑等）不扩展，避免把同类但不同的
            // 物体（茶 ↔ 咖啡、篮球 ↔ 跑步）混在一起造成误召。
            val expanded = if (concepts.isNotEmpty()) QueryExpander.expandAll(terms) else emptyList()
            if (concepts.isNotEmpty()) {
                concepts.forEach { c ->
                    conditions += SearchCondition(
                        type = typeFor(c), concept = c, keywords = terms,
                        expandedKeywords = expanded
                    )
                }
            } else if (terms.isNotEmpty()) {
                conditions += SearchCondition(type = ConditionType.COMPOSITE, keywords = terms)
            }
        }

        negations.forEach { neg ->
            val concepts = ConceptRegistry.normalize(neg)
            if (concepts.isEmpty()) {
                conditions += SearchCondition(
                    type = ConditionType.COMPOSITE, keywords = listOf(neg), negated = true
                )
            } else {
                concepts.forEach { c ->
                    conditions += SearchCondition(type = typeFor(c), concept = c, negated = true)
                }
            }
        }

        // 只有筛选器、没有内容条件：交给 SearchEngine 的 filtersOnly 分支
        if (conditions.isEmpty()) {
            return SearchIntent(
                rawQuery = query,
                conditions = emptyList(),
                timeRange = timeRange,
                locationQuery = locationQuery
            )
        }

        val hasFallback = conditions.any { it.concept == null && !it.negated }
        val logic = when {
            isOr -> LogicOperator.OR
            hasFallback -> LogicOperator.RANK
            else -> LogicOperator.AND
        }
        val confidence = if (hasFallback) 0.5f else 0.9f

        return SearchIntent(query, conditions, logic, confidence, timeRange, locationQuery)
    }

    private fun extractNegations(query: String): Pair<String, List<String>> {
        val negations = mutableListOf<String>()
        var positive = query
        for (pattern in NEG_PATTERNS) {
            pattern.findAll(positive).forEach { m ->
                val v = m.groupValues[1].trim()
                if (v.isNotEmpty()) negations += v
            }
            positive = pattern.replace(positive, " ").trim()
        }
        return positive to negations
    }

    private fun typeFor(c: Concept): ConditionType = when (c) {
        Concept.CAR, Concept.BICYCLE, Concept.BUS, Concept.CAT, Concept.DOG,
        Concept.FLOWER, Concept.FOREST, Concept.FOOD, Concept.BUILDING,
        Concept.BABY, Concept.PERSON, Concept.TEXT_CONTENT -> ConditionType.OBJECT
        Concept.BEACH, Concept.MOUNTAIN, Concept.MOUNT_TAI, Concept.INDOOR,
        Concept.WEDDING -> ConditionType.SCENE
        Concept.SHIRTLESS, Concept.SMILE, Concept.SELFIE, Concept.GROUP -> ConditionType.ATTRIBUTE
        Concept.NIGHT, Concept.SUNSET, Concept.SUNRISE, Concept.SNOW -> ConditionType.TIME
        Concept.SPORT -> ConditionType.ACTION
    }

    fun getDescription(query: String): String? {
        val (time, afterTime) = TimeQueryParser.parse(query.trim())
        val (loc, afterLoc) = LocationMatcher.extract(afterTime)
        val pieces = mutableListOf<String>()
        if (time != null) pieces += "时间 ${TimeQueryParser.displayLabel(time)}"
        if (loc != null) pieces += "地点 ${loc.raw}"

        val positive = extractNegations(LocationMatcher.cleanup(afterLoc)).first
        val concepts = ConceptRegistry.normalize(positive)
        if (concepts.isNotEmpty()) {
            pieces += ConceptRegistry.descriptionOf(concepts)
        } else {
            val terms = ConceptRegistry.tokenizeQuery(positive)
                .ifEmpty { ConceptRegistry.singleCjkTerm(positive)?.let { listOf(it) } ?: emptyList() }
                .sortedByDescending { it.length }
                .take(3)
            if (terms.isNotEmpty()) pieces += "关键词 ${terms.joinToString("、")}"
        }
        return if (pieces.isEmpty()) null else pieces.joinToString(" + ")
    }

    fun getSuggestions(): List<String> = listOf(
        "有车", "人物", "光膀子", "泰山", "海滩", "宠物", "美食", "建筑",
        "自行车", "咖啡", "笔记本电脑", "书", "夜景", "运动", "花卉",
        "自拍", "合影", "日落", "雪景", "婚礼", "宝宝", "室内", "气球",
        "2023年", "去年", "最近三个月", "北京", "上海", "2023年在北京拍的汽车",
        // v3.7.0：补齐时间写法的规范示例，与筛选面板提示保持一致
        "2023-06-01 到 2023-12-31", "2023年6月", "去年夏天", "国庆", "竖幅", "广角", "JPEG"
    )
}
