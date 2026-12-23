## v2.5.7

- `MusicService` 的 `isMasking()` 去掉 `STATE_IDLE`：只有真正缓冲中（`STATE_BUFFERING`）才对外报播放态。
- 回源失败 / 超时 / 掉回 `STATE_IDLE` 时如实报 IDLE，控制中心不再出现假播放 `||`，与 App 内状态一致。
- 通知栏空白与控制中心暂停态显示上次歌曲（v2.5.5/v2.5.6）保持不变。
