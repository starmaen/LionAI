const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const {JSDOM} = require('jsdom');
const source = fs.readFileSync(require('node:path').join(__dirname, '../app/src/main/assets/web-session.js'), 'utf8');
function page(url = 'https://claude.ai/') {
  const dom = new JSDOM('<textarea id="input"></textarea><button id="send">send</button><main id="messages"></main>',
    {url, runScripts: 'outside-only', pretendToBeVisual: true});
  const w = dom.window;
  w.HTMLElement.prototype.getClientRects = function() { return this.hidden ? [] : [{}]; };
  let clock = 1000, clicks = 0;
  w.Date.now = () => clock;
  w.document.querySelector('#send').onclick = () => { clicks++; w.document.querySelector('#input').value = ''; };
  const config = {id:'claude_web', hosts:['claude.ai'],input:'#input',send:'#send',answer:'.assistant',stop:'.stop',complete:'.copy'};
  function run(action, prompt='hello', token='token1') {
    return JSON.parse(w.eval(source.replace('__LION_CONFIG__', JSON.stringify(config))
      .replace('__LION_TOKEN__', JSON.stringify(token)).replace('__LION_ACTION__', JSON.stringify(action))
      .replace('__LION_FILES__', '[]').replace('__LION_PROMPT__', JSON.stringify(prompt)).replace('__LION_INTERACTIVE__', 'false')));
  }
  function answer(value, copy = false) {
    const n = w.document.createElement('article'); n.className='assistant'; n.textContent=value;
    if(copy) {const b=w.document.createElement('button');b.className='copy';n.append(b);}
    w.document.querySelector('#messages').append(n); return n;
  }
  return {w,config,run,answer,clicks:()=>clicks,advance:(n)=>clock+=n, close:()=>dom.window.close()};
}
function withPage(fn, url) {const p=page(url);try{fn(p);}finally{p.close();}}

