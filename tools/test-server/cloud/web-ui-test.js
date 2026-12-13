// 웹 3.9.0 의 편의·움직임 시험 (Playwright). 폰 360×640·컴퓨터 1280×800 을 따로 열어 본다:
// 창 아래에 붙은 단추, 알림 자리, 화면 움직임과 끄기, 답이 늦을 때의 거품, 뒤로 가기와 보던 서버,
// 채팅의 ▼ 맨 아래로, 서버 목록 줄, 시작·끊기.
// 먼저 띄울 것: 시험 MC 서버 `node server.js 1.21.4 25570 stay`,
// 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true,
// admins=50776f19-f0ac-31b6-a819-3ca65b299bb5 = 시험 닉네임 WebAdmin)
// 실행: node web-ui-test.js <스크린샷 폴더>
const { chromium } = require('playwright');
const S = process.argv[2];
const BASE = 'http://127.0.0.1:18787/';
const PHONE = { viewport: { width: 360, height: 640 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true };
const DESKTOP = { viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1 };
const OUTSIDE = 'data:text/html,<title>outside</title>'; // 우리 사이트에 들어오기 전에 보던 쪽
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
    await pg.goto(OUTSIDE);
    await pg.goto(BASE);
    await pg.waitForSelector('#login:not([hidden])');
    await papi(pg, 'POST', 'login/dev', { name });
    await papi(pg, 'POST', 'terms', { version: 2, age: 'adult' });
    for (const [id, title, port] of servers) await papi(pg, 'PUT', 'servers/' + id, { name: title, address: '127.0.0.1:' + port, walkOnJoin: false });
    pg.on('pageerror', (e) => problems.push(name + ' pageerror: ' + e.message));
    pg.on('console', (m) => { if (m.type() === 'error' && !/status of 409/.test(m.text())) problems.push(name + ' console: ' + m.text()); }); // (409 = 시험에서 일부러 거절한 것)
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
  /** 지금 보이는 겹과 방문 기록의 깊이: '서버+창 2', '목록 0', 사이트를 나갔으면 '밖' (컴퓨터는 서버가 겹이 아니므로 고른 서버를 앞에 적는다: 'u1 창 1') */
  const where = async (pg) => {
    if (!pg.url().startsWith(BASE)) return '밖';
    return pg.evaluate(async () => {
      const { state } = await import('/state.js');
      const on = innerWidth > 900 ? [] : document.body.classList.contains('viewing') && !document.getElementById('session').hidden ? ['서버'] : [];
      if (!document.getElementById('admin').hidden) on.push('운영');
      if (!document.getElementById('shade').hidden) on.push('창');
      return (innerWidth > 900 ? state.selected + ' ' : '') + (on.join('+') || (innerWidth > 900 ? '-' : '목록')) + ' ' + ((history.state && history.state.back) || []).length;
    });
  };
  const back = async (pg, n = 1) => { const out = []; for (let i = 0; i < n; i++) { await pg.evaluate(() => { history.back(); }).catch(() => {}); await sleep(350); out.push(await where(pg)); } return out.join(' → '); };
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
    await sleep(300); // (처음 열 때 칸들이 나타나는 것이 끝나게)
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
    const slidBack = await slide(() => { document.getElementById('btn-back').click(); return document.getAnimations().map((a) => a.animationName).filter(Boolean); });
    note('폰: 열 때', atLoad, '· 서버로', go, '· 목록으로', slidBack);
    check('움직임: 폰의 목록 ↔ 서버 화면은 누를 때만 옆으로 밀려 들어옴 (열 때는 안 움직임)', atLoad.length === 0 && go.includes('slide-in') && !go.includes('넓어짐') && slidBack.includes('slide-back'));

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

    // ------------------------------------------------------------ 뒤로 가기 (폰: 서버 < 운영 < 창)
    const p2 = await open('WebAdmin', { ...PHONE, viewport: { width: 360, height: 740 } }, [['b1', '첫째', 25570], ['b2', '둘째', 25570]]);
    const steps = [await where(p2)];
    const step = async (fn) => { await fn(); await sleep(350); steps.push(await where(p2)); };
    await step(() => p2.tap('.server >> nth=1'));
    await step(() => p2.tap('#btn-edit'));
    const b1 = await back(p2, 3);
    note('폰', steps.join(' → '), '· 뒤로', b1);
    check('뒤로(폰): 서버 → 설정 창에서 뒤로 = 창만 닫힘 → 목록 → 사이트 밖', steps.join(' → ') === '목록 0 → 서버 1 → 서버+창 2' && b1 === '서버 1 → 목록 0 → 밖');
    const again = async () => { await p2.goto(BASE); await p2.waitForSelector('.server'); await sleep(300); };
    await again();
    await p2.tap('.server >> nth=0');
    await sleep(300);
    await p2.tap('#btn-back');
    await sleep(300);
    const b2 = await back(p2);
    await again();
    await p2.tap('.server >> nth=0');
    for (let i = 0; i < 5; i++) { await p2.tap('#btn-edit'); await p2.waitForSelector('.dialog textarea'); await p2.tap('.dialog .actions .ghost'); await closed(p2); await sleep(120); }
    const b3 = await back(p2, 2);
    note('← 로 닫은 뒤', b2, '· 창을 다섯 번 여닫은 뒤', b3);
    check('뒤로(폰): 화면의 ← 로 돌아온 뒤에는 한 번에 사이트 밖, 창을 다섯 번 여닫아도 한 번에 한 겹', b2 === '밖' && b3 === '목록 0 → 밖');
    await again();
    await p2.tap('.server >> nth=0');
    await p2.tap('#btn-admin');
    await p2.waitForSelector('.admin-tab[data-tab="members"]');
    await p2.tap('.admin-tab[data-tab="members"]');
    await p2.tap('.mem-row');
    await sleep(350);
    const deep = await where(p2);
    const b4 = await back(p2, 3);
    await p2.evaluate(() => { history.forward(); });
    await sleep(500);
    const fwd = await where(p2);
    note('운영 화면 위의 창', deep, '· 뒤로', b4, '· 앞으로', fwd);
    check('뒤로(폰): 운영 화면 위의 창 → 운영 → 서버 → 목록, 앞으로 가기는 아무 일도 안 함', deep === '서버+운영+창 3' && b4 === '서버+운영 2 → 서버 1 → 목록 0' && fwd === '목록 0');
    const reload = async (pg) => { await pg.reload(); await pg.waitForSelector('.server', { state: 'attached' }); await sleep(600); return where(pg); };
    const r0 = await reload(p2);
    await p2.tap('.server >> nth=1');
    await sleep(300);
    const r1 = await reload(p2);
    const name1 = await p2.textContent('#s-name');
    const r1b = await back(p2);
    await p2.tap('.server >> nth=1');
    await p2.tap('#btn-edit');
    await sleep(300);
    const r2 = await reload(p2);
    const r2b = await back(p2, 2);
    note('새로고침: 목록', r0, '· 서버', r1, name1, r1b, '· 창', r2, r2b);
    check('새로고침(폰): 목록은 목록, 서버를 보던 중이면 그 서버(뒤로 = 목록), 열려 있던 창은 안 열리고 뒤로가 헛돌지 않음', r0 === '목록 0' && r1 === '서버 1' && name1 === '둘째' && r1b === '목록 0' && r2 === '서버 1' && r2b === '목록 0 → 밖');
    // 아주 빠르게 두 번 · 창이 다른 창으로 바뀌는 사이에
    await again();
    await p2.tap('.server >> nth=0');
    await p2.tap('#btn-edit');
    await sleep(350);
    await p2.evaluate(() => { history.back(); history.back(); });
    await sleep(700);
    const twice = await where(p2);
    await p2.tap('.server >> nth=0');
    await p2.tap('#btn-edit');
    await sleep(350);
    await p2.evaluate(() => { document.querySelector('.dialog .actions .ghost').click(); document.getElementById('btn-settings').click(); history.back(); });
    await sleep(700);
    const between = await where(p2);
    await p2.tap('#btn-edit');
    await sleep(350);
    await p2.evaluate(() => { document.querySelector('.dialog .actions .ghost').click(); setTimeout(() => history.back(), 2); });
    await sleep(700);
    const after = await where(p2);
    note('빠르게 두 번', twice, '· 창이 바뀌는 사이', between, '· 닫자마자', after);
    check('뒤로(폰): 아주 빠르게 두 번 = 두 겹(사이트 안), 창을 바꾸는 사이에 눌러도 한 겹만', twice === '목록 0' && between === '서버 1' && after === '목록 0');
    // 태블릿을 가로로 돌리면(여러 칸) 서버는 겹이 아니고, 다시 세우면 겹
    await p2.tap('.server >> nth=1');
    await p2.setViewportSize({ width: 1112, height: 800 });
    await sleep(400);
    const turned = await where(p2);
    await p2.setViewportSize({ width: 360, height: 740 });
    await sleep(400);
    const upright = await where(p2);
    note('가로로', turned, '· 세로로', upright);
    check('뒤로: 가로로 돌려 여러 칸이 되면 서버는 겹이 아님, 다시 세우면 겹', turned === 'b2 - 0' && upright === '서버 1');
    // 보던 서버가 다른 기기에서 지워짐
    await papi(p2, 'DELETE', 'servers/b2');
    await sleep(500);
    const removed = await where(p2);
    const removedBack = await back(p2);
    note('보던 서버가 지워짐', removed, removedBack);
    check('보던 서버가 지워지면(폰) 목록으로, 뒤로 = 사이트 밖', removed === '목록 0' && removedBack === '밖');
    await p2.context().close();

    // ------------------------------------------------------------ 뒤로 가기·보던 서버 (컴퓨터: 창과 운영 화면만 겹)
    const c2 = await open('UiLast', DESKTOP, [['c1', '첫째', 25570], ['c2', '둘째', 25570], ['c3', '셋째', 25570]]);
    await sleep(400);
    const firstOpen = await where(c2);
    await c2.click('.server >> nth=2');
    await c2.click('#btn-edit');
    await sleep(300);
    const w1 = await where(c2);
    await c2.click('.dialog .danger'); // [삭제] → 그 자리에 확인 창
    await sleep(300);
    const w2 = await where(c2);
    const w3 = await back(c2);
    const w4 = await reload(c2);
    const w5 = await back(c2);
    note('컴퓨터: 처음', firstOpen, '· 창', w1, '· 바뀐 창', w2, '· 뒤로', w3, '· 새로고침', w4, '· 뒤로', w5);
    check('뒤로(컴퓨터): 창만 닫히고 서버는 그대로, 다른 창으로 바뀐 확인 창도 한 겹, 창이 없으면 사이트 밖', w1 === 'c3 창 1' && w2 === 'c3 창 1' && w3 === 'c3 - 0' && w5 === '밖');
    check('보던 서버(컴퓨터): 처음이면 첫 서버, 새로고침하면 보던 서버', firstOpen === 'c1 - 0' && w4 === 'c3 - 0');
    await c2.goto(BASE);
    await c2.waitForSelector('.server');
    await papi(c2, 'POST', 'servers/c2/start', {});
    await c2.waitForFunction(() => document.querySelectorAll('.dot.online').length > 0, null, { timeout: 15000 }).catch(() => {});
    const fresh = await open('UiLast', DESKTOP);
    await sleep(600);
    const busyFirst = await where(fresh);
    await fresh.evaluate(() => localStorage.setItem('jamsu_last_server', 'gone'));
    const lost = await reload(fresh);
    // 같은 브라우저에서 다른 회원이 로그인
    await fresh.click('.server >> nth=2');
    await fresh.click('#btn-account');
    await fresh.waitForSelector('#lic-section');
    await fresh.locator('.dialog .actions button', { hasText: '로그아웃' }).click();
    await fresh.waitForSelector('#login:not([hidden])');
    await fresh.fill('#dev-name', 'UiDesk');
    await fresh.click('#btn-dev');
    await fresh.waitForSelector('#main:not([hidden])');
    await sleep(700);
    const other = await where(fresh);
    note('잠수 중인 서버', busyFirst, '· 적어 둔 서버가 없음', lost, '· 다른 회원', other);
    check('보던 서버: 적어 둔 것이 없거나 지워졌으면 잠수 중인 첫 서버, 다른 회원으로 로그인하면 그 회원의 서버', busyFirst === 'c2 - 0' && lost === 'c2 - 0' && other === 'u1 - 0');
    await papi(c2, 'POST', 'servers/c2/stop', {});
    await fresh.context().close();
    await c2.context().close();

    // ------------------------------------------------------------ 시작·끊기 (답이 늦어도 누르는 순간 바뀌고 잠김)
    const p3 = await open('UiChat', DESKTOP, [['d1', '첫째 서버', 25570], ['d2', '둘째 서버', 25570]]);
    await sleep(300);
    const btn = () => p3.evaluate(() => { const b = document.getElementById('btn-toggle'); return b.textContent + (b.disabled ? ' 잠김' : '') + (b.querySelector('.bub') ? ' 거품' : ''); });
    let asked = 0;
    p3.on('request', (r) => { if (/servers\/d\d\/(start|stop)$/.test(r.url())) asked++; });
    const answer = async (ms, deny) => {
      await p3.unroute(/servers\/d\d\/(start|stop)$/).catch(() => {});
      if (ms || deny) await p3.route(/servers\/d\d\/(start|stop)$/, async (r) => { await sleep(ms); if (deny) await r.fulfill({ status: 409, contentType: 'application/json', body: JSON.stringify({ error: 'limit', message: deny }) }); else await r.continue().catch(() => {}); });
    };
    const idleBtn = await btn();
    await answer(300, '지금은 자리가 없습니다');
    await p3.click('#btn-toggle');
    const denying = await btn();
    await p3.waitForSelector('.dialog h2', { timeout: 3000 }).catch(() => {});
    const denied = [await btn(), await p3.locator('.dialog p').first().textContent().catch(() => null)];
    await p3.keyboard.press('Escape');
    await closed(p3);
    await answer(1000);
    asked = 0;
    const at100 = await p3.evaluate(async () => {
      const b = document.getElementById('btn-toggle');
      b.click(); b.click();
      await new Promise((r) => setTimeout(r, 100));
      b.click();
      return b.textContent + (b.disabled ? ' 잠김' : '') + (b.querySelector('.bub') ? ' 거품' : '');
    });
    await p3.click('.server >> nth=1');
    const otherServer = await btn();
    await p3.click('.server >> nth=0');
    const stillBusy = await btn();
    await p3.waitForFunction(() => document.getElementById('btn-toggle').textContent === '끊기', null, { timeout: 15000 }).catch(() => {});
    const startAsked = asked;
    await p3.waitForFunction(() => document.querySelector('.server .dot.online'), null, { timeout: 15000 }).catch(() => {});
    asked = 0;
    await p3.click('#btn-toggle');
    const asking = await btn(); // 묻는 창이 떠 있는 동안은 그대로
    await p3.locator('.dialog .actions button', { hasText: '끊기' }).click();
    const stopping = await btn();
    await p3.waitForFunction(() => document.getElementById('btn-toggle').textContent === '시작', null, { timeout: 15000 }).catch(() => {});
    const stopped = [await btn(), asked];
    await answer(0);
    note('처음', idleBtn, '· 거절되는 동안', denying, '→', denied, '· 시작 0.1초 뒤', at100, '· 다른 서버', otherServer, '· 돌아오면', stillBusy, '· 시작 요청', startAsked, '· 묻는 동안', asking, '· 끊는 동안', stopping, '→', stopped);
    check('시작: 답이 1초 걸려도 바로 "시작하는 중" 으로 잠기고, 세 번 눌러도 요청은 하나', idleBtn === '시작' && at100 === '시작하는 중 잠김 거품' && startAsked === 1);
    check('시작: 기다리는 동안 다른 서버로 가면 그 서버의 단추는 안 잠김, 돌아오면 그대로', otherServer === '시작' && stillBusy === '시작하는 중 잠김 거품');
    check('시작: 거절되면 바로 [시작] 으로 돌아오고 까닭을 보여 줌', denying === '시작하는 중 잠김 거품' && denied[0] === '시작' && denied[1] === '지금은 자리가 없습니다');
    check('끊기: 묻는 창에서 [끊기] 를 누른 때부터 "끊는 중" 으로 잠기고, 끊기면 [시작]', asking === '끊기' && stopping === '끊는 중 잠김 거품' && stopped[0] === '시작' && stopped[1] === 1);

    // ------------------------------------------------------------ 맨 아래로 (▼)
    const talk = (text) => papi(p3, 'POST', 'servers/d1/chat', { text });
    const lineShown = (text) => p3.waitForFunction((text) => [...document.querySelectorAll('#chat .line')].some((l) => l.textContent.endsWith(text)), text, { timeout: 10000 }).then(() => true, () => false);
    const down = () => p3.evaluate(() => { const b = document.getElementById('chat-down'), c = document.getElementById('chat'); return { text: b && b.getClientRects().length ? b.textContent : null, atEnd: c.scrollHeight - c.scrollTop - c.clientHeight < 2 }; });
    const scrollUp = (px) => p3.evaluate((px) => { const c = document.getElementById('chat'); c.scrollTop = c.scrollHeight - c.clientHeight - px; }, px);
    await p3.click('#btn-toggle');
    await p3.waitForFunction(() => document.querySelector('.server .dot.online'), null, { timeout: 15000 }).catch(() => {});
    await sleep(3500); // (장면이 처음에 보내는 채팅·메뉴가 끝나게)
    await talk('flood 100');
    await lineShown('물고기 100');
    const d0 = await down();
    await scrollUp(50);
    await sleep(150);
    const near = await down();
    await scrollUp(400);
    await sleep(150);
    const d1 = await down();
    await p3.evaluate(() => { window.__top = document.getElementById('chat').scrollTop; });
    await talk('flood 12');
    await sleep(1200);
    const d2 = await down();
    const kept = await p3.evaluate(() => document.getElementById('chat').scrollTop === window.__top);
    // 입력칸·추천을 가리지 않는다
    await p3.fill('#input', '/');
    await p3.evaluate(() => { const s = document.getElementById('suggest'); s.hidden = false; s.replaceChildren(...['home', 'spawn'].map((x) => { const b = document.createElement('button'); b.textContent = x; return b; })); });
    await sleep(100);
    const [dr, sr, ir] = await rects(p3, '#chat-down', '#suggest', '#send');
    await p3.screenshot({ path: S + '/shots/ui-down.png' });
    await p3.fill('#input', '');
    await p3.evaluate(() => { document.getElementById('suggest').hidden = true; });
    await toast(p3, '추가했습니다');
    const [tr, dr2] = await rects(p3, '#toast', '#chat-down');
    await p3.click('#chat-down').catch(() => {});
    await sleep(150);
    const d3 = await down();
    await scrollUp(400);
    await sleep(150);
    await talk('flood 3');
    await sleep(900);
    const d4 = await down();
    await p3.click('.server >> nth=1');
    await p3.click('.server >> nth=0');
    await sleep(150);
    const d5 = await down();
    await scrollUp(400);
    await sleep(150);
    const d6 = await down();
    await p3.evaluate(() => import('/chat.js').then((m) => m.chatToBottom()));
    note('▼ 맨 아래', d0, '· 50px 위', near, '· 400px 위', d1, '· 12줄 뒤', d2, kept ? '자리 그대로' : '밀림', '· 누른 뒤', d3, '· 3줄', d4, '· 서버를 다녀오면', d5, '· 다시 올리면', d6);
    check('▼: 맨 아래(60px 안)에서는 없고, 위로 올리면 "▼ 맨 아래로"', d0.text === null && d0.atEnd && near.text === null && d1.text === '▼ 맨 아래로');
    const twelve = d2.text === '▼ 새 채팅 12' || d2.text === '▼ 새 채팅 13'; // (내가 친 "나: flood 12" 줄까지 13)
    check('▼: 읽는 동안 온 줄 수가 붙고 읽던 자리는 그대로, 누르면 맨 아래로 가고 사라짐', twelve && kept && d3.text === null && d3.atEnd);
    check('▼: 다른 서버를 다녀오면 맨 아래부터, 수는 처음부터', /^▼ 새 채팅 [34]$/.test(d4.text || '') && d5.text === null && d5.atEnd && d6.text === '▼ 맨 아래로');
    check('▼: 명령어 추천·입력칸을 가리지 않고, 알림은 ▼ 위', apart(dr, sr) && apart(dr, ir) && !!dr && dr.b <= sr.t && apart(tr, dr2) && Math.abs(dr2.t - tr.b - 8) <= 1);

    // ------------------------------------------------------------ 서버 목록 줄
    const row = (i) => p3.evaluate((i) => { const r = document.querySelectorAll('.server')[i]; return [...r.querySelector('.grow').children].map((e) => e.className + ':' + (e.classList.contains('tags') ? [...e.children].map((x) => x.textContent).join('/') : e.textContent)); }, i);
    await talk('menuclose'); // (장면이 들어가자마자 메뉴를 하나 띄운다)
    await p3.waitForSelector('#s-menu', { state: 'hidden', timeout: 5000 }).catch(() => {});
    const before = await row(0);
    await talk('menu');
    await p3.waitForSelector('#s-menu:not([hidden])', { timeout: 5000 }).catch(() => {});
    await talk('die');
    await p3.waitForSelector('#s-death:not([hidden])', { timeout: 5000 }).catch(() => {});
    const tagged = await row(0);
    await p3.click('.server >> nth=1');
    const tagged2 = await row(0);
    const off2 = await row(1);
    await p3.click('.server >> nth=0');
    await p3.click('#btn-death').catch(() => {});
    await p3.waitForSelector('#s-death', { state: 'hidden', timeout: 3000 }).catch(() => {});
    const cleared = await row(0);
    await talk('menuclose');
    await p3.waitForSelector('#s-menu', { state: 'hidden', timeout: 5000 }).catch(() => {});
    const plainRow = await row(0);
    // 좁은 목록(190px)에서 재접속 대기가 안 잘리고, 아주 긴 상태도 두 줄까지
    const narrow = await p3.evaluate(async () => {
      const { state } = await import('/state.js');
      const { renderList } = await import('/session.js');
      const old = state.sessions.get('d2').status;
      document.getElementById('main').style.setProperty('--side', '190px');
      const out = {};
      for (const [k, message] of [['short', '재접속 대기'], ['long', '모장 로그인 서버가 대답하지 않아 조금 기다렸다가 다시 접속합니다 — 잠시만 기다려 주세요']]) {
        state.sessions.get('d2').status = { state: 'WAITING_RECONNECT', message, nextAttemptAtMs: Date.now() + 24400 };
        renderList();
        const st = document.querySelectorAll('.server .st')[1];
        const line = st ? parseFloat(getComputedStyle(st).lineHeight) || parseFloat(getComputedStyle(st).fontSize) * 1.5 : 0;
        out[k] = st && { text: st.textContent, cut: st.scrollHeight > st.clientHeight + 1 || st.scrollWidth > st.clientWidth, lines: Math.round(st.clientHeight / line) };
      }
      state.sessions.get('d2').status = old;
      document.getElementById('main').style.removeProperty('--side');
      renderList();
      return out;
    });
    note('줄', before, '· 메뉴·사망', tagged, '· ✕', cleared, '· 메뉴 닫힘', plainRow, '· 꺼진 서버', off2, '· 190px', narrow);
    check('서버 목록: 이름 → 상태(접속 중은 초록) → 주소, "클라우드에서 실행 중" 줄은 없음', before.length === 3 && before[0] === 'name:첫째 서버' && /^st on:접속 중 · /.test(before[1]) && before[2] === 'addr:127.0.0.1:25570' && off2.join('|') === 'name:둘째 서버|st:꺼짐|addr:127.0.0.1:25570');
    check('서버 목록: 메뉴가 열리면 "메뉴 열림", 죽으면 "사망" (다른 서버를 보고 있어도), ✕·메뉴 닫힘이면 사라짐', tagged[3] === 'tags:메뉴 열림/사망' && tagged2[3] === tagged[3] && cleared[3] === 'tags:메뉴 열림' && plainRow.length === 3);
    check('서버 목록: 190px 로 좁혀도 "재접속 대기 (24초)" 가 안 잘리고, 긴 상태는 두 줄까지', !!narrow.short && narrow.short.text === '재접속 대기 (24초)' && !narrow.short.cut && !!narrow.long && narrow.long.lines === 2);
    await papi(p3, 'POST', 'servers/d1/stop', {});
    await p3.context().close();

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
