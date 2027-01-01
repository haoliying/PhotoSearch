package com.example.photosearch.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.Base64
import com.example.photosearch.data.AppConfig
import com.example.photosearch.data.LabelTranslator
import com.example.photosearch.search.GroundingBox
import com.example.photosearch.search.GroundingParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * Vision-Language Model analyzer using OpenAI-compatible VLM APIs.
 *
 * v3.12.0：接口地址与模型名不再写死——从 [AppConfig] 读取用户可覆盖的
 * Base URL / 模型名，支持「自定义」接入任何 OpenAI 兼容服务；所有失败都返回
 * 可读的中文诊断（[VlmEndpoint]），并通过 [testConnection] 供设置页即时排错。
 */
class VisionLanguageAnalyzer(private val context: Context) {

    companion object {
        // v3.12.3：分析图片最长边按模型类型自适应（普通 1024 / 推理型 768），见 VlmEndpoint
        private const val JPEG_QUALITY = 80
        private const val MAX_RESPONSE_BYTES = 128 * 1024

        /**
         * v3.12.2：测试图尺寸收敛到 [VlmEndpoint]（112×112 JPEG）。
         * 旧版 8×8 图被 Qwen3-VL 以「height(8) or width(8) must be larger than 28」拒绝；
         * 112 同时大于 28 且是 28/16/14 的倍数，体积仅 ~1KB，兼顾兼容性与测试速度。
         */
        private val TEST_IMAGE_BASE64: String get() = VlmEndpoint.TEST_IMAGE_BASE64

        /** 兼容旧调用点：预设服务商（displayName, apiUrl, modelName, apiKeyUrl, freeInfo）。 */
        data class ProviderConfig(
            val id: String,
            val displayName: String,
            val apiUrl: String,
            val modelName: String,
            val apiKeyUrl: String,
            val freeInfo: String
        )

        val PROVIDERS: List<ProviderConfig> = VlmEndpoint.PRESETS.map {
            ProviderConfig(it.id, it.displayName, it.apiUrl, it.modelName, it.apiKeyUrl, it.freeInfo)
        }

        fun getProviderConfig(providerId: String): ProviderConfig =
            VlmEndpoint.preset(providerId).let {
                ProviderConfig(it.id, it.displayName, it.apiUrl, it.modelName, it.apiKeyUrl, it.freeInfo)
            }
    }

    data class VlmResult(
        val description: String,
        val keywords: List<String>,
        val success: Boolean,
        val error: String? = null
    )

    /** v3.17.0：按需目标定位结果。boxes 为空且 success=true 表示模型确认图中没有该目标。 */
    data class GroundingResult(
        val boxes: List<GroundingBox> = emptyList(),
        val success: Boolean = false,
        val error: String? = null
    )

    /** 当前生效的完整端点（供设置页回显 / 测试连接使用）。 */
    fun currentSpec(): VlmEndpoint.Spec {
        val providerId = AppConfig.getApiProvider(context)
        return VlmEndpoint.resolve(
            AppConfig.getVlmBaseUrl(context),
            AppConfig.getVlmModel(context),
            providerId
        )
    }