test('prepares text, emits one click, and never repeats a sent token',()=>withPage(p=>{
  assert.equal(p.run('probe').status,'ready');
  assert.equal(p.run('prepare').status,'prepared');
  assert.equal(p.w.document.querySelector('#input').value,'hello');
  assert.equal(p.run('prepare').status,'prepared');
  assert.equal(p.run('submit').status,'clicked');
  assert.equal(p.run('submit').status,'clicked');
  assert.equal(p.clicks(),1);
}));
test('requires a new assistant response and stable completion evidence',()=>withPage(p=>{
  p.answer('old reply',true);
  p.run('prepare');p.run('submit');p.advance(5000);
  assert.equal(p.run('poll').status,'awaiting_ack');
  const n=p.answer('new reply',true);
  assert.equal(p.run('poll').status,'streaming');
  p.advance(3100);
  assert.equal(p.run('poll').status,'complete');
  assert.equal(p.run('poll').text,'new reply');
}));
test('stable text without generating becomes a completed answer',()=>withPage(p=>{
  p.run('prepare');p.run('submit');p.answer('partial');p.run('poll');
  p.advance(5100);
  const done = p.run('poll');
  assert.equal(done.status,'complete');
  assert.equal(done.text,'partial');
}));
test('observes generating indicator and waits until it stops',()=>withPage(p=>{
  p.run('prepare');p.run('submit');p.answer('result');
  const stop=p.w.document.createElement('button');stop.className='stop';p.w.document.body.append(stop);
  p.run('poll');p.advance(5000);assert.equal(p.run('poll').status,'streaming');
  stop.remove();assert.equal(p.run('poll').status,'complete');
}));
test('replaces a leftover composer draft so app Send can post',()=>withPage(p=>{
  p.w.document.querySelector('#input').value='LionAI conversation context. leftover test';
  assert.equal(p.run('prepare').status,'prepared');
  assert.equal(p.w.document.querySelector('#input').value,'hello');
  assert.equal(p.run('submit').status,'clicked');
  assert.equal(p.clicks(),1);
}));
test('composer already holding the prompt is prepared without rewriting',()=>withPage(p=>{
  p.w.document.querySelector('#input').value='hello';
  assert.equal(p.run('prepare').status,'prepared');
  assert.equal(p.w.document.querySelector('#input').value,'hello');
}));
test('detects changed drafts and disabled or missing send buttons',()=>withPage(p=>{
  p.run('prepare');const b=p.w.document.querySelector('#send');b.disabled=true;
  assert.equal(p.run('submit').status,'needs_send');b.disabled=false;
  p.w.document.querySelector('#input').value='changed';
  assert.equal(p.run('submit').status,'draft_changed');assert.equal(p.clicks(),0);
}));
test('refuses hostile origins before interacting with DOM',()=>withPage(p=>{
  assert.equal(p.run('prepare').status,'origin');assert.equal(p.clicks(),0);
},'https://claude.ai.evil.example/'));
test('rejects a stale token and a lost page request',()=>withPage(p=>{
  p.run('prepare');p.run('submit');
  assert.equal(p.run('poll','hello','wrong').status,'lost');
  p.run('cancel');assert.equal(p.run('poll').status,'lost');
}));
test('invalid CSS is reported rather than silently capturing body',()=>withPage(p=>{
  p.config.input='[';assert.equal(p.run('prepare').status,'selector_error');
}));
test('JSON escaping preserves adversarial text without executing it',()=>withPage(p=>{
  const text='"; window.hacked=true; //\n</script> مرحبا';
  assert.equal(p.run('prepare',text).status,'prepared');
  assert.equal(p.w.document.querySelector('#input').value,text);
  assert.equal(p.w.hacked,undefined);
}));
test('a real additional turn with new text completes',()=>withPage(p=>{
  p.answer('تم',true);p.run('prepare');p.run('submit');p.answer('تم أيضاً',true);
  p.run('poll');p.advance(4000);assert.equal(p.run('poll').status,'complete');
}));
test('remounted old answers never count as a completed reply',()=>withPage(p=>{
  const old=p.answer('old reply',true);
  p.run('prepare');p.run('submit');
  old.remove();
  p.answer('old reply',true);
  p.advance(5100);
  assert.equal(p.run('poll').status,'awaiting_ack');
  assert.equal(p.w.document.querySelector('#input').value,'');
}));
test('preserves code fences and removes copy button text from returned answer',()=>withPage(p=>{
  p.run('prepare');p.run('submit');const n=p.answer('',true);
  n.innerHTML='<p>Code:</p><pre><code class="language-python">print(1)</code></pre><button class="copy">Copy code</button>';
  p.run('poll');p.advance(4000);const r=p.run('poll');
  assert.equal(r.status,'complete');assert.ok(r.text.includes('```python\nprint(1)\n```'));
  assert.ok(!r.text.includes('Copy code'));
}));
test('diagnostics collect structure without messages, input values, cookies or links',()=>withPage(p=>{
  p.w.document.querySelector('#input').value='private input';p.answer('private answer');
  p.w.document.cookie='secret=session-cookie';
  const raw=JSON.stringify(p.run('diagnose'));
  assert.ok(raw.includes('diagnostic'));assert.ok(raw.includes('textarea'));
  assert.ok(!raw.includes('private input'));assert.ok(!raw.includes('private answer'));
  assert.ok(!raw.includes('session-cookie'));assert.equal(p.clicks(),0);
}));
test('contenteditable editor is focused before editing and checked before submit',()=>withPage(p=>{
  const old=p.w.document.querySelector('#input');const editor=p.w.document.createElement('div');
  editor.id='input';editor.setAttribute('contenteditable','true');editor.tabIndex=0;
  Object.defineProperty(editor,'isContentEditable',{get:()=>true});old.replaceWith(editor);
  let edits=0;
  p.w.document.execCommand=(name,unused,value)=>{
    assert.equal(name,'insertText');assert.equal(p.w.document.activeElement,editor);
    editor.textContent=value;edits++;return true;
  };
  assert.equal(p.run('prepare','Arabic مرحبا\nsecond line').status,'prepared');
  assert.equal(editor.textContent,'Arabic مرحبا\nsecond line');
  assert.equal(p.run('submit','Arabic مرحبا\nsecond line').status,'clicked');
  assert.equal(edits,1);assert.equal(p.clicks(),1);
}));
test('editor claiming success but rejecting text is not considered prepared',()=>withPage(p=>{
  const old=p.w.document.querySelector('#input');const editor=p.w.document.createElement('div');
  editor.id='input';editor.tabIndex=0;Object.defineProperty(editor,'isContentEditable',{get:()=>true});old.replaceWith(editor);
  p.w.document.execCommand=()=>true;
  assert.equal(p.run('prepare').status,'input_rejected');assert.equal(p.clicks(),0);
}));
test('framework clearing inserted text is caught even if send button becomes disabled',()=>withPage(p=>{
  p.run('prepare');p.w.document.querySelector('#input').value='';p.w.document.querySelector('#send').disabled=true;
  assert.equal(p.run('submit').status,'input_rejected');assert.equal(p.clicks(),0);
}));
test('disabled and readonly textareas never pass readiness checks',()=>withPage(p=>{
  const input=p.w.document.querySelector('#input');input.disabled=true;
  assert.equal(p.run('probe').status,'input_disabled');input.disabled=false;input.readOnly=true;
  assert.equal(p.run('probe').status,'input_disabled');assert.equal(p.clicks(),0);
}));
test('click alone is not acknowledgement and never triggers another click',()=>withPage(p=>{
  p.w.document.querySelector('#send').onclick=()=>{};
  p.run('prepare');assert.equal(p.run('submit').status,'clicked');
  assert.equal(p.run('poll').status,'awaiting_ack');
  assert.equal(p.run('submit').status,'clicked');
  p.advance(46000);assert.equal(p.run('poll').status,'send_unconfirmed');
}));
test('busy site is rejected before overwriting the composer',()=>withPage(p=>{
  const b=p.w.document.createElement('button');b.className='stop';p.w.document.body.append(b);
  assert.equal(p.run('probe').status,'site_busy');assert.equal(p.run('prepare').status,'site_busy');
  assert.equal(p.w.document.querySelector('#input').value,'');assert.equal(p.clicks(),0);
}));
test('delivery is acknowledged when the site clears input and starts generating',()=>withPage(p=>{
  p.run('prepare');p.run('submit');
  assert.equal(p.run('poll').status,'awaiting_ack');
  const b=p.w.document.createElement('button');b.className='stop';p.w.document.body.append(b);
  assert.equal(p.run('poll').status,'sent');assert.equal(p.clicks(),1);
}));
test('diagnostics redact conversation titles stored in aria-label',()=>withPage(p=>{
  const b=p.w.document.createElement('button');b.setAttribute('aria-label','PRIVATE MESSAGE, model Max');p.w.document.body.append(b);
  const raw=JSON.stringify(p.run('diagnose'));assert.ok(!raw.includes('PRIVATE MESSAGE'));assert.ok(raw.includes('ariaLabelOmitted'));
}));
test('contenteditable empty block serializes as one empty line without changing DOM',()=>withPage(p=>{
  const old=p.w.document.querySelector('#input');const editor=p.w.document.createElement('div');
  editor.id='input';editor.tabIndex=0;Object.defineProperty(editor,'isContentEditable',{get:()=>true});old.replaceWith(editor);
  p.w.document.execCommand=()=>{editor.innerHTML='first<div>second</div><div><br></div><div>last</div>';return true;};
  const prompt='first\nsecond\n\nlast';
  assert.equal(p.run('prepare',prompt).status,'prepared');
  assert.equal(editor.innerHTML,'first<div>second</div><div><br></div><div>last</div>');
  assert.equal(p.run('submit',prompt).status,'clicked');
}));
test('origin mismatch reports only origin and not private query or path',()=>withPage(p=>{
  const r=p.run('diagnose');assert.equal(r.status,'origin');
  assert.equal(r.actualOrigin,'https://accounts.example.com');assert.ok(r.expectedHosts.includes('claude.ai'));
  const raw=JSON.stringify(r);assert.ok(!raw.includes('secret'));assert.ok(!raw.includes('/login'));
},'https://accounts.example.com/login?token=secret'));

