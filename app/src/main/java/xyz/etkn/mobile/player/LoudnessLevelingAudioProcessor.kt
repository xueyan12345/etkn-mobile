package xyz.etkn.mobile.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 音乐实时响度均衡 + 防削波限幅（2026-12-10）。
 *
 * ## 为什么要有它
 *
 * 实测本机曲库 603 首（全 FLAC）：
 * ```text
 * 服务端 NormalizationGain   200 首抽样 0 首有
 * ReplayGain 标签            8 首抽样 0 首有
 * 响度跨度                   -7.4 LUFS(Sweet but Psycho) ~ -15.2 LUFS(光辉岁月) = 7.8 LU
 * 真峰值                     +2.1 dBTP(断点) / +1.4 / +0.5 / +0.2×2  → 5 首削波
 * ```
 * 服务端完全没做归一化，所以只能在客户端 PCM 阶段补。
 *
 * ## 怎么做
 *
 * 1. **慢速 RMS 均衡**：按块算 RMS，向 `TARGET_RMS`（≈ -14 dBFS）靠。
 *    变响时 0.8s 压下来（听感上不会「顿一下」），变轻时 2.5s 慢慢抬
 *    （抬太快会把安静段的底噪顶起来，老录音尤其明显）。
 *    增益夹在 `0.35x ~ 1.60x`（-9.1 dB ~ +4.1 dB），
 *    对应实测的 7.8 LU 跨度再留一点余量，避免滥用增益。
 * 2. **快速峰值限幅**：先看这一帧乘完增益后的峰值，超过 `CEILING`（-1 dBFS）
 *    就立刻压下来（瞬时 attack），80ms 慢慢恢复。
 *    这一步专治 `+0.2 ~ +2.1 dBTP` 的削波尖刺——均衡器抬增益会让削波更严重，
 *    所以限幅必须挂在增益**之后**。
 *
 * ## 适用面
 *
 * 挂在 `DefaultAudioSink` 的 `AudioProcessor` 链上，PCM 输出前统一处理。
 * 因此手机外放 / 蓝牙 / CarLife 车机投屏 / 有线耳机听到的都是同一份结果，
 * 不需要各自适配。
 *
 * ## 开关
 *
 * `isEnabled` 是 lambda，每块 PCM 现取。关闭时直接 `put` 原样透传，
 * 零拷贝零计算，等同于这个处理器不存在。
 * 这样用户在设置里切开关，**下一块音频就生效**，不用重建播放器。
 *
 * 只处理 `PCM_16BIT` / `PCM_FLOAT`；其他编码返回 `NOT_SET`，
 * 由 Media3 自行插入解码器，不会破坏原有链路。
 */
