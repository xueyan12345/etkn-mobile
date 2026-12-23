package xyz.etkn.mobile.data.net

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import xyz.etkn.mobile.data.diagnostics.AppLog

sealed class EtknException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class AuthExpired : EtknException("登录已过期，请重新登录")
    class Redirected : EtknException("服务器地址发生跳转，请使用最终地址登录")
    class Http(val status: Int, detail: String) : EtknException(detail)
    class BadResponse(status: Int) : EtknException("服务响应异常（HTTP $status）")
    class Network(cause: Throwable) : EtknException("无法连接服务器，请检查网络", cause)
    class Unsupported : EtknException("请先更新 ETKN 服务端以支持独立接口")
}

/** Credentials for a single request; JSON calls carry both header and cookie forms like the TV client. */
data class Credentials(val origin: String, val token: String)

/**
 * JSON transport for ETKN `/api/tv` routes.
 *
 * - never follows redirects (a redirect means the stored address is wrong, not something to chase);
 * - an empty body becomes `{}`, a top-level array becomes `{"Items": [...]}`;
 * - 401 maps to [EtknException.AuthExpired] so the session layer can drop the account.
 */
class ApiClient(
    private val http: OkHttpClient,
    private val identity: ClientIdentity,
    private val cache: ResponseCache,
) {
    suspend fun call(
        credentials: Credentials,
        method: String,
        path: String,
        body: JsonElement? = null,
        raw: RequestBody? = null,
    ): JsonObject {
        val mode = if (method == "GET") currentCoroutineContext()[ResponseCache.Use]?.mode else null
        /**
         * **缓存诊断日志**（2026-11-30，排查「无播放记录的剧详情页缓存不生效」）。
         *
         * 用户原话：
         * ```
         * 「电影详情页面缓存没问题，电视剧有播放记录的也没问题，
         *   唯一就是没有播放记录的，每次进详情界面，都要重新加载数据」
         * ```
         *
         * 加这条日志是为了拿到实证：某个请求到底是
         * ```
         * READ_HIT   读到了盘上的缓存
         * READ_MISS  该读盘但盘上没有（第一次进来 / 之前没写成功）
         * STORE      请求成功并已落盘
         * ```
         * 日志走 `AppLog.i("ETKN-Cache", ...)`，Diagnostics 按 PID 全量抓，
         * 导出日志就能看到完整链路，不用再靠猜。
         *
         * **只记录路径前缀，不含 token/参数**（合规要求：不记凭证）。
         */
        val cacheTag = "ETKN-Cache"
        val shortPath = path.substringBefore('?').takeLast(60)
        if (mode == ResponseCache.Mode.Read) {
            val text = cache.read(credentials, path)
            AppLog.i(cacheTag, if (text == null) "READ_MISS $shortPath" else "READ_HIT  $shortPath")
            if (text == null) throw EtknException.Network(IOException("not cached"))
            return decode(text, 200, path)
        }
        val builder = Request.Builder()
            .url(credentials.origin + path)
            .header("Accept", "application/json")
            .header("User-Agent", identity.userAgent)
            .header("X-Emby-Authorization", identity.authorization)
        if (credentials.token.isNotEmpty()) {
            builder.header("X-Emby-Token", credentials.token)
            builder.header("Cookie", "etkn_session=${credentials.token}")
        }
        val payload = raw ?: body?.let { EtknJson.encodeToString(JsonElement.serializer(), it).toRequestBody(JSON_TYPE) }
        when (method) {
            "GET" -> builder.get()
            "DELETE" -> if (payload != null) builder.delete(payload) else builder.delete()
            else -> builder.method(method, payload ?: EMPTY_OBJECT.toRequestBody(JSON_TYPE))
        }
        val call = http.newCall(builder.build())
        return call.await { response ->
            parse(response, path) { text ->
                if (mode == ResponseCache.Mode.Store) {
                    cache.write(credentials, path, text)
                    AppLog.i("ETKN-Cache", "STORE     ${path.substringBefore('?').takeLast(60)}")
                }
            }
        }
    }

    private fun parse(response: Response, path: String, onSuccess: (String) -> Unit): JsonObject {
        val status = response.code
        if (status in 300..399) throw EtknException.Redirected()
        val text = response.body.use { body ->
            val source = body.source()
            source.request(MAX_BYTES + 1)
            if (source.buffer.size > MAX_BYTES) throw EtknException.BadResponse(status)
            source.readUtf8()
        }
        return decode(text, status, path).also { onSuccess(text) }
    }

    /**
     * POST streaming NDJSON (or single-JSON fallback) for `/api/tv/discover/pt-resources/stream`.
     * Uses a 90s read timeout on the shared connection pool so slow PT indexers do not time out.
     */
    suspend fun streamNdjson(
        credentials: Credentials,
        path: String,
        body: JsonElement,
        onEvent: (JsonObject) -> Unit,
    ) {
        val builder = Request.Builder()
            .url(credentials.origin + path)
            .header("Accept", "application/x-ndjson, application/json")
            .header("User-Agent", identity.userAgent)
            .header("X-Emby-Authorization", identity.authorization)
        if (credentials.token.isNotEmpty()) {
            builder.header("X-Emby-Token", credentials.token)
            builder.header("Cookie", "etkn_session=${credentials.token}")
        }
        val payload = EtknJson.encodeToString(JsonElement.serializer(), body).toRequestBody(JSON_TYPE)
        builder.post(payload)
        val streamHttp = http.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()
        streamHttp.newCall(builder.build()).await { response ->
            val status = response.code
            if (status in 300..399) throw EtknException.Redirected()
            if (status == 404 && path.startsWith("/api/tv/")) throw EtknException.Unsupported()
            if (status == 401) throw EtknException.AuthExpired()
            if (status >= 400) {
                val errText = response.body.use { body ->
                    val source = body.source()
                    source.request(MAX_BYTES + 1)
                    if (source.buffer.size > MAX_BYTES) throw EtknException.BadResponse(status)
                    source.readUtf8()
                }
                val errJson = runCatching { EtknJson.parseToJsonElement(errText.trim()) as? JsonObject }.getOrNull()
                val detail = errJson?.str("detail").orEmpty()
                throw EtknException.Http(status, readable(detail).ifEmpty { "请求失败（HTTP $status）" })
            }
            val contentType = response.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
            if (contentType.contains("application/json")) {
                val text = response.body.use { body ->
                    val source = body.source()
                    source.request(MAX_BYTES + 1)
                    if (source.buffer.size > MAX_BYTES) throw EtknException.BadResponse(status)
                    source.readUtf8()
                }
                val json = runCatching { EtknJson.parseToJsonElement(text.trim()) as? JsonObject }.getOrNull()
                    ?: throw EtknException.BadResponse(status)
                val normalized = if (json.str("type").isNotEmpty()) {
                    json
                } else {
                    JsonObject(json + ("type" to kotlinx.serialization.json.JsonPrimitive("done")))
                }
                onEvent(normalized)
                return@await
            }
            response.body.use { body ->
                val source = body.source()
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    val trimmed = line.trim()
                    if (trimmed.isEmpty()) continue
                    val event = runCatching { EtknJson.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
                    if (event != null) onEvent(event)
                }
            }
        }
    }

    private fun decode(text: String, status: Int, path: String): JsonObject {
        val json: JsonObject = try {
            val trimmed = text.trim()
            when {
                trimmed.isEmpty() -> JsonObject(emptyMap())
                trimmed.startsWith("[") -> JsonObject(mapOf("Items" to EtknJson.parseToJsonElement(trimmed) as JsonArray))
                else -> EtknJson.parseToJsonElement(trimmed) as JsonObject
            }
        } catch (error: Exception) {
            if (status == 401) throw EtknException.AuthExpired()
            throw EtknException.BadResponse(status)
        }
        if (status == 404 && path.startsWith("/api/tv/")) throw EtknException.Unsupported()
        if (status == 401) throw EtknException.AuthExpired()
        if (status >= 400) throw EtknException.Http(status, readable(json.str("detail")).ifEmpty { "请求失败（HTTP $status）" })
        return json
    }

    /**
     * The server passes its own upstream failures through as `detail` (Python's urllib text, e.g.
     * `<urlopen error [Errno 111] Connection refused>` when TMDb or its network proxy is down).
     */
    private fun readable(detail: String): String = when {
        !detail.contains("urlopen error", ignoreCase = true) && !detail.startsWith("[Errno") -> detail
        detail.contains("refused", ignoreCase = true) -> "服务器连不上外部数据源（TMDb 或服务端网络代理拒绝连接）"
        detail.contains("timed out", ignoreCase = true) -> "服务器访问外部数据源超时"
        else -> "服务器访问外部数据源失败"
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val EMPTY_OBJECT = "{}"
        private const val MAX_BYTES = 8L * 1024 * 1024
    }
}

