// 웹의 건의·문의 시험 (3.13.0, Playwright): 회원이 글과 사진을 보내고, 답을 보고, 덧붙이는 화면과 운영 화면의 탭.
// 들어가는 곳 셋(이용권 화면·계정 창·바닥글)과 뒤로 가기, 쓰던 글(새 글·덧붙이던 글·로그아웃), 사진 줄이기(긴 캡처·방향·투명·읽을 수 없는 것)·붙여넣기·안 올라간 사진만 다시·답만 끊긴 사진, 보내는 중에 닫았다 열기,
// 소식이 와도 쓰던 칸 그대로, 새 답의 점, 정지, 폰 폭.
// 운영 탭: 새 문의의 알림과 (n), 쓰던 답(새 문의·다른 운영자의 답·다른 탭·로그아웃), 답 → 처리중 → 처리완료 → 되돌리기, 기각하면서 막기, 기각을 그만두기, 못 고르는 것, 늦은 처리, 회원 창·사진, 폰 폭.
// 먼저 띄울 것: 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=allowlist, allowPrivateTargets=true,
// admins=50776f19-f0ac-31b6-a819-3ca65b299bb5 = 시험 닉네임 WebAdmin — 답하고 정지하는 운영자)
// 실행: node web-feedback-test.js <스크린샷 폴더>   → 끝줄 `RESULT feedback n/n`. 아이폰 사파리의 엔진으로: ENGINE=webkit (먼저 npx playwright install webkit)
const ENGINE = process.env.ENGINE || 'chromium';
const engine = require('playwright')[ENGINE];
const fs = require('fs');
const S = process.argv[2];
const BASE = 'http://127.0.0.1:18787/';
const PHONE = { viewport: { width: 360, height: 640 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true };
const DESKTOP = { viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1 };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
let refs = 0;

/** JPEG 에 "오른쪽으로 90도 돌려 보여 달라"(EXIF 방향 6)를 적는다 — 폰으로 세워 찍은 사진의 모양 */
function turned(jpg) {
  const body = Buffer.concat([Buffer.from('Exif\0\0', 'latin1'), Buffer.from('4d4d002a00000008' + '0001' + '0112000300000001' + '00060000' + '00000000', 'hex')]);
  const head = Buffer.from([0xff, 0xe1, 0, 0]);
  head.writeUInt16BE(body.length + 2, 2);
  return Buffer.concat([jpg.subarray(0, 2), head, body, jpg.subarray(2)]);
}

(async () => {
  fs.mkdirSync(S + '/shots', { recursive: true });
  const browser = await engine.launch();
  const results = [];
  const problems = [];
  const check = (name, pass) => { results.push([name, !!pass]); console.log((pass ? '  통과  ' : '  실패  ') + name); };
  const note = (...a) => console.log('        ', ...a.map((x) => (typeof x === 'string' ? x : JSON.stringify(x))));
  const papi = (pg, method, p, body) => pg.evaluate(([method, p, body]) => fetch('/api/' + p, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })
    .then(async (r) => ({ status: r.status, json: await r.json().catch(() => null) })), [method, p, body]);
  const until = (pg, fn, arg, ms = 5000) => pg.waitForFunction(fn, arg, { timeout: ms }).then(() => true, () => false);
  const shot = async (pg, name) => { await pg.evaluate(() => { document.getElementById('toast').hidden = true; }); await sleep(200); await pg.screenshot({ path: `${S}/shots/feedback-${name}.png` }); };

  let people = 0;
  /** 새 브라우저 창에서 [name] 으로 로그인한 본 화면. 창마다 인터넷 주소가 다르다 — 서버는 주소 하나에서 1분에 600번까지만 받는다 */
  async function open(name, device, ctx) {
    ctx = ctx || await browser.newContext({ locale: 'ko-KR', colorScheme: 'dark', extraHTTPHeaders: { 'X-Forwarded-For': '10.0.0.' + ++people }, ...(ENGINE === 'chromium' ? { permissions: ['clipboard-read', 'clipboard-write'] } : {}), ...device });
    const pg = await ctx.newPage();
    pg.setDefaultTimeout(8000);
    pg.on('pageerror', (e) => problems.push(name + ' pageerror: ' + e.message));
    pg.on('response', (r) => { if (r.status() === 429) problems.push(name + ' 429: ' + r.request().method() + ' ' + r.url()); });
    // (Failed to load resource = 시험에서 일부러 끊거나 거절한 것, stylesheet = 사파리의 엔진에서 화면 사진을 찍을 때 도구가 넣는 것)
    pg.on('console', (m) => { if (m.type() === 'error' && !/^Failed to load resource|^Refused to apply a stylesheet|access control checks/.test(m.text())) problems.push(name + ' console: ' + m.text()); });
    await signIn(pg, name);
    return pg;
  }
  async function signIn(pg, name) {
    await pg.goto(BASE);
    await pg.waitForSelector('#login:not([hidden])');
    await papi(pg, 'POST', 'login/dev', { name });
    await papi(pg, 'POST', 'terms', { version: 2, age: 'adult' });
    await papi(pg, 'POST', 'settings', { seenNotes: (await papi(pg, 'GET', 'info')).json.version });
    await main(pg);
  }
  async function main(pg) {
    await pg.goto(BASE);
    await pg.waitForSelector('#main:not([hidden])').catch(async (e) => { throw new Error('본 화면이 안 열림: ' + await pg.textContent('#login') + e.message); });
  }
  const idOf = async (pg) => (await papi(pg, 'GET', 'me')).json.member.id;
  const seen = (pg, sel) => pg.evaluate((sel) => [...document.querySelectorAll(sel)].some((e) => e.getClientRects().length > 0), sel);
  /** 보이는 큰 화면이 [want](feedback · license-pane · admin · layout)이 되고, 방문 기록의 맨 위 겹도 그것이 될 때까지 (겹은 화면이 바뀐 바로 다음 차례에 적힌다) */
  const settled = (pg, want) => until(pg, (want) => {
    const see = (sel) => { const e = document.querySelector(sel); return !!e && e.getClientRects().length > 0; };
    const now = ['#feedback', '#license-pane', '#admin', '.layout', '#dialog'].filter(see).map((x) => x.slice(1)).join('+');
    const top = ((history.state && history.state.back) || []).slice(-1)[0];
    return now === want && top === (['feedback', 'admin'].includes(want) ? want : undefined);
  }, want, 3000);
  const account = async (pg) => { await pg.click('#btn-account'); await pg.waitForSelector('#dialog .fb-open'); };
  /** 위 줄의 단추로 건의·문의 화면을 연다 */
  const visit = async (pg) => { await pg.click('#btn-feedback'); await pg.waitForSelector('#fb-list', { state: 'attached' }); await until(pg, () => !document.querySelector('#fb-list .loading')); };
  const form = (pg) => pg.evaluate(() => ({ text: document.getElementById('fb-text').value, kind: (document.querySelector('#fb-kinds .on') || { dataset: {} }).dataset.kind, pics: document.querySelectorAll('#fb-pics .fb-thumb').length }));
  const items = (pg) => pg.evaluate(() => [...document.querySelectorAll('#fb-list .fb-item')].map((e) => ({ id: e.dataset.id, head: e.querySelector('.fb-head').textContent })));
  const head = (pg, id) => pg.click(`#fb-list .fb-item[data-id="${id}"] .fb-head`);
  const addBox = (id) => `#fb-list .fb-item[data-id="${id}"] .fb-add`;
  /** 그 건의 안 올라간 사진 줄이 사라질 때까지 (사진이 모두 올라갔다) */
  const uploaded = (pg, id, ms = 10000) => until(pg, (id) => !document.querySelector(`.fb-item[data-id="${id}"] .fb-up:not([hidden])`), id, ms);
  /** 다음에 보내는 [path] 하나를 붙잡아 둔다 → 페이지의 letGo() 로 보낸다 */
  const hold = (pg, path) => pg.evaluate((path) => {
    const real = window.fetch;
    window.fetch = async (url, o) => {
      if (url !== '/api/' + path || o.method !== 'POST') return real(url, o);
      window.fetch = real;
      await new Promise((go) => { window.letGo = go; });
      return real(url, o);
    };
  }, path);
  const signOut = async (pg) => { await account(pg); await pg.click('#dialog .actions button:text-is("로그아웃")'); await pg.waitForSelector('#login:not([hidden])'); };
  const send = async (pg) => { const n = (await items(pg)).length; await pg.click('#fb-send'); await until(pg, (n) => document.querySelectorAll('#fb-list .fb-item').length === n + 1, n); return (await items(pg))[0].id; };
  /** 시험 그림: 왼쪽 반은 빨강, 오른쪽 반은 파랑. clear = 오른쪽 반이 투명한 PNG */
  const picture = async (pg, w, h, clear) => Buffer.from(await pg.evaluate(([w, h, clear]) => {
    const c = document.createElement('canvas');
    c.width = w; c.height = h;
    const g = c.getContext('2d');
    g.fillStyle = '#d02020'; g.fillRect(0, 0, w / 2, h);
    if (!clear) { g.fillStyle = '#2020d0'; g.fillRect(w / 2, 0, w / 2, h); }
    return c.toDataURL(clear ? 'image/png' : 'image/jpeg', 0.9).split(',')[1];
  }, [w, h, clear]), 'base64');
  const file = (name, buffer, mimeType = 'image/jpeg') => ({ name, mimeType, buffer });
  const attach = (pg, ...files) => pg.setInputFiles('#fb-file', files);
  const thumbs = (pg, n) => until(pg, (n) => document.querySelectorAll('#fb-pics .fb-thumb').length === n && !document.getElementById('fb-pick').disabled, n, 15000);
  /** 서버에 들어 있는 사진의 크기와 몇 군데의 색 */
  const stored = (pg, id, n) => pg.evaluate(async ([id, n]) => {
    const img = new Image();
    img.src = `/api/feedback/${id}/pics/${n}`;
    await img.decode();
    const c = document.createElement('canvas');
    c.width = img.naturalWidth; c.height = img.naturalHeight;
    const g = c.getContext('2d');
    g.drawImage(img, 0, 0);
    const at = (x, y) => { const [r, , b] = g.getImageData(Math.floor(x * c.width), Math.floor(y * c.height), 1, 1).data; return r > 200 && b > 200 ? 'white' : r > 150 ? 'red' : b > 150 ? 'blue' : 'dark'; };
    return { size: c.width + 'x' + c.height, left: at(0.1, 0.5), right: at(0.9, 0.5), top: at(0.5, 0.1), bottom: at(0.5, 0.9) };
  }, [id, n]);
  const pics = async (pg, id) => (await papi(pg, 'GET', 'feedback')).json.items.find((x) => x.id === id).pics.length;
  const wide = (pg) => pg.evaluate(() => document.documentElement.scrollWidth <= innerWidth && [...document.querySelectorAll('#feedback *')].every((e) => !e.getClientRects().length || e.getBoundingClientRect().right <= innerWidth + 0.5));

  try {
    const boss = await open('WebAdmin', DESKTOP);
    const answer = (id, was, status, text = '') => papi(boss, 'POST', 'admin/feedback/' + id, { was, status, text });
    const license = async (pg) => papi(boss, 'POST', `admin/members/${await idOf(pg)}/extend`, { days: 30, sessions: 2, ref: 'web-feedback-' + ++refs });

    // ------------------------------------------------------------ 들어가는 곳과 뒤로 가기
    const fan = await open('Fan', DESKTOP);
    const trips = [];
    await fan.click('#license-pane .fb-open');
    trips.push(await settled(fan, 'feedback') && await fan.goBack().then(() => settled(fan, 'license-pane')));
    await account(fan);
    await fan.click('#dialog .fb-open');
    trips.push(await settled(fan, 'feedback') && await fan.goBack().then(() => settled(fan, 'license-pane')));
    await fan.click('#btn-feedback');
    trips.push(await settled(fan, 'feedback') && await fan.goBack().then(() => settled(fan, 'license-pane')));
    await fan.click('#btn-feedback');
    await fan.click('#fb-back');
    trips.push(await settled(fan, 'license-pane'));
    note('이용권 화면·계정 창·위 줄·←', trips);
    check('들어가는 곳 셋: 이용권이 없어도 열리고, 뒤로 가기 한 번에 보던 화면으로', trips.length === 4 && trips.every(Boolean));
    // 바닥글의 11px 글자였다 (사용자 2027-01-02 "너무 작지 않냐", "오른쪽 위에"). 위 줄에는 이용권 표시·[운영 (n)] 도 있어 폰에서 자리가 빠듯하다
    {
      const short = [];
      for (const [who, ops] of [['Entry', false], ['WebAdmin', true]]) {
        const pg = await open(who, DESKTOP);
        for (const [lang, textScale] of [['ko', 'normal'], ['ko', 'huge'], ...(ops ? [] : [['en', 'huge']])]) {
          await papi(pg, 'POST', 'settings', { lang, textScale });
          await main(pg);
          for (const width of [1280, 1101, 1100, 901, 900, 561, 390, 360]) {
            await pg.setViewportSize({ width, height: 720 });
            const r = await pg.evaluate(async (ops) => {
              if (ops) document.getElementById('admin-count').textContent = '(12)';
              else {
                const { state } = await import('/state.js');
                state.license = { active: true, source: 'license', until: Date.now() + 365 * 86400e3, forever: false, sessions: 3 };
                (await import('/license.js')).renderLicenseBadge();
              }
              const e = document.getElementById('btn-feedback'), q = e.getBoundingClientRect(), all = [document.querySelector('.title b'), ...document.querySelectorAll('.top > button')].filter((x) => x.getClientRects().length > 0);
              return { top: q.top < 60 && q.left > innerWidth / 3, h: Math.round(q.height), font: parseFloat(getComputedStyle(e).fontSize), hit: e.contains(document.elementFromPoint(q.left + q.width / 2, q.top + q.height / 2)),
                cut: all.filter((x) => x.scrollWidth > x.clientWidth + 1).map((x) => (x.id || x.tagName) + ' ' + x.scrollWidth + '>' + x.clientWidth), wide: document.documentElement.scrollWidth - innerWidth };
            }, ops);
            if (!(r.top && r.h >= 30 && r.font >= 12.9 && r.hit && !r.cut.length && r.wide <= 0)) short.push([who, lang, textScale, width, r]);
            if (width === 360 || width === 1100) await shot(pg, `entry-${ops ? 'ops' : 'member'}-${width}-${lang}-${textScale}`);
          }
        }
        await papi(pg, 'POST', 'settings', { lang: 'ko', textScale: 'normal' });
        await pg.context().close();
      }
      note('위 줄의 단추가 모자란 곳', short);
      check('[건의·문의] 는 오른쪽 위에 다른 단추만큼 크게: 폭·언어·글자 크기가 달라도 위 줄에서 잘리는 글이 없음', short.length === 0);
    }
    await boss.click('#btn-admin');
    await boss.click('#btn-feedback');
    const over = [await settled(boss, 'feedback'), await boss.goBack().then(() => settled(boss, 'admin')), await boss.click('#btn-feedback').then(() => settled(boss, 'feedback')), await boss.click('#btn-admin').then(() => settled(boss, 'admin')), await boss.goBack().then(() => settled(boss, 'layout'))];
    note('운영 화면 위에서', over);
    check('운영 화면 위에 열면 뒤로 가기에 운영 화면으로, [운영] 을 누르면 운영 화면이 보임', over.every(Boolean));

    // ------------------------------------------------------------ 쓰던 글
    await visit(fan);
    await fan.click('#fb-kinds [data-kind="pay"]');
    await fan.fill('#fb-text', '입금했는데\n안 들어와요');
    await fan.click('#fb-back');
    await visit(fan);
    const again = await form(fan);
    await main(fan);
    await visit(fan);
    const after = await form(fan);
    await papi(fan, 'POST', 'logout', {});
    await signIn(fan, 'Other');
    await visit(fan);
    const other = await form(fan);
    await papi(fan, 'POST', 'logout', {});
    await signIn(fan, 'Fan');
    await visit(fan);
    const mine = await form(fan);
    note('닫았다 열기·새로고침·다른 회원·다시 나', again, after, other, mine);
    check('쓰던 글이 남음: 닫았다 열어도, 새로고침해도 (다른 회원에게는 안 보임)', [again, after, mine].every((f) => f.text === '입금했는데\n안 들어와요' && f.kind === 'pay') && other.text === '' && other.kind === undefined);

    // ------------------------------------------------------------ 보내기
    await fan.click('#fb-kinds [data-kind="bug"]');
    await attach(fan, file('a.jpg', await picture(fan, 640, 480)), file('b.jpg', await picture(fan, 480, 640)));
    const two = await thumbs(fan, 2);
    const about = await fan.textContent('#fb-about');
    await shot(fan, 'form');
    const first = await send(fan);
    const top = (await items(fan))[0];
    await until(fan, (id) => !document.querySelector(`.fb-item[data-id="${id}"] .fb-up:not([hidden])`), first, 10000);
    await head(fan, first);
    const drawn = await until(fan, (id) => { const all = [...document.querySelectorAll(`.fb-item[data-id="${id}"] .fb-body img`)]; return all.length === 2 && all.every((i) => i.complete && i.naturalWidth > 0); }, first);
    const empty = await form(fan);
    await shot(fan, 'sent');
    await main(fan);
    await visit(fan);
    note('목록 맨 위', top, '함께 보냄', about, '보낸 뒤', empty, await form(fan));
    check('글과 사진 두 장 보내기: 목록 맨 위에 접수됨, 펼치면 사진 둘이 그려짐', two && /버그/.test(top.head) && /접수됨/.test(top.head) && /입금했는데/.test(top.head) && drawn && await pics(fan, first) === 2);
    check('보내면 쓰던 글과 사진이 비고, 새로고침해도 빔', [empty, await form(fan)].every((f) => f.text === '' && f.pics === 0));
    const sentAbout = (await papi(boss, 'GET', 'admin/feedback/' + first)).json.item.about;
    check('함께 보냄: 보이는 것 그대로 (웹 버전·브라우저·컴퓨터)', about.includes(sentAbout) && new RegExp(`^웹 \\d+\\.\\d+\\.\\d+ · ${ENGINE === 'webkit' ? 'Safari' : 'Chrome'} · \\S+`).test(sentAbout));
    await fan.click('#fb-send');
    const blank = await until(fan, () => !document.getElementById('fb-error').hidden && document.getElementById('fb-error').textContent.length > 0, null, 2000);
    await fan.fill('#fb-text', '종류를 안 고름');
    await fan.evaluate(() => { document.getElementById('fb-error').hidden = true; });
    await fan.click('#fb-send');
    const kindless = await until(fan, () => !document.getElementById('fb-error').hidden, null, 2000);
    check('컴퓨터에서는 읽기 좋은 폭(640px)', await fan.evaluate(() => document.getElementById('fb-body').offsetWidth) === 640);
    check('빈 글이나 종류를 안 고른 것은 보내지 않고 까닭을 보임', blank && kindless && (await items(fan)).length === 1);
    await fan.fill('#fb-text', '');

    // ------------------------------------------------------------ 소식이 와도 쓰던 칸 그대로
    await head(fan, first);
    await fan.fill(`.fb-item[data-id="${first}"] .fb-add`, '덧붙일 말을 쓰는 중');
    await fan.evaluate((id) => { const a = window.typing = document.querySelector(`.fb-item[data-id="${id}"] .fb-add`); window.photo = document.querySelector(`.fb-item[data-id="${id}"] .fb-body img`); a.focus(); a.setSelectionRange(3, 3); }, first);
    await answer(first, 'new', 'working', '확인하고 있습니다');
    const told = await until(fan, (id) => document.querySelector(`.fb-item[data-id="${id}"] .fb-body`).textContent.includes('확인하고 있습니다'), first);
    const still = await fan.evaluate(() => ({ same: window.typing.isConnected && document.activeElement === window.typing, at: window.typing.selectionStart, text: window.typing.value }));
    note('답이 온 뒤의 칸', still);
    check('소식이 와도 쓰던 칸 그대로: 글·커서가 남고 답은 보임', told && still.same && still.at === 3 && still.text === '덧붙일 말을 쓰는 중');
    await fan.click(`.fb-item[data-id="${first}"] .fb-more`);
    const added = await until(fan, (id) => { const e = document.querySelector(`.fb-item[data-id="${id}"]`); return e.querySelectorAll('.msg').length === 3 && e.querySelector('.fb-add').value === ''; }, first);
    check('덧붙이기: 주고받은 글 셋이 차례로', added && (await fan.evaluate((id) => [...document.querySelectorAll(`.fb-item[data-id="${id}"] .msg`)].map((m) => m.classList.contains('staff')), first)).join() === 'false,true,false');

    // ------------------------------------------------------------ 덧붙이다 만 글
    const words = '어제 낮 3시쯤\n서버는 도스온라인';
    const reread = async () => { await until(fan, () => !document.querySelector('#fb-list .loading')); await head(fan, first); return fan.inputValue(addBox(first)); };
    await fan.fill(addBox(first), words);
    await fan.click('#fb-back');
    await visit(fan);
    const unsent = [await reread()];
    await main(fan);
    await visit(fan);
    unsent.push(await reread());
    for (const lang of ['Feedback', '건의·문의']) {
      await fan.click('#btn-lang');
      await until(fan, (lang) => document.querySelector('#feedback b').textContent === lang && !document.querySelector('#fb-list .fb-body:not([hidden])'), lang);
      unsent.push(await reread());
    }
    await fan.click(`.fb-item[data-id="${first}"] .fb-more`);
    await until(fan, (sel) => document.querySelector(sel).value === '', addBox(first));
    await main(fan);
    await visit(fan);
    unsent.push(await reread());
    note('닫았다 열기·새로고침·영어·한국어, 보내고 새로고침', unsent);
    check('덧붙이다 만 글이 남음: 닫았다 열어도, 새로고침해도, 언어를 바꿔도 — 보내면 빔', unsent.length === 5 && unsent.slice(0, 4).every((x) => x === words) && unsent[4] === '' && (await papi(fan, 'GET', 'feedback')).json.items[0].messages.slice(-1)[0].text === words);
    await fan.click('#fb-back');

    // ------------------------------------------------------------ 새 답의 점
    const tablet = await open('Fan', DESKTOP);
    const dot = (pg, on) => until(pg, (on) => ['#btn-account', '#btn-feedback'].every((x) => (getComputedStyle(document.querySelector(x), '::after').content !== 'none') === on), on, 4000);
    const calm = [await dot(fan, false), await dot(tablet, false)];
    await answer(first, 'working', 'done', '고쳤습니다');
    const lit = [await dot(fan, true), await dot(tablet, true)];
    const toast = await until(tablet, () => !document.getElementById('toast').hidden && /답/.test(document.getElementById('toast').textContent), null, 2000);
    await account(tablet);
    const tag = await tablet.textContent('#dialog .fb-open');
    await shot(tablet, 'account');
    await tablet.keyboard.press('Escape');
    await visit(fan);
    const marked = (await items(fan))[0].head;
    await head(fan, first);
    const out = [await dot(fan, false), await dot(tablet, false)];
    note('점', calm, lit, tag, '→', out, marked);
    check('답이 오면 점: 모든 화면의 [계정] 과 계정 창·목록에, 펼치면 모두 사라짐', calm.every(Boolean) && lit.every(Boolean) && toast && /새 답 1/.test(tag) && /새 답/.test(marked) && /처리완료/.test(marked) && out.every(Boolean));
    check('끝난 것에는 덧붙일 칸이 없고, 지우기는 물어본 뒤', !(await seen(fan, `.fb-item[data-id="${first}"] .fb-add`)) && await (async () => {
      await fan.click(`.fb-item[data-id="${first}"] .fb-del`);
      await fan.waitForSelector('#dialog .danger');
      const before = (await items(fan)).length;
      await fan.click('#dialog .danger');
      return before === 1 && until(fan, () => !document.querySelector('#fb-list .fb-item'));
    })());
    await tablet.context().close();

    // ------------------------------------------------------------ 사진 줄이기
    const pro = await open('Pro', DESKTOP);
    await license(pro);
    await main(pro);
    await visit(pro);
    await pro.click('#fb-kinds [data-kind="idea"]');
    await pro.fill('#fb-text', '사진 크기');
    await attach(pro, file('long.jpg', await picture(pro, 1080, 8000)), file('big.jpg', await picture(pro, 4000, 3000)), file('turned.jpg', turned(await picture(pro, 400, 200))));
    await thumbs(pro, 3);
    await attach(pro, file('fourth.jpg', await picture(pro, 100, 100)));
    const full = await until(pro, () => /3/.test(document.getElementById('fb-error').textContent) && !document.getElementById('fb-error').hidden, null, 3000) && (await form(pro)).pics === 3;
    const sizes = await send(pro);
    await until(pro, (id) => !document.querySelector(`.fb-item[data-id="${id}"] .fb-up:not([hidden])`), sizes, 15000);
    const [long, big, turn] = [await stored(pro, sizes, 1), await stored(pro, sizes, 2), await stored(pro, sizes, 3)];
    note('줄인 사진', long, big, turn);
    check('사진 줄이기: 긴 캡처는 글자가 읽히게 길게, 큰 사진은 1,600 까지', long.size === '553x4096' && big.size === '1600x1200');
    check('세워 찍은 사진은 세운 채로', turn.size === '200x400' && turn.top === 'red' && turn.bottom === 'blue');
    check('넷째 사진은 붙지 않고 까닭을 보임', full);
    await pro.click('#fb-kinds [data-kind="idea"]');
    await pro.fill('#fb-text', '투명한 그림');
    await attach(pro, file('IMG_0001.heic', Buffer.from('사진이 아닌 글'), 'image/heic'), file('clear.png', await picture(pro, 300, 200, true), 'image/png'));
    await thumbs(pro, 1);
    const why = await pro.textContent('#fb-error');
    const clear = await send(pro);
    await until(pro, (id) => !document.querySelector(`.fb-item[data-id="${id}"] .fb-up:not([hidden])`), clear, 10000);
    const white = await stored(pro, clear, 1);
    note('투명한 그림', white, '읽을 수 없는 것', why);
    check('투명한 곳은 흰색, 읽을 수 없는 파일은 이름과 까닭이 나오고 붙지 않음', white.size === '300x200' && white.left === 'red' && white.right === 'white' && why.includes('IMG_0001.heic') && await pics(pro, clear) === 1);

    // ------------------------------------------------------------ 사진을 읽는 동안 화면을 닫았다 열기
    await pro.evaluate(() => { const real = Image.prototype.decode; Image.prototype.decode = function () { Image.prototype.decode = real; return new Promise((ok) => setTimeout(ok, 1500)).then(() => real.call(this)); }; });
    await attach(pro, file('slow.jpg', await picture(pro, 300, 200)));
    await pro.click('#fb-back');
    await visit(pro);
    const held = await pro.evaluate(() => ['fb-pick', 'fb-send'].map((id) => document.getElementById(id).disabled));
    const ready = await thumbs(pro, 1) && await pro.isEnabled('#fb-send');
    note('읽는 동안 다시 열면', held, '다 읽은 뒤', ready);
    check('사진을 읽는 동안 화면을 닫았다 열어도 [보내기] 는 다 읽은 뒤에', held.every(Boolean) && ready);
    await pro.click('#fb-pics .fb-thumb button');

    // ------------------------------------------------------------ 붙여넣기
    if (ENGINE === 'chromium') {
      const copy = (withText) => pro.evaluate(async (withText) => {
        const c = document.createElement('canvas');
        c.width = 120; c.height = 90;
        c.getContext('2d').fillRect(0, 0, 120, 90);
        const png = await new Promise((r) => c.toBlob(r, 'image/png'));
        await navigator.clipboard.write([new ClipboardItem({ 'image/png': png, ...(withText ? { 'text/plain': new Blob(['표의 글'], { type: 'text/plain' }) } : {}) })]);
      }, withText);
      await copy(false);
      await pro.focus('#fb-text');
      await pro.keyboard.press('Control+V');
      const pasted = await thumbs(pro, 1);
      await copy(true);
      await pro.keyboard.press('Control+V');
      const words = await until(pro, () => document.getElementById('fb-text').value.includes('표의 글'), null, 2000);
      const one = (await form(pro)).pics;
      await pro.click('#fb-pics .fb-thumb button');
      note('붙여넣기', pasted, words, one);
      check('Ctrl+V 로 화면 캡처를 붙이고(글이 함께 있으면 글을), ✕ 로 뺌', pasted && words && one === 1 && (await form(pro)).pics === 0);
      await pro.fill('#fb-text', '');
    }

    // ------------------------------------------------------------ 안 올라간 사진만 다시
    let uploads = 0;
    await pro.route(/\/api\/feedback\/[^/]+\/pics(\?|$)/, (r) => (++uploads === 2 ? r.abort() : r.continue()));
    await pro.click('#fb-kinds [data-kind="bug"]');
    await pro.fill('#fb-text', '둘째 사진이 끊김');
    await attach(pro, file('1.jpg', await picture(pro, 300, 200)), file('2.jpg', await picture(pro, 200, 300)));
    await thumbs(pro, 2);
    const cut = await send(pro);
    const retry = `.fb-item[data-id="${cut}"] .fb-up button`;
    const offered = await until(pro, (sel) => { const b = document.querySelector(sel); return b && b.getClientRects().length > 0; }, retry, 8000);
    const half = await pics(pro, cut);
    await shot(pro, 'retry');
    await pro.click(retry);
    const gone = await until(pro, (id) => !document.querySelector(`.fb-item[data-id="${id}"] .fb-up:not([hidden])`), cut, 8000);
    note('다시 보내기 전·뒤의 사진', half, await pics(pro, cut), '요청', uploads);
    check('안 올라간 사진만 다시: 글과 첫 사진은 가고, [다시 보내기] 를 누르면 둘', offered && half === 1 && gone && await pics(pro, cut) === 2 && uploads === 3 && (await stored(pro, cut, 2)).size === '200x300');

    // ------------------------------------------------------------ 끊긴 동안 온 답
    await head(pro, cut);
    await pro.context().setOffline(true);
    await pro.evaluate(() => window.stop()); // 열려 있던 실시간 연결까지 끊는다
    await answer(cut, 'new', 'working', '끊긴 사이의 답');
    await sleep(300);
    const missed = await pro.evaluate(() => document.getElementById('fb-list').textContent.includes('끊긴 사이의 답'));
    await pro.context().setOffline(false);
    const caught = await until(pro, () => document.getElementById('fb-list').textContent.includes('끊긴 사이의 답'), null, 15000);
    note('끊긴 동안', missed, '다시 붙은 뒤', caught);
    check('다시 붙으면 끊긴 동안 온 답이 보임', !missed && caught);

    // ------------------------------------------------------------ 받지 못한 사진
    const lost = `.fb-item[data-id="${cut}"] .fb-shot`;
    await pro.route('**/pics/1', (r) => r.abort());
    await main(pro);
    await visit(pro);
    await head(pro, cut);
    const failed = await until(pro, (sel) => { const b = document.querySelector(sel); return b && !b.querySelector('img') && b.textContent !== ''; }, lost, 4000);
    await pro.unroute('**/pics/1');
    await pro.click(lost, { timeout: 2000 }).catch(() => {});
    const loaded = await until(pro, (sel) => { const i = document.querySelector(sel).querySelector('img'); return i && i.naturalWidth > 0; }, lost, 4000);
    note('받지 못한 사진', failed, '누른 뒤', loaded);
    check('받지 못한 사진은 그렇다고 보이고, 누르면 다시 받음', failed && loaded && !await seen(pro, '#dialog'));

    // ------------------------------------------------------------ 정지
    await pro.fill(`.fb-item[data-id="${cut}"] .fb-add`, '쓰던 말');
    await papi(boss, 'POST', `admin/members/${await idOf(pro)}/suspend`, { reason: '시험', ref: 'web-feedback-' + ++refs });
    const mail = await until(pro, () => /@/.test(document.getElementById('fb-form').textContent) && !document.getElementById('fb-text'), null, 4000);
    await shot(pro, 'suspended');
    const readOnly = await pro.evaluate((id) => { const e = document.querySelector(`.fb-item[data-id="${id}"]`); const on = (s) => [...e.querySelectorAll(s)].some((x) => x.getClientRects().length); return { text: e.textContent.includes('끊긴 사이의 답'), del: on('.fb-del'), more: on('.fb-more') }; }, cut);
    await papi(boss, 'POST', `admin/members/${await idOf(pro)}/unsuspend`, { ref: 'web-feedback-' + ++refs });
    const back = await until(pro, () => !!document.getElementById('fb-text'), null, 4000);
    note('정지', mail, readOnly, '풀림', back);
    check('정지되면 쓰는 칸 대신 메일 주소, 보낸 것은 읽기만, 풀리면 다시 쓸 수 있음', mail && readOnly.text && !readOnly.del && !readOnly.more && back);

    await pro.context().close();

    // ------------------------------------------------------------ 사진은 들어갔는데 답만 끊김
    const ivy = await open('Ivy', DESKTOP);
    await visit(ivy);
    await ivy.click('#fb-kinds [data-kind="bug"]');
    await ivy.fill('#fb-text', '사진 세 장');
    await attach(ivy, file('1.jpg', await picture(ivy, 300, 200)), file('2.jpg', await picture(ivy, 200, 300)), file('3.jpg', await picture(ivy, 250, 250)));
    await thumbs(ivy, 3);
    await ivy.evaluate(() => { const real = window.fetch; let n = 0; window.fetch = async (url, o) => { const r = await real(url, o); if (/\/pics(\?|$)/.test(url) && ++n === 2) { window.fetch = real; throw new TypeError('Failed to fetch'); } return r; }; });
    const three = await send(ivy);
    const resend = `.fb-item[data-id="${three}"] .fb-up button`;
    const stuck = await until(ivy, (sel) => { const b = document.querySelector(sel); return !!b && b.getClientRects().length > 0; }, resend, 8000);
    await ivy.click(resend);
    const cleared = await uploaded(ivy, three, 5000);
    const order = [];
    for (let n = 1, all = await pics(ivy, three); n <= all; n++) order.push((await stored(ivy, three, n)).size);
    note('답만 끊긴 사진', stuck, cleared, order);
    check('사진은 들어갔는데 답만 끊겨도: [다시 보내기] 로 세 장이 한 번씩, 고른 차례대로', stuck && cleared && order.join() === '300x200,200x300,250x250');

    // ------------------------------------------------------------ 보내는 중에 화면을 닫았다 열기
    const count = async (pg, text) => (await papi(pg, 'GET', 'feedback')).json.items.flatMap((x) => x.messages).filter((m) => m.text === text).length;
    const locked = () => ivy.evaluate(() => { const on = [...document.querySelectorAll('#fb-form button')].filter((b) => !b.disabled).map((b) => b.textContent); const a = document.getElementById('fb-text'); return { text: a.value, readOnly: a.readOnly, on, go: document.getElementById('fb-send').textContent }; });
    const resume = (sel) => ivy.evaluate((sel) => { const b = document.querySelector(sel); b.click(); window.letGo(); }, sel); // 막혀 있지 않으면 여기서 한 번 더 나간다
    await ivy.click('#fb-kinds [data-kind="idea"]');
    await ivy.fill('#fb-text', '보내는 사이에 닫음');
    await attach(ivy, file('late.jpg', await picture(ivy, 120, 90)));
    await thumbs(ivy, 1);
    await hold(ivy, 'feedback');
    await ivy.click('#fb-send');
    await ivy.click('#fb-back');
    await visit(ivy);
    const during = await locked();
    await ivy.evaluate(async () => { // 보내는 중에 붙여넣은 사진은 받지 않는다 (받으면 보내고 나서 말없이 사라진다)
      const c = document.createElement('canvas'), d = new DataTransfer();
      d.items.add(new File([await new Promise((r) => c.toBlob(r, 'image/png'))], 'x.png', { type: 'image/png' }));
      document.dispatchEvent(new ClipboardEvent('paste', { clipboardData: d }));
    });
    const sneaked = await thumbs(ivy, 2, 800);
    await resume('#fb-send');
    const through = await until(ivy, () => document.querySelectorAll('#fb-list .fb-item').length === 2 && document.getElementById('fb-text').value === '' && !document.getElementById('fb-text').readOnly && !document.getElementById('fb-send').disabled, null, 4000);
    await sleep(300);
    const sentOnce = [await count(ivy, '보내는 사이에 닫음'), (await form(ivy)).pics, await uploaded(ivy, (await items(ivy))[0].id) && await pics(ivy, (await items(ivy))[0].id)];
    note('보내는 중에 다시 연 화면', during, sneaked, '보낸 뒤', through, sentOnce);
    check('보내는 중에 화면을 닫았다 열면: 보내는 글이 보이고 못 고침, 한 건만 가고 그 뒤 빈 칸', during.text === '보내는 사이에 닫음' && during.readOnly && !during.on.length && during.go === '보내는 중…' && !sneaked && through && sentOnce.join() === '1,0,1');
    await ivy.click('#fb-kinds [data-kind="idea"]');
    await ivy.fill('#fb-text', '못 보낼 글');
    await hold(ivy, 'feedback');
    await ivy.click('#fb-send');
    await ivy.click('#fb-back');
    await visit(ivy);
    await ivy.context().setOffline(true);
    await ivy.evaluate(() => window.letGo());
    const freed = await until(ivy, () => !document.getElementById('fb-error').hidden && !document.getElementById('fb-send').disabled && !document.getElementById('fb-text').readOnly, null, 4000);
    await ivy.context().setOffline(false);
    const failed2 = await form(ivy);
    note('못 보냈을 때', freed, failed2, await ivy.textContent('#fb-error'));
    check('다시 연 화면에서 보내기에 실패하면: 까닭이 보이고 글은 그대로, 다시 보낼 수 있음', freed && failed2.text === '못 보낼 글' && failed2.kind === 'idea');
    await ivy.fill('#fb-text', '');
    await head(ivy, three);
    await ivy.fill(addBox(three), '덧붙이는 사이에 닫음');
    await hold(ivy, `feedback/${three}/messages`);
    await ivy.click(`.fb-item[data-id="${three}"] .fb-more`);
    await ivy.click('#fb-back');
    await visit(ivy);
    await head(ivy, three);
    const adding = await ivy.evaluate((sel) => { const a = document.querySelector(sel); return { text: a.value, readOnly: a.readOnly, off: a.closest('.fb-item').querySelector('.fb-more').disabled }; }, addBox(three));
    await resume(`.fb-item[data-id="${three}"] .fb-more`);
    const added2 = await until(ivy, (sel) => { const a = document.querySelector(sel); return a.value === '' && !a.readOnly && a.closest('.fb-item').querySelectorAll('.msg').length === 2; }, addBox(three), 4000);
    await sleep(300);
    note('덧붙이는 중에 다시 연 화면', adding, added2, await count(ivy, '덧붙이는 사이에 닫음'));
    check('덧붙이는 중에 닫았다 열어도 한 번만', adding.text === '덧붙이는 사이에 닫음' && adding.readOnly && adding.off && added2 && await count(ivy, '덧붙이는 사이에 닫음') === 1);

    const inStore = (text) => ivy.evaluate((text) => Object.values(localStorage).some((v) => v.includes(text)), text);
    await ivy.fill(addBox(three), '지울 건에 쓰던 글');
    const wrote = await inStore('지울 건에');
    await ivy.click(`.fb-item[data-id="${three}"] .fb-del`);
    await ivy.click('#dialog .actions .danger');
    check('지운 건에 덧붙이던 글은 이 브라우저에도 안 남음', wrote && await until(ivy, () => document.querySelectorAll('#fb-list .fb-item').length === 1, null, 4000) && !await inStore('지울 건에'));

    // ------------------------------------------------------------ 로그아웃: 답을 기다리는 중에 나가고, 화면을 새로 불러오지 않는 로그인으로 들어온다
    const last = (await items(ivy))[0].id;
    const enter = async (name) => { await ivy.fill('#dev-name', name); await ivy.click('#btn-dev'); await ivy.waitForSelector('#main:not([hidden])'); await visit(ivy); };
    await head(ivy, last);
    await ivy.click('#fb-kinds [data-kind="idea"]');
    await ivy.fill('#fb-text', '쓰다 만 글');
    await ivy.fill(addBox(last), '덧붙이다 만 글');
    await ivy.evaluate(() => { // 서버에는 닿았고 답만 늦는다
      const real = window.fetch, late = new Promise((go) => { window.letGo = go; });
      window.fetch = async (url, o) => { const r = await real(url, o); if (o.method === 'POST' && url.startsWith('/api/feedback')) await late; return r; };
    });
    await ivy.click(`.fb-item[data-id="${last}"] .fb-more`);
    await ivy.click('#fb-send');
    await signOut(ivy);
    // 로그인 화면은 실시간 연결이 끊긴 것으로 먼저 뜨기도 한다 — 지우는 것은 [로그아웃] 의 답이 온 뒤
    await until(ivy, () => !Object.values(localStorage).some((v) => v.includes('만 글')), null, 3000);
    const remains = [await inStore('만 글'), (await ivy.textContent('#feedback')).includes('보내는 사이에')];
    note('[로그아웃] 뒤에 남은 것', remains);
    check('[로그아웃] 을 누르면 이 브라우저에 쓰던 글이 남지 않음', !remains.some(Boolean));
    await enter('Ivy');
    await head(ivy, last);
    const reentry = [await locked(), await ivy.evaluate((sel) => document.querySelector(sel).readOnly, addBox(last))];
    await signOut(ivy);
    await enter('Fan');
    const theirs = (await items(ivy)).length;
    await ivy.click('#fb-kinds [data-kind="ask"]');
    await ivy.fill('#fb-text', '다음 사람의 글');
    await ivy.evaluate(() => window.letGo());
    await sleep(500);
    const untouched = [await form(ivy), (await items(ivy)).length - theirs, await inStore('다음 사람의 글')];
    note('답을 기다리다 나간 뒤 다시 로그인', reentry, '다음 사람', untouched);
    check('답을 기다리다 로그아웃해도: 다시 들어오면 막혀 있지 않고, 늦은 답이 다음 사람이 쓰던 글을 지우거나 목록에 섞이지 않음', reentry[0].text === '' && !reentry[0].readOnly && reentry[0].on.includes('보내기') && !reentry[1] && untouched[0].text === '다음 사람의 글' && untouched[0].kind === 'ask' && untouched[1] === 0 && untouched[2]);
    await ivy.context().close();

    // ------------------------------------------------------------ 폰
    const phone = await open('Fan', PHONE);
    await papi(phone, 'POST', 'settings', { textScale: 'huge', lang: 'en' });
    await main(phone);
    await visit(phone);
    await phone.click('#fb-kinds [data-kind="bug"]');
    await phone.fill('#fb-text', 'The map does not move when I press the joystick.\nhttps://example.com/' + 'x'.repeat(120));
    await attach(phone, file('a.jpg', await picture(phone, 1080, 2400)), file('b.jpg', await picture(phone, 300, 200)), file('c.jpg', await picture(phone, 200, 300)));
    await thumbs(phone, 3);
    const fits = [await wide(phone)];
    await phone.locator('#fb-send').scrollIntoViewIfNeeded();
    const reach = await phone.evaluate(() => { const r = document.getElementById('fb-send').getBoundingClientRect(); const e = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2); return r.top >= 0 && r.bottom <= innerHeight && !!e && e.closest('#fb-send') !== null; });
    await shot(phone, 'phone-form');
    const small = await send(phone);
    await until(phone, (id) => !document.querySelector(`.fb-item[data-id="${id}"] .fb-up:not([hidden])`), small, 10000);
    await answer(small, 'new', 'working', 'Thanks — looking into it. '.repeat(6));
    await head(phone, small);
    await until(phone, (id) => document.querySelectorAll(`.fb-item[data-id="${id}"] .msg`).length === 2, small);
    fits.push(await wide(phone));
    await shot(phone, 'phone-open');
    await phone.click(`.fb-item[data-id="${small}"] .fb-body img`);
    await phone.waitForSelector('#dialog img');
    const large = await until(phone, () => { const i = document.querySelector('#dialog img'); return i.naturalWidth === 720 && i.getBoundingClientRect().right <= innerWidth; });
    await shot(phone, 'phone-photo');
    await phone.goBack();
    fits.push(await settled(phone, 'feedback'));
    note('폰 폭', fits, '[보내기]', reach, '크게 보기', large);
    check('360px 폰·아주 크게·영어: 가로로 넘치는 것이 없고 [보내기] 를 누를 수 있음', fits.every(Boolean) && reach);
    check('사진을 누르면 크게, 뒤로 가면 보던 화면', large);

    // ============================================================ 운영 화면의 탭
    {
      const row = (id, sel = '') => `#in-list .fb-item[data-id="${id}"] ${sel}`;
      const rows = (pg) => pg.evaluate(() => [...document.querySelectorAll('#in-list .fb-item')].map((e) => e.dataset.id));
      const has = (pg, id, yes = true) => until(pg, ([sel, yes]) => !!document.querySelector(sel) === yes, [row(id), yes]);
      const list = async (pg, which) => { await pg.click(`#in-chips [data-status=${which}]`); return until(pg, (which) => document.querySelector('#in-chips .on').dataset.status === which, which); };
      const inbox = async (pg) => { if (!await seen(pg, '#admin')) await pg.click('#btn-admin'); await pg.click('.admin-tab[data-tab=feedback]'); await pg.waitForSelector('#in-list', { state: 'attached' }); };
      const unfold = async (pg, id) => { await has(pg, id); await pg.click(row(id, '.fb-head')); await pg.waitForSelector(row(id, '.fb-body:not([hidden])')); };
      const write = async (pg, kind, text) => (await papi(pg, 'POST', 'feedback', { kind, text, about: '웹 3.13.0 · Chrome · Windows' })).json.item.id;
      const api = async (id) => (await papi(boss, 'GET', 'admin/feedback/' + id)).json.item;
      /** 화면의 수(머리 줄 (n) · 숫자 칸 · 볼 것 · 처리중)가 서버의 것과 같아질 때까지 */
      const counted = async (pg) => {
        const s = (await papi(pg, 'GET', 'admin/summary')).json, w = (await papi(pg, 'GET', 'admin/feedback?status=wait')).json;
        const want = [s.pendingDeposits + s.waitingFeedback, s.waitingFeedback, w.waiting, w.working];
        const shown = () => pg.evaluate(() => ['#admin-count', '#admin-sum [data-go=feedback] b', '#in-chips [data-status=wait]', '#in-chips [data-status=working]'].map((x) => Number((document.querySelector(x).textContent.match(/\d+/) || ['0'])[0])));
        for (let i = 0; i < 20 && String(await shown()) !== String(want); i++) await sleep(100);
        note('수', want, await shown());
        return String(await shown()) === String(want);
      };
      const notice = (pg) => pg.evaluate(() => document.getElementById('toast').textContent);
      const listed = (pg) => until(pg, () => !document.querySelector('#in-list .loading'));

      // ------------------------------------------------------------ 새 문의
      for (const pg of [fan, phone]) await pg.context().close(); // 사파리의 엔진은 창을 모두 더해 한 주소에 연결 6개까지다 (창마다 실시간 연결 하나)
      await main(boss);
      const ann = await open('Ann', DESKTOP), bob = await open('Bob', DESKTOP), helper = await open('Helper', DESKTOP);
      await papi(boss, 'POST', 'admin/staff', { member: await idOf(helper) });
      const before = (await papi(boss, 'GET', 'admin/summary')).json.waitingFeedback;
      const a1 = await write(ann, 'bug', '지도가 안 움직여요\n조이스틱을 눌러도 그대로예요');
      const closed = await until(boss, (n) => document.getElementById('admin-count').textContent.trim() === `(${n})`, before + 1) && (await notice(boss)).includes('Ann');
      await inbox(boss);
      const firstSeen = await has(boss, a1);
      await papi(ann, 'POST', 'license/deposit', { plan: 'm30', depositor: '앤' });
      const a2 = await write(ann, 'pay', '입금했는데 안 들어와요');
      const live = await until(boss, ([a, b]) => { const r = [...document.querySelectorAll('#in-list .fb-item')].map((e) => e.dataset.id); return r[0] === a && r[1] === b; }, [a2, a1]);
      note('새 문의', closed, firstSeen, live, await boss.textContent(row(a1, '.fb-head')));
      check('새 문의가 바로 뜸: 운영 화면이 닫혀 있어도 알림과 (n), 열어 둔 탭에는 맨 위에', closed && firstSeen && live);
      check('(n) = 대기 입금 + 볼 문의', await counted(boss) && (await boss.textContent('#admin-count')).trim() === `(${before + 3})`);
      const heads = await boss.textContent(row(a1, '.fb-head'));
      check('접은 줄에 종류·상태·닉네임·이용권·버전·첫 글 (새로 온 것은 "접수됨" 이 그 표시)', ['버그', '접수됨', 'Ann', '이용권 없음', '웹 3.13.0', '지도가 안 움직여요'].every((x) => heads.includes(x)) && !heads.includes('Chrome') && !await seen(boss, row(a1, '.fb-new')));

      // ------------------------------------------------------------ 답을 쓰는 중
      await boss.setViewportSize({ width: 1280, height: 480 });
      await unfold(boss, a1);
      await boss.click(row(a1, '.in-reply'));
      await boss.keyboard.type('확인해 볼게요');
      await boss.keyboard.press('ArrowLeft');
      await boss.evaluate((sel) => { const e = document.querySelector(sel); window.mine = e; window.spot = e.getBoundingClientRect().top; }, row(a1, '.in-reply'));
      const typing = () => boss.evaluate((sel) => { const e = document.querySelector(sel); return !!e && { same: e === window.mine && document.activeElement === e, text: e.value, caret: e.selectionStart, moved: Math.round(e.getBoundingClientRect().top - window.spot) }; }, row(a1, '.in-reply'));
      const b1 = await write(bob, 'ask', 'ㅋㅋㅋㅋ');
      const above = await until(boss, (id) => (document.querySelector('#in-list .fb-item') || { dataset: {} }).dataset.id === id, b1);
      const while1 = await typing();
      note('새 문의가 온 뒤', while1, await rows(boss));
      check('답을 쓰는 중에 새 문의가 와도: 쓰던 칸·커서·자리 그대로, 새 건은 위에', above && while1.same && while1.text === '확인해 볼게요' && while1.caret === 6 && Math.abs(while1.moved) <= 1);
      await papi(helper, 'POST', 'admin/feedback/' + a1, { was: 'new', status: 'working', text: '제가 먼저 볼게요' });
      const joined = await until(boss, (sel) => { const e = document.querySelector(sel); return !!e && e.textContent.includes('제가 먼저 볼게요') && e.textContent.includes('Helper'); }, row(a1));
      const while2 = await typing();
      note('다른 운영자가 답한 뒤', joined, while2, joined && await boss.textContent(row(a1, '.in-work')));
      check('쓰는 사이 다른 운영자가 답하면: 쓰던 줄이 남고 그 답이 보임', joined && while2.same && while2.text === '확인해 볼게요' && (await boss.textContent(row(a1, '.in-work'))) === '답 보내기');
      await boss.setViewportSize(DESKTOP.viewport);
      await boss.click('.admin-tab[data-tab=deposits]');
      await inbox(boss);
      await listed(boss);
      const gone1 = !(await rows(boss)).includes(a1);
      await list(boss, 'working');
      await unfold(boss, a1);
      const drafted = await boss.inputValue(row(a1, '.in-reply'));
      note('다른 탭에 다녀온 뒤', gone1, drafted);
      check('쓰던 답은 다른 탭·다른 목록에 다녀와도 남음', gone1 && drafted === '확인해 볼게요');

      // ------------------------------------------------------------ 답 → 처리완료 → 되돌리기
      await visit(ann);
      await head(ann, a1);
      const told2 = (st, n) => until(ann, ([id, st, n]) => { const e = document.querySelector(`#fb-list .fb-item[data-id="${id}"]`); return e.querySelector('.fb-st').textContent === st && e.querySelectorAll('.msg.staff').length === n; }, [a1, st, n]);
      await boss.click(row(a1, '.in-work'));
      const replied = await told2('처리중', 2) && await until(boss, (sel) => document.querySelector(sel).value === '', row(a1, '.in-reply'));
      await boss.click(row(a1, '.in-work'));
      await sleep(300);
      const blank = (await api(a1)).messages.length === 3 && await boss.evaluate((sel) => document.activeElement === document.querySelector(sel), row(a1, '.in-reply'));
      const hidden = !(await ann.textContent(`#fb-list .fb-item[data-id="${a1}"]`)).match(/WebAdmin|Helper/);
      check('답 보내기: 회원 화면에 바로 보이고(누가 썼는지는 안 보임) 쓰던 칸은 비고, 빈 답은 안 나감', replied && blank && hidden && await counted(boss));
      await boss.fill(row(a1, '.in-reply'), '고쳤습니다');
      await boss.click(row(a1, '.in-done'));
      const done = [await has(boss, a1, false), await told2('처리완료', 3), await counted(boss), await list(boss, 'closed'), await has(boss, a1)];
      await unfold(boss, a1);
      const shut = !await seen(boss, row(a1, '.in-reply')) && !await seen(boss, row(a1, '.in-done')) && !await seen(boss, row(a1, '.in-reject'));
      await boss.click(row(a1, '.in-work'));
      done.push(await has(boss, a1, false), await told2('처리중', 3), await list(boss, 'working'), await has(boss, a1), await counted(boss));
      note('처리완료 → 되돌리기', done, shut);
      check('처리완료 → 되돌리기: 그때마다 목록·수·회원 화면이 맞음', done.every(Boolean) && shut);
      await papi(ann, 'POST', `feedback/${a1}/messages`, { text: '아직도 안 돼요' });
      const back2 = [await until(boss, (sel) => { const e = document.querySelector(sel); return !!e && e.getClientRects().length > 0; }, row(a1, '.fb-new')), await counted(boss), (await notice(boss)).includes('Ann'), await list(boss, 'wait'), await has(boss, a1)];
      note('회원이 덧붙임', back2);
      check('처리중인 것에 회원이 글을 덧붙이면 다시 볼 것', back2.every(Boolean));

      // ------------------------------------------------------------ 기각하면서 막기
      await list(boss, 'wait');
      await unfold(boss, b1);
      await boss.fill(row(b1, '.in-reply'), '장난은 받지 않습니다');
      await license(bob); // 목록을 받은 뒤에 산 30일 — 이 목록에는 소식이 없다
      const ask = async (id) => { await boss.click(row(id, '.in-reject')); await boss.waitForSelector('#dialog .in-why'); await sleep(400); };
      await ask(b1);
      await boss.keyboard.press('Escape');
      // [기각…] 을 빨리 두 번: 창이 뜨는 순간 그 자리의 [기각] 이 눌려도 나가지 않는다
      await boss.evaluate((sel) => new Promise((done) => {
        new MutationObserver((_, o) => { const b = document.querySelector('#dialog .in-why') && document.querySelector('#dialog .actions .danger'); if (b) { o.disconnect(); b.click(); done(); } }).observe(document.getElementById('dialog'), { childList: true, subtree: true });
        document.querySelector(sel).click();
      }), row(b1, '.in-reject'));
      await sleep(400);
      const twice = await seen(boss, '#dialog .in-why') && (await api(b1)).status === 'new';
      const asked = { why: await boss.inputValue('#dialog .in-why'), left: (await boss.textContent('#dialog')).includes('30일 남음'), go: [] };
      for (const act of ['', 'suspend', 'end', '']) { await boss.check(`#dialog [name=in-act][value="${act}"]`); asked.go.push(await boss.textContent('#dialog .actions .danger')); }
      await shot(boss, 'decline');
      await boss.fill('#dialog .in-why', '  ');
      await boss.click('#dialog .actions .danger');
      await sleep(300);
      const noWhy = await seen(boss, '#dialog .in-why') && (await api(b1)).status === 'new';
      note('기각하는 창', asked, '까닭이 비면', noWhy);
      check('기각하는 창: 쓰던 답이 까닭에, 남은 이용권은 새로 받은 값, 고른 것에 따라 단추 글 셋', asked.why === '장난은 받지 않습니다' && asked.left && asked.go.join() === '기각,기각하고 정지,기각하고 기간 없애기,기각');
      check('까닭이 비었거나 [기각…] 을 빨리 두 번 누른 것으로는 기각이 안 나감', noWhy && twice);
      await boss.fill('#dialog .in-why', '장난은 받지 않습니다');
      await boss.check('#dialog [name=in-act][value=suspend]');
      await boss.click('#dialog .actions .danger');
      const cutOff = [await has(boss, b1, false), !await seen(boss, '#dialog'), await until(bob, (id) => { const e = document.getElementById('license-pane'); return !e.hidden && e.textContent.includes(`건의·문의 기각 (${id})`) && !e.textContent.includes('장난은'); }, b1), (await api(b1)).status === 'rejected', await counted(boss),
        await until(boss, () => document.querySelector('#admin-sum [data-go=suspended] b').textContent === '1')];
      note('기각 + 정지', cutOff);
      check('기각 + 정지: 목록에서 빠지고 회원 화면에 정지와 어느 건 때문인지, 정지 숫자도', cutOff.every(Boolean));
      await bob.click('#license-pane .fb-open');
      await until(bob, () => !document.querySelector('#fb-list .loading'));
      await head(bob, b1);
      check('까닭은 그 건을 펼치면 보임 (정지된 동안에도)', await until(bob, (sel) => document.querySelector(sel).textContent.includes('장난은 받지 않습니다'), `#fb-list .fb-item[data-id="${b1}"]`, 3000));
      await bob.click('#fb-back');
      await papi(boss, 'POST', `admin/members/${await idOf(bob)}/unsuspend`, { ref: 'web-feedback-' + ++refs });
      const b2 = await write(bob, 'ask', '또 ㅋㅋㅋㅋ');
      await unfold(boss, b2);
      await ask(b2);
      await boss.fill('#dialog .in-why', '되풀이');
      await boss.check('#dialog [name=in-act][value=end]');
      await boss.click('#dialog .actions .danger');
      const ended = await has(boss, b2, false) && await until(bob, () => !document.getElementById('license-pane').hidden) && (await api(b2)).member.source === 'none';
      check('기각 + 남은 기간 없애기: 회원은 이용권 화면으로', ended);
      await list(boss, 'closed');
      await unfold(boss, b2);
      await boss.click(row(b2, '.in-work'));
      await has(boss, b2, false);
      await list(boss, 'working');
      await unfold(boss, b2);
      await ask(b2);
      check('되돌린 것을 다시 기각할 때 앞의 까닭이 따라오지 않음', await boss.inputValue('#dialog .in-why') === '');
      await boss.keyboard.press('Escape');
      await list(boss, 'wait');

      // ------------------------------------------------------------ 기각을 그만둠
      const h0 = await write(helper, 'ask', '기각할 뻔한 것');
      await unfold(boss, h0);
      await ask(h0);
      await boss.fill('#dialog .in-why', '보내지 않을 말');
      await boss.keyboard.press('Escape');
      const apart = [await boss.inputValue(row(h0, '.in-reply')) === ''];
      await ask(h0);
      apart.push(await boss.inputValue('#dialog .in-why') === '보내지 않을 말');
      await boss.keyboard.press('Escape');
      await boss.click(row(h0, '.in-work'));
      apart.push(await has(boss, h0, false), !JSON.stringify(await api(h0)).includes('보내지 않을 말'));
      note('기각을 그만둔 뒤', apart);
      check('기각을 그만두면 쓰던 까닭은 기각하는 창에만 남고, 처리중으로 바꿔도 회원에게 안 감', apart.every(Boolean));

      // ------------------------------------------------------------ 못 고르는 것·늦은 처리
      const h1 = await write(helper, 'idea', '관리자가 보낸 것');
      await unfold(boss, h1);
      await ask(h1);
      const picks = () => boss.evaluate(() => ({ off: [...document.querySelectorAll('#dialog [name=in-act]')].filter((x) => x.disabled).map((x) => x.value), on: document.querySelector('#dialog [name=in-act]:checked').value, text: document.getElementById('dialog').textContent }));
      const own = await picks();
      await boss.keyboard.press('Escape');
      const f1 = await write(bob, 'idea', '무료 이용 회원이 보낸 것');
      await boss.route('**/api/admin/feedback/' + f1, async (r) => { const a = await r.fetch(), j = await a.json(); j.item.member = { ...j.item.member, source: 'free', keeps: true }; await r.fulfill({ response: a, json: j }); });
      await unfold(boss, f1);
      await ask(f1);
      const free = await picks();
      await boss.keyboard.press('Escape');
      await boss.unroute('**/api/admin/feedback/' + f1);
      await ask(f1);
      const none = await picks();
      await boss.keyboard.press('Escape');
      note('못 고르는 것', own.off, free.off, none.off);
      check('관리자가 보낸 것은 기각만, 무료 이용이나 이용권이 없는 회원은 기간 없애기를 못 고름 (까닭이 보임)', own.off.join() === 'suspend,end' && own.text.includes('주인과 관리자') && free.off.join() === 'end' && free.text.includes('무료 이용 명단') && none.off.join() === 'end' && none.text.includes('없앨 기간') && [own, free, none].every((x) => x.on === ''));
      await boss.fill(row(f1, '.in-reply'), '넣겠습니다');
      await boss.route('**/api/admin/feedback/' + f1, async (r) => { if (r.request().method() === 'POST') await papi(helper, 'POST', 'admin/feedback/' + f1, { was: 'new', status: 'done', text: '이미 있습니다' }); await r.continue(); });
      await boss.click(row(f1, '.in-done'));
      const late = [await until(boss, () => document.getElementById('toast').textContent.includes('그 사이')), await until(boss, (sel) => { const e = document.querySelector(sel); return !!e && e.textContent.includes('이미 있습니다'); }, row(f1)), (await api(f1)).messages.length === 2, await boss.inputValue(row(f1, '.in-reply')) === '넣겠습니다'];
      await boss.unroute('**/api/admin/feedback/' + f1);
      note('다른 사람이 먼저', late, await notice(boss));
      check('다른 사람이 먼저 처리함: 까닭이 알림으로, 그 답이 보이고 쓰던 글은 그대로, 두 번 처리되지 않음', late.every(Boolean));

      const b3 = await write(bob, 'bug', '곧 지울 글');
      await unfold(boss, b3);
      await boss.fill(row(b3, '.in-reply'), '답을 쓰던 중');
      await papi(bob, 'DELETE', 'feedback/' + b3);
      const erased = [await has(boss, b3, false), (await notice(boss)).includes('없는 건의·문의')];
      note('쓰는 사이 지움', erased, await notice(boss));
      check('답을 쓰는 사이 보낸 사람이 지우면 줄이 사라지고 까닭을 알림', erased.every(Boolean));

      // ------------------------------------------------------------ 끊긴 동안
      await boss.context().setOffline(true);
      await boss.evaluate(() => window.stop());
      const h2 = await write(helper, 'idea', '끊긴 사이에 온 것');
      await sleep(300);
      const unseen = !(await rows(boss)).includes(h2);
      await boss.context().setOffline(false);
      const caughtUp = await until(boss, (sel) => !!document.querySelector(sel), row(h2), 15000);
      note('끊긴 동안 온 문의', unseen, caughtUp);
      check('다시 붙으면 끊긴 동안 온 문의가 보임', unseen && caughtUp && await counted(boss));

      // ------------------------------------------------------------ 회원 창·사진
      await inbox(boss);
      const a3 = await write(ann, 'idea', '이렇게 해 주세요');
      await ann.evaluate(async (id) => { const c = document.createElement('canvas'); c.width = 300; c.height = 200; c.getContext('2d').fillRect(0, 0, 300, 200); const b = await new Promise((r) => c.toBlob(r, 'image/jpeg')); await fetch(`/api/feedback/${id}/pics`, { method: 'POST', headers: { 'X-Jamsu': '1' }, body: b }); }, a3);
      const tagged = await until(boss, (sel) => { const e = document.querySelector(sel); return !!e && e.textContent.includes('사진 1'); }, row(a3, '.fb-head'));
      await unfold(boss, a3);
      await unfold(boss, a2);
      const warns = [await seen(boss, row(a3, '.in-note')), await seen(boss, row(a2, '.in-note'))];
      check('이용권·입금이 아닌 것에만 "앱에서도 보입니다"', warns[0] && !warns[1]);
      await boss.click(row(a3, '.in-name'));
      const card = await until(boss, () => { const h = document.querySelector('#dialog h2'); return !!h && h.textContent.startsWith('Ann') && document.getElementById('dialog').textContent.includes('기간 늘리기'); });
      await boss.keyboard.press('Escape');
      check('닉네임을 누르면 회원 창', card);
      const pic = await until(boss, (sel) => { const i = document.querySelector(sel); return !!i && i.naturalWidth === 300; }, row(a3, '.fb-shot img'));
      await boss.click(row(a3, '.fb-shot'));
      const big = await until(boss, () => { const i = document.querySelector('#dialog img'); return !!i && i.naturalWidth === 300; });
      await boss.keyboard.press('Escape');
      await shot(boss, 'inbox');
      await boss.click(row(a3, '.in-clear'));
      await boss.click('#dialog .actions .danger');
      const wiped = await until(boss, (sel) => !document.querySelector(sel), row(a3, '.fb-shot')) && !await seen(boss, row(a3, '.in-clear')) && await pics(ann, a3) === 0;
      note('사진', tagged, pic, big, wiped);
      check('사진: 접은 줄에 몇 장인지, 누르면 크게, [사진 지우기] 로 사진만 지움', tagged && pic && big && wiped && (await rows(boss)).includes(a3));

      // ------------------------------------------------------------ 로그아웃하고 다른 운영자가 (화면을 새로 불러오지 않는 로그인)
      await main(helper);
      await inbox(helper);
      await unfold(helper, a3);
      await helper.fill(row(a3, '.in-reply'), '헬퍼가 쓰던 답');
      await helper.click(row(a3, '.in-reject'));
      await helper.fill('#dialog .in-why', '헬퍼가 쓰던 까닭');
      await helper.keyboard.press('Escape');
      await signOut(helper);
      await helper.fill('#dev-name', 'WebAdmin');
      await helper.click('#btn-dev');
      await helper.waitForSelector('#main:not([hidden])');
      await inbox(helper);
      await unfold(helper, a3);
      const carried = [await helper.inputValue(row(a3, '.in-reply'))];
      await helper.click(row(a3, '.in-reject'));
      await helper.waitForSelector('#dialog .in-why');
      carried.push(await helper.inputValue('#dialog .in-why'));
      await helper.keyboard.press('Escape');
      note('다음 사람의 칸', carried);
      check('로그아웃하면 쓰던 답과 까닭이 다음에 로그인한 운영자에게 안 보임', carried.join() === ',');
      await helper.context().close();

      // ------------------------------------------------------------ 폰의 운영 탭 (설정이 회원에게 붙으므로 맨 끝)
      const a4 = await write(ann, 'bug', 'https://example.com/' + 'x'.repeat(160) + '\n' + '길게 적은 글 '.repeat(30));
      const tiny = await open('WebAdmin', PHONE);
      const tight = [];
      for (const [lang, scale] of [['ko', 'normal'], ['ko', 'huge'], ['en', 'huge']]) {
        await papi(tiny, 'POST', 'settings', { lang, textScale: scale });
        await main(tiny);
        await inbox(tiny);
        await unfold(tiny, a4);
        const over = () => tiny.evaluate(() => {
          const out = [...document.querySelectorAll('#admin *, #dialog *')].filter((e) => e.getClientRects().length && (e.getBoundingClientRect().right > innerWidth + 0.5 || e.getBoundingClientRect().left < -0.5)).map((e) => e.className || e.tagName);
          for (const e of document.querySelectorAll('.admin-tab, #admin-sum button, #admin-sum span, #in-list button:not(.fb-head), #in-chips button, #dialog button')) if (e.getClientRects().length && e.scrollWidth > e.clientWidth) out.push('잘림 ' + e.textContent);
          for (const e of [document.documentElement, document.getElementById('admin-body'), document.getElementById('dialog')]) if (e.scrollWidth > e.clientWidth) out.push('폭 ' + (e.id || e.tagName) + ' ' + e.scrollWidth + '/' + e.clientWidth);
          return out;
        });
        const bad = await over();
        await shot(tiny, `inbox-${lang}-${scale}`);
        await tiny.click(row(a4, '.in-reject'));
        await tiny.waitForSelector('#dialog .in-why');
        tight.push([lang, scale, bad, await over(), await tiny.evaluate(() => [document.querySelectorAll('.admin-tab').length, document.querySelectorAll('#admin-sum button').length, new Set([...document.querySelectorAll('.admin-tab')].map((e) => Math.round(e.getBoundingClientRect().top))).size].join())]);
        await shot(tiny, `inbox-decline-${lang}-${scale}`);
      }
      note('360px 운영 탭', tight);
      check('360px·아주 크게·영어: 탭 여섯(한 줄)·숫자 여섯·펼친 건·기각하는 창이 안 넘침', tight.every(([, , a, b, n]) => !a.length && !b.length && n === '6,6,1'));
    }

    check('화면 오류 없음', problems.length === 0);
    if (problems.length) note(problems.slice(0, 5));
  } finally {
    if (problems.length) note('문제', problems.slice(0, 8));
    await browser.close();
  }
  const bad = results.filter((r) => !r[1]);
  console.log(`RESULT feedback ${results.length - bad.length}/${results.length}${bad.length ? ' 실패: ' + JSON.stringify(bad.map((r) => r[0])) : ''}`);
  process.exit(bad.length ? 1 : 0);
})().catch((e) => { console.log('FAIL', e); process.exit(1); });