test('new assistant reply acknowledges delivery even if site retains composer text',()=>withPage(p=>{
  p.w.document.querySelector('#send').onclick=()=>{};
  p.run('prepare');p.run('submit');
  assert.equal(p.run('poll').status,'awaiting_ack');
  p.answer('new reply',true);
  assert.equal(p.run('poll').status,'streaming');
  assert.equal(p.w.document.querySelector('#input').value,'hello');
  p.advance(3100);
  assert.equal(p.run('poll').status,'complete');
}));
test('cleared or missing editor alone never confirms delivery',()=>withPage(p=>{
  p.run('prepare');p.run('submit');
  assert.equal(p.w.document.querySelector('#input').value,'');
  assert.equal(p.run('poll').status,'awaiting_ack');
  p.w.document.querySelector('#input').remove();
  assert.equal(p.run('poll').status,'awaiting_ack');
  p.advance(46000);
  assert.equal(p.run('poll').status,'send_unconfirmed');
  assert.equal(p.clicks(),1);
}));
test('a five second stream pause without a stop button completes the captured answer',()=>withPage(p=>{
  p.run('prepare');p.run('submit');p.answer('partial text');
  assert.equal(p.run('poll').status,'streaming');
  p.advance(5100);
  const done = p.run('poll');
  assert.equal(done.status,'complete');
  assert.equal(done.text,'partial text');
}));

