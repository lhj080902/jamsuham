// 웹 3.9.0 의 편의·움직임 시험 (Playwright). 폰 360×640·컴퓨터 1280×800 을 따로 열어 본다:
// 창 아래에 붙은 단추, 알림 자리, 화면 움직임과 끄기, 답이 늦을 때의 거품.
// 먼저 띄울 것: 시험 MC 서버 `node server.js 1.21.4 25570 stay`,
// 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true)
// 실행: node web-ui-test.js <스크린샷 폴더>
const { chromium } = require('playwright');
const S = process.argv[2];
const BASE = 'http://127.0.0.1:18787/';
const PHONE = { viewport: { width: 360, height: 640 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true };
const DESKTOP = { viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1 };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

(async () => {
  const browser = await chromium.launch();
  const results = [];
  const problems = [];
  const check = (name, pass) => { results.push([name, !!pass]); console.log((pass ? '  통과  ' : '  실패  ') + name); };
  const note = (...a) => console.log('        ', ...a.map((x) => (typeof x === 'string' ? x : JSON.stringify(x))));
  const papi = (pg, method, p, body) => pg.evaluate(([method, p, body]) => fetch('/api/' + p, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })
    .then(async (r) => ({ status: r.status, json: await r.json().catch(() => null) })), [method, p, body]);

  /** 새 브라우저 창에서 [name] 으로 로그인하고 [servers] = [[id, 이름, 포트]…] 를 넣은 본 화면 */
  async function open(name, device, servers = []) {
    const ctx = await browser.newContext({ locale: 'ko-KR', colorScheme: 'dark', ...device });
    const pg = await ctx.newPage();
    await pg.goto(BASE);
    await pg.waitForSelector('#login:not([hidden])');
    await papi(pg, 'POST', 'login/dev', { name });
    await papi(pg, 'POST', 'terms', { version: 2, age: 'adult' });
    for (const [id, title, port] of servers) await papi(pg, 'PUT', 'servers/' + id, { name: title, address: '127.0.0.1:' + port, walkOnJoin: false });
    pg.on('pageerror', (e) => problems.push(name + ' pageerror: ' + e.message));
    pg.on('console', (m) => { if (m.type() === 'error') problems.push(name + ' console: ' + m.text()); });
    await pg.reload();
    await pg.waitForSelector('#main:not([hidden])');
    if (servers.length) await pg.waitForFunction((n) => document.querySelectorAll('.server').length === n, servers.length);
    return pg;
  }
  const closed = (pg) => pg.waitForSelector('#shade', { state: 'hidden', timeout: 3000 }).then(() => true, () => false);
  /** [sel] 들이 화면에 있는 자리 (안 보이면 null) */
  const rects = (pg, ...sels) => pg.evaluate((sels) => sels.map((s) => {
    const e = document.querySelector(s);
    const r = e && e.getClientRects().length ? e.getBoundingClientRect() : null;
    return r && { l: r.left, t: r.top, r: r.right, b: r.bottom };
  }), sels);
  const apart = (a, b) => !!a && !!b && (a.r <= b.l || b.r <= a.l || a.b <= b.t || b.b <= a.t);
  /** 지금 돌고 있는 움직임의 이름들 */
  const moving = (pg) => pg.evaluate(() => document.getAnimations().map((a) => a.animationName || a.transitionProperty));
  const toast = async (pg, text) => { await pg.evaluate((text) => import('/ui.js').then((m) => m.toast(text)), text); await sleep(200); }; // (떠오르는 움직임이 끝난 뒤의 자리를 잰다)

  try {
    // ------------------------------------------------------------ 창 아래 단추
    const phone = await open('UiPhone', PHONE, [['u1', '첫째 서버', 25570]]);
    await phone.tap('.server');
    await phone.waitForSelector('#session:not([hidden])');
    await phone.tap('#btn-edit');
    await phone.waitForSelector('.dialog textarea');
    const spot = () => phone.evaluate(() => {
      const d = document.getElementById('dialog'), b = [...d.querySelectorAll('.actions button')], save = b[b.length - 1], r = save.getBoundingClientRect();
      const row = d.querySelector('.actions').getBoundingClientRect(), box = d.getBoundingClientRect();
      const before = d.querySelector('.actions').previousElementSibling.getBoundingClientRect();
      return { text: save.textContent, top: Math.round(r.top), inside: r.top >= 0 && r.bottom <= innerHeight, hit: document.elementFromPoint((r.left + r.right) / 2, (r.top + r.bottom) / 2) === save,
        more: d.scrollHeight - d.clientHeight, at: d.scrollTop, lastFree: before.bottom <= row.top + 1,
        first: b[0].textContent, firstLeft: Math.round(b[0].getBoundingClientRect().left - box.left), wide: d.scrollWidth <= d.clientWidth };
    });
    const top = await spot();
    await phone.evaluate(() => { document.getElementById('dialog').scrollTop = 200; });
    const mid = await spot();
    await phone.evaluate(() => { const d = document.getElementById('dialog'); d.scrollTop = d.scrollHeight; });
    const end = await spot();
    await sleep(200);
    await phone.screenshot({ path: S + '/shots/ui-edit-phone.png' });
    note('서버 설정 창(360×640)', top, '· 중간', mid, '· 끝', end);
    check('서버 설정 창: 열자마자 [저장] 이 화면 안에 보이고 눌리는 자리', top.text === '저장' && top.more > 100 && top.inside && top.hit && top.wide);
    check('서버 설정 창: 내용을 내려도 [저장] 은 그 자리, 끝까지 내리면 마지막 줄이 단추에 안 가림', mid.at === 200 && mid.top === top.top && mid.hit && end.top === top.top && end.lastFree && end.hit);
    check('서버 설정 창: [삭제] 는 왼쪽 끝에 떨어져 있음', top.first === '삭제' && top.firstLeft <= 20);
    await phone.keyboard.press('Escape');
    await closed(phone);

    await phone.tap('#btn-account');
    await phone.waitForSelector('#lic-section');
    const acct = () => phone.evaluate(() => {
      const d = document.getElementById('dialog'), row = d.querySelector('.actions');
      const leave = [...d.querySelectorAll('button')].find((b) => b.textContent === '회원 탈퇴');
      const r = leave && leave.getBoundingClientRect();
      return { row: [...row.querySelectorAll('button')].map((b) => b.textContent), below: !!r && r.top >= row.getBoundingClientRect().top, apart: !!leave && !row.contains(leave),
        hit: !!r && document.elementFromPoint((r.left + r.right) / 2, (r.top + r.bottom) / 2) === leave, last: !!leave && leave.nextElementSibling === row };
    });
    const acctTop = await acct();
    await phone.evaluate(() => { const d = document.getElementById('dialog'); d.scrollTop = d.scrollHeight; });
    const acctEnd = await acct();
    note('계정 창', acctTop, '· 끝', acctEnd);
    check('계정 창: 아래 줄은 [로그아웃][닫기], [회원 탈퇴] 는 내용의 맨 끝 (열었을 때는 안 보임)', acctTop.row.join() === '로그아웃,닫기' && acctTop.apart && acctTop.below && !acctTop.hit && acctEnd.last && acctEnd.hit);
    await phone.keyboard.press('Escape');
    await closed(phone);

    // ------------------------------------------------------------ 알림 자리
    await toast(phone, '채팅을 보내지 못했습니다. 접속이 끊겨 있습니다.');
    const [t1, send] = await rects(phone, '#toast', '#send');
    const through = await phone.evaluate(() => { const r = document.getElementById('toast').getBoundingClientRect(); const e = document.elementFromPoint((r.left + r.right) / 2, (r.top + r.bottom) / 2); return !!e && e.id !== 'toast'; });
    await phone.screenshot({ path: S + '/shots/ui-toast-phone.png' });
    await phone.tap('[data-tab="move"]');
    const [t2, pad] = await rects(phone, '#toast', '#p-move .pad-row');
    await phone.tap('[data-tab="status"]');
    const [t3] = await rects(phone, '#toast');
    await phone.tap('[data-tab="chat"]');
    await phone.tap('#btn-edit');
    await phone.waitForSelector('.dialog textarea');
    await toast(phone, '서버 주소를 입력해 주세요');
    const [t4, row4] = await rects(phone, '#toast', '#dialog .actions');
    note('알림', t1, '· 입력칸', send, '· 지도', t2, pad, '· 상태', t3, '· 창', t4, row4);
    check('알림: 채팅 입력칸 바로 위 (안 겹침), 알림 자리를 눌러도 그 아래 것이 눌림', apart(t1, send) && Math.abs(send.t - t1.b - 8) <= 1 && through);
    check('알림: 폰에서도 화면 폭을 다 써서 두 줄 안에', t1.r - t1.l > 250 && t1.b - t1.t < 65);
    check('알림: 탭을 바꾸면 자리도 — 폰 지도의 조이스틱 줄 위, 상태 탭은 화면 아래 24px', apart(t2, pad) && Math.abs(pad.t - t2.b - 8) <= 1 && Math.abs(640 - t3.b - 24) <= 1);
    check('알림: 창이 떠 있으면 창의 단추 줄 위', apart(t4, row4) && Math.abs(row4.t - t4.b - 8) <= 1);
    await phone.keyboard.press('Escape');
    await closed(phone);

    // ------------------------------------------------------------ 움직임
    const pc = await open('UiDesk', DESKTOP, [['u1', '첫째 서버', 25570]]);
    const openSettings = (pg) => pg.evaluate(() => { document.getElementById('btn-settings').click(); return document.getAnimations().map((a) => a.animationName || a.transitionProperty); });
    const first = await openSettings(pc);
    await sleep(400);
    const later = await moving(pc);
    const box = pc.locator('.dialog label.check', { hasText: '화면 움직임 (창·탭·알림이 부드럽게 나타남)' }).locator('input');
    const shownOn = (await box.count()) === 1 && await box.isChecked();
    const swapped = await pc.evaluate(() => { document.querySelector('.dialog [data-k="textScale:normal"]').click(); return document.getAnimations().map((a) => a.animationName).filter(Boolean); });
    if (shownOn) await box.uncheck();
    const off = await pc.waitForFunction(() => document.documentElement.classList.contains('no-motion'), null, { timeout: 2000 }).then(() => true, () => false);
    const saved = await (async () => { for (let i = 0; i < 20; i++) { const m = await papi(pc, 'GET', 'me'); if (m.json.member.settings.motion === false) return true; await sleep(100); } return false; })();
    await pc.keyboard.press('Escape');
    await closed(pc);
    const offOpen = await openSettings(pc);
    await pc.keyboard.press('Escape');
    await closed(pc);
    await papi(pc, 'POST', 'settings', { motion: true });
    await pc.waitForFunction(() => !document.documentElement.classList.contains('no-motion'), null, { timeout: 3000 }).catch(() => {});
    await pc.emulateMedia({ reducedMotion: 'reduce' });
    const reduced = await openSettings(pc);
    await pc.keyboard.press('Escape');
    await closed(pc);
    await pc.emulateMedia({ reducedMotion: 'no-preference' });
    note('창을 열 때', first, '· 0.4초 뒤', later, '· 창 안이 바뀔 때', swapped, '· 끄고', offOpen, '· 동작 줄이기', reduced);
    check('움직임: 창이 뜰 때 한 번(바탕은 나타나고 창은 떠오름), 0.4초 뒤에는 도는 것이 없음, 이미 열린 창이 바뀔 때는 안 움직임', first.filter(Boolean).sort().join() === 'fade,rise' && later.length === 0 && swapped.length === 0);
    check('움직임: ⚙ 설정의 "화면 움직임" 을 끄면 (회원에 저장) 창을 열어도 움직이지 않음', shownOn && off && saved && offOpen.length === 0);
    check('움직임: 기기의 동작 줄이기가 켜져 있으면 설정과 상관없이 움직이지 않음', reduced.length === 0);
    // 폰의 목록 ↔ 서버 화면: 사람이 누를 때만
    const slide = async (fn) => phone.evaluate(fn);
    await phone.reload();
    await phone.waitForSelector('.server', { state: 'attached' });
    const atLoad = (await moving(phone)).filter((n) => /slide/.test(n));
    const viewing = await phone.evaluate(() => document.body.classList.contains('viewing'));
    if (viewing) await phone.tap('#btn-back');
    const go = await slide(() => { document.querySelector('.server').click(); return document.getAnimations().map((a) => a.animationName).filter(Boolean).concat(document.documentElement.scrollWidth <= innerWidth ? [] : ['넓어짐']); });
    await sleep(300);
    const back = await slide(() => { document.getElementById('btn-back').click(); return document.getAnimations().map((a) => a.animationName).filter(Boolean); });
    note('폰: 열 때', atLoad, '· 서버로', go, '· 목록으로', back);
    check('움직임: 폰의 목록 ↔ 서버 화면은 누를 때만 옆으로 밀려 들어옴 (열 때는 안 움직임)', atLoad.length === 0 && go.includes('slide-in') && !go.includes('넓어짐') && back.includes('slide-back'));

    // ------------------------------------------------------------ 단추의 반응
    await pc.hover('#btn-add');
    const hovered = await pc.evaluate(() => getComputedStyle(document.getElementById('btn-add')).backgroundImage);
    await pc.mouse.down();
    await sleep(150);
    const pressed = await pc.evaluate(() => getComputedStyle(document.getElementById('btn-add')).transform);
    await pc.mouse.move(640, 600);
    await pc.mouse.up();
    const idle = await pc.evaluate(() => getComputedStyle(document.getElementById('btn-add')).backgroundImage);
    note('마우스 올림', hovered, '· 누름', pressed, '· 떠남', idle);
    check('단추: 마우스를 올리면 색이 조금 바뀌고 누르면 살짝 작아짐', hovered !== 'none' && idle === 'none' && /matrix\(0\.9\d/.test(pressed));

    // ------------------------------------------------------------ 답이 늦을 때의 거품
    const slowMe = async (ms) => { await pc.unroute('**/api/me').catch(() => {}); if (ms) await pc.route('**/api/me', async (r) => { await sleep(ms); await r.continue().catch(() => {}); }); };
    await pc.evaluate(() => { window.__bubs = 0; const look = () => { if ([...document.querySelectorAll('.bub')].some((b) => b.getClientRects().length && getComputedStyle(b).visibility === 'visible')) window.__bubs++; requestAnimationFrame(look); }; look(); });
    await pc.click('#btn-account');
    await pc.waitForSelector('#lic-section');
    const quick = await pc.evaluate(() => window.__bubs);
    await pc.keyboard.press('Escape');
    await closed(pc);
    await slowMe(1000);
    // 누른 때부터 창이 보일 때까지를 화면 안에서 잰다
    const seenAt = await pc.evaluate(() => new Promise((done) => {
      const from = performance.now(), shade = document.getElementById('shade');
      document.getElementById('btn-account').click();
      const look = () => {
        const ms = performance.now() - from;
        if (!shade.hidden && getComputedStyle(shade).visibility === 'visible') done(Math.round(ms)); else if (ms > 3000) done(-1); else requestAnimationFrame(look);
      };
      look();
    }));
    await sleep(250);
    const waiting = await pc.evaluate(() => ({ open: !document.getElementById('shade').hidden, bub: !!document.querySelector('.dialog .bub') && getComputedStyle(document.querySelector('.dialog .bub')).visibility === 'visible', title: (document.querySelector('.dialog h2') || {}).textContent }));
    await pc.screenshot({ path: S + '/shots/ui-loading.png' });
    const filled = await pc.waitForSelector('#lic-section', { timeout: 3000 }).then(() => true, () => false);
    const gone = !(await pc.locator('.dialog .bub').count());
    await pc.keyboard.press('Escape');
    await closed(pc);
    await pc.click('#btn-account');
    await sleep(450);
    await pc.keyboard.press('Escape');
    const closedWhile = await closed(pc);
    await sleep(1000);
    const cameBack = await pc.isVisible('#shade');
    await slowMe(0);
    note('바로 온 답의 거품', quick, '· 창이 보인 때(ms)', seenAt, '· 그때', waiting, '· 닫은 뒤', cameBack);
    check('답이 바로 오면 거품이 안 보임', quick === 0);
    check('답이 늦으면 0.2초 뒤 제목과 거품이 든 창, 답이 오면 내용', seenAt >= 190 && seenAt < 900 && waiting.open && waiting.bub && waiting.title === '계정' && filled && gone);
    check('답을 기다리는 동안 창을 닫으면 답이 와도 다시 안 뜸', closedWhile && !cameBack);

    // 그림으로 볼 것: 디자인 3종 × 밝게/어둡게의 창 하나씩
    await pc.click('.server');
    for (const theme of ['classic', 'pixel', 'clean']) for (const night of ['light', 'dark']) {
      await papi(pc, 'POST', 'settings', { theme, night });
      await pc.waitForFunction((l) => document.documentElement.dataset.look === l, theme + '-' + night);
      await pc.click('#btn-edit');
      await pc.waitForSelector('.dialog textarea');
      await toast(pc, '설정을 저장했습니다');
      await sleep(250);
      await pc.screenshot({ path: `${S}/shots/ui-edit-${theme}-${night}.png` });
      await pc.keyboard.press('Escape');
      await closed(pc);
    }
    await papi(pc, 'POST', 'settings', { theme: 'classic', night: 'system' });

    check('화면 오류 없음', problems.length === 0);
    if (problems.length) note(problems.slice(0, 5));
  } finally {
    await browser.close();
  }
  const bad = results.filter((r) => !r[1]);
  console.log(`RESULT ui ${results.length - bad.length}/${results.length}${bad.length ? ' 실패: ' + JSON.stringify(bad.map((r) => r[0])) : ''}`);
  process.exit(bad.length ? 1 : 0);
})().catch((e) => { console.log('FAIL', e); process.exit(1); });
