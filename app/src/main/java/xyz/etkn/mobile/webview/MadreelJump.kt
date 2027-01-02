package xyz.etkn.mobile.webview

/**
 * 2027-01-02 **MADREEL 资源页直达（站点改版后的新办法）**。
 *
 * ## 站点改了什么
 *
 * 旧版资源地址 `/r/{key}` 的 key 是客户端自己算的：
 * `1|tmdb|{movie|tv}|{tmdbId}|{season}` 异或 4 字节后 base64url
 * （见已废弃的 MadreelKey）。
 *
 * 新版（2027-01-02 实测）站点不再接受这种 key：
 * `GET /api/portal/resource-detail?key=<旧key>` → `400 资源地址无效`。
 * 现在的 `detail_url`（形如 `/r/sWkbsWypvelOiCxWuvY225wunvKLsMK9ZXgEgUsfccLq0Y0`）
 * **由服务端下发**（`/api/portal/tmdb/search` 的 `items[].detail_url`），
 * 解码后是随机串，客户端算不出来。
 *
 * ## 因此
 *
 * 打开站点后，在页面上下文里执行一段 JS：
 * ```text
 * ① GET  /api/portal/auth/browser-challenge       → proof
 * ② 生成 P-256 密钥（crypto.subtle）
 * ③ POST /api/portal/auth/browser-session
 *      {public_jwk, signature_version: 2}          → session_id + server_time_ms
 * ④ 签名后 GET /api/portal/tmdb/search?q=..&page=1
 * ⑤ 按 tmdb_id 命中 → location.href = detail_url
 *    否则回退 /discover?q=<标题>（用户在结果里自己点）
 * ```
 *
 * 签名协议 v2（从站点 index-*.js 里抄的）：
 * ```text
 * 原文 = portal-browser-request/v2 \n {session_id} \n {METHOD} \n {path+query} \n {ts} \n {nonce}
 * 头     X-Portal-Browser-{Proof,TS,Nonce,Sig,Session,Version}
 * ```
 *
 * 放在 WebView 里执行而不是原生做：搜索接口要登录态（cookie 在 WebView 里），
 * 且 WebCrypto 在 https 页面里可用 —— 与站点前端自己的做法完全一致。
 */
object MadreelJump {

    /** 站点首页。注入脚本从这里开始跑（同源，cookie 带着）。 */
    const val HOME = "https://m.dian115.com/"

    /**
     * 生成注入脚本。
     *
     * @param title      剧名（站点搜索词）
     * @param tmdbId     TMDB ID（探索页的 item.id）
     * @param mediaType  `movie` / `tv`
     */
    fun script(title: String, tmdbId: Int, mediaType: String): String {
        val q = jsQuote(title)
        val mt = jsQuote(mediaType)
        return """
(function(){
  /**
   * 只跑一次，且**跨页面记住**（2027-01-02 第二次修）：
   * ① Kotlin 侧原来用 AtomicBoolean 一次性注入 —— 但 WebView 在 loadUrl 之前
   *    会为 about:blank 触发一次 onPageFinished，那个标记被提前消费，
   *    真正的首页加载完不再注入 → 表现就是「点了 MADREEL 停在网站首页」。
   * ② 现在 Kotlin 每次 onPageFinished 都注入，由脚本自己判重：
   *    sessionStorage 在同源页面之间保留，跳到 /r/xxx 后新页面不会再来一轮。
   */
  try {
    if (sessionStorage.getItem('etknMadreelJump')) return;
    sessionStorage.setItem('etknMadreelJump', '1');
  } catch (e) {}
  if (window.__etknMadreelJump) return;
  window.__etknMadreelJump = true;
  var TITLE = $q;
  var TMDB_ID = $tmdbId;
  var MEDIA_TYPE = $mt;
  function fallback(){ location.href = '/discover?q=' + encodeURIComponent(TITLE); }
  function b64u(buf){
    var s = '';
    var b = new Uint8Array(buf);
    for (var i = 0; i < b.length; i++) s += String.fromCharCode(b[i]);
    return btoa(s).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'');
  }
  async function main(){
    try {
      if (!window.crypto || !crypto.subtle) { fallback(); return; }
      var ch = await fetch('/api/portal/auth/browser-challenge', {credentials:'include', headers:{'X-Requested-With':'XMLHttpRequest'}});
      if (!ch.ok) { fallback(); return; }
      var cj = await ch.json();
      if (!cj || !cj.proof) { fallback(); return; }
      var kp = await crypto.subtle.generateKey({name:'ECDSA', namedCurve:'P-256'}, false, ['sign','verify']);
      var pub = await crypto.subtle.exportKey('jwk', kp.publicKey);
      var sr = await fetch('/api/portal/auth/browser-session', {method:'POST', credentials:'include',
        headers:{'Content-Type':'application/json','X-Requested-With':'XMLHttpRequest','X-Portal-Browser-Proof': cj.proof},
        body: JSON.stringify({public_jwk:{kty:'EC',crv:'P-256',x:pub.x,y:pub.y}, signature_version: 2})});
      if (!sr.ok) { fallback(); return; }
      var sd = await sr.json();
      if (!sd || !sd.session_id) { fallback(); return; }
      var skew = (sd.server_time_ms || 0) - Date.now();
      var path = '/api/portal/tmdb/search?q=' + encodeURIComponent(TITLE) + '&page=1';
      var ts = String(Math.round(Date.now() + skew));
      var nonce = b64u(crypto.getRandomValues(new Uint8Array(24)));
      var msg = 'portal-browser-request/v2\n' + sd.session_id + '\nGET\n' + path + '\n' + ts + '\n' + nonce;
      var sig = await crypto.subtle.sign({name:'ECDSA', hash:'SHA-256'}, kp.privateKey, new TextEncoder().encode(msg));
      var r = await fetch(path, {credentials:'include', headers:{
        'X-Requested-With':'XMLHttpRequest',
        'X-Portal-Browser-Proof': cj.proof,
        'X-Portal-Browser-TS': ts,
        'X-Portal-Browser-Nonce': nonce,
        'X-Portal-Browser-Sig': b64u(sig),
        'X-Portal-Browser-Session': sd.session_id,
        'X-Portal-Browser-Version': '2',
        'X-Portal-Current-Path': '/'}});
      if (!r.ok) { fallback(); return; }
      var res = await r.json();
      var items = (res && res.items) || [];
      var hit = null;
      for (var i = 0; i < items.length; i++) {
        if (Number(items[i].tmdb_id) === TMDB_ID) { hit = items[i]; break; }
      }
      if (!hit && items.length) hit = items[0];
      if (hit && hit.detail_url) { location.href = hit.detail_url; return; }
      fallback();
    } catch (e) {
      fallback();
    }
  }
  main();
})()
""".trimIndent()
    }

    /** JS 字符串字面量（双引号 + 转义，避免标题里的引号/换行把脚本撑破）。 */
    private fun jsQuote(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '\\' -> sb.append("\\\\")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(c)
            }
        }
        sb.append("\"")
        return sb.toString()
    }
}
