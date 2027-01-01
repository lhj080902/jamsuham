// 이용권 화면·운영 화면 시험 (Playwright).
// 먼저 띄울 것: 클라우드 서버 — 빈 데이터 폴더에 cloud.properties =
//   port=18788 / premiumMode=allowlist / allowPrivateTargets=true / admins=50776f19-f0ac-31b6-a819-3ca65b299bb5  (= 시험 로그인 닉네임 WebAdmin 의 UUID)
// 실행 환경 변수 JAVA_OPTS="-Djamsu.devLogin=true -Djamsu.googleUrl=http://127.0.0.1:18786" (폰 알림 칸의 가짜 구글) 로 `jamsu-cloud <cloud.properties>`. 시험 MC 서버 하나: `node tools/test-server/server.js 1.21.4 <stay포트> stay`.
// 브라우저: WebAdmin(주인, 창 둘), WebBuyer(이용권 없는 회원), 손님(로그인 안 함), WebPhone(폰 크기 회원), WebStaff(주인이 추가한 관리자), WebNone·WebStop(이용권 없음·정지), 폰 크기의 주인.
// 실행: node web-admin-test.js <스크린샷 폴더> <stay포트>   → 끝줄 `RESULT web-admin n/n`
const { chromium } = require('playwright');
const fs = require('fs');
const S = process.argv[2];
const STAY = process.argv[3] || '25570';
const BASE = 'http://127.0.0.1:18788/';
(async () => {
  fs.mkdirSync(S + '/shots', { recursive: true });
  const browser = await chromium.launch();
  const results = [];
  const real = [];
  const check = (name, pass) => { results.push([name, pass]); console.log((pass ? '  통과  ' : '  실패  ') + name); };
  const open = async (viewport, more) => {
    const ctx = await browser.newContext({ viewport: viewport || { width: 1280, height: 800 }, locale: 'ko-KR', deviceScaleFactor: 1, ...more });
    const page = await ctx.newPage();
    page.on('console', (m) => { if ((m.type() === 'error' || m.type() === 'warning') && !/Failed to load resource/.test(m.text())) real.push(m.type() + ': ' + m.text()); });
    page.on('pageerror', (e) => real.push('pageerror: ' + e.message));
    return page;
  };
  const note = (...a) => console.log('        →', ...a.map((x) => (typeof x === 'string' ? x : JSON.stringify(x))));
  const papi = (page, method, path, body) => page.evaluate(([method, path, body]) => fetch('/api/' + path, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })
    .then(async (x) => ({ status: x.status, json: await x.json().catch(() => null) })), [method, path, body]);
  const textOf = (page, sel) => page.evaluate((x) => (document.querySelector(x) || { textContent: '' }).textContent, sel);
  const until = (page, fn, arg, ms = 6000) => page.waitForFunction(fn, arg, { timeout: ms }).then(() => true, () => false);
  const memberOf = async (name) => (await papi(admin, 'GET', 'admin/members?q=' + name)).json.members.find((m) => m.name === name);
  // 시험 로그인 → 약관 동의 (시작하기) → 본 화면. [again] = 이미 동의한 회원
  const login = async (page, name, again) => {
    await page.goto(BASE);
    await page.waitForSelector('#login:not([hidden])');
    await page.fill('#dev-name', name);
    await page.click('#btn-dev');
    if (!again) {
      await page.click('#btn-agree');
    }
    await page.waitForSelector('#main:not([hidden])');
  };
  /** 회원 탭의 목록에서 그 회원의 창을 열고 기록까지 나올 때까지 */
  const openMember = async (page, name) => {
    await page.locator('#mem-list .mem-row', { hasText: name }).first().click({ timeout: 4000 }).catch(() => {});
    await page.waitForFunction(() => document.querySelector('#dialog .actions') && !document.querySelector('#dialog .loading') && document.querySelector('#dialog .hist, #dialog .ledger'), null, { timeout: 4000 }).catch(() => {});
    await page.waitForTimeout(200);
  };
  const admin = await open();
  const buyer = await open();
  const guest = await open();
  const phone = await open({ width: 390, height: 844 });

  // ---- 운영자: 판매 설정(가격) → 키 만들기
  await login(admin, 'WebAdmin');
  await admin.waitForSelector('#btn-admin:not([hidden])');
  await admin.click('#btn-admin');
  await admin.click('.admin-tab[data-tab=site]');
  await admin.waitForSelector('#site-plans .plan-row');
  // 내용이 길어도 [저장] 은 늘 보인다 (맨 위에 있을 때·맨 아래로 내렸을 때)
  const saveSeen = () => admin.evaluate(() => { const b = document.getElementById('site-save').getBoundingClientRect(), a = document.getElementById('admin-body').getBoundingClientRect(); return b.height > 0 && b.top >= a.top && b.bottom <= a.bottom + 1 && document.elementFromPoint(b.left + 5, b.top + b.height / 2) === document.getElementById('site-save'); });
  await admin.setViewportSize({ width: 1280, height: 560 });
  const saves = [await saveSeen()];
  await admin.evaluate(() => { const a = document.getElementById('admin-body'); a.scrollTop = a.scrollHeight; });
  saves.push(await saveSeen());
  await admin.setViewportSize({ width: 1280, height: 800 });
  const box900 = await admin.evaluate(() => { const b = document.getElementById('admin-body').getBoundingClientRect(); return [Math.round(b.width), Math.round(b.left), Math.round(innerWidth - b.right)]; });
  note('[저장] 이 보임(위·아래)', saves, '· 내용 너비·좌우', box900, '· 제목', await admin.textContent('.admin-head b'));
  check('판매 설정의 [저장] 이 늘 보임', saves.every(Boolean));
  check('운영 화면: 제목 "운영", 내용은 가운데 900px', (await admin.textContent('.admin-head b')) === '운영' && box900[0] === 900 && Math.abs(box900[1] - box900[2]) <= 1);
  await admin.fill('#site-plans .plan-row .p-price', '9900');
  await admin.fill('#site-bank', '시험은행 123-456 예금주 시험');
  await admin.click('#site-save');
  await admin.waitForFunction(() => document.getElementById('toast').textContent.includes('저장'));
  await admin.click('.admin-tab[data-tab=keys]');
  await admin.waitForSelector('#key-make');
  await admin.fill('#key-memo', '시험 키');
  await admin.click('#key-make');
  await admin.waitForSelector('#keys-made:not([hidden])');
  const keyText = await admin.textContent('#keys-made');
  const key = (keyText.match(/JAMSU(-[0-9A-Z]{4}){3}/) || [''])[0];
  check('운영자: 키 만들기 → 화면에 키', /JAMSU(-[0-9A-Z]{4}){3}/.test(keyText));
  await admin.waitForSelector('#keys-list .key-row');
  check('운영자: 키 목록에 안 쓴 키·메모', (await admin.textContent('#keys-list')).includes(key) && (await admin.textContent('#keys-list')).includes('시험 키') && (await textOf(admin, '#keys-count')) === '안 쓴 키 1개');
  await admin.screenshot({ path: S + '/shots/admin-keys.png' });
  // 만들기를 빠르게 두 번 눌러도 키는 한 묶음만 (누르는 동안 막기). 개수는 1 그대로 → 메모가 같은 키가 하나여야 한다
  await admin.fill('#key-memo', '두 번 누름');
  await admin.locator('#key-make').dblclick();
  await admin.waitForFunction(() => document.getElementById('keys-list').textContent.includes('두 번 누름'));
  await admin.waitForTimeout(800);
  const twice = await admin.evaluate(async () => (await (await fetch('/api/admin/keys', { headers: { 'X-Jamsu': '1' } })).json()).keys.filter((k) => k.memo === '두 번 누름').length);
  console.log('        → 메모가 "두 번 누름" 인 키', twice + '개');
  check('만들기를 빠르게 두 번 눌러도 키는 한 묶음만', twice === 1);

  // ---- 이용권 없는 회원 (클라우드 잠수가 도스온라인에서만 되는 것으로 보이게 — 시험 서버는 모든 서버를 열어 둔다)
  await buyer.route('**/api/site', async (r) => { const a = await r.fetch(); await r.fulfill({ response: a, json: { ...(await a.json()), servers: ['dose.kr'] } }); });
  await login(buyer, 'WebBuyer');
  await buyer.waitForSelector('#license-pane:not([hidden])');
  check('이용권 없는 회원은 이용권 화면만', await buyer.isVisible('#license-pane') && !(await buyer.isVisible('#list-pane')));
  check('운영자 버튼은 운영자에게만', !(await buyer.isVisible('#btn-admin')) && await admin.isVisible('#btn-admin'));
  check('머리 줄에 "이용권 없음"', (await buyer.textContent('#lic')).includes('이용권 없음'));
  check('이용권 화면에 요금제·가격·계좌 안내', (await buyer.textContent('#license-pane')).includes('9,900원') && (await buyer.textContent('#license-pane')).includes('시험은행'));
  check('이용권 화면에 잠수할 수 있는 서버', await buyer.evaluate(() => [...document.querySelectorAll('#license-pane .site-notice')].some((x) => x.textContent.includes('dose.kr'))));
  // 이용권이 없어도 모드를 받고 게임·앱을 연결할 수 있다 (3.11.1)
  const linkButtons = await buyer.evaluate(() => [...document.querySelectorAll('#license-pane .link-section button')].map((x) => x.textContent).join());
  await buyer.locator('#license-pane .link-section button', { hasText: '모드 받기' }).click({ timeout: 2000 }).catch(() => {});
  const modFile = await buyer.locator('#dialog a.button').getAttribute('href', { timeout: 2000 }).catch(() => '');
  check('이용권이 없어도 모드 받기', linkButtons === '모드 받기,연결 코드 만들기' && modFile.endsWith('/releases/download/mod/jamsucraft-26.4.1.jar'));
  await buyer.waitForTimeout(400);
  await buyer.locator('#dialog .actions button', { hasText: '연결 코드 만들기' }).click({ timeout: 2000 }).catch(() => {});
  check('이용권이 없어도 연결 코드 만들기', /^[A-Z2-9]{4}-[A-Z2-9]{4}$/.test((await buyer.locator('#dialog .code').textContent({ timeout: 3000 }).catch(() => '')).trim()));
  await buyer.keyboard.press('Escape');
  await buyer.waitForSelector('#shade', { state: 'hidden', timeout: 3000 }).catch(() => {});
  await buyer.fill('#license-pane .lic-key', 'JAMSU-AAAA-AAAA-AAAA');
  await buyer.click('#license-pane .lic-redeem');
  await buyer.waitForFunction(() => document.getElementById('license-pane').textContent.includes('올바른 키가 아닙니다'));
  check('틀린 키 → 오류 문구', (await buyer.textContent('#license-pane')).includes('올바른 키가 아닙니다'));
  // 폰 크기 화면 (다른 회원)
  await login(phone, 'WebPhone');
  await phone.waitForSelector('#license-pane:not([hidden])');
  const phoneFits = await phone.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1);
  await phone.screenshot({ path: S + '/shots/license-pane-390.png' });
  check('폰 크기에서 이용권 화면이 화면 폭 안에 들어감', phoneFits);

  await buyer.fill('#license-pane .lic-key', key);
  await buyer.click('#license-pane .lic-redeem');
  await buyer.waitForSelector('#list-pane', { state: 'visible' });
  const firstBadge = await buyer.textContent('#lic');
  const longBadge = await textOf(buyer, '#lic .lic-long');
  note('머리 줄', longBadge);
  check('키 넣기 → 서버 목록, 머리 줄에 남은 날', await buyer.isVisible('#list-pane') && longBadge === '이용권 30일 남음 · 동시 0/2' && !(await buyer.isVisible('#license-pane')));
  await buyer.screenshot({ path: S + '/shots/buyer-licensed.png' });
  // 쓴 키는 목록에서 빠지고, 켜면 쓴 사람과 함께 나온다
  await admin.click('.admin-tab[data-tab=keys]');
  const unusedOnly = await until(admin, (k) => { const e = document.getElementById('keys-list'); return e && e.querySelector('.key-row') && !e.textContent.includes(k); }, key);
  const unusedHead = await textOf(admin, '#keys-count');
  if (await admin.locator('#keys-all').count()) await admin.check('#keys-all');
  const withUsed = await until(admin, (k) => [...document.querySelectorAll('#keys-list .key-row')].some((x) => x.textContent.includes(k) && x.textContent.includes('WebBuyer')), key);
  note('안 쓴 것만', unusedOnly, unusedHead, '· 켜면', await textOf(admin, '#keys-count'));
  check('키: 안 쓴 것만 → 켜면 쓴 키까지 (쓴 회원 이름)', unusedOnly && unusedHead === '안 쓴 키 1개' && withUsed);

  // ---- #lic 를 누르면 계정 창의 이용권 칸으로 (창이 낮아 스크롤이 필요한 높이로), 옛 '프리미엄' 글은 없음
  await buyer.setViewportSize({ width: 1280, height: 400 });
  await buyer.click('#lic');
  await buyer.waitForSelector('.dialog .lic-section');
  await buyer.waitForTimeout(300);
  const scrolled = await buyer.evaluate(() => {
    const d = document.getElementById('dialog'), s = document.getElementById('lic-section');
    return d.scrollTop > 0 && s.getBoundingClientRect().top - d.getBoundingClientRect().top < 40;
  });
  check('#lic 를 누르면 계정 창의 이용권 칸이 보임', scrolled);
  // 머리 줄에서 빠진 날짜(끝나는 때)는 계정 창과 마우스를 올렸을 때의 설명에 (3.12.1)
  const endsAt = new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', dateStyle: 'medium', timeStyle: 'short' }).format((await memberOf('WebBuyer')).until);
  const period = [await textOf(buyer, '#lic-section .lic-status'), await buyer.getAttribute('#lic', 'title')];
  note('이용권 칸·머리 줄의 설명', period);
  check('계정 창과 머리 줄의 설명: 남은 날과 끝나는 때', period.every((x) => x === `이용 기간: 30일 남음 · ${endsAt} 까지 · 동시 잠수 2개`));
  check('옛 "프리미엄" 글 없음 (머리 줄·계정 창)', !(await buyer.textContent('#acct')).includes('프리미엄') && !(await buyer.textContent('.dialog')).includes('프리미엄'));
  await buyer.keyboard.press('Escape');
  await buyer.setViewportSize({ width: 1280, height: 800 });

  // ---- 입금 요청 (계정 창의 이용권 칸). 운영 화면은 입금 확인 탭을 열어 둔 채 — 새로고침 없이 바로 뜬다
  const day = (ms) => new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', year: 'numeric', month: 'numeric', day: 'numeric' }).format(ms);
  const watchToasts = (page) => page.evaluate(() => {
    const box = document.getElementById('toast');
    window.toastsSeen = [];
    new MutationObserver(() => window.toastsSeen.push(box.textContent)).observe(box, { childList: true, characterData: true, subtree: true });
  });
  const toastsOf = (page) => page.evaluate(() => window.toastsSeen);
  const pendingRow = () => [...document.querySelectorAll('#dep-list .dep')].some((x) => x.querySelector('.dep-confirm'));
  const noRows = () => document.getElementById('dep-list') && !document.querySelector('#dep-list .dep, #dep-list .loading');
  const pendingShown = (n) => document.getElementById('admin-count').textContent.trim() === (n ? `(${n})` : '') && (document.querySelector('#admin-sum [data-go=deposits] b') || {}).textContent === String(n);
  const ask = (page) => page.locator('#dep-list .dep .dep-confirm').first().click();
  const okInWindow = (page) => page.locator('.dialog .actions .primary');
  await admin.click('.admin-tab[data-tab=deposits]');
  await until(admin, noRows);
  await watchToasts(admin);
  await buyer.click('#lic');
  await buyer.waitForSelector('.dialog .lic-deposit');
  await buyer.fill('.dialog .lic-depositor', '홍길동');
  await buyer.click('.dialog .lic-deposit');
  const news = [await until(admin, pendingRow, null, 1000), await until(admin, pendingShown, 1, 1000), (await toastsOf(admin)).some((x) => x === '새 입금 요청: 홍길동 9,900원')];
  note('1초 안에 줄·숫자·알림', news);
  check('새 입금이 1초 안에 줄·숫자·알림으로 (새로고침 없이)', news.every(Boolean));
  await buyer.waitForFunction(() => document.getElementById('dialog').textContent.includes('확인 대기'));
  check('입금 요청 → 확인 대기', (await buyer.textContent('.dialog')).includes('확인 대기'));
  await buyer.screenshot({ path: S + '/shots/buyer-deposit.png' });
  await buyer.keyboard.press('Escape');
  if (!news[0]) { await admin.reload(); await admin.waitForSelector('#btn-admin:not([hidden])'); await admin.click('#btn-admin'); await admin.waitForSelector('#dep-list .dep .dep-confirm'); await watchToasts(admin); }
  const depRow = await admin.evaluate(() => { const d = document.querySelector('#dep-list .dep'), w = d.querySelector('.who'); return { who: w && [...w.children].map((x) => x.textContent), rest: w && w.nextElementSibling.textContent }; });
  note('입금 줄', depRow);
  check('입금 줄: 입금자·금액이 첫 줄, 나머지는 둘째 줄', !!depRow.who && depRow.who.join('|') === '홍길동|9,900원' && /^WebBuyer · 월 이용권 \(30일 · 동시 2개\) · (방금|\d+분 전) · D1$/.test(depRow.rest));
  await admin.screenshot({ path: S + '/shots/admin-deposits.png' });

  // 줄의 단추를 두 번 눌러도 묻는 창이 떠 있을 뿐이고, 창의 단추를 두 번 눌러도 요청은 하나
  const confirms = [];
  admin.on('request', (q) => { if (q.method() === 'POST' && /\/confirm$/.test(q.url())) confirms.push(q.url()); });
  await admin.locator('#dep-list .dep .dep-confirm').dblclick();
  await admin.waitForTimeout(400);
  const asked = await admin.evaluate(() => (document.getElementById('shade').hidden ? '' : document.getElementById('dialog').innerText));
  check('[입금 확인] 을 두 번 눌러도 묻는 창이 뜰 뿐, 아직 확인되지 않음', asked.includes('입금을 확인할까요?') && confirms.length === 0);
  const before1 = await memberOf('WebBuyer');
  const told = (asked.match(/(\d{4}\. \d+\. \d+\.) → (\d{4}\. \d+\. \d+\.) 까지/) || []).slice(1);
  if (await admin.isVisible('.dialog .actions .primary')) await okInWindow(admin).dblclick();
  await buyer.waitForFunction((b) => document.getElementById('lic').textContent !== b, firstBadge, { timeout: 10000 });
  const after1 = await memberOf('WebBuyer');
  note('묻는 창', asked.replace(/\s+/g, ' ').slice(0, 170), '· 실제', day(before1.until), '→', day(after1.until));
  check('묻는 창: 입금자·금액·늘어날 날수', /홍길동\s+9,900원/.test(asked) && asked.includes('WebBuyer 의 이용 기간이 30일 늘어납니다') && asked.includes('동시 2개'));
  check('[입금 확인] → 묻는 창의 끝나는 날 = 실제로 늘어난 날', told[0] === day(before1.until) && told[1] === day(after1.until) && after1.until - before1.until === 30 * 86400000);
  const laterBadge = await buyer.textContent('#lic');
  check('확인 → 구매자 화면의 기한이 바로 바뀜 (새로고침 없이)', laterBadge !== firstBadge);
  const gone1 = await until(admin, noRows, null, 2000) && await until(admin, pendingShown, 0, 2000);
  await admin.waitForTimeout(600);
  const seen1 = await toastsOf(admin);
  note('요청', confirms.length + '개', '· 알림 글', seen1.filter((x, i) => x && x !== seen1[i - 1]));
  check('묻는 창의 단추를 두 번 눌러도 요청 하나, 줄이 사라짐', confirms.length === 1 && gone1 && seen1.some((x) => x.includes('입금을 확인했습니다')) && !seen1.some((x) => x.includes('이미 처리한')));
  await admin.check('#dep-all');
  const handledBy = await until(admin, () => /확인됨 · .*WebAdmin/.test(document.getElementById('dep-list').textContent));
  check('처리한 것도 보기: 누가 처리했는지', handledBy);
  await admin.uncheck('#dep-all');
  await until(admin, noRows);

  // 회원이 취소하면 줄이 사라진다
  await papi(buyer, 'POST', 'license/deposit', { plan: 'm30', depositor: '홍길동' }).then((r) => note('다시 요청', r.status));
  const cameBack = await until(admin, pendingRow, null, 1500);
  await papi(buyer, 'DELETE', 'license/deposit');
  check('회원이 취소하면 줄이 사라짐 (새로고침 없이)', cameBack && await until(admin, noRows, null, 1500) && await until(admin, pendingShown, 0, 1500));

  // ---- 관리자 (주인이 추가한 회원)
  const staff = await open();
  await login(staff, 'WebStaff');
  await staff.waitForSelector('#license-pane:not([hidden])');
  await watchToasts(staff);
  const staffId = (await memberOf('WebStaff')).id;
  // 한 사람이 계정을 둘 연결한 것은 여기서 못 만든다 (마이크로소프트 로그인이 필요) → 답을 바꿔 본다
  await admin.route('**/api/admin/members?*q=webst*', async (route) => {
    const r = await route.fetch(), j = await r.json();
    for (const m of j.members) if (m.name === 'WebStaff') m.accounts.push({ uuid: 'x', name: 'Second_Acc' });
    await route.fulfill({ response: r, json: j });
  });
  await admin.click('.admin-tab[data-tab=staff]');
  const ownerLine = await until(admin, () => { const x = document.querySelector('#staff-list .staff-row'); return x && /^WebAdmin주인설정 파일에 적힌 계정 · 여기서는 뺄 수 없음$/.test(x.textContent) && !x.querySelector('button'); });
  const emptyFind = await admin.evaluate(() => { const f = document.getElementById('staff-found'); return !!f && f.children.length === 0; });
  const trust = await textOf(admin, '#admin-body .note-box');
  check('관리자 탭: 주인은 뺄 수 없고, 찾기 전에는 결과가 없고, 믿는 사람만 추가하라는 글', ownerLine && emptyFind && trust.includes('믿는 사람만') && trust.includes('판매 설정(계좌번호)'));
  await admin.fill('#staff-q', 'webst').catch(() => {});
  const foundRow = await until(admin, () => /^WebStaff이용권 없음 · \d+월 \d+일 가입관리자로 추가$/.test((document.querySelector('#staff-found .staff-row') || { textContent: '' }).textContent.replace(/Second_Acc/, '')));
  note('찾은 줄', await textOf(admin, '#staff-found'));
  await admin.locator('#staff-found .staff-add').dblclick({ timeout: 2000 }).catch(() => {});
  await admin.waitForTimeout(400);
  const askStaff = await admin.evaluate(() => (document.getElementById('shade').hidden ? '' : document.getElementById('dialog').innerText));
  note('묻는 창', askStaff.replace(/\s+/g, ' '));
  check('관리자 추가는 한 번 더 묻고, 할 수 있게 되는 일과 계정 이름을 모두 보여 줌 (두 번 눌러도 묻는 창까지만)', foundRow && askStaff.includes('WebStaff') && askStaff.includes('입금 확인, 키 만들기') && askStaff.includes('Second_Acc') && !(await memberOf('WebStaff')).role);
  await okInWindow(admin).click({ timeout: 2000 }).catch(() => {});
  const appeared = await until(staff, () => !document.getElementById('btn-admin').hidden, null, 1500);
  check('관리자로 추가되면 열려 있던 화면에 [운영] 이 바로 생김', appeared);
  const listed = await until(admin, () => [...document.querySelectorAll('#staff-list .staff-row')].some((x) => /^WebStaff관리자\d+월 \d+일에 추가 · WebAdmin빼기$/.test(x.textContent)), null, 1500);
  note('관리자 목록', await textOf(admin, '#staff-list'), '· 찾기 칸', await admin.evaluate(() => (document.getElementById('staff-q') || {}).value));
  check('관리자 목록에 누가 언제 추가했는지와 [빼기]', listed && (await textOf(admin, '#staff-found')) === '');
  await admin.unroute('**/api/admin/members?*q=webst*');
  if (!appeared) await papi(admin, 'POST', 'admin/staff', { member: staffId });
  if (!(await staff.isVisible('#btn-admin'))) { await staff.reload(); await staff.waitForSelector('#btn-admin:not([hidden])'); await watchToasts(staff); }
  await staff.click('#btn-admin');
  await until(staff, noRows);
  const tabsOf = (page) => page.evaluate(() => [...document.querySelectorAll('.admin-tab')].filter((x) => !x.hidden).map((x) => x.textContent));
  note('탭 — 주인', await tabsOf(admin), '· 관리자', await tabsOf(staff));
  check('판매 설정·관리자 탭은 주인에게만', (await tabsOf(admin)).join() === '입금 확인,건의·문의,키,회원,판매 설정,관리자' && (await tabsOf(staff)).join() === '입금 확인,건의·문의,키,회원');
  // 남이 만든 키에는 만든 사람 이름 (내가 만든 키에는 없음)
  await staff.click('.admin-tab[data-tab=keys]');
  await staff.waitForSelector('#key-make');
  await staff.fill('#key-memo', '관리자 키');
  await staff.click('#key-make');
  await staff.waitForSelector('#keys-made:not([hidden])');
  await admin.click('.admin-tab[data-tab=keys]');
  await until(admin, () => document.getElementById('keys-list') && document.getElementById('keys-list').textContent.includes('관리자 키'));
  const rowOf = (page, memo) => page.evaluate((m) => ([...document.querySelectorAll('#keys-list .key-row')].find((x) => x.textContent.includes(m)) || { textContent: '' }).textContent, memo);
  const keyRows = [await rowOf(admin, '관리자 키'), await rowOf(admin, '두 번 누름')];
  note('키 줄', keyRows);
  check('남이 만든 키에는 만든 사람 이름', keyRows[0].includes('WebStaff') && keyRows[1] !== '' && !keyRows[1].includes('WebAdmin'));
  // 주인의 입금은 관리자가 확인하지 못한다
  await staff.click('.admin-tab[data-tab=deposits]');
  await admin.click('.admin-tab[data-tab=deposits]');
  await papi(admin, 'POST', 'license/deposit', { plan: 'm30', depositor: '주인돈' });
  await until(staff, () => document.getElementById('dep-list').textContent.includes('주인돈'), null, 1500);
  const ownerRow = await staff.evaluate(() => { const d = document.querySelector('#dep-list .dep'); return d ? { text: d.textContent, buttons: d.querySelectorAll('button').length } : { text: '', buttons: -1 }; });
  note('관리자가 본 주인의 입금', ownerRow);
  check('관리자에게는 주인의 입금에 단추 대신 "주인만 확인할 수 있습니다"', ownerRow.text.includes('주인만 확인할 수 있습니다') && ownerRow.buttons === 0);
  await papi(admin, 'DELETE', 'license/deposit');
  await until(staff, noRows);

  // ---- 두 사람이 거의 동시에 같은 입금을 확인: 기간은 한 번만, 늦은 쪽은 까닭을 보고 줄이 사라진다
  await papi(buyer, 'POST', 'license/deposit', { plan: 'm30', depositor: '동시' });
  await Promise.all([admin, staff].map((x) => x.waitForSelector('#dep-list .dep .dep-confirm')));
  const before2 = await memberOf('WebBuyer');
  await Promise.all([admin, staff].map((x) => x.evaluate(() => { window.toastsSeen = []; })));
  await Promise.all([ask(admin), ask(staff)]);
  await Promise.all([admin, staff].map((x) => x.waitForSelector('.dialog .actions .primary').catch(() => {})));
  await admin.waitForTimeout(400); // 창이 뜬 바로 뒤의 누름은 받지 않는다 (두 번 누르기)
  await Promise.all([admin, staff].map((x) => okInWindow(x).click({ timeout: 3000 }).catch(() => {})));
  const bothGone = (await Promise.all([admin, staff].map((x) => until(x, noRows, null, 3000)))).every(Boolean);
  const closed2 = (await Promise.all([admin, staff].map((x) => until(x, () => document.getElementById('shade').hidden, null, 1000)))).every(Boolean);
  const after2 = await memberOf('WebBuyer');
  const said = (await Promise.all([admin, staff].map(toastsOf))).map((x) => (x.some((y) => y.includes('입금을 확인했습니다')) ? '확인' : x.some((y) => y.includes('이미 처리한 입금입니다')) ? '늦음' : x));
  note('두 사람의 알림', said, '· 늘어난 날', (after2.until - before2.until) / 86400000, '· 줄 사라짐', bothGone, '· 창 닫힘', closed2);
  check('두 사람이 같은 입금을 확인 → 한쪽만 되고 기간은 한 번', said.slice().sort().join() === '늦음,확인' && after2.until - before2.until === 30 * 86400000 && bothGone && closed2);

  // 정지된 회원의 입금: 확인해도 정지는 그대로라고 알려 준다
  await papi(admin, 'POST', `admin/members/${before2.id}/suspend`, { reason: '잠깐', ref: 'suspend-for-deposit-1' });
  await papi(buyer, 'POST', 'license/deposit', { plan: 'm30', depositor: '정지중' });
  await admin.waitForSelector('#dep-list .dep .dep-confirm');
  await ask(admin);
  await admin.waitForTimeout(250);
  const suspAsk = await admin.textContent('#dialog');
  check('정지된 회원이면 "확인해도 정지는 그대로" 라고 알림', suspAsk.includes('확인해도 정지는 그대로'));
  await admin.keyboard.press('Escape');
  // 거절: 사유를 적어야 하고, 거절하면 줄이 사라진다
  await admin.click('#dep-list .dep .dep-reject');
  await admin.fill('.dialog .reject-reason', '입금이 없음');
  await admin.locator('.dialog .actions button', { hasText: /^거절하기$/ }).click();
  const rejected = await until(admin, noRows, null, 2000);
  check('거절 → 줄이 사라지고 회원에게 사유가 보임', rejected && await until(buyer, () => document.getElementById('license-pane').textContent.includes('입금이 없음'), null, 100).then(async (x) => x || (await papi(buyer, 'GET', 'license')).json.deposits[0].reason === '입금이 없음'));
  await papi(admin, 'POST', `admin/members/${before2.id}/unsuspend`, { ref: 'unsuspend-after-deposit-1' });

  // 탈퇴한 회원의 입금: 늘릴 기간이 없으므로 [거절] 만
  const left = await open();
  await login(left, 'WebGone');
  await papi(left, 'POST', 'license/deposit', { plan: 'm30', depositor: '떠난이' });
  await papi(left, 'DELETE', 'account');
  await left.close();
  await admin.click('.admin-tab[data-tab=deposits]');
  await until(admin, () => document.getElementById('dep-list').textContent.includes('떠난이'));
  const leftRow = await admin.evaluate(() => { const d = document.querySelector('#dep-list .dep'); return { text: d.textContent, buttons: [...d.querySelectorAll('button')].map((x) => x.textContent).join() }; });
  note('탈퇴한 회원의 입금', leftRow);
  check('탈퇴한 회원의 입금에는 [거절] 만', leftRow.text.includes('탈퇴한 회원') && leftRow.buttons === '거절');
  await admin.click('#dep-list .dep .dep-reject');
  await admin.fill('.dialog .reject-reason', '환불함');
  await admin.locator('.dialog .actions button', { hasText: /^거절하기$/ }).click();
  await until(admin, noRows, null, 2000);

  // ---- 숫자 여섯 개: 값이 맞고, 누르면 그 목록
  await papi(admin, 'POST', `admin/members/${(await memberOf('WebPhone')).id}/extend`, { days: 3, ref: 'phone-three-days-1' });
  await papi(admin, 'POST', `admin/members/${staffId}/suspend`, { reason: '숫자 시험', ref: 'staff-suspend-1' });
  await admin.click('#admin-back');
  await admin.click('#btn-admin');
  const sum = (await papi(admin, 'GET', 'admin/summary')).json;
  await until(admin, (n) => (document.querySelector('#admin-sum [data-go=suspended] b') || {}).textContent === String(n), sum.suspendedMembers);
  const shownSum = await admin.evaluate(() => [...document.querySelectorAll('#admin-sum button')].map((b) => [b.dataset.go, b.querySelector('span').textContent, Number(b.querySelector('b').textContent)]));
  note('숫자', shownSum);
  const go = {};
  for (const [name] of shownSum) {
    await admin.click(`#admin-sum [data-go=${name}]`);
    await admin.waitForTimeout(400);
    go[name] = await admin.evaluate(() => ({ tab: document.querySelector('.admin-tab.on').dataset.tab, sel: [...document.querySelectorAll('#admin-sum .sel')].map((x) => x.dataset.go).join(), rows: document.querySelectorAll('#mem-list .mem-row').length, text: (document.getElementById('mem-list') || {}).textContent || '' }));
  }
  note('누르면', Object.entries(go).map(([k, v]) => [k, v.tab, v.sel, v.rows]));
  check('숫자 여섯 개와 누르면 그 목록', JSON.stringify(shownSum) === JSON.stringify([['deposits', '입금 대기', 0], ['feedback', '볼 문의', 0], ['using', '지금 사용 중', sum.usingMembers], ['active', '이용권 있음', sum.activeMembers], ['soon', '곧 끝남', 1], ['suspended', '정지', 1]])
    && go.deposits && go.deposits.tab === 'deposits' && go.feedback.tab === 'feedback' && go.feedback.sel === 'feedback' && ['using', 'active', 'soon', 'suspended'].every((k) => go[k].tab === 'members' && go[k].sel === k) && go.deposits.sel === 'deposits'
    && go.using.rows === sum.usingMembers && go.active.rows === sum.activeMembers && go.soon.rows === 1 && go.soon.text.includes('WebPhone') && go.suspended.rows === 1 && go.suspended.text.includes('WebStaff'));
  // 정지된 관리자는 그동안 일을 멈춘다 → 열려 있던 운영 화면이 닫히고, 풀면 다시 [운영]
  const halted = await until(staff, () => document.getElementById('admin').hidden && document.getElementById('btn-admin').hidden, null, 1500);
  await papi(admin, 'POST', `admin/members/${staffId}/unsuspend`, { ref: 'staff-unsuspend-1' });
  const resumed = await until(staff, () => !document.getElementById('btn-admin').hidden, null, 1500);
  if (resumed) await staff.click('#btn-admin');
  // 관리자가 주인의 창을 열면 보기만 한다
  await staff.click('.admin-tab[data-tab=members]');
  await openMember(staff, 'WebAdmin');
  const ownerWin = await staff.evaluate(() => { const d = document.getElementById('dialog'); return { text: d.innerText, inputs: d.querySelectorAll('input, select').length, buttons: [...d.querySelectorAll('button')].map((x) => x.textContent).join() }; });
  note('관리자가 연 주인의 창', ownerWin);
  check('관리자가 주인의 창을 열면 바꾸는 칸이 없고 까닭만', ownerWin.text.includes('주인과 관리자의 이용권은 주인만 바꿀 수 있습니다') && ownerWin.inputs === 0 && ownerWin.buttons === '닫기');
  await staff.keyboard.press('Escape');
  // 회원 창을 열어 둔 채 빠지면: 창과 운영 화면이 닫히고 까닭, 그 뒤의 요청은 403
  await openMember(staff, 'WebBuyer');
  const working = await staff.evaluate(() => !document.getElementById('shade').hidden && !!document.querySelector('#dialog .ext'));
  // [대신 탈퇴시키기] 는 관리자에게도, 주인이 연 관리자의 창에도 없다 (아래 "대신 탈퇴시키기" 에서 판정)
  const canLeave = async (pg, name) => { await openMember(pg, name); return pg.evaluate(() => !!document.querySelector('#dialog .leave-for')); };
  const noLeave = [await staff.evaluate(() => !!document.querySelector('#dialog .leave-for'))];
  await admin.click('.admin-tab[data-tab=members]');
  await admin.locator('#mem-chips [data-filter=""]').click({ timeout: 2000 }).catch(() => {});
  await admin.waitForTimeout(350);
  noLeave.push(await canLeave(admin, 'WebStaff'));
  const staffWin = await textOf(admin, '#dialog');
  await admin.keyboard.press('Escape');
  await admin.waitForTimeout(200);
  await staff.evaluate(() => { window.toastsSeen = []; });
  await admin.click('.admin-tab[data-tab=staff]');
  await admin.locator('#staff-list .staff-row', { hasText: 'WebStaff' }).locator('button').click({ timeout: 2000 }).catch(() => {});
  await admin.locator('.dialog .actions button', { hasText: /^빼기$/ }).click({ timeout: 2000 }).catch(() => {});
  const removed = await until(staff, () => document.getElementById('shade').hidden && document.getElementById('admin').hidden && document.getElementById('btn-admin').hidden, null, 1500);
  const refused = (await papi(staff, 'GET', 'admin/summary')).status;
  note('관리자: 정지', halted, '· 풂', resumed, '· 창이 열려 있음', working, '· 뺌', removed, await toastsOf(staff), refused);
  check('회원 창을 열어 둔 채 관리자에서 빠지면 창과 운영 화면이 닫히고 까닭을 알림, 그 뒤 요청은 403', halted && resumed && working && removed && refused === 403 && (await toastsOf(staff)).includes('관리자에서 빠져 운영 화면을 닫았습니다'));
  check('뺀 사람은 관리자 목록에서 사라짐', await until(admin, () => document.querySelectorAll('#staff-list .staff-row').length === 1, null, 1500));
  if (!removed) await papi(admin, 'DELETE', `admin/staff/${staffId}`);

  // ---- 폰 360px 의 주인: 대기 입금이 있고(운영 (1)) 이용권 표시도 있을 때, 글자 "아주 크게"
  await papi(admin, 'POST', `admin/members/${(await memberOf('WebAdmin')).id}/extend`, { days: 42, ref: 'owner-extend-1' });
  await papi(buyer, 'POST', 'license/deposit', { plan: 'm30', depositor: '아주긴입금자이름이라도스무글자까지입니다' });
  const small = await open({ width: 360, height: 740 }, { hasTouch: true, isMobile: true, deviceScaleFactor: 2 });
  await login(small, 'WebAdmin', true);
  const cuts = [];
  for (const [lang, scale] of [['ko', 'normal'], ['ko', 'huge'], ['en', 'huge']]) {
    await papi(small, 'POST', 'settings', { lang, textScale: scale });
    await small.reload();
    await small.waitForSelector('#btn-admin:not([hidden])');
    await until(small, () => document.getElementById('admin-count').textContent.trim() === '(1)');
    await small.click('#btn-admin');
    await small.waitForSelector('#dep-list .dep .dep-confirm');
    await small.waitForTimeout(300);
    const bad = await small.evaluate(() => {
      const cut = (e) => e.scrollWidth > e.clientWidth;
      const all = [...document.querySelectorAll('.title b, .top button, .top .lic-badge, .admin-tab, #admin-sum button, #admin-sum span, #admin-body button')].filter((e) => e.getClientRects().length);
      const out = all.filter((e) => cut(e) || e.getBoundingClientRect().right > innerWidth + 0.5 || e.getBoundingClientRect().left < -0.5).map((e) => (e.id || e.className || e.tagName) + ':' + e.textContent.trim());
      if (document.documentElement.scrollWidth > innerWidth) out.push('화면 폭 ' + document.documentElement.scrollWidth);
      const body = document.getElementById('admin-body');
      if (body.scrollWidth > body.clientWidth) out.push('내용 폭 ' + body.scrollWidth + '/' + body.clientWidth);
      return { bad: out, tabs: new Set([...document.querySelectorAll('.admin-tab')].filter((e) => !e.hidden).map((e) => Math.round(e.getBoundingClientRect().top))).size, top: document.querySelector('.top').offsetHeight };
    });
    await small.screenshot({ path: `${S}/shots/admin-360-${lang}-${scale}.png` });
    cuts.push([lang, scale, bad]);
  }
  note('360px', cuts);
  check('360px·아주 크게·영어에서 탭 글과 머리 줄 제목이 안 잘림', cuts.every(([, , x]) => !x.bad.length && x.tabs === 1));
  await papi(small, 'POST', 'settings', { lang: 'system', textScale: 'normal' });
  await small.close();
  await papi(buyer, 'DELETE', 'license/deposit');

  // ---- 회원: 거르기·줄의 글
  const none = await open();
  await login(none, 'WebNone');
  const stopped = await open();
  await login(stopped, 'WebStop');
  await stopped.context().close();
  const seoul = (ms) => new Intl.DateTimeFormat('en-CA', { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' }).format(ms);
  const endOf = (ms) => Date.parse(seoul(ms) + 'T23:59:59+09:00');
  const change = async (name, what, body) => (await papi(admin, 'POST', `admin/members/${(await memberOf(name)).id}/${what}`, { ref: `${what}-${name}-${Date.now()}`, ...body })).status;
  note('준비', await change('WebPhone', 'set', { until: endOf(Date.now()), sessions: 2 }), await change('WebStaff', 'set', { forever: true, until: null, sessions: 4 }), await change('WebStop', 'suspend', { reason: '환불 확인 중' }));

  // ---- 머리 줄의 남은 날 (3.12.1): 폰은 짧게, 끝나기 7일 전부터(운영 화면의 "곧 끝남" 과 같은 날수) 눈에 띄게
  const lastDay = await until(phone, () => document.getElementById('lic').innerText.trim() === 'D-DAY' && document.getElementById('lic').classList.contains('soon'));
  note('폰의 머리 줄', await phone.evaluate(() => document.getElementById('lic').innerText));
  await phone.screenshot({ path: S + '/shots/badge-last-day-390.png' });
  check('운영자가 오늘까지로 정하면 그 회원의 폰 머리 줄이 바로 D-DAY', lastDay);
  const badge = (lic) => buyer.evaluate(async ({ en, ...lic }) => {
    const { state } = await import('/state.js');
    const { renderLicenseBadge } = await import('/license.js');
    const { setEnglish } = await import('/ui.js');
    const was = state.license, b = document.getElementById('lic');
    state.license = { active: true, source: 'license', until: null, forever: false, sessions: 0, ...lic };
    setEnglish(!!en);
    renderLicenseBadge();
    const out = [b.querySelector('.lic-long').textContent, b.querySelector('.lic-short').textContent, b.classList.contains('soon') ? '곧' : ''].join('|');
    state.license = was;
    setEnglish(false);
    renderLicenseBadge();
    return out;
  }, lic);
  const inDays = (n) => endOf(Date.now() + n * 86400000);
  const badges = [];
  for (const lic of [{ until: inDays(8) }, { until: inDays(7) }, { until: inDays(0) }, { until: Date.now() - 3 * 86400000 }, { forever: true }, { source: 'free', until: inDays(12) }, { source: 'free', forever: true },
    { en: true, until: inDays(23) }, { en: true, until: inDays(1) }, { en: true, until: inDays(0) }, { en: true, until: Date.now() - 1000 }]) badges.push(await badge(lic));
  note('머리 줄의 글', badges);
  check('머리 줄: 8일·7일·오늘·이미 지난 때(끝났다는 소식 전)·무기한·기한 있는 무료 이용·무료 이용·영어', badges.join('\n') === [
    '이용권 8일 남음|D-8|', '이용권 7일 남음|D-7|곧', '이용권 오늘 끝남|D-DAY|곧', '이용권 끝남|끝남|곧', '무기한|무기한|', '무료 이용 12일 남음|D-12|', '무료 이용|무료 이용|',
    'Licence: 23 days left|23d|', 'Licence: 1 day left|1d|곧', 'Licence: Ends today|Today|곧', 'Licence: Ended|Ended|곧'].join('\n'));
  const enTitle = await buyer.evaluate(async (until) => {
    const { state } = await import('/state.js');
    const { renderLicenseBadge } = await import('/license.js');
    const { setEnglish } = await import('/ui.js');
    const was = state.license;
    state.license = { active: true, source: 'license', until, forever: false, sessions: 2 };
    setEnglish(true);
    renderLicenseBadge();
    const out = document.getElementById('lic').title;
    state.license = was;
    setEnglish(false);
    renderLicenseBadge();
    return out;
  }, inDays(23));
  note('영어 설명', enTitle);
  check('영어 화면의 끝나는 때에 한국어가 섞이지 않음', /^Access: 23 days left · until [A-Z][a-z]{2} \d{1,2}, \d{4}, 11:59\sPM · 2 concurrent$/.test(enTitle));
  // 여섯 색 모두에서 곧 끝난다는 바탕이 보이고 글이 읽힌다
  const tints = [];
  for (const look of ['classic-dark', 'classic-light', 'pixel-dark', 'pixel-light', 'clean-dark', 'clean-light']) {
    await phone.evaluate((look) => { document.documentElement.dataset.look = look; }, look);
    await phone.waitForTimeout(250);
    tints.push(await phone.evaluate((look) => {
      const c = document.createElement('canvas').getContext('2d', { willReadFrequently: true });
      const mix = (...layers) => { c.clearRect(0, 0, 1, 1); for (const l of layers) { c.fillStyle = l; c.fillRect(0, 0, 1, 1); } return [...c.getImageData(0, 0, 1, 1).data].slice(0, 3); };
      const lum = (rgb) => rgb.map((v) => (v / 255 <= 0.03928 ? v / 255 / 12.92 : ((v / 255 + 0.055) / 1.055) ** 2.4)).reduce((s, v, i) => s + v * [0.2126, 0.7152, 0.0722][i], 0);
      const bar = getComputedStyle(document.querySelector('.top')).backgroundColor, s = getComputedStyle(document.getElementById('lic'));
      const plain = mix(bar), tint = mix(bar, s.backgroundColor), [a, b] = [lum(mix(bar, s.backgroundColor, s.color)), lum(tint)];
      return { look, contrast: Math.round((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) * 10) / 10, tint: Math.max(...plain.map((v, i) => Math.abs(v - tint[i]))) };
    }, look));
  }
  note('곧 끝남의 색', tints);
  check('곧 끝남: 여섯 색 모두 바탕이 눈에 띄고 글자의 대비가 4.5 이상', tints.every((x) => x.tint >= 30 && x.contrast >= 4.5));
  // 폰 360px·영어·글자 "아주 크게": 이용권 표시가 있어도 제목이 안 잘린다 (위의 360px 시험은 이용권 표시가 숨는 주인의 화면이다)
  await phone.setViewportSize({ width: 360, height: 740 });
  await papi(phone, 'POST', 'settings', { lang: 'en', textScale: 'huge' });
  await until(phone, () => document.documentElement.lang === 'en');
  const titles = [];
  for (const days of [0, 23, 365]) {
    titles.push(await phone.evaluate(async (end) => {
      const { state } = await import('/state.js');
      const { renderLicenseBadge } = await import('/license.js');
      state.license = { ...state.license, until: end };
      renderLicenseBadge();
      const b = document.querySelector('.title b');
      return { text: document.getElementById('lic').innerText, cut: b.scrollWidth > b.clientWidth || [...document.querySelectorAll('.top button')].some((e) => e.getClientRects().length && (e.scrollWidth > e.clientWidth || e.getBoundingClientRect().right > innerWidth)) };
    }, inDays(days)));
  }
  await phone.screenshot({ path: S + '/shots/badge-360-en-huge.png' });
  note('360px·영어·아주 크게', titles);
  check('폰 360px·영어·글자 "아주 크게": 이용권 표시와 함께 제목·단추가 안 잘림', titles.every((x) => !x.cut) && titles.map((x) => x.text).join() === 'Today,23d,365d');
  await papi(phone, 'POST', 'settings', { lang: 'system', textScale: 'normal' });
  await until(phone, () => document.documentElement.lang === 'ko');
  await phone.setViewportSize({ width: 390, height: 844 });
  // 끊긴 사이의 이용 기간 소식은 다시 오지 않는다: 예전 값을 든 화면이 다시 붙으면 서버의 지금 값으로 고친다 (브라우저의 setOffline 은 이미 열린 실시간 연결을 끊지 않는다)
  const rejoin = (page, lic, slow = 0) => page.evaluate(async ([lic, slow]) => {
    const { state } = await import('/state.js');
    const { renderLicensePane } = await import('/license.js');
    if (slow) { const real = Date.now; Date.now = () => real() - slow; }
    state.license = lic;
    renderLicensePane();
    const before = document.querySelector('#lic .lic-long').textContent;
    (await import('/session.js')).startStream();
    return before;
  }, [lic, slow]);
  const stale = { active: true, source: 'license', until: Date.now() - 60000, forever: false, sessions: 2 };
  const renewed = [await rejoin(phone, stale), await until(phone, () => document.querySelector('#lic .lic-long').textContent.startsWith('이용권 오늘 끝남'))];
  const lapsed = [await rejoin(none, stale), await until(none, () => document.querySelector('#lic .lic-long').textContent === '이용권 없음' && !document.getElementById('license-pane').hidden)];
  note('다시 연결', renewed, lapsed);
  check('끊긴 사이 이용 기간이 늘었거나 끝났으면 다시 연결됐을 때 바로 맞춘다', [renewed, lapsed].every(([before, now]) => before.startsWith('이용권 끝남') && now));
  // 넣다 만 키: 이용 기간이 그대로면 다시 연결돼도 이용권 화면을 다시 그리지 않는다
  await none.fill('#license-pane input', 'JAMSU-AB');
  await none.evaluate(async () => (await import('/session.js')).startStream());
  await none.waitForTimeout(1200);
  check('이용 기간이 그대로면 다시 연결돼도 넣던 키가 남음', (await none.inputValue('#license-pane input')) === 'JAMSU-AB');
  // 하루 늦은 컴퓨터의 시계: 서버의 시각으로 센다
  await rejoin(phone, stale, 86400000);
  const slowClock = await until(phone, () => document.querySelector('#lic .lic-long').textContent.startsWith('이용권 오늘 끝남'));
  note('하루 늦은 시계', await phone.evaluate(() => document.getElementById('lic').innerText));
  check('컴퓨터의 시계가 하루 늦어도 남은 날은 서버와 같다', slowClock);
  // 남은 날은 한국 날짜로 센다: 브라우저의 시간대가 달라도 서버의 셈(License.kt 의 daysLeft)과 같은 표
  const abroad = await open(undefined, { timezoneId: 'America/Los_Angeles' });
  await abroad.goto(BASE);
  const counted = await abroad.evaluate(async () => {
    const { daysLeft } = await import('/ui.js');
    const kst = (x) => Date.parse(x + '+09:00');
    return [['12-13T23:59:59', '12-13T12:00:00'], ['12-14T00:00:00', '12-13T12:00:00'], ['12-14T00:00:01', '12-13T12:00:00'], ['12-31T11:00:00', '12-13T12:00:00'], ['12-14T09:00:00', '12-13T23:59:00'], ['12-14T09:00:00', '12-14T00:01:00'], ['12-10T09:00:00', '12-13T12:00:00']]
      .map(([end, now]) => daysLeft(kst('2026-' + end), kst('2026-' + now))).join();
  }).catch((e) => e.message);
  await abroad.context().close();
  note('남은 날의 셈', counted);
  check('남은 날의 셈: 밤 12시 정각에 끝나면 그 앞날까지, 지났으면 -1, 다른 나라에서 봐도 한국 날짜로', counted === '0,0,1,18,1,0,-1');

  await admin.click('.admin-tab[data-tab=members]');
  await admin.waitForSelector('#mem-list .mem-row');
  const listOf = (page) => page.evaluate(() => [...document.querySelectorAll('#mem-list .mem-row')].map((x) => { const q = (c) => (x.querySelector(c) || { textContent: '' }).textContent; return { name: (x.querySelector('.nm') || { firstChild: null }).firstChild?.textContent, left: q('.left'), cls: (x.querySelector('.left') || {}).className, more: q('.more'), role: q('.role') }; }));
  const chip = async (page, f) => { await page.locator(`#mem-chips [data-filter="${f}"]`).click({ timeout: 2000 }).catch(() => {}); await page.waitForTimeout(350); return listOf(page); };
  const by = {};
  for (const f of ['active', 'soon', 'suspended', 'none', '']) by[f] = await chip(admin, f);
  const names = (f) => by[f].map((x) => x.name).sort().join();
  note('거르기', Object.keys(by).map((f) => [f, names(f)]));
  check('거르기마다 나오는 회원', names('active') === 'WebAdmin,WebBuyer,WebPhone,WebStaff' && names('soon') === 'WebPhone' && names('suspended') === 'WebStop' && names('none') === 'WebNone' && names('') === 'WebAdmin,WebBuyer,WebNone,WebPhone,WebStaff,WebStop');
  const rows = Object.fromEntries(by[''].map((x) => [x.name, x]));
  note('줄', rows);
  const lefts = ['WebAdmin', 'WebPhone', 'WebStaff', 'WebStop', 'WebNone'].map((n) => (rows[n] || {}).left).join();
  check('남은 날 글: 42일 남음·오늘 끝남·무기한·정지됨·이용권 없음', lefts === '42일 남음,오늘 끝남,무기한,정지됨,이용권 없음' && / soon/.test(rows.WebPhone.cls) && !/ soon/.test(rows.WebAdmin.cls));
  check('줄의 끝: 끝나는 날·동시 수, 정지 사유, 가입한 날, 주인 표시', rows.WebPhone && rows.WebPhone.more === `${day(Date.now())} 까지 · 동시 2개` && rows.WebStaff.more === '동시 4개' && rows.WebStop.more === '환불 확인 중' && /^\d+월 \d+일 가입$/.test(rows.WebNone.more) && rows.WebAdmin.role === '주인' && rows.WebBuyer.role === '');
  check('위의 숫자와 거르기가 같이 켜짐', await chip(admin, 'soon').then(() => admin.evaluate(() => [...document.querySelectorAll('#admin-sum .sel')].map((x) => x.dataset.go).join() === 'soon' && document.querySelector('#mem-chips .on').dataset.filter === 'soon')).catch(() => false));
  await admin.screenshot({ path: S + '/shots/admin-members.png' });

  // 찾기: 거르기와 함께
  await chip(admin, '');
  await admin.fill('#mem-q', 'webBUYER');
  await until(admin, () => document.querySelectorAll('#mem-list .mem-row').length === 1); // 찾기는 입력이 멈춘 뒤에 돈다
  check('운영자: 회원 찾기 (대소문자 상관없이)', (await listOf(admin)).map((x) => x.name).join() === 'WebBuyer');

  // ---- 회원 창: 기간 늘리기 (미리 보기 = 실제, 두 번 눌러도 한 번)
  const extends_ = [];
  admin.on('request', (q) => { if (q.method() === 'POST' && /\/extend$/.test(q.url())) extends_.push(q.url()); });
  await openMember(admin, 'WebBuyer');
  const before3 = await memberOf('WebBuyer');
  const win = await admin.evaluate(() => { const d = document.getElementById('dialog'); return { big: (d.querySelector('.big-left') || {}).textContent, sub: d.querySelector('.big-left') && d.querySelector('.big-left').nextElementSibling.textContent, hist: [...d.querySelectorAll('.hist > span')].map((x) => x.textContent) }; });
  note('회원 창', win);
  check('회원 창: 남은 날을 크게, 끝나는 때·동시 수·계정', win.big === `${before3.daysLeft}일 남음` && win.sub.startsWith(day(before3.until)) && / (오전|오후) \d+:\d\d 까지 · 동시 2개 · 계정 WebBuyer$/.test(win.sub));
  await admin.screenshot({ path: S + '/shots/admin-member.png' });
  await admin.fill('#dialog .ext input', '12').catch(() => {});
  const twelve = await admin.evaluate(() => [document.querySelector('#dialog .ext-line button')?.textContent, [...document.querySelectorAll('#dialog .ext .on')].length]);
  await admin.fill('#dialog .ext input', '0').catch(() => {});
  const wrongDays = await admin.evaluate(() => document.querySelector('#dialog .ext-line button')?.disabled);
  await admin.locator('#dialog .ext .choice', { hasText: '30일' }).click({ timeout: 2000 }).catch(() => {});
  const preview = await textOf(admin, '#dialog .ext-line');
  await admin.locator('#dialog .ext-line button').dblclick({ timeout: 2000 }).catch(() => {});
  await until(admin, () => document.getElementById('shade').hidden, null, 3000);
  await admin.waitForTimeout(400);
  const after3 = await memberOf('WebBuyer');
  note('12일', twelve, '· 0일이면 못 누름', wrongDays, '· 미리 보기', preview, '· 실제', day(before3.until), '→', day(after3.until), '· 요청', extends_.length);
  check('[30일] 미리 보기 = 실제로 늘어난 날, 두 번 눌러도 한 번만', preview === `${day(before3.until)} → ${day(after3.until)}30일 늘리기` && after3.until - before3.until === 30 * 86400000 && extends_.length === 1);
  check('날수를 직접 적으면 단추 글이 따라가고, 틀린 날수는 못 누름', twelve[0] === '12일 늘리기' && twelve[1] === 0 && wrongDays === true);

  // 기록: 사람이 읽는 글로, 처리한 사람 이름
  await openMember(admin, 'WebBuyer');
  const hist = await admin.evaluate(() => { const x = [...document.querySelectorAll('#dialog .hist > span')].map((e) => e.textContent.replaceAll('\u00a0', ' ')); const out = []; for (let i = 0; i < x.length; i += 3) out.push(x.slice(i, i + 3)); return out; });
  note('기록', hist);
  const said3 = (re, who) => hist.some((x) => re.test(x[1]) && x[2] === who);
  check('기록이 읽는 글로, 처리한 사람 이름', /^오늘 \d\d:\d\d$/.test((hist[0] || [''])[0]) && (hist[0] || [])[1] === `직접 30일 늘림 → ${day(after3.until)}` && said3(/^키를 넣음, 30일 늘림 → \d{4}\. \d+\. \d+\. · 동시 2개$/, 'WebBuyer')
    && said3(/^입금 D1 확인, 30일 늘림 → \d{4}\. \d+\. \d+\.$/, 'WebAdmin') && said3(/^이용 정지 \(잠깐\)$/, 'WebAdmin') && said3(/^정지를 풂$/, 'WebAdmin'));
  // 끝나는 날을 직접 정하기 (접혀 있다가 펼친다, 지금 값이 채워져 있다)
  const foldedFirst = await admin.evaluate(() => { const f = document.querySelector('#dialog .fold-link'); const d = document.querySelector('#dialog input[type=date]'); return !!f && !(d && d.getClientRects().length); });
  await admin.locator('#dialog .fold-link').click({ timeout: 2000 }).catch(() => {});
  const filled = await admin.evaluate(() => (document.querySelector('#dialog input[type=date]') || {}).value);
  const target = after3.until + 5 * 86400000;
  await admin.fill('#dialog input[type=date]', seoul(target)).catch(() => {});
  await admin.locator('#dialog button', { hasText: /^이대로 정하기$/ }).click({ timeout: 2000 }).catch(() => {});
  await until(admin, () => document.getElementById('shade').hidden, null, 3000);
  const after4 = await memberOf('WebBuyer');
  note('직접 정하기', foldedFirst, filled, seoul(after3.until), '→', new Date(after4.until).toISOString());
  check('끝나는 날을 직접 정하기: 접혀 있고, 지금 날짜가 채워져 있고, 그날 밤까지', foldedFirst && filled === seoul(after3.until - 1) && Math.abs(after4.until - endOf(target)) < 1000);
  await admin.fill('#mem-q', '');
  await until(admin, () => document.querySelectorAll('#mem-list .mem-row').length > 1);
  await openMember(admin, 'WebStaff');
  const foreverWin = await admin.evaluate(() => { const d = document.getElementById('dialog'); return [(d.querySelector('.big-left') || {}).textContent, !!d.querySelector('.ext'), !!d.querySelector('.fold-link')]; });
  note('무기한 회원의 창', foreverWin);
  check('무기한이면 늘리는 칸이 없음 (직접 정하기는 있음)', foreverWin.join() === '무기한,false,true');
  await admin.keyboard.press('Escape');

  // ---- 지금 사용 중: 잠수를 켠 회원이 서버 이름·시간과 함께, 사이트를 열어 둔 회원도
  const put = (id, name, address) => papi(buyer, 'PUT', 'servers/' + id, { name, address, walkOnJoin: false });
  await put('u1', '바다마을 야생', '127.0.0.1:' + STAY);
  await put('u2', '산호섬 RPG', '127.0.0.1:1');
  note('시작', (await papi(buyer, 'POST', 'servers/u1/start', { force: true })).status, (await papi(buyer, 'POST', 'servers/u2/start', { force: true })).status);
  const playing = async () => ((await memberOf('WebBuyer')).now || { servers: [] }).servers.map((x) => x.state).join();
  for (let i = 0; i < 80 && await playing() !== 'ONLINE,WAITING_RECONNECT'; i++) await admin.waitForTimeout(250);
  for (let i = 0; i < 80 && (await memberOf('WebStop')).now; i++) await admin.waitForTimeout(500); // 창을 닫은 회원은 서버가 다음에 보낼 때(15초마다) 빠진다
  await admin.click('#admin-sum [data-go=using]');
  await until(admin, () => /바다마을 야생 \d+분/.test((document.getElementById('mem-list') || { textContent: '' }).textContent), null, 4000);
  const using = await listOf(admin);
  const total = await textOf(admin, '#mem-total');
  note('지금 사용 중', total, using);
  check('지금 사용 중: 잠수를 켠 회원이 먼저, 서버 이름·시간과 함께', using[0] && using[0].name === 'WebBuyer' && /^바다마을 야생 \d+분, 산호섬 RPG 재접속 대기 · 사이트 열어 둠$/.test(using[0].more));
  check('맨 위에 "N명 · 잠수 2개", 숫자와 같음', total === `${using.length}명 · 잠수 2개` && (await textOf(admin, '#admin-sum [data-go=using] b')) === String(using.length));
  check('사이트만 열어 둔 회원도, 정지된 회원도 지금 쓰면 나옴', using.some((x) => x.name === 'WebNone' && x.more === '사이트 열어 둠') && using.some((x) => x.name === 'WebAdmin') && !using.some((x) => x.name === 'WebStop'));
  await admin.screenshot({ path: S + '/shots/admin-using.png' });
  // 회원 창의 "지금" — 다른 거르기에서 열어도
  await chip(admin, 'active');
  await openMember(admin, 'WebBuyer');
  const nowBox = await admin.evaluate(() => { const h = [...document.querySelectorAll('#dialog .set-section')].find((x) => x.textContent === '지금'); const out = []; for (let e = h && h.nextElementSibling; e && !e.classList.contains('set-section'); e = e.nextElementSibling) out.push(e.innerText.replace(/\s+/g, ' ')); return out; });
  note('지금', nowBox);
  check('회원 창의 "지금": 서버 이름·주소·상태·계정, 열어 둔 화면 수', nowBox.length === 3 && new RegExp(`^바다마을 야생 127\\.0\\.0\\.1:${STAY} · 접속 중 \\d+분 · WebBuyer$`).test(nowBox[0]) && nowBox[1] === '산호섬 RPG 127.0.0.1:1 · 재접속 대기 · WebBuyer' && nowBox[2] === '사이트를 열어 둔 화면 1개');
  // 새로 받는 때: 지금 사용 중을 보고 있고, 창이 없고, 화면이 보일 때만
  const asks = [];
  admin.on('request', (q) => { if (/admin\/members\?/.test(q.url())) asks.push(q.url()); });
  const tick = async () => { asks.length = 0; await admin.evaluate(() => import('/members.js').then((m) => m.tickMembers(), () => {})); await admin.waitForTimeout(250); return asks.length; };
  const ticks = { '창을 열어 둠': await tick() };
  await admin.keyboard.press('Escape');
  ticks['다른 거르기'] = await tick();
  await chip(admin, 'using');
  ticks['보는 중'] = await tick();
  // 서버가 잠깐 답하지 않아도 보던 목록은 그대로, 알림은 없음 (10초마다 뜨지 않게)
  const before = (await listOf(admin)).length;
  await admin.route('**/api/admin/members?*', (r) => r.abort());
  await admin.evaluate(() => { window.toastsSeen = []; });
  const failed = [await tick(), (await listOf(admin)).length === before, await toastsOf(admin)];
  await admin.unroute('**/api/admin/members?*');
  note('새로 받기 실패', failed);
  check('지금 사용 중: 저절로 새로 받다 실패하면 조용히, 보던 목록 그대로', failed[0] === 1 && before > 0 && failed[1] && failed[2].length === 0);
  await admin.evaluate(() => Object.defineProperty(document, 'hidden', { value: true, configurable: true }));
  ticks['화면을 가림'] = await tick();
  await admin.evaluate(() => { delete document.hidden; });
  await admin.click('#admin-back');
  ticks['운영 화면을 닫음'] = await tick();
  note('새로 받기', ticks);
  check('지금 사용 중은 보는 동안만 새로 받음 (창·다른 거르기·가린 화면·닫은 화면이면 쉼)', Object.values(ticks).join() === '0,0,1,0,0');
  // 손대지 않아도: 새로 연 회원이 나타나고, 창을 닫으면 빠진다 (서버가 끊긴 연결을 알아채는 데 최대 30초쯤)
  await admin.click('#btn-admin');
  await chip(admin, 'using');
  const guest2 = await open();
  await login(guest2, 'WebStop', true);
  const came = await until(admin, () => document.getElementById('mem-list').textContent.includes('WebStop'), null, 13000);
  await guest2.context().close();
  const left2 = await until(admin, () => !document.getElementById('mem-list').textContent.includes('WebStop'), null, 60000);
  note('손대지 않고: 나타남', came, '· 빠짐', left2);
  check('지금 사용 중: 사이트를 연 회원이 저절로 나타나고, 창을 닫으면 빠짐', came && left2);

  // ---- 폰 360px: 이름이 아주 긴 서버 셋을 켠 회원의 줄과 창
  const long = '가나다라마바사아자차카타파하'.repeat(5).slice(0, 60);
  await papi(buyer, 'POST', 'servers/u2/stop');
  await change('WebBuyer', 'set', { until: after4.until, sessions: 4 });
  for (const [i, n] of [[3, long], [4, 'W'.repeat(60)], [5, long]]) { await put('u' + i, n, '127.0.0.1:' + i); note('긴 이름', (await papi(buyer, 'POST', `servers/u${i}/start`, { force: true })).status); }
  const tiny = await open({ width: 360, height: 740 }, { hasTouch: true, isMobile: true, deviceScaleFactor: 2 });
  await login(tiny, 'WebAdmin', true);
  await tiny.waitForSelector('#btn-admin:not([hidden])');
  const wide = [];
  const overflow = () => { const out = []; for (const [n, e] of [['화면', document.documentElement], ['내용', document.getElementById('admin-body')], ['창', document.getElementById('dialog')]]) if (e.scrollWidth > e.clientWidth) out.push(`${n} ${e.scrollWidth}/${e.clientWidth}`); for (const e of document.querySelectorAll('#mem-list .mem-row, #mem-chips .chip, #dialog > *, #dialog button, #staff-list .staff-row')) { const b = e.getBoundingClientRect(); if (b.width && (b.right > innerWidth + 0.5 || b.left < -0.5)) out.push((e.className || e.tagName) + ' ' + Math.round(b.right)); } return out; };
  for (const scale of ['normal', 'huge']) {
    await papi(tiny, 'POST', 'settings', { textScale: scale });
    await tiny.reload();
    await tiny.waitForSelector('#btn-admin:not([hidden])');
    await tiny.click('#btn-admin');
    await tiny.click('.admin-tab[data-tab=members]');
    const r = await chip(tiny, 'using');
    wide.push([scale, r.length > 1 && r[0].name === 'WebBuyer', await tiny.evaluate(overflow)]);
    await tiny.screenshot({ path: `${S}/shots/admin-360-using-${scale}.png` });
    await openMember(tiny, 'WebBuyer');
    await tiny.locator('#dialog .fold-link').click({ timeout: 2000 }).catch(() => {});
    wide.push([scale + ' 창', await tiny.isVisible('#dialog .big-left'), await tiny.evaluate(overflow)]);
    await tiny.screenshot({ path: `${S}/shots/admin-360-member-${scale}.png` });
    await tiny.keyboard.press('Escape');
    await tiny.click('.admin-tab[data-tab=staff]');
    await tiny.waitForSelector('#staff-list .staff-row', { timeout: 2000 }).catch(() => {});
    wide.push([scale + ' 관리자', await tiny.isVisible('#staff-list .staff-row'), await tiny.evaluate(overflow)]);
  }
  note('360px', wide);
  check('360px: 이름이 아주 긴 서버 셋을 켠 회원의 줄·창과 관리자 탭이 안 넘침', wide.every(([, seen, out]) => seen && !out.length));
  await papi(tiny, 'POST', 'settings', { textScale: 'normal' });
  await tiny.close();

  // ---- 정지: 창의 왼쪽 끝 단추 → 사유 → 잠수가 멈추고 구매자에게 사유
  await chip(admin, '');
  await openMember(admin, 'WebBuyer');
  const apart = await admin.evaluate(() => { const b = [...document.querySelectorAll('#dialog .actions button')]; return b.length === 2 && b[0].textContent === '이용 정지' && b[0].getBoundingClientRect().right < b[1].getBoundingClientRect().left - 100; });
  check('[이용 정지] 는 [닫기] 와 떨어진 왼쪽 끝', apart);
  await admin.locator('.dialog .actions button', { hasText: /^이용 정지$/ }).click({ timeout: 2000 }).catch(() => {});
  await admin.waitForSelector('.dialog .susp-reason', { timeout: 2000 }).catch(() => {});
  await admin.fill('.dialog .susp-reason', '시험 정지').catch(() => {});
  await admin.locator('.dialog .actions button', { hasText: /^정지하기$/ }).click({ timeout: 2000 }).catch(() => {});
  await buyer.waitForSelector('#license-pane:not([hidden])', { timeout: 10000 }).catch(() => {});
  check('운영자: 정지 → 구매자는 이용권 화면 + 사유', await buyer.isVisible('#license-pane') && (await buyer.textContent('#license-pane')).includes('시험 정지') && (await buyer.textContent('#lic')).includes('정지됨'));
  check('정지하면 켜 둔 잠수가 멈춰 지금 사용 중의 잠수 수에서 빠짐', (await papi(admin, 'GET', 'admin/summary')).json.usingSessions === 0);
  await until(admin, () => document.getElementById('shade').hidden && document.getElementById('mem-list').textContent.includes('시험 정지'), null, 2000);
  await openMember(admin, 'WebBuyer');
  await admin.locator('.dialog .actions button', { hasText: /^정지 풀기$/ }).click({ timeout: 2000 }).catch(() => {});
  check('[정지 풀기] → 다시 이용권으로', await until(admin, () => document.getElementById('shade').hidden, null, 2000) && !(await memberOf('WebBuyer')).suspended);

  // ---- 입금 확인 탭을 띄워 둔 사이에 바뀐 것들
  const askFor = (who) => papi(buyer, 'POST', 'license/deposit', { plan: 'm30', depositor: who });
  const live = (on) => admin.evaluate((x) => import('/session.js').then((m) => (x ? m.startStream() : m.stopStream())), on);
  // 그 회원의 기간이 바뀜 (회원이 키를 넣거나 다른 사람이 늘려도 운영 화면에는 소식이 없다)
  await admin.click('.admin-tab[data-tab=deposits]');
  await until(admin, noRows);
  await askFor('뒤늦게');
  await until(admin, pendingRow, null, 1500);
  const was = await memberOf('WebBuyer');
  await change('WebBuyer', 'extend', { days: 45 });
  await admin.evaluate(() => { window.toastsSeen = []; });
  await ask(admin);
  await admin.waitForTimeout(600);
  const lateAsk = ((await textOf(admin, '#dialog')).match(/(\d{4}\. \d+\. \d+\.) → (\d{4}\. \d+\. \d+\.) 까지/) || []).slice(1).join(' → ');
  await okInWindow(admin).click({ timeout: 2000 }).catch(() => {});
  await until(admin, noRows, null, 2000);
  const is = await memberOf('WebBuyer');
  const toldEnd = (await toastsOf(admin)).filter((x) => x.includes('확인했습니다')).pop();
  note('묻는 창', lateAsk, '· 실제', day(was.until), '→ 45일 늘림 → 입금 30일 →', day(is.until), '· 알림', toldEnd);
  check('목록을 띄워 둔 사이 회원의 기간이 바뀌었어도 묻는 창의 날 = 실제, 알림에도 끝나는 날', is.until - was.until === 75 * 86400000
    && lateAsk === `${day(was.until + 45 * 86400000)} → ${day(is.until)}` && toldEnd === `입금을 확인했습니다 · ${day(is.until)} 까지`);
  // 실시간 연결이 끊긴 사이에 회원이 취소한 입금을 누름
  await askFor('취소할것');
  await until(admin, pendingRow, null, 1500);
  await live(false);
  await papi(buyer, 'DELETE', 'license/deposit');
  await admin.waitForTimeout(300);
  const ghost = await admin.evaluate(pendingRow);
  await admin.evaluate(() => { window.toastsSeen = []; });
  await ask(admin);
  const dropped = await until(admin, noRows, null, 2000) && await admin.evaluate(() => document.getElementById('shade').hidden);
  note('끊긴 사이 취소된 입금: 남아 있던 줄', ghost, '· 누른 뒤 사라짐', dropped, await toastsOf(admin));
  check('끊긴 사이 없어진 입금을 누르면 묻지 않고 까닭을 알리고 줄을 지움', ghost && dropped && (await toastsOf(admin)).some((x) => x.includes('이미 처리한 입금')));
  if (!dropped) await admin.keyboard.press('Escape');
  // 끊긴 사이에 온 입금은 다시 붙자마자 보인다 (지난 소식은 다시 오지 않는다)
  await askFor('끊긴사이');
  await admin.waitForTimeout(300);
  const unseen = !(await textOf(admin, '#dep-list')).includes('끊긴사이');
  await live(true);
  const caught = await until(admin, () => document.getElementById('dep-list').textContent.includes('끊긴사이'), null, 2000) && await until(admin, pendingShown, 1, 2000);
  note('끊긴 사이에 온 입금: 그때', unseen ? '안 보임' : '보임', '· 다시 붙은 뒤', caught);
  check('실시간 연결이 끊긴 사이에 온 입금이 다시 붙자마자 줄·숫자로', unseen && caught);
  await papi(buyer, 'DELETE', 'license/deposit');
  await admin.click('.admin-tab[data-tab=deposits]');
  await until(admin, noRows);
  // [키] 를 누르고 답이 오기 전에 [입금 확인] 으로 돌아옴
  await admin.route('**/api/admin/site', async (r) => { await new Promise((x) => setTimeout(x, 700)); await r.continue(); });
  await admin.click('.admin-tab[data-tab=keys]');
  await admin.click('.admin-tab[data-tab=deposits]');
  await admin.waitForTimeout(1000);
  await admin.unroute('**/api/admin/site');
  await askFor('탭사이');
  check('[키] 를 누르고 답이 오기 전에 [입금 확인] 으로 와도 새 입금이 바로 뜸', await until(admin, () => document.getElementById('dep-list').textContent.includes('탭사이'), null, 1500));
  await papi(buyer, 'DELETE', 'license/deposit');

  // ---- 대신 탈퇴시키기 (3.11.2, 주인만): 닉네임을 그대로 적어야 눌리고, 지운 회원은 목록에서 빠진다
  await admin.click('.admin-tab[data-tab=members]');
  await chip(admin, '');
  noLeave.push(await canLeave(admin, 'WebAdmin'));
  await admin.keyboard.press('Escape');
  await admin.waitForTimeout(200);
  const offered = await canLeave(admin, 'WebStop');
  await admin.locator('#dialog .leave-for').scrollIntoViewIfNeeded().catch(() => {});
  await admin.screenshot({ path: S + '/shots/admin-member-leave.png' });
  await admin.click('#dialog .leave-for', { timeout: 2000 }).catch(() => {});
  await admin.waitForSelector('#dialog .leave-name', { timeout: 2000 }).catch(() => {});
  const goLocked = () => admin.evaluate(() => (document.querySelector('#dialog .actions .danger') || {}).disabled);
  const typed = [await goLocked()];
  for (const name of ['webstop', 'WebStop']) { await admin.fill('#dialog .leave-name', name, { timeout: 2000 }).catch(() => {}); typed.push(await goLocked()); }
  await admin.waitForTimeout(200);
  await admin.screenshot({ path: S + '/shots/admin-leave.png' });
  await admin.locator('#dialog .actions .danger').click({ timeout: 2000 }).catch(() => {});
  const vanished = await until(admin, () => document.getElementById('shade').hidden && document.querySelectorAll('#mem-list .mem-row').length > 0 && !document.getElementById('mem-list').textContent.includes('WebStop'), null, 3000);
  note('대신 탈퇴시키기: 관리자가 연 창, 관리자의 창, 주인의 창', noLeave, '· 보통 회원', offered, '· 처음/다른 글자/맞음', typed, '· 목록에서 빠짐', vanished);
  check('대신 탈퇴시키기: 보통 회원의 창에만, 닉네임을 그대로 적어야 눌림', offered && staffWin.includes('WebStaff') && noLeave.join() === 'false,false,false' && typed.join() === 'true,true,false');
  check('대신 탈퇴시키면 회원이 목록에서 빠지고 계정도 없음', vanished && !(await memberOf('WebStop')));

  // ---- 판매 설정: 폰 알림의 구글 파일 (구글은 이 안의 가짜 서버 — 클라우드를 -Djamsu.googleUrl=http://127.0.0.1:18786 으로 띄운다)
  const { publicKey, privateKey } = require('crypto').generateKeyPairSync('rsa', { modulusLength: 2048, privateKeyEncoding: { type: 'pkcs8', format: 'pem' }, publicKeyEncoding: { type: 'spki', format: 'pem' } });
  const google = require('http').createServer((q, r) => { q.resume(); q.on('end', () => { const t = q.url === '/token'; r.statusCode = t ? 200 : 404; r.end(JSON.stringify(t ? { access_token: 'at', expires_in: 3599 } : { error: { code: 404, status: 'NOT_FOUND' } })); }); });
  await new Promise((ok) => google.listen(18786, '127.0.0.1', ok));
  const appFile = (pkg) => ({ name: 'google-services.json', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify({ project_info: { project_id: 'jamsu-web', project_number: '1' },
    client: [{ client_info: { mobilesdk_app_id: '1:1:android:a', android_client_info: { package_name: pkg } }, api_key: [{ current_key: 'AIza1' }] }] })) });
  const keyFile = { name: 'jamsu-web-firebase-adminsdk.json', mimeType: 'application/json', buffer: Buffer.from(JSON.stringify({ type: 'service_account', project_id: 'jamsu-web', private_key_id: 'k', private_key: privateKey, client_email: 'a@b.iam' })) };
  await admin.click('.admin-tab[data-tab=site]');
  await admin.waitForSelector('#push-keys');
  const pushText = () => textOf(admin, '#push-keys');
  const off = await pushText();
  await admin.setInputFiles('#push-files', [keyFile]);
  const half = await until(admin, () => document.getElementById('push-keys').textContent.includes('google-services.json 도'));
  await admin.setInputFiles('#push-files', [appFile('com.example.other')]);
  const wrong = await until(admin, () => document.getElementById('push-keys').textContent.includes('kr.jamsuham.app 앱이 없습니다'));
  await admin.screenshot({ path: S + '/shots/admin-push-wrong.png' });
  await admin.setInputFiles('#push-files', [appFile('kr.jamsuham.app'), keyFile]);
  const ready = await until(admin, () => document.getElementById('push-keys').textContent.includes('켜져 있습니다 (구글 프로젝트 jamsu-web'));
  await admin.locator('#push-keys').scrollIntoViewIfNeeded();
  await admin.screenshot({ path: S + '/shots/admin-push-on.png' });
  await admin.click('#push-off');
  const askedOff = await admin.locator('#dialog').textContent();
  await admin.locator('#dialog .actions .danger').click();
  const offAgain = await until(admin, () => document.getElementById('push-keys').textContent.includes('꺼져 있습니다'));
  note('폰 알림 칸', off.slice(0, 60), half, wrong, ready, askedOff.slice(0, 40), offAgain);
  check('폰 알림: 처음에는 꺼져 있고, 한 파일만 넣으면 나머지를 달라고 함', off.includes('꺼져 있습니다') && half);
  check('폰 알림: 틀린 파일이면 까닭, 맞는 두 파일이면 바로 켜짐', wrong && ready);
  check('폰 알림: 빼는 것은 묻고 나서', askedOff.includes('폰 알림') && offAgain && (await papi(admin, 'GET', 'admin/push')).json.set === false);
  google.close();

  // ---- 판매 설정 → 로그인 화면
  await guest.goto(BASE);
  await guest.waitForSelector('#plans .plan');
  check('판매 설정 가격 저장 → 로그인 화면에 9,900원', (await guest.textContent('#login')).includes('9,900원'));

  check('브라우저 오류 없음', real.length === 0);
  if (real.length) console.log(real.join('\n'));
  await browser.close();
  const ok = results.filter((r) => r[1]).length;
  console.log(`RESULT web-admin ${ok}/${results.length}`);
  process.exit(ok === results.length ? 0 : 1);
})().catch((e) => { console.error(e); process.exit(2); });
