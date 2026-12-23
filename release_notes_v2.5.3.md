## v2.5.3

- 新增 `AppLog`（进程内日志包装）：全项目 325 处 `Log.v/d/i/w/e/wtf` 改写为 `AppLog.*`，日志同时写 Android logcat 和当前会话 `exo_log_*.log`，采用标准 `threadtime,year` 格式（带 pid/tid 与异常堆栈），不再依赖荣耀 Android 17 被禁的 `logcat` 读取。
- 「保存日志」开关关闭时零磁盘 I/O（仅一次布尔判断）；打开后 8MB 上限、线程安全写入。
- logcat 后台抓取跳过 `ETKN*` 标签行（已由 AppLog 直写），避免一加等机型重复；仍保留系统 / ExoPlayer / MediaCodec / HWUI 等行。
