package com.example.photosearch.ml

/**
 * v3.12.0：可自由配置的大模型接入端点与错误诊断（纯 Kotlin，无 Android 依赖）。
 *
 * 背景：v3.11.x 把服务商写死在 VisionLanguageAnalyzer.PROVIDERS 里，只能用固定的
 * 接口地址和模型名；填入硅基流动的 Key 后，一旦模型下线、改名、地址不对或额度不足，
 * 后台分析只把错误写进 Logcat，界面上既看不到错误也无法自行修改，只能盲试。
 *
 * 本模块提供：
 *  - 内置预设 + 任意覆盖：接口地址与模型名均可在设置页修改，也支持「自定义」接入
 *    任何 OpenAI 兼容服务（硅基流动 / 智谱 / 通义 / OpenAI / Ollama / vLLM 等）；
 *  - 统一的 URL 规范化与配置校验；
 *  - 把 HTTP 状态码与服务端响应提炼成可读的中文诊断，供设置页「测试连接」、
 *    首页错误条、通知栏共用。
 */
object VlmEndpoint {

    const val PROVIDER_CUSTOM = "custom"
    const val MAX_ERROR_LENGTH = 320

    // v3.12.1：测试连接必须几秒内给结果，不再让用户盯着「测试中…」等 90 秒
    const val TEST_CONNECT_TIMEOUT_MS = 8_000
    const val TEST_READ_TIMEOUT_MS = 15_000
    const val TEST_HARD_TIMEOUT_MS = 20_000L
    const val ANALYZE_CONNECT_TIMEOUT_MS = 10_000
    const val ANALYZE_READ_TIMEOUT_MS = 45_000
    const val TEST_PROMPT = "请只回复 OK"

    /**
     * v3.12.3：区分「等待服务端返回」超时与「建立连接」超时。
     * 测试连接成功但分析超时，说明网络与鉴权正常，只是完整分析负载更大；
     * 若一律叫「连接超时」会误导用户去查网络。
     */
    class ReadTimeoutException(val timeoutMs: Int, cause: Throwable? = null) :
        Exception("${timeoutMs / 1000} 秒", cause)

    /** 推理 / 思考型模型单次分析给更宽松的读超时（普通模型维持 45 秒）。 */
    fun analyzeReadTimeoutMs(model: String?): Int =
        if (isReasoningModel(model)) 75_000 else ANALYZE_READ_TIMEOUT_MS

    /** 推理 / 思考型模型视觉 token 开销更大，分析图最长边收敛到 768（普通模型 1024）。 */
    fun analyzeImageMaxSide(model: String?): Int =
        if (isReasoningModel(model)) 768 else 1024

    /**
     * v3.12.2：测试连接 / 极小图保护的最小边长。
     * Qwen3-VL 明确要求高度和宽度都大于 28；112 同时是 28、16、14 的倍数，
     * 兼容 Qwen3-VL / Qwen2-VL / InternVL / LLaVA 等主流 VLM 的最小尺寸与 patch 对齐要求。
     */
    const val MIN_IMAGE_SIDE = 112

