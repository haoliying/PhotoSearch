import com.example.photosearch.ml.VlmEndpoint

/**
 * v3.12.2 离线评测：修复「HTTP 400: height(8) or width(8) must be larger than 28 for Qwen3 VL models」。
 *
 * 覆盖：
 *  A. 测试连接图片尺寸、JPEG 合法性与体积
 *  B. HTTP 400 图片尺寸过小的中文诊断（含用户原始报错）
 *  C. v3.12.1 关键能力不回归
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
    println("== V319Eval: 测试图尺寸 / Qwen3-VL 400 诊断 ==")

    // ------------------------------------------------------------------
    println("== A. 测试连接图片尺寸与合法性 ==")
    val b64 = VlmEndpoint.TEST_IMAGE_BASE64
    val dims = VlmEndpoint.jpegDimensions(b64)
    check("A1 最小边长常量为 112", VlmEndpoint.MIN_IMAGE_SIDE == 112)
    check("A2 测试图可解析为合法 JPEG", dims != null)
    check("A3 测试图宽高均为 112×112", dims == 112 to 112, "$dims")
    check("A4 宽高严格大于 28（Qwen3-VL 要求）",
        dims != null && dims.first > 28 && dims.second > 28)
    check("A5 宽高为 28 的倍数（Qwen2/3-VL、InternVL patch 对齐）",
        dims != null && dims.first % 28 == 0 && dims.second % 28 == 0)
    check("A6 宽高为 16 的倍数（ViT patch 对齐）",
        dims != null && dims.first % 16 == 0 && dims.second % 16 == 0)
    check("A7 宽高为 14 的倍数（LLaVA / CLIP patch 对齐）",
        dims != null && dims.first % 14 == 0 && dims.second % 14 == 0)
    val raw = try { java.util.Base64.getDecoder().decode(b64) } catch (_: Exception) { ByteArray(0) }
    check("A8 JPEG 以 SOI/EOI 正确收尾",
        raw.size > 4 && raw[0] == 0xFF.toByte() && raw[1] == 0xD8.toByte() &&
            raw[raw.size - 2] == 0xFF.toByte() && raw[raw.size - 1] == 0xD9.toByte())
    check("A9 图片体积小于 4KB（测试连接不拖慢）", raw.size in 100..4096, "${raw.size} bytes")
    check("A10 base64 无换行与空白（可直接拼 data URI）",
        b64.isNotBlank() && b64.none { it.isWhitespace() })
    check("A11 非法 base64 返回 null", VlmEndpoint.jpegDimensions("not-base64!!!") == null)
    check("A12 非 JPEG 数据返回 null",
        VlmEndpoint.jpegDimensions(java.util.Base64.getEncoder().encodeToString("hello".toByteArray())) == null)
    check("A13 测试图宽高不小于最小边长保护值",
        dims != null && dims.first >= VlmEndpoint.MIN_IMAGE_SIDE && dims.second >= VlmEndpoint.MIN_IMAGE_SIDE)

    // ------------------------------------------------------------------
    println("== B. HTTP 400 尺寸过小诊断 ==")
    val userError = "height(8) or width(8) must be larger than 28 for Qwen3 VL models."
    val d1 = VlmEndpoint.formatHttpError(400, "{\"error\":{\"message\":\"$userError\"}}")
    check("B1 用户原始报错命中「图片尺寸过小」", d1.contains("图片尺寸过小"), d1)
    check("B2 不误判为「模型不支持图片」", !d1.contains("可能不支持图片"))
    check("B3 保留 HTTP 400 与原始服务端消息",
        d1.contains("HTTP 400") && d1.contains("larger than 28"))
    check("B4 提示宽高大于 28", d1.contains("大于 28"))
    val d2 = VlmEndpoint.formatHttpError(400, "image too small: 16x16")
    check("B5 英文 image too small 命中", d2.contains("图片尺寸过小"), d2)
    val d3 = VlmEndpoint.formatHttpError(400, "图片尺寸过小，最小 64")
    check("B6 中文尺寸过小命中", d3.contains("图片尺寸过小"))
    val d4 = VlmEndpoint.formatHttpError(400, "max_tokens must be larger than 8")
    check("B7 token 预算报错不误判为图片尺寸",
        !d4.contains("图片尺寸过小") && !d4.contains("可能不支持图片"), d4)
    val d5 = VlmEndpoint.formatHttpError(400, "this model does not support vision input")
    check("B8 不支持图片诊断仍生效", d5.contains("可能不支持图片"), d5)
    check("B9 500 不附带尺寸诊断", !VlmEndpoint.formatHttpError(500, userError).contains("图片尺寸过小"))
    check("B10 401 诊断不回归",
        VlmEndpoint.formatHttpError(401, null).contains("API Key 无效"))
    check("B11 诊断长度受限", d1.length <= VlmEndpoint.MAX_ERROR_LENGTH)
    check("B12 已修复的尺寸错误不触发配置熔断",
        !VlmEndpoint.isFatalConfigError(d1))

    // ------------------------------------------------------------------
    println("== C. v3.12.1 关键能力不回归 ==")
    check("C1 Qwen3-VL 识别为推理型", VlmEndpoint.isReasoningModel("Qwen/Qwen3-VL-8B-Instruct"))
    check("C2 qwen3vl 识别为视觉名", VlmEndpoint.isVisionModelName("qwen3vl"))
    check("C3 测试 token 预算推理型 768", VlmEndpoint.tokenBudget("qwen3vl", forTest = true) == 768)
    check("C4 测试 token 预算普通型 96",
        VlmEndpoint.tokenBudget("Qwen/Qwen2.5-VL-7B-Instruct", forTest = true) == 96)
    check("C5 思考标签剥离", VlmEndpoint.stripThinking("<think>ab</think>OK") == "OK")
    check("C6 content 数组归一", VlmEndpoint.mergeContent(listOf("a", "b")) == "a\nb")
    check("C7 测试提示词保持简短", VlmEndpoint.TEST_PROMPT == "请只回复 OK")
    check("C8 测试超时契约不变", VlmEndpoint.TEST_HARD_TIMEOUT_MS == 20_000L)

    println("\n>>> $passed / $total passed")
    if (passed != total) throw AssertionError("V319Eval 有 ${total - passed} 项失败")
}
