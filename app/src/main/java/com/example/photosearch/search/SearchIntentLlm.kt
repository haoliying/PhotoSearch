package com.example.photosearch.search

import java.util.Calendar
import java.util.Locale

/**
 * v3.13.0：用大模型理解搜索意图，把自然语言转成结构化检索条件。
 *
 * 设计原则（与用户对速度的强要求一致）：
 *  - 一次搜索只调用一次**纯文本** chat/completions（不传图片、不逐张分析照片），
 *    通常与「测试连接」一样在 1~3 秒内返回；
 *  - 大模型只负责「理解人话」，实际扫 25000 张照片仍由本地 [SearchEngine] 完成；
 *  - 输出是严格受控的 JSON：时间短语 / 地点 / 核心词 + 各自同义词 / 排除词 / AND-OR；
 *    时间短语与地点再交给 [TimeQueryParser]、[LocationMatcher] 按本地口径解析，
 *    杜绝大模型编造绝对日期或幻觉地名；
 *  - 任何环节失败（无 Key、超时、HTTP 错误、JSON 非法、意图跑偏）都自动降级到
 *    [IntentParser]，搜索不阻塞、不报错中断。
 *
 * 本文件为纯 Kotlin（无 Android / 第三方依赖），可直接进入离线评测。
 */
object SearchIntentLlm {

    const val MAX_TERMS = 5
    const val MAX_SYNONYMS_PER_TERM = 5
    const val MAX_EXCLUDES = 5
    const val MAX_SUMMARY = 48

    data class Term(val word: String, val synonyms: List<String> = emptyList())

    data class Spec(
        val timeHint: String = "",
        val place: String = "",
        val terms: List<Term> = emptyList(),
        val exclude: List<String> = emptyList(),
        val logic: String = "AND",
        val summary: String = ""
    ) {
        val hasContent: Boolean get() = terms.isNotEmpty() || exclude.isNotEmpty()
        val hasAnything: Boolean get() = hasContent || timeHint.isNotBlank() || place.isNotBlank()
    }

    /** 词元清洗：去首尾标点、过滤停用词与过短词、按大小写无关去重。 */
    private val STOP = setOf(
        "照片", "图片", "相片", "帮我", "找一下", "搜索", "搜一下", "看一下", "看看",
        "有没有", "所有", "全部", "包含", "含有", "给我", "请把", "关于", "拍摄",
        "一张", "这张", "那些", "这些", "一些", "里面", "里头", "相关", "类型",
        "内容", "场景", "请", "把", "上", "下", "的", "了", "有", "和", "与",
        "或", "或者", "并且", "是", "吗", "呢", "啊", "我", "想", "要", "找",
        "给", "张", "些", "个", "一下", "里", "中", "画面", "这个", "那个",
        "the", "a", "an", "of", "in", "on", "with", "photo", "photos", "picture"
    )