    /** 112×112 JPEG（1005 字节，base64 1340 字符），用于「测试连接」的真实多模态请求。 */
    const val TEST_IMAGE_BASE64 =
        "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCABwAHADASIAAhEBAxEB/8QAGQABAQEBAQEAAAAAAAAAAAAAAAYEBQMH/8QALRABAAABBwoHAAAAAAAAAAAAAAEDBhEWRVFlAgUSEzFxg6PC4hQVISRBQ2H/xAAZAQEBAAMBAAAAAAAAAAAAAAAAAgEEBQP/xAAiEQACAQMFAAMBAAAAAAAAAAAAARECAwQTITEyUQUSFBX/2gAMAwEAAhEDEQA/APtgCTIAAAAAAAAAAAAAAAAAcbP2fvJPD+212u0vs0aKKPyN7KTbhGG0lLOyI2vmG8/tK+Ybz+1enV4TqUlkI2vmG8/tK+Ybz+006vBqUlkI2vmG8/tK+Ybz+006vBqUlkONmHP3nfiPbanU6P2aVNNP5C52UNNOGUmmpQAYMgAARs/LP4nSskbPyz+J0vS32RFzqRpsNjJKSkcuN0PiC799WlL5Lw8OrJqhbJcs94y+RC+O4hL5Eb4b2UaH7bkzsdz+Pj/WJc+m7aMknKRyI3w+YNe1v2L6uqVycPMw6saqHunwyymHaHD6lkjZh2hw+pZIudmRb6gB5lgAARs/LP4nSskbPyz+J0vS32RFzqRMvGiT3+jK1S8KZPd6srTzZ1N/Dv8Aw/1/O45ncANQ6oapCNMnu9GVqkIUSe/1beFOpt4cr5j6/nU8zsW0w7Q4fUskbMO0OH1LJuXOzOBb6gB5lgAARs/LP4nSskbPyz+J0vS32RFzqRu1klJOORG+HxFrNq79hXVD5Lw8yrGqlbp8owjVGQyI3w3EJDIhfHe0PxXJjY7n9jH+sw58PCTk45cbofMWvYbBv2LCtKFycPMzKsmqXslwiymHaHD6lkjZh2hw+pZIudmRb6gB5lgAAcbP2YfO/D+51Op0vr0qaaP2FzsjKbTlGGk1DI2oeJcjuKh4lyO5ZC9Sr0nTpI2oeJcjuKh4lyO5ZBqVejTpI2oeJcjuKh4lyO5ZBqVejTpONmHMPkniPc67XaP16NFFP7G92QQ225ZSSShABgyAAAAAAAAAAAAAAAAH/9k="

    /**
     * 解析 base64 编码 JPEG 的宽高（遍历 SOF 标记），纯 Kotlin 实现。
     * 返回 `width to height`；非法或非 JPEG 返回 null。供自检与离线评测使用。
     */
    fun jpegDimensions(base64: String): Pair<Int, Int>? {
        val bytes = try {
            java.util.Base64.getDecoder().decode(base64)
        } catch (_: Exception) {
            return null
        }
        if (bytes.size < 4 || bytes[0] != 0xFF.toByte() || bytes[1] != 0xD8.toByte()) return null
        var i = 2
        while (i < bytes.size) {
            if (bytes[i] != 0xFF.toByte()) return null
            while (i < bytes.size && bytes[i] == 0xFF.toByte()) i++
            if (i >= bytes.size) return null
            val marker = bytes[i].toInt() and 0xFF
            i++
            // 无载荷标记（SOI / EOI / RSTn / TEM）
            if (marker == 0xD8 || marker == 0xD9 || marker == 0x01 || marker in 0xD0..0xD7) continue
            if (i + 2 > bytes.size) return null
            val length = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
            if (length < 2 || i + length > bytes.size) return null
            val isSof = marker in 0xC0..0xC3 || marker in 0xC5..0xC7 ||
                marker in 0xC9..0xCB || marker in 0xCD..0xCF
            if (isSof && length >= 7) {
                val height = ((bytes[i + 3].toInt() and 0xFF) shl 8) or (bytes[i + 4].toInt() and 0xFF)
                val width = ((bytes[i + 5].toInt() and 0xFF) shl 8) or (bytes[i + 6].toInt() and 0xFF)
                return width to height
            }
            i += length
        }
        return null
    }

    data class Spec(
        val id: String,
        val displayName: String,
        /** 完整的 chat/completions 请求地址。 */
        val apiUrl: String,
        /** 展示 / 编辑用的基础地址（不含 /chat/completions）。 */
        val baseUrl: String,
        val modelName: String,
        val apiKeyUrl: String,
        val freeInfo: String,
        /** 已知纯文本模型：无法接收图片，需明确提示换视觉模型。 */
        val textOnly: Boolean = false
    )

