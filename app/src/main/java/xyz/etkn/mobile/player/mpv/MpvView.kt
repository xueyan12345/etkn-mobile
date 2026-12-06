package xyz.etkn.mobile.player.mpv

import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.MPVLib
import android.content.Context
import android.util.AttributeSet

/**
 * libmpv's SurfaceView. It attaches the surface to mpv when it appears and parks the video
 * output while it is gone; options and observed properties come from [MpvPlayer].
 */
class MpvView(context: Context, attrs: AttributeSet) : BaseMPVView(context, attrs) {
    internal var options: () -> Unit = {}
    internal var observed: List<Pair<String, Int>> = emptyList()

    override fun initOptions() {
        /**
         * 2026-12-06（HDR 提亮 + 秒开）**改用轻量的 vo=gpu**。
         *
         * gpu-next 走 libplacebo/Vulkan，冷启动要编着色器，首帧明显慢；
         * vo=gpu（OpenGL ES 3.2 + mediacodec 硬解直通）实测 loadfile 到首帧上屏
         * 只要 0.65 秒，且内置 GLSL tone-mapping 会把 HDR10 中间调实时提亮。
         */
        setVo("gpu")
        options()
    }

    override fun postInitOptions() = Unit

    override fun observeProperties() {
        for ((name, format) in observed) MPVLib.observeProperty(name, format)
    }
}
