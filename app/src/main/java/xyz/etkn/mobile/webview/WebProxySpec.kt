package xyz.etkn.mobile.webview

import java.net.InetSocketAddress
import java.net.URI

/**
 * 2026-12-14 **内置浏览器代理配置的解析结果**。
 *
 * 用户可以在设置里填这几种形态（规范明确要求全支持）：
 * ```text
 * http://127.0.0.1:7890
 * https://127.0.0.1:7890
 * socks5://127.0.0.1:1080
 * http://user:pass@127.0.0.1:7890
 * socks5://user:pass@127.0.0.1:1080
 * 127.0.0.1:7890                    裸 host:port（按 http 处理）
 * ```
 *
 * 账号密码来源优先级：设置里单独的「账号 / 密码」字段 > URL 里内嵌的 `user:pass@`。
 * 这样用户既能只贴一条带认证的代理链接，也能单独填账号（密码里有 `@` 时后者更安全）。
 */
data class WebProxySpec(
    /** `http` / `https` / `socks5`（`socks` 统一归到 `socks5`）。 */
    val scheme: String,
    val host: String,
    val port: Int,
    val user: String = "",
    val pass: String = "",
) {
    /** 是否 SOCKS5（决定要不要本地转发）。 */
    val isSocks: Boolean get() = scheme == "socks5"

    /**
     * 2026-12-14 **只有「SOCKS5 + 有账号密码」才需要本地转发。**
     *
     * Android Chromium 的 ProxyConfig 能配 socks5://host:port，
     * 但不支持 SOCKS5 的用户名密码认证（RFC 1929）——
     * 带认证的请求会直接被上游拒掉，表现为「页面一直转圈/403」。
     * 所以这种场景改走本机 HTTP 转发，由转发器完成认证。
     */
    /**
     * 2026-12-14（第 2 版）**带认证的代理一律走本地转发**。
     *
     * ## 为什么 HTTP 带密码也必须转发
     *
     * 实测（v2.0.10）：「测试代理」用 OkHttp 跑通了
     * （`代理可用 · 出口 IP: 207.32.218.91 · 目标站正常(200)`），
     * 但同一个代理给 WebView 用就报 `net::ERR_HTTP_RESPONSE_CODE_FAILURE`。
     *
     * 根因：Chromium 在 HTTPS `CONNECT` 隧道阶段走 `onReceivedHttpAuthRequest`
     * 这条路不可靠 —— 隧道建立前的 407 常常直接判失败，回调根本不上来。
     * 所以别再指望 WebView 自己带密码，统一由本地转发代理替它做认证。
     *
     * ```text
     * socks5 + 认证  → 转发（RFC 1928/1929 握手）
     * http/https + 认证 → 转发（CONNECT 里带 Proxy-Authorization）
     * 无认证          → 直接用，不转发（性能最好）
     * ```
     */
    val hasAuth: Boolean get() = user.isNotEmpty() || pass.isNotEmpty()

    val needsLocalForwarder: Boolean get() = hasAuth

    /** 交给 WebView 的干净地址：**必须去掉 `user:pass@`**，否则 Chromium 会拒绝整个代理配置。 */
    val cleanUrl: String
        get() = when (scheme) {
            "socks5" -> "socks5://$host:$port"
            "https" -> "https://$host:$port"
            else -> "http://$host:$port"
        }

    companion object {
        /**
         * 解析用户输入。任何不合法（空、无端口、端口越界）都返回 null ——
         * 调用方据此「当作没配代理」，绝不静默套一个错代理把页面搞崩。
         */
        fun parse(raw: String, user: String, pass: String, enabled: Boolean): WebProxySpec? {
            if (!enabled) return null
            val text = raw.trim()
            if (text.isEmpty()) return null
            // 裸 host:port → 补 http:// 再走 URI 解析
            val withScheme = when {
                text.startsWith("http://", true) ||
                    text.startsWith("https://", true) ||
                    text.startsWith("socks5://", true) ||
                    text.startsWith("socks://", true) -> text
                else -> "http://$text"
            }
            val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            val port = if (uri.port > 0) uri.port else return null
            if (port !in 1..65535) return null
            val scheme = when (uri.scheme?.lowercase()) {
                "https" -> "https"
                "socks5", "socks" -> "socks5"
                else -> "http"
            }
            // 2026-12-16：账号密码统一只从 URL 内嵌的 user:pass@ 读取，
            // 不再使用旧版独立账号密码字段兜底（旧字段历史残留会让「地址里没写密码也能连」）。
            val urlUser = runCatching {
                uri.userInfo?.substringBefore(':')?.takeIf { it.isNotEmpty() }
            }.getOrNull().orEmpty()
            val urlPass = runCatching {
                uri.userInfo?.substringAfter(':', "")?.takeIf { it.isNotEmpty() }
            }.getOrNull().orEmpty()
            return WebProxySpec(
                scheme = scheme,
                host = host,
                port = port,
                user = urlUser,
                pass = urlPass,
            )
        }
    }
}