    val PRESETS: List<Spec> = listOf(
        Spec(
            id = "zhipu",
            displayName = "智谱AI",
            apiUrl = "https://open.bigmodel.cn/api/paas/v4/chat/completions",
            baseUrl = "https://open.bigmodel.cn/api/paas/v4",
            modelName = "glm-4v-flash",
            apiKeyUrl = "https://open.bigmodel.cn/usercenter/apikeys",
            freeInfo = "注册即送免费额度，glm-4v-flash 视觉模型；接口地址与模型名均可自行修改"
        ),
        Spec(
            id = "dashscope",
            displayName = "通义千问",
            apiUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1/chat/completions",
            baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
            modelName = "qwen-vl-plus",
            apiKeyUrl = "https://dashscope.console.aliyun.com/apiKey",
            freeInfo = "阿里云账号开通后有免费 token 额度；可换成 qwen-vl-max 等其他视觉模型"
        ),
        Spec(
            id = "deepseek",
            displayName = "DeepSeek（纯文本，不支持图片）",
            apiUrl = "https://api.deepseek.com/chat/completions",
            baseUrl = "https://api.deepseek.com",
            modelName = "deepseek-chat",
            apiKeyUrl = "https://platform.deepseek.com/api_keys",
            freeInfo = "deepseek-chat 是纯文本模型，无法分析图片；请改用视觉模型或自定义其他服务",
            textOnly = true
        ),
        Spec(
            id = "siliconflow",
            displayName = "硅基流动",
            apiUrl = "https://api.siliconflow.cn/v1/chat/completions",
            baseUrl = "https://api.siliconflow.cn/v1",
            modelName = "Qwen/Qwen2-VL-7B-Instruct",
            apiKeyUrl = "https://cloud.siliconflow.cn/account/ak",
            freeInfo = "注册后有免费额度。模型名可在下方自行修改（如 Qwen/Qwen2.5-VL-7B-Instruct），以服务商控制台实际提供的视觉模型为准"
        ),
        Spec(
            id = PROVIDER_CUSTOM,
            displayName = "自定义（任意 OpenAI 兼容）",
            apiUrl = "",
            baseUrl = "",
            modelName = "",
            apiKeyUrl = "",
            freeInfo = "填入服务商提供的接口地址（Base URL）与视觉模型名，例如 https://api.siliconflow.cn/v1 + Qwen/Qwen2.5-VL-7B-Instruct；也支持 OpenAI、Ollama、vLLM、One API 等"
        )
    )

    /** 未知 providerId 兼容回退到第一个预设，避免旧配置崩溃。 */
    fun preset(providerId: String): Spec =
        PRESETS.find { it.id == providerId } ?: PRESETS.first()

    /**
     * 把用户填写的地址统一规范化为完整的 chat/completions 端点。
     * 允许填 Base URL（https://api.siliconflow.cn/v1）或完整端点
     * （https://api.siliconflow.cn/v1/chat/completions），也允许本机 http 服务。
     * 非法地址返回 null，绝不静默拼成错地址。
     */
    fun normalizeApiUrl(raw: String?): String? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
        if (trimmed.contains('?') || trimmed.contains('#')) return null

        var s = trimmed
        if (!s.contains("://")) {
            val hostPart = s.substringBefore('/')
            // 无协议时要求看起来像域名 / IP / localhost，避免把 not-a-url 当成合法主机
            if (!hostPart.contains('.') && !hostPart.contains(':') &&
                !hostPart.equals("localhost", ignoreCase = true)
            ) return null
            s = if (hostPart.startsWith("localhost:", ignoreCase = true) ||
                hostPart.startsWith("127.0.0.1:", ignoreCase = true) ||
                hostPart.startsWith("0.0.0.0:", ignoreCase = true)
            ) "http://$s" else "https://$s"
        }
        s = s.trimEnd('/')
        val scheme = s.substringBefore("://").lowercase()
        if (scheme != "http" && scheme != "https") return null
        val afterScheme = s.substringAfter("://")
        val host = afterScheme.substringBefore('/')
        if (host.isBlank() || host.contains('@')) return null
        val path = afterScheme.substringAfter('/', "").trimEnd('/')

