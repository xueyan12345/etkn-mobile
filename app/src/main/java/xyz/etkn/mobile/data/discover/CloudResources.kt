package xyz.etkn.mobile.data.discover

import androidx.compose.runtime.Immutable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.etkn.mobile.data.net.EtknJson
import xyz.etkn.mobile.data.net.arr
import xyz.etkn.mobile.data.net.bool
import xyz.etkn.mobile.data.net.double
import xyz.etkn.mobile.data.net.int
import xyz.etkn.mobile.data.net.long
import xyz.etkn.mobile.data.net.obj
import xyz.etkn.mobile.data.net.rows
import xyz.etkn.mobile.data.net.str
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put

/**
 * Cloud resource providers searched in parallel for one title.
 *
 * 用户口径（2026-11-23）：只保留「共享池」。re0 和频道监听这两个渠道用户没有配置，
 * 之前会一路报错（re0 请求失败 500 HDHive access_token not found、频道监听未连接），
 * 搜索结果里也不该出现。整个 App 里凡是遍历 [entries] 的地方现在只剩共享池。
 */
enum class CloudProvider(val wire: String, val label: String) {
    SharedPool("shared_pool", "共享池"),
    Pt("pt", "PT"),
    Re0("re0", "re0"),
    Channel("channel", "频道");

    companion object {
        /**
         * 用户口径（2026-12-12）：只搜「共享池」+「PT」。
         *
         * PT 默认不自动搜（避免站点限流），要用户手动点「点击搜索 PT 资源」才发起，
         * 见 [xyz.etkn.mobile.ui.screens.discover.CloudViewModel.searchPt]。
         *
         * re0 和频道监听用户没配置（会报 HDHive access_token not found / 频道监听未连接），
         * 所以界面上不查、不显示。枚举值保留是为了原有 when 分支不用改。
         */
        val enabled: List<CloudProvider> get() = listOf(SharedPool, Pt)
    }
}

@Immutable
class CloudResource(val provider: CloudProvider, val source: JsonObject) {
    val title: String get() = titleOf(source)
    override fun equals(other: Any?) = other is CloudResource && other.provider == provider && other.source == source
    override fun hashCode() = 31 * provider.hashCode() + source.hashCode()
}

enum class ChipTone { Default, Success, Warning, Info }

@Immutable
data class ResourceChip(val text: String, val tone: ChipTone)

/**
 * 用户口径（2026-12-13）**PT 站点搜索状态**（非管理员也可读）。
 *
 * 流式接口每搜完一个站点就推一条 `site` 事件，里面带 `status`：
 * 站点名、命中数、耗时、失败原因、是否限流。
 * 页面上做成可点的胶囊，点一下按该站点过滤结果。
 */
@Immutable
data class PtSiteStatus(
    val siteKey: String,
    val siteName: String,
    val count: Int = 0,
    val elapsedMs: Long = 0L,
    val error: String = "",
    val rateLimited: Boolean = false,
    val pending: Boolean = false,
)

/** PT 结果排序方式（对应网页端 `ot(a, sortBy)`）。 */
enum class PtSort(val label: String) {
    Recommended("默认"),
    /**
     * 2026-12-13 用户口径：**按发布时间倒序**。
     *
     * 放在「默认」下面，是 PT 场景里最常用的一个排序
     * （新种做种人多、被淘汰风险低）。
     */
    PublishedDesc("最新发布"),
    Seeders("做种最多"),
    SizeDesc("体积从大到小"),
    SizeAsc("体积从小到大"),
    FreeFirst("Free 优先"),
}

/**
 * Port of ETKN TV's `CloudResources`: shared-pool parents are display shells whose `versions`
 * become exact rows (never inheriting the parent's SHA1, source id or files); everything else
 * is a row as returned. Pure functions, unit tested.
 */
object CloudResources {
    private val SeasonPattern = Regex("""(?i)(?:第\s*|\bS|Season\s*)(\d{1,3})(?:\s*季|\b)""")
    private val Inherit = arrayOf("title", "name", "tmdb_id", "season_number", "pan_type", "release_year", "year", "poster_path")

