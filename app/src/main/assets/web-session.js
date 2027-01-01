/* Runs only by evaluateJavascript on an allowlisted HTTPS top-level page.
 * No Java interface, cookie extraction, own network requests, or local tool capability.
 * (LION-TAP-1 only OBSERVES the page's own fetch/XHR responses for opted-in sites via a cloned stream.) */
(function () {
  'use strict';
  const C = __LION_CONFIG__;
  const token = __LION_TOKEN__;
  const action = __LION_ACTION__;
  const prompt = __LION_PROMPT__;
  const filesData = __LION_FILES__;
  // true = المستخدم يتعامل مع الصفحة بنفسه الآن (الجلسة مفتوحة)؛ false = التطبيق يقود الصفحة آلياً.
  const interactive = __LION_INTERACTIVE__;
  function result(status, extra) { return JSON.stringify(Object.assign({status: status, token: token}, extra || {})); }
  const pageInfo = {
    actualOrigin: location.href === 'about:blank' ? 'about:blank' :
      (location.origin && location.origin !== 'null' ? location.origin : location.protocol),
    host: location.hostname, protocol: location.protocol,
    readyState: document.readyState, expectedHosts: C.hosts
  };
  if (location.protocol !== 'https:' || !C.hosts.includes(location.hostname)) return result('origin', pageInfo);

  // ===== LION-TAP-1: التقاط شبكة الصفحة (جسر شبيه بمزود API) =====
  // يعترض fetch/XHR في الصفحة نفسها (نفس الأصل والكوكيز وحماية Cloudflare) ويقرأ جواب طلب الدردشة الفعلي
  // من البث، فلا تلوّث الجوابَ عناصرُ الواجهة (اقتراحات/تذييل/«يفكر») ويُعرف الاكتمال بنهاية البث نفسها.
  // الطلب المعني = أول طلب أُرسل بعد نقرنا ويحمل نص رسالتنا في جسمه. أي فشل هنا يعود تلقائياً لقراءة الصفحة.
  function tapNorm(s) { return String(s || '').split('\\n').join(' ').split('\\r').join(' ').split('\\t').join(' ').replace(/[^\p{L}\p{N}]+/gu, '').toLowerCase(); }
  function tapBodyText(b) {
    try {
      if (b == null) return '';
      if (typeof b === 'string') return b;
      if (typeof FormData !== 'undefined' && b instanceof FormData) {
        const out = []; b.forEach(function (v) { if (typeof v === 'string') out.push(v); }); return out.join('\n');
      }
      if (typeof URLSearchParams !== 'undefined' && b instanceof URLSearchParams) return b.toString();
      if (typeof Blob !== 'undefined' && b instanceof Blob) return '';
    } catch (e) {}
    return '';
  }
  function installTap() {
    if (window.__lionTap) return;
    const T = window.__lionTap = {calls: [], seq: 0};
    const CAP = 2000000;
    function add(url, method, body) {
      const c = {id: ++T.seq, url: String(url || ''), method: String(method || 'GET').toUpperCase(), body: tapBodyText(body).slice(0, 400000),
        t0: Date.now(), status: 0, ctype: '', raw: '', done: false, err: '', lastAt: 0};
      T.calls.push(c); if (T.calls.length > 40) T.calls.shift();
      return c;
    }
    try {
      const origFetch = window.fetch;
      if (typeof origFetch === 'function') {
        window.fetch = function (input, init) {
          let c = null;
          try {
            const isReq = typeof Request !== 'undefined' && input instanceof Request;
            const method = (init && init.method) || (isReq ? input.method : 'GET');
            const url = isReq ? input.url : (input && input.url) || input;
            c = add(url, method, init && init.body);
            if (isReq && !c.body && c.method !== 'GET') { try { input.clone().text().then(function (t) { c.body = String(t || '').slice(0, 400000); }); } catch (e) {} }
          } catch (e) { c = null; }
          const p = origFetch.apply(this, arguments);
          if (!c) return p;
          return p.then(function (res) {
            try {
              c.status = res.status; c.ctype = (res.headers && res.headers.get('content-type')) || '';
              const stream = /event-stream|ndjson|x-ndjson|stream/i.test(c.ctype);
              if (c.method === 'GET' && !stream) { c.done = true; return res; }
              const clone = res.clone();
              if (!clone.body || !clone.body.getReader) {
                clone.text().then(function (t) { c.raw = String(t || '').slice(0, CAP); c.lastAt = Date.now(); c.done = true; }, function (e) { c.err = String(e); c.done = true; });
                return res;
              }
              const reader = clone.body.getReader(), dec = new TextDecoder('utf-8');
              (function pump() {
                reader.read().then(function (r) {
                  if (r.done) { c.raw += dec.decode(); c.done = true; c.lastAt = Date.now(); return; }
                  if (c.raw.length < CAP) c.raw += dec.decode(r.value, {stream: true});
                  c.lastAt = Date.now(); pump();
                }, function (e) { c.err = String(e && e.message || e); c.done = true; });
              })();
            } catch (e) { c.done = true; }
            return res;
          }, function (e) { c.err = String(e && e.message || e); c.done = true; throw e; });
        };
      }
    } catch (e) {}
    try {
      const XO = XMLHttpRequest.prototype.open, XS = XMLHttpRequest.prototype.send;
      XMLHttpRequest.prototype.open = function (m, u) { this.__lionM = m; this.__lionU = u; return XO.apply(this, arguments); };
      XMLHttpRequest.prototype.send = function (body) {
        try {
          const c = add(this.__lionU, this.__lionM, body), x = this;
          const upd = function () {
            try {
              c.status = x.status; c.ctype = x.getResponseHeader('content-type') || c.ctype;
              if (x.responseType === '' || x.responseType === 'text') c.raw = String(x.responseText || '').slice(0, CAP);
              c.lastAt = Date.now();
            } catch (e) {}
          };
          x.addEventListener('progress', upd);
          x.addEventListener('readystatechange', function () { if (x.readyState >= 3) upd(); });
          x.addEventListener('loadend', function () { upd(); c.done = true; });
        } catch (e) {}
        return XS.apply(this, arguments);
      };
    } catch (e) {}
  }
  const TAP_SKIP = /^(reasoning|reasoning_content|thinking|thought|thoughts|analysis|role|type|id|model|object|finish_reason|usage|created|index|status|error|code)$/i;
  function tapStr(v) {
    if (typeof v === 'string') return v;
    if (Array.isArray(v)) return v.map(function (x) { return (x && x.thought === true) ? '' : tapStr(x); }).join('');
    if (v && typeof v === 'object') {
      if (typeof v.text === 'string' && v.thought !== true && !/think/i.test(String(v.type || ''))) return v.text;
      return '';
    }
    return '';
  }
  function tapDelta(o) {
    if (o == null) return '';
    if (typeof o === 'string') return o;
    if (Array.isArray(o)) return o.map(tapDelta).join('');
    if (typeof o !== 'object') return '';
    try {
      if (o.choices && o.choices[0]) {
        const ch = o.choices[0];
        if (ch.delta) return tapStr(ch.delta.content != null ? ch.delta.content : ch.delta.text);
        if (ch.message) return tapStr(ch.message.content);
        if (ch.text != null) return tapStr(ch.text);
      }
      if (o.type === 'content_block_delta' && o.delta) return o.delta.type === 'text_delta' ? tapStr(o.delta.text) : '';
      if (o.type === 'content_block_start' || o.type === 'message_start' || o.type === 'ping') return '';
      if (o.candidates && o.candidates[0] && o.candidates[0].content && o.candidates[0].content.parts) return tapStr(o.candidates[0].content.parts);
      if (typeof o.delta === 'string') return o.delta;
      if (o.delta && typeof o.delta === 'object') { const d = tapStr(o.delta.text != null ? o.delta.text : o.delta.content); if (d) return d; }
      if (typeof o.textDelta === 'string') return o.textDelta;
      if (/text/i.test(String(o.type || '')) && /think|reason/i.test(String(o.type || ''))) return '';
      const keys = ['response', 'text', 'content', 'token', 'output', 'answer', 'completion', 'chunk', 'reply', 'result', 'message', 'data'];
      for (let i = 0; i < keys.length; i++) {
        const v = o[keys[i]];
        if (typeof v === 'string' && v) return v;
        if (v && typeof v === 'object' && !TAP_SKIP.test(keys[i])) { const t = tapDelta(v); if (t) return t; }
      }
    } catch (e) {}
    return '';
  }
  function tapExtract(c) {
    const raw = c.raw || '';
    if (!raw) return '';
    const pieces = [];
    const sse = /event-stream/i.test(c.ctype) || /^\s*(data|event|id):/m.test(raw.slice(0, 400));
    const lines = raw.split(/\r?\n/);
    let json = false;
    if (sse) {
      for (let i = 0; i < lines.length; i++) {
        const l = lines[i];
        if (l.indexOf('data:') !== 0) continue;
        const p = l.slice(5).replace(/^ /, '');
        if (!p || p === '[DONE]') continue;
        try { pieces.push(tapDelta(JSON.parse(p))); } catch (e) { pieces.push(p); }
      }
    } else {
      // أسطر JSON متتابعة (NDJSON) أو تنسيق Vercel AI SDK (0:"نص")
      let parsedLines = 0;
      for (let i = 0; i < lines.length; i++) {
        const l = lines[i].trim();
        if (!l) continue;
        let m = /^0:(".*")$/.exec(l);
        if (m) { try { pieces.push(JSON.parse(m[1])); parsedLines++; continue; } catch (e) {} }
        if (l[0] === '{' && l[l.length - 1] === '}') { try { pieces.push(tapDelta(JSON.parse(l))); parsedLines++; continue; } catch (e) {} }
      }
      if (!parsedLines) {
        const t = raw.trim();
        if ((t[0] === '{' || t[0] === '[') && c.done) { try { return tapDelta(JSON.parse(t)).trim(); } catch (e) {} json = true; }
        if (!json && !/^\s*</.test(raw)) return raw.trim();
        return '';
      }
    }
    const list = pieces.filter(function (p) { return typeof p === 'string'; });
    if (list.length > 2) {
      let cumulative = true;
      for (let i = 1; i < list.length; i++) { if (!list[i].startsWith(list[i - 1])) { cumulative = false; break; } }
      if (cumulative) return list[list.length - 1].trim();
    }
    return list.join('').trim();
  }
  function tapPick(st) {
    const T = window.__lionTap; if (!T) return null;
    const marker = tapNorm(prompt).slice(0, 40);
    if (marker.length < 3) return null;
    const since = (st.clickedAt || 0) - 2500;
    let learned = ''; try { learned = localStorage.getItem('lion_tap_ep_' + location.hostname) || ''; } catch (e) {}
    let best = null;
    for (let i = 0; i < T.calls.length; i++) {
      const c = T.calls[i];
      if (c.t0 < since || c.method === 'GET' || !c.body) continue;
      if (tapNorm(c.body).indexOf(marker) === -1) continue;
      let path = ''; try { path = new URL(c.url, location.href).pathname; } catch (e) {}
      const text = tapExtract(c);
      const score = text.length + (path && path === learned ? 1000000 : 0);
      if (!best || score >= best.score) best = {c: c, path: path, text: text, score: score};
    }
    if (!best) return null;
    const c = best.c;
    let error = '';
    if (c.status >= 400 || (c.done && c.err && !best.text)) {
      let detail = '';
      if (c.status >= 400) { try { const j = JSON.parse(c.raw); detail = String(j.error && (j.error.message || j.error) || j.message || j.detail || '').slice(0, 300); } catch (e) { detail = (c.raw || '').replace(/<[^>]+>/g, ' ').replace(/\s+/g, ' ').trim().slice(0, 200); } }
      error = 'رفض الموقع الطلب (HTTP ' + (c.status || '؟') + (detail ? ': ' + detail : '') + '). إن كان يطلب تحققاً أو رمزاً بالبريد فأكمله من «الجلسة» ثم أعد المحاولة.';
    }
    if (best.text && best.path) { try { localStorage.setItem('lion_tap_ep_' + location.hostname, best.path); } catch (e) {} }
    return {text: best.text, done: c.done, error: error, diag: best.path + ':' + c.status + ':' + (best.text || '').length + (c.done ? ':done' : ':live')};
  }
  if (C.tap === true) { try { installTap(); } catch (e) {} }
  function visible(n) {
    if (!n) return false;
    try {
      if (n.getClientRects && n.getClientRects().length === 0) return false;
      const st = n.ownerDocument && n.ownerDocument.defaultView
        ? n.ownerDocument.defaultView.getComputedStyle(n) : getComputedStyle(n);
      return st.visibility !== 'hidden' && st.display !== 'none' && st.opacity !== '0';
    } catch (e) { return !!n; }
  }
  function walkRoots(fn, root) {
    const start = root || document;
    fn(start);
    try {
      const all = start.querySelectorAll ? start.querySelectorAll('*') : [];
      for (let i = 0; i < all.length; i++) {
        if (all[i].shadowRoot) walkRoots(fn, all[i].shadowRoot);
      }
    } catch (e) {}
    if (!root) {
      try {
        Array.from(document.querySelectorAll('iframe')).forEach(function (f) {
          try { if (f.contentDocument) walkRoots(fn, f.contentDocument); } catch (e) {}
        });
      } catch (e) {}
    }
  }
  function nodes(selector, root) {
    const out = [];
    let invalid = null;
    walkRoots(function (r) {
      try { r.querySelectorAll(selector).forEach(function (n) { out.push(n); }); }
      catch (e) { if (!invalid) invalid = e; }
    }, root);
    if (invalid) throw invalid;
    return out;
  }
  function find(selector) { return nodes(selector).find(visible); }
  // أول عنصر ظاهر لا يكفي: نافذة الدخول قد تحمل textarea وزر submit أسبق في المستند،
  // فتُخطئ الجسر الحقل وتضغط «Login» بدل «إرسال». نفضّل ما كان خارج النوافذ وغير معطّل،
  // ونبقى نعيد أول ظاهر إن لم يوجد غيره حتى تُبلّغ الاستطلاعات بالحقل المعطّل لا بالصمت.
  function pickUsable(selector, prefer) {
    const list = nodes(selector).filter(visible);
    if (!list.length) return null;
    const good = list.find(function (n) {
      return !isDisabled(n) && !inModal(n) && (!prefer || prefer(n));
    });
    return good || list[0];
  }
  function findInput() {
    const explicit = pickUsable(C.input, function (n) { return !n.readOnly; });
    if (explicit && !isDisabled(explicit) && !explicit.readOnly) return explicit;
    const all = nodes("textarea, [contenteditable='true'][role='textbox'], [contenteditable='true']").filter(function (n) {
      return visible(n) && !isDisabled(n) && !n.readOnly;
    });
    if (!all.length) return explicit || null;
    const vh = (window.innerHeight || 800);
    const bottom = all.filter(function (n) {
      try { return n.getBoundingClientRect().top > vh * 0.35; } catch (e) { return true; }
    });
    return (bottom.length ? bottom[bottom.length - 1] : all[all.length - 1]);
  }
  function isUserTurn(n) {
    let el = n;
    for (let i = 0; i < 6 && el; i++, el = el.parentElement) {
      const cls = ((el.getAttribute && el.getAttribute('class')) || '') + ' ' +
        ((el.getAttribute && el.getAttribute('data-message-role')) || '') + ' ' +
        ((el.getAttribute && el.getAttribute('data-message-author-role')) || '');
      if (/\bjustify-end\b|\bitems-end\b/.test(cls)) return true;
      if (/(^|[\s_-])user([\s_-]|$)/i.test(cls) && !/assistant/i.test(cls)) return true;
    }
    return false;
  }
  function listReversed(nodes) {
    if (!nodes.length) return false;
    let el = nodes[0].parentElement;
    for (let i = 0; i < 8 && el; i++, el = el.parentElement) {
      try {
        const view = (el.ownerDocument && el.ownerDocument.defaultView) || window;
        const d = (view.getComputedStyle(el).flexDirection || '').toLowerCase();
        if (d.indexOf('reverse') !== -1) return true;
      } catch (e) {}
    }
    return false;
  }
  function newestUnseen(list, baselineText) {
    const unseen = [];
    for (let i = 0; i < list.length; i++) {
      const t = answerText(list[i]);
      if (t && baselineText.indexOf(t) === -1) unseen.push(list[i]);
    }
    if (!unseen.length) return {node: null, value: ''};
    const reversed = listReversed(list);
    if (C.joinAnswers === true) {
      // A reply may be split across several answer nodes: join every new one in reading order,
      // skipping an echo of our own prompt.
      const mine = collapsed(expectedText());
      const parts = (reversed ? unseen.slice().reverse() : unseen)
        .map(function (n) { return {n: n, t: answerText(n)}; })
        .filter(function (x) { return x.t && collapsed(x.t) !== mine; });
      if (!parts.length) return {node: null, value: ''};
      return {node: parts[parts.length - 1].n, value: parts.map(function (x) { return x.t; }).join('\n\n')};
    }
    const node = reversed ? unseen[0] : unseen[unseen.length - 1];
    return {node: node, value: answerText(node)};
  }
    function answers() { return nodes(C.answer).filter(function (n) { return visible(n) && !isUserTurn(n); }); }
  /** أدوار المساعد المرئية في الصفحة (الأحدث آخراً) لعكسها في شات التطبيق. */
  function visibleTurns(limit) {
    const list = answers();
    const out = [];
    const from = Math.max(0, list.length - (limit || 6));
    for (let i = from; i < list.length; i++) {
      const t = answerText(list[i]);
      if (t) out.push({role: 'assistant', text: t});
    }
    return out;
  }
  function answerText(n) {
    if (!n) return '';
    const clone = n.cloneNode(true);
    clone.querySelectorAll('button, svg, script, style, [aria-hidden="true"]').forEach(x => x.remove());
    // LION-LIVE-1: عناصر منسّقة تبقى مقروءة في الشات؛ لا تمسّ كتل الكود.
    try {
      clone.querySelectorAll('a[href]').forEach(function (a) {
        const href = a.getAttribute('href') || '', label = (a.textContent || '').trim();
        if (/^https?:\/\//i.test(href) && label && label.indexOf(href.replace(/^https?:\/\//i, '')) === -1 && !a.closest('pre'))
          a.appendChild(document.createTextNode(' (' + href + ')'));
      });
      clone.querySelectorAll('li').forEach(function (li) { if (!li.closest('pre')) li.insertBefore(document.createTextNode('• '), li.firstChild); });
      clone.querySelectorAll('h1, h2, h3, h4').forEach(function (h) { h.insertBefore(document.createTextNode('## '), h.firstChild); });
      clone.querySelectorAll('td, th').forEach(function (c) { c.appendChild(document.createTextNode(' | ')); });
      clone.querySelectorAll('tr').forEach(function (r) { r.appendChild(document.createTextNode('\n')); });
    } catch (e) {}
    clone.querySelectorAll('pre').forEach(pre => {
      const code = pre.querySelector('code') || pre;
      const language = (code.className || '').match(/language-([a-zA-Z0-9_+-]+)/);
      pre.replaceWith(document.createTextNode('\n```' + (language ? language[1] : '') + '\n' +
        code.textContent + '\n```\n'));
    });
    clone.querySelectorAll('p, div, li, h1, h2, h3, h4, br').forEach(x => {
      if (x.tagName === 'BR') x.replaceWith(document.createTextNode('\n'));
      else x.appendChild(document.createTextNode('\n'));
    });
    return (clone.textContent || '').trim();
  }

  function text(n) { return n ? (n.innerText || n.textContent || '').trim() : ''; }
  // Chromium innerText inserts an extra visual newline for <div><br></div>.
  // Read editor block structure; do not rewrite the user's text or collapse arbitrary whitespace.
  function editableText(n) {
    if (n.nodeType === 3) return n.nodeValue || '';
    const block = x => x.nodeType === 1 && /^(DIV|P|LI|BLOCKQUOTE|PRE|H[1-6])$/.test(x.tagName);
    if (n.nodeType === 1 && n.tagName === 'BR') {
      return n.parentNode && block(n.parentNode) && n.parentNode.childNodes.length === 1 ? '' : '\n';
    }
    let value = '', previousBlock = false;
    Array.from(n.childNodes || []).forEach((child, index) => {
      const isBlock = block(child);
      if (index > 0 && (isBlock || previousBlock)) value += '\n';
      value += editableText(child);
      previousBlock = isBlock;
    });
    return value;
  }
  function inputText(n) {
    const value = n && 'value' in n ? n.value : n && n.isContentEditable ? editableText(n) : text(n);
    return String(value).replace(/\r\n/g, '\n').replace(/\u00a0/g, ' ').trim();
  }
  function expectedText() { return prompt.replace(/\r\n/g, '\n').replace(/\u00a0/g, ' ').trim(); }
  function collapsed(value) { return String(value || '').replace(/\s+/g, ' ').trim(); }
  /** تطابق نص الحقل مع المطلوب مع تسامح في المسافات والأسطر فقط: المحررات تمثّل الأسطر الفارغة بطرق مختلفة. */
  function sameText(a, b) { return a === b || collapsed(a) === collapsed(b); }
  function isDisabled(n) {
    return !n || n.disabled || n.getAttribute('aria-disabled') === 'true' || n.getAttribute('aria-busy') === 'true';
  }
  function labelOf(n) {
    return ((n.getAttribute('aria-label') || n.title || n.getAttribute('data-testid') ||
      n.getAttribute('data-test-id') || n.innerText || '') + '').trim();
  }
  function rectOf(n) {
    try {
      const r = n.getBoundingClientRect();
      return {x: r.x + r.width / 2, y: r.y + r.height / 2, w: r.width, h: r.height};
    } catch (e) { return {x: 0, y: 0, w: 0, h: 0}; }
  }
  // مواقع تسمّي زر الإرسال في id/class وحدهما بلا أي تسمية قابلة للوصول: deepai.org/chat مثلاً
  // button#chatSubmitButton (بلا aria-label ولا data-testid، ونوعه button لا submit). المحددات
  // العامة لا تصيبه، والصفحة تتجاهل Enter على الجوال، فكان النص يبقى في الحقل ولا يُرسل أبداً.
  const SENT_NAME = /(send|submit)/i;
  const NOT_SEND_NAME = /stop|cancel|regenerat|retry|preview|feedback|newsletter|subscribe|search|login|sign|upload|attach|copy|share|model|preset|theme|menu|settings/i;
  function nameKey(b) {
    if (!b || !b.getAttribute) return '';
    return ((b.id || '') + ' ' + (typeof b.className === 'string' ? b.className : '') + ' ' +
      (b.getAttribute('data-testid') || '') + ' ' + (b.getAttribute('data-test-id') || '') + ' ' +
      (b.getAttribute('name') || '')).trim();
  }
  function sendishName(b) {
    const key = nameKey(b);
    return !!key && SENT_NAME.test(key) && !NOT_SEND_NAME.test(key + ' ' + labelOf(b));
  }
  /** زر داخل نافذة دخول/اشتراك ليس زر إرسال المحادثة: الضغط عليه يحوّلنا بعيداً عن الدردشة. */
  function inModal(b) {
    let el = b;
    for (let i = 0; i < 6 && el; i++, el = el.parentElement) {
      if (!el.getAttribute) continue;
      if (el.tagName === 'DIALOG' || el.getAttribute('role') === 'dialog' ||
          el.getAttribute('aria-modal') === 'true') return true;
    }
    return false;
  }
  /** أزرار الإرسال مربّعات صغيرة؛ النطاق يستثني أزرار النماذج العريضة. */
  function smallControl(b) {
    const r = rectOf(b);
    return r.w > 0 && r.h > 0 && r.w <= 160 && r.h <= 160;
  }
  /** زر دخول/اشتراك داخل نافذة: ليس زر إرسال المحادثة وإن صادف محدد زر الإرسال العام. */
  const AUTH_LIKE = /login|log[-_ ]?in|sign[-_ ]?in|sign[-_ ]?up|password|subscribe|newsletter|register|checkout|pay/i;
  function modalAuthButton(b) {
    return !!b && inModal(b) && AUTH_LIKE.test(nameKey(b) + ' ' + labelOf(b));
  }
  // LION-BRIDGE-2: صفحات كثيرة (AIFreeForever وأمثالها) تجعل زر الإرسال أيقونة سهم بلا نص ولا aria-label ولا
  // اسم صنف يدل عليه، بجوار أزرار مرفق/ميكروفون/نموذج. نختار أيمن زر أيقوني ظاهر ومفعّل في محيط المحرر
  // بعد استبعاد ما يدل اسمه على غير الإرسال.
  const NOT_ICON_SEND = /mic|voice|record|speech|dictat|attach|upload|plus|add|file|clip|image|emoji|skill|menu|more|setting|theme|copy|share|model|stop|cancel|regenerat/i;
  function pickIconSend(cands) {
    const icons = cands.filter(function (b) {
      try {
        if (!b.querySelector || !b.querySelector('svg, img, i, [class*="icon"]')) return false;
        if (((b.innerText || b.textContent || '') + '').trim().length > 0) return false;
        if (NOT_ICON_SEND.test(nameKey(b) + ' ' + labelOf(b))) return false;
        return smallControl(b);
      } catch (e) { return false; }
    });
    if (!icons.length) return null;
    let best = icons[0], br = rectOf(best);
    for (let i = 1; i < icons.length; i++) {
      const r = rectOf(icons[i]);
      if (r.x > br.x + 4 || (Math.abs(r.x - br.x) <= 4 && r.y > br.y)) { best = icons[i]; br = r; }
    }
    return best;
  }
  /** حماية Cloudflare أو طلب رمز تحقق بالبريد: ليست «لا يوجد حقل» عادياً، والمستخدم يحتاج أن يعرف السبب. */
  function challengeKind() {
    try {
      const title = (document.title || '').toLowerCase();
      if (/just a moment|attention required|verify you are human|checking your browser|لحظة/.test(title)) return 'challenge';
      if (nodes('iframe[src*="challenges.cloudflare.com"], #challenge-form, .cf-turnstile, #cf-challenge-running').some(visible)) return 'challenge';
      const body = ((document.body && document.body.innerText) || '').slice(0, 6000);
      if (/(enter|type).{0,30}(one[- ]time|verification|6[- ]digit)?\s*code|verification code|verify your email|رمز التحقق/i.test(body) &&
          nodes('input[autocomplete="one-time-code"], input[inputmode="numeric"], input[name*="code" i]').some(visible)) return 'email-code';
    } catch (e) {}
    return '';
  }
  /** الصفحة فُتحت على وضع آخر (نص/صور/ويب): نضغط تبويب «Chat» مرة أو مرتين فقط إن لم يظهر حقل الدردشة. */
  function ensureChatMode() {
    try {
      if ((window.__lionModeClicks || 0) >= 2) return false;
      const cand = nodes('button, [role="tab"], [role="button"], a, label').find(function (n) {
        if (!visible(n) || isDisabled(n) || inModal(n)) return false;
        const t = ((n.innerText || n.textContent || n.getAttribute('aria-label') || '') + '').trim();
        return /^(chat|chatbot|دردشة|محادثة)$/i.test(t);
      });
      if (!cand) return false;
      window.__lionModeClicks = (window.__lionModeClicks || 0) + 1;
      cand.click();
      return true;
    } catch (e) { return false; }
  }
  // حالة الطلب تُحفظ في sessionStorage: إن نقلت الصفحة المستخدم من الواجهة الأولى إلى صفحة المحادثة بتحميل
  // كامل، يكمل الجسر انتظار الرد بدل الفشل بـ«فُقد سياق الطلب».
  const REQ_KEY = '__lion_req';
  function persistState(st) {
    try {
      if (!st || st.token !== token) return;
      sessionStorage.setItem(REQ_KEY, JSON.stringify({token: st.token, clicked: !!st.clicked, sent: !!st.sent,
        clickedAt: st.clickedAt || 0, sawStop: !!st.sawStop, tapped: !!st.tapped, fromEnter: !!st.fromEnter,
        clicks: st.clicks || 0, mediaBase: (st.mediaBase || []).slice(-200), baselineText: (st.baselineText || []).slice(-40).map(function (t) { return String(t).slice(0, 4000); })}));
    } catch (e) {}
  }
  function clearPersisted() { try { sessionStorage.removeItem(REQ_KEY); } catch (e) {} }
  function restoreState() {
    try {
      const raw = sessionStorage.getItem(REQ_KEY);
      if (!raw) return null;
      const s = JSON.parse(raw);
      if (!s || s.token !== token || !s.clicked) return null;
      return {token: token, baseline: [], baselineText: s.baselineText || [], sent: !!s.sent, clicked: true,
        clickedAt: s.clickedAt || Date.now(), sawStop: !!s.sawStop, last: '', changed: Date.now(), clicks: s.clicks || 1,
        before: '', mediaBase: s.mediaBase || [], tapped: !!s.tapped, fromEnter: !!s.fromEnter, baselineErr: [], restored: true};
    } catch (e) { return null; }
  }
  function findSend() {
    const raw = pickUsable(C.send);
    const explicit = modalAuthButton(raw) ? null : raw;
    const exact = /^(send|send message|submit|إرسال|ارسل|envoyer|senden)$/i;
    const partial = /(send|submit|إرسال|paper-airplane|arrow-up)/i;
    const stopish = /(stop|إيقاف|cancel generating)/i;
    const buttons = nodes('button, [role="button"], [data-testid*="send"], [data-test-id*="send"]');
    const usable = function (b) {
      return visible(b) && !isDisabled(b) && !stopish.test(labelOf(b)) && !inModal(b);
    };
    // محدد الموقع المسمّى صراحةً يبقى أولاً (قد يكون المحرر نفسه داخل لوحة/حوار).
    if (explicit && !isDisabled(explicit)) return explicit;
    if (C.media) {
      const make = buttons.find(function (b) { return usable(b) && /^(generate|create|إنشاء|أنشئ|توليد|ولّد)(\s|$)/i.test(labelOf(b).trim()); });
      if (make) return make;
    }
    const labeled = buttons.find(function (b) { return usable(b) && exact.test(labelOf(b)); });
    if (labeled) return labeled;
    const input = findInput();
    if (input) {
      const form = input.closest && input.closest('form');
      if (form) {
        const sub = Array.from(form.querySelectorAll('button[type="submit"], button:not([type]), [role="button"]'))
          .find(function (b) { return visible(b) && !isDisabled(b) && !stopish.test(labelOf(b)); });
        if (sub) return sub;
      }
      let root = input.parentElement;
      for (let i = 0; i < 8 && root; i++, root = root.parentElement) {
        const cands = nodes('button, [role="button"]', root).filter(usable);
        // الاسم أولاً: أدقّ من «زر واحد في الجوار» على المحررات التي بها مِرفق/ميكروفون/نموذج.
        const byName = cands.find(sendishName);
        if (byName) return byName;
        const sendish = cands.find(function (b) { return partial.test(labelOf(b)); });
        if (sendish) return sendish;
        if (cands.length === 1) return cands[0];
        const iconSend = pickIconSend(cands);
        if (iconSend) return iconSend;
      }
    }
    // لا شيء في محيط المحرر: أي زر إرسال صغير مسمّى في الصفحة، الأقرب إلى حقل الكتابة أولاً.
    const named = buttons.filter(function (b) { return usable(b) && sendishName(b) && smallControl(b); });
    if (named.length) {
      if (!input) return named[named.length - 1];
      const ir = rectOf(input);
      const near = function (b) {
        const r = rectOf(b);
        return Math.abs(r.y - ir.y) + Math.abs(r.x - ir.x) * 0.3;
      };
      let best = named[0], bestAt = near(named[0]);
      for (const b of named) { const d = near(b); if (d < bestAt) { best = b; bestAt = d; } }
      return best;
    }
    return (explicit && !isDisabled(explicit)) ? explicit : null;
  }
  function pressEnter(el) {
    if (!el) return false;
    try { el.focus({preventScroll: true}); } catch (e) { try { el.focus(); } catch (e2) {} }
    const opts = {key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true, composed: true};
    try { el.dispatchEvent(new KeyboardEvent('keydown', opts)); } catch (e) {}
    try { el.dispatchEvent(new KeyboardEvent('keypress', opts)); } catch (e) {}
    try { el.dispatchEvent(new KeyboardEvent('keyup', opts)); } catch (e) {}
    if (!interactive) { try { el.blur(); } catch (e) {} }
    return true;
  }
  function writeInput(input, value) {
    input.focus({preventScroll: true});
    if (input.isContentEditable) {
      const want = String(value).replace(/\r\n/g, '\n').replace(/\u00a0/g, ' ').trim();
      const ok = function () { return sameText(inputText(input), want); };
      const selectAll = function () {
        const selection = window.getSelection();
        const range = document.createRange();
        range.selectNodeContents(input);
        selection.removeAllRanges(); selection.addRange(range);
      };
      const exec = typeof document.execCommand === 'function';
      selectAll();
      // 1) إدخال المتصفح الحقيقي. 2) لصق: محررات Lexical/ProseMirror/Quill تعالج اللصق متعدد الأسطر أفضل.
      // 3) سطراً بسطر مع فقرات. 4) آخر حل: كتابة النص مباشرة.
      let claimed = false; // محرر قال «نجحت» ولم يقبل النص فعلاً: لا نفرض النص بالقوة (يبقى رفضاً صريحاً).
      try {
        if (exec && document.execCommand('insertText', false, value)) { claimed = true; if (ok()) return; }
      } catch (e) {}
      try {
        if (typeof DataTransfer === 'function' && typeof ClipboardEvent === 'function') {
          selectAll();
          const data = new DataTransfer();
          data.setData('text/plain', String(value));
          input.dispatchEvent(new ClipboardEvent('paste', {clipboardData: data, bubbles: true, cancelable: true}));
          if (ok()) return;
        }
      } catch (e) {}
      try {
        if (exec) {
          selectAll(); document.execCommand('delete');
          String(value).replace(/\r\n/g, '\n').split('\n').forEach(function (line, i) {
            if (i > 0) document.execCommand('insertParagraph');
            if (line && document.execCommand('insertText', false, line)) claimed = true;
          });
          if (ok()) return;
        }
      } catch (e) {}
      if (!claimed && !inputText(input)) {
        input.textContent = value;
        input.dispatchEvent(new InputEvent('input', {bubbles: true, composed: true, inputType: 'insertText', data: value}));
      }
      return;
    }
    // Preferred: let the browser insert the text as a real edit (beforeinput + input), which React-controlled
    // composers register in their state (otherwise the send button stays disabled with text in the box).
    try {
      if (typeof document.execCommand === 'function') {
        input.focus({preventScroll: true});
        input.select();
        if (document.execCommand('insertText', false, value) &&
            input.value.replace(/\r\n/g, '\n') === String(value).replace(/\r\n/g, '\n')) return;
      }
    } catch (e) {}
    const proto = input.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
    const setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
    try { if (input._valueTracker) input._valueTracker.setValue(''); } catch (e) {}
    setter.call(input, value);
    try {
      input.dispatchEvent(new InputEvent('input', {bubbles: true, cancelable: true, composed: true, inputType: 'insertText', data: value}));
    } catch (e) {
      input.dispatchEvent(new Event('input', {bubbles: true}));
    }
    input.dispatchEvent(new Event('change', {bubbles: true}));
  }
  // Delivery proof that does not depend on any site-specific assistant selector:
  // after the editor clears, the posted user turn becomes visible in the page text.
  function postedInPage(editor) {
    // Editor missing or cleared: only a posted turn visible in page text proves delivery.
    if (!editor || !inputText(editor)) {
      const wanted = collapsed(expectedText()).slice(0, 80);
      if (wanted.length < 3) return false;
      return collapsed(pageText(editor)).indexOf(wanted) !== -1;
    }
    return false;
  }
  // ===== LION-MEDIA-PAGE: التقاط الصور/الفيديو/الصوت الجديدة من صفحات الوسائط =====
  function mediaKey(u) { return u.length > 300 ? u.length + ':' + u.slice(0, 120) + u.slice(-120) : u; }
  function mediaItems() {
    const out = [], seen = {};
    function add(kind, url, el) {
      if (!url || kind !== C.media || !/^(https:|blob:|data:)/i.test(url)) return;
      if (isUserTurn(el) || (el.closest && el.closest('header, nav, footer'))) return;
      const key = mediaKey(url);
      if (!seen[key]) { seen[key] = 1; out.push({kind: kind, url: url, key: key}); }
    }
    nodes('img').forEach(function (n) {
      if (visible(n) && n.naturalWidth >= 256 && n.naturalHeight >= 256) add('image', n.currentSrc || n.src, n);
    });
    nodes('video, audio').forEach(function (n) {
      const source = n.querySelector('source');
      add(n.tagName.toLowerCase(), n.currentSrc || n.src || (source && source.src), n);
    });
    nodes('a[download][href]').forEach(function (a) {
      const h = a.href || '';
      if (/\.(mp4|webm)(\?|$)/i.test(h)) add('video', h, a);
      else if (/\.(mp3|wav|ogg|m4a)(\?|$)/i.test(h)) add('audio', h, a);
    });
    return out;
  }
  // blob: لا يُقرأ إلا داخل الصفحة: يُحوَّل إلى data: على دفعات الاستطلاع.
  function readBlob(st, item) {
    st.blobs = st.blobs || {};
    if (st.blobs[item.key] === undefined) {
      st.blobs[item.key] = null;
      fetch(item.url).then(function (r) { return r.blob(); }).then(function (b) {
        if (b.size > 40 * 1024 * 1024) { st.blobs[item.key] = ''; return; }
        const reader = new FileReader();
        reader.onload = function () { st.blobs[item.key] = String(reader.result || ''); };
        reader.onerror = function () { st.blobs[item.key] = ''; };
        reader.readAsDataURL(b);
      }).catch(function () { st.blobs[item.key] = ''; });
    }
    return st.blobs[item.key];
  }
  function mediaPoll(st) {
    const base = st.mediaBase || [];
    const fresh = mediaItems().filter(function (m) { return base.indexOf(m.key) === -1; });
    const busy = !!find(C.stop) || genericBusy();
    // بلا إعادة نقر ولا Enter: تكرار «توليد» يستهلك حصة المستخدم.
    if (!st.sent) { st.sent = true; persistState(st); }
    const sig = fresh.map(function (m) { return m.key; }).join('|');
    if (sig !== st.mediaSig) { st.mediaSig = sig; st.changed = Date.now(); }
    const info = 'media=' + fresh.length + ' stop=' + (busy ? 1 : 0);
    const settle = Number(C.settleMs) > 0 ? Number(C.settleMs) : 8000;
    if (!fresh.length || busy || Date.now() - st.changed < settle) return result('waiting', {generating: busy, diag: info});
    const items = [];
    let pending = false;
    fresh.slice(-4).forEach(function (m) {
      const url = m.url.indexOf('blob:') === 0 ? readBlob(st, m) : m.url;
      if (url === null) pending = true; else if (url) items.push({kind: m.kind, url: url});
    });
    if (pending || !items.length) return result('waiting', {generating: pending, diag: info});
    return result('complete', {text: '__LION_MEDIA__' + JSON.stringify(items), observedStop: true, diag: info});
  }
  // ===== التقاط احتياطي عام عند عدم مطابقة محددات الموقع =====
  // نص الصفحة بدون حقل الكتابة نفسه (حتى لا يُحسب نص المسودة داخل المحرر كأنه رسالة ظاهرة).
  // أما نص حقول أخرى خارج المحرر (صفحات تعرض رسالة المستخدم داخل textarea جاهزة للتعديل،
  // مثل deepai.org/chat) فهو دليل تسليم صالح: لا يمكن أن يظهر فيه نصنا إلا بعد خروج الرسالة.
  function pageText(skip) {
    const root = document.querySelector('main') || document.body;
    const out = [];
    (function walk(n) {
      if (!n || n === skip) return;
      if (n.nodeType === 3) { out.push(n.nodeValue); return; }
      if (n.nodeType !== 1) return;
      const tag = n.tagName;
      if (/^(SCRIPT|STYLE|NOSCRIPT|SVG)$/i.test(tag)) return;
      if (tag === 'TEXTAREA') { if (n.value) out.push('\n' + n.value + '\n'); return; }
      if (n.hidden || n.getAttribute('aria-hidden') === 'true') return;
      const block = /^(DIV|P|LI|UL|OL|SECTION|ARTICLE|MAIN|HEADER|FOOTER|H[1-6]|PRE|BLOCKQUOTE|TABLE|TR|BR|BUTTON)$/i.test(tag);
      if (block) out.push('\n');
      for (let c = n.firstChild; c; c = c.nextSibling) walk(c);
      if (n.shadowRoot) walk(n.shadowRoot);
      if (block) out.push('\n');
    })(root);
    return out.join('').replace(/\u00a0/g, ' ').replace(/[ \t]+\n/g, '\n').replace(/\n{2,}/g, '\n');
  }
  function commonPrefix(a, b) {
    const n = Math.min(a.length, b.length); let i = 0;
    while (i < n && a.charCodeAt(i) === b.charCodeAt(i)) i++;
    return i;
  }
  function commonSuffix(a, b) {
    const n = Math.min(a.length, b.length); let i = 0;
    while (i < n && a.charCodeAt(a.length - 1 - i) === b.charCodeAt(b.length - 1 - i)) i++;
    return i;
  }
  function escapeRe(w) { return w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'); }
  function lastTailMatch(value) {
    const words = prompt.replace(/\u00a0/g, ' ').split(/\s+/).filter(Boolean).slice(-12);
    if (!words.length) return null;
    const re = new RegExp(words.map(escapeRe).join('\\s+'), 'g');
    let m = null, last = null;
    while ((m = re.exec(value)) !== null) {
      last = {start: m.index, end: m.index + m[0].length};
      if (m.index === re.lastIndex) re.lastIndex++;
    }
    return last;
  }
  // ما أُضيف إلى الصفحة بعد الإرسال = ما بين ما قبله وما بعده (واجهة الصفحة الثابتة تُستبعد تلقائياً).
  function fallbackState(st, skip) {
    const now = pageText(skip);
    const before = st.before || '';
    const p = commonPrefix(before, now);
    const sfx = commonSuffix(before.slice(p), now.slice(p));
    const inserted = now.slice(p, now.length - sfx);
    const m = lastTailMatch(inserted);
    if (!m) return {shown: false, answer: ''};
    const after = inserted.slice(m.end).trim();
    const prior = inserted.slice(0, m.start).trim();
    // Newest-first lists (Arena flex-col-reverse) put the reply BEFORE the user turn.
    // الجواب هو ما بعد رسالتنا. نأخذ ما قبلها فقط للصفحات الأحدث-أولاً (newestFirst)؛ وإلا التقطنا بقايا الدور السابق.
    let answer = (C.newestFirst === true && prior.length > after.length) ? prior : after;
    if (collapsed(answer) === collapsed(expectedText())) answer = '';
    if (answer && Array.isArray(C.noise)) {
      C.noise.forEach(function (src) { try { answer = answer.replace(new RegExp(src, 'gi'), ''); } catch (e) {} });
      answer = answer.replace(/\n{3,}/g, '\n\n').trim();
    }
    return {shown: true, answer: answer};
  }
  // مؤشرات «الموقع ما زال يعمل» عندما لا يُعرف زر الإيقاف الخاص به: بدونها كان السكون القصير
  // (تفكير/بحث/استدعاء أداة) يُحسب اكتمالاً فيصل الجواب مقطوعاً.
  function genericBusy() {
    try {
      if (C.busyText) { try { if (new RegExp(C.busyText, 'i').test(document.body.innerText || '')) return true; } catch (e) {} }
      return nodes('[aria-busy="true"], [data-is-streaming="true"], [data-streaming="true"], [class*="streaming"], [class*="typing-indicator"], [class*="is-generating"]').some(visible);
    } catch (e) { return false; }
  }
  function uploading() {
    try {
      return nodes('progress, [role="progressbar"], [class*="uploading"], [class*="upload-progress"], [aria-busy="true"]').some(visible);
    } catch (e) { return false; }
  }
  function toFile(f) {
    const bin = atob(f.b64);
    const arr = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) arr[i] = bin.charCodeAt(i);
    return new File([arr], f.name || 'file', {type: f.type || 'application/octet-stream'});
  }
  function genericStop() {
    return nodes('button, [role="button"]').some(function (b) {
      if (!visible(b)) return false;
      const label = (b.getAttribute('aria-label') || b.title || b.innerText || '').trim();
      return /^(stop|stop generating|stop response|stop generation|cancel generating|إيقاف|توقف|إيقاف التوليد)\b/i.test(label);
    });
  }
  // ===== عكس محادثة الصفحة إلى شات التطبيق =====
  // أدوار المستخدم عبر سمات الأدوار/أصناف الرسائل المعروفة فقط؛ لا تخمين بـ[class*='user']
  // العام حتى لا تدخل صور رمزية أو عناصر واجهة كأنها رسائل.
  function userNodes() {
    const sel = "[data-message-author-role='user'], [data-message-role='user'], [data-role='user'], " +
      "[data-testid='user-message'], .user-message, [class*='userMessageBubble'], [class*='user-bubble']";
    const answerSet = new Set(answers());
    return nodes(sel).filter(function (n) {
      if (!visible(n) || n.tagName === 'INPUT' || n.tagName === 'TEXTAREA' || n.isContentEditable) return false;
      if (answerSet.has(n)) return false;
      // لا رسالة مستخدم داخل جواب مساعد ولا العكس.
      for (const a of answerSet) {
        if (a.contains(n) || n.contains(a)) return false;
      }
      return true;
    });
  }
  // النص الكامل لدور المستخدم (بدون نص أزرار/قوائم الرد).
  function userText(n) {
    const clone = n.cloneNode(true);
    clone.querySelectorAll('button, svg, script, style, [aria-hidden="true"], [role="toolbar"]').forEach(x => x.remove());
    clone.querySelectorAll('p, div, li, h1, h2, h3, h4, br').forEach(x => {
      if (x.tagName === 'BR') x.replaceWith(document.createTextNode('\n'));
      else x.appendChild(document.createTextNode('\n'));
    });
    return (clone.textContent || '').trim();
  }
  function captureTurns() {
    const items = [];
    answers().forEach(function (n) { items.push({node: n, role: 'assistant'}); });
    userNodes().forEach(function (n) { items.push({node: n, role: 'user'}); });
    // ترتيب قراءة المستند الحقيقي بغض النظر عن طريقة جمع العقد.
    items.sort(function (a, b) {
      const cmp = a.node.compareDocumentPosition(b.node);
      return (cmp & 4) ? -1 : 1; // b يتبع a ⇒ a أولاً
    });
    // إزالة العقد المتداخلة (الأب يحتوي ابناً بنفس الدور) لتفادي النص المكرر.
    const kept = [];
    for (const it of items) {
      if (!kept.some(function (k) {
        return k.role === it.role && (k.node.contains(it.node) || it.node.contains(k.node));
      })) kept.push(it);
    }
    // أدوار متتالية من نفس النوع تنهار إلى دور واحد (الرد قد يُقسَّم على عقدة أو أكثر).
    const turns = [];
    kept.forEach(function (it) {
      const value = (it.role === 'assistant' ? answerText(it.node) : userText(it.node)).trim();
      if (!value) return;
      const last = turns[turns.length - 1];
      if (last && last.role === it.role) last.text += (last.text ? '\n\n' : '') + value;
      else turns.push({role: it.role, text: value});
    });
    // أحدث الأدوار أهمية: آخر 40 دوراً وسقف 60000 حرف من الجهة الأحدث.
    let sliced = turns.slice(-40);
    let total = 0, cut = 0;
    for (let i = sliced.length - 1; i >= 0; i--) {
      total += sliced[i].text.length;
      if (total > 60000) { cut = i + 1; break; }
    }
    if (cut) sliced = sliced.slice(cut);
    return sliced.map(function (t) { return {role: t.role, text: t.text.slice(0, 15000)}; });
  }
  try {
    if (action === 'diagnose') {
      function describe(n) {
        const entry = {tag: n.tagName.toLowerCase()};
        ['id', 'class', 'role', 'data-testid', 'data-message-role', 'data-message-author-role', 'type', 'contenteditable'].forEach(k => {
          const v = n.getAttribute(k);
          if (v) entry[k] = v.slice(0, 120);
        });
        const label = n.getAttribute('aria-label') || '';
        // Site conversation titles may include prompt text in aria-label: never copy arbitrary labels.
        if (/^(send|send message|submit|stop|stop generating|stop generation|stop response|add files|copy|copy code|copy response|open sidebar)$/i.test(label)) entry['aria-label'] = label;
        else if (label) entry.ariaLabelOmitted = true;
        entry.disabled = !!n.disabled || n.getAttribute('aria-disabled') === 'true';
        if ('value' in n) entry.valueLength = n.value.length;
        entry.icons = Array.from(n.querySelectorAll('svg')).slice(0,3).map(svg => ({
          class: (svg.getAttribute('class') || '').slice(0,120),
          paths: Array.from(svg.querySelectorAll('path')).slice(0,3).map(path => (path.getAttribute('d') || '').slice(0,160))
        }));
        return entry;
      }
      return result('diagnostic', {
        host: location.hostname,
        actualOrigin: pageInfo.actualOrigin,
        readyState: document.readyState,
        visibility: document.visibilityState,
        documentFocused: document.hasFocus(),
        inputs: nodes('textarea, [contenteditable="true"]').filter(visible).slice(0, 8).map(describe),
        buttons: nodes('button, [role="button"]').filter(visible).slice(-40).map(describe),
        responses: nodes('[data-message-role], [data-message-author-role], [data-role="assistant"], [class*="assistant"], [class*="markdown"], [class*="prose"], [class*="response"], model-response').filter(visible).slice(-20).map(describe)
      });
    }
    if (action === 'halt') {
      // إيقاف حقيقي: ضغط زر «إيقاف التوليد» في الموقع كي لا تستمر الصفحة بالكتابة بعد طلب المستخدم.
      let stopBtn = find(C.stop);
      if (!stopBtn) {
        stopBtn = nodes('button, [role="button"]').find(function (b) {
          if (!visible(b) || isDisabled(b)) return false;
          const label = (b.getAttribute('aria-label') || b.title || b.innerText || '').trim();
          return /^(stop|stop generating|stop response|stop generation|cancel generating|إيقاف|توقف|إيقاف التوليد)\b/i.test(label);
        });
      }
      let clicked = false;
      if (stopBtn) {
        try {
          ['pointerdown', 'mousedown', 'pointerup', 'mouseup', 'click'].forEach(function (t) {
            stopBtn.dispatchEvent(new MouseEvent(t, {bubbles: true, cancelable: true, view: window}));
          });
          clicked = true;
        } catch (e) { try { stopBtn.click(); clicked = true; } catch (e2) {} }
      }
      delete window.__lionSessionRequest; clearPersisted();
      return result('halted', {clicked: clicked});
    }
    if (action === 'mirror_tick') {
      // LION-LIVE-1: مراقب DOM يرفع عدّاداً عند أي تغيير؛ المضيف يلتقط المحادثة فور هدوء الصفحة.
      let m = window.__lionMirror;
      if (!m) {
        m = window.__lionMirror = {ver: 0, at: Date.now()};
        try {
          new MutationObserver(function () { m.ver++; m.at = Date.now(); })
            .observe(document.body || document.documentElement, {childList: true, subtree: true, characterData: true});
        } catch (e) {}
      }
      return result('mirror', {ver: m.ver, quiet: Date.now() - m.at, generating: genericStop() || !!find(C.stop)});
    }
    if (action === 'capture') {
      // عكس محادثة الصفحة كاملة إلى التطبيق: قراءة بلا كتابة ولا نقر ولا تغيير حالة.
      return result('captured', {turns: captureTurns(), generating: genericStop() || !!find(C.stop)});
    }
    function looksLikeLogin() {
      const title = (document.title || '').toLowerCase();
      if (/sign in|log in|login|تسجيل الدخول|connexion|anmelden/.test(title)) return true;
      if (location.pathname && /\/(login|signin|sign-in|log-in|auth|accounts)\b/i.test(location.pathname)) return true;
      // صفحة Gemini العامة (بلا دردشة): رابط «Sign in» ظاهر ولا حقل كتابة.
      if (location.hostname === 'gemini.google.com' && !findInput() &&
          nodes('a[href*="accounts.google.com"]').some(visible)) return true;
      return !!find('input[type="password"]');
    }
    const input = findInput();
    function needsInput() {
      const why = challengeKind();
      if (!why && !input && ensureChatMode()) return result('loading', {diag: 'chat-mode'});
      return result('needs_input', {diag: why || (looksLikeLogin() ? 'login' : 'no-input')});
    }
    if (action === 'probe') {
      if (find(C.stop)) return result('site_busy');
      if (!input && challengeKind()) return needsInput();
      if (looksLikeLogin()) return needsInput();
      if (!input) return needsInput();
            if (input.disabled || input.readOnly || input.getAttribute('aria-disabled') === 'true') return result('input_disabled');
      return result('ready', {turns: answers().length});
    }
    // مراقب مستقل عن أي طلب: يعكس ما يظهر في الصفحة حتى لو كتب المستخدم فيها بنفسه.
    if (action === 'turns') {
      return result('turns', {turns: visibleTurns(8)});
    }
    if (action === 'attach') {
      // إرفاق الصور/الملفات: (1) حقل input[type=file] (حتى المخفي) عبر DataTransfer، (2) لصق في المحرر.
      if (!filesData.length) return result('attached');
      if (document.visibilityState === 'hidden') return result('page_hidden');
      if (!input) return result('needs_input');
      let dt = null;
      try {
        dt = new DataTransfer();
        filesData.forEach(function (f) { dt.items.add(toFile(f)); });
      } catch (e) { return result('attach_failed', {error: 'datatransfer'}); }
      const wantsImage = filesData.every(function (f) { return /^image\//i.test(f.type || ''); });
      const inputs = nodes("input[type='file']").filter(function (i) { return !i.disabled; });
      const fits = function (i) {
        const a = (i.accept || '').toLowerCase();
        if (!a) return true;
        if (wantsImage) return /image|png|jpe?g|webp|\*\/\*|\.(png|jpg|jpeg|webp)/.test(a);
        return true;
      };
      const target = inputs.find(fits) || null;
      if (target) {
        try {
          target.files = dt.files;
          target.dispatchEvent(new Event('input', {bubbles: true}));
          target.dispatchEvent(new Event('change', {bubbles: true}));
          if (target.files && target.files.length) return result('attached', {via: 'input'});
        } catch (e) {}
      }
      try {
        input.focus({preventScroll: true});
        input.dispatchEvent(new ClipboardEvent('paste', {clipboardData: dt, bubbles: true, cancelable: true}));
        return result('attached', {via: 'paste'});
      } catch (e) {}
      return result('attach_failed', {error: 'no-path'});
    }
    if (action === 'attach_wait') {
      return result(uploading() || genericBusy() ? 'attach_busy' : 'attach_ready');
    }
    let state = window.__lionSessionRequest;
    if (action === 'prepare') {
      if (looksLikeLogin()) return needsInput();
      if (!input) return needsInput();
      if (state && state.token === token) return result(state.sent ? 'sent' : state.clicked ? 'clicked' : 'prepared');
      if (find(C.stop)) return result('site_busy');
      // A hidden document cannot focus or register edits (just re-attached WebView): let the host wake it and retry.
      if (document.visibilityState === 'hidden') return result('page_hidden');
      // App Send owns the composer: leftover test drafts and previous unsent
      // prompts must be replaced, otherwise the message never leaves the app.
      const wanted = expectedText();
      const current = inputText(input);
      const old = answers();
      state = {token: token, baseline: old, baselineText: old.map(answerText), sent: false, clicked: false, clickedAt: 0, sawStop: false,
        last: '', changed: Date.now(), clicks: 0, before: pageText(input), tapped: false,
        baselineErr: C.error ? nodes(C.error).slice() : [],
        mediaBase: C.media ? mediaItems().map(function (m) { return m.key; }) : []};
      window.__lionSessionRequest = state;
      persistState(state);
      if (!sameText(current, wanted)) {
        writeInput(input, prompt);
        if (!sameText(inputText(input), wanted)) {
          delete window.__lionSessionRequest;
          const got = inputText(input);
          let at = 0;
          while (at < got.length && at < wanted.length && got.charCodeAt(at) === wanted.charCodeAt(at)) at++;
          return result('input_rejected', {focused: document.activeElement === input, editable: input.isContentEditable === true,
            diag: 'want=' + wanted.length + ' got=' + got.length + ' diffAt=' + at + ' docFocus=' + document.hasFocus() +
              ' gotTail=' + JSON.stringify(got.slice(-24))});
        }
      }
      // التطبيق يقود الصفحة: نفقد حقل الإدخال تركيزه بعد كتابة النص كي لا يفتح
      // تركيز الموقع لوحة مفاتيح أندرويد بلا لمسة من المستخدم.
      if (!interactive) { try { input.blur(); } catch (e) {} }
      return result('prepared', rectOf(input));
    }
    if (!state || state.token !== token) {
      const saved = restoreState();
      if (!saved) return result('lost');
      state = window.__lionSessionRequest = saved;
    }
    if (action === 'cancel') {
      // No automatic clicks on cancellation: stop locally, don't risk another send.
      delete window.__lionSessionRequest; clearPersisted();
      return result('cancelled');
    }
    if (action === 'locate') {
      if (state.sent) return result('sent');
      if (state.clicked) return result('located', state.tap || {});
      if (find(C.stop)) return result('site_busy');
      if (!input || !sameText(inputText(input), expectedText())) return result(input && inputText(input) ? 'draft_changed' : 'input_rejected');
      const button = findSend();
      if (!button) return result('needs_send');
      const tap = rectOf(button);
      if (!(tap.w > 0 && tap.h > 0)) return result('needs_send');
      state.clicked = true; state.clickedAt = Date.now(); state.clicks++; state.tap = tap; state.tapped = true;
      persistState(state);
      return result('located', tap);
    }
    if (action === 'enter') {
      if (state.sent) return result('sent');
      if (state.clicked && !state.fromEnter) return result(state.tapped ? 'located' : 'clicked');
      if (find(C.stop)) return result('site_busy');
      if (!input || !sameText(inputText(input), expectedText())) return result(input && inputText(input) ? 'draft_changed' : 'input_rejected');
      state.clicked = true; state.clickedAt = Date.now(); state.clicks++; state.fromEnter = true;
      persistState(state);
      pressEnter(input);
      return result('entered');
    }
    if (action === 'submit') {
      if (state.sent) return result('sent');
      if (state.clicked) return result(state.tapped ? 'located' : (state.fromEnter ? 'entered' : 'clicked'));
      if (find(C.stop)) return result('site_busy');
      if (!input || !sameText(inputText(input), expectedText())) return result(input && inputText(input) ? 'draft_changed' : 'input_rejected');
      const button = findSend();
      if (!button || button.disabled || button.getAttribute('aria-disabled') === 'true') return result('needs_send');
      state.clicked = true; state.clickedAt = Date.now(); state.clicks++;
      persistState(state);
      button.click(); // Click is not delivery acknowledgement. Never click this token twice.
      return result('clicked');
    }
    if (action === 'poll') {
      if (!state.clicked) return result('not_sent');
      if (C.media) return mediaPoll(state);
      const list = answers();
      const pick = newestUnseen(list, state.baselineText);
      const last = pick.node;
      let value = pick.value;
      let isNew = !!value;
      const fb = fallbackState(state, input);
      let viaFallback = false;
      const explicitStop = !!find(C.stop);
      if (explicitStop) state.sawStop = true;
      const busyNow = genericBusy();
      if (busyNow) state.sawStop = true;
      const stopping = explicitStop || busyNow || (state.sent && genericStop());
      const info = 'a=' + list.length + ' new=' + (isNew ? 1 : 0) + ' shown=' + (fb.shown ? 1 : 0) +
        ' stop=' + (stopping ? 1 : 0) + ' len=' + (value || '').length;
      // LION-TAP-1: جواب البث الشبكي للموقع (إن وُجد) أدق من قراءة الصفحة ويحدد الاكتمال بنهاية البث.
      if (C.tap === true) {
        let tp = null;
        try { tp = tapPick(state); } catch (e) { tp = null; }
        if (tp) {
          if (!state.sent) { state.sent = true; persistState(state); }
          const tinfo = info + ' tap=' + tp.diag;
          if (tp.error && !tp.text) return result('site_error', {text: tp.error, diag: tinfo});
          if (tp.text) {
            if (tp.text !== state.last) { state.last = tp.text; state.changed = Date.now(); }
            const tdone = tp.done && Date.now() - state.changed >= 350;
            return result(tdone ? 'complete' : 'streaming',
              {text: tp.text, generating: !tp.done, observedStop: true, viaFallback: false, diag: tinfo});
          }
          if (!tp.done) return result('sent', {generating: true, diag: tinfo});
        }
      }
      if (C.error) {
        // The site answered with its own error message instead of a reply: surface it, don't treat it as an answer.
        const errs = nodes(C.error).filter(function (n) { return visible(n) && state.baselineErr.indexOf(n) === -1; })
          .map(text).filter(Boolean);
        if (errs.length && !(isNew && value)) return result('site_error', {text: errs[errs.length - 1].slice(0, 400), diag: info});
      }
      if (!state.sent) {
        // Delivery proof: a genuinely new assistant text, a stop control this click
        // started, or our prompt posted in the page after the composer cleared.
        // Leftover page chrome matching the prompt is not acknowledgement.
        if ((isNew && value) || explicitStop || postedInPage(input)) {
          state.sent = true; persistState(state);
        } else {
          // النقر الأصلي لم يُرسل (الحقل ما زال يحمل نصنا حرفياً = لم يُسلَّم شيء بعد): جرّب بدائل
          // آمنة بالترتيب، واحدة كل ~4 ثوانٍ: نقر JS على زر الإرسال (يدعم إرسال/Send/Submit بأي لغة)، ثم Enter.
          // الشرط على بقاء النص في الحقل يمنع أي إرسال مكرر.
          state.retries = state.retries || 0;
          const stuck = input && inputText(input) && sameText(inputText(input), expectedText());
          if (stuck && state.retries < 2 && Date.now() - state.clickedAt <= 45000 && Date.now() - (state.retryAt || state.clickedAt) > 4000) {
            state.retries++; state.retryAt = Date.now();
            if (state.retries === 1) {
              const b = findSend();
              if (b) { try { b.click(); } catch (e) {} } else { pressEnter(input); }
            } else {
              pressEnter(input);
            }
            return result('awaiting_ack', {diag: info + ' retry=' + state.retries});
          }
          return result(Date.now() - state.clickedAt > 45000 ? 'send_unconfirmed' : 'awaiting_ack', {diag: info});
        }
      }
      if (C.fallback !== false && (!isNew || !value) && fb.shown && fb.answer && state.baselineText.indexOf(fb.answer) === -1) {
        value = fb.answer;
        isNew = true;
        viaFallback = true;
      }
      if (!isNew || !value) return result(stopping ? 'sent' : 'waiting', {generating: stopping, diag: info});
      if (value !== state.last) { state.last = value; state.changed = Date.now(); }
      const completeInside = !viaFallback && !!last && !!last.querySelector(C.complete);
      const parent = !viaFallback && last ? last.parentElement : null;
      const completeNearby = !!parent && nodes(C.complete, parent).some(visible) &&
        nodes(C.answer, parent).length <= 1;
      const age = Date.now() - state.changed;
      const settle = Number(C.settleMs) > 0 ? Number(C.settleMs) : 2000;
      // Return to the app as soon as a NEW answer stops growing. Copy/stop is
      // enough after 0.7s; otherwise 2s of stillness. Never wait 5s+ on a finished reply.
      const completed = !stopping && value.length > 0 && (
        (age >= 700 && (state.sawStop || completeInside || completeNearby)) ||
        age >= settle
      );
      // LION-HEARTBEAT-1: علامة «الصفحة تولّد الآن» في البث أيضاً: مؤشرات التوليد قد تكون ظاهرة
      // والنص ساكن لحظة (تفكير/بحث/استدعاء أدوات داخل الصفحة) — التطبيق يمدّ المهلة بدل القطع.
      return result(completed ? 'complete' : 'streaming',
        {text: value, generating: stopping, observedStop: state.sawStop, viaFallback: viaFallback, diag: info});
    }
    return result('unknown_action');
  } catch (e) { return result('selector_error', {error: String(e.message || e).slice(0, 160)}); }
})();
