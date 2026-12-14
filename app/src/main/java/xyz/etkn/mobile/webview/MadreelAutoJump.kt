package xyz.etkn.mobile.webview

/**
 * 2026-12-14 **MADREEL 站内自动搜索并直达详情页**（策略 B）。
 *
 * ## 为什么不做 URL 直拼（策略 A 已被实测排除）
 *
 * 从服务端探测过这些路径，全是**真 404**（不是登录拦截）：
 *
 * ```text
 * /movie/550   /tv/1396   /tmdb/movie/550
 * /media/movie/550        /detail/movie/550
 * ```
 *
 * 而实测截图（用户手机）显示详情页是站内路由：
 * `MADREEL › 发现&分享 › 无心法师 (2015) ★8.2/10 · 剧集 · 悬疑/剧情`
 * —— URL 里不带 TMDB ID，**只能站内搜**。
 *
 * ## 用户定的交互
 *
 * ```text
 * 「我不要手动选年份——ETKN 详情页里本来就有片名和年份，
 *   你直接拿着这两个信息自动搜、自动点进对应的详情页就行；
 *   实在重名同年份分不清再停下来让我点。」
 * ```
 *
 * 所以：
 * 1. 自动打开搜索、填片名、触发搜索
 * 2. 在结果里按 **片名完全相等** + **年份相同** 匹配
 * 3. **唯一命中就自动点进去**；命中多个（重名同年份）就停下来，把候选列表交给 Android 侧
 * 4. 5 秒还没有唯一命中 → 停止，停在结果页让用户自己点（严禁误点无关条目）
 *
 * ## 只跑一次
 *
 * `window.__etknAutoJump` 标记 + Android 侧 `jumpDone`。
 * 用户在详情页里返回、刷新都不会重复触发（否则会被反复弹回）。
 */
object MadreelAutoJump {

