# ETKN Mobile v1.86.1

## 修复

- 修「我的 → MoviePilot」点开立即闪退（页面内外两层 verticalScroll 嵌套触发 Compose infinity 约束崩溃）。

## 新增：MoviePilot 豆瓣数据源

- 「我的 → MoviePilot」可填自建 MoviePilot 地址与 API Token；只有连通测试通过才保存。
- 配置后探索页顶部出现「TMDb | 豆瓣」切换条，可浏览豆瓣电影/剧集。
- 豆瓣筛选：排序（综合热度 / 最新上映 / 评分最高 / 标记最多）、风格、地区、年代多选。
- 点豆瓣卡片会自动换成 TMDb 条目再进详情，订阅与 115 / 共享池搜索沿用原有逻辑；换不到会提示「未匹配到 TMDb 条目」。
- 豆瓣模式回车搜索会自动切回 TMDb（MoviePilot 的豆瓣接口本身不支持关键词）。

## 修复

- 豆瓣封面直连 418：图片请求对 `doubanio.com` 自动补 `Referer: https://movie.douban.com/`。
- 完整 URL 封面不再被拼上 TMDb 前缀（原来会得到 `.../w342https://...` 的坏地址）。
- 年份为字符串（如 `"1984"`）时卡片能正确显示年份。

## 未配置 MoviePilot 时

- 探索页 UI 与行为完全不变，不显示「豆瓣」字样与切换条。
