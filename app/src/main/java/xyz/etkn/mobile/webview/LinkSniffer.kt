package xyz.etkn.mobile.webview

/**
 * 2026-12-14 模块三：**内置浏览器的链接嗅探与去重**。
 *
 * 从三处收集：页面加载完成、URL 拦截、以及注入 JS 的定时 / MutationObserver 扫描。
 * 三条正则严格按规范：
 *
 * ```text
 * 115 : https?://(?:115\.com|115cdn\.com|anxia\.com)/s/[A-Za-z0-9]+(?:\?[^\s"'<>]*)?
 * 磁力 : magnet:\?xt=urn:btih:[A-Za-z0-9]{32,40}[^\s"'<>]*
 * ED2K: ed2k://\|file\|[^\s"'<>]+\|/
 * ```
 *
 * ## 为什么 115 必须保留 `?password=`
 *
 * 分享码单独是打不开的，访问码在 query 里。
 * 服务端 `/api/share-imports` 的实测返回也是整条链接一起收
 * （`{"links":"https://115.com/s/xxx?password=yyy"}` → 202）。
 * 这里若把 query 截掉，入库就会卡在「分享需要访问码」。
 */
object LinkSniffer {

    enum class Kind(val label: String) {
        Share115("115 分享"),
        Magnet("磁力"),
        Ed2k("ED2K"),
    }

    /** 一条嗅探结果。相同 URL 只保留一份。 */
    data class Found(val url: String, val kind: Kind) {
        /** 列表里显示的短摘要（长链接只看前缀）。 */
        val short: String
            get() = when {
                url.length <= 56 -> url
                else -> url.take(52) + "…"
            }
    }

    private val SHARE_115 = Regex(
        """https?://(?:115\.com|115cdn\.com|anxia\.com)/s/[A-Za-z0-9]+(?:\?[^\s"'<>]*)?""",
        RegexOption.IGNORE_CASE,
    )
    private val MAGNET = Regex("""magnet:\?xt=urn:btih:[A-Za-z0-9]{32,40}[^\s"'<>]*""", RegexOption.IGNORE_CASE)
    private val ED2K = Regex("""ed2k://\|file\|[^\s"'<>]+\|/""", RegexOption.IGNORE_CASE)

    /**
     * 从一段文本里提取全部链接。
     *
     * 顺序固定 115 → 磁力 → ED2K，去重按**完整 URL 字符串**（区分大小写：
     * magnet 的 info hash 大小写不敏感但其它参数可能不同，保守起见先按原文比对）。
     */
    fun extract(text: String, into: LinkedHashMap<String, Found> = LinkedHashMap()): LinkedHashMap<String, Found> {
        if (text.isBlank()) return into
        SHARE_115.findAll(text).forEach { m ->
            val url = m.value.trimEnd('.', ',', ')', ']', '。', '，', '）')
            into.getOrPut(url) { Found(url, Kind.Share115) }
        }
        MAGNET.findAll(text).forEach { m ->
            val url = m.value.trimEnd('.', ',', ')', ']', '。', '，', '）')
            into.getOrPut(url) { Found(url, Kind.Magnet) }
        }
        ED2K.findAll(text).forEach { m ->
            val url = m.value.trimEnd('.', ',', ')', ']', '。', '，', '）')
            into.getOrPut(url) { Found(url, Kind.Ed2k) }
        }
        return into
    }

    /** 单条判断类型；不是这三类就返回 null。 */
    fun classify(url: String): Kind? = when {
        SHARE_115.matches(url) -> Kind.Share115
        MAGNET.containsMatchIn(url) -> Kind.Magnet
        ED2K.containsMatchIn(url) -> Kind.Ed2k
        else -> null
    }

    /**
     * 注入页面的扫描脚本。
     *
     * 用 MutationObserver + 首轮全量扫，抓 `a[href]` 与整个 body 文本 ——
     * 有些站把链接放在 `<code>` / 纯文本里，只扫 `a[href]` 会漏。
     * 命中后通过 `EtknSniff.postMessage(json)` 回传（Android 侧 addJavascriptInterface）。
     */
    fun scannerJs(): String = """
        (function () {
          if (window.__etknSniffer) return;
          window.__etknSniffer = true;
          var seen = {};
          function push(list) {
            if (!list.length) return;
            try { EtknSniff.postMessage(JSON.stringify(list)); } catch (e) {}
          }
          function scan() {
            var out = [];
            var anchors = document.querySelectorAll('a[href]');
            for (var i = 0; i < anchors.length; i++) {
              var h = anchors[i].href || anchors[i].getAttribute('href') || '';
              if (!h) continue;
              if (seen[h]) continue;
              if (/^(magnet:|ed2k:|https?:\/\/(115\.com|115cdn\.com|anxia\.com)\/s\/)/i.test(h)) {
                seen[h] = 1; out.push(h);
              }
            }
            var text = document.body ? (document.body.innerText || '') : '';
            var patterns = [
              /https?:\/\/(?:115\.com|115cdn\.com|anxia\.com)\/s\/[A-Za-z0-9]+(?:\?[^\s"'<>]*)?/gi,
              /magnet:\?xt=urn:btih:[A-Za-z0-9]{32,40}[^\s"'<>]*/gi,
              /ed2k:\/\/\|file\|[^\s"'<>]+\|\//gi
            ];
            for (var p = 0; p < patterns.length; p++) {
              var m;
              while ((m = patterns[p].exec(text)) !== null) {
                var u = m[0].replace(/[.,)\]}。，）]+$/, '');
                if (!seen[u]) { seen[u] = 1; out.push(u); }
              }
            }
            push(out);
          }
          scan();
          var t = null;
          function debounce() { if (t) clearTimeout(t); t = setTimeout(scan, 600); }
          try {
            new MutationObserver(debounce).observe(document.documentElement,
              { childList: true, subtree: true, characterData: true });
          } catch (e) {}
          setInterval(scan, 4000);
        })();
    """.trimIndent()
}