const FALLBACK_PROMPT = 'please answer this question about the capital';
test('fallback: reads the text the page added after our message when selectors miss',()=>withPage(p=>{
  p.config.answer = '.no-such-selector';
  p.run('prepare', FALLBACK_PROMPT); p.run('submit', FALLBACK_PROMPT);
  p.w.document.querySelector('#send').onclick = () => {};
  const box = p.w.document.querySelector('#messages');
  box.innerHTML = '<div class="u">' + FALLBACK_PROMPT + '</div><div class="x">The capital is Damascus.</div>';
  const first = p.run('poll', FALLBACK_PROMPT);
  assert.equal(first.status, 'streaming'); assert.equal(first.text, 'The capital is Damascus.');
  p.advance(1200); assert.equal(p.run('poll', FALLBACK_PROMPT).status, 'streaming');
  p.advance(1200); const done = p.run('poll', FALLBACK_PROMPT);
  assert.equal(done.status, 'complete'); assert.equal(done.text, 'The capital is Damascus.');
  assert.equal(done.viaFallback, true);
}));
test('fallback reads a reply placed before the user turn (newest-first DOM)',()=>withPage(p=>{
  p.config.answer = '.no-such-selector';
  p.config.newestFirst = true;
  p.run('prepare', FALLBACK_PROMPT); p.run('submit', FALLBACK_PROMPT);
  p.w.document.querySelector('#messages').innerHTML =
    '<div class="x">The capital is Damascus.</div><div class="u">' + FALLBACK_PROMPT + '</div>';
  const first = p.run('poll', FALLBACK_PROMPT);
  assert.equal(first.status, 'streaming');
  assert.equal(first.text, 'The capital is Damascus.');
  p.advance(2100);
  const done = p.run('poll', FALLBACK_PROMPT);
  assert.equal(done.status, 'complete');
  assert.equal(done.text, 'The capital is Damascus.');
}));
test('fallback never returns leftovers of the previous turn when the new reply is still short',()=>withPage(p=>{
  p.config.answer = '.no-such-selector';
  p.run('prepare', FALLBACK_PROMPT); p.run('submit', FALLBACK_PROMPT);
  // الدور السابق أُعيد رسمه (طويل) قبل رسالتنا؛ الرد الجديد ما زال قصيراً بعدها.
  p.w.document.querySelector('#messages').innerHTML =
    '<div class="x">Previous long reasoning and an older tool block that must not be returned.</div>' +
    '<div class="u">' + FALLBACK_PROMPT + '</div><div class="x">New</div>';
  const r = p.run('poll', FALLBACK_PROMPT);
  assert.equal(r.text, 'New');
}));
test('flex-col-reverse list returns the newest reply not the oldest',()=>withPage(p=>{
  const box = p.w.document.querySelector('#messages');
  const orig = p.w.getComputedStyle.bind(p.w);
  p.w.getComputedStyle = function(el) {
    if (el === box) return {flexDirection: 'column-reverse'};
    try { return orig(el); } catch (e) { return {flexDirection: 'column'}; }
  };
  const old = p.answer('old reply', true);
  box.insertBefore(old, box.firstChild);
  p.run('prepare'); p.run('submit');
  const fresh = p.w.document.createElement('article');
  fresh.className = 'assistant'; fresh.textContent = 'brand new reply';
  const copy = p.w.document.createElement('button'); copy.className = 'copy'; fresh.append(copy);
  box.insertBefore(fresh, box.firstChild);
  const first = p.run('poll');
  assert.equal(first.status, 'streaming');
  assert.equal(first.text, 'brand new reply');
  p.advance(800);
  const done = p.run('poll');
  assert.equal(done.status, 'complete');
  assert.equal(done.text, 'brand new reply');
}));
test('composer fallback finds textarea when site input selector misses',()=>withPage(p=>{
  p.config.input = '#no-such-input';
  assert.equal(p.run('probe').status, 'ready');
  assert.equal(p.run('prepare').status, 'prepared');
  assert.equal(p.w.document.querySelector('#input').value, 'hello');
}));
test('login page is not treated as a chat composer',()=>withPage(p=>{
  const pw = p.w.document.createElement('input'); pw.type = 'password'; p.w.document.body.append(pw);
  assert.equal(p.run('probe').status, 'needs_input');
  assert.equal(p.clicks(), 0);
  assert.equal(p.w.document.querySelector('#input').value, '');
}));
test('locate returns send coordinates without clicking',()=>withPage(p=>{
  p.w.HTMLElement.prototype.getBoundingClientRect = function() {
    return {x: 12, y: 40, width: 48, height: 32, top: 40, left: 12, bottom: 72, right: 60};
  };
  p.run('prepare');
  const r = p.run('locate');
  assert.equal(r.status, 'located');
  assert.equal(p.clicks(), 0);
  assert.ok(r.x > 0 && r.y > 0 && r.w > 0 && r.h > 0);
  assert.equal(p.run('locate').status, 'located');
  assert.equal(p.clicks(), 0);
}));
test('enter delivers without a matching send button',()=>withPage(p=>{
  p.run('prepare');
  p.w.document.querySelector('#send').remove();
  assert.equal(p.run('submit').status, 'needs_send');
  assert.equal(p.run('enter').status, 'entered');
  assert.equal(p.clicks(), 0);
  assert.equal(p.run('poll').status, 'awaiting_ack');
  p.answer('ok', true);
  assert.equal(p.run('poll').status, 'streaming');
}));
test('locate then poll still requires acknowledgement',()=>withPage(p=>{
  p.w.HTMLElement.prototype.getBoundingClientRect = function() {
    return {x: 8, y: 8, width: 20, height: 20, top: 8, left: 8, bottom: 28, right: 28};
  };
  p.run('prepare'); p.run('locate');
  assert.equal(p.run('poll').status, 'awaiting_ack');
  p.advance(46000);
  assert.equal(p.run('poll').status, 'send_unconfirmed');
  assert.equal(p.clicks(), 0);
}));
test('fallback never completes while a generic stop button is visible',()=>withPage(p=>{
  p.config.answer = '.no-such-selector';
  p.run('prepare', FALLBACK_PROMPT); p.run('submit', FALLBACK_PROMPT);
  p.w.document.querySelector('#messages').innerHTML = '<div>' + FALLBACK_PROMPT + '</div><div>partial answer</div>';
  assert.equal(p.run('poll', FALLBACK_PROMPT).status, 'streaming');
  const b = p.w.document.createElement('button'); b.setAttribute('aria-label', 'Stop generating'); b.textContent = 'Stop';
  p.w.document.body.append(b);
  p.advance(30000); assert.equal(p.run('poll', FALLBACK_PROMPT).status, 'streaming');
}));

