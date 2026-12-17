## v2.2.4

### 修复
- **MPV 内核下切下一集走 `cache.local` 占位地址导致播放失败**：上一集自动从 Exo 切到 MPV 后 `forcedEngine=Mpv` 会被继承；下一集若整集已在 SimpleCache 里，原逻辑仍会走 Exo 专用的占位 URI `https://cache.local/<id>`（MPV 走 libcurl 不认该域名，报 `Could not resolve hostname`）。现在进入缓存起播前先判断最终内核，MPV 时直接跳过改走真实直链；`playFromSimpleCache()` 分支内也固定使用 ExoPlayer，绝不把 `cache.local` 交给 mpv。
