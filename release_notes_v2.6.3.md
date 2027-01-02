# v2.6.3 — 章节缺图回退到系列横版封面

## 修复
- 章节卡片（ChapterCard）在章节无自有图时，改用 `data.seriesItem` 的横版封面（Thumb → Backdrop → Primary）作为回退，不再依赖 episode 对象上不可靠的 parent 字段。
- `seriesItem` 为空时退回 `seriesCover(item)`，行为与之前一致。

## 影响
- 《七根心简》《不为人知的故事》等剧集中「无章节截图的章节」不再显示灰色 MenuBook 占位，而是显示系列横版封面。
