## v2.2.2

### 修复
- **上游提前断流（EOFException）导致缓存被截断、切到 mpv 后仍读到同一份脏缓存**：`EOFException` 重试前现在会清除该集缓存、熔断该集的下一集预加载并重置写入进度；切核（ENGINE_SWITCH）对 `EOFException` 同样清缓存 + 熔断，不再让 mpv 走本地转发器撞到截断分片（`partial file`）。
- **「上一集」跳错集排查加日志**：`playPrevious()` 在真正跳转前打一条 `playPrevious cur=... -> prev=... index=... size=... startIndex=...`，用来确认服务端 `EpisodePage` 的返回顺序（分批定位后仍会跳错的话可由这条日志直接对齐）。
