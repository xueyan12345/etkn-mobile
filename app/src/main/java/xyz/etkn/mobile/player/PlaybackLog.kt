package xyz.etkn.mobile.player

import androidx.media3.common.Format
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import xyz.etkn.mobile.data.diagnostics.AppLog

/**
 * The few player facts worth keeping in the exported log: which decoder handles which format,
 * and anything that goes wrong (codec errors, sink errors, underruns, bursts of dropped frames).
 * Playback errors themselves are logged with their stack by [VideoSession].
 */
internal class PlaybackLog : AnalyticsListener {
    override fun onVideoInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) =
        info("video ${Format.toLogString(format)}")

    override fun onAudioInputFormatChanged(eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?) =
        info("audio ${Format.toLogString(format)}")

    override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) =
        info("video decoder $decoderName ${initializationDurationMs}ms")

    override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) =
        info("audio decoder $decoderName ${initializationDurationMs}ms")

    override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
        if (droppedFrames >= DROPPED_BURST) info("dropped $droppedFrames frames in ${elapsedMs}ms")
    }

    override fun onAudioUnderrun(eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long) =
        info("audio underrun buffer=${bufferSizeMs}ms")

    override fun onVideoCodecError(eventTime: AnalyticsListener.EventTime, videoCodecError: Exception) {
        AppLog.e(TAG, "video codec error", videoCodecError)
    }

    override fun onAudioCodecError(eventTime: AnalyticsListener.EventTime, audioCodecError: Exception) {
        AppLog.e(TAG, "audio codec error", audioCodecError)
    }

    override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
        AppLog.e(TAG, "audio sink error", audioSinkError)
    }

    /**
     * 2026-12-05（进度条点击回弹排查）**位置跳变与时间线变化入日志**。
     *
     * 用户报「点进度条快进，松手回弹到 0:00」。要把锅分清是 seek 没生效、
     * 还是 seek 生效后服务端不支持 Range 导致播放器重建时间线，就得看这两条：
     * ```
     * discontinuity  reason=SEEK  old->new    ← seek 有没有真的落到目标位置
     * timeline       seekable / dynamic / dur ← 服务端给的时间线是否可 seek
     * ```
     */
    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: androidx.media3.common.Player.PositionInfo,
        newPosition: androidx.media3.common.Player.PositionInfo,
        reason: Int,
    ) {
        info("discontinuity reason=$reason ${oldPosition.positionMs}ms->${newPosition.positionMs}ms")
    }

    override fun onTimelineChanged(eventTime: AnalyticsListener.EventTime, reason: Int) {
        if (eventTime.timeline.windowCount > 0) {
            val w = eventTime.timeline.getWindow(eventTime.windowIndex, androidx.media3.common.Timeline.Window())
            info("timeline reason=$reason seekable=${w.isSeekable} dynamic=${w.isDynamic} dur=${w.durationMs}ms")
        }
    }

    private fun info(message: String) {
        AppLog.i(TAG, message)
    }

    private companion object {
        const val TAG = "ETKN-Player"
        const val DROPPED_BURST = 24
    }
}
