import com.example.photosearch.ml.VlmEndpoint

/**
 * v3.12.3 离线评测：「测试连接成功但单张重新分析提示连接超时」。
 *
 * 覆盖：
 *  A. 连接超时与响应超时诊断区分
 *  B. 分析图片尺寸 / 读超时按模型类型自适应
 *  C. v3.12.2 关键能力不回归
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
    println("== V320Eval: 超时诊断区分 / 分析负载自适应 ==")

    // ------------------------------------------------------------------
    println("== A. 连接超时与响应超时诊断 ==")
    val connectErr = VlmEndpoint.formatException(java.net.SocketTimeoutException("connect timed out"))
    check("A1 建立连接超时仍报「连接超时」", connectErr.contains("连接超时"), connectErr)
    check("A2 连接超时不报「响应超时」", !connectErr.contains("响应超时"))
    val readErr = VlmEndpoint.formatException(VlmEndpoint.ReadTimeoutException(75_000))
    check("A3 请求已发出的等待超时报「响应超时」", readErr.contains("响应超时"), readErr)
    check("A4 响应超时不误报「连接超时」", !readErr.contains("连接超时"))
    check("A5 响应超时显示具体秒数", readErr.contains("75 秒"))
    check("A6 解释测试成功但分析超时的原因",
        readErr.contains("测试连接") && readErr.contains("图片较大") && readErr.contains("思考型"))
    check("A7 给出换非思考型模型的建议", readErr.contains("Qwen/Qwen2.5-VL-7B-Instruct"))
    check("A8 响应超时诊断限长", readErr.length <= VlmEndpoint.MAX_ERROR_LENGTH)
    check("A9 ReadTimeoutException 保留原始异常",
        VlmEndpoint.ReadTimeoutException(45_000, java.net.SocketTimeoutException()).cause != null)
    check("A10 网络异常诊断不回归",
        VlmEndpoint.formatException(java.net.UnknownHostException("x")).contains("无法解析域名"))

    // ------------------------------------------------------------------
    println("== B. 分析负载自适应 ==")
    val reasoningModels = listOf("Qwen/Qwen3-VL-8B-Instruct", "qwen3vl",
        "Qwen/Qwen3-VL-235B-A22B-Thinking", "Qwen/Qwen3-VL-30B-A3B-Thinking")
    reasoningModels.forEachIndexed { i, m ->
        check("B${i + 1} 推理型读超时放宽到 75 秒 $m",
            VlmEndpoint.analyzeReadTimeoutMs(m) == 75_000, m)
        check("B${i + 5} 推理型分析图最长边 768 $m",
            VlmEndpoint.analyzeImageMaxSide(m) == 768, m)
    }
    val normalModels = listOf("Qwen/Qwen2.5-VL-7B-Instruct", "glm-4v-flash", "qwen-vl-plus")
    normalModels.forEachIndexed { i, m ->
        check("B${i + 9} 普通模型读超时保持 45 秒 $m",
            VlmEndpoint.analyzeReadTimeoutMs(m) == 45_000, m)
        check("B${i + 12} 普通模型分析图最长边 1024 $m",
            VlmEndpoint.analyzeImageMaxSide(m) == 1024, m)
    }
    check("B15 自适应读超时严格大于测试硬超时",
        VlmEndpoint.analyzeReadTimeoutMs("qwen3vl") > VlmEndpoint.TEST_HARD_TIMEOUT_MS)
    check("B16 自适应图边长满足 Qwen3-VL > 28",
        VlmEndpoint.analyzeImageMaxSide("qwen3vl") > 28)
    check("B17 768 为 16 的倍数（ViT patch 对齐）",
        VlmEndpoint.analyzeImageMaxSide("qwen3vl") % 16 == 0)
    check("B18 连接超时不随模型变化",
        VlmEndpoint.ANALYZE_CONNECT_TIMEOUT_MS == 10_000)
    check("B19 推理型 token 预算仍为 4096（避免 JSON 被思考吃光）",
        VlmEndpoint.tokenBudget("qwen3vl", forTest = false) == 4096)

    // ------------------------------------------------------------------
    println("== C. v3.12.2 关键能力不回归 ==")
    check("C1 测试图 112×112",
        VlmEndpoint.jpegDimensions(VlmEndpoint.TEST_IMAGE_BASE64) == 112 to 112)
    check("C2 最小边长保护 112", VlmEndpoint.MIN_IMAGE_SIDE == 112)
    val d = VlmEndpoint.formatHttpError(400,
        "{\"error\":{\"message\":\"height(8) or width(8) must be larger than 28 for Qwen3 VL models.\"}}")
    check("C3 图片尺寸过小诊断仍生效", d.contains("图片尺寸过小"))
    check("C4 不支持图片诊断仍生效",
        VlmEndpoint.formatHttpError(400, "does not support vision").contains("可能不支持图片"))
    check("C5 测试硬超时仍为 20 秒", VlmEndpoint.TEST_HARD_TIMEOUT_MS == 20_000L)
    check("C6 URL 规范化不回归",
        VlmEndpoint.normalizeApiUrl("https://api.siliconflow.cn/v1") ==
            "https://api.siliconflow.cn/v1/chat/completions")

    println("\n>>> $passed / $total passed")
    if (passed != total) throw AssertionError("V320Eval 有 ${total - passed} 项失败")
}
