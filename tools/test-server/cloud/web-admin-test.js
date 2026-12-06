// 이용권 화면·운영자 화면 시험 (Playwright).
// 먼저 띄울 것: 클라우드 서버 — 빈 데이터 폴더에 cloud.properties =
//   port=18788 / premiumMode=allowlist / allowPrivateTargets=true / admins=50776f19-f0ac-31b6-a819-3ca65b299bb5  (= 시험 로그인 닉네임 WebAdmin 의 UUID)
// 실행 환경 변수 JAVA_OPTS=-Djamsu.devLogin=true 로 `jamsu-cloud <cloud.properties>`. 시험 MC 서버는 필요 없다.
// 브라우저 셋: WebAdmin(운영자), WebBuyer(이용권 없는 회원), 손님(로그인 안 함) + 폰 크기 회원 하나(스크린샷).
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
  const open = async (viewport) => {
    const ctx = await browser.newContext({ viewport: viewport || { width: 1280, height: 800 }, locale: 'ko-KR', deviceScaleFactor: 1 });
    const page = await ctx.newPage();
    page.on('console', (m) => { if ((m.type() === 'error' || m.type() === 'warning') && !/Failed to load resource/.test(m.text())) real.push(m.type() + ': ' + m.text()); });
    page.on('pageerror', (e) => real.push('pageerror: ' + e.message));
    return page;
  };
  // 시험 로그인 → 약관 동의 (만 19세 이상 → 동의합니다) → 본 화면
  const login = async (page, name) => {
    await page.goto(BASE);
    await page.waitForSelector('#login:not([hidden])');
    await page.fill('#dev-name', name);
    await page.click('#btn-dev');
    await page.waitForSelector('.dialog input[type=radio]');
    await page.locator('.dialog label', { hasText: '만 19세 이상' }).click();
    await page.click('.dialog .actions .primary');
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
  check('운영자: 키 목록에 안 쓴 키·메모', (await admin.textContent('#keys-list')).includes(key) && (await admin.textContent('#keys-list')).includes('시험 키') && (await admin.textContent('#keys-list')).includes('안 씀'));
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

  // ---- 입금 요청 (계정 창의 이용권 칸)
  await buyer.click('#lic');
  await buyer.waitForSelector('.dialog .lic-deposit');
  await buyer.fill('.dialog .lic-depositor', '홍길동');
  await buyer.click('.dialog .lic-deposit');
  await buyer.waitForFunction(() => document.getElementById('dialog').textContent.includes('확인 대기'));
  check('입금 요청 → 확인 대기', (await buyer.textContent('.dialog')).includes('확인 대기'));
  await buyer.screenshot({ path: S + '/shots/buyer-deposit.png' });
  await buyer.keyboard.press('Escape');

  // ---- 운영자: 대기 입금 → 확인 → 구매자 기한이 늘어남 (새로고침 없이)
  await admin.reload();
  await admin.waitForSelector('#btn-admin:not([hidden])');
  await admin.waitForFunction(() => document.getElementById('admin-count').textContent.trim() !== '');
  const countText = (await admin.textContent('#admin-count')).trim();
  await admin.click('#btn-admin');
  await admin.waitForSelector('#dep-list .dep .dep-confirm');
  const depText = await admin.textContent('#dep-list');
  await admin.screenshot({ path: S + '/shots/admin-deposits.png' });
  // 확인도 빠르게 두 번 누른다: 두 번째 요청이 나가면 "이미 처리한 입금입니다" 알림이 뜬다 → 알림 글을 모두 모아 본다
  await admin.evaluate(() => {
    const box = document.getElementById('toast');
    window.toastsSeen = [];
    new MutationObserver(() => window.toastsSeen.push(box.textContent)).observe(box, { childList: true, characterData: true, subtree: true, attributes: true });
  });
  await admin.locator('#dep-list .dep .dep-confirm').dblclick();
  await buyer.waitForFunction((b) => document.getElementById('lic').textContent !== b, firstBadge, { timeout: 10000 });
  const laterBadge = await buyer.textContent('#lic');
  check('운영자: 대기 1건 → 확인 → 구매자 기한이 30일 늘어남 (새로고침 없이)', countText === '(1)' && laterBadge !== firstBadge && depText.includes('D1') && depText.includes('홍길동') && depText.includes('9,900'));
  await admin.waitForTimeout(800);
  const toastsSeen = await admin.evaluate(() => window.toastsSeen);
  console.log('        → 알림 글', JSON.stringify(toastsSeen.filter((x, i) => x && x !== toastsSeen[i - 1])));
  check('확인을 빠르게 두 번 눌러도 요청은 한 번 ("이미 처리한 입금" 알림 없음)', toastsSeen.some((x) => x.includes('입금을 확인했습니다')) && !toastsSeen.some((x) => x.includes('이미 처리한')));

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