        return if (path.equals("chat/completions", ignoreCase = true) ||
            path.endsWith("/chat/completions", ignoreCase = true)
        ) {
            "$scheme://$host/${path.trimEnd('/')}"
        } else {
            val base = if (path.isEmpty()) "$scheme://$host" else "$scheme://$host/$path"
            "$base/chat/completions"
        }
    }

    /** 把地址显示为可编辑的 Base URL（去掉末尾 /chat/completions 与斜杠）。 */
    fun displayBaseUrl(raw: String?): String {
        val normalized = normalizeApiUrl(raw) ?: return raw?.trim().orEmpty()
        return normalized.removeSuffix("/chat/completions").trimEnd('/')
    }

    /**
     * 解析本次请求实际使用的端点：
     *  - 内置预设：地址 / 模型名可被用户覆盖，空覆盖则用预设值；
     *  - 自定义：完全使用用户填写的地址与模型名。
     */
    fun resolve(baseUrlOverride: String?, modelOverride: String?, providerId: String): Spec {
        val preset = preset(providerId)
        if (providerId == PROVIDER_CUSTOM) {
            val url = normalizeApiUrl(baseUrlOverride).orEmpty()
            return preset.copy(
                apiUrl = url,
                baseUrl = displayBaseUrl(url),
                modelName = modelOverride?.trim().orEmpty()
            )
        }
        val url = normalizeApiUrl(baseUrlOverride) ?: preset.apiUrl
        val model = modelOverride?.trim().orEmpty().ifBlank { preset.modelName }
        return preset.copy(
            apiUrl = url,
            baseUrl = displayBaseUrl(url),
            modelName = model
        )
    }

    /** 配置完整性校验；返回 null 表示通过，否则返回可直接展示给用户的中文原因。 */
    fun validate(apiKey: String?, apiUrl: String?, modelName: String?): String? {
        if (apiKey.isNullOrBlank()) {
            return "API Key 未配置：请在「设置 → 云端服务配置」填入服务商的 API Key"
        }
        if (normalizeApiUrl(apiUrl) == null) {
            return "接口地址不正确：请填 http(s) 开头的 OpenAI 兼容地址，例如 https://api.siliconflow.cn/v1"
        }
        if (modelName.isNullOrBlank()) {
            return "模型名未配置：请填服务商支持的视觉模型名称，例如 Qwen/Qwen2.5-VL-7B-Instruct"
        }
        return null
    }

    /** 把 HTTP 错误码与响应体提炼成可读中文诊断，保留关键服务器消息（限长）。 */
    fun formatHttpError(code: Int, body: String?): String {
        val hint = when (code) {
            400 -> "请求参数或模型不被接受"
            401 -> "API Key 无效或已过期"
            403 -> "无权限使用该模型，或账户欠费 / 未实名"
            404 -> "接口地址或模型名不存在"
            413 -> "图片过大，服务端拒绝"
            429 -> "请求过于频繁或免费额度已用尽"
            in 500..599 -> "服务端暂不可用"
            else -> "接口返回错误"
        }
        val detail = extractServerMessage(body)
        val extra = when {
            code == 400 && looksLikeImageTooSmall(detail) ->
                "（图片尺寸过小：部分 VL 模型要求宽高大于 28，请换用更大的照片或升级应用）"
            code == 400 && looksLikeVisionUnsupported(detail) ->
                "（该模型可能不支持图片，请换成视觉模型）"
            else -> ""
        }
        val text = "$hint（HTTP $code）$extra" + if (detail.isNotBlank()) "：$detail" else ""
        return text.take(MAX_ERROR_LENGTH)
    }

    /** 识别服务端对「图片宽高过小」的报错（如 Qwen3-VL 的 height(8) or width(8) must be larger than 28）。 */
    private fun looksLikeImageTooSmall(message: String): Boolean {
        val m = message.lowercase()
        if (m.contains("token")) return false
        val sizeComplaint = m.contains("larger than") || m.contains("too small") ||
            m.contains("smaller than") || m.contains("at least") || m.contains("minimum") ||
            m.contains("min_") || m.contains("过小") || m.contains("太小") || m.contains("小于")
        val imageContext = m.contains("height") || m.contains("width") || m.contains("image") ||
            m.contains("pixel") || m.contains("size") || m.contains("28") ||
            m.contains("尺寸") || m.contains("像素") || m.contains("分辨率")
        return sizeComplaint && imageContext
    }

    /** 从 JSON / 纯文本响应体中提取短消息，压缩空白，避免把整页 HTML 塞进界面。 */
    fun extractServerMessage(body: String?): String {
        if (body.isNullOrBlank()) return ""
        val messageRegex = Regex("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        val errorRegex = Regex("\"error\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
        val raw = messageRegex.find(body)?.groupValues?.get(1)
            ?: errorRegex.find(body)?.groupValues?.get(1)
            ?: body
        val unescaped = raw
            .replace("\\\"", "\"")
            .replace("\\n", " ")
            .replace("\\r", " ")
            .replace("\\t", " ")
            .replace("\\\\", "\\")
        return unescaped
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(200)
    }

    private fun looksLikeVisionUnsupported(message: String): Boolean {
        val m = message.lowercase()
        return m.contains("vision") || m.contains("image") || m.contains("multimodal") ||
            m.contains("不支持图片") || m.contains("不支持图像") || m.contains("does not support")
    }

    /** 把网络 / 解析异常转换成用户能看懂的中文原因。 */
    fun formatException(e: Throwable): String {
        val name = e.javaClass.simpleName
        val text = when {
            name.contains("ReadTimeout") ->
                "响应超时（${e.message ?: "服务端未在规定时间内返回"}）：服务端未在规定时间内返回完整结果。" +
                    "若「测试连接」成功但分析超时，常见原因是图片较大或推理/思考型模型较慢，" +
                    "可稍后重试或换用非思考型视觉模型（如 Qwen/Qwen2.5-VL-7B-Instruct、glm-4v-flash）"
            name.contains("SocketTimeout") -> "连接超时：检查网络，或接口地址是否可访问"
            name.contains("UnknownHost") -> "无法解析域名：检查接口地址是否拼写正确"
            name.contains("ConnectException") -> "连接被拒绝：接口地址或端口不正确"
            name.contains("SSL") || name.contains("CertPath") -> "HTTPS 证书校验失败"
            name.contains("SocketException") -> "网络连接中断"
            name.contains("JSONException") -> "服务返回内容不是 JSON，请确认填的是 chat/completions 接口"
            else -> "请求失败：${e.message ?: name}"
        }
        return text.take(MAX_ERROR_LENGTH)
    }

    /**
     * 是否为「配置 / 鉴权类」致命错误：这类错误重试再多次也不会成功，
     * 应立即熔断本轮 AI 调用并提示用户改配置，而不是对几万张照片逐一报错。
     */
    fun isFatalConfigError(error: String?): Boolean {
        if (error.isNullOrBlank()) return false
        return listOf(
            "401", "403", "404", "API Key 无效", "无权限", "模型名不存在",
            "不支持图片", "纯文本模型", "接口地址不正确", "模型名未配置"
        ).any { error.contains(it, ignoreCase = true) }
    }

    /** 名称里出现这些词即视为视觉模型；用于避免黑名单误伤各种 VL 变体。 */
    private val VISION_HINTS = listOf(
        "vl", "vision", "multimodal", "omni", "llava", "4v", "internvl"
    )

    fun isVisionModelName(model: String?): Boolean {
        val m = model?.trim()?.lowercase().orEmpty()
        if (m.isEmpty()) return false
        // 刻意用子串而非词边界：qwen3vl、internvl-chat、Qwen3-VL-8B 这类连写命名很常见
        if (VISION_HINTS.any { m.contains(it) }) return true
        // glm-4.5v / qwen2.5-v 这类「数字 + v」结尾
        return Regex("[0-9]v([^a-z0-9]|$)").containsMatchIn(m)
    }

    /**
     * 推理 / 思考型（含思考型 VL）：响应明显更慢、content 可能为空或带 <think>、
     * 需要更大的 token 预算。qwen3vl、Qwen3-VL-235B-A22B-Thinking、glm-4.5v 等都属此类。
     */
    fun isReasoningModel(model: String?): Boolean {
        val m = model?.trim()?.lowercase().orEmpty()
        if (m.isEmpty()) return false
        return listOf(
            "qwen3", "thinking", "reasoner", "deepseek-r1", "/r1", "-r1",
            "o1-", "o3-", "o4-", "gpt-oss", "glm-z1", "kimi-k2", "seed-oss"
        ).any { m.contains(it) }
    }

    /** 按模型类型给 token 预算：思考型需要额外预算，否则 content 常被思考过程吃光。 */
    fun tokenBudget(model: String?, forTest: Boolean): Int = when {
        forTest -> if (isReasoningModel(model)) 768 else 96
        isReasoningModel(model) -> 4096
        else -> 1024
    }

    /** 剥离思考型模型插入的 <think>...</think>（含被 max_tokens 截断的未闭合块）。 */
    fun stripThinking(text: String): String {
        var s = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE).replace(text, "")
        val idx = s.indexOf("<think>", ignoreCase = true)
        if (idx >= 0) {
            val close = s.indexOf("</think>", idx, ignoreCase = true)
            s = if (close < 0) s.substring(0, idx) else s.substring(0, idx) + s.substring(close + 8)
        }
        return s.trim()
    }

    /**
     * 归一 message.content：可能是纯文本、多段数组（Qwen3-VL / OpenAI 新格式），
     * 或只有 reasoning_content。返回剥离思考标签后可直接解析的文本。
     */
    fun mergeContent(
        parts: List<String>,
        reasoning: String? = null,
        allowReasoningFallback: Boolean = false
    ): String {
        val cleaned = stripThinking(parts.filter { it.isNotBlank() }.joinToString("\n"))
        if (cleaned.isNotBlank()) return cleaned
        return if (allowReasoningFallback) stripThinking(reasoning.orEmpty()) else ""
    }

    /** 设置页给用户的一句话模型类型提示。 */
    fun describeModel(model: String?): String = when {
        model.isNullOrBlank() -> ""
        isTextOnlyModel(model) -> "这是纯文本模型，无法接收图片，请换成 VL 视觉模型"
        isReasoningModel(model) && isVisionModelName(model) ->
            "推理/思考型 VL 模型：已自动放宽超时与 token 预算，可直接使用"
        isReasoningModel(model) -> "推理/思考型模型：已放宽超时与 token 预算；若不支持图片请换 VL 视觉模型"
        isVisionModelName(model) -> "视觉模型（VL）：按标准多模态格式发送图片"
        else -> "自定义模型：按标准 OpenAI 兼容多模态格式发送图片"
    }

    /** 已知纯文本模型（不含视觉输入能力），用于给出明确提示而不是发一次必败的请求。 */
    fun isTextOnlyModel(model: String?, providerId: String = ""): Boolean {
        val p = if (providerId.isBlank()) null else preset(providerId)
        // 用户显式改过模型名时，以模型名为准，不再沿用预设的纯文本标记
        if (p != null && p.textOnly && model?.trim() == p.modelName) return true
        val m = model?.trim()?.lowercase().orEmpty()
        if (m.isEmpty()) return false
        // v3.12.1：VL 变体（qwen-plus-vl、glm-4v-flash 等）一律不算纯文本，
        // 否则「支持各种 VL 模型」会被黑名单误伤
        if (isVisionModelName(m)) return false
        return listOf(
            "deepseek-chat", "deepseek-reasoner", "gpt-3.5", "text-embedding",
            "qwen-max", "qwen-plus", "qwen-turbo", "glm-4-plus", "glm-4-flash",
            "qwen3-8b", "qwen3-14b", "qwen3-32b"
        ).any { m == it || m.startsWith("$it-") }
    }

    /** 给错误提示追加「去哪改」的引导，长度受限，可直接放通知栏。 */
    fun withConfigHint(error: String?): String {
        if (error.isNullOrBlank()) return ""
        return "$error · 请在「设置 → 云端服务配置」检查并测试连接".take(MAX_ERROR_LENGTH + 40)
    }

    /** 记录分析期错误：保留第一条错误，避免被后续重复的相同错误刷掉或覆盖。 */
    fun firstError(existing: String?, incoming: String?): String? {
        if (incoming.isNullOrBlank()) return existing
        return existing ?: incoming.take(MAX_ERROR_LENGTH)
    }
}
