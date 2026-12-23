package xyz.etkn.mobile.player.cache

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import xyz.etkn.mobile.data.diagnostics.AppLog

/**
 * 用户口径（2026-11-27）**给 mpv 用的极薄本机代理，底层是官方 SimpleCache**。
 *
 * ── 为什么 mpv 需要它 ──
 * Exo 可以直接用 CacheDataSource（数据源层就带缓存）；
 * mpv 只接受「文件路径」或「HTTP 地址」，没有 DataSource 概念。
 * 所以起一个只绑 127.0.0.1 的 HTTP 服务，把 SimpleCache 读出来喂给它。
 *
 * ── 和上一版的关键区别 ──
 * 上一版代理是自己写的块存储（BlockStore）：要求攒满 1MB 才落盘，
 * 而播放器请求跳跃、经常读到一半就断开 → 一块都存不下来（日志实证）。
 *
 * 这一版代理只是「搬运工」：
 *  · 缓存读写全部交给官方 SimpleCache（span 级，读到多少写多少）
 *  · 代理自己不存任何数据、不做任何攒块
 *  · 这样就消除了失败根因
 *
 * 安全：只绑回环地址，只服务 /item/<id>，不对外开放。
 */
@UnstableApi
object LocalProxy {

    private const val TAG = "ETKN-Cache"

    @Volatile private var server: ServerSocket? = null
    @Volatile private var port: Int = 0

    /** itemId → 上游真实地址。 */
    private val sources = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * 2026-12-06（mpv 误判文件只有几十 KB）**itemId → 文件总字节数**。
     *
     * mpv 探测文件头时发的是**闭区间** `Range: bytes=0-65535`，
     * 这种情况下 `length` 只有 65536（切片长度），绝不能拿来当文件总长。
     * 播放开始前由 VideoSession 把真实总大小登记进来，这里优先用它。
     */
    private val totals = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * 2026-12-06（mpv seek 堵死）**改成可弹性扩容的线程池**。
     *
     * mpv 连续 seek 会不停断开重连，固定 4 个线程时旧连接还在推数据、
     * 新连接排队等不到线程，表现就是「seek 后卡很久」。
     */
    private val pool = Executors.newCachedThreadPool()

    /** 启动（幂等）。必须先把缓存和上游数据源准备好。 */
    fun start(upstream: DataSource.Factory): Int {
        if (port > 0) return port
        synchronized(this) {
            if (port > 0) return port
            val socket = runCatching {
                ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            }.onFailure {
                AppLog.e(TAG, "proxy start failed: ${it.javaClass.simpleName} ${it.message}")
            }.getOrNull() ?: return 0
            server = socket
            port = socket.localPort
            upstreamFactory = upstream
            thread(name = "etkn-proxy", isDaemon = true) {
                while (!socket.isClosed) {
                    val conn = runCatching { socket.accept() }.getOrNull() ?: break
                    pool.execute {
                        try {
                            handle(conn)
                        } catch (e: java.net.SocketException) {
                            // 播放器 seek 时会主动断开，正常现象
                            AppLog.d(TAG, "proxy client gone: ${e.message}")
                        } catch (e: java.io.IOException) {
                            AppLog.d(TAG, "proxy io: ${e.message}")
                        } catch (t: Throwable) {
                            AppLog.w(TAG, "proxy handle", t)
                        }
                    }
                }
            }
            AppLog.i(TAG, "proxy listening 127.0.0.1:$port")
            return port
        }
    }

    @Volatile private var upstreamFactory: DataSource.Factory? = null

    /** 登记某一集的上游地址（播放前调用）；totalBytes 为文件真实总大小，未知传 -1。 */
    fun register(itemId: String, upstreamUrl: String, totalBytes: Long = -1L) {
        sources[itemId] = upstreamUrl
        if (totalBytes > 0L) totals[itemId] = totalBytes else totals.remove(itemId)
    }

    /** 这一集的本地代理地址；未启动或未登记返回 null。 */
    fun urlFor(itemId: String): String? {
        val p = port
        if (p <= 0) return null
        if (!sources.containsKey(itemId)) return null
        return "http://127.0.0.1:$p/item/$itemId"
    }

    fun stop() {
        runCatching { server?.close() }
        server = null
        port = 0
    }

    // ---------------------------------------------------------------- 协议

    /** 从上游返回头里解析 `Content-Range: bytes a-b/TOTAL` 的 TOTAL。 */
    private fun parseContentRangeTotal(headers: Map<String, List<String>>): Long {
        val cr = headers.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value?.firstOrNull() ?: return -1L
        return cr.substringAfter('/', "").trim().toLongOrNull() ?: -1L
    }