    fun parse(provider: CloudProvider, payload: JsonObject, season: Int?): List<CloudResource> {
        val result = ArrayList<CloudResource>()
        for (parent in payload.rows()) {
            val versions = if (provider == CloudProvider.SharedPool) parent["versions"] as? JsonArray else null
            if (versions == null || versions.isEmpty()) {
                add(result, provider, parent, season)
                continue
            }
            val groups = LinkedHashMap<String, MutableList<JsonObject>>()
            versions.forEachIndexed { index, element ->
                var exact = element as? JsonObject ?: return@forEachIndexed
                for (key in Inherit) {
                    if (exact[key].isBlankValue() && parent.containsKey(key)) exact = exact.withValues(key to parent[key]!!)
                }
                exact = exact.without("versions")
                groups.getOrPut(sharedVersionKey(exact, index)) { ArrayList() } += exact
            }
            var index = 0
            for (sources in groups.values) {
                val sorted = sources.sortedBy { if (transferLabel(CloudResource(provider, it)) == "可转存") 0 else 1 }
                var count = 0
                sorted.forEach { count += maxOf(1, it.int("_shared_pool_source_count", it.int("source_count", 1))) }
                val exact = sorted[0].withValues(
                    "_version_index" to JsonPrimitive(++index),
                    "_version_count" to JsonPrimitive(groups.size),
                    "_shared_pool_source_count" to JsonPrimitive(count),
                    "_shared_pool_alternative_sources" to JsonArray(sorted.take(20)),
                )
                add(result, provider, exact, season)
            }
        }
        return result
    }

    private fun add(rows: MutableList<CloudResource>, provider: CloudProvider, item: JsonObject, requested: Int?) {
        val season = season(item)
        if (requested != null && ((season == null && provider == CloudProvider.SharedPool) || (season != null && season != requested))) return
        rows += CloudResource(provider, item)
    }

    fun season(item: JsonObject): Int? {
        if (item.containsKey("season_number") && item["season_number"] !is JsonNull) return item.int("season_number")
        return SeasonPattern.find(titleOf(item))?.groupValues?.get(1)?.toIntOrNull()
    }

