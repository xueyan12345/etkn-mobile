## v2.5.1

- 修复桌面小组件冷启动首次点击闪退：`PlayerActivity` 现在会在会话仍处于恢复中时最多等待 5 秒，等账号会话就绪后再开播（不再立刻 `finish()`）。
- 日志 0B 问题彻底修复：会话一开始就写入 `[session-open]` 标记，不再丢弃非时间戳行，并在 logcat 退出时写入 `[logcat-exit] code=… lines=…`（出错写 `[logcat-error]`），便于判断是采集没起来还是被过滤光。
