// 클라우드 서버의 웹 화면 시험 (Playwright). 먼저 띄울 것: 시험 MC 서버 `node server.js 1.21.4 25570 stay`,
// 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true)
// 실행: node web-test.js <스크린샷 폴더> [walk 시나리오 MC 서버 포트 — 주면 이동도 시험] [pack 시나리오 MC 서버 포트 — 주면 그림 글자도 시험 (팩 주소 PACK_URL=http://127.0.0.1:25580/pack.zip)]
//   [npc 시나리오 MC 서버 포트 — 주면 지도의 NPC 와 누르기도 시험]
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const zlib = require('zlib');
const S = process.argv[2];
const WALK_PORT = process.argv[3];
const PACK_PORT = process.argv[4];
const NPC_PORT = process.argv[5];
(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: 1280, height: 800 }, locale: 'ko-KR', deviceScaleFactor: 1 });
  const page = await ctx.newPage();
  const problems = [];
  const results = [];
  const check = (name, pass) => { results.push([name, pass]); console.log((pass ? '  통과  ' : '  실패  ') + name); };
  const papi = (pg, method, p, body) => pg.evaluate(([method, p, body]) => fetch('/api/' + p, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })
    .then(async (r) => ({ status: r.status, json: await r.json().catch(() => null) })), [method, p, body]);
  const SETTINGS_DEFAULTS = { theme: 'classic', night: 'system', lang: 'system', textScale: 'normal', chatSize: 14, timestamps: true, newPackGlyphs: true };
  page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') problems.push(m.type() + ': ' + m.text()); });
  page.on('response', (r) => { if (r.status() === 429) console.log('        (429) ' + r.request().method() + ' ' + r.url()); }); // 요청 횟수 제한에 걸린 것이 무엇인지
  page.on('pageerror', (e) => problems.push('pageerror: ' + e.message));
  await page.goto('http://127.0.0.1:18787/');
  await page.waitForSelector('#login:not([hidden])');
  await page.waitForSelector('#plans .plan');
  const loginFoot = await page.textContent('#login .foot');
  check('로그인 화면에 요금제와 바닥글', (await page.locator('#plans .plan').count()) >= 1 && (await page.textContent('#plans')).includes('월 이용권') && loginFoot.includes('Mojang') &&
    (await page.locator('#login .foot a').evaluateAll((as) => as.map((a) => a.getAttribute('href')))).join() === 'terms-ko.html,privacy-ko.html');
  const info = await page.evaluate(() => fetch('/api/info', { headers: { 'X-Jamsu': '1' } }).then((r) => r.json()));
  // 버전은 바닥글(공식 제품 아님 안내) 줄 안의 오른쪽 끝에
  const verIn = (sel) => page.evaluate((sel) => { const e = document.querySelector(sel); if (!e) return null; const r = e.getBoundingClientRect(), f = e.parentElement.getBoundingClientRect();
    return { text: e.textContent, end: r.width > 0 && r.right > f.right - 20 && r.top >= f.top && r.bottom <= f.bottom + 1 }; }, sel);
  const ver = await verIn('#login .foot .foot-ver');
  check('로그인 화면 바닥글 오른쪽 끝에 서버 버전', !!ver && ver.text === 'v' + info.version && ver.end);
  await page.screenshot({ path: S + '/shots/00-login.png' });
  await page.fill('#dev-name', 'WebTester');
  await page.click('#btn-dev');
  // 약관 동의 창 (3.11.2): 닫을 수 없고, 두 문서의 링크와 단추 하나. 나이는 고르지 않는다
  await page.waitForSelector('#btn-agree');
  await page.keyboard.press('Escape');
  await page.waitForTimeout(400); // 창이 뜬 바로 뒤의 바깥 누름은 어느 창에서나 받지 않는다 (3.9.0, 두 번 누르기)
  await page.mouse.click(5, 5);
  const stillOpen = await page.isVisible('#btn-agree');
  const consent = await page.evaluate(() => { const d = document.getElementById('dialog'); return { text: d.textContent, links: [...d.querySelectorAll('a')].map((a) => a.getAttribute('href') + ' ' + a.target), inputs: d.querySelectorAll('input').length }; });
  await page.screenshot({ path: S + '/shots/00-terms.png' });
  // 만 14세 미만이라고 하면 지운다고 알리고, 돌아올 수 있다
  await page.locator('.dialog .actions button', { hasText: '만 14세 미만' }).click();
  const under14 = (await page.textContent('#dialog')).includes('받은 정보를 모두 지웁니다');
  await page.locator('.dialog .actions button', { hasText: '돌아가기' }).click();
  await page.click('#btn-agree');
  await page.waitForSelector('#main:not([hidden])');
  const verMain = await verIn('#main .foot .foot-ver');
  check('본 화면 바닥글 오른쪽 끝에 서버 버전', !!verMain && verMain.text === 'v' + info.version && verMain.end);
  check('약관 동의 창 → [시작하기] 하나로 본 화면', stillOpen && (await page.isVisible('#btn-add')) && (await page.isVisible('#main .foot')));
  check('동의 창: 고르는 칸 없이 한 문장(나이 확인까지)과 두 문서, 만 14세 미만은 따로', under14 && consent.inputs === 0 && consent.text.includes('만 14세 이상') && consent.text.includes('보호자의 동의') &&
    consent.links.join() === 'terms-ko.html _blank,privacy-ko.html _blank');
  // 패치노트 (3.8.0): 방금 가입한 사람에게는 바뀐 것이 없으므로 팝업이 없다 (다음 버전부터 뜨게 지금 버전을 본 것으로 적어 둔다)
  await page.waitForTimeout(700);
  const newcomer = await papi(page, 'GET', 'me').then((r) => r.json && r.json.member.settings.seenNotes);
  check('패치노트: 방금 가입한 사람에게는 팝업이 안 뜸', !(await page.isVisible('#shade')) && newcomer === info.version);

  // 서버 추가
  await page.click('#btn-add');
  await page.waitForSelector('.dialog input');
  const inputs = page.locator('.dialog input:not([type=checkbox])');
  await inputs.nth(0).fill('웹 시험 서버');
  await inputs.nth(1).fill('127.0.0.1:25570');
  await page.click('.dialog .actions .primary');
  await page.waitForSelector('.server');
  check('서버 추가', (await page.locator('.server .name').allInnerTexts()).includes('웹 시험 서버'));
  await page.waitForSelector('#session:not([hidden])');

  // 서버 설정 창: 마인크래프트 계정 고르기 (지금 계정이 골라져 있음)
  await page.click('#btn-edit');
  await page.waitForSelector('.dialog select');
  const picked = await page.$eval('.dialog select', (s) => (s.selectedIndex >= 0 ? s.options[s.selectedIndex].textContent : ''));
  check('서버 설정 창에 계정 고르기 (지금 계정)', (await page.isVisible('.dialog select')) && picked === 'WebTester');
  await page.keyboard.press('Escape');
  await page.waitForSelector('#shade', { state: 'hidden' });

  // 시작
  await page.click('#btn-toggle');
  await page.waitForFunction(() => document.getElementById('s-status').textContent.startsWith('접속 중 ·'), null, { timeout: 30000 });
  // 서버 머리 줄 (3.6.3): 이름 / 상태 · 계정 두 줄 (예전 세 줄 79px)
  const headTops = await page.evaluate(() => ['s-name', 's-status', 's-acct'].map((id) => Math.round(document.getElementById(id).getBoundingClientRect().top))
    .concat(Math.round(document.querySelector('.sess-head').getBoundingClientRect().height)));
  check('서버 머리 줄: 상태와 계정이 한 줄 (두 줄로 낮게)', headTops[1] === headTops[2] && headTops[1] > headTops[0] && headTops[3] <= 64);
  // style.css 가 끝까지 읽히는지 (3.6.3 마지막 검토: 겹치기 규칙 뒤에 남은 `}` 하나가 바로 다음 규칙(인벤토리 제목)을 모든 화면에서 버리게 했다)
  const css = await page.evaluate(async () => {
    const text = (await (await fetch('style.css', { cache: 'no-store' })).text()).replace(/\/\*[\s\S]*?\*\//g, '');
    let depth = 0, under = false;
    for (const ch of text) { if (ch === '{') depth++; else if (ch === '}' && --depth < 0) under = true; }
    const rules = [...document.styleSheets].flatMap((s) => { try { return [...s.cssRules]; } catch { return []; } });
    return { depth, under, invTitle: rules.some((r) => r.selectorText === '.inv-title') };
  });
  console.log('        style.css 괄호', JSON.stringify(css));
  check('style.css: 괄호 짝이 맞고 인벤토리 제목 규칙이 살아 있음', css.depth === 0 && !css.under && css.invTitle);
  check('시작 → 접속 중', true);
  // 큰 화면 (3.2.0): 서버 목록 | 채팅 | 오른쪽 칸(지도 자리·상태·[접속자][인벤토리])이 한 화면에, 위 탭 줄은 좁은 화면에서만
  const vis = (sel) => page.isVisible(sel);
  check('넓은 화면: 서버 목록·채팅·지도 자리·상태가 한 화면에', (await vis('#list-pane')) && (await vis('#p-chat')) && (await vis('#p-move')) && (await vis('#p-status')) &&
    (await vis('.side-tabs')) && !(await vis('nav.tabs')));
  await page.waitForFunction(() => [...document.querySelectorAll('#chat .line')].some((e) => e.textContent.includes('반가워요')));
  check('채팅 수신', true);
  check('목록에 접속 중(초록)', (await page.locator('.server .st.on').count()) === 1);
  // 같은 주소라도 다른 계정으로 저장한 서버 줄에는 이 계정의 표시가 안 보인다 (계정 WebTester2 를 연결하고 그 계정으로 같은 주소를 하나 더 넣어 본 뒤 지움.
  // 표시는 서버가 보내는 presence 를 화면 안에서 "PC 게임이 들어와 끊김" 으로 바꿔 넣어 본다 — 클라우드에서 실행 중인 것은 3.9.0 부터 따로 적지 않는다)
  const uuid2 = await page.evaluate(async () => {
    const call = async (method, path, body) => (await fetch('/api/' + path, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })).json();
    const r = await call('POST', 'login/dev', { name: 'WebTester2', mode: 'link' });
    await call('PUT', 'servers/sameaddr2', { name: '같은 주소 다른 계정', address: '127.0.0.1:25570', account: r.account.uuid });
    return r.account.uuid;
  });
  await page.waitForFunction(() => document.querySelectorAll('.server').length === 2);
  await page.waitForTimeout(300);
  const marks = await page.evaluate(async () => {
    const { state } = await import('/state.js');
    const { renderList } = await import('/session.js');
    const count = () => [...document.querySelectorAll('.server')].map((r) => r.querySelectorAll('.where').length).join();
    const cloud = count();
    const old = state.presence;
    state.presence = old.map((p) => ({ ...p, holder: 'other', sid: undefined }));
    renderList();
    const other = count();
    state.presence = old;
    renderList();
    return { cloud, other, n: old.length };
  });
  console.log('        → 다른 곳에서 접속 표시(줄마다)', JSON.stringify(marks));
  check('같은 주소·다른 계정의 서버 줄에는 이 계정의 "다른 곳에서 접속" 표시가 안 보임, 클라우드 잠수는 따로 안 적음', marks.n === 1 && marks.cloud === '0,0' && marks.other === '1,0');
  await page.evaluate(async (uuid) => {
    await fetch('/api/servers/sameaddr2', { method: 'DELETE', headers: { 'X-Jamsu': '1' } });
    await fetch('/api/accounts/' + uuid, { method: 'DELETE', headers: { 'X-Jamsu': '1' } });
  }, uuid2);
  await page.waitForFunction(() => document.querySelectorAll('.server').length === 1);

  await page.fill('#input', '웹에서 보낸 채팅');
  await page.press('#input', 'Enter');
  await page.waitForTimeout(1000);
  check('채팅 보내면 입력창이 비워짐', (await page.inputValue('#input')) === '');

  await page.waitForSelector('#s-menu:not([hidden])');
  await page.click('#btn-menu');
  await page.waitForSelector('.dialog .item');
  const items = await page.locator('.dialog .item').allInnerTexts();
  check('서버 메뉴 창에 아이템', items.length === 2 && items[1].includes('리소스팩 적용하기'));
  // 자동 클릭 확인 창을 취소한 뒤에 연 다른 창(⚙ 설정)은 메뉴가 바뀌거나 닫혀도 그대로 — 3.6.0 까지는 메뉴 창으로 바뀌거나 닫혔다.
  // 메뉴 소식은 시험 서버의 채팅 명령으로 (menu 제목 = 메뉴를 다시 띄움, menuclose = 서버가 닫음 — 창이 떠 있어도 입력칸에 칠 수 있다)
  const sayNow = async (msg) => { await page.fill('#input', msg); await page.press('#input', 'Enter'); };
  const settingsShown = () => page.evaluate(() => !document.getElementById('shade').hidden && (document.querySelector('.dialog h2') || {}).textContent === '설정');
  await page.locator('.dialog .itemwrap', { hasText: '#13' }).locator('.auto').click();
  await page.waitForSelector('.dialog h2:has-text("자동 클릭 규칙 추가")');
  await page.click('.dialog .actions .ghost');
  await page.waitForSelector('#shade', { state: 'hidden' });
  await page.click('#btn-settings');
  await page.waitForSelector('.dialog h2:has-text("설정")');
  await sayNow('menu 두번째 메뉴');
  const menuChanged = await page.waitForFunction(() => document.getElementById('s-menu-text').textContent.includes('두번째 메뉴'), null, { timeout: 8000 }).then(() => true, () => false);
  await page.waitForTimeout(300);
  const keptOnChange = await settingsShown();
  await sayNow('menuclose');
  const menuClosed = await page.waitForFunction(() => document.getElementById('s-menu').hidden, null, { timeout: 8000 }).then(() => true, () => false);
  await page.waitForTimeout(300);
  const keptOnClose = await settingsShown();
  console.log('        → 확인 창을 취소한 뒤: ' + JSON.stringify({ menuChanged, keptOnChange, menuClosed, keptOnClose }));
  check('자동 클릭 확인 창을 취소한 뒤에 연 다른 창은 메뉴가 바뀌거나 닫혀도 그대로', menuChanged && keptOnChange && menuClosed && keptOnClose);
  await page.keyboard.press('Escape');
  await page.waitForSelector('#shade', { state: 'hidden' });
  // 메뉴 창에서 바로 자동 클릭 규칙 추가 (시험 서버가 메뉴를 다시 띄운다)
  await sayNow('menu');
  await page.waitForSelector('#s-menu:not([hidden])');
  await page.click('#btn-menu');
  await page.waitForSelector('.dialog .item');
  await page.locator('.dialog .itemwrap', { hasText: '#13' }).locator('.auto').click();
  await page.waitForSelector('.dialog h2:has-text("자동 클릭 규칙 추가")');
  const ruleText = await page.innerText('.dialog p');
  await page.click('.dialog .actions .primary');
  await page.waitForFunction(() => !document.getElementById('toast').hidden && document.getElementById('toast').textContent.includes('추가했습니다'), null, { timeout: 8000 });
  check('메뉴 창에서 자동 클릭 규칙 추가', ruleText.includes('리소스팩 적용 > 리소스팩 적용하기'));
  await page.waitForSelector('#s-menu:not([hidden])');
  await page.click('#btn-menu');
  await page.waitForSelector('.dialog .item');
  // 열어 둔 메뉴 창은 메뉴가 바뀌면 내용도 바뀐다
  await sayNow('menu 세번째 메뉴');
  const menuRefreshed = await page.waitForFunction(() => !document.getElementById('shade').hidden && (document.querySelector('.dialog h2') || {}).textContent.includes('세번째 메뉴'), null, { timeout: 8000 }).then(() => true, () => false);
  check('열어 둔 메뉴 창은 메뉴가 바뀌면 내용도 바뀜', menuRefreshed);
  await page.locator('.dialog .item', { hasText: '#13' }).first().click();
  await page.waitForFunction(() => document.getElementById('shade').hidden && document.getElementById('s-menu').hidden, null, { timeout: 8000 });
  check('메뉴 클릭 → 메뉴 닫힘', true);

  // 자동완성: 명령어 추천은 치다 멈추면 저절로, Tab = 첫 추천, 접속자 닉네임 (시험 서버의 접속자는 Notch·Jamsu_Kim)
  const waitChips = (want) => page.waitForFunction((w) => !document.getElementById('suggest').hidden &&
    [...document.querySelectorAll('#suggest button')].map((b) => b.textContent).join(',') === w, want, { timeout: 5000 }).then(() => true, () => false);
  await page.fill('#input', '/s');
  check('명령어 추천이 저절로', await waitChips('spawn,server'));
  await page.press('#input', 'Tab');
  check('Tab = 첫 추천', (await page.inputValue('#input')) === '/spawn' && (await page.isHidden('#suggest')));
  await page.waitForFunction(() => / 2$/.test(document.getElementById('tab-players').textContent), null, { timeout: 8000 }).catch(() => {});
  await page.fill('#input', '안녕 ja');
  const nickShown = await waitChips('Jamsu_Kim');
  if (nickShown) await page.click('#suggest button');
  check('닉네임 저절로 → 누르면 적용', nickShown && (await page.inputValue('#input')) === '안녕 Jamsu_Kim');
  await page.fill('#input', '안녕 n');
  await page.waitForTimeout(600);
  const oneLetterHidden = await page.isHidden('#suggest');
  await page.press('#input', 'Tab');
  check('한 글자는 저절로 안 뜸, Tab 이면 추천', oneLetterHidden && (await waitChips('Notch')));
  await page.fill('#input', '/tell no');
  check('명령어 인자에 닉네임', await waitChips('Notch'));
  // 0.25초 안에 보내거나 ▲ 로 글을 바꾸면 기다리던 추천은 버린다, 0.25초 안에 누른 Tab 의 추천은 남는다
  await page.route('**/api/servers/*/chat', async (route) => { await new Promise((r) => setTimeout(r, 500)); await route.continue(); });
  await page.fill('#input', '안녕 ja');
  await page.press('#input', 'Enter');
  await page.waitForTimeout(900);
  check('보낸 뒤에 추천이 남지 않음', (await page.inputValue('#input')) === '' && (await page.isHidden('#suggest')));
  await page.unroute('**/api/servers/*/chat');
  await page.fill('#input', 'x');
  await page.press('#input', 'ArrowUp');
  await page.waitForTimeout(600);
  check('▲ 로 불러온 글에는 추천이 저절로 안 뜸', (await page.inputValue('#input')) === '안녕 ja' && (await page.isHidden('#suggest')));
  await page.fill('#input', '안녕 n');
  await page.press('#input', 'Tab');
  await page.waitForTimeout(600);
  check('바로 누른 Tab 의 추천이 남음', !(await page.isHidden('#suggest')) && (await page.locator('#suggest button').allInnerTexts()).join(',') === 'Notch');
  await page.fill('#input', '');

  await page.click('[data-side=players]');
  await page.waitForSelector('.player');
  check('접속자 목록', (await page.locator('.player').count()) === 2);
  await page.click('[data-side=inv]');
  const invOnly = (await vis('#p-inv')) && !(await vis('#p-players'));
  await page.click('[data-side=players]');
  const playersOnly = (await vis('#p-players')) && !(await vis('#p-inv'));
  check('오른쪽 칸 아래 탭: 접속자 ↔ 인벤토리', invOnly && playersOnly && (await page.textContent('#side-players')).startsWith('접속자 '));
  const statusText = await page.innerText('#p-status');
  check('상태 탭', statusText.includes('클라우드 (폰을 꺼도 유지됩니다)'));
  check('상태 탭에 자동 재접속·자동 클릭 표시', statusText.includes('켜짐 (킥당해도 재접속)') && statusText.includes('규칙 1개'));

  // 조작 (3.1.0): 데스크톱(마우스·키보드)은 키보드 방식 — 조이스틱 대신 키 안내. 키는 어느 탭에서든 (글 쓰는 중·창이 열려 있을 때는 빼고)
  const keysHint = await page.locator('#p-move .keys-only').innerText().catch(() => '');
  check('키보드 방식: 조이스틱 숨김, 키 안내', !(await page.isVisible('#stick')) && keysHint.includes('Shift'));
  // 3.7.0: 방향·점프는 입력 녹음 {run, from, f: [[틱 수, 동, 남, 비트(1 점프, 2 웅크리기)]…], end} 으로, 서서 웅크리기만 예전 방식 {sneak} 으로
  const moves = [];
  const tapeClosed = async () => { // waitForFunction 은 약속(Promise)을 기다리지 않고 바로 참으로 본다
    for (let i = 0; i < 60; i++) {
      if (await page.evaluate(() => import('/move.js').then((m) => !m.steer || !m.steer.open()))) return;
      await page.waitForTimeout(100);
    }
  };
  await page.route('**/api/servers/*/move', (route) => {
    moves.push(JSON.parse(route.request().postData() || '{}'));
    route.fulfill({ status: 200, contentType: 'application/json', body: '{"ok":true}' });
  });
  const blur = () => page.evaluate(() => document.activeElement && document.activeElement.blur());
  await blur();
  await page.keyboard.down('Shift');
  await page.waitForTimeout(700);
  const sneakOn = moves.some((m) => m.sneak === true && !m.run);
  await page.keyboard.up('Shift');
  await page.waitForTimeout(400);
  console.log('        → move 요청', JSON.stringify(moves));
  check('채팅을 보는 중에도 Shift = 웅크리기 (떼면 풂), 서서 웅크리기는 예전 방식으로', sneakOn && moves.length > 0 && moves[moves.length - 1].sneak === false && !moves.some((m) => m.run));
  // 키는 글자가 아니라 자리로: 맥의 한글(두벌식) 입력 상태에서는 W 자리가 'ㅈ' 로 온다. 누르는 사이 한/영이 바뀌어 뗄 때 글자가 달라도 멈춘다
  moves.length = 0;
  const key = (type, k, code) => page.evaluate(([type, k, code]) => document.dispatchEvent(new KeyboardEvent(type, { key: k, code, bubbles: true })), [type, k, code]);
  await key('keydown', 'ㅈ', 'KeyW');
  await page.waitForTimeout(400);
  await key('keyup', 'W', 'KeyW');
  await page.waitForTimeout(400);
  const tapes = moves.filter((m) => m.run && Array.isArray(m.f) && m.f.length);
  const lastFrame = tapes.length ? tapes[tapes.length - 1].f.at(-1) : [];
  console.log('        → 녹음', JSON.stringify(tapes.slice(0, 2)), '…', JSON.stringify(tapes.at(-1)));
  check('한글 입력 상태에서도 W = 북쪽(-100) 녹음, 뗄 때 글자가 달라도 빈 틱', tapes.some((b) => b.f.some((x) => x[2] === -100)) && lastFrame.slice(1).join() === '0,0,0');
  await tapeClosed(); // 이 시험 서버는 답(motion)이 없어서 2초 뒤 버린다
  moves.length = 0;
  await page.click('#input');
  await page.keyboard.type('wasd');
  await page.waitForTimeout(500);
  const typed = await page.inputValue('#input');
  await page.keyboard.press('Escape');
  const leftInput = await page.evaluate(() => document.activeElement !== document.getElementById('input'));
  check('글 쓰는 중에는 조작 안 함, Esc 로 입력칸에서 빠져나옴', moves.length === 0 && typed === 'wasd' && leftInput);
  await page.fill('#input', '');
  await page.unroute('**/api/servers/*/move');
  await blur();
  await page.keyboard.press('f');
  check('F: 문이 없으면 알림', await page.waitForFunction(() => { const e = document.getElementById('toast');
    return !e.hidden && /손이 닿는 곳에 문이나 NPC가 없습니다|아직 주변 정보를 받는 중입니다/.test(e.textContent); }, null, { timeout: 6000 }).then(() => true, () => false));
  // 인벤토리 탭 (시험 서버가 보낸 인벤토리: 핫바 1 다이아몬드 검 등). 잠그면 잠김 표시·버리기 버튼 숨김, 풀면 돌아옴
  await page.click('[data-side=inv]');
  await page.waitForSelector('#p-inv .inv-row', { timeout: 8000 }).catch(() => {});
  const invRows = await page.locator('#p-inv .inv-row').count();
  // 줄을 누르면 단추가 펼쳐진다 (3.9.0). 잠그고 풀어 다시 그려도 펼친 채로 남는다
  await page.locator('#p-inv .inv-row .fold-head', { hasText: '다이아몬드 검' }).first().click().catch(() => {});
  const swordRow = () => page.locator('#p-inv .inv-row', { hasText: 'minecraft:diamond_sword' }).first();
  const swordIs = (locked) => page.waitForFunction((locked) => {
    const r = [...document.querySelectorAll('#p-inv .inv-row')].find((e) => e.textContent.includes('minecraft:diamond_sword'));
    const drop = r && [...r.querySelectorAll('button')].some((b) => b.textContent.includes('버리기'));
    return !!r && !!r.querySelector('.fold-mark') === locked && drop === !locked;
  }, locked, { timeout: 6000 }).then(() => true, () => false);
  await swordRow().getByRole('button', { name: '잠금', exact: true }).click().catch(() => {});
  const lockedShown = await swordIs(true);
  await page.screenshot({ path: S + '/shots/20-inventory.png' });
  await swordRow().getByRole('button', { name: '잠금 해제', exact: true }).click().catch(() => {});
  const unlockedShown = await swordIs(false);
  console.log('        → 인벤토리 줄', invRows);
  check('인벤토리 탭: 잠금 → 잠김·버리기 숨김, 잠금 해제 → 돌아옴', invRows >= 1 && lockedShown && unlockedShown);
  // 바뀐 것이 없으면 다시 그리지 않는다 (아이템이 계속 들어오는 동안 누름이 사라지거나 밀린 줄에 닿지 않게 — 3.2.0)
  await page.evaluate(() => { const r = document.querySelector('#p-inv .inv-row'); if (r) r.dataset.mark = '1'; });
  await page.click('[data-side=players]');
  await page.click('[data-side=inv]');
  await page.waitForTimeout(1500);
  const invKept = await page.evaluate(() => { const r = document.querySelector('#p-inv .inv-row'); return !!r && r.dataset.mark === '1'; });
  await swordRow().getByRole('button', { name: '잠금', exact: true }).click().catch(() => {});
  const relocked = await swordIs(true);
  const invRedrawn = await page.evaluate(() => !document.querySelector('#p-inv .inv-row[data-mark]'));
  await swordRow().getByRole('button', { name: '잠금 해제', exact: true }).click().catch(() => {});
  const reunlocked = await swordIs(false);
  check('인벤토리: 바뀐 것이 없으면 다시 그리지 않음, 잠그면 다시 그림', invKept && relocked && invRedrawn && reunlocked);
  // 테마(밝게/어둡게)가 바뀌면 인벤토리도 다시 그린다 — 아이템 이름 색을 배경에 맞춰 다시 고르므로 (3.2.0 검토: 흰 이름이 흰 바탕에 남았음)
  await page.evaluate(() => { const r = document.querySelector('#p-inv .inv-row'); if (r) r.dataset.mark = '1'; });
  await page.emulateMedia({ colorScheme: 'dark' });
  const invThemed = await page.waitForFunction(() => { const r = document.querySelector('#p-inv .inv-row'); return !!r && !r.dataset.mark; }, null, { timeout: 4000 }).then(() => true, () => false);
  await page.emulateMedia({ colorScheme: 'light' });
  check('테마가 바뀌면 인벤토리를 다시 그림', invThemed);
  await page.click('[data-side=players]');
  // 좁은 화면(760px 이하)은 지금처럼 한 칸 + 위 탭. 다시 넓히면 3단, 고른 서버 그대로
  const nameBefore = await page.textContent('#s-name');
  await page.setViewportSize({ width: 700, height: 800 });
  await page.waitForTimeout(300);
  const narrowTabs = (await vis('nav.tabs')) && !(await vis('#h-right')) && !(await vis('.side-tabs'));
  check("지도: 좁은 화면 탭 글자 '지도'", (await page.textContent('[data-tab=move]')) === '지도');
  await page.click('[data-tab=move]');
  const narrowMove = (await vis('#p-move')) && !(await vis('#p-chat'));
  await page.screenshot({ path: S + '/shots/23-narrow.png' });
  await page.click('[data-tab=chat]');
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.waitForTimeout(300);
  const backWide = (await vis('#p-chat')) && (await vis('#p-move')) && !(await vis('nav.tabs')) && (await page.textContent('#s-name')) === nameBefore;
  check('좁은 화면(700px)은 지금처럼 한 칸 + 위 탭, 넓히면 다시 3단', narrowTabs && narrowMove && backWide);
  await page.screenshot({ path: S + '/shots/24-wide.png' });

  // 칸 사이 막대를 끌어서 크기 조절 (3.2.0): 두 번 누르면 원래대로, 오른쪽 칸 접기·다시 열기, 브라우저마다 기억 (localStorage jamsu_layout)
  const box = (sel) => page.evaluate((sel) => { const e = document.querySelector(sel); if (!e) return null; const r = e.getBoundingClientRect(); return { x: r.x, y: r.y, w: r.width, h: r.height }; }, sel);
  const dragTo = async (sel, tx, ty) => { const b = await box(sel); const x = b.x + b.w / 2, y = b.y + b.h / 2;
    await page.mouse.move(x, y); await page.mouse.down(); await page.mouse.move(tx ?? x, ty ?? y, { steps: 8 }); await page.mouse.up(); await page.waitForTimeout(150); };
  const near = (a, b) => Math.abs(a - b) <= 2;
  const reselect = async () => { await page.reload(); await page.waitForSelector('#main:not([hidden])'); await page.waitForSelector('.server'); await page.click('.server');
    await page.waitForSelector('#session:not([hidden])'); await page.waitForTimeout(300); };

  // 4칸 (3.6.2): 창이 1200px 이상이면 접속자·인벤토리가 채팅과 지도·상태 사이의 따로 된 칸 — 그 칸도 막대로 크기·접기, 브라우저마다 기억
  const inBody = () => page.evaluate(() => document.querySelector('.side-box').parentElement.classList.contains('sess-body'));
  // 막대·단추가 없으면(예전 화면) 기다리지 않고 그 항목만 실패로
  const fourCheck = async (name, fn) => {
    let ok = false;
    try {
      if (!(await page.$('#h-mid')) || !(await page.$('#reopen-mid'))) throw new Error('#h-mid·#reopen-mid 없음');
      ok = await fn();
    } catch (e) { console.log('        (오류)', e.message.split('\n')[0]); }
    check(name, ok);
  };
  {
    const c = await box('#p-chat'), b = await box('.side-box'), r = await box('#rightcol'), st = await box('#p-status');
    const order = !!(c && b && r) && c.x + c.w <= b.x + 0.5 && b.x + b.w <= r.x + 0.5;
    const four = (await inBody()) && order && (await page.isVisible('#h-mid')) && near(b.w, 260) && near(st.y + st.h, r.y + r.h);
    await page.click('[data-side=inv]');
    const invInBox = await page.evaluate(() => { const p = document.getElementById('p-inv'); return !p.hidden && p.getClientRects().length > 0 && !!p.closest('.sess-body > .side-box'); });
    await page.click('[data-side=players]');
    await page.screenshot({ path: S + '/shots/24b-four.png' });
    console.log('        → 채팅', c && c.w, '· 접속자·인벤토리', b && b.w, '· 오른쪽 칸', r && r.w, '· 상태 아래 끝', st && st.y + st.h, '/', r && r.y + r.h);
    check('넓은 창(1280px)은 4칸: 채팅 | 접속자·인벤토리(260px, 탭 그대로) | 지도·상태(상태가 아래를 다 씀)', four && invInBox);
  }
  await fourCheck('접속자·인벤토리 칸도 막대로 크기 조절, 다시 열어도 그대로, 두 번 누르면 260', async () => {
    const h = await box('#h-mid');
    await dragTo('#h-mid', h.x + h.w / 2 - 60); // 1280px 에서는 채팅 340px 를 남기려고 352px 까지만 넓어진다
    const w1 = (await box('.side-box')).w;
    await reselect();
    const w2 = (await box('.side-box')).w;
    const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('jamsu_layout') || '{}'));
    await page.dblclick('#h-mid');
    await page.waitForTimeout(150);
    const w3 = (await box('.side-box')).w;
    console.log('        → 접속자·인벤토리 칸', w1, '→ 새로고침', w2, '· 저장', JSON.stringify(saved), '· 두 번 누르면', w3);
    return near(w1, 320) && near(w2, 320) && near(saved.mid, 320) && near(w3, 260);
  });
  await fourCheck('4칸: 막대를 끝까지 끌어도 채팅 340px 는 남고 다른 칸은 그대로', async () => {
    // 끄는 칸만 바뀐다 — 새 칸이 오른쪽 칸을 밀거나 오른쪽 칸이 새 칸을 밀지 않는다
    await dragTo('#h-mid', 200);
    const c1 = (await box('#p-chat')).w, r1 = (await box('#rightcol')).w;
    await page.dblclick('#h-mid');
    await page.waitForTimeout(150);
    await dragTo('#h-right', 200);
    const c2 = (await box('#p-chat')).w, b2 = (await box('.side-box')).w;
    await page.dblclick('#h-right');
    await page.waitForTimeout(150);
    console.log('        → 끝까지 끈 뒤 채팅', c1, c2, '· 오른쪽 칸', r1, '· 접속자·인벤토리', b2);
    return near(c1, 340) && near(r1, 340) && near(c2, 340) && near(b2, 260);
  });
  await fourCheck('접속자·인벤토리 칸도 끝까지 밀면 접히고, 1200px 보다 좁으면 지금처럼 상태 아래 탭, 넓히면 다시 접힌 채 ◀ 로 열기', async () => {
    const r = await box('#rightcol');
    await dragTo('#h-mid', r.x - 4);
    const folded = (await page.isHidden('.side-box')) && (await page.isVisible('#reopen-mid'));
    await page.screenshot({ path: S + '/shots/24c-four-folded.png' });
    await page.setViewportSize({ width: 1100, height: 800 });
    await page.waitForTimeout(400);
    const three = (await page.evaluate(() => document.querySelector('.side-box').parentElement.id === 'right-low')) &&
      (await page.isVisible('.side-box')) && (await page.isVisible('.side-tabs')) && (await page.isHidden('#h-mid')) && (await page.isHidden('#reopen-mid'));
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.waitForTimeout(400);
    const stillFolded = (await inBody()) && (await page.isHidden('.side-box')) && (await page.isVisible('#reopen-mid'));
    await page.click('#reopen-mid');
    await page.waitForTimeout(150);
    const reopened = (await page.isVisible('.side-box')) && near((await box('.side-box')).w, 260) && (await page.isHidden('#reopen-mid'));
    console.log('        → 접음', folded, '· 1100px', three, '· 다시 넓힘', stillFolded, '· ◀', reopened);
    return folded && three && stillFolded && reopened;
  });
  // 아래 3단 막대 시험은 1100px(3단)에서
  await page.setViewportSize({ width: 1100, height: 800 });
  await page.waitForTimeout(300);
  {
    const h = await box('#h-right');
    await dragTo('#h-right', h.x + h.w / 2 - 100);
    const w1 = (await box('#rightcol')).w;
    await reselect();
    const w2 = (await box('#rightcol')).w;
    const saved = await page.evaluate(() => JSON.parse(localStorage.getItem('jamsu_layout') || '{}'));
    console.log('        → 오른쪽 칸', w1, '→ 새로고침', w2, '· 저장', JSON.stringify(saved));
    check('막대를 끌어 오른쪽 칸 크기 조절, 다시 열어도 그대로', near(w1, 440) && near(w2, 440) && near(saved.right, 440));
  }
  await page.dblclick('#h-right');
  await page.waitForTimeout(150);
  check('두 번 누르면 원래 크기', near((await box('#rightcol')).w, 340));
  await dragTo('#h-right', 1099);
  const folded = (await page.isHidden('#rightcol')) && (await page.isVisible('#reopen'));
  await page.screenshot({ path: S + '/shots/25-folded.png' });
  await page.click('#reopen');
  await page.waitForTimeout(150);
  check('끝까지 밀면 접히고 ◀ 로 다시 열기', folded && (await page.isVisible('#rightcol')) && near((await box('#rightcol')).w, 340) && (await page.isHidden('#reopen')));
  await dragTo('#h-side', 20);
  const side1 = (await box('#list-pane')).w;
  await dragTo('#h-side', 700);
  const side2 = (await box('#list-pane')).w;
  await page.dblclick('#h-side');
  await page.waitForTimeout(150);
  const side3 = (await box('#list-pane')).w;
  console.log('        → 서버 목록', side1, side2, side3);
  check('서버 목록 130~300px, 두 번 누르면 190', near(side1, 130) && near(side2, 300) && near(side3, 190));
  {
    const rc = await box('#rightcol');
    await dragTo('#h-map', undefined, rc.y + 20);
    const m1 = (await box('#p-move')).h;
    await page.dblclick('#h-map');
    await page.waitForTimeout(150);
    const m2 = (await box('#p-move')).h;
    console.log('        → 지도 칸', m1, m2);
    // 기본 420 (3.4.0 — 지도가 들어가서), 창이 작으면 아래 칸이 250px 남게 줄어든다 (3.9.0 — 3단의 컴퓨터. 4칸·태블릿은 190px)
    check('지도 칸 170px 부터, 두 번 누르면 420 (창이 작으면 한도까지)', near(m1, 170) && near(m2, Math.min(420, rc.h - 260)));
  }
  {
    const h = await box('#h-right');
    await page.mouse.move(h.x + h.w / 2, h.y + h.h / 2);
    await page.mouse.down();
    const onDuring = await page.evaluate(() => document.getElementById('h-right').classList.contains('on'));
    await page.dispatchEvent('#h-right', 'lostpointercapture');
    const onAfter = await page.evaluate(() => document.getElementById('h-right').classList.contains('on'));
    const before = (await box('#rightcol')).w;
    await page.mouse.move(h.x - 120, h.y + h.h / 2, { steps: 4 });
    const after = (await box('#rightcol')).w;
    await page.mouse.up();
    check('끌다 놓치면(lostpointercapture) 끝남', onDuring && !onAfter && near(after, before));
  }
  {
    const errorsBefore = problems.filter((p) => p.startsWith('pageerror')).length;
    await page.evaluate(() => localStorage.setItem('jamsu_layout', '{"side":"x","right":-5,"map":99999}'));
    await reselect();
    const sd = (await box('#list-pane')).w, rw = (await box('#rightcol')).w, mp = (await box('#p-move')).h, rh = (await box('#rightcol')).h;
    console.log('        → 엉터리 저장 값 뒤', sd, rw, mp, '/', rh);
    check('엉터리 저장 값은 기본값·한도로', near(sd, 190) && near(rw, 340) && mp <= rh - 260 + 1 && mp >= 170 &&
      problems.filter((p) => p.startsWith('pageerror')).length === errorsBefore);
  }
  await page.setViewportSize({ width: 1024, height: 600 });
  await page.waitForTimeout(400);
  {
    const rw = (await box('#rightcol')).w, mp = (await box('#p-move')).h, cw = (await box('#p-chat')).w;
    const noScroll = await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth);
    console.log('        → 1024×600: 오른쪽 칸', rw, '· 지도', mp, '· 채팅', cw);
    check('작은 노트북 창(1024×600): 오른쪽 칸 ≥ 200·지도 ≥ 170·채팅이 남고 옆으로 안 넘침', rw >= 200 && mp >= 170 && cw > 0 && noScroll);
  }
  await page.screenshot({ path: S + '/shots/26-1024.png' });
  await page.setViewportSize({ width: 700, height: 800 });
  await page.waitForTimeout(400);
  {
    const inline = await page.evaluate(() => ['list-pane', 'rightcol', 'p-move'].map((id) => document.getElementById(id).style.width + document.getElementById(id).style.height).join(''));
    await page.click('[data-tab=move]');
    const tall = (await box('#p-move')).h;
    await page.click('[data-tab=chat]');
    await page.setViewportSize({ width: 1280, height: 800 });
    await page.waitForTimeout(400);
    const back = (await box('#list-pane')).w, backR = (await box('#rightcol')).w;
    console.log('        → 좁은 화면 이동 탭 높이', tall, '· 넓히면', back, backR);
    check('좁은 화면에는 칸 크기가 남지 않고, 넓히면 기억한 크기', inline === '' && tall > 400 && near(back, 190) && near(backR, 340));
  }

  // 새 버전 알림 (3.2.0): 서버가 업데이트되면 열려 있던 창에 '새로고침' 알림 — 다시 연결(hello)·창으로 돌아올 때(visibilitychange) 버전을 다시 본다
  const visible = () => page.evaluate(() => document.dispatchEvent(new Event('visibilitychange')));
  await visible();
  await page.waitForTimeout(600);
  check('버전이 같으면 새 버전 알림 없음', await page.isHidden('#update-bar'));
  await page.route('**/api/info', (route) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ...info, version: '9.9.9' }) }));
  await visible();
  const barShown = await page.waitForSelector('#update-bar:not([hidden])', { timeout: 5000 }).then(() => true, () => false);
  const barText = barShown ? await page.textContent('#update-bar') : '';
  await page.screenshot({ path: S + '/shots/27-update.png' });
  if (barShown) await page.click('#btn-reload');
  await page.waitForSelector('#main:not([hidden])');
  await page.waitForTimeout(800);
  const footAfter = await page.textContent('#main .foot .foot-ver');
  console.log('        → 알림', JSON.stringify(barText), '· 새로고침 뒤 바닥글', footAfter);
  check('서버 버전이 바뀌면 새로고침 알림 → 누르면 새 버전', barShown && barText.includes('v9.9.9') && footAfter === 'v9.9.9' && (await page.isHidden('#update-bar')));
  await page.unroute('**/api/info');
  await page.waitForFunction(() => document.getElementById('toast').hidden, null, { timeout: 10000 }).catch(() => {});
  {
    const errorsBefore = problems.filter((p) => p.startsWith('pageerror')).length;
    const problemsAt = problems.length;
    await page.route('**/api/info', (route) => route.fulfill({ status: 500, contentType: 'application/json', body: '{"error":"boom"}' }));
    await visible();
    await page.waitForTimeout(800);
    check('버전 확인이 실패해도 조용히', (await page.isHidden('#update-bar')) && (await page.isHidden('#toast')) &&
      problems.filter((p) => p.startsWith('pageerror')).length === errorsBefore);
    await page.unroute('**/api/info');
    // 일부러 만든 500 응답은 브라우저가 콘솔에 'Failed to load resource' 로 찍는다 — 이 단계에서 생긴 그 줄만 뺀다
    for (let i = problems.length - 1; i >= problemsAt; i--) if (problems[i].includes('status of 500')) problems.splice(i, 1);
  }
  await reselect();
  check('원래 버전으로 돌아오면 알림 없음', (await page.textContent('#main .foot .foot-ver')) === 'v' + info.version && (await page.isHidden('#update-bar')));

  // 계정 창: 다른 기기 로그아웃 버튼
  const ctx2 = await browser.newContext({ locale: 'ko-KR' });
  const page2 = await ctx2.newPage();
  await page2.goto('http://127.0.0.1:18787/');
  await page2.fill('#dev-name', 'WebTester');
  await page2.click('#btn-dev');
  await page2.waitForSelector('#main:not([hidden])');
  check('같은 회원의 다른 기기는 다시 묻지 않음', !(await page2.isVisible('#btn-agree')));
  await page.waitForFunction(() => !document.getElementById('toast').hidden && document.getElementById('toast').textContent.includes('새 기기가 로그인'), null, { timeout: 8000 });
  check('다른 브라우저가 로그인하면 알림', true);
  await page.click('#btn-account');
  await page.waitForSelector('.dialog .device');
  await page.screenshot({ path: S + '/shots/21-account.png' });
  const revoke = page.locator('.dialog .device button');
  check('다른 기기에 로그아웃 버튼', (await revoke.count()) === 1);
  await revoke.first().click();
  await page2.waitForSelector('#login:not([hidden])', { timeout: 10000 });
  check('로그아웃시킨 기기는 로그인 화면으로', true);
  await ctx2.close();
  await page.keyboard.press('Escape');

  // 이동: 평평한 땅 시험 서버에서 키보드 D(동쪽)로 걷고, 떼면 멈추는지
  if (WALK_PORT) {
    await page.click('#btn-add');
    await page.waitForSelector('.dialog input');
    const f = page.locator('.dialog input:not([type=checkbox])');
    await f.nth(0).fill('걷기 서버');
    await f.nth(1).fill('127.0.0.1:' + WALK_PORT);
    await page.locator('.dialog input[type=checkbox]').nth(2).uncheck(); // 들어가면 한두 걸음 걷기 끔
    await page.click('.dialog .actions .primary');
    await page.waitForFunction(() => document.getElementById('s-name').textContent === '걷기 서버', null, { timeout: 8000 });
    await page.click('#btn-toggle');
    await page.waitForFunction(() => document.getElementById('pos').textContent.startsWith('X '), null, { timeout: 30000 });
    // 넓은 화면은 접속자 칸이 늘 보인다 — 접속 상태가 바뀌면 그 칸도 다시 그려야 한다 (걷기 장면은 접속자 목록을 보내지 않음)
    check('넓은 화면: 접속하면 접속자 칸의 "접속 중이 아닙니다" 가 사라짐', !(await page.innerText('#p-players')).includes('접속 중이 아닙니다'));

    // ---- 지도 (3.4.0): 오른쪽 칸 맨 위의 도트 지도. 걷기 장면은 청크 (-2..2, -2..2) 가 모두 돌(y 63 까지), 나는 (10.5, 64, -3.5)
    const colors = zlib.gunzipSync(fs.readFileSync(path.join(__dirname, '../../../core/src/main/resources/jamsuham/colors-1.21.4.bin')));
    const stone = colors.readUInt32BE(8) & 0xFFFFFF; // [개수][0번][1번 = 돌] — 발밑(dy −1)은 그늘 없이 그 색 그대로
    const mapPx = (cells) => page.evaluate((cells) => {
      const c = document.getElementById('map');
      if (!c || !c.width || !c.clientWidth) return null;
      const cell = Number(localStorage.getItem('jamsu_map_cell') || 6);
      const dpr = c.width / c.clientWidth;
      // 지도 캔버스를 직접 여러 번 읽으면 크롬이 경고를 남긴다 — 읽기 전용 새 캔버스에 옮겨 읽는다
      const copy = document.createElement('canvas');
      copy.width = c.width; copy.height = c.height;
      const g = copy.getContext('2d', { willReadFrequently: true });
      g.drawImage(c, 0, 0);
      const d = g.getImageData(Math.round((c.clientWidth / 2 + cells * cell) * dpr), Math.round((c.clientHeight / 2) * dpr), 1, 1).data;
      return (d[0] << 16) | (d[1] << 8) | d[2];
    }, cells);
    const waitPx = async (want, ms = 8000) => { const end = Date.now() + ms; let v = null; while (Date.now() < end) { v = await mapPx(3.5); if (v === want) break; await page.waitForTimeout(200); } return v; };
    const mapBg = await page.evaluate(() => (window.matchMedia('(prefers-color-scheme: light)').matches ? 0xE9EEF4 : 0x101720));
    const px0 = await waitPx(stone);
    console.log('        → 돌 색', stone.toString(16), '· 지도 동쪽 3.5칸', px0 === null ? null : px0.toString(16));
    await page.screenshot({ path: S + '/shots/30-map.png' });
    check('지도: 접속하면 돌 색 도트', px0 === stone);
    const mapH = (await box('#map') || { h: 0 }).h;
    check('지도: 넓은 화면 기본 크기에서 지도 높이 200px 넘음', mapH > 200);

    const mapReqs = [];
    const onMapReq = (r) => { if (r.method() === 'POST' && r.url().endsWith('/map')) mapReqs.push(JSON.parse(r.postData() || '{}')); };
    page.on('request', onMapReq);
    await page.waitForTimeout(1300);
    const rBefore = mapReqs.length ? mapReqs[mapReqs.length - 1].r : null;
    // 지형은 화면 밖으로 10칸 더 받는다 (3.6.2 — 예전 2칸이면 걸을 때 진행 방향 가장자리가 잠깐 비었다)
    const visHalf = await page.evaluate(() => { const c = document.getElementById('map'); const cell = Number(localStorage.getItem('jamsu_map_cell') || 6);
      return Math.ceil(Math.max(c.clientWidth, c.clientHeight) / 2 / cell); });
    console.log('        → 지도 반경', rBefore, '· 화면 반', visHalf);
    check('지도: 화면 밖으로 10칸 더 받음 (반경 = 화면 반 + 10)', rBefore === Math.min(160, Math.max(4, visHalf)) + 10);
    const zoomIn = await page.isVisible('#map-in');
    if (zoomIn) await page.click('#map-in');
    await page.waitForTimeout(800);
    const rAfter = mapReqs.length ? mapReqs[mapReqs.length - 1].r : null;
    const cellSaved = await page.evaluate(() => localStorage.getItem('jamsu_map_cell'));
    await page.reload();
    await page.waitForSelector('#main:not([hidden])');
    await page.locator('.server', { hasText: '걷기 서버' }).click();
    await page.waitForSelector('#session:not([hidden])');
    const nReload = mapReqs.length;
    const endR = Date.now() + 5000;
    while (mapReqs.length === nReload && Date.now() < endR) await page.waitForTimeout(100);
    const rReload = mapReqs.length > nReload ? mapReqs[mapReqs.length - 1].r : null;
    console.log('        → 반경', rBefore, '→ [+]', rAfter, '→ 새로고침', rReload, '· 저장', cellSaved);
    check('지도: [+] 를 누르면 다음 요청의 r 이 줄고 새로고침해도 칸 크기 그대로', zoomIn && rBefore !== null && rAfter < rBefore && rReload === rAfter && cellSaved === '8');

    // 응답이 느려도 겹쳐 보내지 않는다 (2.5초 늦춤 — 그동안 1초 주기는 건너뜀)
    let inflight = 0, maxInflight = 0, delayed = 0;
    const slow = async (route) => { inflight++; delayed++; maxInflight = Math.max(maxInflight, inflight); await new Promise((r) => setTimeout(r, 2500));
      try { await route.continue(); } catch (_) { /* 페이지가 닫힘 */ } inflight--; };
    await page.route('**/api/servers/*/map', slow);
    await page.waitForTimeout(6000);
    await page.unroute('**/api/servers/*/map', slow);
    await page.waitForTimeout(2700);
    console.log('        → 늦춘 지도 요청', delayed, '· 동시에 가장 많이', maxInflight);
    check('지도: 응답을 2.5초 늦춰도 동시에 나간 지도 요청은 하나', delayed >= 2 && maxInflight === 1);

    // 다른 월드의 격자 (월드를 옮긴 직후 옛 격자가 남아 있는 경우): 그리지 않는다. 격자가 새로 오게 칸 크기를 바꾼다
    const otherWorld = async (route) => {
      try {
        const res = await route.fetch();
        const body = await res.json();
        if (body.view && body.view.grid) body.view.grid.world = 'minecraft:the_nether';
        await route.fulfill({ status: res.status(), contentType: 'application/json', body: JSON.stringify(body) });
      } catch (_) { /* 가로채기를 푸는 사이에 걸린 요청 — Playwright 가 이미 그대로 보냈다 */ }
    };
    await page.route('**/api/servers/*/map', otherWorld);
    if (await page.isVisible('#map-out')) await page.click('#map-out');
    const pxOther = await waitPx(mapBg, 5000);
    await page.unroute('**/api/servers/*/map', otherWorld);
    check('지도: 다른 월드의 격자는 그리지 않음', pxOther === mapBg);
    if (await page.isVisible('#map-in')) { await page.click('#map-in'); await page.waitForTimeout(1500); await page.click('#map-out'); }
    const pxBack = await waitPx(stone, 5000);
    console.log('        → 다른 월드', pxOther === null ? null : pxOther.toString(16), '· 되돌린 뒤', pxBack === null ? null : pxBack.toString(16));

    // 오른쪽 칸을 접으면(지도가 안 보이면) 묻지 않는다 (펼쳐 둔 동안은 1초마다 물었어야 한다)
    const nOpen = mapReqs.length;
    await page.waitForTimeout(2200);
    const askedOpen = mapReqs.length - nOpen;
    await dragTo('#h-right', 1279);
    const foldedMap = await page.isHidden('#rightcol');
    const nFold = mapReqs.length;
    await page.waitForTimeout(2600);
    const askedFolded = mapReqs.length - nFold;
    await page.click('#reopen');
    await page.waitForTimeout(300);
    console.log('        → 펼친 동안 지도 요청', askedOpen, '· 접은 동안', askedFolded);
    check('지도: 오른쪽 칸을 접으면 지도 요청이 멈춤', askedOpen >= 1 && foldedMap && askedFolded === 0);
    page.off('request', onMapReq);

    // ---- 웨이포인트 (3.4.0): 지도를 누르면 그 칸에 새로, 가까운 웨이포인트를 누르면 고치기. 목록·거리, 다른 창과 같이 (SSE)
    const walkSid = await page.evaluate(async () => (await import('/state.js')).state.selected);
    const mapCell = async () => Number(await page.evaluate(() => localStorage.getItem('jamsu_map_cell') || 6));
    // 지도 가운데(= 나, 10.5 · -3.5)에서 동쪽으로 dx 칸, 남쪽으로 dz 칸 자리를 누른다
    const tapMap = async (dx, dz, extra = 0) => { const b = await box('#map'); const cell = await mapCell();
      await page.mouse.click(b.x + b.w / 2 + dx * cell + extra, b.y + b.h / 2 + dz * cell); };
    const pxAt = (dx, dz) => page.evaluate(([dx, dz]) => {
      const c = document.getElementById('map');
      const cell = Number(localStorage.getItem('jamsu_map_cell') || 6);
      const copy = document.createElement('canvas'); copy.width = c.width; copy.height = c.height;
      const g = copy.getContext('2d', { willReadFrequently: true }); g.drawImage(c, 0, 0);
      const dpr = c.width / c.clientWidth;
      const d = g.getImageData(Math.round((c.clientWidth / 2 + dx * cell) * dpr), Math.round((c.clientHeight / 2 + dz * cell) * dpr), 1, 1).data;
      return (d[0] << 16) | (d[1] << 8) | d[2];
    }, [dx, dz]);
    const waitPxAt = async (dx, dz, want, ms = 4000) => { const end = Date.now() + ms; let v = null; while (Date.now() < end) { v = await pxAt(dx, dz); if (v === want) break; await page.waitForTimeout(150); } return v; };
    const listRows = async () => { await page.click('#btn-wps'); await page.waitForSelector('.dialog .wp-list');
      const rows = await page.locator('.dialog .wp-row').allInnerTexts(); return rows.map((r) => r.replace(/\s+/g, ' ').trim()); };
    // 창을 닫으면 화면이 방문 기록도 하나 되돌린다(history.go) — 그게 끝나기 전에 새로고침하면 새로고침이 끊긴다
    const closeDialogNow = async () => { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' });
      await page.waitForFunction(() => !((history.state || {}).back || []).includes('window')); };

    await tapMap(5, 0); // 블록 (15, -4) — 땅(y 63) 위 = 64
    const newTitle = await page.waitForSelector('.dialog h2', { timeout: 3000 }).then((h) => h.textContent(), () => null);
    const nameDefault = newTitle ? await page.inputValue('#wp-name') : null;
    const xyz0 = newTitle ? [await page.inputValue('#wp-x'), await page.inputValue('#wp-y'), await page.inputValue('#wp-z')].join(',') : null;
    const world0 = newTitle ? await page.inputValue('#wp-world') : null;
    if (newTitle) { await page.fill('#wp-name', '집'); await page.click('.dialog .actions .primary'); await page.waitForSelector('#shade', { state: 'hidden' }); }
    const homeDrawn = await waitPxAt(5, 0, 0xFF5252); // 첫 웨이포인트 = 색표 0번
    const rows1 = newTitle ? await listRows() : [];
    console.log('        → 새 창', newTitle, '·', nameDefault, '·', xyz0, '·', world0, '/ 목록', JSON.stringify(rows1), '/ 지도 색', homeDrawn && homeDrawn.toString(16));
    check("웨이포인트: 지도를 눌러 '집' 만들기 → 목록에 '집'·거리, 좌표는 누른 칸(y = 땅 위 64)",
      newTitle === '웨이포인트 만들기' && nameDefault === '웨이포인트 1' && xyz0 === '15,64,-4' && world0 === 'minecraft:overworld' &&
        rows1.length === 1 && rows1[0].includes('집') && rows1[0].includes('15, 64, -4') && /· \d+m/.test(rows1[0]) && homeDrawn === 0xFF5252);
    if (rows1.length) await closeDialogNow();

    await tapMap(5, 0, 4); // 마름모에서 4px 옆 (22px 안) = 고치기
    const editTitle = await page.waitForSelector('.dialog h2', { timeout: 3000 }).then((h) => h.textContent(), () => null);
    const editName = editTitle ? await page.inputValue('#wp-name') : null;
    if (editTitle) {
      await page.fill('#wp-name', '광산');
      await page.locator('.dialog .wp-colors button').nth(5).click(); // 0x42A5F5
      await page.click('.dialog .actions .primary');
      await page.waitForSelector('#shade', { state: 'hidden' });
    }
    const mineDrawn = await waitPxAt(5, 0, 0x42A5F5);
    const rows2 = editTitle ? await listRows() : [];
    console.log('        → 고치기 창', editTitle, editName, '/ 목록', JSON.stringify(rows2), '/ 지도 색', mineDrawn && mineDrawn.toString(16));
    check("웨이포인트: 지도에서 '집' 가까이를 누르면 고치기 창 → 이름·색 고침 → 목록·지도에 반영",
      editTitle === '웨이포인트 수정' && editName === '집' && rows2.length === 1 && rows2[0].includes('광산') && !rows2[0].includes('집') && mineDrawn === 0x42A5F5);
    if (rows2.length) await closeDialogNow();

    await page.reload();
    await page.waitForSelector('#main:not([hidden])');
    await page.locator('.server', { hasText: '걷기 서버' }).click();
    await page.waitForSelector('#session:not([hidden])');
    await page.waitForFunction(() => document.getElementById('pos').textContent.startsWith('X '), null, { timeout: 10000 });
    const rows3 = await listRows();
    check('웨이포인트: 새로고침해도 남음', rows3.length === 1 && rows3[0].includes('광산'));

    // 목록을 열어 둔 채 다른 창(같은 회원)에서 지우면 이 창의 목록에서도 사라진다
    const wpNow = await page.evaluate(async () => { const { state } = await import('/state.js'); return state.sessions.get(state.selected).waypoints; });
    const removed = await ctx.request.post(`http://127.0.0.1:18787/api/servers/${walkSid}/waypoints/remove`, { headers: { 'X-Jamsu': '1' }, data: { id: wpNow[0] && wpNow[0].id } });
    const gone = await page.waitForFunction(() => document.querySelectorAll('.dialog .wp-row').length === 0 && !!document.querySelector('.dialog .wp-list'), null, { timeout: 5000 }).then(() => true, () => false);
    const emptyText = gone ? await page.textContent('.dialog') : '';
    console.log('        → 다른 창에서 지움', removed.status(), '· 목록', gone, emptyText.slice(0, 60));
    check('웨이포인트: 다른 창에서 지우면 이 창 목록에서도 사라짐(SSE)', removed.ok() && gone && emptyText.includes('웨이포인트가 없습니다'));
    await closeDialogNow();

    await tapMap(0, 3);
    await page.waitForSelector('.dialog #wp-name');
    await page.fill('#wp-name', '   ');
    await page.click('.dialog .actions .primary');
    await page.waitForSelector('#shade', { state: 'hidden' });
    const rows4 = await listRows();
    check("웨이포인트: 이름 칸을 비우면 '웨이포인트' 로 저장", rows4.length === 1 && /^웨이포인트 10, 64, -1 /.test(rows4[0]));
    await closeDialogNow();

    // 다른 월드(지옥)의 것: 지도에 안 그리고, 이름이 앞서도 목록 뒤쪽·거리 없음
    const nether = await ctx.request.post(`http://127.0.0.1:18787/api/servers/${walkSid}/waypoints`, { headers: { 'X-Jamsu': '1' },
      data: { name: '가나다', world: 'minecraft:the_nether', x: 4, y: 64, z: -8, color: 0xAB47BC } });
    await page.waitForTimeout(1500);
    const netherPx = await pxAt(-6, -4); // 블록 (4, -8) 의 가운데 = 가운데에서 서쪽 6칸·북쪽 4칸 (다른 웨이포인트의 이름 글자와 겹치지 않는 곳)
    const rows5 = await listRows();
    console.log('        → 지옥 웨이포인트', nether.status(), '· 그 자리 색', netherPx.toString(16), '/ 목록', JSON.stringify(rows5));
    check('웨이포인트: 다른 월드의 것은 지도에 안 그리고 목록 뒤쪽·거리 없음', nether.ok() && netherPx === stone && rows5.length === 2 &&
      rows5[0].startsWith('웨이포인트') && rows5[1].includes('가나다') && rows5[1].includes('4, 64, -8') && rows5[1].includes('the_nether') && !/\d+m/.test(rows5[1].split('the_nether')[1] || ''));
    await closeDialogNow();

    // 검토 C1 (3.4.0): 웨이포인트 창의 Enter 는 그 창의 입력칸에서만 — 취소한 창·예전 창의 저장이 나중의 Enter 에 되풀이되지 않고,
    // 다른 창(서버 설정)의 Enter 에는 웨이포인트 저장이 없다. 저장을 두 번 눌러도 하나만
    const wpCount = () => page.evaluate(async () => { const { state } = await import('/state.js'); return (state.sessions.get(state.selected).waypoints || []).length; });
    const wpPosts = [];
    const onWpReq = (r) => { if (r.method() === 'POST' && /\/waypoints$/.test(r.url())) wpPosts.push(r.url()); };
    page.on('request', onWpReq);
    const wpBefore = await wpCount();
    // 누르는 자리는 서로·다른 웨이포인트(가운데에서 남쪽 3칸)에서 22px 넘게 떨어진 곳 (가까우면 고치기 창이 열림)
    for (let i = 0; i < 2; i++) {
      await tapMap(-5, -3);
      await page.waitForSelector('.dialog #wp-name');
      await page.click('.dialog .actions .ghost'); // 취소
      await page.waitForSelector('#shade', { state: 'hidden' });
    }
    await tapMap(-5, -3);
    await page.waitForSelector('.dialog #wp-name');
    await page.fill('#wp-name', '엔터');
    await page.press('#wp-name', 'Enter');
    await page.waitForSelector('#shade', { state: 'hidden' });
    await page.waitForTimeout(800);
    const wpAfterEnter = await wpCount();
    const postsEnter = wpPosts.length;
    await page.click('#btn-edit');
    await page.waitForSelector('.dialog input');
    await page.press('.dialog input >> nth=0', 'Enter');
    await page.waitForTimeout(800);
    const postsOther = wpPosts.length;
    const editStillOpen = await page.isVisible('.dialog input');
    await closeDialogNow();
    await tapMap(5, -3);
    await page.waitForSelector('.dialog #wp-name');
    const doubleTitle = await page.textContent('.dialog h2');
    await page.fill('#wp-name', '두번');
    await page.evaluate(() => { const b = document.querySelector('.dialog .actions .primary'); b.click(); b.click(); }); // 답이 오기 전에 두 번
    await page.waitForSelector('#shade', { state: 'hidden' });
    await page.waitForTimeout(800);
    const wpAfterDouble = await wpCount();
    page.off('request', onWpReq);
    console.log('        → 웨이포인트 Enter', wpBefore, '→', wpAfterEnter, '→', wpAfterDouble, '· 저장 요청', postsEnter, postsOther, wpPosts.length, '· 설정 창 그대로', editStillOpen);
    check('웨이포인트 창: Enter 한 번 = 하나 (취소한 창이 되풀이되지 않음), 다른 창의 Enter 에는 저장 없음, 저장 두 번 누르기도 하나',
      wpAfterEnter === wpBefore + 1 && postsEnter === 1 && postsOther === 1 && editStillOpen && doubleTitle === '웨이포인트 만들기' && wpAfterDouble === wpBefore + 2 && wpPosts.length === 2);
    const xOf = async () => parseFloat((await page.textContent('#pos')).split('·')[0].replace('X', ''));
    const x0 = await xOf();
    // 그림마다 지도 가운데에서 dz 칸 남쪽 줄(±4px)에 있는 그 색 화소들의 가운데 x 를 적는다 → recorded 가 멈추고 [[시각, x 또는 null]…]
    const record = (name, rgb, dz) => page.evaluate(([name, rgb, dz]) => {
      const c = document.getElementById('map');
      const cell = Number(localStorage.getItem('jamsu_map_cell') || 6);
      const copy = document.createElement('canvas');
      const g = copy.getContext('2d', { willReadFrequently: true });
      const rec = (window.__marks = window.__marks || {})[name] = { on: true, xs: [] };
      const step = (ts) => {
        if (!rec.on) return;
        if (copy.width !== c.width || copy.height !== c.height) { copy.width = c.width; copy.height = c.height; }
        g.clearRect(0, 0, copy.width, copy.height);
        g.drawImage(c, 0, 0);
        const dpr = c.width / c.clientWidth;
        const y0 = Math.round((c.clientHeight / 2 + dz * cell - 4) * dpr), hh = Math.max(1, Math.round(8 * dpr));
        const d = g.getImageData(0, y0, copy.width, hh).data;
        let sum = 0, n = 0;
        for (let i = 0; i < d.length; i += 4) if (((d[i] << 16) | (d[i + 1] << 8) | d[i + 2]) === rgb) { sum += (i / 4) % copy.width; n++; }
        rec.xs.push([ts, n ? sum / n / dpr : null]);
        requestAnimationFrame(step);
      };
      requestAnimationFrame(step);
    }, [name, rgb, dz]);
    const recorded = (name) => page.evaluate((name) => { window.__marks[name].on = false; return window.__marks[name].xs; }, name);
    /** 보인 그림들에서: 옮겨 간 거리(동쪽이 +), 움직인 그림 수, 가장 빠른 한 번(px/ms) */
    const motionOf = (xs) => {
      const pts = xs.filter((p) => p[1] !== null);
      let changed = 0, fastest = 0;
      for (let i = 1; i < pts.length; i++) {
        const dx = Math.abs(pts[i][1] - pts[i - 1][1]), dt = Math.max(1, pts[i][0] - pts[i - 1][0]);
        if (dx > 0.01) { changed++; fastest = Math.max(fastest, dx / dt); }
      }
      return { frames: xs.length, seen: pts.length, moved: pts.length ? pts.at(-1)[1] - pts[0][1] : 0, changed, fastest };
    };
    // 걷는 동안 웨이포인트 표시가 그림마다 조금씩 움직인다. 내 줄(같은 z)의 동쪽 12칸에 눈에 띄는 색(0xFF00FF)의 웨이포인트를 둔다
    const zNow = parseFloat((await page.textContent('#pos')).split('·')[2].replace('Z', ''));
    const worldNow = await page.evaluate(async () => (await import('/map.js')).currentWorld());
    const markWp = await ctx.request.post(`http://127.0.0.1:18787/api/servers/${walkSid}/waypoints`, { headers: { 'X-Jamsu': '1' },
      data: { name: '이음', world: worldNow, x: Math.floor(x0) + 12, y: 64, z: Math.floor(zNow), color: 0xFF00FF } });
    for (let i = 0; i < 30; i++) {
      if (await page.evaluate(async () => { const { state } = await import('/state.js'); return (state.sessions.get(state.selected).waypoints || []).some((w) => w.name === '이음'); })) break;
      await page.waitForTimeout(100);
    }
    await page.waitForTimeout(300);
    await record('wp', 0xFF00FF, 0);
    await page.evaluate(() => {
      const times = window.__posAt = [];
      new MutationObserver(() => times.push(performance.now())).observe(document.getElementById('pos'), { childList: true, characterData: true, subtree: true });
    });
    await page.keyboard.down('d');
    await page.waitForTimeout(1300);
    await page.screenshot({ path: S + '/shots/22-move.png' });
    await page.keyboard.up('d');
    await page.waitForTimeout(900);
    const x1 = await xOf();
    {
      const m = motionOf(await recorded('wp'));
      console.log('        → 웨이포인트 표시:', JSON.stringify(m), '· 만들기', markWp.status());
      check('지도: 걷는 동안 그림마다 조금씩 이어 움직임 (위치 소식마다 툭툭 끊기지 않음)', markWp.ok() && m.moved < -15 && m.changed >= 20 && m.fastest <= 0.15);
      const times = await page.evaluate(() => window.__posAt);
      const most = Math.max(0, ...times.map((a) => times.filter((b) => b >= a && b < a + 1000).length));
      console.log('        → 위치 줄을 바꾼 수', times.length, '· 어느 1초에 가장 많이', most);
      check('위치 줄은 걷는 동안 초당 10번까지', most >= 5 && most <= 11);
    }
    // 다른 플레이어 (3.7.0): 0.2초마다 오는 자리를 이어 그린다. 지도 답에 한 명을 끼워 넣고 같은 길(초당 4.317칸, 남쪽 6칸 줄)의 움직임 소식을 준다
    {
      let clock = null;
      const from = Math.floor(x1) - 6, row = zNow + 6;
      const walkerAt = (t) => Math.round((from + 4.317 * (t - clock.t) / 1000) * 100) / 100;
      const withWalker = async (route) => {
        try {
          const res = await route.fetch();
          const body = await res.json();
          if (body.view) {
            if (!clock) clock = { t: body.view.t, at: Date.now() };
            body.view.players.push({ id: 990001, u: '00000000-0000-0000-0000-000000990001', x: walkerAt(body.view.t), z: row });
          }
          await route.fulfill({ status: res.status(), contentType: 'application/json', body: JSON.stringify(body) });
        } catch (_) { /* 가로채기를 푸는 사이에 걸린 요청 */ }
      };
      await page.route('**/api/servers/*/map', withWalker);
      for (let i = 0; i < 40 && !clock; i++) await page.waitForTimeout(50);
      await page.evaluate(async ({ clock, from, row }) => {
        const { onMotion } = await import('/move.js');
        const { state } = await import('/state.js');
        window.__walker = setInterval(() => {
          const t = clock.t + Date.now() - clock.at;
          if (onMotion) onMotion({ sid: state.selected, t, o: [[990001, Math.round((from + 4.317 * (t - clock.t) / 1000) * 100) / 100, row]] });
        }, 200);
      }, { clock, from, row });
      await page.waitForTimeout(600);
      await record('other', 0x4DABF7, 6);
      await page.waitForTimeout(1500);
      await page.screenshot({ path: S + '/shots/22-other.png' });
      const m = motionOf(await recorded('other'));
      await page.evaluate(() => clearInterval(window.__walker));
      await page.unroute('**/api/servers/*/map', withWalker);
      console.log('        → 다른 플레이어 점:', JSON.stringify(m));
      check('지도: 다른 플레이어 점이 그림마다 조금씩 (1초마다 순간이동하지 않음)', m.moved > 15 && m.changed >= 20 && m.fastest <= 0.15);
    }
    await page.waitForTimeout(1200);
    const x2 = await xOf();
    console.log('        x', x0, '→', x1, '→', x2);
    check('키보드 D 로 동쪽으로 걸음', x1 - x0 > 3);
    check('키를 떼면 멈춤', x1 === x2);
    // W = 북쪽 (데스크톱은 키보드 방식이라 조이스틱이 숨겨져 있다 — 조이스틱 끌기는 web-touch-test.js 가 본다)
    const z0 = parseFloat((await page.textContent('#pos')).split('·')[2].replace('Z', ''));
    await page.keyboard.down('w');
    await page.waitForTimeout(1200);
    await page.keyboard.up('w');
    await page.waitForTimeout(900);
    const z1 = parseFloat((await page.textContent('#pos')).split('·')[2].replace('Z', ''));
    console.log('        z', z0, '→', z1);
    check('키보드 W 로 북쪽으로 걸음', z0 - z1 > 3);
    // 걷는 도중 다른 서버를 고름: 앞 서버의 캐릭터는 멈추고(마지막 조각에 end), 새 서버는 손을 떼었다 다시 누를 때까지 안 움직인다
    {
      const staySid = await page.evaluate(async () => { const { state } = await import('/state.js'); return [...state.sessions.values()].find((s) => s.entry.name === '웹 시험 서버').entry.id; });
      const sent = [];
      const onMoveReq = (r) => { if (r.method() === 'POST' && r.url().endsWith('/move')) sent.push({ sid: r.url().split('/').at(-2), body: JSON.parse(r.postData() || '{}') }); };
      const okMove = (route) => route.fulfill({ status: 200, contentType: 'application/json', body: '{"ok":true}' });
      await page.route(`**/api/servers/${staySid}/move`, okMove); // 이 장면은 지형이 없어 진짜 답은 409
      page.on('request', onMoveReq);
      await page.keyboard.down('d');
      await page.waitForTimeout(600);
      await page.locator('.server', { hasText: '웹 시험 서버' }).click();
      for (let i = 0; i < 8; i++) { await page.keyboard.down('d'); await page.waitForTimeout(60); } // 누르고 있으면 브라우저가 되풀이해 보내는 것
      const old = sent.filter((s) => s.sid === walkSid);
      const ended = old.length > 0 && old.at(-1).body.end === true;
      const quiet = !sent.some((s) => s.sid === staySid);
      await page.keyboard.up('d');
      await page.keyboard.down('d');
      await page.waitForTimeout(400);
      await page.keyboard.up('d');
      const moves2 = sent.filter((s) => s.sid === staySid && s.body.run).length;
      page.off('request', onMoveReq);
      console.log('        → 앞 서버의 마지막 조각', JSON.stringify(old.at(-1) && old.at(-1).body), '· 새 서버: 누른 채', quiet ? '조용' : '보냄', '· 다시 누르면', moves2);
      await page.locator('.server', { hasText: '걷기 서버' }).click();
      await page.unroute(`**/api/servers/${staySid}/move`, okMove);
      await page.waitForFunction(() => document.getElementById('pos').textContent.startsWith('X '), null, { timeout: 5000 });
      await page.waitForTimeout(300);
      const a = await xOf();
      await page.waitForTimeout(1200);
      const b = await xOf();
      console.log('        → 돌아온 앞 서버의 x', a, '→', b);
      check('걷다가 다른 서버를 고르면 앞 서버에 end, 새 서버는 다시 누를 때까지 안 움직임', ended && quiet && moves2 > 0 && a === b);
    }
    await page.click('#btn-toggle');
    await page.click('.dialog .actions .primary');
    await page.waitForFunction(() => document.getElementById('btn-toggle').textContent === '시작', null, { timeout: 10000 });
    check('끊은 뒤 이동 탭은 안내만', (await page.textContent('#pos')).includes('접속하면'));
    await page.click('#btn-edit');
    await page.click('.dialog .actions .danger');
    await page.click('.dialog .actions .danger');
    await page.waitForFunction(() => document.querySelectorAll('.server').length === 1);
    await page.click('.server');
    await page.waitForSelector('#session:not([hidden])');
  }

  // ---------- 그림 글자 (3.5.0): 리소스팩의 그림 글자를 채팅에 그림으로 (앱 Glyphs 규칙). 시험 팩 서버 `node pack/serve.js 25580 pack/pack.zip` +
  // 시험 MC 서버 `PACK_URL=http://127.0.0.1:25580/pack.zip node server.js 1.21.4 <PACK_PORT> pack` (팩은 `cd tools/test-server/pack && python make.py`)
  if (PACK_PORT) {
    await page.click('#btn-add');
    await page.waitForSelector('.dialog input');
    const pf = page.locator('.dialog input:not([type=checkbox])');
    await pf.nth(0).fill('그림 글자');
    await pf.nth(1).fill('127.0.0.1:' + PACK_PORT);
    await page.click('.dialog .actions .primary');
    await page.waitForFunction(() => document.getElementById('s-name').textContent === '그림 글자', null, { timeout: 8000 });
    await page.click('#btn-toggle');
    // "철수" 가 든 줄들의 그림이 모두 n 개가 될 때까지 (원본 U+E001 6×8, 鱗 4×8, 금색 U+E100 19×10 — make.py 의 icons.png·rank.png)
    const glyphLines = (n, timeout) => page.waitForFunction((n) => {
      const ls = [...document.querySelectorAll('#chat .line')].filter((l) => l.textContent.includes('철수'));
      // 그림은 다 풀린 것만 센다 (data URL 도 비동기로 풀린다 — 크기를 재기 전에)
      return ls.length > 0 && ls.every((l) => { const im = l.querySelectorAll('img.glyph'); return im.length === n && [...im].every((i) => i.complete && i.naturalWidth > 0); });
    }, n, { timeout: timeout || 30000 }).then(() => true, () => false);
    const readGlyphs = () => page.evaluate(() => {
      const l = [...document.querySelectorAll('#chat .line')].find((x) => x.textContent.includes('철수'));
      return { text: l.textContent, imgs: [...l.querySelectorAll('img.glyph')].map((i) => { const cs = getComputedStyle(i);
        return { w: i.naturalWidth, h: i.naturalHeight, pw: parseFloat(cs.width), px: parseFloat(cs.height), font: parseFloat(cs.fontSize), draw: cs.imageRendering }; }) };
    });
    const g1 = await glyphLines(3) && await readGlyphs();
    console.log('        그림 글자', JSON.stringify(g1 && g1.imgs));
    const heights = !!g1 && g1.imgs.length === 3 && g1.imgs.every((i, k) => Math.abs(i.px - i.font * [0.95, 0.95, 1.1875][k]) < 0.6);
    check('그림 글자: 채팅 줄에 그림 3개(U+E001·鱗·U+E100)', !!g1 && heights && !g1.text.includes('鱗'));
    // 3.7.0: 원본 한 줄이 화면 두 화소보다 작으면 화면 화소 수에 딱 맞는 그림을 만들어 쓴다 (브라우저가 골라 줄이면 획이 통째로 빠진다).
    // 글자 크기나 화면 배율이 바뀌면 다시 맞추고, 두 배 넘게 커지면 원본의 화소를 그대로 키운다
    const sizesOf = (g) => g.imgs.map((i) => i.w + 'x' + i.h).join();
    const exact = (g, dpr) => g.imgs.every((i) => Math.abs(i.px * dpr - i.h) < 0.05 && Math.abs(i.pw * dpr - i.w) < 0.05 && i.draw === 'auto');
    const resized = async (want) => { for (let i = 0; i < 40; i++) { const g = await readGlyphs(); if (sizesOf(g) === want && g.imgs.every((x) => x.w)) return g; await page.waitForTimeout(100); } return readGlyphs(); };
    const at14 = await resized('10x13,7x13,32x17');
    await papi(page, 'POST', 'settings', { chatSize: 16 });
    const at16 = await resized('11x15,8x15,36x19');
    const zoom = await ctx.newCDPSession(page);
    // 브라우저의 확대처럼: 배율이 커지는 만큼 화면 폭(CSS)이 준다
    const scaleTo = (deviceScaleFactor) => zoom.send('Emulation.setDeviceMetricsOverride', { width: Math.round(1280 / deviceScaleFactor), height: Math.round(800 / deviceScaleFactor), deviceScaleFactor, mobile: false });
    await papi(page, 'POST', 'settings', { chatSize: 14 });
    await resized('10x13,7x13,32x17');
    await scaleTo(1.1);
    const atZoom = await resized('11x15,7x15,35x18');
    await scaleTo(1);
    await papi(page, 'POST', 'settings', { chatSize: 24 });
    const at24 = await resized('6x8,4x8,19x10');
    await papi(page, 'POST', 'settings', SETTINGS_DEFAULTS);
    const back14 = await resized('10x13,7x13,32x17');
    console.log('        맞춘 크기: 14px', sizesOf(at14), '· 16px', sizesOf(at16), '· 14px 110%', sizesOf(atZoom), '· 24px', sizesOf(at24), '· 다시 14px', sizesOf(back14));
    check('그림 글자: 화면 화소 수에 딱 맞는 그림, 글자 크기·배율을 바꾸면 다시', sizesOf(at14) === '10x13,7x13,32x17' && exact(at14, 1) && sizesOf(at16) === '11x15,8x15,36x19' && exact(at16, 1) &&
      sizesOf(atZoom) === '11x15,7x15,35x18' && exact(atZoom, 1.1) && sizesOf(back14) === sizesOf(at14));
    check('그림 글자: 두 배 넘게 커지면 원본 화소 그대로', sizesOf(at24) === '6x8,4x8,19x10' && at24.imgs.every((i, k) => i.draw === 'pixelated' && Math.abs(i.px - i.font * [0.95, 0.95, 1.1875][k]) < 0.1));
    const gold = await page.evaluate(() => {
      const l = [...document.querySelectorAll('#chat .line')].find((x) => x.textContent.includes('철수'));
      const i = l && l.querySelectorAll('img.glyph')[2];
      if (!i) return null;
      const c = document.createElement('canvas'); c.width = i.naturalWidth; c.height = i.naturalHeight;
      const x = c.getContext('2d', { willReadFrequently: true }); x.drawImage(i, 0, 0);
      return Array.from(x.getImageData(Math.floor(c.width / 2), Math.floor(c.height / 2), 1, 1).data);
    });
    console.log('        금색 그림의 가운데 화소', JSON.stringify(gold));
    check('그림 글자: 금색으로 물듦', !!gold && gold.join() === '255,133,0,255');

    // 밝은 화면 (3.8.0 — 사용자 "라이트모드에서 이게 이름이 흰색인경우에 아에 안보여서"): 흰 글자 그림은 보통 흰 글자와 같은 진한 색으로,
    // 색 그림에 흰 글자가 섞인 것은 테두리를 두르고, 색 배지는 그대로. 어둡게에서는 셋 다 예전 그대로.
    // icons.png 를 흰 글자(U+E001)와 금색 + 흰 글자(鱗)로 바꿔 내준다
    const paleIcons = Buffer.from(await page.evaluate(() => {
      const c = document.createElement('canvas'); c.width = 16; c.height = 8;
      const x = c.getContext('2d');
      x.fillStyle = '#fff'; x.fillRect(0, 0, 2, 8); x.fillRect(4, 0, 2, 8); x.fillRect(0, 3, 6, 2); x.fillRect(10, 0, 2, 8);
      x.fillStyle = '#ffb000'; x.fillRect(8, 0, 1, 8);
      return c.toDataURL('image/png').split(',')[1];
    }), 'base64');
    const lp = await ctx.newPage();
    await lp.route('**/api/pack/*/img/*', async (r) => {
      const res = await r.fetch();
      const body = await res.body();
      await r.fulfill({ response: res, body: body.readUInt32BE(16) === 16 ? paleIcons : body }).catch(() => {});
    });
    await lp.goto(page.url());
    await lp.locator('.server', { hasText: '그림 글자' }).click();
    // 그 줄의 그림마다 [불투명한 화소의 색, 테두리가 있는지]
    const inks = async (night) => {
      await papi(page, 'POST', 'settings', { night });
      await lp.waitForFunction((n) => (document.documentElement.dataset.look || '').endsWith('-' + n), night, { timeout: 8000 }).catch(() => {});
      return lp.waitForFunction(() => {
        const l = [...document.querySelectorAll('#chat .line')].find((x) => x.textContent.includes('철수'));
        const im = l ? [...l.querySelectorAll('img.glyph')] : [];
        if (im.length !== 3 || !im.every((i) => i.complete && i.naturalWidth > 0)) return false;
        return im.map((i) => {
          const c = document.createElement('canvas'); c.width = i.naturalWidth; c.height = i.naturalHeight;
          const x = c.getContext('2d', { willReadFrequently: true }); x.drawImage(i, 0, 0);
          const d = x.getImageData(0, 0, c.width, c.height).data;
          const seen = new Set();
          for (let k = 0; k < d.length; k += 4) if (d[k + 3] === 255) seen.add([d[k], d[k + 1], d[k + 2]].join());
          return [[...seen].sort().join(' '), getComputedStyle(i).filter !== 'none'];
        });
      }, null, { timeout: 10000 }).then((h) => h.jsonValue(), () => null);
    };
    const inDark = await inks('dark');
    const inLight = await inks('light');
    await lp.locator('#chat .line', { hasText: '철수' }).first().screenshot({ path: `${S}/shots/glyphs-light.png` }).catch(() => {});
    await papi(page, 'POST', 'settings', SETTINGS_DEFAULTS);
    await lp.close();
    console.log('        어둡게', JSON.stringify(inDark), '· 밝게', JSON.stringify(inLight));
    check('밝게: 흰 글자 그림은 진한 색으로 (보통 흰 글자와 같은 #4A5566)', !!inLight && inLight[0][0] === '74,85,102' && inLight[0][1] === false);
    check('밝게: 색 그림에 흰 글자가 섞인 것은 테두리, 색 배지는 그대로', !!inLight && inLight[1][1] === true && inLight[1][0].includes('255,255,255') && inLight[2][0] === '255,133,0' && inLight[2][1] === false);
    check('어둡게: 그림 글자는 예전 그대로', !!inDark && inDark[0][0] === '255,255,255' && inDark[2][0] === '255,133,0' && inDark.every((g) => g[1] === false));

    // 새로고침: 표·그림은 브라우저 캐시에서 (서버가 1년 immutable 로 내준다)
    const toPack = async () => { await page.waitForSelector('#main:not([hidden])'); await page.waitForSelector('.server');
      await page.locator('.server', { hasText: '그림 글자' }).click(); await page.waitForSelector('#session:not([hidden])'); };
    const errs0 = problems.length;
    await page.reload();
    await toPack();
    const again = await glyphLines(3);
    if (problems.length !== errs0) console.log(JSON.stringify(problems.slice(errs0)));
    check('그림 글자: 새로고침 뒤에도(표·그림을 캐시에서) 그림 3개', again && problems.length === errs0);

    // 그림 파일이 늦게 와도(1.5초) 그 줄을 다시 그린다 — 라우팅을 켜면 브라우저 캐시를 쓰지 않는다
    const slowImg = (r) => setTimeout(() => r.continue().catch(() => {}), 1500);
    await page.route('**/api/pack/*/img/*', slowImg);
    await page.reload();
    await toPack();
    const shownLine = await page.waitForFunction(() => [...document.querySelectorAll('#chat .line')].some((l) => l.textContent.includes('철수')), null, { timeout: 10000 }).then(() => true, () => false);
    const imgs0 = await page.evaluate(() => document.querySelectorAll('#chat img.glyph').length);
    const late = await glyphLines(3, 2500);
    console.log('        늦게 온 그림: 처음', imgs0, '개 → 2.5초 안에 다시 그림', late);
    check('그림 글자: 그림 파일이 늦게 와도 줄이 다시 그려짐', shownLine && imgs0 === 0 && late);

    // 위로 올려 읽는 중에 그림이 생기거나(늦게 온 그림) 사라지거나(설정 끔) 다시 생겨도(설정 켬) 읽던 줄은 제자리 — 그림 글자 줄 4개 사이에 20줄씩
    const sayP = async (msg) => { await page.fill('#input', msg); await page.press('#input', 'Enter'); };
    const glyphCount = () => page.evaluate(() => [...document.querySelectorAll('#chat .line')].filter((l) => l.textContent.includes('철수')).length);
    for (let k = 0; k < 4; k++) {
      const n0 = await glyphCount();
      await sayP('glyph');
      await page.waitForFunction((n0) => [...document.querySelectorAll('#chat .line')].filter((l) => l.textContent.includes('철수')).length > n0, n0, { timeout: 8000 }).catch(() => {});
      await page.evaluate(() => { const l = document.getElementById('chat').lastElementChild; if (l) l.dataset.t5 = '1'; });
      await sayP('flood 20');
      await page.waitForFunction(() => { const l = document.getElementById('chat').lastElementChild; return !!l && !l.dataset.t5 && l.textContent.endsWith('물고기 20'); }, null, { timeout: 8000 }).catch(() => {});
    }
    const glyphRows = await glyphCount();
    await page.reload();
    await toPack();
    await page.waitForFunction((n) => [...document.querySelectorAll('#chat .line')].filter((l) => l.textContent.includes('철수')).length === n, glyphRows, { timeout: 10000 }).catch(() => {});
    // 칸 맨 위에 걸친 줄(번호)과 그 줄이 칸 위에서 떨어진 거리
    const spot = (i) => page.evaluate((i) => {
      const c = document.getElementById('chat');
      const top = c.getBoundingClientRect().top;
      const rows = [...c.children];
      if (i == null) i = rows.findIndex((r) => r.getBoundingClientRect().bottom > top + 1);
      const r = rows[i];
      return r ? { i, off: Math.round(r.getBoundingClientRect().top - top), imgs: c.querySelectorAll('img.glyph').length, below: Math.round(c.scrollHeight - c.scrollTop - c.clientHeight) } : null;
    }, i);
    // 첫 화면이 그려진 뒤에 올린다 — 그 전에는 화면이 채팅 칸의 크기를 아직 몰라서 스크롤을 읽던 자리로 치지 않고 맨 아래로 되돌린다 (사람은 그 전에 스크롤할 수 없다)
    await page.evaluate(() => new Promise((r) => requestAnimationFrame(() => requestAnimationFrame(r))));
    // 그림이 오기 전에 가운데쯤으로 (칸 맨 위 줄의 위가 칸 위보다 7px 위에 걸리게 — 딱 맞으면 잘못 되돌려도 통과할 수 있다)
    await page.evaluate(() => {
      const c = document.getElementById('chat');
      c.scrollTop = Math.round((c.scrollHeight - c.clientHeight) / 2);
      const top = c.getBoundingClientRect().top;
      const r = [...c.children].find((x) => x.getBoundingClientRect().bottom > top + 1);
      if (r) c.scrollTop += r.getBoundingClientRect().top - top + 7;
    });
    await page.waitForTimeout(200);
    const s0 = await spot();
    const arrived = await glyphLines(3, 5000);
    await page.waitForTimeout(300);
    const s1 = await spot(s0 && s0.i);
    const setGlyphs = (on) => page.evaluate(async (on) => {
      const { state } = await import('/state.js');
      const s = state.sessions.get(state.selected);
      const r = await fetch('/api/servers/' + state.selected, { method: 'PUT', headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: JSON.stringify({ ...s.entry, packGlyphs: on }) });
      return r.status;
    }, on);
    const off = await setGlyphs(false);
    const gone = await page.waitForFunction(() => document.querySelectorAll('#chat img.glyph').length === 0, null, { timeout: 5000 }).then(() => true, () => false);
    await page.waitForTimeout(300);
    const s2 = await spot(s0 && s0.i);
    const on = await setGlyphs(true);
    const back = await glyphLines(3, 5000);
    await page.waitForTimeout(300);
    const s3 = await spot(s0 && s0.i);
    await page.unroute('**/api/pack/*/img/*', slowImg);
    // 글자 크기를 바꿔도 (그림 글자를 다시 맞추면서 줄 높이가 바뀜)
    const sizedSpots = [];
    for (const chatSize of [17, 11, 14]) {
      await papi(page, 'POST', 'settings', { chatSize });
      await page.waitForFunction((px) => getComputedStyle(document.getElementById('chat')).fontSize === px, chatSize + 'px', { timeout: 5000 }).catch(() => {});
      await page.waitForTimeout(200);
      sizedSpots.push(await spot(s0 && s0.i));
    }
    console.log('        글자 크기를 바꾼 뒤 읽던 줄', JSON.stringify(sizedSpots));
    const middle = !!s0 && s0.below > 300; // 맨 아래에 있으면 아래 두 항목이 아무것도 보지 못한다
    check('그림 글자: 글자 크기를 바꿔도 읽던 줄 제자리', middle && sizedSpots.every((a) => a && Math.abs(a.off - s3.off) <= 1));
    console.log('        읽던 줄 (번호·거리·그림 수)', JSON.stringify([s0, s1, s2, s3]), off, on, '그림 글자 줄', glyphRows);
    const same = (a) => !!a && !!s0 && Math.abs(a.off - s0.off) <= 3;
    check('그림 글자: 위로 올려 읽는 중 그림이 생기거나 사라져도 읽던 줄 제자리',
      glyphRows >= 5 && middle && s0.imgs === 0 && arrived && same(s1) && off === 200 && gone && same(s2) && on === 200 && back && same(s3));

    // 줄 메뉴 "그림 글자 정보" (3.5.0): 이 줄의 그림 글자가 팩에서 어떻게 읽혔는지 글로, [복사] 하면 같은 글
    await page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
    await page.locator('#chat .line', { hasText: '철수' }).last().click({ button: 'right' });
    const infoItem = await page.waitForSelector('.dialog .line-menu button:has-text("그림 글자 정보")', { timeout: 3000 }).then(() => true, () => false);
    let info = null, copied = null;
    if (infoItem) {
      await page.click('.dialog .line-menu button:has-text("그림 글자 정보")');
      info = await page.waitForSelector('.dialog pre.glyph-info', { timeout: 3000 }).then((h) => h.textContent(), () => null);
      if (info != null) {
        await page.click('.dialog .actions button:has-text("복사")');
        await page.waitForTimeout(300);
        copied = await page.evaluate(() => navigator.clipboard.readText()).catch(() => null);
      }
    }
    if (!(await page.isHidden('#shade'))) { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }); }
    console.log('        그림 글자 정보', JSON.stringify(info), '· 클립보드', JSON.stringify(copied));
    check('줄 메뉴: 그림 글자 정보 — U+E001·U+E100 줄과 복사',
      // 윈도우 클립보드는 줄바꿈을 CRLF 로 돌려준다 (써 넣은 글은 LF 그대로)
      !!info && info.includes('U+E001') && info.includes('그림 6×8 h8') && info.includes('U+E100 server:rank') && copied != null && copied.replace(/\r\n/g, '\n') === info);

    // 상태 칸의 리소스팩 그림 글자 묶음 (앱 상태 탭과 같은 글). 시험 팩의 그림 글자는 5개(기본 글꼴 2 + server:rank 1 + 그 글꼴이 참조한 기본 글꼴 2)·글꼴 2개
    const statusHas = (...xs) => page.waitForFunction((xs) => { const p = document.getElementById('p-status'); return !!p && xs.every((x) => p.textContent.includes(x)); }, xs, { timeout: 8000 }).then(() => true, () => false);
    const statusTail = () => page.evaluate(() => { const p = document.getElementById('p-status'); return p ? p.textContent.slice(-200) : null; });
    const stOn = await statusHas('리소스팩 그림 글자 (칭호·아이콘)', '그림 글자 5개 사용 중', '• 글자 5개 · 글꼴 2개', 'http://127.0.0.1:25580/pack.zip');
    console.log('        상태 칸', JSON.stringify(await statusTail()));
    check('상태 칸: 그림 글자 5개 사용 중 + 팩 주소', stOn);

    // 서버 설정의 "리소스팩 그림 글자(칭호·아이콘) 표시": 끄면 채팅의 그림이 사라지고 상태 칸은 꺼져 있음, 다시 켜면 돌아옴 (설정 창은 지금 값을 보여 줌)
    const glyphBox = '.dialog label.check:has-text("리소스팩 그림 글자(칭호·아이콘) 표시") input';
    const editGlyphs = async (want) => {
      await page.click('#btn-edit');
      const shown = await page.waitForSelector(glyphBox, { timeout: 3000 }).then(() => true, () => false);
      const was = shown ? await page.isChecked(glyphBox) : null;
      if (shown) { await page.setChecked(glyphBox, want); await page.click('.dialog .actions .primary'); }
      else await page.keyboard.press('Escape');
      await page.waitForSelector('#shade', { state: 'hidden' });
      return was;
    };
    const was1 = await editGlyphs(false);
    const offShown = await page.waitForFunction(() => document.querySelectorAll('#chat img.glyph').length === 0, null, { timeout: 8000 }).then(() => true, () => false)
      && await statusHas('꺼져 있음 (서버 설정에서 켤 수 있습니다)', '• 꺼짐');
    const was2 = await editGlyphs(true);
    const onAgain = await glyphLines(3, 8000) && await statusHas('그림 글자 5개 사용 중');
    console.log('        설정 창의 그림 글자 칸', was1, '→', was2, '· 끔', offShown, '· 다시 켬', onAgain);
    check('서버 설정: 그림 글자 끄기 → 채팅의 그림이 사라지고 상태 칸 꺼져 있음, 다시 켜면 돌아옴', was1 === true && offShown && was2 === false && onAgain);

    await page.click('#btn-toggle');
    await page.click('.dialog .actions .primary');
    await page.waitForFunction(() => document.getElementById('btn-toggle').textContent === '시작', null, { timeout: 10000 });
    await page.click('#btn-edit');
    await page.click('.dialog .actions .danger');
    await page.click('.dialog .actions .danger');
    await page.waitForFunction(() => document.querySelectorAll('.server').length === 1);
    await page.click('.server');
    await page.waitForSelector('#session:not([hidden])');
    const stayLines = await page.waitForFunction(() => [...document.querySelectorAll('#chat .line')].some((e) => e.textContent.includes('반가워요')), null, { timeout: 8000 }).then(() => true, () => false);
    check('그림 글자 꺼진 서버(stay)는 예전처럼 글자만', stayLines && (await page.locator('#chat img.glyph').count()) === 0);
    // stay 장면은 닿지 않는 팩 주소(127.0.0.1:9)를 보낸다 → 상태 칸에 불러오지 못함·실패와 그 주소
    const stayFail = await statusHas('불러오지 못함', '• 실패: ', 'http://127.0.0.1:9/pack.zip');
    if (!stayFail) console.log('        stay 상태 칸', JSON.stringify(await statusTail()));
    check('stay 서버 상태 칸: 리소스팩 실패 글(127.0.0.1:9)', stayFail);
  }

  // ---------- NPC (3.14.0, 사용자 요청 "npc 상호작용 ( 우클릭 )을 문 상호작용버튼이랑 번갈아가며 … 위치에 따라, 보는 방향에 따라", "npc 위치도 플레이어 위치마냥 뜨게"):
  // 지도에 주황 네모와 이름, 단추 하나가 누를 것에 따라 바뀐다. 시험 MC 서버 `node server.js 1.21.4 <NPC_PORT> npc` — 처음 자리 (8.5, 64, 8.5), 북쪽을 봄
  if (NPC_PORT) {
    await page.click('#btn-add');
    await page.waitForSelector('.dialog input');
    const nf = page.locator('.dialog input:not([type=checkbox])');
    await nf.nth(0).fill('NPC 서버');
    await nf.nth(1).fill('127.0.0.1:' + NPC_PORT);
    await page.locator('.dialog input[type=checkbox]').nth(2).uncheck(); // 들어가면 한두 걸음 걷기 끔
    await page.click('.dialog .actions .primary');
    await page.waitForFunction(() => document.getElementById('s-name').textContent === 'NPC 서버', null, { timeout: 8000 });
    const npcSid = await page.evaluate(async () => (await import('/state.js')).state.selected);
    await page.click('#btn-toggle');
    const chatCount = (re) => page.evaluate((re) => [...document.querySelectorAll('#chat .line')].filter((l) => new RegExp(re).test(l.textContent)).length, re);
    const chatMore = (re, n, timeout = 5000) => page.waitForFunction(([re, n]) => [...document.querySelectorAll('#chat .line')].filter((l) => new RegExp(re).test(l.textContent)).length >= n, [re, n], { timeout }).then(() => true, () => false);
    /** 장면의 채팅 명령을 보내고 답 줄(명령 이름의 대문자)까지 */
    const scene = async (line) => {
      const re = line.split(' ')[0].toUpperCase() + '$', n = await chatCount(re);
      await papi(page, 'POST', `servers/${npcSid}/chat`, { text: line });
      if (!await chatMore(re, n + 1)) console.log('        장면의 답이 없음: ' + line);
    };
    const button = (text, off = false, timeout = 4000) => page.waitForFunction(([text, off]) => { const b = document.getElementById('btn-door'); return b.textContent === text && b.disabled === off; }, [text, off], { timeout }).then(() => true, () => false);
    const toasted = (text) => page.waitForFunction((text) => { const e = document.getElementById('toast'); return !e.hidden && e.textContent === text; }, text, { timeout: 6000 }).then(() => true, () => false);
    await chatMore('READY$', 1, 30000);
    await page.waitForFunction(() => document.getElementById('pos').textContent.startsWith('X '), null, { timeout: 20000 });
    for (let i = 0; i < 4 && await page.evaluate(() => Number(localStorage.getItem('jamsu_map_cell') || 6)) < 10; i++) await page.click('#map-in'); // 한 칸 = 10px
    await page.evaluate(() => { document.activeElement.blur();
      const P = CanvasRenderingContext2D.prototype, text = P.fillText; window.__names = []; P.fillText = function (s, ...a) { window.__names.push(s + ' ' + this.fillStyle); return text.call(this, s, ...a); }; });
    // 블록 좌표 (x, z) 둘레 17×13 화소(위쪽은 이름 글자라 뺌): 주황 화소의 수와 그것이 차지한 폭·높이, 흰 화소, 강조색 화소. 가장자리는 섞인 색이라 세지 않는다
    const mark = (x, z) => page.evaluate(async ([x, z]) => {
      const p = (await import('/map.js')).shownPos();
      const c = document.getElementById('map'), cell = Number(localStorage.getItem('jamsu_map_cell')), dpr = c.width / c.clientWidth;
      const copy = document.createElement('canvas'); copy.width = c.width; copy.height = c.height;
      const g = copy.getContext('2d', { willReadFrequently: true }); g.drawImage(c, 0, 0);
      const cx = Math.round((c.clientWidth / 2 + (x - p.x) * cell) * dpr), cy = Math.round((c.clientHeight / 2 + (z - p.z) * cell) * dpr);
      const d = g.getImageData(cx - 8, cy - 4, 17, 13).data;
      const accent = parseInt(getComputedStyle(document.documentElement).getPropertyValue('--accent').trim().slice(1), 16);
      const xs = [], ys = [], r = { orange: 0, w: 0, h: 0, white: 0, accent: 0 };
      for (let i = 0; i < 17 * 13; i++) {
        const v = (d[i * 4] << 16) | (d[i * 4 + 1] << 8) | d[i * 4 + 2];
        if (v === 0xFF922B) { r.orange++; xs.push(i % 17); ys.push(Math.floor(i / 17)); } else if (v === 0xFFFFFF) r.white++; else if (v === accent) r.accent++;
      }
      if (r.orange) { r.w = Math.max(...xs) - Math.min(...xs) + 1; r.h = Math.max(...ys) - Math.min(...ys) + 1; }
      return r;
    }, [x, z]);
    const markIs = async (x, z, ok, timeout = 4000) => { let m = null; for (const end = Date.now() + timeout; ;) { m = await mark(x, z); if (ok(m) || Date.now() > end) return m; await page.waitForTimeout(100); } };
    const isSquare = (m) => m.orange === m.w * m.h && m.w >= 6 && m.h >= 6; // 동그라미면 귀퉁이가 비어 폭×높이보다 적다

    const idle = await button('문 · NPC (F)', true);
    const keys = (await page.textContent('#p-move .keys-only')).replace(/\u00a0/g, ' ').replace(/\u2060/g, '');
    console.log('        누를 것이 없을 때', JSON.stringify(await page.textContent('#btn-door')), '·', keys);
    check('NPC 단추: 누를 것이 없으면 흐린 [문 · NPC], 키 안내도 F 문·NPC', idle && keys.includes('F 문·NPC'));

    await scene('put villager 101 10 64 6.5 상점');
    await scene('put villager 102 13.5 64 2.5 멀리');
    const npcShown = await button('NPC 누르기 (F)');
    const far = await markIs(13.5, 2.5, (m) => m.orange > 0), close = await markIs(10, 6.5, (m) => m.accent > 0);
    const names = await page.evaluate(() => window.__names);
    await page.screenshot({ path: S + '/shots/31-npc.png' });
    console.log('        지도의 NPC', JSON.stringify({ far, close }), '·', names.filter((n) => n.endsWith('#ff922b')).join(), '·', (await page.textContent('#pos')).split('\n')[1]);
    check('지도: NPC 는 주황 네모와 이름(사람은 파란 동그라미), "주변 N명" 에는 안 셈', isSquare(far) && far.white > 20 && names.includes('멀리 #ff922b') && names.includes('상점 #ff922b') && (await page.textContent('#pos')).includes('주변 0명'));
    check('지도: 손이 닿아 누를 것만 바깥에 강조색 테두리, 단추는 [NPC 누르기]', npcShown && isSquare(close) && close.white > 20 && close.accent > 20 && far.accent === 0);

    // 누르기: 단추와 F. 서버는 눈에서 고개 방향으로 곧게 본 것이 그 NPC 일 때만 ok 를 적는다
    const bodies = [];
    const onNpcReq = (r) => { if (r.method() === 'POST' && r.url().endsWith('/npc')) bodies.push(JSON.parse(r.postData() || '{}')); };
    page.on('request', onNpcReq);
    await page.click('#btn-door');
    const told = await toasted('상점 — 눌렀습니다');
    const pressed = await chatMore('USE 101 0 false$', 1);
    await page.waitForTimeout(400); // 누른 뒤 0.2초는 받지 않는다
    await page.evaluate(() => document.activeElement.blur());
    await page.keyboard.press('f');
    const again = await chatMore('USE 101 0 false$', 2);
    await page.waitForTimeout(700);
    const counts = [await chatCount('AT 101 .* ok$'), await chatCount('AT 101 '), await chatCount('USE 101 ')];
    console.log('        누름', told, pressed, again, '· AT(바로 봄)·AT·USE', counts.join(), '· 보낸 것', JSON.stringify(bodies));
    check('NPC 누르기: 단추·F 마다 바라보고 한 번씩, "<이름> — 눌렀습니다"', told && pressed && again && counts.join() === '2,2,2' && bodies.length === 2 && bodies.every((b) => b.id === 101 && b.run === undefined));

    // 문과 번갈아: 북쪽 앞에 문, 남쪽 뒤에 NPC — 바라보는 쪽의 것
    await scene('gone 101');
    await scene('gone 102');
    await scene('block 8 64 6 4688;8 65 6 4680'); // 닫힌 참나무 문
    await scene('put villager 103 8.5 64 11.5 남쪽 상인');
    const door1 = await button('문 열기 (F)');
    const south = await markIs(8.5, 11.5, (m) => m.orange > 0), ahead = await markIs(8.5, 6.5, (m) => m.accent > 0);
    await page.waitForTimeout(1100); // 가만히 있으면 1초마다 다시 본다
    const door2 = await button('문 열기 (F)', false, 100);
    await page.keyboard.down('s');
    await page.waitForTimeout(250);
    await page.keyboard.up('s');
    const npc1 = await button('NPC 누르기 (F)');
    await page.waitForTimeout(700); // 다 미끄러진 뒤
    const south2 = await markIs(8.5, 11.5, (m) => m.accent > 0), behind = await mark(8.5, 6.5);
    const both = await page.evaluate(async () => { const { state } = await import('/state.js'); const s = state.sessions.get(state.selected); return { door: s.door, npc: s.npc }; });
    console.log('        북쪽을 봄', door1, door2, JSON.stringify({ south, ahead }), '→ 남쪽을 봄', npc1, JSON.stringify({ south2, behind, both }));
    check('문과 NPC 가 함께 닿으면 바라보는 쪽: 단추 글과 지도의 테두리가 함께 바뀜', door1 && door2 && south.accent === 0 && ahead.accent > 20 && npc1 && south2.accent > 20 && behind.accent === 0);
    check('NPC 가 먼저여도 문 소식은 예전 그대로 (새로고침하지 않은 예전 화면은 문을 계속 쓴다)', both.door === 'open' && !!both.npc && both.npc.id === 103 && both.npc.n === '남쪽 상인');

    // NPC 가 연 메뉴는 알림 줄만이 아니라 창으로 (두 번 눌러도 — 둘째 것은 "누르는 중"이라고 거절된다). 누르지 않았는데 열린 메뉴는 예전처럼 알림 줄만
    await scene('onuse menu');
    await page.keyboard.press('f');
    await page.keyboard.press('f');
    const shop = await page.waitForFunction(() => document.getElementById('shade').hidden === false && document.querySelector('#dialog h2').textContent === '상점', null, { timeout: 5000 }).then(() => true, () => false);
    if (shop) await page.locator('.dialog .actions button', { hasText: '메뉴 닫기' }).click();
    else await papi(page, 'POST', `servers/${npcSid}/menu/close`, {});
    const shut = await chatMore('CLOSE 7$', 1);
    await page.waitForFunction(() => document.getElementById('s-menu').hidden, null, { timeout: 5000 }).catch(() => {});
    await page.evaluate(() => document.activeElement.blur());
    await scene('menu');
    const notice = await page.waitForFunction(() => !document.getElementById('s-menu').hidden, null, { timeout: 5000 }).then(() => true, () => false);
    await page.waitForTimeout(300);
    const quiet = await page.isHidden('#shade');
    await page.keyboard.press('f');
    const menuOpen = await toasted('서버 메뉴가 열려 있어 누를 수 없습니다');
    await papi(page, 'POST', `servers/${npcSid}/menu/close`, {});
    await page.waitForFunction(() => document.getElementById('s-menu').hidden, null, { timeout: 5000 }).catch(() => {});
    console.log('        NPC 가 연 메뉴', shop, shut, '· 그냥 열린 메뉴', notice, quiet, '· 메뉴가 열린 채 누름', menuOpen);
    check('NPC 를 눌러 열린 메뉴는 바로 창으로, 그냥 열린 메뉴는 알림 줄만', shop && shut && notice && quiet);
    check('서버 메뉴가 열려 있으면 누르지 않고 알림', menuOpen);

    // 걷는 도중 누르면 누른 순간의 차례를 붙인다 (노트북이 그 자리까지 걸은 뒤에 누르게)
    await scene('tp 8.5 64 8.5 0'); // 남쪽을 보고
    await button('NPC 누르기 (F)');
    bodies.length = 0;
    await page.keyboard.down('s');
    await page.waitForTimeout(150);
    await page.keyboard.press('f');
    await page.waitForTimeout(100);
    await page.keyboard.up('s');
    await page.waitForTimeout(900);
    console.log('        걷는 도중 보낸 것', JSON.stringify(bodies));
    check('걷는 도중 누르면 누른 차례(run·tick)도 보냄', bodies.length === 1 && bodies[0].id === 103 && Number.isInteger(bodies[0].tick) && !!bodies[0].run);

    // 못 누른 까닭. 누르지 못했으면 그 뒤에 열린 메뉴를 창으로 띄우지 않는다
    const said = [];
    for (const [result, text] of [['NO_NPC', '손이 닿는 곳에 NPC가 없습니다'], ['MOVED', 'NPC가 움직여서 누르지 못했습니다'], ['NO_ANSWER', '서버가 답하지 않았습니다'], ['NOT_READY', '아직 주변 정보를 받는 중입니다']]) {
      const mock = (route) => route.fulfill({ status: 200, contentType: 'application/json', body: JSON.stringify({ ok: true, result }) });
      await page.route('**/api/servers/*/npc', mock);
      await page.keyboard.press('f');
      said.push(await toasted(text));
      await page.unroute('**/api/servers/*/npc', mock);
    }
    await scene('menu');
    await page.waitForFunction(() => !document.getElementById('s-menu').hidden, null, { timeout: 5000 }).catch(() => {});
    await page.waitForTimeout(300);
    const noPop = await page.isHidden('#shade') && await page.isVisible('#s-menu');
    await papi(page, 'POST', `servers/${npcSid}/menu/close`, {});
    console.log('        못 누른 까닭', said.join(), '· 그 뒤의 메뉴는 알림 줄만', noPop);
    check('못 누르면 까닭을 알리고, 그 뒤에 열린 메뉴는 창으로 띄우지 않음', said.every(Boolean) && noPop);

    // 월드를 옮긴 직후: 지도 답이 아직 옛 월드의 것이어도 옛 NPC 는 바로 사라진다 (같은 자리에 선 새 월드에서 옛 상점을 누르러 가지 않게)
    await scene('tp 8.5 64 8.5');
    const before = await markIs(8.5, 11.5, (m) => m.orange > 0);
    const hold = (route) => route.abort();
    await page.route('**/api/servers/*/map', hold);
    await scene('world nether');
    await page.waitForFunction(() => document.getElementById('pos').textContent.includes('nether'), null, { timeout: 5000 }).catch(() => {});
    await page.waitForTimeout(200);
    const after = await mark(8.5, 11.5), moved = await page.textContent('#pos');
    await page.unroute('**/api/servers/*/map', hold);
    const errs = problems.length; // 일부러 끊은 지도 요청은 브라우저가 오류로 적는다
    for (let i = problems.length - 1; i >= 0; i--) if (/ERR_FAILED/.test(problems[i])) problems.splice(i, 1);
    console.log('        월드를 옮김', JSON.stringify({ before, after }), JSON.stringify(moved), '· 걸러 낸 오류', errs - problems.length);
    check('월드를 옮기면 새 지도를 받기 전에도 옛 NPC 를 안 그림', before.orange > 0 && moved.includes('nether') && after.orange === 0);
    const gone = await button('문 · NPC (F)', true);
    check('월드를 옮기면 단추도 흐린 [문 · NPC]', gone);

    page.off('request', onNpcReq);
    await page.click('#btn-toggle');
    await page.click('.dialog .actions .primary');
    await page.waitForFunction(() => document.getElementById('btn-toggle').textContent === '시작', null, { timeout: 10000 });
    await page.click('#btn-edit');
    await page.click('.dialog .actions .danger');
    await page.click('.dialog .actions .danger');
    await page.waitForFunction(() => document.querySelectorAll('.server').length === 1);
    await page.click('.server');
    await page.waitForSelector('#session:not([hidden])');
  }

  // ---------- 채팅 (3.3.0): "나: …" 줄·비밀번호 명령어·누르는 채팅·1만 줄과 읽던 자리·다시 연결 (찾기는 브라우저의 Ctrl+F — 사용자 결정)
  const say = async (msg) => { await page.fill('#input', msg); await page.press('#input', 'Enter'); };
  const lineWith = (txt) => page.waitForFunction((x) => [...document.querySelectorAll('#chat .line')].some((e) => e.textContent.includes(x)), txt, { timeout: 8000 }).then(() => true, () => false);
  // 맨 끝 줄이 txt 로 끝날 때까지 (notMarked = 표시해 둔 줄이 아닌 새 줄이어야 함)
  const waitLast = (txt, notMarked) => page.waitForFunction(([x, nm]) => { const l = document.getElementById('chat').lastElementChild; return !!l && l.textContent.endsWith(x) && !(nm && l.dataset.t3); },
    [txt, !!notMarked], { timeout: 60000 }).then(() => true, () => false);
  // 표시해 둔 줄(data-keep)의 위치 = 채팅 칸 위에서부터 px
  const keepTop = () => page.evaluate(() => { const c = document.getElementById('chat'); const m = c.querySelector('[data-keep]'); return m ? Math.round(m.getBoundingClientRect().top - c.getBoundingClientRect().top) : null; });
  const near2 = (a, b) => a !== null && b !== null && Math.abs(a - b) <= 2;

  // 일반 채팅은 '나: …' 줄을 남기지 않는다 — 서버가 돌려준 줄로 보인다 (3.9.6. 시험 서버 stay 는 돌려주지 않음). 명령어만 남긴다
  await say('안녕하세요');
  await page.waitForTimeout(1000);
  check("보낸 일반 채팅은 '나: …' 줄 없음", !(await page.evaluate(() => document.getElementById('chat').textContent.includes('나: 안녕하세요'))));
  await say('/login secret123');
  const masked = await lineWith('나: /login ****');
  const leaked = await page.evaluate(() => document.getElementById('chat').textContent.includes('secret123'));
  await page.focus('#input');
  await page.press('#input', 'ArrowUp');
  const recalled = await page.inputValue('#input');
  await page.fill('#input', '');
  console.log('        ↑ 로 불러온 글', JSON.stringify(recalled));
  check('비밀번호 명령어는 가려 보이고 입력 기록에 안 남음', masked && !leaked && recalled === '안녕하세요');

  // 누르는 채팅: "/" 로 시작하지 않는 run_command 는 보내지 않고 입력칸에 (내 이름으로 채팅이 나가지 않게), "/" 명령은 확인 뒤 보내기
  await say('click2');
  const putBtn = page.locator('#chat .click', { hasText: '[넣기]' }).last();
  const gotClick2 = await putBtn.waitFor({ timeout: 8000 }).then(() => true, () => false);
  if (gotClick2) await putBtn.click();
  await page.waitForTimeout(200);
  const putDialog = !(await page.isHidden('#shade'));
  const putOk = gotClick2 && !putDialog && (await page.inputValue('#input')) === 'hello there';
  if (putDialog) { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }); }
  await page.fill('#input', '');
  if (gotClick2) await page.locator('#chat .click', { hasText: '[실행]' }).last().click();
  const runDialog = gotClick2 && await page.waitForSelector('.dialog', { timeout: 3000 }).then(async () => (await page.textContent('.dialog')).includes('/tpaccept'), () => false);
  if (runDialog) { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }); }
  check('누르는 채팅: 슬래시 없는 명령은 입력칸으로', putOk && runDialog);
  // 밑줄은 인터넷 주소에만 (3.7.0, 앱과 같음). 나머지 누르는 글은 손가락 커서, 마우스를 올린 동안만 밑줄
  await say('say 영희 https://example.com/a 보세요');
  const linked = await lineWith('https://example.com/a');
  const linkLook = (text) => page.locator('#chat .click', { hasText: text }).last().evaluate((e) => { const cs = getComputedStyle(e); return cs.textDecorationLine + ' ' + cs.cursor; });
  await page.mouse.move(2, 2);
  const looks = linked && gotClick2 ? [await linkLook('https://example.com/a'), await linkLook('[실행]')] : [];
  await page.locator('#chat .click', { hasText: '[실행]' }).last().hover();
  const hovered = gotClick2 && await linkLook('[실행]');
  await page.mouse.move(2, 2);
  console.log('        → 주소·명령', JSON.stringify(looks), '· 명령에 마우스를 올림', hovered);
  check('밑줄은 인터넷 주소에만, 나머지 누르는 글은 올렸을 때만', looks.join() === 'underline pointer,none pointer' && hovered === 'underline pointer');

  // 브라우저에 1만 줄까지 (서버가 다시 보내 주는 것은 1,500줄)
  await say('flood 5000');
  const f1 = await waitLast('물고기 5000');
  await page.evaluate(() => { const l = document.getElementById('chat').lastElementChild; if (l) l.dataset.t3 = '1'; });
  await say('flood 5000');
  const f2 = await waitLast('물고기 5000', true);
  await say('flood 100');
  const f3 = await waitLast('물고기 100');
  const nLines = await page.locator('#chat .line').count();
  console.log('        채팅 줄', nLines, f1, f2, f3);
  check('1,500줄 넘게 남김·1만 줄까지', f1 && f2 && f3 && nLines === 10000);

  // 가운데로 올려 두고 200줄 더 → 앞의 200줄이 빠져도 보던 줄은 제자리
  // 가운데 줄의 위가 칸 위보다 7px 위에 걸리게 (줄 위에 딱 맞으면 위치를 잘못 되돌려도 통과할 수 있다)
  await page.evaluate(() => {
    const c = document.getElementById('chat');
    const m = c.children[Math.floor(c.children.length / 2)];
    c.scrollTop += m.getBoundingClientRect().top - c.getBoundingClientRect().top + 7;
    m.dataset.keep = '1';
  });
  await page.waitForTimeout(300);
  const keep0 = await keepTop();
  await say('flood 200');
  const f4 = await waitLast('물고기 200');
  await page.waitForTimeout(300);
  const keep1 = await keepTop();
  console.log('        보던 줄', keep0, '→', keep1);
  check('1만 줄이 차서 앞이 빠져도 보던 줄은 제자리', f4 && near2(keep0, -7) && near2(keep0, keep1));

  // 화면 모양이 바뀌어도(760px) 읽던 줄 그대로 — 맨 아래로 가지 않는다
  await page.setViewportSize({ width: 700, height: 800 });
  await page.waitForTimeout(400);
  const chatNarrow = await page.isVisible('#p-chat');
  const keepNarrow = chatNarrow ? await keepTop() : keep1;
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.waitForTimeout(400);
  const keepWide = await keepTop();
  console.log('        화면 모양', keep1, chatNarrow ? keepNarrow : '(좁은 화면은 다른 탭)', keepWide);
  check('화면 모양이 바뀌어도(760px) 읽던 줄 그대로', near2(keepNarrow, keep1) && near2(keepWide, keep1));

  // 다시 연결돼도 채팅을 다시 그리지 않는다 — 실시간 연결을 새로 열어 hello 가 다시 와도 같은 줄(요소)·같은 스크롤 자리.
  // 브라우저의 setOffline 은 이미 열린 실시간 연결을 끊지 않아서(해 보니 끊기지 않음), 화면이 연결이 닫혔을 때 쓰는 startStream 을 직접 부른다.
  // hello 를 받으면 화면이 서버 버전을 다시 묻는다(GET info) — 그것으로 hello 가 왔는지 안다
  const scroll0 = await page.$eval('#chat', (c) => c.scrollTop);
  const helloAgain = page.waitForRequest((r) => r.url().endsWith('/api/info'), { timeout: 10000 }).then(() => true, () => false);
  await page.evaluate(async () => (await import('/session.js')).startStream());
  const reHello = await helloAgain;
  await page.waitForTimeout(1000);
  const sameLine = await page.evaluate(() => !!document.querySelector('#chat [data-keep]'));
  const scroll1 = await page.$eval('#chat', (c) => c.scrollTop);
  console.log('        다시 연결', reHello, sameLine, scroll0, '→', scroll1);
  check('다시 연결돼도 채팅을 다시 그리지 않음', reHello && sameLine && Math.abs(scroll1 - scroll0) <= 2);

  // 맨 아래였으면 창 크기를 바꿔도 맨 아래, 새 줄도 따라감 (3.2.0 검토에서 미룬 것)
  await page.evaluate(() => { const c = document.getElementById('chat'); c.scrollTop = c.scrollHeight; });
  await page.waitForTimeout(200);
  await page.setViewportSize({ width: 1000, height: 700 });
  await page.waitForTimeout(400);
  const gap = () => page.$eval('#chat', (c) => Math.round(c.scrollHeight - c.scrollTop - c.clientHeight));
  const gap0 = await gap();
  await say('flood 5');
  const f5 = await waitLast('물고기 5');
  await page.waitForTimeout(300);
  const gap1 = await gap();
  await page.setViewportSize({ width: 1280, height: 800 });
  await page.waitForTimeout(300);
  console.log('        맨 아래와의 거리', gap0, gap1);
  check('창 크기를 바꿔도 맨 아래를 따라감', gap0 < 2 && f5 && gap1 < 2);

  // ---------- 줄 메뉴·신고·차단 (3.3.0). stay 장면의 접속자는 Notch·Jamsu_Kim, "say 이름 글" 이 "<이름> 글" 줄을 보낸다
  const lineEl = (txt) => page.locator('#chat .line', { hasText: txt }).last();
  const menuItems = () => page.waitForSelector('.dialog .line-menu', { timeout: 3000 }).then(() => page.$$eval('.dialog .line-menu button', (bs) => bs.map((b) => b.textContent)), () => []);
  const closeDialog = async () => { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }); };
  const chatHas = (txt) => page.evaluate((x) => document.getElementById('chat').textContent.includes(x), txt);
  const gone = (txt) => page.waitForFunction((x) => !document.getElementById('chat').textContent.includes(x), txt, { timeout: 5000 }).then(() => true, () => false);
  // 신고는 메일 앱을 연다(mailto:) — 브라우저 시험에서는 여는 대신 주소만 잡아 둔다 (지금 문서와 새로고침 뒤 문서 둘 다)
  const mailHook = () => {
    const open = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () { if (String(this.href).startsWith('mailto:')) { window.__mailto = this.href; return; } return open.call(this); };
  };
  await page.addInitScript(mailHook);
  await page.evaluate(mailHook);

  await say('say Notch 안녕');
  const gotNotch = await lineWith('<Notch> 안녕');
  await lineEl('<Notch> 안녕').click({ button: 'right' });
  const chatMenu = await menuItems();
  if (chatMenu.length) await closeDialog();
  // 안내 줄 = 보낸 명령어 (일반 채팅은 3.9.6 부터 '나: …' 줄을 남기지 않음. 시험 서버는 명령어를 무시)
  await say('/me 안내 줄');
  await lineWith('나: /me 안내 줄');
  await lineEl('나: /me 안내 줄').click({ button: 'right' });
  const sysMenu = await menuItems();
  if (sysMenu.length) await closeDialog();
  console.log('        줄 메뉴', JSON.stringify(chatMenu), JSON.stringify(sysMenu));
  check('줄 메뉴: 채팅 줄은 복사·신고·숨기기·쓴 사람 차단·그림 글자 정보, 안내 줄은 복사·숨기기·그림 글자 정보', gotNotch &&
    JSON.stringify(chatMenu) === JSON.stringify(['복사', '이 채팅 신고', '이 채팅 숨기기', '쓴 사람 차단', '그림 글자 정보']) && JSON.stringify(sysMenu) === JSON.stringify(['복사', '이 채팅 숨기기', '그림 글자 정보']));

  const countBefore = await page.locator('#chat .line').count();
  await lineEl('<Notch> 안녕').click({ button: 'right' });
  if ((await menuItems()).length) await page.click('.dialog .line-menu button:has-text("이 채팅 숨기기")');
  const hidden1 = await gone('<Notch> 안녕');
  const countAfter = await page.locator('#chat .line').count();
  check('숨기기는 그 줄만', hidden1 && (await chatHas('나: /me 안내 줄')) && countAfter === countBefore - 1);

  // 신고: 사유 4개·"이 사용자도 차단" 기본 켜짐 → 끄고 보내기 → mailto 주소·제목·본문, 그 뒤 "메일 창이 열리지 않았으면" 창
  await say('say Notch 안녕');
  await lineWith('<Notch> 안녕');
  await lineEl('<Notch> 안녕').click({ button: 'right' });
  if ((await menuItems()).length) await page.click('.dialog .line-menu button:has-text("이 채팅 신고")');
  const reportOpen = await page.waitForSelector('.dialog input[type=radio]', { timeout: 3000 }).then(() => true, () => false);
  const reasonCount = await page.locator('.dialog input[type=radio]').count();
  const alsoBlock = page.locator('.dialog input[type=checkbox]');
  const blockDefault = reportOpen && (await alsoBlock.count()) === 1 && (await alsoBlock.isChecked());
  if (reportOpen) { if (await alsoBlock.count()) await alsoBlock.uncheck(); await page.click('.dialog .actions .primary'); }
  const mail = await page.waitForFunction(() => window.__mailto || null, null, { timeout: 3000 }).then((h) => h.jsonValue(), () => null);
  const mu = mail ? new URL(mail) : null;
  const subject = mu ? mu.searchParams.get('subject') || '' : '';
  const body = mu ? mu.searchParams.get('body') || '' : '';
  const copyBox = await page.waitForFunction(() => { const d = document.getElementById('dialog'); return !document.getElementById('shade').hidden && d.textContent.includes('메일 창이 열리지 않았으면') &&
    [...d.querySelectorAll('button')].some((b) => b.textContent === '복사'); }, null, { timeout: 3000 }).then(() => true, () => false);
  if (copyBox) await closeDialog();
  console.log('        신고 메일', mail ? mail.slice(0, 60) : null, '·', JSON.stringify(subject), '·', JSON.stringify(body.split('\n')));
  check('신고 메일: 사유 4개·차단 기본 켜짐, 주소·제목·본문, 열리지 않았을 때의 복사 창', reasonCount === 4 && blockDefault && !!mail && mail.startsWith('mailto:jamsucraft@naver.com?subject=') &&
    subject.includes('[잠수크래프트 신고] Notch') && body.includes('신고 대상 닉네임: Notch') && body.includes('UUID: 069a79f4-44e9-4726-a5be-fca90e38aaf5') &&
    body.includes('채팅 내용: <Notch> 안녕') && body.includes('웹 버전: v') && copyBox);

  // 쓴 사람 차단 → 그 사람의 줄이 모두 사라지고, 새 줄은 서버가 거른다, 접속자 줄에는 [해제]
  await say('say Notch 또');
  await lineWith('<Notch> 또');
  await lineEl('<Notch> 또').click({ button: 'right' });
  if ((await menuItems()).length) await page.click('.dialog .line-menu button:has-text("쓴 사람 차단")');
  const askBlock = await page.waitForFunction(() => document.getElementById('dialog').textContent.includes('Notch') && !!document.querySelector('.dialog .actions .primary'), null, { timeout: 3000 }).then(() => true, () => false);
  if (askBlock) await page.click('.dialog .actions .primary');
  const allGone = await gone('<Notch>');
  await say('say Notch 또또');
  await page.waitForFunction(() => document.getElementById('input').value === ''); // 보내짐
  await page.waitForTimeout(1200);
  const filtered = !(await chatHas('<Notch> 또또'));
  await page.click('[data-side=players]');
  await page.locator('#p-players .fold-head', { hasText: 'Notch' }).click().catch(() => {});
  const notchBtns = await page.locator('#p-players .player', { hasText: 'Notch' }).locator('.fold-body button').allInnerTexts();
  console.log('        차단 뒤 Notch 줄의 버튼', JSON.stringify(notchBtns));
  check('쓴 사람 차단: 그 사람 줄이 모두 사라지고 새 줄은 서버가 거름, 접속자 줄에 해제', askBlock && allGone && filtered && notchBtns.includes('해제'));

  // 계정 창의 "차단한 사용자" 에서 해제 → 다시 보인다
  await page.click('#btn-account');
  const listed = await page.waitForSelector('.dialog .block-row', { timeout: 5000 }).then(async () => (await page.textContent('.dialog .blocks')).includes('Notch'), () => false);
  if (listed) await page.locator('.dialog .block-row', { hasText: 'Notch' }).locator('button').click();
  const unlisted = await page.waitForFunction(() => !document.querySelector('.dialog .block-row'), null, { timeout: 5000 }).then(() => true, () => false);
  await closeDialog();
  await say('say Notch 다시');
  check('계정 창에서 해제하면 다시 보임', listed && unlisted && (await lineWith('<Notch> 다시')));

  // 쓴 사람을 접속자에서 못 찾으면 닉네임을 적어 차단
  await say('say Ghost 하이');
  await lineWith('<Ghost> 하이');
  await lineEl('<Ghost> 하이').click({ button: 'right' });
  if ((await menuItems()).length) await page.click('.dialog .line-menu button:has-text("쓴 사람 차단")');
  const nameBox = await page.waitForSelector('.dialog input:not([type=checkbox]):not([type=radio])', { timeout: 3000 }).then(() => true, () => false);
  if (nameBox) { await page.fill('.dialog input:not([type=checkbox]):not([type=radio])', 'Ghost'); await page.click('.dialog .actions .primary'); }
  const ghostGone = await gone('<Ghost> 하이');
  await say('say Ghost 하이2');
  await page.waitForFunction(() => document.getElementById('input').value === ''); // 보내짐
  await page.waitForTimeout(1200);
  check('쓴 사람을 못 찾으면 닉네임을 적어 차단', nameBox && ghostGone && !(await chatHas('<Ghost> 하이2')));

  // 접속자 줄을 누르면 [차단]·[신고] (내 줄은 빼고 — 이 장면의 목록에는 내 이름이 없다). 한 번에 한 줄만 펼쳐진다
  const rowBtns = await page.evaluate(() => [...document.querySelectorAll('#p-players .player')].map((_, i) => {
    const r = document.querySelectorAll('#p-players .player')[i];
    if (!r.classList.contains('open')) r.querySelector('button.fold-head').click();
    return [...document.querySelectorAll('#p-players .player.open .fold-body button')].map((b) => b.textContent);
  }));
  console.log('        접속자 줄의 버튼', JSON.stringify(rowBtns));
  check('접속자 줄마다 차단·신고', rowBtns.length === 2 && rowBtns.every((b) => b.includes('차단') && b.includes('신고')));

  // 새로고침해도 차단한 사람의 줄은 없다 (서버가 1,500줄 버퍼에서도 뺐다)
  await reselect();
  await page.waitForFunction(() => document.getElementById('chat').textContent.includes('<Notch> 다시'), null, { timeout: 10000 }).catch(() => {});
  check('새로고침해도 차단한 사람 줄은 없음', (await chatHas('<Notch> 다시')) && !(await chatHas('<Ghost>')));

  // 검토 I2 (3.3.0): 차단한 창 — 차단의 답(POST)보다 늦게 온 그 사람의 줄도 뒤이은 실시간 소식(blocks)이 지운다.
  // 서버가 보내는 순서(그 사람의 줄 → blocks 소식)를 흉내 낸다: 답은 가짜(서버의 차단 목록은 그대로), 줄과 소식은 화면 함수를 직접 부른다
  const blocksNow = await page.evaluate(async () => (await import('/state.js')).state.blocks.map((b) => ({ ...b })));
  await page.route('**/api/blocks', (route) => route.fulfill({ status: 200, contentType: 'application/json',
    body: JSON.stringify({ ok: true, blocks: [...blocksNow, { name: 'Late', uuid: null, at: Date.now() }] }) }));
  const late = await page.evaluate(async (before) => {
    const { state } = await import('/state.js');
    const blocks = await import('/blocks.js');
    const chat = await import('/chat.js');
    const frame = () => new Promise((r) => requestAnimationFrame(() => setTimeout(r, 50)));
    const sid = state.selected;
    const s = state.sessions.get(sid);
    const seq0 = s.lastSeq;
    await blocks.block('Late');
    chat.addLine({ sid, seq: seq0 + 1, t: Date.now(), kind: 'CHAT', spans: [{ t: '<Late> 늦은 줄' }] });
    await frame();
    const shown = document.getElementById('chat').textContent.includes('<Late> 늦은 줄');
    blocks.applyBlocks([...before, { name: 'Late', uuid: null }]);
    await frame();
    const left = s.lines.some((d) => chat.lineText(d).includes('늦은 줄')) || document.getElementById('chat').textContent.includes('<Late> 늦은 줄');
    blocks.applyBlocks(before);
    if (s.lastSeq === seq0 + 1) s.lastSeq = seq0;
    return { shown, left };
  }, blocksNow);
  await page.unroute('**/api/blocks');
  console.log('        답보다 늦게 온 줄', JSON.stringify(late));
  check('차단한 창: 답보다 늦게 온 그 사람의 줄도 실시간 소식이 지움', late.shown && !late.left);

  // 검토 I1 (3.3.0): 약관이 바뀐 뒤(업데이트) 열려 있던 창 — 실시간 연결이 403 terms_required 로 닫히면 되풀이해 다시 붙지 않고 약관 동의 창.
  // 서버는 그대로 두고 흉내 낸다: /api/events 는 403, /api/me 는 termsRequired=true 로 바꿔서
  let evReqs = 0;
  const problemsAt403 = problems.length;
  await page.route('**/api/events', (route) => { evReqs++; route.fulfill({ status: 403, contentType: 'application/json',
    body: JSON.stringify({ ok: false, error: 'terms_required', message: '이용 약관에 먼저 동의해 주세요' }) }); });
  await page.route('**/api/me', async (route) => {
    const resp = await route.fetch();
    const j = await resp.json();
    if (j.member) j.member.termsRequired = true;
    await route.fulfill({ response: resp, json: j });
  });
  await page.evaluate(async () => (await import('/session.js')).startStream());
  const termsAsked = await page.waitForFunction(() => { const d = document.getElementById('dialog'); return !!d && !!d.querySelector('#btn-agree'); }, null, { timeout: 8000 })
    .then(() => true, () => false);
  await page.waitForTimeout(3500);
  const evAfter = evReqs;
  await page.unroute('**/api/events');
  await page.unroute('**/api/me');
  console.log('        약관이 바뀐 뒤: 실시간 연결 요청', evAfter, '번, 동의 창', termsAsked);
  check('약관이 바뀌면 열려 있던 창도 되풀이해 다시 붙지 않고 약관 동의 창', termsAsked && evAfter <= 2);
  for (let i = problems.length - 1; i >= problemsAt403; i--) if (problems[i].includes('status of 403')) problems.splice(i, 1);
  await reselect();

  // ---------- 채팅 기록 창 (3.3.0): 서버마다 켜서 쓴다(기본 꺼짐). 머리 줄의 [기록] → 스위치·날짜 목록·보기·내려받기·모두 지우기
  const kstToday = new Date(Date.now() + 9 * 3600 * 1000).toISOString().slice(0, 10);
  const openLog = async () => { if (!(await page.isVisible('#btn-chatlog'))) return false; await page.click('#btn-chatlog'); return page.waitForSelector('.dialog .chatlog', { timeout: 5000 }).then(() => true, () => false); };
  const logSwitch = () => page.locator('.dialog .chatlog input[type=checkbox]');
  const dayRows = () => page.locator('.dialog .log-day');
  const switchTo = async (on) => {
    const posted = page.waitForResponse((r) => r.url().endsWith('/chatlogs') && r.request().method() === 'POST', { timeout: 5000 }).catch(() => null);
    if (on) await logSwitch().check(); else await logSwitch().uncheck();
    return !!(await posted);
  };

  const logOpen1 = await openLog();
  check('채팅 기록: 처음에는 꺼져 있음', logOpen1 && !(await logSwitch().isChecked()) && (await page.textContent('.dialog')).includes('켜면 이 서버의 채팅을 서버에 30일 동안 저장합니다'));

  const turnedOn = logOpen1 && (await switchTo(true));
  await closeDialog();
  await say('/me 기록 시험'); // 기록에 남는 내 줄 = 보낸 명령어 (3.9.6)
  await lineWith('나: /me 기록 시험');
  await openLog();
  const todayRow = page.locator(`.dialog .log-day[data-date="${kstToday}"]`);
  const hasToday = (await todayRow.count()) === 1;
  if (hasToday) await todayRow.click();
  const viewed = await page.waitForFunction(() => { const v = document.querySelector('.dialog .log-view'); return !!v && v.textContent.includes('* 나: /me 기록 시험'); }, null, { timeout: 5000 }).then(() => true, () => false);
  check('채팅 기록: 켜면 적히고 날짜별로 보임', turnedOn && hasToday && viewed && (await logSwitch().isChecked()));

  let dl = null;
  if (viewed) {
    const [download] = await Promise.all([page.waitForEvent('download', { timeout: 5000 }), page.click('.dialog .log-download')]);
    dl = { name: download.suggestedFilename(), text: fs.readFileSync(await download.path(), 'utf8') };
  }
  console.log('        내려받은 파일', dl && dl.name, dl && JSON.stringify(dl.text.split('\n').slice(0, 5)));
  check('채팅 기록: .txt 내려받기', !!dl && dl.name === `jamsucraft-웹 시험 서버-${kstToday}.txt` && dl.text.split('\n')[0] === '잠수크래프트 채팅 기록 · 웹 시험 서버' &&
    dl.text.includes(`날짜: ${kstToday}`) && dl.text.includes('나: /me 기록 시험'));

  let cleared = false;
  if (await page.isVisible('.dialog .log-clear')) {
    await page.click('.dialog .log-clear');
    await page.waitForSelector('.dialog .actions .danger');
    await page.click('.dialog .actions .danger');
    cleared = await page.waitForSelector('.dialog .chatlog', { timeout: 5000 }).then(async () => (await dayRows().count()) === 0, () => false);
  }
  check('채팅 기록: 모두 지우기', cleared);

  const turnedOff = cleared && (await switchTo(false));
  await closeDialog();
  await say('/me 안 적힘');
  await lineWith('나: /me 안 적힘');
  await openLog();
  check('채팅 기록: 끄면 안 적힘', turnedOff && (await dayRows().count()) === 0 && !(await logSwitch().isChecked()));
  await closeDialog();

  // ---- 화면 설정 적용 (3.6.0): 서버에 저장한 회원 설정 → 이 화면·같은 회원의 다른 기기·새로 연 탭(그리기 전에)·약관 페이지
  const lookOf = (pg) => pg.evaluate(() => document.documentElement.dataset.look || '');
  const lookIs = (pg, x) => pg.waitForFunction((x) => (document.documentElement.dataset.look || '') === x, x, { timeout: 5000 }).then(() => true, () => false);
  const cssVar = (pg, name) => pg.evaluate((n) => getComputedStyle(document.documentElement).getPropertyValue(n).trim().toLowerCase(), name);
  await page.emulateMedia({ colorScheme: 'light' });
  await papi(page, 'POST', 'settings', { theme: 'pixel', night: 'dark' });
  const pixelDark = await lookIs(page, 'pixel-dark');
  const pxBg = await cssVar(page, '--bg');
  const pxRadius = await cssVar(page, '--radius');
  const pxStroke = await page.evaluate(() => getComputedStyle(document.getElementById('p-chat')).boxShadow);
  console.log('        → 픽셀 어둡게: ' + JSON.stringify({ pixelDark, pxBg, pxRadius, pxStroke }));
  check('설정: 픽셀·어둡게 → data-look·색·모서리·테두리', pixelDark && pxBg === '#1d1d1d' && pxRadius === '0px' && pxStroke.includes('inset'));
  // 기기 설정 따라: 컴퓨터의 밝게/어둡게가 바뀌면 새로고침 없이 따라간다 — 채팅의 읽기 좋은 색(readable)까지 (하늘색 0x55FFFF 는 밝은 배경에서 0x4A5566)
  await papi(page, 'POST', 'settings', { night: 'system' });
  const sysLight = await lookIs(page, 'pixel-light');
  await say('click2');
  await lineWith('[넣기]');
  const putColorIs = (want) => page.waitForFunction((want) => {
    const l = [...document.querySelectorAll('#chat .line')].filter((e) => e.textContent.includes('[넣기]')).pop();
    const sp = l && [...l.querySelectorAll('*')].find((e) => e.textContent === '[넣기]');
    return !!sp && getComputedStyle(sp).color === want;
  }, want, { timeout: 5000 }).then(() => true, () => false);
  const lightColor0 = await putColorIs('rgb(74, 85, 102)');
  await page.emulateMedia({ colorScheme: 'dark' });
  const sysDark = await lookIs(page, 'pixel-dark');
  const darkColor = await putColorIs('rgb(85, 255, 255)');
  await page.emulateMedia({ colorScheme: 'light' });
  const sysLight2 = await lookIs(page, 'pixel-light');
  const lightColor = await putColorIs('rgb(74, 85, 102)');
  console.log('        → 기기 설정 따라: ' + JSON.stringify({ sysLight, lightColor0, sysDark, darkColor, sysLight2, lightColor }));
  check('설정: 기기 설정 따라 — 밝게/어둡게가 바뀌면 바로 따라감, 채팅 색도', sysLight && lightColor0 && sysDark && darkColor && sysLight2 && lightColor);
  // 글자 크기: 채팅 밖은 배율(크게 = 1.15 → 본문 15px 가 17.25px), 채팅은 채팅 글자 px 그대로, 시간 끄기
  await papi(page, 'POST', 'settings', { textScale: 'large', chatSize: 20, timestamps: false });
  const sized = await page.waitForFunction(() => getComputedStyle(document.body).fontSize === '17.25px' && getComputedStyle(document.getElementById('chat')).fontSize === '20px', null, { timeout: 5000 }).then(() => true, () => false);
  const timeHidden = await page.evaluate(() => { const tm = document.querySelector('#chat .line .time'); return !!tm && getComputedStyle(tm).display === 'none'; });
  console.log('        → 글자: ' + JSON.stringify({ sized, timeHidden, body: await page.evaluate(() => getComputedStyle(document.body).fontSize), chat: await page.evaluate(() => getComputedStyle(document.getElementById('chat')).fontSize) }));
  check('설정: 글자 크게·채팅 20·시간 끄기', sized && timeHidden);
  // 언어: 서버 값 en → 영어 화면, 위 줄 언어 단추를 누르면 한국어로 바뀌고 서버에도 ko 로
  await papi(page, 'POST', 'settings', { lang: 'en' });
  const enShown = await page.waitForFunction(() => document.getElementById('btn-account').textContent === 'Account', null, { timeout: 5000 }).then(() => true, () => false);
  await page.click('#btn-lang');
  const koShown = await page.waitForFunction(() => document.getElementById('btn-account').textContent === '계정', null, { timeout: 5000 }).then(() => true, () => false);
  let savedKo = false;
  for (let i = 0; i < 25 && !savedKo; i++) {
    const me = await papi(page, 'GET', 'me');
    savedKo = !!me.json && me.json.member.settings.lang === 'ko';
    if (!savedKo) await page.waitForTimeout(200);
  }
  check('설정: 영어 → 화면 글이 영어, 언어 단추는 서버에 ko/en 으로 저장', enShown && koShown && savedKo);
  // 같은 회원의 다른 기기: 로그인하면 같은 디자인, 그 기기에서 바꾸면 이 화면도 바로
  const ctx3 = await browser.newContext({ locale: 'ko-KR' });
  const page3 = await ctx3.newPage();
  const errs3 = [];
  page3.on('pageerror', (e) => errs3.push(e.message));
  await page3.goto('http://127.0.0.1:18787/');
  await page3.fill('#dev-name', 'WebTester');
  await page3.click('#btn-dev');
  await page3.waitForSelector('#main:not([hidden])');
  const sameLook = await lookIs(page3, 'pixel-light');
  await papi(page3, 'POST', 'settings', { theme: 'clean' });
  const followed = await lookIs(page, 'clean-light');
  await ctx3.close();
  check('설정: 같은 회원의 다른 기기에도 바로', sameLook && followed && errs3.length === 0);
  // 새로 연 탭: 이 브라우저의 마지막 설정으로 그리기 전에(본문이 생기기 전에) 디자인을 정한다. 약관 페이지도 (설정 모듈이 없는 쪽)
  const tab = await ctx.newPage();
  const errsT = [];
  tab.on('pageerror', (e) => errsT.push(e.message));
  await tab.addInitScript(() => {
    new MutationObserver((ms, o) => { if (document.documentElement && document.documentElement.dataset.look) { window.__lookBeforeBody = !document.body; o.disconnect(); } })
      .observe(document, { subtree: true, attributes: true, attributeFilter: ['data-look'] });
  });
  await tab.goto('http://127.0.0.1:18787/', { waitUntil: 'domcontentloaded' });
  const earlyMain = await lookOf(tab);
  const beforeBody = await tab.evaluate(() => window.__lookBeforeBody === true);
  await tab.goto('http://127.0.0.1:18787/terms-ko.html', { waitUntil: 'domcontentloaded' });
  const earlyTerms = await lookOf(tab);
  await tab.close();
  console.log('        → 새 탭: ' + JSON.stringify({ earlyMain, beforeBody, earlyTerms, errsT }));
  check('설정: 새로고침·약관 페이지도 그리기 전에 같은 디자인', earlyMain === 'clean-light' && beforeBody && earlyTerms === 'clean-light' && errsT.length === 0);
  // 깨진 저장값: 기본 디자인으로 뜨고 오류 없음 (본 화면은 로그인 뒤 서버 값을 받아 다시 저장한다)
  await papi(page, 'POST', 'settings', SETTINGS_DEFAULTS);
  const backToDefault = await lookIs(page, 'classic-light');
  await page.evaluate(() => localStorage.setItem('jamsu_settings', '{bad'));
  const tab2 = await ctx.newPage();
  const errsB = [];
  tab2.on('pageerror', (e) => errsB.push(e.message));
  await tab2.goto('http://127.0.0.1:18787/terms-ko.html', { waitUntil: 'domcontentloaded' });
  const badTerms = await lookOf(tab2);
  await tab2.goto('http://127.0.0.1:18787/', { waitUntil: 'domcontentloaded' });
  const badMain = await lookOf(tab2);
  const badMainOpened = await tab2.waitForSelector('#main:not([hidden])', { timeout: 8000 }).then(() => true, () => false);
  const rewritten = await tab2.evaluate(() => { try { return typeof JSON.parse(localStorage.getItem('jamsu_settings')) === 'object'; } catch (_) { return false; } });
  await tab2.close();
  console.log('        → 깨진 저장값: ' + JSON.stringify({ backToDefault, badTerms, badMain, badMainOpened, rewritten, errsB }));
  check('설정: 깨진 저장값이면 기본 디자인으로 뜸, 오류 없음', backToDefault && badTerms === 'classic-light' && badMain === 'classic-light' && badMainOpened && rewritten && errsB.length === 0);
  await page.waitForFunction(() => document.getElementById('btn-account').textContent === '계정', null, { timeout: 5000 }).catch(() => {});

  // ---- 설정 창 (3.6.0): ⚙ → 디자인 견본·밝기·언어·글자 크기, 채팅 글자·시간, 새 서버 기본값. 바꾸면 바로 적용·서버에 저장
  const quick = { timeout: 2500 };
  const openSettings = async () => { await page.click('#btn-settings', quick).catch(() => {}); await page.waitForSelector('.dialog .theme-card', quick).catch(() => {}); };
  const closeSettings = async () => { await page.click('.dialog .actions button:has-text("닫기")', quick).catch(() => {}); await page.waitForSelector('#shade', { state: 'hidden', timeout: 3000 }).catch(() => {}); };
  const meSettings = async (pred) => {
    for (let i = 0; i < 25; i++) { const me = await papi(page, 'GET', 'me'); if (me.json && pred(me.json.member.settings)) return true; await page.waitForTimeout(200); }
    return false;
  };
  const setCheck = (text) => page.locator('.dialog label.check', { hasText: text }).locator('input');
  await openSettings();
  const setTitle = await page.textContent('.dialog h2', quick).catch(() => null);
  const nCards = await page.locator('.dialog .theme-card').count();
  const nChoices = await page.locator('.dialog .choice').count();
  const nChecks = await page.locator('.dialog input[type=checkbox]').count();
  console.log('        → 설정 창: ' + JSON.stringify({ setTitle, nCards, nChoices, nChecks }));
  check('설정 창: 디자인 3개·밝기 3·언어 3·글자 크기 4·화면 움직임·채팅·새 서버 기본값·게임 연결', setTitle === '설정' && nCards === 3 && nChoices === 10 && nChecks === 4);
  // 픽셀 견본 → 바로 바뀌고 서버에 저장, 견본 이름 앞에 ✓
  await page.locator('.dialog .theme-card').nth(1).click(quick).catch(() => {});
  const pxNow = await page.waitForFunction(() => (document.documentElement.dataset.look || '').startsWith('pixel-'), null, { timeout: 4000 }).then(() => true, () => false);
  const pxMark = await page.locator('.dialog .theme-card').nth(1).textContent(quick).catch(() => '');
  const pxSaved = pxNow && await meSettings((s) => s.theme === 'pixel');
  console.log('        → 픽셀: ' + JSON.stringify({ pxNow, pxMark, pxSaved }));
  check('설정 창: 픽셀을 누르면 바로 바뀌고 서버에 저장', pxNow && pxMark.includes('✓ 픽셀') && pxSaved);
  // 채팅 글자: 14 → + 두 번 → 16px (채팅·견본), 24 에서 + 는 그대로
  await page.click('.dialog .size-inc', quick).catch(() => {});
  await page.click('.dialog .size-inc', quick).catch(() => {});
  const chat16 = await page.waitForFunction(() => getComputedStyle(document.getElementById('chat')).fontSize === '16px', null, { timeout: 4000 }).then(() => true, () => false);
  const sampleOf = () => page.evaluate(() => { const e = document.querySelector('.dialog .size-sample'); return e ? { text: e.textContent, size: getComputedStyle(e).fontSize } : null; });
  const sample16 = await sampleOf();
  if (chat16) for (let i = 0; i < 9; i++) await page.click('.dialog .size-inc', quick).catch(() => {});
  const sample24 = await sampleOf();
  const chat24 = await page.evaluate(() => getComputedStyle(document.getElementById('chat')).fontSize);
  console.log('        → 채팅 글자: ' + JSON.stringify({ chat16, sample16, sample24, chat24 }));
  check('설정 창: 채팅 글자 + 두 번 → 16px, 견본도 (24 에서 멈춤)', chat16 && !!sample16 && sample16.text.endsWith('· 16') && sample16.size === '16px' &&
    !!sample24 && sample24.text.endsWith('· 24') && sample24.size === '24px' && chat24 === '24px');
  // 빨리 두 번 바꾸면 마지막 값이 남음 — 첫 저장이 늦게 닿아도 (보내는 차례를 지키고, 늦게 온 내 소식이 화면 값을 되돌리지 않음)
  let held = 0;
  await page.route('**/api/settings', async (route) => { if (held++ === 0) await new Promise((r) => setTimeout(r, 1500)); await route.continue(); });
  await page.click('.dialog .size-dec', quick).catch(() => {});
  await page.click('.dialog .size-dec', quick).catch(() => {});
  await page.waitForTimeout(2500);
  const raceChat = await page.evaluate(() => getComputedStyle(document.getElementById('chat')).fontSize);
  const raceSaved = await meSettings((s) => s.chatSize === 22);
  await page.unroute('**/api/settings');
  console.log('        → 빨리 두 번: ' + JSON.stringify({ raceChat, raceSaved, held }));
  check('설정 창: 빨리 두 번 바꾸면 마지막 값 (첫 저장이 늦게 닿아도)', raceChat === '22px' && raceSaved);
  // 키보드: − 에서 Enter 두 번 → 두 칸 (창을 다시 그려도 그 단추에 머묾)
  await page.focus('.dialog .size-dec').catch(() => {});
  await page.keyboard.press('Enter');
  await page.keyboard.press('Enter');
  const keyChat = await page.waitForFunction(() => getComputedStyle(document.getElementById('chat')).fontSize === '20px', null, { timeout: 4000 }).then(() => true, () => false);
  const keyFocus = await page.evaluate(() => !!document.activeElement && document.activeElement.classList.contains('size-dec'));
  console.log('        → 키보드: ' + JSON.stringify({ keyChat, keyFocus, chat: await page.evaluate(() => getComputedStyle(document.getElementById('chat')).fontSize) }));
  check('설정 창: 키보드로 Enter 두 번 → 두 칸, 다시 그려도 그 단추에 머묾', keyChat && keyFocus);
  // 시간 표시 끄기 → 채팅 줄의 시간이 숨음, 켜면 다시
  const timeIs = (shown) => page.waitForFunction((shown) => { const tm = document.querySelector('#chat .line .time'); return !!tm && (getComputedStyle(tm).display !== 'none') === shown; }, shown, { timeout: 4000 }).then(() => true, () => false);
  const timeBefore = await timeIs(true);
  await setCheck('채팅 줄 앞에 시간 표시').click(quick).catch(() => {});
  const timeOff = await timeIs(false);
  await setCheck('채팅 줄 앞에 시간 표시').click(quick).catch(() => {});
  const timeBack = await timeIs(true);
  console.log('        → 시간: ' + JSON.stringify({ timeBefore, timeOff, timeBack }));
  check('설정 창: 시간 표시 끄기 → 채팅 줄의 시간이 숨음, 켜면 다시', timeBefore && timeOff && timeBack);
  // 언어: 화면 글이 바뀌어도 쓰던 채팅 글은 그대로 (Review Focus 4)
  await closeSettings();
  await page.fill('#input', '쓰던 글');
  await openSettings();
  await page.locator('.dialog .choice', { hasText: 'English' }).click(quick).catch(() => {});
  const enTitle = await page.waitForFunction(() => { const h = document.querySelector('.dialog h2'); return !!h && h.textContent === 'Settings'; }, null, { timeout: 4000 }).then(() => true, () => false);
  const kept = await page.inputValue('#input');
  await page.locator('.dialog .choice', { hasText: '한국어' }).click(quick).catch(() => {});
  const koTitle = await page.waitForFunction(() => { const h = document.querySelector('.dialog h2'); return !!h && h.textContent === '설정'; }, null, { timeout: 4000 }).then(() => true, () => false);
  console.log('        → 언어: ' + JSON.stringify({ enTitle, kept, koTitle }));
  check('설정 창: 언어를 바꿔도 쓰던 채팅 글이 그대로', enTitle && kept === '쓰던 글' && koTitle);
  // 새 서버 기본값 끄기 → 서버 추가 창의 그림 글자 칸이 꺼진 채
  await setCheck('리소스팩 그림 글자').click(quick).catch(() => {});
  const npgSaved = await meSettings((s) => s.newPackGlyphs === false);
  await closeSettings();
  await page.fill('#input', '');
  await page.click('#btn-add');
  await page.waitForSelector('.dialog input');
  const addGlyph = await page.locator('.dialog label.check', { hasText: '리소스팩 그림 글자' }).locator('input').isChecked();
  await page.click('.dialog .actions button:has-text("취소")');
  await page.waitForSelector('#shade', { state: 'hidden' });
  console.log('        → 새 서버 기본값: ' + JSON.stringify({ npgSaved, addGlyph }));
  check('설정 창: 새 서버 기본값 끄기 → 서버 추가 창의 그림 글자 칸이 꺼진 채', npgSaved && addGlyph === false);
  await papi(page, 'POST', 'settings', SETTINGS_DEFAULTS);
  await lookIs(page, 'classic-light');

  // 설정을 바꿔도 채팅의 읽던 자리 그대로 — 다른 기기에서 채팅 글자·디자인·밝기를 바꾸거나, 이 화면의 설정 창에서 + 를 눌러도.
  // 맨 아래였으면 글자가 커져도 맨 아래에 붙어 새 줄을 따라간다
  // 칸 맨 위에 걸친 줄(chat.js 의 topIndex 와 같은 판단)과, 나중에 그 줄이 같은 자리(±2px)에 있는지 — 줄 높이가 소수라 offsetTop 반올림으로
  // 바로 위 줄이 "맨 위" 로 잡힐 수 있어서, 맨 위 줄을 다시 고르지 않고 같은 글의 줄을 찾아 거리를 본다 (같은 글이 여럿이면 가장 가까운 것)
  const topLine = () => page.evaluate(() => {
    const box = document.getElementById('chat');
    const y = box.scrollTop;
    const r = [...box.children].find((e) => e.offsetTop + e.offsetHeight > y);
    return { text: r ? r.textContent : null, offset: r ? r.offsetTop - y : null, bottom: box.scrollHeight - box.scrollTop - box.clientHeight < 60 };
  });
  const stillAt = (p) => page.evaluate((p) => {
    const box = document.getElementById('chat');
    const y = box.scrollTop;
    const near = [...box.children].filter((e) => e.textContent === p.text).map((e) => Math.abs(e.offsetTop - y - p.offset));
    return { dist: near.length ? Math.min(...near) : null, bottom: box.scrollHeight - box.scrollTop - box.clientHeight < 60 };
  }, p);
  const sameTop = (r) => r.dist !== null && r.dist <= 2 && !r.bottom;
  const chatPx = (px) => page.waitForFunction((px) => getComputedStyle(document.getElementById('chat')).fontSize === px, px, { timeout: 5000 }).then(() => true, () => false);
  await page.evaluate(() => { const b = document.getElementById('chat'); b.scrollTop = Math.floor(b.scrollHeight / 2); });
  await page.waitForTimeout(300);
  const read0 = await topLine();
  await papi(page, 'POST', 'settings', { chatSize: 18 });
  const sized18 = await chatPx('18px');
  await page.waitForTimeout(300);
  const read1 = await stillAt(read0);
  await papi(page, 'POST', 'settings', { theme: 'pixel' });
  await lookIs(page, 'pixel-light');
  await page.waitForTimeout(300);
  const read2 = await stillAt(read0);
  await papi(page, 'POST', 'settings', { night: 'dark' });
  await lookIs(page, 'pixel-dark');
  await page.waitForTimeout(300);
  const read3 = await stillAt(read0);
  await openSettings();
  await page.click('.dialog .size-inc', quick).catch(() => {});
  const sized19 = await chatPx('19px');
  await closeSettings();
  await page.waitForTimeout(300);
  const read4 = await stillAt(read0);
  console.log('        → 읽던 자리: ' + JSON.stringify({ read0, read1, read2, read3, read4, sized18, sized19 }));
  check('설정을 바꿔도 읽던 자리 그대로 (다른 기기의 채팅 글자·디자인·밝기, 이 화면의 +)', !!read0.text && !read0.bottom && sized18 && sized19 &&
    sameTop(read1) && sameTop(read2) && sameTop(read3) && sameTop(read4));
  // 맨 아래에서 글자를 키우면 맨 아래 그대로, 새 줄도 따라감
  await page.evaluate(() => { const b = document.getElementById('chat'); b.scrollTop = b.scrollHeight; });
  await page.waitForTimeout(300);
  await papi(page, 'POST', 'settings', { chatSize: 22 });
  const sized22 = await chatPx('22px');
  await page.waitForTimeout(300);
  const atEnd1 = (await topLine()).bottom;
  await say('flood 3');
  const followedNew = await page.waitForFunction(() => { const b = document.getElementById('chat'); const last = b.lastElementChild;
    return !!last && last.textContent.includes('물고기 3') && b.scrollHeight - b.scrollTop - b.clientHeight < 60; }, null, { timeout: 6000 }).then(() => true, () => false);
  console.log('        → 맨 아래: ' + JSON.stringify({ sized22, atEnd1, followedNew }));
  check('맨 아래에서 글자를 키워도 맨 아래 그대로, 새 줄을 따라감', sized22 && atEnd1 && followedNew);
  await papi(page, 'POST', 'settings', SETTINGS_DEFAULTS);
  await lookIs(page, 'classic-light');

  // ---- 패치노트 (3.8.0): ⚙ 옆의 📜 = 지금까지의 모든 버전. 새 버전이 되고 처음 열면 그동안 바뀐 것만 한 번 팝업으로
  const notesNow = (pg) => pg.evaluate(() => {
    const d = document.getElementById('dialog'), list = d.querySelector('.notes');
    if (document.getElementById('shade').hidden || !list) return null;
    const r = d.getBoundingClientRect(), b = d.querySelector('.actions button:last-child').getBoundingClientRect();
    return { title: d.querySelector('h2').textContent, sub: (d.querySelector('.notes-sub') || {}).textContent || null, versions: [...list.querySelectorAll('h3')].map((e) => e.textContent.split(' ')[0]),
      lines: list.querySelectorAll('ul > li').length, how: [...list.querySelectorAll('ol')].map((o) => [o.previousElementSibling.textContent, o.children.length]), text: list.innerText, buttons: [...d.querySelectorAll('.actions button')].map((e) => e.textContent), scrolls: list.scrollHeight > list.clientHeight + 1,
      // 창도 닫기 단추도 화면 안에 — 글이 길면 창이 아니라 글 칸만 스크롤
      fits: r.left >= 0 && r.top >= 0 && r.right <= innerWidth + 1 && r.bottom <= innerHeight + 1 && b.bottom <= r.bottom + 1 && d.scrollHeight <= d.clientHeight + 1 && d.scrollWidth <= d.clientWidth + 1 };
  });
  const allNotes = await page.evaluate(() => import('/patchnotes.js').then((m) => m.NOTES));
  const vAll = allNotes.map((n) => 'v' + n.v);
  const waitNotes = (pg, ms = 4000) => pg.waitForSelector('#dialog .notes', { timeout: ms }).then(() => notesNow(pg), () => null);
  const beside = await page.evaluate(() => { const b = document.getElementById('btn-notes'), s = document.getElementById('btn-settings'); if (!b) return null;
    const x = b.getBoundingClientRect(), y = s.getBoundingClientRect(); return { text: b.textContent, title: b.title, gap: Math.round(y.left - x.right), level: Math.abs(x.top - y.top) <= 4 }; });
  await page.click('#btn-notes', quick).catch(() => {});
  const full = await waitNotes(page, 2500);
  await page.screenshot({ path: S + '/shots/30-notes.png' });
  console.log('        → 📜 ' + JSON.stringify(beside) + ' · ' + JSON.stringify(full && { ...full, text: undefined }));
  check('패치노트: ⚙ 바로 옆의 📜 → 모든 버전, 최신이 위, 닫기 단추가 화면 안', !!beside && beside.text === '📜' && beside.title === '패치노트' && beside.gap >= 0 && beside.gap <= 16 && beside.level &&
    !!full && full.title === '패치노트' && full.sub === null && full.versions.join() === vAll.join() && full.versions[0] === 'v' + info.version && full.lines === allNotes.flatMap((n) => [...(n.add || []), ...(n.better || []), ...(n.fix || [])]).length &&
    full.how.length > 0 && JSON.stringify(full.how) === JSON.stringify(allNotes.flatMap((n) => n.how || []).map((h) => [h.t[0], h.steps.length])) &&
    full.buttons.join() === '닫기' && full.scrolls && full.fits);
  if (full) await page.keyboard.press('Escape');
  await papi(page, 'POST', 'settings', { lang: 'en' });
  await page.waitForFunction(() => document.getElementById('btn-account').textContent === 'Account', null, { timeout: 5000 }).catch(() => {});
  await page.click('#btn-notes', quick).catch(() => {});
  const fullEn = await waitNotes(page, 2500);
  if (fullEn) await page.keyboard.press('Escape');
  await papi(page, 'POST', 'settings', SETTINGS_DEFAULTS);
  await page.waitForFunction(() => document.getElementById('btn-account').textContent === '계정', null, { timeout: 5000 }).catch(() => {});
  check('패치노트: 영어 화면에서는 영어로', !!fullEn && fullEn.title === 'Patch notes' && fullEn.buttons.join() === 'Close' && !/[가-힣]/.test(fullEn.text));

  // 팝업. 다른 기기 = 새 브라우저(저장된 것이 없음)에서 같은 회원으로 로그인. 회원은 따로 만든다 — 화면 설정 저장은 회원마다 분당 60번까지인데 위의 설정 시험이 거의 다 쓴다
  const URL0 = 'http://127.0.0.1:18787/';
  const device = async (before) => {
    const c = await browser.newContext({ viewport: { width: 1280, height: 800 }, locale: 'ko-KR' });
    const pg = await c.newPage();
    pg.on('pageerror', (e) => problems.push('pageerror(기기): ' + e.message));
    if (before) await before(pg);
    await pg.goto(URL0);
    await pg.waitForSelector('#btn-dev');
    await pg.fill('#dev-name', 'NoteTester');
    await pg.click('#btn-dev');
    await pg.waitForSelector('#main:not([hidden]), #btn-agree');
    if (await pg.isVisible('#btn-agree')) { // 처음 한 번: 약관 동의
      await pg.click('#btn-agree');
      await pg.waitForSelector('#main:not([hidden])');
    }
    return { c, pg };
  };
  const owner = await device();
  // 다 쓴 기기는 로그아웃시키고 닫는다: 로그인은 회원마다 최근 기기 10개만 남아서(DataStore.issueToken), 그냥 닫으면 owner 가 밀려나 로그아웃된다
  const leave = async (d) => { await papi(d.pg, 'POST', 'logout').catch(() => {}); await d.c.close(); };
  const reopen = async (pg) => { await pg.goto('about:blank'); await pg.goto(URL0); await pg.waitForSelector('#main:not([hidden])'); return waitNotes(pg, 1200); };
  const seenOnServer = (v) => papi(owner.pg, 'POST', 'settings', { seenNotes: v });
  const OLD = allNotes[3].v; // 위의 세 버전이 이 회원에게 새것
  const ways = [
    ['닫기 단추', (pg) => pg.click('#dialog .actions .primary', quick)],
    ['Esc', (pg) => pg.keyboard.press('Escape')],
    ['창 바깥 누르기', async (pg) => { await pg.waitForTimeout(400); await pg.mouse.click(8, 400); }],
    ['아무것도 안 하고 창을 끔', () => {}],
  ];
  for (const [name, closeIt] of ways) {
    await seenOnServer(OLD);
    const a = await device();
    const pop = await waitNotes(a.pg);
    if (name === '닫기 단추') {
      await a.pg.screenshot({ path: S + '/shots/31-notes-popup.png' });
      console.log('        → 팝업 ' + JSON.stringify(pop && { ...pop, text: undefined }));
      check('패치노트 팝업: 새 버전이 되고 처음 열면 그동안 바뀐 것만, 업데이트됐다는 말과 함께', !!pop && pop.title === '패치노트' && pop.sub === `v${info.version} 으로 업데이트됐습니다` &&
        pop.versions.join() === vAll.slice(0, 3).join() && pop.buttons.join() === '지난 패치노트,닫기' && pop.fits);
    }
    if (pop) await Promise.resolve(closeIt(a.pg)).catch(() => {});
    await a.pg.waitForTimeout(200);
    const closed = name.startsWith('아무것도') || !(await a.pg.isVisible('#shade'));
    const again = await reopen(a.pg);
    await leave(a);
    const b = await device(); // 다른 기기
    const other = await waitNotes(b.pg, 1200);
    await leave(b);
    console.log('        → ' + name + ': ' + JSON.stringify({ shown: !!pop, closed, again: !!again, other: !!other }));
    check(`패치노트 팝업: ${name} → 다시 열어도, 다른 기기에서 열어도 안 뜸`, !!pop && closed && !again && !other);
  }
  // [지난 패치노트] → 모든 버전
  await seenOnServer(OLD);
  const past = await device();
  const pastPop = await waitNotes(past.pg);
  if (pastPop) await past.pg.click('#dialog .actions button:has-text("지난 패치노트")', quick).catch(() => {});
  await past.pg.waitForTimeout(200);
  const pastAll = await notesNow(past.pg);
  check('패치노트 팝업: [지난 패치노트] → 모든 버전', !!pastAll && pastAll.sub === null && pastAll.versions.join() === vAll.join() && pastAll.buttons.join() === '닫기');
  await leave(past);
  // 본 것을 서버에 저장하지 못했어도 이 브라우저에서는 다시 뜨지 않는다
  await seenOnServer(OLD);
  const offline = await device((pg) => pg.route('**/api/settings', (r) => r.abort()));
  const offPop = await waitNotes(offline.pg);
  await offline.pg.keyboard.press('Escape');
  await offline.pg.waitForTimeout(200); // 창을 닫으며 기록을 되돌리는 것(history.go)이 다음 주소로 가는 것과 겹치지 않게
  const offAgain = await reopen(offline.pg);
  await leave(offline);
  check('패치노트 팝업: 서버에 저장하지 못했어도 이 브라우저에서는 다시 안 뜸', !!offPop && !offAgain);
  // 본 적이 없는 사람 (이 기능이 생기기 전에 가입): 맨 위 버전 하나만. 그 버전이 나온 뒤에 가입했으면 없음
  const joined = async (createdAt) => {
    const d = await device((pg) => pg.route('**/api/me', async (r) => {
      const res = await r.fetch();
      const j = await res.json().catch(() => null);
      if (!j || !j.member) return r.fulfill({ response: res });
      j.member.createdAt = createdAt;
      delete j.member.settings.seenNotes;
      return r.fulfill({ response: res, json: j });
    }));
    const p = await waitNotes(d.pg, 2000);
    await leave(d);
    return p;
  };
  const before380 = await joined(Date.parse('2026-12-01T00:00:00+09:00'));
  const after380 = await joined(Date.parse(allNotes[0].d + 'T00:00:00+09:00') + 1000);
  check('패치노트 팝업: 본 적이 없으면 맨 위 버전 하나만, 그 버전이 나온 뒤에 가입했으면 없음', !!before380 && before380.versions.join() === vAll[0] && after380 === null);
  // 계정을 연결하고 돌아온 길이면 그 창(계정)이 먼저 — 팝업은 다음에 열 때
  await seenOnServer(OLD);
  const back = await device();
  await waitNotes(back.pg);
  await seenOnServer(OLD);
  await back.pg.waitForTimeout(400);
  await back.pg.evaluate(() => localStorage.removeItem('jamsu_settings'));
  await back.pg.goto('about:blank');
  await back.pg.goto(URL0 + '#linked=NoteTester');
  await back.pg.waitForSelector('#dialog h2', { timeout: 5000 }).catch(() => {});
  await back.pg.waitForTimeout(500);
  const linkedTitle = await back.pg.textContent('#dialog h2', quick).catch(() => null);
  const linkedThen = await reopen(back.pg);
  await leave(back);
  await leave(owner);
  check('패치노트 팝업: 계정을 연결하고 돌아온 창을 덮지 않고, 다음에 열 때 뜸', linkedTitle === '계정' && !!linkedThen && linkedThen.versions.length === 3);

  // 끊기 → 삭제 (인벤토리 한 줄을 펼쳐 둔 채로)
  await page.click('[data-side=inv]');
  await page.locator('#p-inv .fold-head').first().click().catch(() => {});
  const invOn = await page.$$eval('#p-inv .fold-body button', (bs) => bs.some((b) => !b.disabled));
  await page.click('#btn-toggle');
  await page.click('.dialog .actions .primary');
  await page.waitForFunction(() => document.getElementById('btn-toggle').textContent === '시작', null, { timeout: 10000 });
  check('끊기', true);
  // 끊기면 버튼은 바로 흐려지고, 곧 엔진이 비운 인벤토리(AfkSession.handleClosed)가 와서 빈 안내만 남는다
  const invOff = invOn && await page.$$eval('#p-inv .fold-body button', (bs) => bs.every((b) => b.disabled));
  const invEmptied = await page.waitForFunction(() => document.getElementById('p-inv').innerText.includes('비어 있거나'), null, { timeout: 5000 }).then(() => true, () => false);
  check('끊은 뒤 인벤토리 버튼은 흐리게, 곧 빈 안내', invOff && invEmptied);
  await page.click('[data-side=players]');
  await page.click('#btn-edit');
  await page.click('.dialog .actions .danger');
  await page.click('.dialog .actions .danger');
  await page.waitForFunction(() => document.querySelectorAll('.server').length === 0);
  check('서버 삭제', true);

  const real = problems.filter((p) => !p.includes('401') && !p.includes('ERR_TUNNEL') && !p.includes('ERR_PROXY'));
  check('브라우저 오류 없음', real.length === 0);
  if (real.length) console.log(JSON.stringify(real, null, 1));
  const failed = results.filter((r) => !r[1]);
  console.log('RESULT web ' + (results.length - failed.length) + '/' + results.length);
  await browser.close();
  process.exit(failed.length ? 1 : 0);
})().catch((e) => { console.error('FAIL', e.message.split('\n')[0]); process.exit(1); });
