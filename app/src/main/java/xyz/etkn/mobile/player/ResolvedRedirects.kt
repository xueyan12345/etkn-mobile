package xyz.etkn.mobile.player

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers where a stream address redirects (ETKN `original.strm` → 115 / storage CDN), so the
 * player's later range requests — the MKV index at the end of the file, the resume seek, every
 * user seek — go straight to the target instead of making the server resolve the link again.
 * A target that stops answering (expired signature) is dropped and the original address is
 * asked once more. Only cross-host targets are kept; nothing ETKN-specific is ever sent there.
 */
class ResolvedRedirects(private val upstream: DataSource.Factory) : DataSource.Factory {
    private val targets = ConcurrentHashMap<Uri, Uri>()

    override fun createDataSource(): DataSource = Source(upstream.createDataSource())

    private inner class Source(private val inner: DataSource) : DataSource {
        override fun addTransferListener(transferListener: TransferListener) = inner.addTransferListener(transferListener)

        override fun open(dataSpec: DataSpec): Long {
            targets[dataSpec.uri]?.let { target ->
                try {
                    val len = inner.open(dataSpec.withUri(target))
                    if (dataSpec.position > 0 && len == androidx.media3.common.C.LENGTH_UNSET.toLong()) {
                        android.util.Log.w("ETKN-Play", "redirect target returned unset length on seek pos=${dataSpec.position}")
                    }
                    return len
                } catch (_: HttpDataSource.HttpDataSourceException) {
                    targets.remove(dataSpec.uri)
                    inner.close()
                }
            }
            val length = try {
                inner.open(dataSpec)
            } catch (t: Throwable) {
                val httpCode = (t as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                val dsReason = (t as? androidx.media3.datasource.DataSourceException)?.reason
                android.util.Log.w(
                    "ETKN-Play",
                    "http open failed pos=${dataSpec.position} len=${dataSpec.length} " +
                        "host=${dataSpec.uri.host} http=$httpCode reason=$dsReason err=${t.javaClass.simpleName}",
                )
                throw t
            }
            val landed = inner.uri
            val headers = inner.responseHeaders
            val acceptRanges = headers.entries.firstOrNull { it.key.equals("Accept-Ranges", true) }?.value?.firstOrNull()
            if (dataSpec.position > 0) {
                android.util.Log.i("ETKN-Play", "http range open pos=${dataSpec.position} len=$length acceptRanges=$acceptRanges host=${landed?.host}")
                /**
                 * 2026-12-11 **上游不支持 Range 就熔断预加载**。
                 *
                 * `.strm` 直链（如 emby.891730.xyz）有时返回的 `Accept-Ranges`
                 * 是空的，不是 `bytes`。这时 seek 请求拿回来的分片长度是错的，
                 * 继续往 `SimpleCache` 写就会把长度元数据写歪，
                 * ExoPlayer 随后报 `ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE`，
                 * 切到 mpv 后 `tickCache` 又把脏分片写回去，两个内核全卡死。
                 *
                 * 这里第一时间把该集加入熔断名单，后面 `preloadAhead` 直接 return，
                 * 播放器老实走长连接直连上游。
                 */
                /**
                 * 2026-12-14 **`Accept-Ranges: null` 不再当成「不支持 Range」熔断**。
                 *
                 * ## 修的 bug
                 *
                 * 原来这里 `acceptRanges == null || != "bytes"` 就直接
                 * `VideoCache.disablePreloadFor(key)` —— 把整集永久拉黑并停掉预缓存。
                 * 但很多 CDN / 反代在重定向后或某些请求上**根本不带这个头**，
                 * 并不代表不支持 Range。误杀的结果就是用户看到的
                 * 「缓冲条只剩一截、网速归 0」。
                 *
                 * ## 现在只有两种情况真熔断
                 * ```text
                 * ① 服务端明确写 Accept-Ranges: none
                 * ② 请求了 position > 0（要的是分片）却拿回整段长度 —— 说明给的是
                 *    200 全量响应而不是 206 Partial Content，Range 实际没生效
                 * ```
                 * 其余情况（含 `null`）只记日志观察，交给 `recordPreloadFailure`
                 * 的「连续 3 次」计数去决定，单次抖动不会拉黑整集。
                 */
                val key = dataSpec.key
                val explicitNone = acceptRanges?.equals("none", ignoreCase = true) == true
                /**
                 * position>0 却拿回「完整长度」= 200 全量响应，Range 没生效。
                 *
                 * ★ 只在请求本身限定了长度时比较：`dataSpec.length == -1`（读到尾）
                 *   是正常的长连接，不能当成长度不符，否则一 seek 就误熔断。
                 */
                val fullBodyDespiteRange = dataSpec.length > 0L &&
                    length > 0L &&
                    length > dataSpec.length &&
                    acceptRanges?.equals("bytes", ignoreCase = true) != true
                if (!key.isNullOrBlank()) {
                    when {
                        explicitNone || fullBodyDespiteRange -> {
                            xyz.etkn.mobile.player.cache.VideoCache.recordPreloadFailure(key)
                            android.util.Log.w(
                                "ETKN-Cache",
                                "range unusable (none=$explicitNone full=$fullBodyDespiteRange) key=$key",
                            )
                        }
                        acceptRanges == null -> {
                            android.util.Log.w(
                                "ETKN-Play",
                                "acceptRanges missing (not fatal) pos=${dataSpec.position} key=$key",
                            )
                        }
                        else -> xyz.etkn.mobile.player.cache.VideoCache.resetPreloadFailure(key)
                    }
                }
            }
            if (landed != null && landed.host != null && !landed.host.equals(dataSpec.uri.host, ignoreCase = true)) {
                targets[dataSpec.uri] = landed
            }
            return length
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int = inner.read(buffer, offset, length)

        override fun getUri(): Uri? = inner.uri

        override fun getResponseHeaders(): Map<String, List<String>> = inner.responseHeaders

        override fun close() = inner.close()
    }
}