data class ClientIdentity(
    val clientName: String,
    val device: String,
    val deviceId: String,
    val version: String,
) {
    val userAgent: String = "$clientName/$version (Android)"
    val authorization: String =
        "MediaBrowser Client=\"$clientName\", Device=\"${device.replace("\"", "")}\", DeviceId=\"$deviceId\", Version=\"$version\""
}

suspend fun <T> Call.await(block: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { runCatching { cancel() } }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!continuation.isActive) return
            continuation.resumeWithException(EtknException.Network(e))
        }

        override fun onResponse(call: Call, response: Response) {
            val result = runCatching { response.use(block) }
            if (!continuation.isActive) return
            result.fold(continuation::resume) { error ->
                continuation.resumeWithException(
                    if (error is EtknException) error else if (error is IOException) EtknException.Network(error) else error,
                )
            }
        }
    })
}

/** Query-value encoding identical to the TV client (Java URLEncoder, UTF-8). */
fun enc(value: Any?): String = URLEncoder.encode(value?.toString() ?: "", "UTF-8")

/** Builds `path?k=v&…`, skipping null values. */
fun query(path: String, vararg params: Pair<String, Any?>): String {
    val parts = params.mapNotNull { (key, value) -> value?.let { "$key=${enc(it)}" } }
    return if (parts.isEmpty()) path else path + (if ('?' in path) "&" else "?") + parts.joinToString("&")
}