    private fun handle(socket: Socket) {
        socket.use { s ->
            val input = BufferedInputStream(s.getInputStream())
            val output = BufferedOutputStream(s.getOutputStream())

            val requestLine = readLine(input) ?: return
            // mpv 探测文件时会先发 HEAD，只要头不要 body
            val isHead = requestLine.startsWith("HEAD ", ignoreCase = true)
            var rangeHeader: String? = null
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                if (line.lowercase().startsWith("range:")) {
                    rangeHeader = line.substringAfter(":").trim()
                }
            }

            val path = requestLine.split(" ").getOrNull(1) ?: return
            val itemId = path.removePrefix("/item/").substringBefore('?')
            val upstreamUrl = sources[itemId]
            if (upstreamUrl == null) {
                writeError(output, 404)
                return
            }
            val factory = upstreamFactory
            if (factory == null) {
                writeError(output, 500)
                return
            }

            /**
             * 用官方 CacheDataSource 处理这一个请求：
             * 它会自动「命中读缓存 / 未命中走上游并写入缓存」。
             * 代理这边只负责把字节转发给 mpv。
             */
            val ds = factory.createDataSource()
            /**
             * 2026-12-03（#364）**支持 `bytes=start-end` 的闭区间**。
             *
             * 原来只取 start，忽略 end：
             * - mpv/Exo 探测文件头时发 `bytes=0-1023`，代理却从头推到文件尾
             *   → 白白读几十 GB，播放器还可能因为「长度对不上」重新请求；
             * - `start > 0` 时又把 `total` 设成 -1，导致 206 响应**没有 Content-Range**，
             *   播放器无法计算总长度，进度条和 seek 都会异常。
             */
            val (start, rangeEnd) = parseRange(rangeHeader)
            val dataSpec = DataSpec.Builder()
                .setUri(android.net.Uri.parse(upstreamUrl))
                .setKey(itemId)
                .setPosition(start)
                .apply {
                    if (rangeEnd != null && rangeEnd >= start) {
                        setLength(rangeEnd - start + 1L)
                    }
                }
                .build()

            val length = runCatching { ds.open(dataSpec) }.getOrNull() ?: run {
                runCatching { ds.close() }
                writeError(output, 502)
                return
            }

            /**
             * 2026-12-03（#364）**`total` 改成 `start + length`**。
             *
             * 原来写 `if (length > 0 && start == 0L) length else -1L` ——
             * 只要 `start > 0` 就是 -1，于是 206 响应不发 `Content-Range`。
             * 播放器据此认为「总长度未知」，进度条与 seek 都不准。
             */
            /**
             * 2026-12-06（mpv 误判总长）**三者取一，绝不用切片长度冒充文件总长**。
             *
             * 起因：mpv 发 `Range: bytes=0-65535` 时 `length` 只有 65536，
             * 旧公式 `start + length` 返回 `Content-Range: bytes 0-65535/65536`
             * → mpv 认为 5GB 的 MKV 只有 64KB（日志 `mkv metadata beyond end of file`），
             * 卡顿 10 秒后重新发请求。
             *
             * 优先级：上游响应头 > 播放前登记的总大小 > 仅在无闭区间时才用 start+length。
             */
            val headerTotal = parseContentRangeTotal(ds.responseHeaders)
            val knownTotal = totals[itemId] ?: -1L
            val total = when {
                headerTotal > 0L -> headerTotal
                knownTotal > 0L -> knownTotal
                rangeEnd == null && length > 0L -> start + length
                else -> -1L
            }
            /**
             * 2026-12-06（mpv 无法 seek、起播卡 14 秒）**缓存命中时必须自己算出长度**。
             *
             * 日志实证（1.86.37）：
             * ```
             * 23:01:44.997  mpv 请求 item-23147，start=1204s
             * 23:01:45.054  [mkv:warn] Stream is not seekable or unknown size,
             *               not reading mkv metadata at end of file.
             * 23:01:58.994  ready on mpv after 14777 ms   ← 被迫从 0 字节线性读 1.58GB
             * ```
             *
             * 根因：该集已在 SimpleCache 里，CacheDataSource.open() 对没记 `exo_len`
             * 的缓存项返回 C.LENGTH_UNSET(-1)。原来 `length <= 0` 时就不发
             * Content-Length / Content-Range，mpv 判定「流不可 seek、大小未知」，
             * 既读不到文件尾的 MKV Cues 索引，也没法用字节 Range 跳到 1204s。
             *
             * 现在用登记的真实总大小反推本次切片长度，两个头都照发。
             */
            val effectiveLength = when {
                length > 0L -> length
                total > start && rangeEnd != null && rangeEnd >= start ->
                    minOf(rangeEnd - start + 1L, total - start)
                total > start -> total - start
                else -> -1L
            }
            val header = buildString {
                append("HTTP/1.1 ")
                append(if (rangeHeader != null) "206 Partial Content" else "200 OK")
                append("\r\n")
                append("Content-Type: application/octet-stream\r\n")
                append("Accept-Ranges: bytes\r\n")
                if (rangeHeader != null && effectiveLength > 0 && total > 0) {
                    append("Content-Range: bytes $start-${start + effectiveLength - 1}/$total\r\n")
                }
                if (effectiveLength > 0) {
                    append("Content-Length: ").append(effectiveLength).append("\r\n")
                }
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray())
            output.flush()

            /** HEAD 只回响应头，不推 body。 */
            if (isHead) {
                runCatching { ds.close() }
                return
            }

            val buf = ByteArray(256 * 1024)
            try {
                while (true) {
                    val read = runCatching { ds.read(buf, 0, buf.size) }.getOrDefault(-1)
                    if (read <= 0) break
                    output.write(buf, 0, read)
                    output.flush()
                }
            } finally {
                runCatching { ds.close() }
            }
        }
    }

    /**
     * 2026-12-03（#364）解析 `bytes=start-end`，返回 (start, end?)。
     * `end` 为 null 表示「到文件尾」（`bytes=1024-` 这种）。
     */
    private fun parseRange(header: String?): Pair<Long, Long?> {
        if (header == null) return 0L to null
        val spec = header.substringAfter("bytes=", "").trim()
        val start = spec.substringBefore('-').toLongOrNull() ?: 0L
        val end = spec.substringAfter('-', "").toLongOrNull()
        return start to end
    }

    private fun writeError(out: BufferedOutputStream, code: Int) {
        val text = "HTTP/1.1 $code ${if (code == 404) "Not Found" else "Error"}\r\n" +
            "Content-Length: 0\r\nConnection: close\r\n\r\n"
        runCatching { out.write(text.toByteArray()); out.flush() }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) return sb.toString()
        }
    }
}
