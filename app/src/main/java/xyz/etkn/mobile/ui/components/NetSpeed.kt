package xyz.etkn.mobile.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.Locale
import android.net.TrafficStats
import android.os.Process

/**
 * 用户口径（2026-11-28，#212）**原样恢复以前能用的网速实现**。
 *
 * ## 用户原话（第三次说同一件事）
 *
 * ```
 * 「还有那个网速还是不对，你找以前的那个播放界面右上角的那个网速是怎么写的了不，
 *   跟你说800遍了，让你找以前的，你写过的，还自己瞎发挥，现在右上角还是一直是 0」
 * 「中间缓冲图标下边的数也不对，跟手机实际跑的对不上都」
 * ```
 *
 * ## 以前能用的版本（git 369b914，用户确认好用）
 *
 * ```kotlin
 * val rx = android.net.TrafficStats.getTotalRxBytes()   // ← 全机接收量
 * val speed = when {
 *     lastRx <= 0L || rx <= lastRx -> ""
 *     else -> { 差值 → KB/s 或 MB/s }
 * }
 * lastRx = rx
 * delay(1_000)
 * ```
 *
 * ## 我改坏的过程（记下来，别再犯）
 *
 * ```
 * ① 想「只算本 App」→ 换成 getUidRxBytes(自己uid)
 *    这个 API 在本机返回一个**不怎么变化的旧值**
 * ② 加三级兜底时写成 `uidBytes > 0L -> uidBytes`
 *    只要这个旧值 > 0，就永远命中第一个分支
 *    → 差值恒 0 → 界面永远 "0 B/s"
 * ```
 * 换句话说：兜底逻辑看起来「更稳」，实际把唯一生效的路径挡死了。
 *
 * ## 现在的写法
 *
 * **完全照搬 369b914**，不做任何「优化」：
 * ```
 * getTotalRxBytes()  —— 全机接收量，所有设备都可用
 * 每秒采样一次
 * 差值为 0 时显示 "0 B/s"（不空着，避免闪烁）
 * ```
 * 播放时本 App 的流量占绝对多数，全机口径足以反映真实下载速度。
 */
/**
 * 2026-12-02（#345）**改成 UID 口径 + 滑动平均**（用户实测「跟实际对不上」）。
 *
 * ## 实测数据（ADB 直采 wlan0，播放 4K 视频，`/tmp/netplay` 系列）
 * ```
 * 15:29:29  34,076 KB/s   ← 全机突发尖峰（别的进程在跑）
 * 15:29:31  42,610 KB/s
 * 15:29:33   8,526 KB/s
 * 15:29:35   6,159 KB/s
 * 15:29:38   4,269 KB/s   ← 播放器真实稳态
 * ```
 * 真实速度稳定在 4~5 MB/s，但 `getTotalRxBytes()` 是**整机**口径、
 * 每秒只采一个点，正好撞上突发就显示 34~42 MB/s，和真实值差一个数量级。
 *
 * ## 改法
 *
 * ```
 * TrafficStats.getUidRxBytes(Process.myUid())   // 只统计本 App
 * 每 500ms 采一次，保留最近 6 个样本（3 秒窗口）取平均
 * ```
 * 滑动平均把突发摊平，读数稳定接近真实码率。
 *
 * **注意历史坑**：2026-11-28 曾改成 UID 口径但「一直显示 0」，原因是
 * 单点采样 + 三级兜底把唯一生效路径挡死了（详见文件末尾注释）。
 * 这里不做兜底分支，UID 值为空（-1）时才退回整机口径。
 */
/**
 * 2026-12-06（网速显示 400 MB/s）**只统计真实外网字节**。
 *
 * 原来用 `TrafficStats.getUidRxBytes`，它把本机回环也算进去 ——
 * mpv 走 `127.0.0.1` 本地代理时，代理侧读一遍上游、播放器再读一遍代理，
 * 同一条视频流量被计两次，网速直接飙到几百 MB/s（明显不可能）。
 *
 * 现在由 HttpClients 的拦截器在**真实读取响应体**时累加，
 * 且跳过回环地址，数字才是真实下行速率。
 */
object NetTraffic {
    private val totalRx = java.util.concurrent.atomic.AtomicLong(0L)
    fun addRx(bytes: Long) {
        if (bytes > 0L) totalRx.addAndGet(bytes)
    }
    fun totalRxBytes(): Long = totalRx.get()
}

@Composable
fun rememberNetSpeed(): String {
    var speed by remember { mutableStateOf("0 B/s") }
    LaunchedEffect(Unit) {
        val samples = ArrayDeque<Long>()   // 最近 6 次采样（3 秒窗口）的每秒字节数
        var lastRx = 0L
        var lastUidRx = 0L
        var lastAt = 0L
        val myUid = Process.myUid()
        while (true) {
            val rx = NetTraffic.totalRxBytes()
            val rawUid = TrafficStats.getUidRxBytes(myUid)
            val uidRx = if (rawUid >= 0L) rawUid else TrafficStats.getTotalRxBytes().coerceAtLeast(0L)
            val now = System.currentTimeMillis()
            if (lastAt > 0L) {
                val elapsed = (now - lastAt).coerceAtLeast(1L)
                val netDelta = (rx - lastRx).coerceAtLeast(0L)
                val uidDelta = (uidRx - lastUidRx).coerceAtLeast(0L)
                // 优先取 OkHttp 外网增量（ExoPlayer / LocalProxy 路径，无回环重复计数）；
                // 为 0 时兜底取 UID 增量（覆盖 mpv 直连拉流路径），无流量时补 0L 保证可归零。
                val delta = if (netDelta > 0L) netDelta else uidDelta
                samples.addLast(delta * 1000L / elapsed)
                while (samples.size > 6) samples.removeFirst()
            }
            lastRx = rx
            lastUidRx = uidRx
            lastAt = now

            val avg = if (samples.isEmpty()) 0L else samples.sum() / samples.size
            speed = when {
                avg >= 1024L * 1024L ->
                    String.format(Locale.ROOT, "%.1f MB/s", avg / 1048576f)
                avg >= 1024L ->
                    String.format(Locale.ROOT, "%.0f KB/s", avg / 1024f)
                else -> "$avg B/s"
            }
            kotlinx.coroutines.delay(500L)
        }
    }
    return speed
}