    /** Exact shared-pool source: logical-group fields lifted, `best_asset_map` parsed if it is a string. */
    fun sharedSource(original: JsonObject): JsonObject {
        var exact = original
        val group = exact.obj("logical_group")
        for (key in arrayOf("logical_group_id", "content_version_key", "best_asset_map")) {
            if ((!exact.containsKey(key) || exact[key] is JsonNull) && group != null && group.containsKey(key)) exact = exact.withValues(key to group[key]!!)
        }
        val map = exact["best_asset_map"]
        if (map is JsonPrimitive && map.isString) {
            val parsed = runCatching { EtknJson.parseToJsonElement(map.content) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
            exact = exact.withValues("best_asset_map" to parsed)
        }
        return exact
    }

    private fun sharedVersionKey(item: JsonObject, fallback: Int): String {
        val exact = sharedSource(item)
        for (key in arrayOf("logical_group_id", "content_version_key")) {
            val value = exact.str(key).trim()
            if (value.isNotEmpty()) return "$key:${value.uppercase(Locale.ROOT)}"
        }
        val sha = firstValue(exact, "sha1", "file_sha1")
        if (sha.isNotEmpty()) return "sha1:${sha.uppercase(Locale.ROOT)}"
        val episodes = StringBuilder()
        exact.obj("best_asset_map")?.forEach { (episode, asset) ->
            val hash = (asset as? JsonObject)?.let { firstValue(it, "sha1", "file_sha1") }.orEmpty()
            if (hash.isNotEmpty()) episodes.append(episode).append(':').append(hash).append('|')
        }
        if (episodes.isNotEmpty()) return "episode_sha1:${episodes.toString().uppercase(Locale.ROOT)}"
        val source = firstValue(exact, "source_id", "source_ref_id", "id", "hub_id")
        return if (source.isEmpty()) "row:$fallback" else "source_id:${source.uppercase(Locale.ROOT)}"
    }

    fun label(row: CloudResource): String {
        val value = row.source
        val text = StringBuilder(row.title)
        for (key in arrayOf("resolution", "quality", "video_codec", "release_group", "share_size", "size_text", "progress_text")) {
            val part = value.str(key)
            if (part.isNotEmpty()) text.append("  ·  ").append(part)
        }
        return text.toString()
    }

    /** "版本 2/5" when a shared-pool parent aggregated several versions. */
    fun versionLabel(row: CloudResource): String {
        val count = row.source.int("_version_count")
        val index = row.source.int("_version_index")
        return if (count > 1) "版本 $index/$count" else ""
    }

    /**
     * 用户口径（2026-11-26）**解析共享池的分集清单**（集号网格用）。
     *
     * 服务端 `GET /api/shared-pool/resources/children` 返回：
     *   { items: [ {episode_number, sha1, size, source_ref_id, item_type:"Episode", ...} ], count }
     *
     * 每一项都补上「父资源的 source_kind/source_id/sha1/size」信息会污染父级，
     * 所以这里**保持每项自己的字段**（服务端按 sha1+source_id 精确匹配），
     * 只额外继承 `_shared_pool_parent_source_id` 之类做兜底不需要的字段一律不加。
     */
    fun parseChildren(provider: CloudProvider, result: JsonObject, parent: JsonObject): List<CloudResource> {
        val rows = result.rows()
        if (rows.isEmpty()) return emptyList()
        return rows.mapNotNull { row ->
            // 至少要能定位到单集：sha1 + source_id
            val sha = row.str("sha1")
            val srcId = row.str("source_ref_id").ifBlank { row.str("source_id") }
            if (sha.isBlank() || srcId.isBlank()) return@mapNotNull null
            val filled = JsonObject(
                buildMap {
                    putAll(row)
                    // 服务端 _source_kind / _source_id 读的是这两个字段
                    put("source_kind", JsonPrimitive(row.str("source_kind").ifBlank { "logical_episode" }))
                    put("source_id", JsonPrimitive(srcId))
                    // 单集必须带 item_type=Episode，服务端才走单文件分支
                    put("item_type", JsonPrimitive(row.str("item_type").ifBlank { "Episode" }))
                    // 补上剧集身份，便于服务端入库时归位
                    row.str("tmdb_id").takeIf { it.isNotBlank() }?.let { put("tmdb_id", JsonPrimitive(it)) }
                    if (!containsKey("season_number")) {
                        parent.int("season_number").takeIf { it > 0 }?.let { put("season_number", JsonPrimitive(it)) }
                    }
                    row.str("title").takeIf { it.isNotBlank() }?.let { put("title", JsonPrimitive(it)) }
                    parent.str("title").takeIf { it.isNotBlank() }?.let { if (!containsKey("title")) put("title", JsonPrimitive(it)) }
                },
            )
            CloudResource(provider, filled)
        }
    }

    /** Shared pool: a valid share channel transfers, otherwise rapid upload. Empty for re0 / channel. */
    fun transferLabel(row: CloudResource): String {
        if (row.provider != CloudProvider.SharedPool) return ""
        val channel = row.source.obj("share_channel") ?: row.source.obj("logical_season_share_channel")
        val status = row.source.str("share_channel_status", channel?.str("status").orEmpty()).lowercase(Locale.ROOT)
        if (row.source.bool("share_transfer_available") || row.source.bool("has_valid_share_channel")) return "可转存"
        val mode = row.source.str("preferred_transfer_mode", row.source.str("transfer_mode")).lowercase(Locale.ROOT)
        return if (mode == "share" || status == "valid") "可转存" else "可秒传"
    }

    /** Up to 10 de-duplicated tags. */
    fun chips(row: CloudResource): List<ResourceChip> {
        val value = row.source
        val chips = ArrayList<ResourceChip>()
        val seen = HashSet<String>()
        fun push(text: String?, tone: ChipTone) {
            if (text.isNullOrEmpty() || !seen.add(text) || chips.size >= 10) return
            chips += ResourceChip(text, tone)
        }
        if (row.provider == CloudProvider.Pt) {
            val siteName = value.str("site_name").ifEmpty { value.str("site_key") }.ifEmpty { "PT" }
            push("PT · $siteName", ChipTone.Info)
            ptDiscountLabel(value).takeIf { it.isNotEmpty() }?.let { push(it, ChipTone.Success) }
            if (value.bool("hit_and_run")) push("H&R", ChipTone.Warning)
            val washingLevel = value.int("washing_level")
            if (washingLevel > 0) push("洗版 P$washingLevel", ChipTone.Warning)
            push(sizeText(value), ChipTone.Default)
            val seeders = value.int("seeders")
            val leechers = value.int("leechers")
            push("做种 $seeders / 下载 $leechers", if (seeders >= 5) ChipTone.Success else ChipTone.Warning)
            val meta = value.obj("meta")
            val epLabel = value.str("episode_label")
            if (epLabel.isNotEmpty()) {
                push(epLabel, if (meta?.bool("is_complete_season") == true) ChipTone.Success else ChipTone.Info)
            }
            (meta?.get("badges") as? JsonArray)?.forEach { element ->
                val badge = (element as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.trim().orEmpty()
                if (badge.isNotEmpty()) push(badge, ChipTone.Default)
            }
            val releaseGroup = meta?.str("release_group")?.trim().orEmpty()
            if (releaseGroup.isNotEmpty()) push(releaseGroup, ChipTone.Info)
            return chips
        }
        push(panTypeLabel(value.str("pan_type")), ChipTone.Default)
        push(sizeText(value), ChipTone.Default)
        push(firstValue(value, "video_resolution", "resolution", "resolution_display"), ChipTone.Success)
        val effect = firstValue(value, "effect", "effect_key", "effect_display", "hdr_type", "dynamic_range", "source")
        if (effect.isNotEmpty() && !effect.equals("SDR", true) && !effect.equals("channel", true) && effect != "共享秒传" && effect != "可秒传") {
            push(effect, ChipTone.Warning)
        }
        push(codecLabel(value), ChipTone.Default)
        push(frameRateLabel(value), ChipTone.Default)
        push(episodeProgress(value), ChipTone.Info)
        val sourceCount = value.int("_shared_pool_source_count")
        if (sourceCount > 1) push("共享源 $sourceCount", ChipTone.Info)
        (value["tag_labels"] as? JsonArray)?.forEach { element ->
            val label = (element as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content.orEmpty()
            if (label.isNotEmpty()) push(label, if (label.contains("一致") || label.contains("完结") || label.contains("完整")) ChipTone.Success else ChipTone.Default)
        }
        if (value.bool("is_clean_version")) push("纯净版", ChipTone.Warning)
        if (value.bool("is_animation")) push("动漫", ChipTone.Success)
        if (value.bool("is_short_drama")) push("短剧", ChipTone.Info)
        if (row.provider == CloudProvider.Re0) {
            if (value.bool("already_owned")) {
                push("已解锁", ChipTone.Success)
            } else {
                val points = value.double("unlock_points") ?: 0.0
                push(if (points <= 0) "免费" else String.format(Locale.ROOT, "%.0f 积分", points), ChipTone.Warning)
            }
            val completion = value.str("_completion_label")
            if (completion.isNotEmpty()) push(completion, if (completion.contains("完整")) ChipTone.Success else ChipTone.Default)
            val quality = value.str("quality")
            if (quality.isNotEmpty() && quality != "[]") push(quality, ChipTone.Default)
        }
        if (row.provider == CloudProvider.Channel) {
            push(value.str("message_date"), ChipTone.Info)
            val channel = value.str("source_channel")
            if (channel.isNotEmpty()) push("来源：$channel", ChipTone.Info)
        }
        return chips
    }

    fun panTypeLabel(type: String): String {
        if (type.isEmpty()) return "115网盘"
        return when (type.lowercase(Locale.ROOT)) {
            "115" -> "115网盘"
            "rapid115", "rapid", "shared_pool" -> "115秒传"
            "magnet" -> "磁力"
            "ed2k" -> "ED2K"
            "bt" -> "BT"
            else -> if (type == "离线") "离线" else type.uppercase(Locale.ROOT)
        }
    }

    fun sizeText(source: JsonObject): String {
        for (key in arrayOf("share_size", "size_text")) source.str(key).takeIf { it.isNotEmpty() }?.let { return it }
        var bytes = 0.0
        for (key in arrayOf("total_size", "size", "file_size", "size_bytes")) {
            val value = source.double(key) ?: 0.0
            if (value > 0) {
                bytes = value
                break
            }
        }
        if (bytes <= 0) return ""
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var index = 0
        while (bytes >= 1024 && index < units.lastIndex) {
            bytes /= 1024
            index++
        }
        return String.format(Locale.ROOT, if (index == 0) "%.0f %s" else if (index == 1) "%.1f %s" else "%.2f %s", bytes, units[index])
    }

    fun episodeProgress(value: JsonObject): String {
        val progress = value.str("progress_text").trim()
        if (progress.matches(Regex("""\d+\s*/\s*\d+"""))) return progress.replace(" ", "") + " 集"
        val current = value.double("progress_current") ?: value.double("episode_available") ?: -1.0
        val total = value.double("progress_total") ?: value.double("episode_total") ?: 0.0
        if (current >= 0 && total > 0) return String.format(Locale.ROOT, "%.0f/%.0f 集", current, total)
        val count = value.int("file_count")
        return if (count > 0) "$count 集" else ""
    }

    fun codecLabel(value: JsonObject): String {
        val text = firstValue(value, "video_codec", "codec")
        return if (text.isEmpty() || text.equals("未知", true)) "" else text
    }

    /** "24000/1001" → "23.976 fps". */
    fun frameRateLabel(value: JsonObject): String {
        val raw = firstValue(value, "frame_rate", "fps").replace("fps", "").replace("FPS", "").trim()
        if (raw.isEmpty()) return ""
        val fraction = Regex("""^(\d+(?:\.\d+)?)\s*/\s*(\d+(?:\.\d+)?)$""").matchEntire(raw)
        val number = if (fraction != null) {
            fraction.groupValues[1].toDouble() / fraction.groupValues[2].toDouble()
        } else {
            raw.toDoubleOrNull()
        }
        if (number != null && number > 0) {
            val formatted = String.format(Locale.ROOT, "%.3f", number).trimEnd('0').trimEnd('.')
            return "$formatted fps"
        }
        return "$raw fps"
    }

    /** First non-empty value in the row itself or its nested summaries (objects or JSON strings). */
    fun firstValue(source: JsonObject, vararg keys: String): String {
        for (container in containers(source)) {
            for (key in keys) {
                val element = container[key] ?: continue
                if (element is JsonNull) continue
                val text = (if (element is JsonPrimitive) element.content else element.toString()).trim()
                if (text.isNotEmpty() && !text.equals("unknown", true) && text != "未知" && text != "[]") return text
            }
        }
        return ""
    }

    private fun containers(source: JsonObject): List<JsonObject> {
        val list = arrayListOf(source)
        for (key in arrayOf("version_summary", "summary_json", "media_signature_json", "rapid_meta_json")) {
            when (val value = source[key]) {
                is JsonObject -> list += value
                is JsonPrimitive -> if (value.isString) {
                    runCatching { EtknJson.parseToJsonElement(value.content) as? JsonObject }.getOrNull()?.let { list += it }
                }
                else -> Unit
            }
        }
        return list
    }

    /** Port of `ptTorrentDisplay` (`f(meta)`) from the ETKN web client. */
    fun ptEpisodeLabel(meta: JsonObject?, mediaType: String = ""): String {
        val m = meta ?: JsonObject(emptyMap())
        fun validNonNegInt(key: String): Int? {
            val v = m.int(key, -1)
            return if (v >= 0 && m.containsKey(key) && m[key] !is JsonNull) v else null
        }
        fun pad2(n: Int) = n.toString().padStart(2, '0')

        val season = validNonNegInt("season")
        val seasonEnd = validNonNegInt("season_end")
        val epStart = validNonNegInt("episode_start")
        val epEnd = validNonNegInt("episode_end")

        val out = StringBuilder()
        if (season != null) {
            out.append("S").append(pad2(season))
            if (seasonEnd != null && seasonEnd > season) {
                out.append("-S").append(pad2(seasonEnd))
            }
        }
        if (epStart != null) {
            out.append("E").append(pad2(epStart))
            if (epEnd != null && epEnd > epStart) {
                out.append("-E").append(pad2(epEnd))
            }
        } else if (m.bool("is_complete_season")) {
            if (out.isNotEmpty()) out.append(" · ")
            out.append("全季")
        } else if (m.bool("is_season_pack")) {
            if (out.isNotEmpty()) out.append(" · ")
            out.append("季包")
        }
        val result = out.toString()
        return if (result.isNotEmpty()) result else if (mediaType == "movie") "电影" else ""
    }

    /** Port of `De(a)` from `CloudResourceModal`. */
    /**
     * 2026-12-13 **解析 PT 种子发布时间**。
     *
     * 服务端透传各站原始值，实测主要有三种形态：
     * ```text
     * 2026-01-26T11:17:09+08:00   带时区 ISO-8601（最常见）
     * 2026-01-26 11:17:09         不带时区，按本地时区算
     * 2026-01-26                  只有日期
     * 1700000000 / 1700000000000  秒 / 毫秒时间戳
     * ```
     * 解析失败返回 null —— 排序时排在有效时间之后，展示时不显示。
     */
    fun publishedMillis(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        // 纯数字：秒或毫秒
        text.toLongOrNull()?.let { n ->
            if (n <= 0) return null
            return if (n < 100_000_000_000L) n * 1000L else n
        }
        // 统一分隔符，交给 java.time 解析
        val normalized = text.replace(' ', 'T')
        val parsers = listOf(
            runCatching { java.time.OffsetDateTime.parse(normalized) }.getOrNull(),
            runCatching { java.time.LocalDateTime.parse(normalized.removeSuffix("Z")) }
                .getOrNull()?.atZone(java.time.ZoneId.systemDefault())?.toOffsetDateTime(),
            runCatching { java.time.LocalDate.parse(text) }
                .getOrNull()?.atStartOfDay(java.time.ZoneId.systemDefault())?.toOffsetDateTime(),
        )
        val parsed = parsers.firstOrNull { it != null } ?: return null
        return parsed.toInstant().toEpochMilli()
    }

    /**
     * 2026-12-13 **把发布时间格式化成列表里能直接读的字符串**。
     *
     * 原始值带时间就显示 `yyyy-MM-dd HH:mm`，只有日期就显示 `yyyy-MM-dd`，
     * 解析不出来返回空串（调用方据此决定不显示，不留「发布 」这种半截文案）。
     */
    fun ptPublishedLabel(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        val millis = publishedMillis(text) ?: return ""
        val zone = java.time.ZoneId.systemDefault()
        val dt = java.time.Instant.ofEpochMilli(millis).atZone(zone)
        val hasTimeOfDay = text.contains(":") || text.all { it.isDigit() }
        val fmt = if (hasTimeOfDay) "yyyy-MM-dd HH:mm" else "yyyy-MM-dd"
        return java.time.format.DateTimeFormatter.ofPattern(fmt, java.util.Locale.ROOT).format(dt)
    }

    fun ptDiscountLabel(source: JsonObject): String {
        val dl = source.double("download_factor") ?: 1.0
        val ul = source.double("upload_factor") ?: 1.0
        return when {
            dl == 0.0 -> if (ul >= 2.0) "2X Free" else "Free"
            dl > 0.0 && dl < 1.0 -> "${(dl * 100.0).roundToInt()}%"
            else -> ""
        }
    }

    fun ptDiscountFilterLabel(source: JsonObject): String =
        ptDiscountLabel(source).ifEmpty { "普通" }

    fun ptIsComplete(source: JsonObject): Boolean {
        val meta = source.obj("meta") ?: return false
        return meta.bool("is_complete_season") || meta.bool("is_season_pack")
    }

    fun ptSiteStatusFromJson(obj: JsonObject, pending: Boolean = false): PtSiteStatus? {
        val key = obj.str("site_key").trim()
        if (key.isEmpty()) return null
        val name = obj.str("site_name").trim().ifEmpty { key }
        return PtSiteStatus(
            siteKey = key,
            siteName = name,
            count = obj.int("count", 0),
            elapsedMs = obj.long("elapsed_ms", 0L),
            error = obj.str("error").trim(),
            rateLimited = obj.bool("rate_limited"),
            pending = pending || obj.bool("pending"),
        )
    }

    /** Port of `nt(a)` / `ya(a)` from `CloudResourceModal`. */
    fun parsePtResults(results: JsonArray?): List<CloudResource> {
        if (results == null || results.isEmpty()) return emptyList()
        return results.mapNotNull { element ->
            val raw = element as? JsonObject ?: return@mapNotNull null
            val item = raw.obj("item") ?: raw
            val meta = raw.obj("meta") ?: JsonObject(emptyMap())
            val siteKey = item.str("site_key").trim()
            val guid = item.str("guid").trim()
            val titleRaw = item.str("title").trim()
            val subtitle = item.str("subtitle").trim()
            val downloadUrl = item.str("download_url").trim()
            val title = titleRaw.ifEmpty { subtitle }.ifEmpty { "未命名种子" }
            val siteName = item.str("site_name").trim().ifEmpty { siteKey }.ifEmpty { "PT" }
            val passed = (raw["passed"] as? JsonPrimitive)?.booleanOrNull ?: true
            val dlFactor = item.double("download_factor") ?: 1.0
            val ulFactor = item.double("upload_factor") ?: 1.0
            val episodeLabel = ptEpisodeLabel(meta, item.str("media_type"))
            val normalized = buildJsonObject {
                put("source_type", "pt")
                put("_cloud_source", "pt")
                put("unique_id", "pt:$siteKey:${guid.ifEmpty { downloadUrl }.ifEmpty { title }}")
                put("title", title)
                put("subtitle", subtitle)
                put("site_key", siteKey)
                put("site_name", siteName)
                put("site_priority", item.int("site_priority", 0))
                put("guid", guid)
                put("detail_url", item.str("detail_url").trim())
                put("download_url", downloadUrl)
                put("size_bytes", item.double("size_bytes") ?: 0.0)
                put("seeders", item.int("seeders", 0))
                put("leechers", item.int("leechers", 0))
                put("grabs", item.int("grabs", 0))
                put("download_factor", dlFactor)
                put("upload_factor", ulFactor)
                put("hit_and_run", item.bool("hit_and_run"))
                put("published_at", item.str("published_at"))
                put("passed", passed)
                put("reject_reason", raw.str("reject_reason").trim())
                put("score", raw.double("score") ?: 0.0)
                put("washing_level", raw.int("washing_level", 0))
                put("washing_label", raw.str("washing_label").trim())
                put("meta", meta)
                if (meta.containsKey("season") && meta["season"] !is JsonNull) {
                    put("season_number", meta.int("season"))
                }
                put("episode_label", episodeLabel)
            }
            CloudResource(CloudProvider.Pt, normalized)
        }
    }

    /** Multi-dimension filter for PT results (sites, season/episode labels, discount, badges, release group). */
    fun filterPt(
        rows: List<CloudResource>,
        siteKeys: Set<String> = emptySet(),
        episodes: Set<String> = emptySet(),
        discounts: Set<String> = emptySet(),
        badges: Set<String> = emptySet(),
        releaseGroups: Set<String> = emptySet(),
        freeOnly: Boolean = false,
        completeOnly: Boolean = false,
        showRejected: Boolean = false,
    ): List<CloudResource> = rows.filter { row ->
        val s = row.source
        val passed = (s["passed"] as? JsonPrimitive)?.booleanOrNull ?: true
        if (!showRejected && !passed) return@filter false
        if (siteKeys.isNotEmpty() && s.str("site_key") !in siteKeys) return@filter false
        if (freeOnly && (s.double("download_factor") ?: 1.0) != 0.0) return@filter false
        if (completeOnly && !ptIsComplete(s)) return@filter false
        if (episodes.isNotEmpty() && s.str("episode_label") !in episodes) return@filter false
        if (discounts.isNotEmpty() && ptDiscountFilterLabel(s) !in discounts) return@filter false
        val meta = s.obj("meta")
        if (badges.isNotEmpty()) {
            val rowBadges = meta?.arr("badges")?.mapNotNull { (it as? JsonPrimitive)?.content?.trim() }?.toSet().orEmpty()
            if (badges.none { it in rowBadges }) return@filter false
        }
        if (releaseGroups.isNotEmpty()) {
            val rg = meta?.str("release_group")?.trim().orEmpty()
            if (rg !in releaseGroups) return@filter false
        }
        true
    }

    /** Port of `ot(a, sortBy)` from `CloudResourceModal`. */
    fun sortPt(rows: List<CloudResource>, sort: PtSort = PtSort.Recommended): List<CloudResource> {
        fun washRank(level: Int) = when {
            level == 0 -> 9999
            level < 0 -> 99999
            else -> level
        }
        fun siteRank(priority: Int) = if (priority > 0) priority else 999
        return rows.sortedWith { a, b ->
            val aPassed = (a.source["passed"] as? JsonPrimitive)?.booleanOrNull ?: true
            val bPassed = (b.source["passed"] as? JsonPrimitive)?.booleanOrNull ?: true
            if (aPassed != bPassed) return@sortedWith if (aPassed) -1 else 1
            when (sort) {
                PtSort.Seeders -> {
                    val diff = b.source.int("seeders") - a.source.int("seeders")
                    if (diff != 0) return@sortedWith diff
                }
                PtSort.SizeAsc -> {
                    val diff = (a.source.double("size_bytes") ?: 0.0).compareTo(b.source.double("size_bytes") ?: 0.0)
                    if (diff != 0) return@sortedWith diff
                }
                PtSort.SizeDesc -> {
                    val diff = (b.source.double("size_bytes") ?: 0.0).compareTo(a.source.double("size_bytes") ?: 0.0)
                    if (diff != 0) return@sortedWith diff
                }
                PtSort.FreeFirst -> {
                    val af = if ((a.source.double("download_factor") ?: 1.0) == 0.0) 0 else 1
                    val bf = if ((b.source.double("download_factor") ?: 1.0) == 0.0) 0 else 1
                    if (af != bf) return@sortedWith af - bf
                }
                PtSort.PublishedDesc -> {
                    /**
                     * 2026-12-13 按发布时间降序。
                     *
                     * `published_at` 实测是带时区的 ISO-8601
                     * （如 `2026-01-26T11:17:09+08:00`），
                     * 但也兼容纯日期串、秒/毫秒时间戳。
                     * 解析不出来的排到最后（不能排最前，否则脏数据占满首屏）。
                     */
                    val at = publishedMillis(a.source.str("published_at"))
                    val bt = publishedMillis(b.source.str("published_at"))
                    if (at == null && bt != null) return@sortedWith 1
                    if (at != null && bt == null) return@sortedWith -1
                    if (at != null && bt != null && at != bt) return@sortedWith bt.compareTo(at)
                }
                PtSort.Recommended -> Unit
            }
            val wDiff = washRank(a.source.int("washing_level")) - washRank(b.source.int("washing_level"))
            if (wDiff != 0) return@sortedWith wDiff
            val sDiff = b.source.int("seeders") - a.source.int("seeders")
            if (sDiff != 0) return@sortedWith sDiff
            val pDiff = siteRank(a.source.int("site_priority")) - siteRank(b.source.int("site_priority"))
            if (pDiff != 0) return@sortedWith pDiff
            val aDl = a.source.double("download_factor") ?: 1.0
            val bDl = b.source.double("download_factor") ?: 1.0
            if (aDl != bDl) return@sortedWith aDl.compareTo(bDl)
            val aScore = a.source.double("score") ?: 0.0
            val bScore = b.source.double("score") ?: 0.0
            if (aScore != bScore) return@sortedWith bScore.compareTo(aScore)
            val aSize = a.source.double("size_bytes") ?: 0.0
            val bSize = b.source.double("size_bytes") ?: 0.0
            bSize.compareTo(aSize)
        }
    }
}

/**
 * 用户口径（2026-11-23）：共享池音乐 / MV 的一条。
 * 服务端结构：{package_id, kind, artwork, metadata{title, album, artists[], year, genre}, file_count, is_mine}
 * 注意标题在 metadata 里，不在顶层 —— 之前按顶层 title 取，结果整条都是空的。
 */
@Immutable
class SharedMusicItem(val raw: JsonObject) {
    val packageId: String = raw.str("package_id")
    val kind: String = raw.str("kind")
    private val meta: JsonObject? = (raw["metadata"] as? JsonObject)
    val title: String = meta?.str("title").orEmpty().ifEmpty { meta?.str("album").orEmpty() }
    val album: String = meta?.str("album").orEmpty()
    val artists: String = runCatching {
        (meta?.get("artists") as? kotlinx.serialization.json.JsonArray)
            ?.mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull }
            ?.joinToString(" / ")
            .orEmpty()
    }.getOrDefault("")
    val year: Int = runCatching { meta?.int("year") ?: 0 }.getOrDefault(0)
    val artwork: String = raw.str("artwork")
    val fileCount: Int = raw.int("file_count")

    companion object {
        fun from(o: JsonObject) = SharedMusicItem(o)
    }
}
