package xyz.etkn.mobile.data.net

import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import okio.buffer

/**
 * One connection pool / dispatcher shared by every transport so the JSON API, images and media
 * reuse sockets to the same ETKN host.
 */
class HttpClients(currentServer: () -> String?, currentToken: () -> String?, userAgent: String) {
    private val pool = ConnectionPool(10, 5, TimeUnit.MINUTES)
    private val dispatcher = Dispatcher().apply {
        maxRequests = 48
        maxRequestsPerHost = 12
    }

    private val base: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(pool)
        .dispatcher(dispatcher)
        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
        .connectTimeout(7, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** JSON API: no redirects (see ApiClient). */
    val api: OkHttpClient = base.newBuilder()
        .readTimeout(35, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /** Short-timeout probe for connection discovery. */
    val probe: OkHttpClient = base.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    /**
     * Image transport: follows redirects, but the token is attached per hop and only to the
     * current ETKN origin, never to a CDN. Cross-origin hops must be HTTPS.
     */
    val images: OkHttpClient = base.newBuilder()
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addNetworkInterceptor(SameOriginToken(currentServer, currentToken, userAgent, requireHttpsElsewhere = true))
        /**
         * 2026-12-05（豆瓣数据源接入）**豆瓣图直连要带 Referer**。
         *
         * 实测：`https://img9.doubanio.com/...` 不带 Referer 直接返回 **418**（0 字节），
         * 带 `Referer: https://movie.douban.com/` 返回 200 + 真实 jpg。
         * 探索页豆瓣卡片的海报是完整 URL（`poster_path`），会走这个 client，
         * 所以在这里按域名补头，不影响 ETKN 自己的图。
         */
        .addNetworkInterceptor(Interceptor { chain ->
            val request = chain.request()
            if (request.url.host.endsWith("doubanio.com", ignoreCase = true) &&
                request.header("Referer") == null
            ) {
                chain.proceed(request.newBuilder().header("Referer", "https://movie.douban.com/").build())
            } else {
                chain.proceed(request)
            }
        })
        .build()

    /** Media (ExoPlayer): stream URLs already carry their own credentials. */
    val media: OkHttpClient = base.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        /**
         * 2026-12-06（网速虚高）**只统计真实外网下行字节**。
         *
         * 为什么要拦截器而不是 TrafficStats：mpv 走 127.0.0.1 本地代理时，
         * 同一份数据被「代理读上游 + 播放器读代理」计两次，网速显示几百 MB/s。
         * 这里在真正把响应体读进 Buffer 的地方累加，并显式跳过回环地址，
         * NetSpeed 直接读这个计数器就是真实下行速率。
         */
        .addNetworkInterceptor(Interceptor { chain ->
            val response = chain.proceed(chain.request())
            val host = chain.request().url.host
            if (host == "127.0.0.1" || host.equals("localhost", ignoreCase = true)) {
                return@Interceptor response
            }
            val body = response.body ?: return@Interceptor response
            val source = body.source()
            /**
             * body.source() 本身就是 BufferedSource，不需要再包 buffer()。
             * 用 BufferedSource 的子类包装，读多少累加多少。
             */
            val counting = object : okio.ForwardingSource(source) {
                override fun read(sink: okio.Buffer, byteCount: Long): Long {
                    val n = super.read(sink, byteCount)
                    if (n > 0L) {
                        xyz.etkn.mobile.ui.components.NetTraffic.addRx(n)
                    }
                    return n
                }
            }.buffer()
            response.newBuilder()
                .body(object : okhttp3.ResponseBody() {
                    override fun contentType() = body.contentType()
                    override fun contentLength() = body.contentLength()
                    override fun source() = counting
                })
                .build()
        })
        .build()

    /**
     * Third-party HTTPS (GitHub releases and their download mirrors). No ETKN credentials are
     * ever attached here; redirects are followed because release assets live on a CDN.
     */
    val external: OkHttpClient = base.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    /** Streaming (SSE) client: long read timeout, no redirects. */
    val events: OkHttpClient = base.newBuilder()
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
}

private class SameOriginToken(
    private val server: () -> String?,
    private val token: () -> String?,
    private val userAgent: String,
    private val requireHttpsElsewhere: Boolean,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val origin = server()?.toHttpUrlOrNull()
        val same = origin != null && sameOrigin(request.url, origin)
        if (!same && requireHttpsElsewhere && !request.url.isHttps && origin != null) {
            throw IOException("Refusing insecure cross-origin image hop")
        }
        val builder = request.newBuilder().header("User-Agent", userAgent)
        val access = token()
        if (same && !access.isNullOrEmpty()) builder.header("X-Emby-Token", access) else builder.removeHeader("X-Emby-Token")
        return chain.proceed(builder.build())
    }
}

fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
    a.scheme.equals(b.scheme, true) && a.host.equals(b.host, true) && a.port == b.port

fun sameOrigin(a: String, b: String): Boolean {
    val x = a.toHttpUrlOrNull() ?: return false
    val y = b.toHttpUrlOrNull() ?: return false
    return sameOrigin(x, y)
}