test('generic busy indicator blocks premature completion; probe reports turn count',()=>withPage(p=>{
  p.answer('old', true);
  assert.equal(p.run('probe').turns, 1);
  p.run('prepare');p.run('submit');
  p.answer('thinking...');
  const busy=p.w.document.createElement('div');busy.setAttribute('aria-busy','true');p.w.document.body.append(busy);
  p.run('poll');p.advance(9000);
  assert.equal(p.run('poll').status,'streaming');
  busy.remove();p.advance(2100);
  assert.equal(p.run('poll').status,'complete');
}));
test('attach without files is a no-op and attach_wait reports ready',()=>withPage(p=>{
  assert.equal(p.run('attach').status,'attached');
  assert.equal(p.run('attach_wait').status,'attach_ready');
}));

// ===== صفحة على نمط DeepAI Chat: زر إرسال بلا تسمية، معطّل حتى حدث input، وEnter معطّل على الجوال =====
// نموذج من البنية الفعلية لـ deepai.org/chat (textarea#persistentChatbox + button#chatSubmitButton
// + ردّ في .outputBox داخل #convo + زر إيقاف #chatStopButton). المحددات العامة وحدها كانت تُخرس
// الجسر: لا اسم للزر تصل إليه، والصفحة تتجاهل Enter على الجوال، فيبقى النص في الحقل بلا إرسال.
function deepAiPage(config) {
  const html = [
    '<div id="convo"></div>',
    '<div class="persistent-compose-area">',
    '<button id="attachFileButton"><svg></svg></button>',
    '<button id="recordButton"><svg></svg></button>',
    '<textarea id="persistentChatbox" class="chatbox" placeholder="Message AI Chat..."></textarea>',
    '<div class="button-container"><div class="button-container-right">',
    '<button id="chatSubmitButton" type="button"><svg></svg></button>',
    '<button id="chatStopButton" type="button" style="display:none"><svg></svg></button>',
    '</div></div></div>',
    '<div id="loginModal" role="dialog" aria-modal="true"><form>',
    '<input id="email" type="email"><button id="loginSubmit" type="submit">Login</button></form></div>'
  ].join('');
  const dom = new JSDOM(html, {url: 'https://deepai.org/chat', runScripts: 'outside-only', pretendToBeVisual: true});
  const w = dom.window;
  const d = w.document;
  w.HTMLElement.prototype.getClientRects = function() { return this.hidden ? [] : [{}]; };
  w.HTMLElement.prototype.getBoundingClientRect = function() {
    const wide = this.tagName === 'TEXTAREA';
    const x = wide ? 16 : 300, y = wide ? 700 : 710;
    return {x, y, width: wide ? 300 : 41, height: 41, top: y, left: x, bottom: y + 41, right: x + (wide ? 300 : 41)};
  };
  let clock = 1000, clicks = 0, enterKeys = 0, sent = '', loginClicks = 0;
  w.Date.now = () => clock;
  const box = d.querySelector('#persistentChatbox');
  const submit = d.querySelector('#chatSubmitButton');
  const stop = d.querySelector('#chatStopButton');
  submit.disabled = true;                      // initEventDelegation: معطّل بلا نص
  box.addEventListener('input', () => { submit.disabled = !box.value.trim(); });
  box.addEventListener('keydown', (e) => {     // if (e.key==='Enter' && !e.shiftKey) { if (isMobileDevice) return; ... }
    if (e.key !== 'Enter') return;
    enterKeys++;
    if (w.__lionFakeMobile) return;
    if (!submit.disabled) submit.click();
  });
  submit.addEventListener('click', () => {
    clicks++;
    if (submit.disabled) return;
    sent = box.value;
    box.value = '';
    const user = d.createElement('div');
    user.className = 'chatbox-wrapper';
    const echo = d.createElement('textarea');
    echo.className = 'chatbox';
    echo.value = sent;
    user.append(echo);
    d.querySelector('#convo').append(user);
    submit.style.display = 'none';
    stop.style.display = 'block';
  });
  d.querySelector('#loginSubmit').addEventListener('click', () => { loginClicks++; });
  w.__lionFakeMobile = true;
  function answer(text) {
    const out = d.createElement('div');
    out.className = 'outputBox';
    const copy = d.createElement('button');
    copy.className = 'copytextButton';
    out.innerHTML = '<div class="markdownContainer">' + text + '</div>';
    out.append(copy);
    d.querySelector('#convo').append(out);
    submit.style.display = 'block';
    stop.style.display = 'none';
    return out;
  }
  function run(action, prompt = 'مرحبا', token = 'deepai1') {
    return JSON.parse(w.eval(source.replace('__LION_CONFIG__', JSON.stringify(config || {}))
      .replace('__LION_TOKEN__', JSON.stringify(token)).replace('__LION_ACTION__', JSON.stringify(action))
      .replace('__LION_FILES__', '[]').replace('__LION_PROMPT__', JSON.stringify(prompt)).replace('__LION_INTERACTIVE__', 'false')));
  }
  return {w, d, box, submit, stop, run, answer, clicks: () => clicks, sent: () => sent,
    enterKeys: () => enterKeys, loginClicks: () => loginClicks, advance: (n) => clock += n, close: () => w.close()};
}