    suspend fun analyzePhoto(uri: Uri): VlmResult {
        return withContext(Dispatchers.IO) {
            val apiKey = AppConfig.getApiKey(context)
            val spec = currentSpec()
            val configError = VlmEndpoint.validate(apiKey, spec.apiUrl, spec.modelName)
            if (configError != null) {
                return@withContext VlmResult("", emptyList(), false, configError)
            }
            if (VlmEndpoint.isTextOnlyModel(spec.modelName, AppConfig.getApiProvider(context))) {
                return@withContext VlmResult("", emptyList(), false,
                    "「${spec.modelName}」是纯文本模型，无法分析图片；请在「设置 → 云端服务配置」换用视觉模型（如 Qwen/Qwen2.5-VL-7B-Instruct、glm-4v-flash、qwen-vl-plus）")
            }

            try {
                val bitmap = loadAndResizeBitmap(uri, VlmEndpoint.analyzeImageMaxSide(spec.modelName))
                    ?: return@withContext VlmResult("", emptyList(), false, "无法加载图片")
                val base64Image = try {
                    val normalized = ensureMinImageSize(bitmap)
                    try {
                        bitmapToBase64(normalized)
                    } finally {
                        if (normalized !== bitmap && !normalized.isRecycled) normalized.recycle()
                    }
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                analyzeWithOpenAICompatible(spec, apiKey, base64Image)
            } catch (e: Exception) {
                VlmResult("", emptyList(), false, VlmEndpoint.formatException(e))
            }
        }
    }

    /**
     * v3.17.0：按需目标定位 —— 打开某张搜索结果时，带当前搜索词发一次多模态请求，
     * 让模型输出目标外接框（0..1000 归一化坐标）。绝不在全库分析阶段调用，
     * 因此几万张照片的批量分析与搜索速度不受任何影响。
     */
    suspend fun groundObjects(uri: Uri, query: String): GroundingResult {
        val target = query.trim()
        if (target.isBlank()) return GroundingResult(emptyList(), true)
        return withContext(Dispatchers.IO) {
            val apiKey = AppConfig.getApiKey(context)
            val spec = currentSpec()
            val configError = VlmEndpoint.validate(apiKey, spec.apiUrl, spec.modelName)
            if (configError != null) return@withContext GroundingResult(error = configError)
            if (VlmEndpoint.isTextOnlyModel(spec.modelName, AppConfig.getApiProvider(context))) {
                return@withContext GroundingResult(
                    error = "「${spec.modelName}」是纯文本模型，无法定位图像中的目标；请换用视觉模型"
                )
            }
            try {
                val bitmap = loadAndResizeBitmap(uri, VlmEndpoint.analyzeImageMaxSide(spec.modelName))
                    ?: return@withContext GroundingResult(error = "无法加载图片")
                val base64Image = try {
                    val normalized = ensureMinImageSize(bitmap)
                    try {
                        bitmapToBase64(normalized)
                    } finally {
                        if (normalized !== bitmap && !normalized.isRecycled) normalized.recycle()
                    }
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                groundWithOpenAICompatible(spec, apiKey, base64Image, target)
            } catch (e: Exception) {
                GroundingResult(error = VlmEndpoint.formatException(e))
            }
        }
    }

    /**
     * 设置页「测试连接」：用与图片分析完全相同的地址 / 模型名 / Key，
     * 发一张 112×112 图片的**真实多模态**请求，让用户在跑几万张之前立刻验证
     * 「这个模型能不能收图」。
     *
     * v3.12.1 修三件事：
     *  1) 超时最长 20 秒（旧版 30+60 秒且无硬兜底，UI 一直停在「测试中…」）；
     *  2) 不再发纯文本请求（旧版对 Qwen3-VL 等思考型 VL 模型会因 8 个 token
     *     被 reasoning 吃光而卡住 / 误报，且测过也不代表图片分析可用）；
     *  3) token 预算按推理模型自适应，兼容只认 max_completion_tokens 的服务。
     */
    suspend fun testConnection(): VlmResult {
        return withContext(Dispatchers.IO) {
            val apiKey = AppConfig.getApiKey(context)
            val spec = currentSpec()
            val configError = VlmEndpoint.validate(apiKey, spec.apiUrl, spec.modelName)
            if (configError != null) {
                return@withContext VlmResult("", emptyList(), false, configError)
            }
            try {
                withTimeout(VlmEndpoint.TEST_HARD_TIMEOUT_MS) {
                    val budget = VlmEndpoint.tokenBudget(spec.modelName, forTest = true)
                    val requestBody = JSONObject().apply {
                        put("model", spec.modelName)
                        put("max_tokens", budget)
                        put("temperature", 0.0)
                        put("messages", JSONArray().put(JSONObject().apply {
                            put("role", "user")
                            put("content", JSONArray()
                                .put(JSONObject().apply {
                                    put("type", "text")
                                    put("text", VlmEndpoint.TEST_PROMPT)
                                })
                                .put(JSONObject().apply {
                                    put("type", "image_url")
                                    put("image_url", JSONObject().apply {
                                        put("url", "data:image/jpeg;base64,$TEST_IMAGE_BASE64")
                                    })
                                })
                            )
                        }))
                    }
                    var response = post(
                        spec.apiUrl, apiKey, requestBody,
                        VlmEndpoint.TEST_CONNECT_TIMEOUT_MS, VlmEndpoint.TEST_READ_TIMEOUT_MS
                    )
                    // 部分推理服务（OpenAI o 系列 / 某些网关）只认 max_completion_tokens
                    if (response.code == 400 && needsMaxCompletionTokens(response.body)) {
                        requestBody.remove("max_tokens")
                        requestBody.put("max_completion_tokens", budget)
                        response = post(
                            spec.apiUrl, apiKey, requestBody,
                            VlmEndpoint.TEST_CONNECT_TIMEOUT_MS, VlmEndpoint.TEST_READ_TIMEOUT_MS
                        )
                    }
                    if (response.code != 200) {
                        return@withTimeout VlmResult(
                            "", emptyList(), false,
                            VlmEndpoint.formatHttpError(response.code, response.body)
                        )
                    }
                    parseTestResponse(response.body, spec)
                }
            } catch (e: Exception) {
                val msg = if (e.javaClass.simpleName.contains("TimeoutCancellation")) {
                    "测试连接超时（${VlmEndpoint.TEST_HARD_TIMEOUT_MS / 1000} 秒）：服务响应过慢。" +
                        "推理/思考型 VL 模型首次加载可能较慢，可稍后重试，或换用响应更快的非思考型视觉模型"
                } else VlmEndpoint.formatException(e)
                VlmResult("", emptyList(), false, msg)
            }
        }
    }

    /** 400 且服务端明确提到 max_tokens 不支持时，改用 max_completion_tokens 重试一次。 */
    private fun needsMaxCompletionTokens(body: String?): Boolean {
        val m = body?.lowercase().orEmpty()
        return m.contains("max_tokens") &&
            (m.contains("max_completion_tokens") || m.contains("not supported") ||
                m.contains("unsupported") || m.contains("不支持") || m.contains("deprecated"))
    }

    /** 测试连接只验证「模型能收图并有内容返回」，不要求模型按索引格式输出 JSON。 */
    private fun parseTestResponse(responseBody: String, spec: VlmEndpoint.Spec): VlmResult {
        return try {
            val json = JSONObject(responseBody)
            if (json.has("error")) {
                val error = json.opt("error")
                val msg = when (error) {
                    is JSONObject -> error.optString("message", "未知错误")
                    is String -> error
                    else -> "未知错误"
                }
                return VlmResult("", emptyList(), false,
                    VlmEndpoint.extractServerMessage(msg).ifBlank { "$msg" })
            }
            val choices = json.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                return VlmResult("", emptyList(), false,
                    "服务返回为空（无 choices）：该模型可能不接受图片，或接口不是 chat/completions 兼容格式")
            }
            val message = choices.getJSONObject(0).optJSONObject("message")
            val parts = mutableListOf<String>()
            when (val content = message?.opt("content")) {
                is String -> parts += content
                is JSONArray -> for (i in 0 until content.length()) {
                    val item = content.optJSONObject(i)
                    if (item != null && item.optString("type", "text") == "text") {
                        parts += item.optString("text", "")
                    }
                }
            }
            val reasoning = message?.optString("reasoning_content").orEmpty()
                .ifBlank { message?.optString("reasoning").orEmpty() }
            val text = VlmEndpoint.mergeContent(parts, reasoning, allowReasoningFallback = true)
            if (text.isBlank()) {
                return VlmResult("", emptyList(), false,
                    "模型只返回了空的思考内容（content 为空）：思考型模型可能把 token 预算全用在 reasoning 上。" +
                        "可换非思考型 VL 模型，或确认服务商是否对该模型开放多模态输入")
            }
            val warning = if (VlmEndpoint.isTextOnlyModel(spec.modelName, AppConfig.getApiProvider(context))) {
                "；注意：该模型名看起来是纯文本模型，分析图片请换视觉模型"
            } else ""
            VlmResult(
                "连接成功（已验证可接收图片）：${spec.displayName} / ${spec.modelName}$warning",
                emptyList(), true
            )
        } catch (e: Exception) {
            VlmResult("", emptyList(), false,
                "解析服务响应失败：${VlmEndpoint.formatException(e)}")
        }
    }

    private fun analyzeWithOpenAICompatible(
        spec: VlmEndpoint.Spec,
        apiKey: String,
        base64Image: String
    ): VlmResult {
        val requestBody = JSONObject().apply {
            put("model", spec.modelName)
            // v3.12.1：思考型 VL 模型需要更大预算，否则 JSON 还没输出就被截断
            put("max_tokens", VlmEndpoint.tokenBudget(spec.modelName, forTest = false))
            put("temperature", 0.1)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", JSONArray()
                    .put(JSONObject().apply {
                        put("type", "text")
                        put("text", ANALYSIS_PROMPT)
                    })
                    .put(JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", JSONObject().apply {
                            put("url", "data:image/jpeg;base64,$base64Image")
                        })
                    })
                )
            }))
        }
        val readMs = VlmEndpoint.analyzeReadTimeoutMs(spec.modelName)
        return try {
            var response = post(spec.apiUrl, apiKey, requestBody,
                VlmEndpoint.ANALYZE_CONNECT_TIMEOUT_MS, readMs)
            // 推理服务可能只认 max_completion_tokens，自动适配一次
            if (response.code == 400 && needsMaxCompletionTokens(response.body)) {
                requestBody.remove("max_tokens")
                requestBody.put(
                    "max_completion_tokens",
                    VlmEndpoint.tokenBudget(spec.modelName, forTest = false)
                )
                response = post(spec.apiUrl, apiKey, requestBody,
                    VlmEndpoint.ANALYZE_CONNECT_TIMEOUT_MS, readMs)
            }
            if (response.code != 200) {
                VlmResult(
                    "", emptyList(), false,
                    VlmEndpoint.formatHttpError(response.code, response.body)
                )
            } else {
                parseResponse(response.body, "${spec.displayName} / ${spec.modelName}")
            }
        } catch (e: Exception) {
            VlmResult("", emptyList(), false, VlmEndpoint.formatException(e))
        }
    }

    private fun groundWithOpenAICompatible(
        spec: VlmEndpoint.Spec,
        apiKey: String,
        base64Image: String,
        query: String
    ): GroundingResult {
        val prompt = GROUNDING_PROMPT.replace("{query}", query.replace("\"", " ").take(60))
        val budget = VlmEndpoint.tokenBudget(spec.modelName, forTest = false)
        val requestBody = JSONObject().apply {
            put("model", spec.modelName)
            put("max_tokens", budget)
            put("temperature", 0.0)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", JSONArray()
                    .put(JSONObject().apply {
                        put("type", "text")
                        put("text", prompt)
                    })
                    .put(JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", JSONObject().apply {
                            put("url", "data:image/jpeg;base64,$base64Image")
                        })
                    })
                )
            }))
        }
        val readMs = VlmEndpoint.analyzeReadTimeoutMs(spec.modelName)
        return try {
            var response = post(spec.apiUrl, apiKey, requestBody,
                VlmEndpoint.ANALYZE_CONNECT_TIMEOUT_MS, readMs)
            if (response.code == 400 && needsMaxCompletionTokens(response.body)) {
                requestBody.remove("max_tokens")
                requestBody.put("max_completion_tokens", budget)
                response = post(spec.apiUrl, apiKey, requestBody,
                    VlmEndpoint.ANALYZE_CONNECT_TIMEOUT_MS, readMs)
            }
            if (response.code != 200) {
                GroundingResult(error = VlmEndpoint.formatHttpError(response.code, response.body))
            } else {
                parseGroundingResponse(response.body, "${spec.displayName} / ${spec.modelName}")
            }
        } catch (e: Exception) {
            GroundingResult(error = VlmEndpoint.formatException(e))
        }
    }

    private fun parseGroundingResponse(responseBody: String, providerName: String): GroundingResult {
        return try {
            val json = JSONObject(responseBody)
            if (json.has("error")) {
                val error = json.opt("error")
                val msg = when (error) {
                    is JSONObject -> error.optString("message", "未知错误")
                    is String -> error
                    else -> "未知错误"
                }
                return GroundingResult(error = VlmEndpoint.extractServerMessage(msg).ifBlank { "$providerName: $msg" })
            }
            val choices = json.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                return GroundingResult(error = "$providerName 返回为空（无 choices）")
            }
            val message = choices.getJSONObject(0).optJSONObject("message")
            val parts = mutableListOf<String>()
            when (val content = message?.opt("content")) {
                is String -> parts += content
                is JSONArray -> for (i in 0 until content.length()) {
                    val item = content.optJSONObject(i)
                    if (item != null && item.optString("type", "text") == "text") {
                        parts += item.optString("text", "")
                    }
                }
            }
            val reasoning = message?.optString("reasoning_content").orEmpty()
                .ifBlank { message?.optString("reasoning").orEmpty() }
            val text = VlmEndpoint.mergeContent(parts, reasoning, allowReasoningFallback = false)
            if (text.isBlank()) {
                return GroundingResult(error = if (reasoning.isNotBlank()) {
                    "$providerName 只返回了思考内容（content 为空），可换非思考型视觉模型重试"
                } else "$providerName 返回内容为空")
            }
            GroundingResult(boxes = GroundingParser.parse(text), success = true)
        } catch (e: Exception) {
            GroundingResult(error = "解析 $providerName 定位结果失败：${VlmEndpoint.formatException(e)}")
        }
    }

    private data class HttpReply(val code: Int, val body: String)

    private fun post(
        apiUrl: String,
        apiKey: String,
        requestBody: JSONObject,
        connectMs: Int = VlmEndpoint.ANALYZE_CONNECT_TIMEOUT_MS,
        readMs: Int = VlmEndpoint.ANALYZE_READ_TIMEOUT_MS
    ): HttpReply {
        val connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = connectMs
            readTimeout = readMs
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        var requestSent = false
        try {
            connection.outputStream.use { it.write(requestBody.toString().toByteArray(Charsets.UTF_8)) }
            requestSent = true
            val code = connection.responseCode
            val stream = if (code == 200) connection.inputStream else connection.errorStream
            return HttpReply(code, readLimited(stream, MAX_RESPONSE_BYTES))
        } catch (e: SocketTimeoutException) {
            // v3.12.3：请求已发出后的等待 / 读取超时并非「连不上」，单独归类给出可操作提示
            if (requestSent) throw VlmEndpoint.ReadTimeoutException(readMs, e)
            throw e
        } finally {
            try { connection.disconnect() } catch (_: Exception) { }
        }
    }

    /** 限长读取响应，避免异常响应体把内存顶爆或长时间卡住。 */
    private fun readLimited(stream: java.io.InputStream?, maxBytes: Int): String {
        if (stream == null) return ""
        return stream.bufferedReader(Charsets.UTF_8).use { reader ->
            val sb = StringBuilder()
            val buf = CharArray(2048)
            var n = reader.read(buf)
            while (n != -1 && sb.length < maxBytes) {
                sb.append(buf, 0, minOf(n, maxBytes - sb.length))
                if (sb.length < maxBytes) n = reader.read(buf)
            }
            sb.toString()
        }
    }

    private fun parseResponse(responseBody: String, providerName: String): VlmResult {
        return try {
            val json = JSONObject(responseBody)

            if (json.has("error")) {
                val error = json.opt("error")
                val msg = when (error) {
                    is JSONObject -> error.optString("message", "未知错误")
                    is String -> error
                    else -> "未知错误"
                }
                return VlmResult("", emptyList(), false,
                    VlmEndpoint.extractServerMessage(msg).ifBlank { "$providerName: $msg" })
            }

            val choices = json.optJSONArray("choices")
            if (choices == null || choices.length() == 0) {
                return VlmResult("", emptyList(), false, "$providerName 返回为空（无 choices）")
            }

            val message = choices.getJSONObject(0).optJSONObject("message")
            // v3.12.1：content 可能是 String，也可能是多段数组（Qwen3-VL / OpenAI 新格式）
            val parts = mutableListOf<String>()
            when (val content = message?.opt("content")) {
                is String -> parts += content
                is JSONArray -> for (i in 0 until content.length()) {
                    val item = content.optJSONObject(i)
                    if (item != null && item.optString("type", "text") == "text") {
                        parts += item.optString("text", "")
                    }
                }
            }
            val reasoning = message?.optString("reasoning_content").orEmpty()
                .ifBlank { message?.optString("reasoning").orEmpty() }
            // 分析阶段不把 reasoning 当描述：思考过程是噪声，会污染索引
            val text = VlmEndpoint.mergeContent(parts, reasoning, allowReasoningFallback = false)

            if (text.isBlank()) {
                val hint = if (reasoning.isNotBlank()) {
                    "$providerName 只返回思考内容（content 为空）：该思考型模型可能把 token 预算用尽，" +
                        "请换非思考型 VL 模型或减少思考开销"
                } else "$providerName 返回内容为空"
                return VlmResult("", emptyList(), false, hint)
            }

            parseVlmText(text)
        } catch (e: Exception) {
            VlmResult("", emptyList(), false,
                "解析 $providerName 响应失败：${VlmEndpoint.formatException(e)}")
        }
    }

    private fun parseVlmText(text: String): VlmResult {
        val cleaned = VlmEndpoint.stripThinking(text).trim()
            .removePrefix("```json").removePrefix("```JSON").removePrefix("```")
            .removeSuffix("```").trim()

        // 优先解析结构化 JSON（v3.5.2 提示词格式）
        val jsonStart = cleaned.indexOf('{')
        val jsonEnd = cleaned.lastIndexOf('}')
        if (jsonStart >= 0 && jsonEnd > jsonStart) {
            try {
                val obj = JSONObject(cleaned.substring(jsonStart, jsonEnd + 1))
                val desc = obj.optString("description", "").trim()
                val kws = mutableListOf<String>()
                for (key in listOf("keywords", "objects", "attributes", "scene")) {
                    when (val v = obj.opt(key)) {
                        is JSONArray -> for (i in 0 until v.length()) {
                            val s = v.optString(i, "").trim()
                            // v3.7.0：模型偶尔夹带英文关键词，统一转成中文标签
                            if (s.isNotBlank()) LabelTranslator.toChinese(s)?.let { kws += it }
                        }
                        is String -> if (v.isNotBlank()) {
                            LabelTranslator.toChinese(v.trim())?.let { kws += it }
                        }
                    }
                }
                if (desc.isNotBlank() || kws.isNotEmpty()) {
                    return VlmResult(desc, kws.distinct(), true)
                }
            } catch (_: Exception) {
                // 模型没按 JSON 输出，回退到自由文本解析
            }
        }

        var description = ""
        var keywords = listOf<String>()

        // Try structured format: 描述: ... 关键词: ...
        val descMatch = Regex(
            "描述[：:]\\s*(.+?)(?=\\n(?:关键词|标签|关键字)[：:]|$)",
            RegexOption.DOT_MATCHES_ALL
        ).find(cleaned)
        val kwMatch = Regex(
            "(?:关键词|标签|关键字)[：:]\\s*(.+?)(?=\\n|$)",
            RegexOption.DOT_MATCHES_ALL
        ).find(cleaned)

        if (descMatch != null) {
            description = descMatch.groupValues[1].trim()
        }
        if (kwMatch != null) {
            keywords = kwMatch.groupValues[1]
                .split(Regex("[,，、;；\\s]+"))
                .map { it.trim() }
                .filter { it.length >= 1 }
        }

        // Fallback: use entire text as description
        if (description.isBlank()) {
            description = cleaned
        }

        // Extract additional keywords from description if none provided
        if (keywords.isEmpty() && description.isNotBlank()) {
            keywords = extractKeywordsFromDescription(description)
        }

        // v3.7.0：无论走哪条解析路径，输出给界面的关键词一律中文
        return VlmResult(description, LabelTranslator.toChineseLabels(keywords), true)
    }

    private fun extractKeywordsFromDescription(desc: String): List<String> {
        val keywords = mutableSetOf<String>()

        val patterns = listOf(
            "汽车", "轿车", "卡车", "公交车", "摩托车", "自行车", "车辆",
            "山", "泰山", "山峰", "山顶", "登山", "爬山",
            "海", "大海", "海滩", "沙滩", "海边", "海洋",
            "河", "湖", "河流", "湖泊",
            "猫", "狗", "鸟", "鱼", "动物", "宠物",
            "花", "树", "草", "植物", "森林",
            "建筑", "房子", "大楼", "桥", "塔",
            "食物", "菜", "水果", "甜点", "饮料",
            "日落", "日出", "夕阳", "夜景",
            "运动", "跑步", "健身", "游泳", "篮球", "足球",
            "婚礼", "聚会", "演唱会",
            "自拍", "合影", "合照",
            "雪", "雨", "云",
            "手机", "电脑", "相机",
            "衣服", "裙子", "裤子", "外套", "衬衫", "T恤",
            "眼镜", "帽子", "鞋",
            "微笑", "开心",
            "室内", "户外", "室外",
            "白天", "夜晚", "晚上",
            "红色", "蓝色", "绿色", "白色", "黑色", "黄色"
        )

        for (pattern in patterns) {
            if (desc.contains(pattern)) {
                keywords.add(pattern)
            }
        }

        if (desc.contains("光膀子") || desc.contains("赤裸上身") || desc.contains("没穿上衣") ||
            desc.contains("光着上身") || desc.contains("裸露上身") || desc.contains("赤膊")) {
            keywords.add("光膀子")
        }

        return keywords.toList()
    }

    private fun loadAndResizeBitmap(uri: Uri, maxSize: Int): Bitmap? {
        return try {
            val bitmap = context.contentResolver.openInputStream(uri)?.use { inputStream ->
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(inputStream, null, options)
                inputStream.close()

                val sampleSize = calculateSampleSize(
                    options.outWidth, options.outHeight, maxSize
                )

                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val decodeOptions = BitmapFactory.Options().apply {
                        inSampleSize = sampleSize
                    }
                    BitmapFactory.decodeStream(stream, null, decodeOptions)
                }
            }
            if (bitmap == null) null else rotateByExif(uri, bitmap)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    /** 应用 EXIF 旋转。竖拍照片不旋转会导致识别质量明显下降。 */
    @Suppress("DEPRECATION")
    private fun rotateByExif(uri: Uri, bitmap: Bitmap): Bitmap {
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val exif = ExifInterface(input)
                val degrees = when (exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
                if (degrees == 0f) bitmap else {
                    val matrix = Matrix().apply { postRotate(degrees) }
                    val rotated = Bitmap.createBitmap(
                        bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true
                    )
                    if (rotated !== bitmap) bitmap.recycle()
                    rotated
                }
            } ?: bitmap
        } catch (e: Exception) {
            bitmap
        }
    }

    private fun calculateSampleSize(width: Int, height: Int, maxSize: Int): Int {
        var sampleSize = 1
        while (width / sampleSize > maxSize || height / sampleSize > maxSize) {
            sampleSize *= 2
        }
        return sampleSize
    }

    /**
     * v3.12.2：极小图（如小于 28px 的图标 / 缩略图）会被 Qwen3-VL 等模型
     * 以 HTTP 400 拒绝，送入模型前最少放大到 [VlmEndpoint.MIN_IMAGE_SIDE]，保持宽高比。
     */
    private fun ensureMinImageSize(bitmap: Bitmap): Bitmap {
        val minSide = VlmEndpoint.MIN_IMAGE_SIDE
        if (bitmap.width >= minSide && bitmap.height >= minSide) return bitmap
        val scale = maxOf(minSide.toFloat() / bitmap.width, minSide.toFloat() / bitmap.height)
        val targetW = maxOf(minSide, (bitmap.width * scale).roundToInt())
        val targetH = maxOf(minSide, (bitmap.height * scale).roundToInt())
        return Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
    }

    private fun bitmapToBase64(bitmap: Bitmap): String {
        val outputStream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, outputStream)
        return Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)
    }

    private val ANALYSIS_PROMPT = """你是一个照片索引器，为「按内容搜照片」建立索引。只描述画面中确实可见的内容。
严格输出一个 JSON 对象，不要输出 JSON 以外的任何文字，不要用代码块包裹：
{"description":"用中文一到两句话客观描述画面主体、场景、人物动作、衣着与显著物体","objects":["画面中确实存在的具体物体名称，用中文常用名词，例如 轿车、咖啡杯、笔记本电脑、雨伞、气球、篮球、书本、猫"],"scene":"场景类型，例如 室内、户外、海滩、山景、城市街道、餐厅、夜景","attributes":["显著属性，例如 夜晚、下雪、多人合影、光着上身、微笑"],"keywords":["8 到 20 个可用于检索的中文关键词，必须来自上面各项，尽量覆盖所有可搜索内容"]}

规则：
- **所有字段（description / objects / scene / attributes / keywords）一律使用简体中文**，不要输出英文单词、拼音或中英混排；仅品牌、型号等专有名词允许保留英文原文。
- 只写画面里真实存在的东西。看到山不要写「泰山」，除非画面里有可辨认的文字标识；不要猜品牌、地名、人名。
- 物体名必须用具体名词，不要用「物体」「东西」「物品」「景观」这类泛称，否则用户搜不到。
- 若画面中有人光着上身 / 没穿上衣，必须在 attributes 和 keywords 里写「光膀子」。
- 描述开头不要写「这张照片」「画面中」这类套话。""".trimIndent()

    private val GROUNDING_PROMPT = """你是图像目标定位助手。用户要找的目标：「{query}」。
只输出一个 JSON 对象，不要输出 JSON 以外的任何文字，不要用代码块包裹：
{"boxes":[{"label":"目标名称","box":[x1,y1,x2,y2],"confidence":0.9}]}

规则：
- box 四个数字是目标外接矩形在整张图片中的归一化坐标，范围 0 到 1000（左上角 0,0，右下角 1000,1000），且 x1<x2、y1<y2。
- 只框出与「{query}」直接对应的具体目标，最多 5 个；不要框天空、地面、背景或整张照片。
- 如果图片中确实没有这个目标，输出 {"boxes":[]}。
- label 用简短中文名词，confidence 为 0 到 1 的置信度。""".trimIndent()
}
