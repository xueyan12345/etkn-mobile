## v2.5.4

- 修复 Exo 不可拖动片源（`seekable=false` 且时长为 `TIME_UNSET`）时快进被弹回 0:00 的问题：`seekTo` 里的自动切 MPV 判定新增 `playbackState == STATE_READY` 条件，不再要求 `duration > 0`。
- 可拖动的正常片源行为不变。
