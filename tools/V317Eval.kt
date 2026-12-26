import com.example.photosearch.ml.VlmEndpoint

/**
 * v3.12.0 离线评测：大模型接入自由配置 + 错误可见 / 熔断。
 *
 * 覆盖：
 *  A. URL 规范化（Base URL / 完整端点 / 本机 http / 非法地址）
 *  B. 预设、覆盖与自定义解析（旧配置兼容）
 *  C. 配置完整性校验
 *  D. HTTP 错误中文诊断与服务端消息提炼
 *  E. 网络异常诊断
 *  F. 配置类致命错误熔断与首条错误保留
 *  G. 纯文本模型识别
 *  H. 边界与长度限制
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
    println("== V317Eval: 自定义大模型接入与错误诊断 ==")

    // ------------------------------------------------------------------
    println("== A. URL 规范化 ==")
    check("A1 硅基流动 Base URL 补全 chat/completions",
        VlmEndpoint.normalizeApiUrl("https://api.siliconflow.cn/v1") ==
            "https://api.siliconflow.cn/v1/chat/completions")
    check("A2 完整端点保持不重复拼接",
        VlmEndpoint.normalizeApiUrl("https://api.siliconflow.cn/v1/chat/completions") ==
            "https://api.siliconflow.cn/v1/chat/completions")
    check("A3 尾斜杠去除",
        VlmEndpoint.normalizeApiUrl("https://api.siliconflow.cn/v1/chat/completions/") ==
            "https://api.siliconflow.cn/v1/chat/completions")
    check("A4 智谱 v4 完整端点",
        VlmEndpoint.normalizeApiUrl("https://open.bigmodel.cn/api/paas/v4") ==
            "https://open.bigmodel.cn/api/paas/v4/chat/completions")
    check("A5 本机 http Ollama 地址",
        VlmEndpoint.normalizeApiUrl("http://127.0.0.1:11434/v1") ==
            "http://127.0.0.1:11434/v1/chat/completions")
    check("A6 localhost 自动补 http",
        VlmEndpoint.normalizeApiUrl("localhost:11434/v1") ==
            "http://localhost:11434/v1/chat/completions")
    check("A7 无协议公网地址自动补 https",
        VlmEndpoint.normalizeApiUrl("api.siliconflow.cn/v1") ==
            "https://api.siliconflow.cn/v1/chat/completions")
    check("A8 根路径补全",
        VlmEndpoint.normalizeApiUrl("https://api.openai.com") ==
            "https://api.openai.com/chat/completions")
    check("A9 相对路径 chat/completions 不重复",
        VlmEndpoint.normalizeApiUrl("https://api.openai.com/chat/completions") ==
            "https://api.openai.com/chat/completions")
    check("A10 首尾空白容错",
        VlmEndpoint.normalizeApiUrl("  https://api.siliconflow.cn/v1  ") ==
            "https://api.siliconflow.cn/v1/chat/completions")
    check("A11 空地址判非法", VlmEndpoint.normalizeApiUrl("") == null)
    check("A12 空白地址判非法", VlmEndpoint.normalizeApiUrl("   ") == null)
    check("A13 非 http(s) 协议判非法", VlmEndpoint.normalizeApiUrl("ftp://api.siliconflow.cn/v1") == null)
    check("A14 含空格地址判非法", VlmEndpoint.normalizeApiUrl("https://api.silicon.cn/v1 bad") == null)
    check("A15 含查询串地址判非法", VlmEndpoint.normalizeApiUrl("https://api.siliconflow.cn/v1?x=1") == null)
    check("A16 只有主机名判非法", VlmEndpoint.normalizeApiUrl("https://") == null)
    check("A17 displayBaseUrl 去掉端点后缀",
        VlmEndpoint.displayBaseUrl("https://api.siliconflow.cn/v1/chat/completions") ==
            "https://api.siliconflow.cn/v1")
    check("A18 displayBaseUrl 幂等",
        VlmEndpoint.displayBaseUrl("https://api.siliconflow.cn/v1") ==
            "https://api.siliconflow.cn/v1")

    // ------------------------------------------------------------------
    println("== B. 预设、覆盖与自定义解析 ==")
    val sf = VlmEndpoint.preset("siliconflow")
    check("B1 硅基流动预设地址正确", sf.apiUrl == "https://api.siliconflow.cn/v1/chat/completions")
    check("B2 硅基流动预设模型非空", sf.modelName == "Qwen/Qwen2-VL-7B-Instruct")
    check("B3 内置预设 5 个（含自定义）", VlmEndpoint.PRESETS.size == 5)
    check("B4 未知 provider 回退第一个预设", VlmEndpoint.preset("unknown").id == "zhipu")
    val sfOverride = VlmEndpoint.resolve("https://api.siliconflow.cn/v1", "Qwen/Qwen2.5-VL-7B-Instruct", "siliconflow")
    check("B5 预设下可覆盖模型名", sfOverride.modelName == "Qwen/Qwen2.5-VL-7B-Instruct")
    check("B6 预设下可覆盖地址", sfOverride.apiUrl == "https://api.siliconflow.cn/v1/chat/completions")
    val emptyOverride = VlmEndpoint.resolve("", "", "siliconflow")
    check("B7 空覆盖沿用预设模型", emptyOverride.modelName == sf.modelName)
    check("B8 空覆盖沿用预设地址", emptyOverride.apiUrl == sf.apiUrl)
    val custom = VlmEndpoint.resolve("http://192.168.1.8:8000/v1", "my-vision-model", VlmEndpoint.PROVIDER_CUSTOM)
    check("B9 自定义地址生效", custom.apiUrl == "http://192.168.1.8:8000/v1/chat/completions")
    check("B10 自定义模型生效", custom.modelName == "my-vision-model")
    check("B11 自定义显示名", custom.displayName.contains("自定义"))
    val badCustom = VlmEndpoint.resolve("bad url", "m", VlmEndpoint.PROVIDER_CUSTOM)
    check("B12 自定义非法地址不静默回退", badCustom.apiUrl.isEmpty())

    // ------------------------------------------------------------------
    println("== C. 配置完整性校验 ==")
    check("C1 完整配置通过", VlmEndpoint.validate("sk-xxx", "https://api.siliconflow.cn/v1", "Qwen/Qwen2-VL-7B-Instruct") == null)
    check("C2 Key 为空给出提示", VlmEndpoint.validate("", "https://api.siliconflow.cn/v1", "m")?.contains("API Key") == true)
    check("C3 Key 全空白给出提示", VlmEndpoint.validate("   ", "https://api.siliconflow.cn/v1", "m")?.contains("API Key") == true)
    check("C4 地址非法给出提示", VlmEndpoint.validate("sk-x", "not-a-url", "m")?.contains("接口地址不正确") == true)
    check("C5 模型名为空给出提示", VlmEndpoint.validate("sk-x", "https://api.siliconflow.cn/v1", "")?.contains("模型名未配置") == true)
    check("C6 校验提示指向设置页", VlmEndpoint.validate(null, null, null)?.contains("云端服务配置") == true)

    // ------------------------------------------------------------------
    println("== D. HTTP 错误中文诊断 ==")
    val e401 = VlmEndpoint.formatHttpError(401, """{"error":{"message":"Invalid API key"}}""")
    check("D1 401 提示 Key 无效", e401.contains("API Key 无效") && e401.contains("401"))
    check("D2 401 保留服务端消息", e401.contains("Invalid API key"))
    val e403 = VlmEndpoint.formatHttpError(403, """{"error":{"message":"Insufficient balance"}}""")
    check("D3 403 提示欠费或无权限", e403.contains("403") && e403.contains("欠费") && e403.contains("Insufficient balance"))
    val e404 = VlmEndpoint.formatHttpError(404, """{"error":{"message":"Model Qwen/Qwen2-VL-7B-Instruct not found"}}""")
    check("D4 404 提示地址或模型不存在", e404.contains("404") && e404.contains("模型名不存在") && e404.contains("not found"))
    val e429 = VlmEndpoint.formatHttpError(429, """{"error":{"message":"Rate limit exceeded"}}""")
    check("D5 429 提示限流 / 额度", e429.contains("429") && e429.contains("额度"))
    val e400 = VlmEndpoint.formatHttpError(400, """{"error":{"message":"this model does not support image input"}}""")
    check("D6 400 识别不支持图片", e400.contains("不支持图片") && e400.contains("400"))
    val e500 = VlmEndpoint.formatHttpError(502, "<html>Bad Gateway</html>")
    check("D7 5xx 提示服务端暂不可用", e500.contains("502") && e500.contains("服务端暂不可用"))
    check("D8 HTML 标签被清理", !e500.contains("<html>"))
    check("D9 无响应体也有中文诊断", VlmEndpoint.formatHttpError(401, "").contains("API Key 无效"))
    check("D10 纯文本 error 字段可提取",
        VlmEndpoint.formatHttpError(400, """{"error":"bad model"}""").contains("bad model"))
    check("D11 转义引号可还原",
        VlmEndpoint.extractServerMessage("""{"error":{"message":"model \"foo\" missing"}}""").contains("\"foo\""))
    check("D12 超长响应体被限长",
        VlmEndpoint.extractServerMessage("x".repeat(5000)).length <= 200)

    // ------------------------------------------------------------------
    println("== E. 网络异常诊断 ==")
    check("E1 超时有排查提示", VlmEndpoint.formatException(java.net.SocketTimeoutException("timeout")).contains("连接超时"))
    check("E2 域名解析失败有提示", VlmEndpoint.formatException(java.net.UnknownHostException("no host")).contains("无法解析域名"))
    check("E3 连接被拒有提示", VlmEndpoint.formatException(java.net.ConnectException("refused")).contains("连接被拒绝"))
    check("E4 SSL 异常有提示", VlmEndpoint.formatException(javax.net.ssl.SSLException("cert")).contains("证书"))
    check("E5 普通异常保留消息", VlmEndpoint.formatException(IllegalStateException("boom")).contains("boom"))
    check("E6 异常诊断限长", VlmEndpoint.formatException(IllegalStateException("z".repeat(1000))).length <= VlmEndpoint.MAX_ERROR_LENGTH)

    // ------------------------------------------------------------------
    println("== F. 熔断判定与首条错误保留 ==")
    check("F1 401 判致命", VlmEndpoint.isFatalConfigError(e401))
    check("F2 403 判致命", VlmEndpoint.isFatalConfigError(e403))
    check("F3 404 判致命", VlmEndpoint.isFatalConfigError(e404))
    check("F4 不支持图片判致命", VlmEndpoint.isFatalConfigError(e400))
    check("F5 429 非致命（可恢复）", !VlmEndpoint.isFatalConfigError(e429))
    check("F6 502 非致命（可恢复）", !VlmEndpoint.isFatalConfigError(e500))
    check("F7 超时非致命", !VlmEndpoint.isFatalConfigError("连接超时"))
    check("F8 空错误非致命", !VlmEndpoint.isFatalConfigError(null))
    check("F9 首条错误保留不被覆盖", VlmEndpoint.firstError("第一条", "第二条") == "第一条")
    check("F10 首条为空时记录新错误", VlmEndpoint.firstError(null, "新错误") == "新错误")
    check("F11 空错误不改变现有值", VlmEndpoint.firstError("原有", "") == "原有")
    check("F12 错误附带设置引导", VlmEndpoint.withConfigHint("API Key 无效").contains("云端服务配置"))

    // ------------------------------------------------------------------
    println("== G. 纯文本模型识别 ==")
    check("G1 deepseek-chat 预设判纯文本", VlmEndpoint.isTextOnlyModel("deepseek-chat", "deepseek"))
    check("G2 glm-4v-flash 判视觉", !VlmEndpoint.isTextOnlyModel("glm-4v-flash", "zhipu"))
    check("G3 qwen-vl-plus 判视觉", !VlmEndpoint.isTextOnlyModel("qwen-vl-plus", "dashscope"))
    check("G4 Qwen/Qwen2.5-VL-7B-Instruct 判视觉", !VlmEndpoint.isTextOnlyModel("Qwen/Qwen2.5-VL-7B-Instruct", "siliconflow"))
    check("G5 用户改过 deepseek 模型名后按模型判", !VlmEndpoint.isTextOnlyModel("deepseek-vl", "deepseek"))
    check("G6 未知自定义模型不误判纯文本", !VlmEndpoint.isTextOnlyModel("my-custom-vision", "custom"))

    // ------------------------------------------------------------------
    println("== H. 边界与长度限制 ==")
    check("H1 formatHttpError 整体限长", VlmEndpoint.formatHttpError(400, "a".repeat(5000)).length <= VlmEndpoint.MAX_ERROR_LENGTH)
    check("H2 withConfigHint 限长", VlmEndpoint.withConfigHint("e".repeat(1000)).length <= VlmEndpoint.MAX_ERROR_LENGTH + 40)
    check("H3 预设列表含全部旧 provider id",
        listOf("zhipu", "dashscope", "deepseek", "siliconflow").all { VlmEndpoint.PRESETS.any { p -> p.id == it } })
    check("H4 自定义预设地址与模型为空", sf.id != VlmEndpoint.PROVIDER_CUSTOM &&
        VlmEndpoint.preset(VlmEndpoint.PROVIDER_CUSTOM).apiUrl.isEmpty() &&
        VlmEndpoint.preset(VlmEndpoint.PROVIDER_CUSTOM).modelName.isEmpty())

    println("\n>>> $passed / $total passed")
    if (passed != total) throw AssertionError("V317Eval 有 ${total - passed} 项失败")
}