    private val ASCII = Regex("^[a-z0-9 -]+$")
    private val THINK_BLOCK = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE)

    /** 当前日期串，帮助模型理解「去年 / 最近三个月」而不必自己算时间戳。 */
    fun todayText(nowMillis: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = nowMillis }
        return "%04d-%02d-%02d".format(
            Locale.US,
            c.get(Calendar.YEAR),
            c.get(Calendar.MONTH) + 1,
            c.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun buildPrompt(query: String, nowMillis: Long = System.currentTimeMillis()): String = """
你是照片搜索意图解析器。只输出一个 JSON 对象，不要 Markdown 代码块，不要任何解释文字。

任务：把用户的自然语言搜索需求解析成结构化检索条件，供本地照片检索引擎使用。当前日期：${todayText(nowMillis)}。

JSON 字段：
- "time"：时间短语字符串，如 "2023年"、"去年夏天"、"最近三个月"、"2023-06-01 到 2023-12-31"。只从原话提取，不要编造；没有则 ""
- "place"：地点名称字符串，如 "北京"、"上海"、"泰山"。只从原话提取，不要编造；没有则 ""
- "terms"：数组，每个元素为 {"word": "核心词", "synonyms": ["同义词或英文别名"]}。
  "word" 必须是画面中确实可见的主体、场景、颜色或属性，2~6 字中文或 1~2 个英文单词；
  "synonyms" 给 1~4 个常见同义说法或中英文别名，**不得混入其他类别**（例如「汽车」不要扩展出「自行车」）；
  最多 $MAX_TERMS 个 term；不要把时间、地点放进 term。
- "exclude"：数组，用户明确要排除的物体或属性，如「不要人」-> ["人"]；最多 $MAX_EXCLUDES 个；没有则 []
- "logic"："AND" 或 "OR"。用户说「或 / 或者」用 OR，其余用 AND。
- "summary"：一句 20 字以内的中文意图摘要。

严格规则：
1. 忠于原话，不要推断画面里一定有某种物体：「找去年旅游的照片」不要编造「山 / 海 / 人」。
2. 口语化表达转成可检索词：「有车的」->「汽车」，「拍吃的」->「美食」，「光着膀子」->「光膀子」。
3. 否定只写入 "exclude"，不要把否定词写进 "word"。
4. 时间、地点单独放 "time" / "place"，不重复写进 "terms"。

示例 1：
输入：2023年在北京拍的汽车，不要自行车
输出：{"time":"2023年","place":"北京","terms":[{"word":"汽车","synonyms":["轿车","car","vehicle"]}],"exclude":["自行车"],"logic":"AND","summary":"2023年北京有汽车且无自行车"}

示例 2：
输入：海滩或者雪景
输出：{"time":"","place":"","terms":[{"word":"海滩","synonyms":["沙滩","海边","beach"]},{"word":"雪景","synonyms":["雪山","下雪","snow"]}],"exclude":[],"logic":"OR","summary":"海滩或雪景"}

用户搜索：$query
""".trim()

    // ------------------------------------------------------------------
    // 容错 JSON 解析（纯 Kotlin，允许尾逗号、代码块包裹、前后说明文字）
    // ------------------------------------------------------------------

    /** 剥离思考型模型输出的 <think>...</think>（含未闭合块）。 */
    fun stripThinking(text: String): String {
        var s = THINK_BLOCK.replace(text, "")
        val idx = s.indexOf("<think>", ignoreCase = true)
        if (idx >= 0) {
            val close = s.indexOf("</think>", idx, ignoreCase = true)
            s = if (close < 0) s.substring(0, idx) else s.substring(0, idx) + s.substring(close + 8)
        }
        return s.trim()
    }

    /** 从模型回复中提取第一个完整 JSON 对象字符串；失败返回 null。 */
    fun extractJsonObject(raw: String): String? {
        val s = stripThinking(raw)
        var i = 0
        while (i < s.length) {
            if (s[i] == '{') {
                var depth = 0
                var inString = false
                var escaped = false
                var j = i
                while (j < s.length) {
                    val c = s[j]
                    if (inString) {
                        when {
                            escaped -> escaped = false
                            c == '\\' -> escaped = true
                            c == '"' -> inString = false
                        }
                    } else {
                        when (c) {
                            '"' -> inString = true
                            '{' -> depth++
                            '}' -> {
                                depth--
                                if (depth == 0) return s.substring(i, j + 1)
                            }
                        }
                    }
                    j++
                }
            }
            i++
        }
        return null
    }

    /** 极简 JSON 解析器，只支持对象 / 数组 / 字符串 / 数字 / 布尔 / null。 */
    private fun parseValue(s: String, start: Int): Pair<Any?, Int> {
        var i = skipSpace(s, start)
        if (i >= s.length) throw IllegalArgumentException("unexpected end")
        return when (s[i]) {
            '{' -> {
                val map = LinkedHashMap<String, Any?>()
                i = skipSpace(s, i + 1)
                while (i < s.length && s[i] != '}') {
                    if (s[i] == ',') { i++; continue }
                    if (s[i] != '"') throw IllegalArgumentException("expected key")
                    val (key, next) = parseString(s, i)
                    i = skipSpace(s, next)
                    if (i >= s.length || s[i] != ':') throw IllegalArgumentException("expected colon")
                    val (value, after) = parseValue(s, i + 1)
                    map[key as String] = value
                    i = skipSpace(s, after)
                    if (i < s.length && s[i] == ',') i++
                }
                if (i >= s.length || s[i] != '}') throw IllegalArgumentException("unterminated object")
                map to i + 1
            }
            '[' -> {
                val list = ArrayList<Any?>()
                i = skipSpace(s, i + 1)
                while (i < s.length && s[i] != ']') {
                    if (s[i] == ',') { i++; continue }
                    val (value, after) = parseValue(s, i)
                    list += value
                    i = skipSpace(s, after)
                    if (i < s.length && s[i] == ',') i++
                }
                if (i >= s.length || s[i] != ']') throw IllegalArgumentException("unterminated array")
                list to i + 1
            }
            '"' -> parseString(s, i)
            't' -> true to i + 4
            'f' -> false to i + 5
            'n' -> null to i + 4
            else -> {
                val begin = i
                while (i < s.length && (s[i].isDigit() || s[i] == '-' || s[i] == '+' ||
                            s[i] == '.' || s[i] == 'e' || s[i] == 'E')) i++
                if (i == begin) throw IllegalArgumentException("unexpected char ${s[i]}")
                s.substring(begin, i).toDoubleOrNull() to i
            }
        }
    }

    private fun skipSpace(s: String, start: Int): Int {
        var i = start
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    private fun parseString(s: String, start: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var i = start + 1
        while (i < s.length) {
            val c = s[i]
            if (c == '"') return sb.toString() to i + 1
            if (c == '\\' && i + 1 < s.length) {
                i++
                when (s[i]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (i + 4 < s.length) {
                            val hex = s.substring(i + 1, i + 5)
                            val code = hex.toIntOrNull(16)
                            if (code != null) sb.append(code.toChar())
                            i += 4
                        }
                    }
                    else -> sb.append(s[i])
                }
            } else {
                sb.append(c)
            }
            i++
        }
        throw IllegalArgumentException("unterminated string")
    }

    /** 解析模型响应为受控 [Spec]；不可用时返回 null，由调用方降级。 */
    fun parseResponse(raw: String): Spec? {
        val obj = extractJsonObject(raw) ?: return null
        val root = try {
            parseValue(obj, 0).first as? Map<*, *> ?: return null
        } catch (_: Exception) {
            return null
        }

        fun str(key: String): String =
            (root[key] as? String)?.trim().orEmpty().take(120)

        fun strList(key: String, max: Int): List<String> {
            val arr = root[key] as? List<*> ?: return emptyList()
            return arr.mapNotNull { it as? String }.mapNotNull { cleanTerm(it) }.distinct().take(max)
        }

        val terms = ArrayList<Term>()
        val rawTerms = root["terms"] ?: root["positive"]
        when (rawTerms) {
            is List<*> -> for (entry in rawTerms) {
                if (terms.size >= MAX_TERMS) break
                if (entry is String) {
                    cleanTerm(entry)?.let { terms += Term(it) }
                } else if (entry is Map<*, *>) {
                    val word = cleanTerm(entry["word"]?.toString().orEmpty()) ?: continue
                    val syn = ((entry["synonyms"] as? List<*>) ?: emptyList<Any?>())
                        .mapNotNull { it as? String }
                        .mapNotNull { cleanTerm(it) }
                        .filter { !it.equals(word, ignoreCase = true) }
                        .distinct()
                        .take(MAX_SYNONYMS_PER_TERM)
                    terms += Term(word, syn)
                }
            }
            is String -> cleanTerm(rawTerms)?.let { terms += Term(it) }
        }
        // 兼容扁平 synonyms 字段：附加到第一个 term
        val flatSynonyms = strList("synonyms", 16)
        if (flatSynonyms.isNotEmpty() && terms.isNotEmpty()) {
            terms[0] = terms[0].copy(
                synonyms = (terms[0].synonyms + flatSynonyms)
                    .distinctBy { it.lowercase() }
                    .take(MAX_SYNONYMS_PER_TERM)
            )
        }

        val exclude = (strList("exclude", MAX_EXCLUDES) + strList("negative", MAX_EXCLUDES))
            .distinctBy { it.lowercase() }
            .take(MAX_EXCLUDES)
            .filter { ex -> terms.none { it.word.equals(ex, ignoreCase = true) } }
        val logic = str("logic").uppercase(Locale.US)
        val summary = str("summary").take(MAX_SUMMARY)

        val spec = Spec(
            timeHint = str("time"),
            place = str("place"),
            terms = terms,
            exclude = exclude,
            logic = if (logic == "OR") "OR" else "AND",
            summary = summary
        )
        return if (spec.hasAnything) spec else null
    }

    private fun cleanTerm(raw: String): String? {
        var s = raw.trim().lowercase(Locale.US)
            .trim('"', '\'', '，', '。', '、', ',', '.', ';', '；', ':', '：', '!', '！', '?', '？')
            .replace(Regex("\\s+"), " ")
        if (s.isBlank() || s in STOP) return null
        val ascii = ASCII.matches(s)
        if (ascii) {
            if (s.length < 3) return null
        } else if (s.length < 2 && !ConceptRegistry.isSingleCjk(s)) {
            return null
        }
        if (s.length > 24) s = s.take(24)
        return s
    }

    // ------------------------------------------------------------------
    // 把大模型意图转成现有检索引擎的 SearchIntent
    // ------------------------------------------------------------------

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

    /**
     * 防止大模型「跑偏」：若本地解析出了明确概念、而模型输出的词与这些概念
     * 既无字面重合也无概念重合，视为不可信，交给调用方降级到本地解析。
     */
    fun looksOffTopic(spec: Spec, rawQuery: String, knownPlaces: Set<String>, nowMillis: Long): Boolean {
        val local = IntentParser.parse(rawQuery, knownPlaces, nowMillis)
        val localConcepts = local.conditions.mapNotNull { it.concept }.toSet()
        if (localConcepts.isEmpty() || spec.terms.isEmpty()) return false
        val queryTokens = ConceptRegistry.tokenizeQuery(rawQuery).toSet()
        return spec.terms.none { term ->
            val surfaces = listOf(term.word) + term.synonyms
            val conceptHit = surfaces.any { s ->
                ConceptRegistry.normalize(s).any { it in localConcepts }
            }
            val literalHit = surfaces.any { s ->
                s in queryTokens || queryTokens.any { t -> t.contains(s) || s.contains(t) }
            }
            conceptHit || literalHit
        }
    }

    /**
     * 构造最终 [SearchIntent]。时间 / 地点只采信能被本地解析器识别的表达，
     * 避免模型编造时间或地名造成硬过滤把结果全部滤空。
     */
    fun toSearchIntent(
        spec: Spec,
        rawQuery: String,
        knownPlaces: Set<String> = emptySet(),
        nowMillis: Long = System.currentTimeMillis(),
        baseTimeRange: TimeRange? = null,
        baseLocation: LocationQuery? = null
    ): SearchIntent {
        // 时间 / 地点是硬过滤条件，误判会把结果全部滤空，因此只采信：
        //  - 本地解析器从原话中识别出的表达；
        //  - 或模型提取出、且字面确实出现在原话中的短语（再交给本地解析器换算）。
        // 绝不采信原话里没有的编造时间 / 地名。
        val localTime = TimeQueryParser.parse(rawQuery, nowMillis).range
        val llmTime = if (spec.timeHint.isNotBlank() && rawQuery.contains(spec.timeHint)) {
            TimeQueryParser.parse(spec.timeHint, nowMillis).range
        } else null
        val time = when {
            baseTimeRange != null -> baseTimeRange
            localTime != null && llmTime != null -> {
                val inter = localTime.intersect(llmTime)
                if (inter.valid) inter else localTime
            }
            else -> localTime ?: llmTime
        }

        val localLocation = if (baseLocation != null) baseLocation
        else LocationMatcher.extract(rawQuery, knownPlaces).first
        val llmLocation = if (localLocation == null && spec.place.isNotBlank() &&
            rawQuery.contains(spec.place)
        ) {
            LocationMatcher.extract(spec.place, knownPlaces).first
        } else null
        val location = localLocation ?: llmLocation

        val conditions = ArrayList<SearchCondition>()
        val seenPositiveConcepts = HashSet<Concept>()
        val seenNegativeConcepts = HashSet<Concept>()
        val seenPositiveComposite = HashSet<String>()
        val seenNegativeComposite = HashSet<String>()

        for (term in spec.terms) {
            val concepts = ConceptRegistry.normalize(term.word)
            val keywords = (listOf(term.word) + ConceptRegistry.tokenizeQuery(term.word))
                .filter { it.length >= 2 || ConceptRegistry.isSingleCjk(it) }
                .distinct()
                .take(6)
            val expanded = (QueryExpander.expandAll(listOf(term.word)) + term.synonyms)
                .distinctBy { it.lowercase() }
                .take(16)
            if (concepts.isNotEmpty()) {
                concepts.forEach { c ->
                    if (seenPositiveConcepts.add(c)) {
                        conditions += SearchCondition(
                            type = typeFor(c),
                            concept = c,
                            keywords = keywords,
                            expandedKeywords = expanded
                        )
                    }
                }
            } else if (seenPositiveComposite.add(term.word)) {
                conditions += SearchCondition(
                    type = ConditionType.COMPOSITE,
                    keywords = keywords,
                    expandedKeywords = expanded
                )
            }
        }

        for (word in spec.exclude) {
            val concepts = ConceptRegistry.normalize(word)
            if (concepts.isNotEmpty()) {
                concepts.forEach { c ->
                    if (seenNegativeConcepts.add(c)) {
                        conditions += SearchCondition(type = typeFor(c), concept = c, negated = true)
                    }
                }
            } else if (seenNegativeComposite.add(word)) {
                conditions += SearchCondition(
                    type = ConditionType.COMPOSITE,
                    keywords = listOf(word),
                    negated = true
                )
            }
        }

        val hasFreePositive = conditions.any { it.concept == null && !it.negated }
        val logic = when {
            spec.logic == "OR" -> LogicOperator.OR
            hasFreePositive -> LogicOperator.RANK
            else -> LogicOperator.AND
        }
        return SearchIntent(
            rawQuery = rawQuery,
            conditions = conditions,
            logicOperator = logic,
            confidence = 0.9f,
            timeRange = time,
            locationQuery = location
        )
    }

    /** 结果栏展示用的一句话说明，明确标注来自 AI 意图解析。 */
    fun displaySummary(spec: Spec): String {
        val core = spec.summary.ifBlank {
            buildString {
                spec.timeHint.takeIf { it.isNotBlank() }?.let { append(it) }
                spec.place.takeIf { it.isNotBlank() }?.let {
                    if (isNotEmpty()) append(" · ")
                    append(it)
                }
                if (spec.terms.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(spec.terms.joinToString(if (spec.logic == "OR") " 或 " else " + ") { it.word })
                }
                if (spec.exclude.isNotEmpty()) {
                    append(" · 排除")
                    append(spec.exclude.joinToString("、"))
                }
            }
        }
        return "AI 理解：$core".take(MAX_SUMMARY + 12)
    }
}
