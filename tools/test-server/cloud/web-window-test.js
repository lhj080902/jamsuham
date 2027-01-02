// 웹: 서버 창(1.21.6+ 다이얼로그)을 게임 화면처럼 그리고 누르기 (3.16.0, Playwright). 창은 시험 서버의 window 장면(../window.js)이 도스온라인처럼 그림 글자로 만들어 0.45초마다 다시 보낸다.
// 컴퓨터: 정수 배·자리·색, 설명과 손 모양, 누르기, 막 밀린 줄·막 바뀐 창 누르기, 목록↔그림 기억, 진짜 단추, 그릴 수 없는 창의 까닭, 그림을 못 받음·늦게 받음, 진짜 상자, 닫기.
// 폰: 폭에 맞춤, 작은 단추는 먼저 커짐, 다시 와도 키운 자리 그대로, 전체 보기, 두 손가락·끌기·두 번(크로미움만), 길게 누르면 설명, 가로로, 뒤로 가기.
// 먼저 띄울 것: 팩 서버 `node ../pack/serve.js 25580 ../pack/window.zip`, `PACK_URL=http://127.0.0.1:25580/window.zip node server.js 1.21.8 <포트> window`,
// 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true)
// 실행: node web-window-test.js <스크린샷 폴더> <포트>   → 끝줄 `RESULT window n/n`. 아이폰 사파리의 엔진으로: ENGINE=webkit
const ENGINE = process.env.ENGINE || 'chromium';
const engine = require('playwright')[ENGINE];
const fs = require('fs');
const S = process.argv[2];
const PORT = process.argv[3];
const BASE = 'http://127.0.0.1:18787/';
const PHONE = { viewport: { width: 360, height: 740 }, deviceScaleFactor: 3, hasTouch: true, isMobile: true };
const DESKTOP = { viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1 };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
// 장면의 자리 (칸): 그림의 왼쪽 위가 (8, 4), 크기 240×126
const RUN = Date.now().toString(36).slice(-6); // 이름에 붙인다: 켜 둔 클라우드에 되풀이해도 앞의 채팅이 섞이지 않게
const X0 = 8, Y0 = 4, W = 240, H = 126;
const TILE = { shop: [52, 49], other: [128, 49], link: [204, 49], nothing: [52, 94], command: [128, 94] };
const SHOP = { first: [110, 40], second: [110, 58], minus: [164, 89], plus: [210, 89], buy: [148, 112], cancel: [214, 112], empty: [60, 100] };
const BG = [28, 36, 70], BLUE = [60, 80, 150], GREEN = [40, 150, 70], ORANGE = [230, 140, 30];