const GENERIC_CONFIG = {
  id: 'web_example', hosts: ['deepai.org'],
  input: "textarea, [contenteditable='true']",
  send: "button[data-testid='send-button'], button[aria-label='Send'], button[type='submit']",
  answer: "[data-message-role='assistant'], [data-testid='assistant-message']",
  stop: "button[aria-label='Stop']", complete: "button[aria-label*='Copy']"
};
const DEEPAI_CONFIG = {
  id: 'deepai_web', hosts: ['deepai.org'],
  input: "#persistentChatbox", send: "#chatSubmitButton", stop: "#chatStopButton",
  answer: ".outputBox", complete: ".copytextButton", error: "#errorpopup", settleMs: 3500
};

test('DeepAI-style page: generic selectors still find the named send button', () => {
  const p = deepAiPage(GENERIC_CONFIG);
  try {
    assert.equal(p.run('probe').status, 'ready');
    assert.equal(p.run('prepare').status, 'prepared');
    assert.equal(p.box.value, 'مرحبا');
    assert.equal(p.submit.disabled, false, 'writing the text must enable the site send button');
    // locate يعيد إحداثيات الزر للمسٍ حقيقي؛ submit يظل يراه «محدَّداً» فلا ينقر مرتين.
    // مسار اللمسة الحقيقية: locate يعيد إحداثيات الزر بلا نقر، ثم poll ينتظر الإقرار.
    assert.equal(p.run('locate').status, 'located');
    assert.equal(p.clicks(), 0);
    assert.equal(p.run('poll').status, 'awaiting_ack');
    // ومسار النقر على الزر نفسه (submit) يعمل كذلك لما تُستنفد اللمسة: الزر مُكتشَف.
    p.d.querySelector('#convo').innerHTML = '';
    delete p.w.__lionSessionRequest;
    assert.equal(p.run('prepare', 'مرحبا', 'deepai2').status, 'prepared');
    assert.equal(p.run('submit', 'مرحبا', 'deepai2').status, 'clicked');
    assert.equal(p.clicks(), 1);
    assert.equal(p.sent(), 'مرحبا', 'the page received the message through its own send control');
    assert.equal(p.enterKeys(), 0, 'no Enter-only fallback: the page ignores Enter on mobile');
    // بلا محددات تعرف هذه الصفحة (محررها و فقاعتها نصّيان متشابهان) لا دليل تسليم بعد النقر:
    // هذا بالضبط ما يعالجه الكشف التلقائي للمحددات عند الإضافة اليدوية — انظر الاختبار التالي.
    assert.equal(p.run('poll', 'مرحبا', 'deepai2').status, 'awaiting_ack');
  } finally { p.close(); }
});

