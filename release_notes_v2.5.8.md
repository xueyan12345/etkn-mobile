## v2.5.8

- 蓝牙耳机 / 车机方向盘按媒体键冷启动时，允许 `updateMediaCard(forceForeground = true)` 启动前台服务保活，避免未起播阶段被系统压制导致回源失败。
- 平时打开 App（非媒体键唤醒）仍遵循通知权限判断：通知栏/锁屏保持空白。
- `isMasking()` 仍只掩码 `STATE_BUFFERING`，控制中心状态与 App 内一致。
