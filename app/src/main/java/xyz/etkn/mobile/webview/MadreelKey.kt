package xyz.etkn.mobile.webview

import android.util.Base64

/**
 * 2026-12-14 **MADREEL 站内资源页 key 编解码**（实测反编译所得，逐字节验证过）。
 *
 * ## ⚠️ 2027-01-02 起已废弃
 *
 * 站点改版：`/r/{key}` 的 key 换成服务端下发的随机串，
 * 这套 XOR 算法算出来的 key 现在返 `400 资源地址无效`。
 * 现行做法见 [MadreelJump]（打开站点后走 v2 浏览器签名搜 tmdb 拿 `detail_url`）。
 *
 * 本文件仅留作排障（`decode()` 仍能看旧 key 指向谁）。
 *
 * ## 真实算法（从 `index-*.js` 取出）
 *
 * ```js
 * const po = 1;
 * const hn = [55, 161, 92, 233];
 * function Ht(e) {
 *   const a = `${po}|${e.source}|${e.mediaType}|${id}|${season}`;
 *   const s = new TextEncoder().encode(a);
 *   let c = "";
 *   for (let l = 0; l < s.length; l++)
 *     c += String.fromCharCode(s[l] ^ hn[l % hn.length]);
 *   return btoa(c).replace(/\+/g,"-").replace(/\//g,"_").replace(/=+$/g,"");
 * }
 * function sa(e, t, n = 0) { return `/r/${Ht({ source:"tmdb", mediaType:e, id:t, season:n })}`; }
 * ```
 *
 * ## 验证（不是我推的，是双向回的）
 *
 * ```text
 * 页面上真实出现的链接
 *   /r/Bt0ohFPDIIRY1zWMS5Bp0QOWbtlLkQ
 * 解码
 *   1|tmdb|movie|1584720|0
 * 再用同一算法编码回来
 *   Bt0ohFPDIIRY1zWMS5Bp0QOWbtlLkQ     ← 逐字节一致
 * ```
 *
 * ## 为什么这条比「搜索 + 自动点」强
 *
 * 站点导航栏那个放大镜（`button.ed-search`）打开的是**全局命令面板**
 * （`.cmd-panel`），必须先输入再按回车才会调 `/api/portal/tmdb/search`，
 * 之后才出现 `.cmd-row` 结果行 —— 三步都是动态 DOM，任何一步结构变了就断。
 * 而 `/r/{key}` 是纯字符串运算，**服务端根本没参与**，永远不会因为改版失效。
 *
 * ## 站点路由（另一条官方入口）
 *
 * `/detail?tmdb_id=..&media_type=..` 也是站点自带路由（`ResourceDetail`），
 * 但需要先登录；`/r/{key}` 更短、更稳，所以用这条。
 */
object MadreelKey {

    /** 明文前缀版本号（源码里的 `po`）。 */
    private const val VERSION = 1

    /**
     * 异或密钥（源码里的 `hn = [55, 161, 92, 233]`）。
     *
     * `161` / `233` 超出 Kotlin `Byte` 的有符号范围（-128..127），
     * 直接写 `byteArrayOf(55, 161, ...)` 会编译失败
     * （CI: `Argument type mismatch: actual type is 'Int', but 'Byte' was expected`）。
     * 用 `and 0xFF` 显式截断成无符号字节。
     */
    private val KEY = intArrayOf(55, 161, 92, 233)

    /**
     * 拼出资源页相对路径：`/r/xxxxxxxx`。
     *
     * @param mediaType `movie` / `tv`
     * @param tmdbId    TMDB ID（正整数）
     * @param season    季号，电影传 0
     */
    fun resourcePath(mediaType: String, tmdbId: Int, season: Int = 0): String? {
        if (tmdbId <= 0) return null
        val mt = when (mediaType.lowercase()) {
            "movie", "film" -> "movie"
            "tv", "series" -> "tv"
            else -> return null
        }
        if (season < 0) return null
        val plain = "$VERSION|tmdb|$mt|$tmdbId|$season"
        val bytes = plain.toByteArray(Charsets.UTF_8)
        val xored = ByteArray(bytes.size) { i ->
            (bytes[i].toInt() xor KEY[i % KEY.size]).toByte()
        }
        val b64 = Base64.encodeToString(xored, Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
        return "/r/$b64"
    }

    /** 完整地址。 */
    fun resourceUrl(mediaType: String, tmdbId: Int, season: Int = 0): String? =
        resourcePath(mediaType, tmdbId, season)?.let { "$ORIGIN$it" }

    /** 用 ETKN 的 `movie` / `tv`（`DiscoverKind.wire`）直接拼。 */
    fun resourceUrlForKind(wireKind: String, tmdbId: Int, season: Int = 0): String? =
        resourceUrl(wireKind, tmdbId, season)

    const val ORIGIN = "https://m.dian115.com"

    /**
     * 反向解码（排障与日志用）。
     *
     * 拿站点上看到的 key 反推它指向哪部片，对不上就是「TMDB ID 传错了」。
     */
    fun decode(key: String): String? = runCatching {
        val pad = "=".repeat((4 - key.length % 4) % 4)
        val raw = Base64.decode(key.replace('-', '+').replace('_', '/') + pad, Base64.NO_WRAP)
        val plain = ByteArray(raw.size) { i ->
            (raw[i].toInt() xor KEY[i % KEY.size]).toByte()
        }
        String(plain, Charsets.UTF_8)
    }.getOrNull()
}