@UnstableApi
class LoudnessLevelingAudioProcessor(
    private val isEnabled: () -> Boolean,
) : BaseAudioProcessor() {

    private companion object {
        /** 目标 RMS ≈ -14 dBFS，接近流媒体平台的统一响度标准。 */
        const val TARGET_RMS = 0.20f

        /** 低于 ≈ -54 dBFS 视为静音/淡出，不再继续抬增益（否则会顶起底噪）。 */
        const val SILENCE_RMS = 0.002f

        /** 最大衰减 ≈ -9.1 dB。曲库最响 -7.4 LUFS，够压回 -14 附近。 */
        const val MIN_GAIN = 0.35f

        /** 最大抬升 ≈ +4.1 dB。曲库最轻 -15.2 LUFS，再往上抬会把老录音的噪声放大。 */
        const val MAX_GAIN = 1.60f

        /** 软限幅上限 -1.0 dBFS，留 1 dB 给后续采样率转换/重采样的过冲。 */
        const val CEILING = 0.891f

        /** 变响时 0.8 秒平滑压下去。 */
        const val ATTACK_SEC = 0.8f

        /** 变轻时 2.5 秒缓慢抬起来。 */
        const val RELEASE_SEC = 2.5f

        /** 限幅器 80ms 恢复。 */
        const val LIMIT_RELEASE_SEC = 0.08f
    }

    private var smoothedRms = TARGET_RMS
    private var currentGain = 1.0f
    private var limiterGain = 1.0f

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val enc = inputAudioFormat.encoding
        if (enc != C.ENCODING_PCM_16BIT && enc != C.ENCODING_PCM_FLOAT) {
            return AudioFormat.NOT_SET
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return

        val out = replaceOutputBuffer(remaining)

        // 关闭时原样透传，不做任何采样级运算。
        if (!isEnabled()) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        val format = inputAudioFormat
        val channels = format.channelCount.coerceAtLeast(1)
        val sampleRate = format.sampleRate.coerceAtLeast(8_000)
        val isFloat = format.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val totalSamples = remaining / bytesPerSample
        val frameCount = totalSamples / channels
        if (frameCount <= 0) {
            out.put(inputBuffer)
            out.flip()
            return
        }

        // 先把这一块读成 float（-1..1），顺便算 RMS。
        val samples = FloatArray(totalSamples)
        var sumSq = 0.0
        if (isFloat) {
            for (i in 0 until totalSamples) {
                val v = inputBuffer.float
                samples[i] = v
                sumSq += (v * v).toDouble()
            }
        } else {
            val scale = 1f / 32768f
            for (i in 0 until totalSamples) {
                val v = inputBuffer.short.toFloat() * scale
                samples[i] = v
                sumSq += (v * v).toDouble()
            }
        }

        // 块 RMS 更新到平滑值。
        val blockRms = sqrt(sumSq / totalSamples).toFloat()
        val dt = frameCount.toFloat() / sampleRate.toFloat()
        if (blockRms > SILENCE_RMS) {
            val tau = if (blockRms > smoothedRms) ATTACK_SEC else RELEASE_SEC
            val alpha = (1f - exp(-dt / tau)).coerceIn(0f, 1f)
            smoothedRms += alpha * (blockRms - smoothedRms)
        }

        // 目标增益，按采样线性插值到整块，避免块与块之间跳变。
        val targetGain = (TARGET_RMS / max(smoothedRms, 1e-4f)).coerceIn(MIN_GAIN, MAX_GAIN)
        val gainStep = (targetGain - currentGain) / frameCount.toFloat()
        val limReleaseAlpha =
            (1f - exp(-(1f / sampleRate.toFloat()) / LIMIT_RELEASE_SEC)).coerceIn(0f, 1f)

        for (f in 0 until frameCount) {
            currentGain += gainStep
            val base = f * channels

            // 这一帧的最大绝对值（多声道取最大）。
            var framePeak = 0f
            for (c in 0 until channels) {
                val a = abs(samples[base + c])
                if (a > framePeak) framePeak = a
            }

            // 限幅：乘完增益后超过上限就瞬时压，没超就慢慢恢复。
            val scaledPeak = framePeak * currentGain
            val desiredLim = if (scaledPeak > CEILING) CEILING / scaledPeak else 1.0f
            limiterGain = if (desiredLim < limiterGain) {
                desiredLim
            } else {
                limiterGain + limReleaseAlpha * (desiredLim - limiterGain)
            }
            val totalGain = currentGain * limiterGain

            if (isFloat) {
                for (c in 0 until channels) {
                    out.putFloat((samples[base + c] * totalGain).coerceIn(-1.0f, 1.0f))
                }
            } else {
                for (c in 0 until channels) {
                    val v = (samples[base + c] * totalGain * 32767f)
                        .toInt()
                        .coerceIn(-32768, 32767)
                        .toShort()
                    out.putShort(v)
                }
            }
        }
        out.flip()
    }

    override fun onFlush() {
        smoothedRms = TARGET_RMS
        currentGain = 1.0f
        limiterGain = 1.0f
    }

    override fun onReset() {
        onFlush()
    }
}
