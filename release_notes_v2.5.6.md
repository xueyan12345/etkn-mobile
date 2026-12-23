## v2.5.6

- 关闭系统通知权限时：通知栏/锁屏保持空白（`MusicService.updateMediaCard()` 的拦截保留），同时恢复 `restoreForResumption()` 的占位 MediaItem 写入。
- 控制中心媒体播控卡片恢复显示上次播放的歌曲（封面、歌名、歌手）与暂停状态 `▶`，不再是「未在播放」；从控制中心点播放/暂停与 App 内迷你播放条状态同步。
