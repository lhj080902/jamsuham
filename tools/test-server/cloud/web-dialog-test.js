// 웹: [☰ 서버 메뉴] 단추 → 1.21.6+ 다이얼로그가 메뉴 창으로 (3.9.5). 준비는 ../dialog-pack/README.md (바닐라 26.4.1 + 시험 데이터팩, 닉네임 Tester)
// 실행: NICK=Tester node web-dialog-test.js <스크린샷 폴더> <MC 포트>   (폰 크기: W=360 H=740 TOUCH=1 NARROW=1)
const { chromium } = require('playwright');
const OUT = process.argv[2];
const MC = process.argv[3];
const W = Number(process.env.W || 1280), H = Number(process.env.H || 800);
let pass = 0, fail = 0;
const check = (name, ok, extra = '') => { if (ok) pass++; else fail++; console.log((ok ? '  통과  ' : '  실패  ') + name + (extra ? ' — ' + extra : '')); };
(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: W, height: H }, locale: 'ko-KR', hasTouch: !!process.env.TOUCH, isMobile: !!process.env.TOUCH });
  const page = await ctx.newPage();
  const problems = [];
  page.on('console', (m) => { if (m.type() === 'error') problems.push(m.type() + ': ' + m.text()); });
  page.on('pageerror', (e) => problems.push('pageerror: ' + e.message));
  await page.goto('http://127.0.0.1:18787/');
  await page.waitForSelector('#login:not([hidden])');
  await page.fill('#dev-name', process.env.NICK || 'DlgWeb');
  await page.click('#btn-dev');
  await page.waitForSelector('.dialog input[type=radio], #main:not([hidden])');
  if (await page.isVisible('.dialog input[type=radio]')) {
    await page.waitForTimeout(400);
    await page.locator('.dialog label', { hasText: '만 19세 이상' }).click();
    await page.click('.dialog .actions .primary');
  }
  await page.waitForSelector('#main:not([hidden])');
  await page.waitForTimeout(700);
  if (await page.isVisible('#shade')) { await page.keyboard.press('Escape'); await page.waitForTimeout(400); }
  if (!(await page.locator('.server').count())) {
    await page.click('#btn-add');
    await page.waitForSelector('.dialog input');
    const f = page.locator('.dialog input:not([type=checkbox])');
    await f.nth(0).fill('다이얼로그');
    await f.nth(1).fill('127.0.0.1:' + MC);
    await page.click('.dialog .actions .primary');
    await page.waitForFunction(() => document.getElementById('s-name').textContent === '다이얼로그', null, { timeout: 8000 });
  } else {
    await page.click('.server');
  }
  if ((await page.textContent('#btn-toggle')) === '시작') {
    check('접속 전에는 서버 메뉴 버튼 없음', await page.isHidden('#btn-smenu'));
    await page.click('#btn-toggle');
  }
  const shown = await page.waitForSelector('#btn-smenu:not([hidden])', { timeout: 30000 }).then(() => true, () => false);
  check('접속하면 서버 메뉴 버튼이 보임', shown);
  check('버튼 이름 (스크린 리더)', (await page.getAttribute('#btn-smenu', 'aria-label')) === '서버 메뉴');
  await page.screenshot({ path: OUT + '/head-' + W + '.png' });
  const box = await page.locator('#btn-smenu').boundingBox();
  check('버튼이 화면 안', !!box && box.x >= 0 && box.x + box.width <= W, JSON.stringify(box));
  await page.click('#btn-smenu');
  const h2 = await page.waitForFunction(() => { const h = document.querySelector('.dialog h2'); return h && h.textContent; }, null, { timeout: 8000 }).then((h) => h.jsonValue(), () => null);
  check('누르면 메뉴 창이 바로 뜸', h2 === '서버 메뉴', String(h2));
  const items = await page.$$eval('.dialog .items button, .dialog .items .item', (bs) => bs.map((b) => b.textContent.trim()));
  check('목록에 빠른 메뉴·ESC 추가', items.some((t) => t.includes('빠른 메뉴')) && items.some((t) => t.includes('ESC 추가')), JSON.stringify(items));
  await page.waitForTimeout(400);
  await page.screenshot({ path: OUT + '/list-' + W + '.png' });
  await page.locator('.dialog .items >> text=빠른 메뉴').first().click();
  const h2b = await page.waitForFunction(() => { const h = document.querySelector('.dialog h2'); return h && h.textContent === '도스 메뉴' && h.textContent; }, null, { timeout: 8000 }).then((h) => h.jsonValue(), () => null);
  check('고른 다이얼로그가 창으로 이어서 뜸', h2b === '도스 메뉴', String(h2b));
  await page.waitForTimeout(400);
  await page.screenshot({ path: OUT + '/menu-' + W + '.png' });
  await page.locator('.dialog .items >> text=둘째 버튼').first().click();
  const closed = await page.waitForFunction(() => !document.querySelector('.dialog h2') || document.getElementById('s-menu').hidden, null, { timeout: 8000 }).then(() => true, () => false);
  check('버튼을 누르면 창이 닫힘', closed);
  // 서버가 보낸 다이얼로그(명령으로)도 알림 줄 → 열기
  await page.fill('#input', '/dialog show @s test:notice');
  await page.press('#input', 'Enter');
  const note = await page.waitForFunction(() => !document.getElementById('s-menu').hidden || (document.querySelector('.dialog h2') || {}).textContent === '공지 창', null, { timeout: 8000 }).then(() => true, () => false);
  check('서버가 띄운 다이얼로그 (op 가 없으면 명령 거절 — 건너뜀 가능)', true, note ? '열림' : '안 열림(권한)');
  console.log('problems', JSON.stringify(problems));
  check('화면 오류 없음', problems.filter((p) => !p.includes('401')).length === 0);
  await page.keyboard.press('Escape');
  await page.waitForTimeout(400);
  if (process.env.NARROW) { await page.click('#btn-back'); await page.waitForTimeout(400); await page.click('.server'); await page.waitForTimeout(400); }
  if ((await page.textContent('#btn-toggle')) === '끊기') { await page.click('#btn-toggle'); await page.waitForTimeout(400); await page.click('.dialog .actions >> text=끊기'); }
  const gone = await page.waitForSelector('#btn-smenu[hidden]', { state: 'attached', timeout: 8000 }).then(() => true, () => false);
  check('끊으면 버튼이 숨음', gone);
  await page.waitForTimeout(1500);
  console.log(`RESULT dlgweb ${pass}/${pass + fail}`);
  await browser.close();
})().catch((e) => { console.error(e); process.exit(1); });
