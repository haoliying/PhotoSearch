package com.example.photosearch.ml

import com.example.photosearch.search.SearchIntent
import com.example.photosearch.search.SearchIntentLlm
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/**
 * v3.13.0：大模型搜索意图解析的 HTTP 客户端。
 *
 * 与照片分析共用用户在「设置 → 云端服务配置」填的端点与 Key，但：
 *  - 每次搜索只发 1 次**纯文本**请求（不传图片），因此纯文本模型也能用；
 *  - 超时明显短于照片分析（连接 6 秒、读取 12 秒；思考型 20 秒），
 *    避免搜索框长时间停在「搜索中…」；
 *  - 任何失败都返回 [ParseOutcome.error]，由 ViewModel 静默降级到本地 IntentParser，
 *    不阻断检索。
 */
object SearchIntentClient {

    private const val CONNECT_TIMEOUT_MS = 6_000
    private const val READ_TIMEOUT_MS = 12_000
    private const val READ_TIMEOUT_REASONING_MS = 20_000
    private const val MAX_RESPONSE_BYTES = 64 * 1024

    data class ParseOutcome(
        val intent: SearchIntent? = null,
        val spec: SearchIntentLlm.Spec? = null,
        val error: String? = null,
        val cancelled: Boolean = false
    )

    fun parse(
        query: String,
        spec: VlmEndpoint.Spec,
        apiKey: String,
        knownPlaces: Set<String> = emptySet(),
        nowMillis: Long = System.currentTimeMillis(),
        isCancelled: () -> Boolean = { false }
    ): ParseOutcome {
        val configError = VlmEndpoint.validate(apiKey, spec.apiUrl, spec.modelName)
        if (configError != null) return ParseOutcome(error = configError)

        if (isCancelled()) return ParseOutcome(cancelled = true)

        val budget = if (VlmEndpoint.isReasoningModel(spec.modelName)) 900 else 512
        val readMs = if (VlmEndpoint.isReasoningModel(spec.modelName)) {
            READ_TIMEOUT_REASONING_MS
        } else READ_TIMEOUT_MS

        val body = JSONObject().apply {
            put("model", spec.modelName)
            put("max_tokens", budget)
            put("temperature", 0)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", SearchIntentLlm.buildPrompt(query, nowMillis))
            }))
        }

        return try {
            var reply = post(spec.apiUrl, apiKey, body, readMs)
            if (reply.first == 400 && needsMaxCompletionTokens(reply.second)) {
                if (isCancelled()) return ParseOutcome(cancelled = true)
                body.remove("max_tokens")
                body.put("max_completion_tokens", budget)
                reply = post(spec.apiUrl, apiKey, body, readMs)
            }
            if (isCancelled()) return ParseOutcome(cancelled = true)
            if (reply.first != 200) {
                return ParseOutcome(error = VlmEndpoint.formatHttpError(reply.first, reply.second))
            }
            val text = extractReplyText(reply.second)
            if (text.isBlank()) {
                return ParseOutcome(error = "大模型未返回意图内容，已自动使用本地解析")
            }
            val parsed = SearchIntentLlm.parseResponse(text)
                ?: return ParseOutcome(error = "大模型返回的意图格式不可识别，已自动使用本地解析")
            if (SearchIntentLlm.looksOffTopic(parsed, query, knownPlaces, nowMillis)) {
                return ParseOutcome(error = "大模型理解与查询不匹配，已自动使用本地解析")
            }
            val intent = SearchIntentLlm.toSearchIntent(
                spec = parsed,
                rawQuery = query,
                knownPlaces = knownPlaces,
                nowMillis = nowMillis
            )
            ParseOutcome(intent = intent, spec = parsed)
        } catch (e: SocketTimeoutException) {
            ParseOutcome(error = VlmEndpoint.formatException(e))
        } catch (e: Exception) {
            ParseOutcome(error = VlmEndpoint.formatException(e))
        }
    }

    private fun needsMaxCompletionTokens(body: String?): Boolean {
        if (body == null) return false
        val m = body.lowercase()
        return m.contains("max_completion_tokens") ||
            m.contains("max_tokens") && (m.contains("unsupported") || m.contains("not allowed"))
    }

    /** 返回 HTTP 状态码与限长响应体。 */
    private fun post(
        apiUrl: String,
        apiKey: String,
        body: JSONObject,
        readMs: Int
    ): Pair<Int, String> {
        val connection = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readMs
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        var sent = false
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            sent = true
            val code = connection.responseCode
            val stream = if (code == 200) connection.inputStream else connection.errorStream
            return code to readLimited(stream)
        } catch (e: SocketTimeoutException) {
            if (sent) throw VlmEndpoint.ReadTimeoutException(readMs, e)
            throw e
        } finally {
            try { connection.disconnect() } catch (_: Exception) { }
        }
    }

    private fun readLimited(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        return stream.bufferedReader(Charsets.UTF_8).use { reader ->
            val sb = StringBuilder()
            val buf = CharArray(2048)
            var n = reader.read(buf)
            while (n != -1 && sb.length < MAX_RESPONSE_BYTES) {
                sb.append(buf, 0, minOf(n, MAX_RESPONSE_BYTES - sb.length))
                if (sb.length < MAX_RESPONSE_BYTES) n = reader.read(buf)
            }
            sb.toString()
        }
    }

    private fun extractReplyText(responseBody: String): String {
        val json = JSONObject(responseBody)
        val choices = json.optJSONArray("choices") ?: return ""
        if (choices.length() == 0) return ""
        val msg = choices.getJSONObject(0).optJSONObject("message") ?: return ""
        val parts = ArrayList<String>()
        when (val content = msg.opt("content")) {
            is String -> parts += content
            is JSONArray -> {
                for (i in 0 until content.length()) {
                    val item = content.opt(i)
                    if (item is JSONObject) {
                        item.optString("text", "")?.let { parts += it }
                    } else if (item is String) {
                        parts += item
                    }
                }
            }
        }
        val text = VlmEndpoint.mergeContent(parts, msg.optString("reasoning_content", null))
        return if (text.isNotBlank()) text else VlmEndpoint.stripThinking(msg.optString("reasoning_content", ""))
    }
}
