## v2.5.5

- 关闭系统通知权限后，重新打开 OSM（未播放音乐）不再在锁屏/通知栏弹出媒体播控卡片：
  - `MusicService.updateMediaCard()` 在通知被禁用时直接返回，不再启动前台通知。
  - `MusicConnection.restoreForResumption()` 在通知被禁用时跳过占位 MediaItem 恢复（记忆与 App 内音乐页不受影响）。
- 通知权限开启时，音乐续播、车机/蓝牙卡片行为保持原样。
