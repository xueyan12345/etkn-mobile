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
            val length = inner.open(dataSpec)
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
                if (acceptRanges == null || !acceptRanges.equals("bytes", ignoreCase = true)) {
                    val key = dataSpec.key
                    if (!key.isNullOrBlank()) {
                        xyz.etkn.mobile.player.cache.VideoCache.disablePreloadFor(key)
                        android.util.Log.w("ETKN-Cache", "bypass preload: acceptRanges=$acceptRanges key=$key")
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
