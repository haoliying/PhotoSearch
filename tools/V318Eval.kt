import com.example.photosearch.ml.VlmEndpoint

/**
 * v3.12.1 离线评测：修复「测试连接一直是测试中」「保存后没效果」，支持各种 VL 模型。
 *
 * 覆盖：
 *  A. 推理 / 思考型模型识别
 *  B. 视觉模型名识别与纯文本黑名单误判修正
 *  C. token 预算自适应
 *  D. 思考标签剥离
 *  E. content 多段数组 / reasoning 归一
 *  F. 模型类型提示与测试提示词
 *  G. 超时契约（测试最长 20 秒）
 *  H. v3.12.0 关键纯函数兼容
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

fun main() {
    println("== V318Eval: VL 模型兼容 / 测试连接超时 / 配置生效 ==")

    // ------------------------------------------------------------------
    println("== A. 推理 / 思考型模型识别 ==")
    val reasoning = listOf(
        "qwen3vl",
        "Qwen/Qwen3-VL-8B-Instruct",
        "Qwen/Qwen3-VL-235B-A22B-Thinking",
        "Qwen/Qwen3-VL-30B-A3B-Thinking",
        "deepseek-reasoner",
        "o3-mini",
        "glm-z1-air"
    )
    reasoning.forEachIndexed { i, m ->
        check("A${i + 1} 识别推理型 $m", VlmEndpoint.isReasoningModel(m))
    }
    check("A8 qwen-vl-plus 不是推理型", !VlmEndpoint.isReasoningModel("qwen-vl-plus"))
    check("A9 glm-4v-flash 不是推理型", !VlmEndpoint.isReasoningModel("glm-4v-flash"))
    check("A10 Qwen/Qwen2.5-VL-7B-Instruct 不是推理型",
        !VlmEndpoint.isReasoningModel("Qwen/Qwen2.5-VL-7B-Instruct"))
    check("A11 空模型名不是推理型", !VlmEndpoint.isReasoningModel(null))
    check("A12 大小写不敏感", VlmEndpoint.isReasoningModel("QWEN/QWEN3-VL-8B-INSTRUCT"))

    // ------------------------------------------------------------------
    println("== B. 视觉模型名识别与纯文本误判修正 ==")
    val vision = listOf(
        "qwen3vl", "Qwen/Qwen3-VL-8B-Instruct", "Qwen/Qwen2.5-VL-7B-Instruct",
        "qwen-vl-plus", "qwen-vl-max", "qwen-plus-vl", "glm-4v-flash",
        "glm-4.5v", "gpt-4o-vision", "llava-1.6", "internvl-chat"
    )
    vision.forEachIndexed { i, m ->
        check("B${i + 1} 识别视觉名 $m", VlmEndpoint.isVisionModelName(m), m)
    }
    check("B12 deepseek-chat 非视觉名", !VlmEndpoint.isVisionModelName("deepseek-chat"))
    check("B13 qwen-max 非视觉名", !VlmEndpoint.isVisionModelName("qwen-max"))
    check("B14 空名非视觉", !VlmEndpoint.isVisionModelName(null))
    // 用户反馈核心场景：各种 VL 模型不能被黑名单判成纯文本
    val mustBeVision = listOf(
        "qwen3vl", "Qwen/Qwen3-VL-8B-Instruct", "qwen-plus-vl",
        "glm-4v-flash", "Qwen/Qwen2.5-VL-7B-Instruct", "my-custom-vl-model"
    )
    mustBeVision.forEachIndexed { i, m ->
        check("B${i + 15} VL 变体不被误判纯文本 $m", !VlmEndpoint.isTextOnlyModel(m, "custom"), m)
    }
    check("B21 deepseek-chat 仍判纯文本", VlmEndpoint.isTextOnlyModel("deepseek-chat", "deepseek"))
    check("B22 qwen-plus 仍判纯文本", VlmEndpoint.isTextOnlyModel("qwen-plus", "dashscope"))
    check("B23 qwen-max 仍判纯文本", VlmEndpoint.isTextOnlyModel("qwen-max", "dashscope"))
    check("B24 DeepSeek 预设被改成 VL 模型后不判纯文本",
        !VlmEndpoint.isTextOnlyModel("Qwen/Qwen3-VL-8B-Instruct", "deepseek"))

    // ------------------------------------------------------------------
    println("== C. token 预算自适应 ==")
    check("C1 普通模型分析预算 1024",
        VlmEndpoint.tokenBudget("qwen-vl-plus", false) == 1024)
    check("C2 推理型分析预算放大到 4096",
        VlmEndpoint.tokenBudget("Qwen/Qwen3-VL-8B-Instruct", false) == 4096)
    check("C3 普通模型测试预算 96（远大于旧版 8）",
        VlmEndpoint.tokenBudget("qwen-vl-plus", true) == 96)
    check("C4 推理型测试预算 768",
        VlmEndpoint.tokenBudget("qwen3vl", true) == 768)
    check("C5 测试预算恒小于分析预算（普通）",
        VlmEndpoint.tokenBudget("qwen-vl-plus", true) < VlmEndpoint.tokenBudget("qwen-vl-plus", false))
    check("C6 测试预算恒小于分析预算（推理）",
        VlmEndpoint.tokenBudget("qwen3vl", true) < VlmEndpoint.tokenBudget("qwen3vl", false))
    check("C7 推理型预算不小于普通型",
        VlmEndpoint.tokenBudget("qwen3vl", false) > VlmEndpoint.tokenBudget("qwen-vl-plus", false))
    check("C8 空模型名走普通预算", VlmEndpoint.tokenBudget(null, false) == 1024)
    check("C9 所有预算为正", listOf(null, "qwen3vl", "qwen-vl-plus").all {
        VlmEndpoint.tokenBudget(it, true) > 0 && VlmEndpoint.tokenBudget(it, false) > 0
    })

    // ------------------------------------------------------------------
    println("== D. 思考标签剥离 ==")
    val json = "{\"description\":\"一辆轿车\",\"keywords\":[\"轿车\"]}"
    check("D1 完整 think 块被剥离",
        VlmEndpoint.stripThinking("<think>先分析画面…</think>$json") == json)
    check("D2 多行 think 块被剥离",
        VlmEndpoint.stripThinking("<think>line1\nline2\nline3</think>\n$json") == json)
    check("D3 未闭合 think 被截断后不污染 JSON",
        VlmEndpoint.stripThinking("<think>还没想完……") == "")
    check("D4 大小写不敏感",
        VlmEndpoint.stripThinking("<THINK>abc</THINK>$json") == json)
    check("D5 无 think 标签时原样（trim）",
        VlmEndpoint.stripThinking("  $json  ") == json)
    check("D6 think 在 JSON 之后也能剥离",
        VlmEndpoint.stripThinking("$json<think>补充推理</think>") == json)
    check("D7 空输入", VlmEndpoint.stripThinking("") == "")

    // ------------------------------------------------------------------
    println("== E. content 多段 / reasoning 归一 ==")
    check("E1 单段文本", VlmEndpoint.mergeContent(listOf(json)) == json)
    check("E2 多段数组按顺序拼接",
        VlmEndpoint.mergeContent(listOf("第一段", "第二段")) == "第一段\n第二段")
    check("E3 空白段被忽略",
        VlmEndpoint.mergeContent(listOf("", "  ", json)) == json)
    check("E4 多段里的 think 被剥离",
        VlmEndpoint.mergeContent(listOf("<think>reasoning</think>", json)) == json)
    check("E5 content 空且不允许 reasoning 回退时为空",
        VlmEndpoint.mergeContent(emptyList(), "思考内容", false) == "")
    check("E6 content 空但允许回退时取 reasoning",
        VlmEndpoint.mergeContent(emptyList(), "思考内容", true) == "思考内容")
    check("E7 reasoning 里的 think 也被剥离",
        VlmEndpoint.mergeContent(emptyList(), "<think>x</think>OK", true) == "OK")
    check("E8 content 优先于 reasoning",
        VlmEndpoint.mergeContent(listOf(json), "思考内容", true) == json)
    check("E9 content 只有 think 时允许 reasoning 回退",
        VlmEndpoint.mergeContent(listOf("<think>x</think>"), "OK", true) == "OK")
    check("E10 全空时返回空",
        VlmEndpoint.mergeContent(emptyList(), null, true) == "")

    // ------------------------------------------------------------------
    println("== F. 模型类型提示与测试提示词 ==")
    check("F1 推理型 VL 提示含放宽预算",
        VlmEndpoint.describeModel("Qwen/Qwen3-VL-8B-Instruct").contains("放宽"))
    check("F2 普通 VL 提示含标准多模态",
        VlmEndpoint.describeModel("qwen-vl-plus").contains("多模态"))
    check("F3 纯文本模型提示要求换模型",
        VlmEndpoint.describeModel("deepseek-chat").contains("换"))
    check("F4 空模型名无提示", VlmEndpoint.describeModel(null).isEmpty())
    check("F5 未知模型给自定义提示",
        VlmEndpoint.describeModel("my-model-xyz").contains("自定义"))
    check("F6 测试提示词非空且简短",
        VlmEndpoint.TEST_PROMPT.isNotBlank() && VlmEndpoint.TEST_PROMPT.length <= 30)

    // ------------------------------------------------------------------
    println("== G. 超时契约（不再一直测试中） ==")
    check("G1 测试硬超时 20 秒",
        VlmEndpoint.TEST_HARD_TIMEOUT_MS == 20_000L)
    check("G2 测试连接超时 8 秒",
        VlmEndpoint.TEST_CONNECT_TIMEOUT_MS == 8_000)
    check("G3 测试读超时 15 秒",
        VlmEndpoint.TEST_READ_TIMEOUT_MS == 15_000)
    check("G4 硬超时大于读超时（留兜底余量）",
        VlmEndpoint.TEST_HARD_TIMEOUT_MS > VlmEndpoint.TEST_READ_TIMEOUT_MS)
    check("G5 硬超时小于旧版 30+60 秒",
        VlmEndpoint.TEST_HARD_TIMEOUT_MS < 90_000L)
    check("G6 分析超时比测试宽松",
        VlmEndpoint.ANALYZE_READ_TIMEOUT_MS > VlmEndpoint.TEST_READ_TIMEOUT_MS)
    check("G7 分析连接超时 10 秒",
        VlmEndpoint.ANALYZE_CONNECT_TIMEOUT_MS == 10_000)
    check("G8 所有超时为正",
        listOf(VlmEndpoint.TEST_CONNECT_TIMEOUT_MS, VlmEndpoint.TEST_READ_TIMEOUT_MS,
            VlmEndpoint.ANALYZE_CONNECT_TIMEOUT_MS, VlmEndpoint.ANALYZE_READ_TIMEOUT_MS)
            .all { it > 0 })

    // ------------------------------------------------------------------
    println("== H. v3.12.0 关键纯函数兼容 ==")
    check("H1 URL 规范化",
        VlmEndpoint.normalizeApiUrl("https://api.siliconflow.cn/v1") ==
            "https://api.siliconflow.cn/v1/chat/completions")
    check("H2 非法地址拒绝", VlmEndpoint.normalizeApiUrl("not-a-url") == null)
    check("H3 配置校验缺 Key",
        VlmEndpoint.validate(null, "https://api.siliconflow.cn/v1", "qwen3vl")?.contains("API Key") == true)
    check("H4 有效配置通过",
        VlmEndpoint.validate("sk-xxx", "https://api.siliconflow.cn/v1", "qwen3vl") == null)
    check("H5 404 中文诊断",
        VlmEndpoint.formatHttpError(404, null).contains("模型名不存在"))
    check("H6 致命配置错误熔断",
        VlmEndpoint.isFatalConfigError(VlmEndpoint.formatHttpError(401, null)))
    check("H7 首条错误保留",
        VlmEndpoint.firstError("第一条", "第二条") == "第一条")
    check("H8 自定义解析用用户填的模型",
        VlmEndpoint.resolve("https://api.siliconflow.cn/v1", "qwen3vl", "custom").modelName == "qwen3vl")
    check("H9 预设可覆盖模型名",
        VlmEndpoint.resolve(null, "qwen3vl", "siliconflow").modelName == "qwen3vl")
    check("H10 空覆盖回退预设",
        VlmEndpoint.resolve(null, "", "siliconflow").modelName == "Qwen/Qwen2-VL-7B-Instruct")

    println("\n>>> $passed / $total passed")
    if (passed != total) throw AssertionError("V318Eval 有 ${total - passed} 项失败")
}