test('DeepAI-style page: site send button is not hijacked by the sign-in modal', () => {
  const p = deepAiPage(GENERIC_CONFIG);
  try {
    p.run('prepare');
    assert.equal(p.submit.disabled, false);
    // زر «Login» داخل dialog: محدد عام (button[type=submit]) يصيبه، لكن النوافذ مستثناة.
    p.d.querySelector('#chatSubmitButton').style.display = 'none';
    p.run('submit');
    assert.equal(p.loginClicks(), 0, 'the sign-in button must never be pressed as a send button');
    assert.equal(p.sent(), '', 'nothing was sent while only the modal button was available');
  } finally { p.close(); }
});

test('DeepAI-style page: named selectors from the site spec send and read the reply', () => {
  const p = deepAiPage(DEEPAI_CONFIG);
  try {
    assert.equal(p.run('prepare').status, 'prepared');
    assert.equal(p.run('submit').status, 'clicked');
    assert.equal(p.clicks(), 1);
    assert.equal(p.run('poll').status, 'sent');
    p.answer('ردّ من DeepAI');
    assert.equal(p.run('poll').status, 'streaming');
    p.advance(1200);
    const done = p.run('poll');
    assert.equal(done.status, 'complete');
    assert.equal(done.text, 'ردّ من DeepAI');
  } finally { p.close(); }
});

