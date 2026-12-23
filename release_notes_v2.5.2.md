## v2.5.2

- 桌面小组件点进播放后，左上角 `←` 与系统侧滑返回都回到 OSM 首页（不再直接退回手机桌面）。
- 日志改为进程内直写（`Diagnostics.record`）+ `logcat -d -t 5` 探针，荣耀 Android 17 上也能拿到 `[ETKN-Audio]` 音轨/解码器/音量/报错信息。
- 荣耀 API 37+ 的「自动」解码模式下，音频改用内置 FFmpeg 软解（`buildAudioRenderers` 提升为 PREFER），视频仍保持硬解，修荣耀无声；一加等其他机型行为不变。
