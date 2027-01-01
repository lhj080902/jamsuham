// 웹의 건의·문의 시험 (3.13.0, Playwright): 회원이 글과 사진을 보내고, 답을 보고, 덧붙이는 화면.
// 들어가는 곳 셋(이용권 화면·계정 창·바닥글)과 뒤로 가기, 쓰던 글, 사진 줄이기(긴 캡처·방향·투명·읽을 수 없는 것)·붙여넣기·안 올라간 사진만 다시, 소식이 와도 쓰던 칸 그대로, 새 답의 점, 정지, 폰 폭.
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

  /** 새 브라우저 창에서 [name] 으로 로그인한 본 화면 */
  async function open(name, device, ctx) {
    ctx = ctx || await browser.newContext({ locale: 'ko-KR', colorScheme: 'dark', ...(ENGINE === 'chromium' ? { permissions: ['clipboard-read', 'clipboard-write'] } : {}), ...device });
    const pg = await ctx.newPage();
    pg.setDefaultTimeout(8000);
    pg.on('pageerror', (e) => problems.push(name + ' pageerror: ' + e.message));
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
    await pg.waitForSelector('#main:not([hidden])');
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
  /** 바닥글로 건의·문의 화면을 연다 */
  const visit = async (pg) => { await pg.click('#btn-feedback'); await pg.waitForSelector('#fb-list', { state: 'attached' }); await until(pg, () => !document.querySelector('#fb-list .loading')); };
  const form = (pg) => pg.evaluate(() => ({ text: document.getElementById('fb-text').value, kind: (document.querySelector('#fb-kinds .on') || { dataset: {} }).dataset.kind, pics: document.querySelectorAll('#fb-pics .fb-thumb').length }));
  const items = (pg) => pg.evaluate(() => [...document.querySelectorAll('#fb-list .fb-item')].map((e) => ({ id: e.dataset.id, head: e.querySelector('.fb-head').textContent })));
  const head = (pg, id) => pg.click(`#fb-list .fb-item[data-id="${id}"] .fb-head`);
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
    note('이용권 화면·계정 창·바닥글·←', trips);
    check('들어가는 곳 셋: 이용권이 없어도 열리고, 뒤로 가기 한 번에 보던 화면으로', trips.length === 4 && trips.every(Boolean));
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

    // ------------------------------------------------------------ 새 답의 점
    const tablet = await open('Fan', DESKTOP);
    await fan.click('#fb-back');
    const dot = (pg, on) => until(pg, (on) => document.getElementById('btn-account').classList.contains('new') === on, on, 4000);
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
    await pro.route('**/api/feedback/*/pics', (r) => (++uploads === 2 ? r.abort() : r.continue()));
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

    check('화면 오류 없음', problems.length === 0);
    if (problems.length) note(problems.slice(0, 5));
  } finally {
    await browser.close();
  }
  const bad = results.filter((r) => !r[1]);
  console.log(`RESULT feedback ${results.length - bad.length}/${results.length}${bad.length ? ' 실패: ' + JSON.stringify(bad.map((r) => r[0])) : ''}`);
  process.exit(bad.length ? 1 : 0);
})().catch((e) => { console.log('FAIL', e); process.exit(1); });