(async () => {
  fs.mkdirSync(S + '/shots', { recursive: true });
  const browser = await engine.launch();
  const results = [];
  const problems = [];
  const check = (name, pass, extra) => { results.push([name, !!pass]); console.log((pass ? '  통과  ' : '  실패  ') + name + (pass || extra === undefined ? '' : ' — ' + JSON.stringify(extra))); };
  const until = (pg, fn, arg, ms = 6000) => pg.waitForFunction(fn, arg, { timeout: ms, polling: 50 }).then(() => true, () => false);
  const shot = (pg, name) => pg.screenshot({ path: `${S}/shots/window-${ENGINE}-${name}.png` });
  const papi = (pg, method, p, body) => pg.evaluate(([method, p, body]) => fetch('/api/' + p, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })
    .then(async (r) => ({ status: r.status, json: await r.json().catch(() => null) })), [method, p, body]);

  let people = 0;
  /** 새 브라우저 창에서 [name] 으로 로그인해 시험 서버에 들어간 화면 */
  async function open(name, device) {
    const nth = ++people;
    name += RUN;
    const ctx = await browser.newContext({ locale: 'ko-KR', colorScheme: 'dark', extraHTTPHeaders: { 'X-Forwarded-For': '10.1.0.' + nth }, ...device });
    const pg = await ctx.newPage();
    pg.setDefaultTimeout(8000);
    pg.on('pageerror', (e) => problems.push(name + ' pageerror: ' + e.message));
    pg.on('console', (m) => { if (m.type() === 'error' && !/^Failed to load resource|^Refused to apply a stylesheet|access control checks/.test(m.text())) problems.push(name + ' console: ' + m.text()); });
    await pg.goto(BASE);
    await pg.waitForSelector('#login:not([hidden])');
    await papi(pg, 'POST', 'login/dev', { name });
    await papi(pg, 'POST', 'terms', { version: 2, age: 'adult' });
    await papi(pg, 'POST', 'settings', { seenNotes: (await papi(pg, 'GET', 'info')).json.version });
    pg.sid = 'win' + nth;
    await papi(pg, 'PUT', 'servers/' + pg.sid, { name: '창 시험', address: '127.0.0.1:' + PORT, walkOnJoin: false });
    await papi(pg, 'POST', `servers/${pg.sid}/start`, {});
    await pg.goto(BASE);
    await pg.waitForSelector('.server');
    await pg.click('.server');
    if (!await lines(pg, 'READY', 1, 30000)) throw new Error('서버에 못 들어감: ' + await pg.textContent('#s-status').catch(() => '?'));
    return pg;
  }
  /** 채팅에 [text] 가 든 줄이 [n] 개 이상이 될 때까지 */
  const lines = (pg, text, n = 1, ms = 6000) => until(pg, ([text, n]) => [...document.querySelectorAll('#chat .line')].filter((l) => l.textContent.includes(text)).length >= n, [text, n], ms);
  const count = (pg, text) => pg.evaluate((text) => [...document.querySelectorAll('#chat .line')].filter((l) => l.textContent.includes(text)).length, text);
  const say = (pg, text) => papi(pg, 'POST', `servers/${pg.sid}/chat`, { text });
  const picture = (pg, ms) => until(pg, () => { const c = document.querySelector('#dialog .win canvas'); return !!c && c.getClientRects().length > 0 && c.width > 50; }, null, ms);
  const list = (pg, ms) => until(pg, () => !document.querySelector('#dialog .win') && !!document.querySelector('#dialog .items.dlg'), null, ms);
  const closed = (pg, ms) => until(pg, () => document.getElementById('shade').hidden, null, ms);
  const reason = (pg) => pg.evaluate(() => (document.querySelector('#dialog .win-why') || {}).textContent || '');
  /** 칸 → 화면의 자리 */
  const at = (pg, [x, y]) => pg.evaluate(([x, y, X0, Y0, W, H]) => { const r = document.querySelector('.win canvas').getBoundingClientRect(); return [r.left + ((x - X0) / W) * r.width, r.top + ((y - Y0) / H) * r.height]; }, [x, y, X0, Y0, W, H]);
  const color = (pg, [x, y]) => pg.evaluate(([x, y, X0, Y0, W, H]) => { const c = document.querySelector('.win canvas'); return [...c.getContext('2d').getImageData(Math.floor(((x - X0 + 0.5) / W) * c.width), Math.floor(((y - Y0 + 0.5) / H) * c.height), 1, 1).data].slice(0, 3); }, [x, y, X0, Y0, W, H]);
  const near = (a, b) => a.every((v, i) => Math.abs(v - b[i]) <= 3);
  const becomes = async (pg, spot, want, ms = 6000) => { for (const t = Date.now(); Date.now() - t < ms; await sleep(60)) if (near(await color(pg, spot).catch(() => [0, 0, 0]), want)) return true; return false; };
  const size = (pg) => pg.evaluate(() => { const r = document.querySelector('.win canvas').getBoundingClientRect(); return [r.width, r.height].map((v) => Math.round(v * 10) / 10); });
  const press = async (pg, spot) => pg.mouse.click(...await at(pg, spot));
  const tap = async (pg, spot) => pg.touchscreen.tap(...await at(pg, spot));
  /** 장면의 창 [what] 을 띄우고 연다 (이미 메뉴 창이 떠 있으면 그 안에서 바뀐다) */
  const show = async (pg, what) => {
    await say(pg, what);
    if (!await pg.isHidden('#shade')) return;
    await pg.waitForSelector('#s-menu:not([hidden])');
    await pg.click('#btn-menu', { timeout: 1500 }).catch(() => {}); // 앞 창이 막 닫힌 뒤면 저절로 떠서 이 단추를 덮는다
  };
  const button = (pg, text) => pg.locator('#dialog .actions button', { hasText: text });
  /** 사람처럼 채팅칸에 쳐서 보낸다 */
  const type = async (pg, text) => { await pg.fill('#input', text); await pg.press('#input', 'Enter'); };
  const calm = () => sleep(450); // 막 바뀐 창은 잠깐 눌리지 않는다
  /** 시계를 멈춘다: 그 뒤에 뜬 그림은 모두 '막 바뀐 것' 이다 */
  const freeze = (pg) => pg.evaluate(() => { const t = performance.now(); performance.now = () => t; });
  const thaw = (pg) => pg.evaluate(() => { delete performance.now; });
  /** 화면이 가진 창이 [ok] 일 때까지, 그리고 그것이 그려질 때까지 */
  const drawn = async (pg, ok) => {
    for (const t = Date.now(); Date.now() - t < 4000; await sleep(40)) {
      const w = await pg.evaluate(async () => { const { state } = await import('/state.js'); return [...state.sessions.values()].map((s) => s.window)[0]; });
      if (w && ok(w)) { await sleep(100); return true; }
    }
    return false;
  };
  /** 상품 [a] 가 [b] 보다 위일 때까지 */
  const order = (pg, a, b) => drawn(pg, (w) => { const s = JSON.stringify(w.body); return s.includes(a) && s.indexOf(a) < s.indexOf(b); });
  /** 진짜 단추의 누르는 번호가 [n] 부터일 때까지 */
  const from = (pg, n) => drawn(pg, (w) => w.buttons.length > 0 && w.buttons[0].p === n);
  const leave = async (pg) => { await papi(pg, 'POST', `servers/${pg.sid}/stop`, {}); await pg.context().close(); };
  const shut = async (pg) => { await say(pg, 'clear'); await closed(pg); await until(pg, () => document.getElementById('s-menu').hidden); };

  // ------------------------------------------------------------ 컴퓨터
  async function computer() {
    const pc = await open('Pc', DESKTOP);
    await freeze(pc);
    await show(pc, 'main');
    check('창이 그림으로 뜸', await picture(pc, 12000), await reason(pc));
    const s1 = await size(pc);
    check('정수 배로, 그림만큼 넓은 창 (한 칸 3px)', s1[0] === W * 3 && s1[1] === H * 3, s1);
    check('그림이 화면 안에', await pc.evaluate(() => { const r = document.getElementById('dialog').getBoundingClientRect(); const d = document.getElementById('dialog'); return r.left >= 0 && r.top >= 0 && r.right <= innerWidth && r.bottom <= innerHeight && d.scrollHeight <= d.clientHeight + 1; }));
    const c1 = [await color(pc, [200, 20]), await color(pc, TILE.shop), await color(pc, TILE.nothing)];
    check('배경과 단추가 게임의 그 자리에', near(c1[0], BG) && near(c1[1], BLUE) && near(c1[2], BLUE), c1);
    check('글자도 그려짐', await pc.evaluate(() => { const c = document.querySelector('.win canvas'); const k = c.width / 240; const d = c.getContext('2d').getImageData(12 * k, 8 * k, 60 * k, 10 * k).data; let n = 0; for (let i = 0; i < d.length; i += 4) if (d[i] > 240 && d[i + 1] > 240 && d[i + 2] > 240) n++; return n > 100; }));
    await shot(pc, 'main');
    await pc.mouse.move(...await at(pc, TILE.shop));
    const tip = await until(pc, () => { const t = document.querySelector('.win-tip'); return !!t && t.getClientRects().length > 0 && t.getBoundingClientRect().width > 20; });
    check('마우스를 올리면 설명과 손 모양', tip && await pc.evaluate(() => getComputedStyle(document.querySelector('.win')).cursor) === 'pointer');
    await shot(pc, 'tip');
    await pc.mouse.move(...await at(pc, [200, 20]));
    check('빈 곳이면 없어짐', await until(pc, () => !document.querySelector('.win-tip') && getComputedStyle(document.querySelector('.win')).cursor !== 'pointer'));
    await press(pc, TILE.shop);
    await sleep(600);
    check('막 뜬 창은 눌리지 않음', await count(pc, 'CLICK') === 0);
    await thaw(pc);
    await calm();
    await press(pc, TILE.shop);
    const marked = await until(pc, () => !!document.querySelector('.win-mark'), null, 1000);
    check('누르면 그 단추에 테두리가 잠깐', marked && await until(pc, () => !document.querySelector('.win-mark'), null, 2000));
    check('누른 것이 서버에', await lines(pc, 'CLICK open:shop 새것'));
    check('다음 창으로 이어서 바뀜', await becomes(pc, SHOP.cancel, [90, 90, 90]) && near(await color(pc, [122, 106]), GREEN), await color(pc, SHOP.cancel));
    await shot(pc, 'shop');
    await calm();
    await press(pc, SHOP.second);
    check('상품 고르기', await lines(pc, 'CLICK pick:다이버 인형 새것'));
    check('고른 상품이 밝아짐', await becomes(pc, SHOP.second, [91, 97, 121], 3000), await color(pc, SHOP.second));
    for (let i = 0; i < 2; i++) await press(pc, SHOP.plus);
    check('이어서 두 번 눌러도 두 번 다', await lines(pc, 'CLICK plus', 2));
    await drawn(pc, (w) => JSON.stringify(w.body).includes('3개')); // 값이 바뀐 창이 다시 올 때까지 — 바뀌기 전의 [교환하기] 는 눌리지 않는다
    await calm();
    await press(pc, SHOP.buy);
    check('교환하기', await lines(pc, 'CLICK buy'));
    // 누르는 순간 서버가 보내던 창과 엇갈리면 '옛것 1' 이 된다 (게임도 같음) — 그보다 오래된 것은 안 된다
    const olds = await pc.evaluate(() => [...document.querySelectorAll('#chat .line')].map((l) => /옛것 (\d+)/.exec(l.textContent)).filter(Boolean).map((m) => Number(m[1])));
    check('옛 창의 것을 누른 적 없음', olds.every((n) => n <= 1), olds);
    await press(pc, SHOP.empty);
    await sleep(700);
    check('빈 곳을 누르면 아무 일 없음', await count(pc, 'CLICK') === 5, await count(pc, 'CLICK'));

    // 그사이 창이 바뀐 답
    await pc.route('**/window/press', (r) => r.fulfill({ json: { ok: true, result: 'changed' } }));
    await press(pc, SHOP.plus);
    check('그사이 바뀌었으면 누르지 않았다고 알림', await until(pc, () => !document.getElementById('toast').hidden && document.getElementById('toast').textContent.includes('누르지 않았습니다')));
    await pc.unroute('**/window/press');

    // 목록 ↔ 그림
    await button(pc, '목록으로').click();
    check('버튼 목록으로', await list(pc) && await pc.evaluate(() => [...document.querySelectorAll('#dialog .item')].some((b) => b.textContent.includes('럭키박스'))));
    await pc.goto(BASE);
    await pc.waitForSelector('#s-menu:not([hidden])', { timeout: 15000 });
    await pc.click('#btn-menu');
    check('새로 불러와도 목록 그대로', await list(pc));
    await button(pc, '그림으로').click();
    check('다시 그림으로', await picture(pc) && await pc.evaluate(() => !JSON.stringify({ ...localStorage }).includes('럭키')));

    // 닫기
    await pc.keyboard.press('Escape');
    check('Esc 는 화면만 닫음', await closed(pc) && await count(pc, 'CLICK back') === 0);
    await type(pc, '/open main');
    check('명령어로 연 다른 창은 바로 뜸', await picture(pc) && await becomes(pc, TILE.link, BLUE));
    await pc.keyboard.press('Escape');
    await closed(pc);
    await type(pc, '/w 친구 안녕');
    await lines(pc, 'CMD /w 친구 안녕');
    await sleep(1700);
    check('화면만 닫아 둔 창은 귓말을 보내도 튀어나오지 않음', await pc.isHidden('#shade') && await pc.isVisible('#btn-menu'));
    for (const nth of ['', ' (한 번 더 — 창이 똑같아서 소식이 오지 않는다)']) {
      await type(pc, '/shop');
      check('창을 여는 명령어를 치면 뜸' + nth, await picture(pc) && await becomes(pc, SHOP.cancel, [90, 90, 90]));
      await pc.keyboard.press('Escape');
      await closed(pc);
    }
    await pc.click('#btn-menu');
    await picture(pc);
    await button(pc, '메뉴 닫기').click();
    check('[메뉴 닫기] 는 게임의 ESC: 위 창이 이어서 뜸', await lines(pc, 'CLICK back') && await picture(pc) && await becomes(pc, TILE.link, BLUE));

    // 누르고 있는 사이 다른 창으로 바뀌면, 떼는 자리에 있는 새 창의 단추는 눌리지 않는다
    await pc.mouse.move(...await at(pc, SHOP.plus));
    await pc.mouse.down();
    const was = await count(pc, 'CLICK');
    await say(pc, 'shop');
    await becomes(pc, SHOP.cancel, [90, 90, 90]);
    await calm();
    await pc.mouse.up();
    await sleep(700);
    check('누르고 있는 사이 바뀐 창은 떼도 눌리지 않음', await count(pc, 'CLICK') === was);

    // 줄이 밀리면 보던 상품이 나간다: 럭키박스·다이버 인형·항공권 → 항공권·럭키박스·다이버 인형 → 다이버 인형·항공권·럭키박스
    const dolls = await count(pc, 'CLICK pick:다이버 인형');
    await pc.mouse.move(...await at(pc, SHOP.second));
    await pc.mouse.down();
    await say(pc, 'slide');
    const slid = await order(pc, '항공권', '럭키박스');
    await calm();
    await pc.mouse.up();
    check('누르고 있는 사이 줄이 밀려도 손가락을 댈 때 보던 상품', slid && await lines(pc, 'CLICK pick:다이버 인형', dolls + 1) && await count(pc, 'CLICK pick:럭키박스') === 0);
    await calm();
    await freeze(pc);
    await say(pc, 'slide');
    const slid2 = await order(pc, '다이버 인형', '항공권');
    const bought = async () => [await count(pc, 'CLICK pick:럭키박스'), await count(pc, 'CLICK pick:항공권')];
    const had = await bought();
    await press(pc, SHOP.second);
    await sleep(700);
    const now = await bought();
    check('막 밀린 줄을 누르면 밀리기 전에 그 자리에서 보던 상품', slid2 && now[0] === had[0] + 1 && now[1] === had[1], [had, now]);
    await thaw(pc);

    // 이어서 두 번 누른 [상점] 의 둘째가, 그 자리에 온 상점의 상품을 사지 않는다 (제목이 같은 창)
    await show(pc, 'main');
    await becomes(pc, TILE.link, BLUE);
    await calm();
    const before = await count(pc, 'CLICK');
    await freeze(pc);
    await press(pc, [52, 58]);
    await becomes(pc, SHOP.cancel, [90, 90, 90]);
    await press(pc, [52, 58]);
    await sleep(700);
    check('이어서 두 번 눌러도 막 바뀐 창의 것은 눌리지 않음', await count(pc, 'CLICK open:shop') >= 1 && await count(pc, 'CLICK') === before + 1 && await pc.isHidden('#toast'), await count(pc, 'CLICK') - before);
    // 그림의 크기나 자리가 막 바뀌었으면 어디를 보고 눌렀는지 알 수 없다
    await thaw(pc);
    await calm();
    await freeze(pc);
    await pc.setViewportSize({ width: 1000, height: 640 });
    await sleep(200);
    await press(pc, SHOP.plus);
    await sleep(700);
    check('그림의 크기가 막 바뀌었으면 눌리지 않음', await count(pc, 'CLICK') === before + 1 && (await size(pc))[0] === W * 2, await size(pc));
    await thaw(pc);
    const plus = await at(pc, SHOP.plus);
    await pc.setViewportSize(DESKTOP.viewport);
    await sleep(600);
    await pc.mouse.move(...plus);
    await pc.mouse.down();
    await pc.setViewportSize({ width: 1000, height: 640 });
    await sleep(600);
    await pc.mouse.up();
    await sleep(700);
    check('누르고 있는 사이 그림의 크기가 바뀌어도 눌리지 않음', await count(pc, 'CLICK') === before + 1 && JSON.stringify(await at(pc, SHOP.plus)) === JSON.stringify(plus), [await at(pc, SHOP.plus), plus]);
    await pc.setViewportSize(DESKTOP.viewport);

    // 진짜 단추·닫을 수 없는 창
    await show(pc, 'real');
    check('진짜 단추는 그림 아래에', await until(pc, () => document.querySelectorAll('#dialog .win-btns button').length === 3) && await pc.evaluate(() => { const [a, b, c] = [...document.querySelectorAll('.win-btns button')].map((x) => x.getBoundingClientRect()); return a.top === b.top && c.top > a.top && a.top > document.querySelector('.win').getBoundingClientRect().bottom - 1; }));
    check('단추의 자리만큼 그림이 작아져 화면 안에', await until(pc, (w) => { const d = document.getElementById('dialog'), r = d.getBoundingClientRect(); return r.top >= 0 && r.bottom <= innerHeight && d.scrollHeight <= d.clientHeight + 1 && document.querySelector('.win canvas').getBoundingClientRect().width === w; }, W * 3) , [await size(pc), await pc.evaluate(() => [innerHeight, document.getElementById('dialog').getBoundingClientRect().height])]);
    await shot(pc, 'real');
    await calm();
    await pc.locator('#dialog .win-btns button', { hasText: '둘' }).click();
    check('진짜 단추 누르기', await lines(pc, 'CLICK real:b'));
    await pc.evaluate(() => { window.kept = [...document.querySelectorAll('#dialog .win-btns button')]; });
    await calm();
    await freeze(pc);
    await say(pc, 'more');
    check('누르는 번호가 밀려도 진짜 단추는 그대로 두고', await from(pc, 1) && await pc.evaluate(() => window.kept.length === 3 && window.kept.every((b) => b.isConnected)));
    await pc.locator('#dialog .win-btns button', { hasText: '둘' }).click();
    check('… 막 밀렸을 때 눌러도 그 단추', await lines(pc, 'CLICK real:b', 2) && await count(pc, 'CLICK real:a') === 0);
    await thaw(pc);
    await calm();
    await pc.locator('#dialog .win-btns button', { hasText: '둘' }).click();
    check('… 그 뒤에 눌러도 그 단추', await lines(pc, 'CLICK real:b', 3) && await count(pc, 'CLICK real:a') === 0);
    // 이어지는 물음의 단추가 앞 물음과 똑같이 생겼어도 (이어서 두 번 누른 [예] 가 다음 물음에도 [예] 하지 않게)
    await show(pc, 'ask');
    await pc.waitForSelector('#dialog .win-btns button:has-text("예")');
    await calm();
    await freeze(pc);
    await show(pc, 'ask2');
    const asked = await drawn(pc, (w) => JSON.stringify(w.body).includes('다른 것도'));
    await pc.locator('#dialog .win-btns button', { hasText: '예' }).click();
    await sleep(700);
    check('막 뜬 다음 창의 진짜 단추도 눌리지 않음', asked && await count(pc, 'CLICK yes') === 0 && await pc.isHidden('#toast'));
    await thaw(pc);
    await calm();
    await pc.locator('#dialog .win-btns button', { hasText: '예' }).click();
    check('… 조금 뒤에는 눌림', await lines(pc, 'CLICK yes2') && await count(pc, 'CLICK yes') === 1);
    await show(pc, 'stuck');
    check('닫을 수 없는 창은 [메뉴 닫기] 가 흐림', await until(pc, () => [...document.querySelectorAll('#dialog .actions button')].some((b) => b.textContent === '메뉴 닫기' && b.disabled)) && await picture(pc));

    // 그릴 수 없는 창
    for (const [what, text] of [['input', '칸이 있는 창'], ['many', '너무 커서'], ['hole', '알 수 없는 글자']]) {
      await show(pc, what);
      check(`그릴 수 없으면 목록과 까닭 (${what})`, await until(pc, (text) => ((document.querySelector('#dialog .win-why') || {}).textContent || '').includes(text), text) && await list(pc), await reason(pc));
    }
    await show(pc, 'bare');
    check('본문 없이 단추만 있는 창은 까닭 없이 목록으로 (그리면 까만 빈 화면이다)', await until(pc, () => !document.querySelector('#dialog .win-why') && [...document.querySelectorAll('#dialog .items.dlg button.item')].some((b) => b.textContent.includes('첫째'))) && await list(pc) && !await pc.locator('#dialog button', { hasText: '그림으로' }).count(), await reason(pc));
    await pc.locator('#dialog .items.dlg button.item', { hasText: '둘째' }).click();
    check('그 목록에서 누르기', await lines(pc, 'CLICK bare:둘째'));
    await show(pc, 'main');
    check('그릴 수 있는 창이 오면 다시 그림', await picture(pc));

    // 진짜 상자가 위에 (창이 다시 오면 상자를 덮으므로 멈추고)
    await say(pc, 'stop');
    await lines(pc, 'OK stop');
    await say(pc, 'chest');
    check('진짜 상자가 열리면 상자의 목록', await until(pc, () => !document.querySelector('#dialog .win') && !!document.querySelector('#dialog .items:not(.dlg)')));
    await shut(pc);

    // 그림 글자 끔
    const entry = (on) => papi(pc, 'PUT', 'servers/' + pc.sid, { name: '창 시험', address: '127.0.0.1:' + PORT, walkOnJoin: false, packGlyphs: on });
    await entry(false);
    await show(pc, 'shop');
    check('그림 글자를 껐으면 목록과 까닭', await until(pc, () => ((document.querySelector('#dialog .win-why') || {}).textContent || '').includes('꺼')) && await list(pc), await reason(pc));
    await entry(true);
    check('다시 켜면 그림으로', await picture(pc, 15000));
    await leave(pc);
  }

  // ------------------------------------------------------------ 그림 파일이 안 오거나 늦거나 거절될 때
  async function images() {
    const pc = await open('Img', DESKTOP);
    // 그림 하나를 못 받음 → 목록, 나중에 오면 그림
    await pc.route('**/img/*', (r) => (r.request().url().includes('/img/0?') ? r.abort() : r.continue()));
    await pc.goto(BASE);
    await pc.waitForSelector('.server');
    await show(pc, 'main');
    check('그림 하나를 못 받으면 밀린 그림 대신 목록과 까닭', await until(pc, () => ((document.querySelector('#dialog .win-why') || {}).textContent || '').includes('받지 못해'), null, 12000) && await list(pc), await reason(pc));
    const minute = () => pc.evaluate(() => { const real = Date.now; Date.now = () => real() + 61_000; });
    await pc.evaluate(() => { window.flashed = false; new MutationObserver(() => { if (document.querySelector('#dialog .win')) window.flashed = true; }).observe(document.getElementById('dialog'), { childList: true, subtree: true }); });
    await minute();
    await sleep(2500);
    check('다시 받아 보는 동안에도 목록 그대로 (번쩍이지 않음)', await pc.evaluate(() => !window.flashed) && await list(pc));
    await pc.unroute('**/img/*');
    await minute();
    check('1분 뒤 다시 받아지면 그림으로', await picture(pc, 8000), await reason(pc));
    await shut(pc);

    // 늦게 받음: 5초까지는 받는 중, 그다음은 목록, 오면 그림
    let go;
    const gate = new Promise((r) => { go = r; });
    await pc.route('**/img/*', async (r) => { await gate; await r.continue(); });
    await pc.goto(BASE);
    await pc.waitForSelector('.server');
    await show(pc, 'main');
    check('받는 동안은 받는 중이라고', await until(pc, () => { const w = document.querySelector('#dialog .win'); return !!w && w.textContent.includes('받는 중') && w.getBoundingClientRect().height >= 200 && w.getBoundingClientRect().width >= 400; }));
    await shot(pc, 'wait');
    check('5초가 지나면 목록', await list(pc, 7000) && (await reason(pc)).includes('받는 중'), await reason(pc));
    go();
    check('다 오면 그림으로', await picture(pc, 8000));
    await pc.unroute('**/img/*');
    await shut(pc);

    // 글꼴을 받는 동안에도 진짜 단추는 눌림
    let font;
    const held = new Promise((r) => { font = r; });
    await pc.route('**/unifont.bin*', async (r) => { await held; await r.continue(); });
    await pc.goto(BASE);
    await pc.waitForSelector('.server');
    await show(pc, 'real');
    await pc.waitForSelector('#dialog .win-btns button');
    await calm();
    await pc.locator('#dialog .win-btns button', { hasText: '둘' }).click();
    check('받는 동안에도 진짜 단추는 눌림', await lines(pc, 'CLICK real:b') && await pc.evaluate(() => document.querySelector('#dialog .win canvas').hidden));
    font();
    check('글꼴이 오면 그림으로', await picture(pc, 8000));
    await pc.unroute('**/unifont.bin*');
    await shut(pc);

    // 이어지지 않는 소식(상점의 시계가 1초마다 바뀐다): 다시 붙어서 통째로 받는다
    await show(pc, 'shop');
    await picture(pc);
    await pc.evaluate(async () => { const { state } = await import('/state.js'); for (const s of state.sessions.values()) if (s.window) s.window = { ...s.window, rev: -5 }; });
    check('이어지지 않는 소식이면 다시 받아 그림 그대로', await until(pc, () => { const c = document.querySelector('#dialog .win canvas'); return !!c && !c.hidden; }) && await pc.evaluate(async () => { await new Promise((r) => setTimeout(r, 2500)); const { state } = await import('/state.js'); return [...state.sessions.values()].some((s) => s.window && s.window.rev > 0); }));
    await shut(pc);

    // 붐벼서 거절된 그림(429)은 곧 다시
    let refused = 0;
    await pc.route('**/img/*', (r) => (refused++ < 6 ? r.fulfill({ status: 429, body: '{}' }) : r.continue()));
    await pc.goto(BASE);
    await pc.waitForSelector('.server');
    await show(pc, 'main');
    check(`붐벼서 거절된 그림은 곧 다시 받음`, await picture(pc, 9000), await reason(pc));
    await pc.unroute('**/img/*');
    await shut(pc);

    // 색을 입혀 둔 그림이 한도(여기서는 낮춰서)를 넘으면 비운다: 설명 상자 때문에 비워졌어도 창은 다시 그려진다
    await pc.route('**/window.js*', async (r) => { const res = await r.fetch(); await r.fulfill({ response: res, body: (await res.text()).replace('64 * 1024 * 1024', '142_000') }); });
    await pc.goto(BASE);
    await pc.waitForSelector('.server');
    await show(pc, 'main 0');
    await picture(pc);
    await say(pc, 'shop 0');
    await becomes(pc, SHOP.cancel, [90, 90, 90]);
    await pc.mouse.move(...await at(pc, SHOP.first));
    await pc.waitForSelector('.win-tip');
    await pc.setViewportSize({ width: 1000, height: 640 });
    await sleep(300);
    check('그림 칸을 비운 뒤에도 다시 그림', near(await color(pc, SHOP.cancel), [90, 90, 90]) && near(await color(pc, [200, 20]), BG) && (await size(pc))[0] === W * 2, [await color(pc, SHOP.cancel), await size(pc), problems]);
    await pc.unroute('**/window.js*');
    await leave(pc);
  }

  // ------------------------------------------------------------ 폰
  async function phone() {
    const ph = await open('Ph', PHONE);
    await show(ph, 'main');
    check('폰: 그림으로', await picture(ph, 12000), await reason(ph));
    const s2 = await size(ph);
    const whole = (pg) => until(pg, () => { const r = document.getElementById('dialog').getBoundingClientRect(); return r.left === 0 && r.top === 0 && Math.round(r.right) === innerWidth && Math.round(r.bottom) === innerHeight && document.getElementById('dialog').scrollHeight <= innerHeight + 1; });
    check('폰: 화면을 꽉 채우고 그림은 폭에 꼭 맞게', await whole(ph) && s2[0] === 360, s2);
    await shot(ph, 'phone-main');
    await calm();
    await tap(ph, TILE.shop);
    check('폰: 큰 단추는 한 번에 눌림', await lines(ph, 'CLICK open:shop') && await becomes(ph, SHOP.cancel, [90, 90, 90]));
    await calm();
    await tap(ph, SHOP.plus);
    check('폰: 작은 단추는 먼저 2.5배로', await until(ph, () => document.querySelector('.win canvas').getBoundingClientRect().width > 890) && await count(ph, 'CLICK plus') === 0, await size(ph));
    await sleep(250); // 미끄러지듯 커지는 동안
    const spot = await at(ph, SHOP.plus);
    check('폰: 누른 자리가 화면 안에', spot[0] > 20 && spot[0] < 340, spot);
    await shot(ph, 'phone-zoom');
    await tap(ph, SHOP.plus);
    check('폰: 키운 뒤에는 눌림', await lines(ph, 'CLICK plus'));
    await sleep(1500);
    check('폰: 창이 다시 와도 키운 자리 그대로', JSON.stringify(await at(ph, SHOP.plus)) === JSON.stringify(spot), [spot, await at(ph, SHOP.plus)]);
    await ph.locator('#dialog button', { hasText: '전체 보기' }).tap();
    check('폰: [전체 보기]', await until(ph, () => Math.round(document.querySelector('.win canvas').getBoundingClientRect().width) === 360));

    if (ENGINE === 'chromium') {
      const cdp = await ph.context().newCDPSession(ph);
      const touch = (type, ...points) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: points.map(([x, y], id) => ({ x, y, id })) });
      const mid = [180, 330];
      await touch('touchStart', [150, 330], [210, 330]);
      for (let d = 32; d <= 60; d += 4) await touch('touchMove', [180 - d, 330], [180 + d, 330]);
      await touch('touchEnd');
      const s3 = await size(ph);
      check('폰: 두 손가락으로 키우기', Math.abs(s3[0] - 720) < 8, s3);
      const before = await at(ph, SHOP.empty);
      await touch('touchStart', mid);
      for (let d = 10; d <= 60; d += 10) await touch('touchMove', [mid[0] + d, mid[1]]);
      await touch('touchEnd');
      const after = await at(ph, SHOP.empty);
      check('폰: 끌어서 옮기기', Math.abs(after[0] - before[0] - 60) < 12, [before, after]);
      check('폰: 키우고 끄는 동안 눌린 것 없음', await count(ph, 'CLICK') === 2, await count(ph, 'CLICK'));
      const dbl = async (spot) => { const p = await at(ph, spot); await ph.touchscreen.tap(...p); await ph.touchscreen.tap(...p); };
      await dbl(SHOP.empty);
      check('폰: 빈 곳을 두 번 누르면 처음 크기로', await until(ph, () => Math.round(document.querySelector('.win canvas').getBoundingClientRect().width) === 360), await size(ph));
      await dbl(SHOP.empty);
      check('폰: 다시 두 번 누르면 2.5배', await until(ph, () => Math.round(document.querySelector('.win canvas').getBoundingClientRect().width) === 900), await size(ph));
      await dbl(SHOP.empty);
      await until(ph, () => Math.round(document.querySelector('.win canvas').getBoundingClientRect().width) === 360);
      await calm();
      await dbl([156, 112]); // [교환하기] 위. 커진 뒤에는 같은 자리에 [-] 가 온다
      await sleep(800);
      check('폰: 작은 단추를 이어서 두 번 눌러도 커지기만 함 (커진 자리에 온 다른 단추가 눌리지 않게)', await count(ph, 'CLICK') === 2 && (await size(ph))[0] === 900, [await count(ph, 'CLICK'), await size(ph)]);
      await ph.locator('#dialog button', { hasText: '전체 보기' }).tap();
      await until(ph, () => Math.round(document.querySelector('.win canvas').getBoundingClientRect().width) === 360);
      const hold = await at(ph, SHOP.buy);
      await touch('touchStart', hold);
      const held = await until(ph, () => !!document.querySelector('.win-tip'), null, 2000);
      await shot(ph, 'phone-tip');
      await touch('touchEnd');
      await sleep(500);
      check('폰: 길게 누르면 설명만', held && await count(ph, 'CLICK') === 2 && await ph.evaluate(() => { const r = (document.querySelector('.win-tip') || document.body).getBoundingClientRect(); return r.left >= 0 && r.right <= innerWidth && r.top >= 0; }));
      await tap(ph, SHOP.empty);
      check('폰: 다른 곳을 누르면 설명이 없어짐', await until(ph, () => !document.querySelector('.win-tip')));

      await show(ph, 'real');
      await until(ph, () => document.querySelectorAll('#dialog .win-btns button').length === 3);
      await calm();
      const middle = await ph.evaluate(() => { const r = document.querySelector('.win').getBoundingClientRect(); return [r.left + r.width / 2, r.bottom - 20]; });
      await ph.touchscreen.tap(...middle);
      await ph.touchscreen.tap(...middle);
      await until(ph, () => !document.querySelector('#dialog .win-foot button').hidden);
      await sleep(250);
      const wide = await size(ph);
      await say(ph, 'more');
      check('폰: 진짜 단추의 번호가 밀려도 키운 그대로', await from(ph, 1) && wide[0] > 400 && JSON.stringify(await size(ph)) === JSON.stringify(wide), [wide, await size(ph)]);
      await show(ph, 'shop');
      await becomes(ph, SHOP.cancel, [90, 90, 90]);
      check('폰: 다른 창으로 바뀌면 처음 크기로', (await size(ph))[0] === 360, await size(ph));
      await calm();
      await dbl(SHOP.empty);
      await until(ph, () => Math.round(document.querySelector('.win canvas').getBoundingClientRect().width) === 900);
      await touch('touchStart', mid);
      await touch('touchMove', [mid[0] + 20, mid[1]]);
      await show(ph, 'main');
      await becomes(ph, TILE.link, BLUE);
      await touch('touchMove', [mid[0] + 60, mid[1]]);
      await touch('touchEnd');
      check('폰: 끄는 사이 다른 창으로 바뀌면 앞 창의 키운 자리로 돌아가지 않음', (await size(ph))[0] === 360, await size(ph));
    }

    await show(ph, 'real');
    await until(ph, () => document.querySelectorAll('#dialog .win-btns button').length === 3);
    check('폰: 진짜 단추가 생기면 그림은 남은 자리의 가운데에', await until(ph, () => { const r = document.querySelector('.win canvas').getBoundingClientRect(), w = document.querySelector('.win').getBoundingClientRect(); return Math.abs(r.top - w.top - (w.bottom - r.bottom)) <= 1.5; }), await ph.evaluate(() => [...document.querySelectorAll('.win canvas, .win')].map((e) => { const r = e.getBoundingClientRect(); return [r.top, r.bottom]; })));
    await show(ph, 'shop');
    await becomes(ph, SHOP.cancel, [90, 90, 90]);
    await ph.setViewportSize({ width: 740, height: 360 });
    check('폰: 가로로 돌리면 높이에 맞춰 커짐', await until(ph, () => { const r = document.querySelector('.win canvas').getBoundingClientRect(); const w = document.querySelector('.win').getBoundingClientRect(); return r.width > 500 && r.top >= w.top - 1 && r.bottom <= w.bottom + 1 && r.left >= 0 && r.right <= innerWidth; }) && await whole(ph), await size(ph));
    await shot(ph, 'phone-wide');
    await ph.setViewportSize({ width: 360, height: 740 });
    await ph.goBack();
    check('폰: 뒤로 가기는 창만 닫음', await closed(ph) && await ph.isVisible('#chat'));
    await leave(ph);
  }

  await Promise.all([computer, images, phone].map((part) => part().catch((e) => check(part.name + ' 끝까지 돎', false, String(e.stack || e).slice(0, 600)))));
  check('화면 오류 없음', problems.length === 0, problems.slice(0, 5));
  const ok = results.filter((r) => r[1]).length;
  console.log(`RESULT window ${ok}/${results.length}`);
  await browser.close();
  process.exit(ok === results.length ? 0 : 1);
})();