function image(w, src, size = 512) {
  const img = w.document.createElement('img');
  img.src = src;
  Object.defineProperty(img, 'naturalWidth', {value: size});
  Object.defineProperty(img, 'naturalHeight', {value: size});
  w.document.querySelector('#messages').append(img);
}
test('media page returns only new large images once they stay unchanged', () => withPage(p => {
  p.config.media = 'image';
  p.config.settleMs = 8000;
  image(p.w, 'https://claude.ai/old.png');
  p.run('prepare');
  p.run('submit');
  assert.equal(p.run('poll').status, 'waiting');
  image(p.w, 'https://claude.ai/icon.png', 64);
  image(p.w, 'https://claude.ai/new.png');
  assert.equal(p.run('poll').status, 'waiting');
  p.advance(9000);
  const done = p.run('poll');
  assert.equal(done.status, 'complete');
  assert.equal(done.text, '__LION_MEDIA__[{"kind":"image","url":"https://claude.ai/new.png"}]');
  assert.equal(p.clicks(), 1);
}));
test('media page presses a Generate button when the site selector does not match', () => withPage(p => {
  p.config.media = 'video';
  p.config.send = '.missing';
  const button = p.w.document.querySelector('#send');
  button.textContent = 'Generate';
  p.run('prepare');
  assert.equal(p.run('submit').status, 'clicked');
  assert.equal(p.clicks(), 1);
}));
