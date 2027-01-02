# v2.6.4 — 家庭视频库季卡显示系列竖版海报

## 修复
- 系列式家庭视频库（homevideos）的季卡片改为显示**系列竖版海报**（`series poster`），解决「有的有图有的没图」的占位不一致问题。
- 系列海报为空时回退到季海报（season poster），行为与之前一致。

## 判定口径
- 仅当 `collectionType == "homevideos"`（直接字段命中，或通过 `api.libraries()` 的库 id 匹配）才启用。
- 普通 TMDB 剧集、非 homevideos 库完全不受影响。

## 影响
- 家庭视频库（如合集库）的季卡封面统一为系列竖版海报。