/**
 * 2026-12-14 **带认证 SOCKS5 的本地转发器**。
 *
 * ## 为什么不直接让 WebView 连 SOCKS5
 *
 * Chromium 的代理栈不接受 SOCKS5 用户名密码。所以这里在本机起一个
 * 极简 HTTP 代理（只监听 `127.0.0.1`），WebView 指到它；
 * 它对上游建立 SOCKS5 连接并完成 RFC 1928（方法协商）+ RFC 1929（认证）握手，
 * 之后双向裸转发。HTTP 明文请求按 `Host` 头拼上游请求；CONNECT 直接透传。
 *
 * ## 安全边界
 *
 * · 只绑定 `127.0.0.1`，外网访问不到；
 * · 端口由系统分配（`port = 0`），避免与用户其它软件冲突；
 * · 页面退出必须 `stop()`，否则端口和线程一直挂着。
 */
class LocalForwardProxy private constructor(
    private val server: java.net.ServerSocket,
    private val upstream: WebProxySpec,
) {
    val port: Int get() = server.localPort

    @Volatile private var running = true
    private val workers = java.util.concurrent.CopyOnWriteArrayList<Thread>()

    private fun serve() {
        while (running) {
            val client = runCatching { server.accept() }.getOrNull() ?: continue
            val t = Thread {
                runCatching { handle(client) }
                runCatching { client.close() }
            }.apply { isDaemon = true; name = "etkn-localproxy" }
            workers += t
            t.start()
        }
    }

    private fun handle(client: java.net.Socket) {
        client.soTimeout = 30_000
        val input = client.getInputStream().buffered()
        val output = client.getOutputStream()

        // 读请求行 + 头（HTTP 代理协议够用，不做完整解析）
        val requestLine = readLine(input) ?: return
        val parts = requestLine.split(' ')
        if (parts.size < 3) return
        val method = parts[0].uppercase()
        val target = parts[1]
        val headers = LinkedHashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val idx = line.indexOf(':')
            if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] =
                line.substring(idx + 1).trim()
        }

        val (host, port) = if (method == "CONNECT") {
            target.substringBefore(':') to target.substringAfter(':', "443").toIntOrNull()
        } else {
            // 绝对 URI：http://host:port/path
            val uri = runCatching { URI(target) }.getOrNull()
            (uri?.host ?: headers["host"]?.substringBefore(':')) to
                (uri?.port?.takeIf { it > 0 } ?: headers["host"]?.substringAfter(':', "80")?.toIntOrNull())
        }
        val upHost = host ?: run {
            writeSimple(output, 400, "Bad Request")
            return
        }
        val upPort = port ?: 443

        /**
         * 2026-12-14 上游可能是 SOCKS5 或 HTTP(S) 代理：
         * SOCKS5 自己做握手认证；HTTP 代理则在 CONNECT 里带 Proxy-Authorization。
         */
        val up = runCatching {
            if (upstream.isSocks) connectSocks(upHost, upPort) else connectHttpProxy(upHost, upPort)
        }.getOrNull() ?: run {
            writeSimple(output, 502, "Proxy Connect Failed")
            return
        }

        if (method == "CONNECT") {
            output.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
            output.flush()
        } else {
            // 明文 HTTP：把绝对 URI 改写成相对路径再转发
            val path = runCatching { URI(target).rawPath.ifEmpty { "/" } }.getOrDefault("/")
            val query = runCatching { URI(target).rawQuery }.getOrNull()
            val fullPath = if (query != null) "$path?$query" else path
            val sb = StringBuilder()
            sb.append("$method $fullPath HTTP/1.1\r\n")
            /**
             * Connection: close —— 不在这层处理 keep-alive 复用，
             * 一次请求一条上游连接，简单可靠（转发器只在少数站点用）。
             */
            headers.forEach { (k, v) ->
                if (k != "proxy-connection" && k != "connection") sb.append("$k: $v\r\n")
            }
            sb.append("Connection: close\r\n\r\n")
            up.getOutputStream().write(sb.toString().toByteArray())
            up.getOutputStream().flush()
        }

        // 双向裸转发
        val upOut = up.getOutputStream()
        val upIn = up.getInputStream()
        val t1 = Thread {
            runCatching { input.copyTo(upOut, 8 * 1024) }
            runCatching { upOut.flush() }
            runCatching { up.shutdownOutput() }
        }.apply { isDaemon = true; start() }
        runCatching { upIn.copyTo(output, 8 * 1024) }
        runCatching { output.flush() }
        runCatching { t1.interrupt() }
        runCatching { up.close() }
    }

    /**
     * 2026-12-14 **连上游 HTTP(S) 代理并完成 Basic 认证**。
     *
     * 对每个目标都先发 `CONNECT host:port`（HTTPS 必需；HTTP 也照做，
     * 上层拿到的是裸 TCP，后面直接透传请求字节）。
     *
     * ```text
     * CONNECT m.dian115.com:443 HTTP/1.1
     * Host: m.dian115.com:443
     * Proxy-Authorization: Basic base64(user:pass)
     * ```
     * 期望 `HTTP/1.1 200`（部分代理回 200 Connection established）。
     * 收到 407 就说明账号密码错 —— 直接抛异常，让上层回 502。
     */
    private fun connectHttpProxy(host: String, port: Int): java.net.Socket {
        val socket = java.net.Socket()
        socket.connect(InetSocketAddress(upstream.host, upstream.port), 15_000)
        socket.soTimeout = 30_000
        val out = socket.getOutputStream()
        val ins = socket.getInputStream()
        val auth = if (upstream.hasAuth) {
            val raw = "${upstream.user}:${upstream.pass}"
            val b64 = android.util.Base64.encodeToString(
                raw.toByteArray(Charsets.UTF_8),
                android.util.Base64.NO_WRAP,
            )
            "Proxy-Authorization: Basic $b64\r\n"
        } else ""
        val req = buildString {
            append("CONNECT $host:$port HTTP/1.1\r\n")
            append("Host: $host:$port\r\n")
            append(auth)
            append("Proxy-Connection: Keep-Alive\r\n")
            append("\r\n")
        }
        out.write(req.toByteArray())
        out.flush()
        /** 只读状态行 + 头，读到空行为止（不消费后续隧道数据）。 */
        val statusLine = readLine(ins) ?: throw IllegalStateException("proxy eof")
        while (true) {
            val line = readLine(ins) ?: break
            if (line.isEmpty()) break
        }
        val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: -1
        if (code == 407) throw IllegalStateException("proxy auth failed (407)")
        if (code !in 200..299) throw IllegalStateException("proxy connect failed ($statusLine)")
        return socket
    }

    /**
     * 到上游建 SOCKS5 连接并认证。
     *
     * 握手顺序（RFC 1928 + 1929）：
     * ```text
     * C→S  05 02 00 02      支持「无认证」和「用户名密码」
     * S→C  05 02            （S→C 05 FF 表示都不支持）
     * C→S  01 <ulen> <user> <plen> <pass>
     * S→C  01 00            认证成功（00）；非 00 即失败
     * C→S  05 01 00 03 <len> <addr> <port>    CONNECT 到目标（域名形式）
     * S→C  05 00 00 01 00 00 00 00 00 00      成功
     * ```
     */
    private fun connectSocks(host: String, port: Int): java.net.Socket {
        val socket = java.net.Socket()
        socket.connect(InetSocketAddress(upstream.host, upstream.port), 15_000)
        socket.soTimeout = 30_000
        val out = socket.getOutputStream()
        val ins = socket.getInputStream()

        val hasAuth = upstream.user.isNotEmpty() || upstream.pass.isNotEmpty()
        if (hasAuth) {
            out.write(byteArrayOf(0x05, 0x02, 0x00, 0x02))
        } else {
            out.write(byteArrayOf(0x05, 0x01, 0x00))
        }
        out.flush()
        val verMethod = ByteArray(2)
        if (!readFully(ins, verMethod)) throw IllegalStateException("socks handshake eof")
        if (verMethod[0].toInt() != 0x05) throw IllegalStateException("socks ver")
        val method = verMethod[1].toInt()
        if (method == 0xFF) throw IllegalStateException("socks no acceptable method")
        if (method == 0x02) {
            val u = upstream.user.toByteArray()
            val p = upstream.pass.toByteArray()
            val req = ByteArray(3 + u.size + p.size)
            req[0] = 0x01
            req[1] = u.size.toByte()
            u.copyInto(req, 2)
            req[2 + u.size] = p.size.toByte()
            p.copyInto(req, 3 + u.size)
            out.write(req)
            out.flush()
            val authReply = ByteArray(2)
            if (!readFully(ins, authReply)) throw IllegalStateException("socks auth eof")
            if (authReply[1].toInt() != 0x00) throw IllegalStateException("socks auth failed")
        }

        val hostBytes = host.toByteArray()
        val req = ByteArray(7 + hostBytes.size)
        req[0] = 0x05 // ver
        req[1] = 0x01 // CONNECT
        req[2] = 0x00 // reserved
        req[3] = 0x03 // domain name
        req[4] = hostBytes.size.toByte()
        hostBytes.copyInto(req, 5)
        req[5 + hostBytes.size] = ((port shr 8) and 0xFF).toByte()
        req[6 + hostBytes.size] = (port and 0xFF).toByte()
        out.write(req)
        out.flush()

        val replyHead = ByteArray(4)
        if (!readFully(ins, replyHead)) throw IllegalStateException("socks reply eof")
        if (replyHead[1].toInt() != 0x00) throw IllegalStateException("socks connect refused")
        // 吃掉绑定地址字段（按 ATYP 长度）
        when (replyHead[3].toInt()) {
            0x01 -> readFully(ins, ByteArray(4))
            0x04 -> readFully(ins, ByteArray(16))
            0x03 -> {
                val len = ByteArray(1)
                if (readFully(ins, len)) readFully(ins, ByteArray(len[0].toInt()))
            }
        }
        readFully(ins, ByteArray(2)) // port
        return socket
    }

    private fun readFully(input: java.io.InputStream, buf: ByteArray): Boolean {
        var off = 0
        while (off < buf.size) {
            val n = input.read(buf, off, buf.size - off)
            if (n <= 0) return false
            off += n
        }
        return true
    }

    private fun readLine(input: java.io.InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun writeSimple(output: java.io.OutputStream, code: Int, text: String) {
        runCatching {
            output.write(
                ("HTTP/1.1 $code $text\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray(),
            )
            output.flush()
        }
    }

    fun stop() {
        running = false
        runCatching { server.close() }
        workers.forEach { runCatching { it.interrupt() } }
    }

    companion object {
        /** 起一个只监听 `127.0.0.1` 的转发器；端口交给系统分配。 */
        fun start(upstream: WebProxySpec): LocalForwardProxy {
            // 2026-12-14：现在 HTTP 带认证也要转发，不再限定 socks5。
            require(upstream.hasAuth) { "local forwarder is for authenticated proxies" }
            val server = java.net.ServerSocket()
            server.reuseAddress = true
            server.bind(InetSocketAddress("127.0.0.1", 0))
            val proxy = LocalForwardProxy(server, upstream)
            Thread { proxy.serve() }.apply {
                isDaemon = true
                name = "etkn-localproxy-accept"
                start()
            }
            return proxy
        }
    }
}