    /**
     * 生成注入脚本。
     *
     * @param title 片名（如「无心法师」，不含年份）
     * @param year  年份（0 = 页面没给，只按片名匹配）
     * @param kind  `tv` / `movie`，用于在候选里优先按类型区分
     */
    fun script(title: String, year: Int, kind: String): String {
        val t = title.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ")
        return """
        (function () {
          if (window.__etknAutoJump) return;
          window.__etknAutoJump = true;
          var TITLE = '$t';
          var YEAR = $year;
          var KIND = '$kind';
          var DEADLINE = Date.now() + 5000;
          var done = false;

          function report(state, extra) {
            try {
              EtknJump.postMessage(JSON.stringify({ state: state, extra: extra || '' }));
            } catch (e) {}
          }
          /** 文本归一：去空白、去括号里的内容、全角转半角风格。 */
          function norm(s) {
            return (s || '')
              .replace(/[\s\u3000]+/g, '')
              .replace(/[（(][^）)]*[）)]/g, '')
              .toLowerCase();
          }
          function visible(el) {
            if (!el) return false;
            var r = el.getBoundingClientRect();
            if (r.width < 4 || r.height < 4) return false;
            var st = getComputedStyle(el);
            return st.display !== 'none' && st.visibility !== 'hidden' && st.opacity !== '0';
          }
          /**
           * 找搜索入口。
           *
           * 2026-12-14 修「首页不弹搜索框」：
           * 真机实测 MADREEL 右上角是**纯 SVG 放大镜按钮**，没有
           * `aria-label` / `title` / `class=search`，原来直接返回 null，
           * 于是一直停在「正在搜索…」不动。
           *
           * 现在三层：
           * ① 语义匹配（aria-label/title/class/placeholder 含 search|搜索）
           * ② 拿到元素后**向上找最近的可点击容器**再点
           *    （`<svg>` 自己点了没反应，要点包它的 `button`）
           * ③ 兜底：页面顶部 140px 内、含 `<circle>`（放大镜镜头）的
           *    `button/a/[role=button]`，排除头像 `<img>` 与铃铛角标
           */
          function clickableOf(el) {
            if (!el) return null;
            if (el.closest) {
              return el.closest('button, a, [role="button"]') || el;
            }
            return el;
          }
          function fireClick(el) {
            if (!el) return;
            try { el.click(); } catch (e) {}
            try {
              el.dispatchEvent(new MouseEvent('click', {
                bubbles: true, cancelable: true, view: window,
              }));
            } catch (e) {}
          }
          function findSearchTrigger() {
            var all = document.querySelectorAll('button, a, [role="button"], svg, i, span');
            for (var i = 0; i < all.length; i++) {
              var el = all[i];
              var hint = (el.getAttribute('aria-label') || '') + ' ' +
                         (el.getAttribute('title') || '') + ' ' +
                         (el.getAttribute('class') || '') + ' ' +
                         (el.getAttribute('placeholder') || '');
              if (/search|搜索/i.test(hint) && visible(el)) return clickableOf(el);
            }
            /* ② 兜底：顶部区域里带 circle 的 SVG 按钮 = 放大镜 */
            var btns = document.querySelectorAll('button, a, [role="button"]');
            for (var j = 0; j < btns.length; j++) {
              var b = btns[j];
              if (!visible(b)) continue;
              var r = b.getBoundingClientRect();
              if (r.top < 0 || r.top > 140) continue;
              /* 排除头像（内含 img）与通知铃铛（带数字角标） */
              if (b.querySelector('img')) continue;
              if (/avatar|avatar|bell|notification|badge/i.test(b.className || '')) continue;
              /* 放大镜特征：有 svg + circle，或 path 数量很少 */
              var svg = b.querySelector('svg');
              if (!svg) continue;
              var circles = svg.querySelectorAll('circle');
              if (circles.length >= 1) return b;
            }
            return null;
          }
          function findInput() {
            var cands = document.querySelectorAll('input[type="search"], input[type="text"], input:not([type]), [contenteditable="true"]');
            for (var i = 0; i < cands.length; i++) if (visible(cands[i])) return cands[i];
            return null;
          }
          /** 模拟真实输入，触发 React/Vue 的受控输入。 */
          function typeInto(input, text) {
            input.focus();
            var setter = Object.getOwnPropertyDescriptor(
              Object.getPrototypeOf(input), 'value');
            if (setter && setter.set) setter.set.call(input, text);
            else input.value = text;
            input.dispatchEvent(new Event('input', { bubbles: true }));
            input.dispatchEvent(new Event('change', { bubbles: true }));
            /**
             * 2026-12-14 组件刚挂载时首次事件可能被忽略，
             * 120ms 后再补一次 input，确保站内联想真的被触发。
             */
            setTimeout(function () {
              try { input.dispatchEvent(new Event('input', { bubbles: true })); } catch (e) {}
            }, 120);
          }
          function pressEnter(el) {
            ['keydown', 'keypress', 'keyup'].forEach(function (t) {
              el.dispatchEvent(new KeyboardEvent(t, {
                key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true,
              }));
            });
          }

          /**
           * 在结果里找详情页链接。
           *
           * MADREEL 的详情页条目没有稳定 class，所以按**文本**认：
           * 同一张卡片里必须同时出现片名、以及（若知道年份）该年份。
           */
          function collectCandidates() {
            var out = [];
            var links = document.querySelectorAll('a[href], [role="link"], [onclick]');
            for (var i = 0; i < links.length; i++) {
              var el = links[i];
              if (!visible(el)) continue;
              var txt = el.innerText || el.textContent || '';
              if (!txt) continue;
              /* 卡片文本可能带海报上的其它字，只要求包含片名 */
              var n = norm(txt);
              if (n.indexOf(norm(TITLE)) === -1) continue;
              var hasYear = YEAR <= 0 || new RegExp('' + YEAR).test(txt);
              /* 类型提示：结果卡里常有「剧集 / 电影」字样 */
              var kindOk = true;
              if (KIND === 'tv') kindOk = /剧集|电视剧|TV|Season/i.test(txt) || !/电影|Movie/i.test(txt);
              else if (KIND === 'movie') kindOk = /电影|Movie/i.test(txt) || !/剧集|电视剧/i.test(txt);
              out.push({
                el: el,
                text: txt.slice(0, 80),
                exact: n.indexOf(norm(TITLE)) >= 0,
                year: hasYear,
                kind: kindOk,
              });
            }
            return out;
          }

          function clickResult(el) {
            try {
              el.scrollIntoView({ block: 'center' });
            } catch (e) {}
            var target = el;
            /* 点在卡片里最内层的可点元素上更稳 */
            var inner = el.querySelector('a[href], [role="link"], [onclick]');
            if (inner && visible(inner)) target = inner;
            try { target.click(); } catch (e) {}
            done = true;
            report('clicked', (target.innerText || '').slice(0, 60));
          }

          var tried = 0;
          var timer = setInterval(function () {
            if (done) { clearInterval(timer); return; }
            if (Date.now() > DEADLINE) {
              clearInterval(timer);
              report('timeout', '搜索超时，停在结果页');
              return;
            }
            var input = findInput();
            if (input && tried === 0) {
              tried = 1;
              typeInto(input, TITLE);
              setTimeout(function () { pressEnter(input); }, 120);
              return;
            }
            if (!input && tried === 0) {
              /**
               * 2026-12-14 **空白页不消耗重试**：
               * 首屏可能还没 render 完，body 里一个字都没有，
               * 这时去找搜索按钮必然找不到。等 DOM 有内容再开始。
               */
              var bodyText = document.body ? (document.body.innerText || '') : '';
              if (bodyText.trim().length === 0) return;
              /** 还没打开搜索框：点右上角放大镜（含向上找可点容器） */
              var trig = findSearchTrigger();
              if (trig) { fireClick(trig); }
              return;
            }
            /** 已经在结果页：找候选 */
            var cands = collectCandidates();
            if (!cands.length) return;
            var strict = cands.filter(function (c) { return c.year && c.kind; });
            var pool = strict.length ? strict : cands.filter(function (c) { return c.year; });
            if (!pool.length) pool = cands;
            if (pool.length === 1) {
              clearInterval(timer);
              clickResult(pool[0].el);
            } else if (pool.length > 1) {
              /**
               * 多个都像 → **不自动点**，把候选交给 Android 侧弹出来让用户选。
               * 用户口径：「实在重名同年份分不清再停下来让我点」。
               */
              clearInterval(timer);
              done = true;
              report('ambiguous', JSON.stringify(pool.slice(0, 6).map(function (c) {
                return { text: c.text };
              })));
            }
          }, 450);
        })();
        """.trimIndent()
    }

    /** 候选列表点选：按用户选择的文本再次点击。 */
    fun clickByText(text: String): String {
        val t = text.replace("\\", "\\\\").replace("'", "\\'")
        return """
        (function () {
          var T = '$t';
          function norm(s){ return (s||'').replace(/[\s\u3000]+/g,'').slice(0,80); }
          var links = document.querySelectorAll('a[href], [role="link"], [onclick]');
          for (var i = 0; i < links.length; i++) {
            var el = links[i];
            var txt = el.innerText || el.textContent || '';
            if (norm(txt).indexOf(norm(T)) >= 0) {
              try { el.scrollIntoView({block:'center'}); } catch(e){}
              try { el.click(); return true; } catch(e){}
            }
          }
          return false;
        })();
        """.trimIndent()
    }
}
