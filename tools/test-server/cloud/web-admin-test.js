// 이용권 화면·운영 화면 시험 (Playwright).
// 먼저 띄울 것: 클라우드 서버 — 빈 데이터 폴더에 cloud.properties =
//   port=18788 / premiumMode=allowlist / allowPrivateTargets=true / admins=50776f19-f0ac-31b6-a819-3ca65b299bb5  (= 시험 로그인 닉네임 WebAdmin 의 UUID)
// 실행 환경 변수 JAVA_OPTS=-Djamsu.devLogin=true 로 `jamsu-cloud <cloud.properties>`. 시험 MC 서버는 필요 없다.
// 브라우저: WebAdmin(주인, 창 둘), WebBuyer(이용권 없는 회원), 손님(로그인 안 함), WebPhone(폰 크기 회원), WebStaff(주인이 추가한 관리자), 폰 크기의 주인.
// 실행: node web-admin-test.js <스크린샷 폴더>   → 끝줄 `RESULT web-admin n/n`
const { chromium } = require('playwright');
const fs = require('fs');
const S = process.argv[2];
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
  // 시험 로그인 → 약관 동의 (만 19세 이상 → 동의합니다) → 본 화면. [again] = 이미 동의한 회원
  const login = async (page, name, again) => {
    await page.goto(BASE);
    await page.waitForSelector('#login:not([hidden])');
    await page.fill('#dev-name', name);
    await page.click('#btn-dev');
    if (!again) {
      await page.waitForSelector('.dialog input[type=radio]');
      await page.locator('.dialog label', { hasText: '만 19세 이상' }).click();
      await page.click('.dialog .actions .primary');
    }
    await page.waitForSelector('#main:not([hidden])');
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

  // ---- 이용권 없는 회원
  await login(buyer, 'WebBuyer');
  await buyer.waitForSelector('#license-pane:not([hidden])');
  check('이용권 없는 회원은 이용권 화면만', await buyer.isVisible('#license-pane') && !(await buyer.isVisible('#list-pane')));
  check('운영자 버튼은 운영자에게만', !(await buyer.isVisible('#btn-admin')) && await admin.isVisible('#btn-admin'));
  check('머리 줄에 "이용권 없음"', (await buyer.textContent('#lic')).includes('이용권 없음'));
  check('이용권 화면에 요금제·가격·계좌 안내', (await buyer.textContent('#license-pane')).includes('9,900원') && (await buyer.textContent('#license-pane')).includes('시험은행'));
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
  check('키 넣기 → 서버 목록, 머리 줄에 기한', await buyer.isVisible('#list-pane') && firstBadge.includes('이용권 ~') && !(await buyer.isVisible('#license-pane')));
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
  await papi(admin, 'POST', 'admin/staff', { member: staffId });
  check('관리자로 추가되면 열려 있던 화면에 [운영] 이 바로 생김', await until(staff, () => !document.getElementById('btn-admin').hidden, null, 1500));
  if (!(await staff.isVisible('#btn-admin'))) { await staff.reload(); await staff.waitForSelector('#btn-admin:not([hidden])'); await watchToasts(staff); }
  await staff.click('#btn-admin');
  await until(staff, noRows);
  const tabsOf = (page) => page.evaluate(() => [...document.querySelectorAll('.admin-tab')].filter((x) => !x.hidden).map((x) => x.textContent));
  note('탭 — 주인', await tabsOf(admin), '· 관리자', await tabsOf(staff));
  check('판매 설정·관리자 탭은 주인에게만', (await tabsOf(admin)).join() === '입금 확인,키,회원,판매 설정,관리자' && (await tabsOf(staff)).join() === '입금 확인,키,회원');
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

  // ---- 숫자 다섯 개: 값이 맞고, 누르면 그 목록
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
  check('숫자 다섯 개와 누르면 그 목록', JSON.stringify(shownSum) === JSON.stringify([['deposits', '입금 대기', 0], ['using', '지금 사용 중', sum.usingMembers], ['active', '이용권 있음', sum.activeMembers], ['soon', '곧 끝남', 1], ['suspended', '정지', 1]])
    && go.deposits && go.deposits.tab === 'deposits' && ['using', 'active', 'soon', 'suspended'].every((k) => go[k].tab === 'members' && go[k].sel === k) && go.deposits.sel === 'deposits'
    && go.using.rows === sum.usingMembers && go.active.rows === sum.activeMembers && go.soon.rows === 1 && go.soon.text.includes('WebPhone') && go.suspended.rows === 1 && go.suspended.text.includes('WebStaff'));
  // 정지된 관리자는 그동안 일을 멈춘다 → 열려 있던 운영 화면이 닫히고, 풀면 다시 [운영]
  const halted = await until(staff, () => document.getElementById('admin').hidden && document.getElementById('btn-admin').hidden, null, 1500);
  await papi(admin, 'POST', `admin/members/${staffId}/unsuspend`, { ref: 'staff-unsuspend-1' });
  const resumed = await until(staff, () => !document.getElementById('btn-admin').hidden, null, 1500);
  if (resumed) await staff.click('#btn-admin');
  await staff.waitForTimeout(300);
  await staff.evaluate(() => { window.toastsSeen = []; });
  await papi(admin, 'DELETE', `admin/staff/${staffId}`);
  const removed = await until(staff, () => document.getElementById('admin').hidden && document.getElementById('btn-admin').hidden, null, 1500);
  note('관리자: 정지', halted, '· 풂', resumed, '· 뺌', removed, await toastsOf(staff));
  check('관리자에서 빠지거나 정지되면 운영 화면이 닫히고 까닭을 알림', halted && resumed && removed && (await toastsOf(staff)).includes('관리자에서 빠져 운영 화면을 닫았습니다'));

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

  // ---- 운영자: 회원 찾기·기록·정지
  await admin.click('.admin-tab[data-tab=members]');
  await admin.fill('#mem-q', 'WebBuyer');
  await admin.waitForFunction(() => document.querySelectorAll('#mem-list .mem-row').length === 1); // 찾기는 입력이 멈춘 뒤에 돈다
  check('운영자: 회원 찾기 (이름·계정 수·상태)', (await admin.locator('#mem-list .mem-row').count()) === 1 && (await admin.textContent('#mem-list')).includes('WebBuyer'));
  await admin.click('#mem-list .mem-row');
  await admin.waitForSelector('.dialog .ledger-row');
  const ledgerText = await admin.textContent('.dialog');
  check('운영자: 회원 기록에 키·입금', ledgerText.includes('키') && ledgerText.includes('입금'));
  await admin.screenshot({ path: S + '/shots/admin-member.png' });
  // 연장 버튼을 빠르게 두 번 눌러도 한 번만 (같은 요청 번호 + 누르는 동안 막기)
  const extended = async () => (await admin.locator('.dialog .ledger-row', { hasText: '운영자 연장' }).count());
  const before = await extended();
  await admin.locator('.dialog button', { hasText: /일 연장$/ }).dblclick();
  await admin.waitForFunction(() => document.getElementById('toast').textContent.length > 0);
  await admin.waitForTimeout(500);
  await admin.click('#mem-list .mem-row');
  await admin.waitForSelector('.dialog .ledger-row');
  check('연장을 빠르게 두 번 눌러도 한 번만', before === 0 && (await extended()) === 1);
  await admin.locator('.dialog .actions button', { hasText: /^정지$/ }).click();
  await admin.waitForSelector('.dialog .susp-reason');
  await admin.fill('.dialog .susp-reason', '시험 정지');
  await admin.locator('.dialog .actions button', { hasText: /^정지하기$/ }).click();
  await buyer.waitForSelector('#license-pane:not([hidden])', { timeout: 10000 });
  check('운영자: 정지 → 구매자는 이용권 화면 + 사유', await buyer.isVisible('#license-pane') && (await buyer.textContent('#license-pane')).includes('시험 정지') && (await buyer.textContent('#lic')).includes('정지됨'));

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
