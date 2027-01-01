// 클라우드 웹 화면을 폰·태블릿(터치)으로 썼을 때의 시험 (Playwright 기기 흉내 + 터치 입력).
// 먼저 띄울 것: 시험 MC 서버 `node server.js 1.21.4 25570 stay` 와 `node server.js 1.21.4 <walk포트> walk`,
// 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true)
// 실행: node web-touch-test.js <스크린샷 폴더> <walk포트>
const { chromium, devices } = require('playwright');
const S = process.argv[2];
const WALK_PORT = process.argv[3];

async function run(browser, label, device, results, wide = false) {
  const check = (name, pass) => { results.push([label + ' ' + name, pass]); console.log((pass ? '  통과  ' : '  실패  ') + label + ': ' + name); };
  const ctx = await browser.newContext({ ...device, locale: 'ko-KR' });
  const page = await ctx.newPage();
  const problems = [];
  page.on('pageerror', (e) => problems.push(e.message));
  const cdp = await ctx.newCDPSession(page);
  const touch = (type, points) => cdp.send('Input.dispatchTouchEvent', { type, touchPoints: points.map((p, i) => ({ x: p[0], y: p[1], id: p[2] ?? i })) });

  await page.goto('http://127.0.0.1:18787/');
  await page.waitForSelector('#login:not([hidden])');
  await page.waitForSelector('#plans .plan');
  check('로그인 화면에 요금제와 바닥글', (await page.locator('#plans .plan').count()) >= 1 && (await page.textContent('#login .foot')).includes('Mojang') && (await page.locator('#login .foot a').count()) === 2 && (await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1)));
  // 시험 로그인 닉네임은 영문·숫자만 된다
  await page.fill('#dev-name', 'Touch_' + results.length);
  await page.tap('#btn-dev');
  // 약관 동의 창 (폰·태블릿 화면 안에 들어가고 손가락으로 누를 수 있음)
  await page.waitForSelector('#btn-agree');
  const termsFits = await page.evaluate(() => { const r = document.getElementById('dialog').getBoundingClientRect(); return r.left >= 0 && r.right <= window.innerWidth + 1 && r.bottom <= window.innerHeight + 1; });
  await page.screenshot({ path: `${process.argv[2]}/terms-${results.length}.png` });
  await page.tap('#btn-agree');
  await page.waitForSelector('#main:not([hidden])');
  check('약관 동의 창이 화면 안에 들어가고 눌러서 동의', termsFits);

  // 가로로 넘치는 것이 없는지 (폰에서 옆으로 스크롤되면 쓰기 불편하다)
  const fits = () => page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1);
  check('본 화면이 화면 폭 안에 들어감', await fits());

  // 설정 창 (3.6.0, Review Focus 5): 글자를 아주 크게 해도 창이 화면 안·옆으로 안 넘침, 창 안을 스크롤해 맨 아래 [닫기]
  const papi = (method, p, body) => page.evaluate(([method, p, body]) => fetch('/api/' + p, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined }).then((r) => r.status), [method, p, body]);
  await papi('POST', 'settings', { textScale: 'huge' });
  await page.waitForFunction(() => document.documentElement.style.getPropertyValue('--ts') === '1.3', null, { timeout: 5000 }).catch(() => {});
  await page.tap('#btn-settings', { timeout: 2500 }).catch(() => {});
  const setShown = await page.waitForSelector('.dialog .theme-card', { timeout: 2500 }).then(() => true, () => false);
  const setFit = setShown && await page.evaluate(() => {
    const box = document.getElementById('dialog');
    const r = box.getBoundingClientRect();
    return r.left >= -1 && r.top >= -1 && r.right <= window.innerWidth + 1 && r.bottom <= window.innerHeight + 1 && box.scrollWidth <= box.clientWidth + 1;
  }) && await fits();
  // 줄이 두 줄로 꺾여도 체크 칸은 그대로 (작아지지 않음)
  const boxes = setShown ? await page.evaluate(() => [...document.querySelectorAll('.dialog input[type=checkbox]')].map((c) => Math.round(c.getBoundingClientRect().width))) : [];
  if (setShown) await page.locator('.dialog .actions button', { hasText: '닫기' }).tap({ timeout: 2500 }).catch(() => {});
  const setClosed = setShown && await page.waitForSelector('#shade', { state: 'hidden', timeout: 3000 }).then(() => true, () => false);
  // 아래까지 내려 [닫기] 를 누른 뒤 다시 열면 맨 위부터
  if (setClosed) await page.tap('#btn-settings', { timeout: 2500 }).catch(() => {});
  const reopenTop = setClosed && await page.waitForSelector('.dialog .theme-card', { timeout: 2500 }).then(() => page.evaluate(() => document.getElementById('dialog').scrollTop === 0), () => false);
  if (await page.isVisible('#shade')) { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }).catch(() => {}); }
  console.log('        설정 창 체크 칸 폭', JSON.stringify(boxes), '· 다시 열면 맨 위', reopenTop);
  if (!setClosed && await page.isVisible('#shade')) { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }).catch(() => {}); }
  await papi('POST', 'settings', { textScale: 'normal' });
  if (!setFit || !setClosed) await page.screenshot({ path: `${S}/shots/touch-${label}-settings.png` });
  check('설정 창: 아주 크게여도 화면 안·옆으로 안 넘침, 창 안 스크롤로 [닫기]', !!setFit && setClosed);
  check('설정 창: 글이 꺾여도 체크 칸 크기 그대로, 다시 열면 맨 위부터', boxes.length === 4 && new Set(boxes).size === 1 && boxes[0] >= 18 && reopenTop);

  // 패치노트 (3.8.0, 사용자 "컴퓨터랑, 모바일, 테블릿 전부"): 📜 → 창이 화면 안, 글만 스크롤해서 닫기 단추는 늘 보임 (옆으로 눕힌 화면에서도)
  const notesBox = () => page.evaluate(() => {
    const d = document.getElementById('dialog'), list = d.querySelector('.notes');
    if (document.getElementById('shade').hidden || !list) return null;
    const r = d.getBoundingClientRect(), b = d.querySelector('.actions button:last-child').getBoundingClientRect();
    return { n: list.querySelectorAll('h3').length, listH: list.clientHeight, scrolls: list.scrollHeight > list.clientHeight + 1,
      fits: r.left >= 0 && r.top >= 0 && r.right <= innerWidth + 1 && r.bottom <= innerHeight + 1 && b.bottom <= r.bottom + 1 && d.scrollHeight <= d.clientHeight + 1 && d.scrollWidth <= d.clientWidth + 1 && document.documentElement.scrollWidth <= innerWidth + 1 };
  });
  const waitNotes = (ms) => page.waitForSelector('#dialog .notes', { timeout: ms }).then(notesBox, () => null);
  const noteCount = await page.evaluate(() => import('/patchnotes.js').then((m) => m.NOTES.length));
  await page.tap('#btn-notes', { timeout: 2500 }).catch(() => {});
  const notes1 = await waitNotes(2500);
  await page.screenshot({ path: `${S}/shots/touch-${label}-notes.png` });
  const size = page.viewportSize();
  await page.setViewportSize({ width: size.height, height: size.width });
  await page.waitForTimeout(300);
  const notes2 = await notesBox();
  await page.screenshot({ path: `${S}/shots/touch-${label}-notes-turned.png` });
  await page.setViewportSize(size);
  await page.waitForTimeout(300);
  // 손가락으로 끌면 글이 내려간다. 멈췄다 뗀다 — 튕기듯 떼면 관성 스크롤이 남고(시험용 브라우저에서는 끝나지 않음) 그때의 첫 누르기는 스크롤을 멈추는 데 쓰여 click 이 오지 않는다
  const scrolled = notes1 && await (async () => {
    const r = await page.locator('#dialog .notes').boundingBox();
    const x = r.x + r.width / 2, y = r.y + r.height - 20;
    await touch('touchStart', [[x, y]]);
    for (let i = 1; i <= 8; i++) { await touch('touchMove', [[x, y - i * 15]]); await page.waitForTimeout(16); }
    await page.waitForTimeout(200);
    await touch('touchMove', [[x, y - 120]]);
    await page.waitForTimeout(30);
    await touch('touchEnd', []);
    await page.waitForTimeout(100);
    return page.evaluate(() => document.querySelector('#dialog .notes').scrollTop);
  })();
  if (notes1) await page.locator('#dialog .actions button', { hasText: '닫기' }).tap({ timeout: 2500 }).catch(() => {});
  const notesClosed = !!notes1 && !(await page.isVisible('#shade'));
  console.log('        패치노트', JSON.stringify(notes1), '· 돌린 화면', JSON.stringify(notes2), '· 끌어서', scrolled);
  check('패치노트: 📜 → 모든 버전, 창과 닫기 단추가 화면 안 (돌려도), 글은 손가락으로 스크롤', !!notes1 && notes1.n === noteCount && notes1.fits && !!notes2 && notes2.fits && notes2.listH >= 100 && scrolled > 50 && notesClosed);
  // 팝업: 예전 버전까지만 본 회원이 처음 여는 것처럼 (이 브라우저에 적어 둔 것도 지움) → 한 번 뜨고, 닫으면 다시 안 뜸
  await papi('POST', 'settings', { seenNotes: '3.7.0' });
  await page.waitForTimeout(400);
  await page.evaluate(() => localStorage.removeItem('jamsu_settings'));
  await page.reload();
  const pop = await waitNotes(5000);
  await page.screenshot({ path: `${S}/shots/touch-${label}-notes-popup.png` });
  if (pop) await page.locator('#dialog .actions button', { hasText: '닫기' }).tap({ timeout: 2500 }).catch(() => {});
  const popClosed = !!pop && !(await page.isVisible('#shade'));
  await page.waitForTimeout(300); // 창을 닫으면 방문 기록도 하나 되돌린다 (nav.js). 그 도중에 새로고침하면 브라우저가 새로고침을 그만둔다
  await page.reload();
  await page.waitForSelector('#main:not([hidden])');
  const popAgain = await waitNotes(1200);
  console.log('        패치노트 팝업', JSON.stringify(pop), '· 다시 열면', JSON.stringify(popAgain));
  check('패치노트 팝업: 새 버전이 되고 처음 열면 화면 안에 한 번, 닫으면 다시 열어도 안 뜸', !!pop && pop.n >= 1 && pop.n < noteCount && pop.fits && popClosed && !popAgain);

  // 서버 두 개 추가 (채팅용, 걷기용)
  const add = async (name, port, noWalk) => {
    await page.tap('#btn-add');
    await page.waitForSelector('.dialog input');
    const f = page.locator('.dialog input:not([type=checkbox])');
    await f.nth(0).fill(name);
    await f.nth(1).fill('127.0.0.1:' + port);
    if (noWalk) await page.locator('.dialog input[type=checkbox]').nth(2).uncheck();
    const dialogFits = await page.evaluate(() => { const r = document.getElementById('dialog').getBoundingClientRect(); return r.left >= 0 && r.right <= window.innerWidth + 1; });
    await page.locator('.dialog .actions .primary').scrollIntoViewIfNeeded();
    await page.tap('.dialog .actions .primary');
    await page.waitForFunction((n) => document.getElementById('s-name').textContent === n, name, { timeout: 8000 });
    return dialogFits;
  };
  check('설정 창이 화면 안에 들어감', await add('채팅 서버', 25570, false));
  const phone = await page.evaluate(() => getComputedStyle(document.getElementById('list-pane')).display === 'none');
  console.log('        화면 모양:', phone ? '한 칸(폰)' : '두 칸(태블릿·PC)', await page.evaluate(() => window.innerWidth + '×' + window.innerHeight));

  await page.tap('#btn-toggle');
  await page.waitForFunction(() => document.getElementById('s-status').textContent.startsWith('접속 중 ·'), null, { timeout: 30000 });
  await page.waitForFunction(() => [...document.querySelectorAll('#chat .line')].some((e) => e.textContent.includes('반가워요')));
  check('시작 → 채팅 수신', true);

  // 입력창과 전송 버튼이 화면 안(아래쪽)에 보이는지
  const sendBox = await page.locator('#send').boundingBox();
  const vh = await page.evaluate(() => window.innerHeight);
  check('입력창이 화면 안에 보임', !!sendBox && sendBox.y + sendBox.height <= vh + 1 && sendBox.y > vh * 0.5);
  await page.tap('#input');
  await page.keyboard.type('폰에서 보낸 채팅');
  await page.tap('#send button');
  await page.waitForTimeout(900);
  check('채팅 보내기', (await page.inputValue('#input')) === '');
  // 확대 (3.8.0 — 사용자 "채팅칠때마다 폰이 이게 확대가 되어버려서"): 아이폰은 글자가 16px 보다 작은 입력칸을 누르면 화면을 저절로 키운다(크롬은 안 그래서
  // 글자 크기로 본다) → 글자를 작게 해도 입력칸은 16px 이상. 두 손가락으로 벌려도 커지지 않는다
  await papi('POST', 'settings', { textScale: 'small' });
  await page.waitForFunction(() => document.documentElement.style.getPropertyValue('--ts') === '0.9', null, { timeout: 5000 }).catch(() => {});
  const inputPx = await page.evaluate(() => [...document.querySelectorAll('input:not([type=checkbox]):not([type=radio]), textarea, select')].map((e) => parseFloat(getComputedStyle(e).fontSize)));
  await papi('POST', 'settings', { textScale: 'normal' });
  await page.waitForFunction(() => document.documentElement.style.getPropertyValue('--ts') === '1', null, { timeout: 5000 }).catch(() => {});
  // 두 손가락으로 벌리기 (Input.synthesizePinchGesture 는 여기서 아무것도 안 한다 — 실제 터치 두 개로)
  const mid = await page.evaluate(() => [Math.round(window.innerWidth / 2), Math.round(window.innerHeight / 2)]);
  const two = (d) => [[mid[0] - 10 - d, mid[1]], [mid[0] + 10 + d, mid[1]]];
  await touch('touchStart', two(0).slice(0, 1));
  await touch('touchStart', two(0));
  for (let d = 10; d <= 100; d += 10) { await touch('touchMove', two(d)); await page.waitForTimeout(16); }
  await touch('touchEnd', []);
  await page.waitForTimeout(300);
  const pinched = await page.evaluate(() => window.visualViewport.scale);
  await cdp.send('Emulation.setPageScaleFactor', { pageScaleFactor: 1 });
  console.log('        입력칸 글자', JSON.stringify(inputPx), '· 두 손가락으로 벌린 뒤 배율', pinched);
  check('입력칸 글자는 16px 이상 (아이폰이 저절로 확대하지 않게)', inputPx.length > 0 && inputPx.every((v) => v >= 16));
  check('두 손가락으로 벌려도 화면이 커지지 않음', pinched === 1);
  // 서버 머리 줄 (3.6.3, 사용자 요청 "2도 줄여" — 폰에서 이름·상태·계정 세 줄 79px 이던 것): 이름 / 상태 · 계정 두 줄.
  // 마지막 검토: 한 줄로 줄이면 폰에서 계정 이름이 말줄임에 잘린다(계정 이름은 이 머리 줄에만 나옴) → 폰(560px 이하)은 "계정:" 글을 빼고,
  // 상태 글은 늘 다 보이고, 계정이 없을 때의 "계정 연결 필요" 는 상태 아래 따로 한 줄
  const headOf = () => page.evaluate(() => {
    const r = (id) => document.getElementById(id).getBoundingClientRect();
    const meta = document.querySelector('.s-meta'), m = meta.getBoundingClientRect(), label = document.querySelector('#s-acct .acct-label');
    return { w: window.innerWidth, h: Math.round(document.querySelector('.sess-head').getBoundingClientRect().height),
      name: Math.round(r('s-name').top), status: Math.round(r('s-status').top), acct: Math.round(r('s-acct').top),
      statusShown: r('s-status').right <= m.right + 0.5, clipped: meta.scrollWidth > meta.clientWidth + 1,
      label: !label || getComputedStyle(label).display !== 'none', text: document.getElementById('s-acct').textContent };
  });
  const head = await headOf();
  console.log('        서버 머리 줄', JSON.stringify(head));
  check('서버 머리 줄: 이름 / 상태 · 계정 두 줄로 낮게, 상태 글은 안 잘림', head.status === head.acct && head.status > head.name && head.h <= 64 && head.statusShown && head.text.startsWith('계정'));
  if (head.w <= 560) {
    check('폰: 머리 줄에서 "계정:" 글을 빼서 계정 이름 자리를 둠', !head.label);
    await page.setViewportSize({ width: 360, height: 740 }); // 가장 흔한 안드로이드 폰 폭
    await page.waitForTimeout(400);
    const h360 = await headOf();
    console.log('        360px 폰 머리 줄', JSON.stringify(h360));
    check('360px 폰: 상태 · 계정 이름이 말줄임 없이 다 보이고 머리 줄은 두 줄', !h360.clipped && h360.statusShown && h360.h <= 64);
    await page.setViewportSize(device.viewport);
    await page.waitForTimeout(400);
  } else check('태블릿: 머리 줄의 상태 · 계정이 말줄임 없이 다 보임 ("계정:" 글 그대로)', !head.clipped && head.label);
  // 계정이 없을 때(서버에 고른 계정을 해제했을 때 — session.js 가 쓰는 그대로 흉내): 상태 글이 길어도 경고는 따로 한 줄에 다 보임
  const warn = await page.evaluate(() => {
    const st = document.getElementById('s-status'), ac = document.getElementById('s-acct'), keep = [st.textContent, ac.className, [...ac.childNodes]];
    st.textContent = '연결 끊김 · 서버가 연결을 닫았습니다: 아주 긴 킥 사유가 여기에 들어갑니다';
    ac.textContent = '계정 연결 필요';
    ac.className = 'small-text warn';
    const a = ac.getBoundingClientRect(), s = st.getBoundingClientRect(), m = document.querySelector('.s-meta').getBoundingClientRect();
    const res = { own: Math.round(a.top) > Math.round(s.top), shown: a.width > 0 && a.right <= m.right + 0.5, h: Math.round(document.querySelector('.sess-head').getBoundingClientRect().height) };
    st.textContent = keep[0];
    ac.className = keep[1];
    ac.replaceChildren(...keep[2]);
    return res;
  });
  console.log('        계정 없을 때', JSON.stringify(warn));
  check('계정이 없을 때: "계정 연결 필요" 는 상태 아래 따로 한 줄로, 상태 글이 길어도 다 보임', warn.own && warn.shown);

  // 위 줄 (3.6.2, 사용자 요청 "위에 잠수크래프트 클라우드가 지금 아래로 내려가있어서 화면을 많이 차지"): 제목이 꺾이지 않고 위 줄이 낮게.
  // 이용권 표시(유료 회원)가 있어도 그대로 — 단추가 화면 밖으로 밀리지 않고, 폰(560px 이하)은 이용권을 짧게(D-남은 날, 3.12.1)
  const topBar = () => page.evaluate(() => {
    const vis = (e) => !!e && e.getClientRects().length > 0;
    const b = document.querySelector('.title b'), cs = getComputedStyle(b);
    const lh = parseFloat(cs.lineHeight) || parseFloat(cs.fontSize) * 1.25;
    const btns = [...document.querySelectorAll('.top > button')].filter(vis);
    const lic = document.getElementById('lic');
    return {
      h: Math.round(document.querySelector('.top').getBoundingClientRect().height),
      lines: Math.round(b.getBoundingClientRect().height / lh),
      titleCut: b.scrollWidth > b.clientWidth + 1,
      inside: btns.every((x) => { const r = x.getBoundingClientRect(); return r.left >= 0 && r.right <= innerWidth + 0.5; }),
      fits: document.documentElement.scrollWidth <= innerWidth + 1,
      lic: vis(lic) ? lic.innerText.trim() : '',
      licCut: vis(lic) && lic.scrollWidth > lic.clientWidth + 1,
    };
  });
  const setLicense = (lic) => page.evaluate(async (lic) => {
    const { state } = await import('/state.js');
    const { renderLicenseBadge } = await import('/license.js');
    state.license = lic;
    renderLicenseBadge();
  }, lic);
  const top0 = await topBar();
  await setLicense({ active: true, source: 'license', until: Date.now() + 30 * 86400e3, forever: false, sessions: 3 });
  const top1 = await topBar();
  await setLicense({ active: true, source: 'license', until: Date.now() + 365 * 86400e3, forever: false, sessions: 3 });
  const top2 = await topBar();
  await setLicense({ active: true, source: 'open', until: null, forever: true, sessions: 0 });
  const small = await page.evaluate(() => innerWidth <= 560);
  console.log('        위 줄', JSON.stringify(top0), '· 이용권 표시', JSON.stringify(top1), JSON.stringify(top2));
  check('위 줄: 제목 한 줄(안 잘림), 낮게, 버튼이 화면 안', top0.lines === 1 && !top0.titleCut && top0.h <= 56 && top0.inside && top0.fits);
  check('위 줄: 이용권 표시가 있어도 한 줄·제목 안 잘림·버튼이 화면 안, 남은 날' + (small ? '은 짧게(D-30·D-365)' : ''),
    [[top1, 30], [top2, 365]].every(([x, n]) => x.lines === 1 && !x.titleCut && x.h <= 56 && x.inside && x.fits && !x.licCut && (small ? x.lic === `D-${n}` : x.lic.startsWith(`이용권 ${n}일 남음`))));
  // 한 칸 화면(폰·세로 태블릿)에서 서버를 보는 동안은 바닥글을 숨긴다 (서버 목록·로그인 화면에는 그대로)
  if (phone) check('한 칸 화면: 서버를 보는 동안 바닥글 숨김', !(await page.isVisible('#main > .foot')));
  // … 서버를 보던 중에 이용권이 끝나 이용권(구매) 화면이 서버 화면을 가리면 바닥글(공식 제품 아님·약관·사업자 정보)이 다시 보여야 한다 (3.6.2 마지막 검토)
  if (phone) {
    const licensePane = (lic) => page.evaluate(async (lic) => {
      const { state } = await import('/state.js');
      const { renderLicensePane } = await import('/license.js');
      state.license = lic;
      renderLicensePane();
    }, lic);
    await licensePane({ active: false, source: 'key', until: Date.now() - 86400e3, forever: false, sessions: 0 });
    const paneFoot = (await page.isVisible('#license-pane')) && (await page.isVisible('#main > .foot'));
    await licensePane({ active: true, source: 'open', until: null, forever: true, sessions: 0 });
    check('한 칸 화면: 서버를 보던 중 이용권 화면이 떠도 바닥글은 보임 (돌아오면 다시 숨김)', paneFoot && !(await page.isVisible('#license-pane')) && !(await page.isVisible('#main > .foot')));
  }

  // 서버 메뉴: 열기 → 아이템 누르기
  await page.waitForSelector('#s-menu:not([hidden])');
  await page.tap('#btn-menu');
  await page.waitForSelector('.dialog .item');
  await page.screenshot({ path: `${S}/shots/touch-${label}-menu.png` });
  check('메뉴 창이 화면 안에 들어감', await page.evaluate(() => { const r = document.getElementById('dialog').getBoundingClientRect(); return r.left >= 0 && r.right <= window.innerWidth + 1 && r.bottom <= window.innerHeight + 1; }));
  await page.locator('.dialog .item', { hasText: '#13' }).first().tap();
  await page.waitForFunction(() => document.getElementById('shade').hidden && document.getElementById('s-menu').hidden, null, { timeout: 8000 });
  check('메뉴 아이템을 눌러 클릭', true);
  // 채팅 줄 메뉴 (3.3.0): 0.6초 길게 누르면 줄 메뉴, 짧게 누르면 안 뜸
  const steveLine = await page.locator('#chat .line', { hasText: '반가워요' }).last().boundingBox();
  const lx = steveLine.x + 40, ly = steveLine.y + steveLine.height / 2;
  await touch('touchStart', [[lx, ly, 1]]);
  await page.waitForTimeout(600);
  await touch('touchEnd', []);
  const longMenu = await page.waitForSelector('.dialog .line-menu', { timeout: 2000 }).then(() => true, () => false);
  if (longMenu) { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }); }
  await touch('touchStart', [[lx, ly, 1]]);
  await page.waitForTimeout(80);
  await touch('touchEnd', []);
  await page.waitForTimeout(800);
  const shortNone = await page.isHidden('#shade');
  if (!shortNone) { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }); }
  console.log('        길게 누르기', longMenu, '· 짧게 누른 뒤 창 없음', shortNone, '· 누른 자리', Math.round(lx), Math.round(ly));
  if (!longMenu || !shortNone) await page.screenshot({ path: `${S}/shots/touch-${label}-linemenu.png` });
  check('길게 누르면 줄 메뉴, 짧게 누르면 안 뜸', longMenu && shortNone);
  // 줄 메뉴의 "그림 글자 정보" 창 (3.5.0): 길게 누르기 → 항목 → 창이 화면 안. 이 시험에는 팩 서버가 없어 진짜 글이 짧으므로
  // 팩이 있는 서버에서 나올 만한 긴 글(긴 줄 80개)로 바꿔 넣고 — 창은 화면 안, 창 자체는 가로로 밀리지 않고(글 칸이 스크롤), 글 칸은 화면 높이의 60% 안
  await touch('touchStart', [[lx, ly, 1]]);
  await page.waitForTimeout(600);
  await touch('touchEnd', []);
  const infoItem = await page.waitForSelector('.dialog .line-menu button:has-text("그림 글자 정보")', { timeout: 2000 }).then(() => true, () => false);
  if (infoItem) await page.locator('.dialog .line-menu button', { hasText: '그림 글자 정보' }).tap();
  const infoShown = infoItem && await page.waitForSelector('.dialog pre.glyph-info', { timeout: 2000 }).then(() => true, () => false);
  const infoFit = infoShown && await page.evaluate(() => {
    const pre = document.querySelector('.dialog pre.glyph-info');
    pre.textContent = Array.from({ length: 80 }, (_, i) => `#${i} U+E1${String(i).padStart(2, '0')} server:rank #FFAA00 → 그림 19×10 h10 [배경(뒤 빈칸)] ` + 'x'.repeat(40)).join('\n');
    const box = document.getElementById('dialog');
    const r = box.getBoundingClientRect();
    return r.left >= -1 && r.top >= -1 && r.right <= window.innerWidth + 1 && r.bottom <= window.innerHeight + 1
      && box.scrollWidth <= box.clientWidth + 1 && pre.scrollWidth > pre.clientWidth
      && pre.getBoundingClientRect().height <= window.innerHeight * 0.6 + 1;
  }) && await fits();
  if (await page.isVisible('#shade')) { await page.keyboard.press('Escape'); await page.waitForSelector('#shade', { state: 'hidden' }); }
  if (!infoFit) await page.screenshot({ path: `${S}/shots/touch-${label}-glyphinfo.png` });
  check('그림 글자 정보 창이 화면 안 (긴 글은 창 안에서 스크롤)', !!infoFit);
  await page.screenshot({ path: `${S}/shots/touch-${label}-chat.png` });

  // 폰이면 목록으로 돌아가는 ← 버튼
  if (phone) {
    await page.tap('#btn-back');
    check('← 로 서버 목록으로', await page.isVisible('#servers') && !(await page.isVisible('#session')));
    check('서버 목록 화면에는 바닥글(공식 제품 아님·약관)', await page.isVisible('#main > .foot'));
    await page.screenshot({ path: `${S}/shots/touch-${label}-list.png` });
  }

  // 이동: 조이스틱을 손가락으로 끌기 + 동시에 점프 누르기
  await add('걷기 서버', WALK_PORT, true);
  await page.tap('#btn-toggle');
  // 좁은 화면이면 이동 탭을 누르고, 넓은 터치 화면(가로 태블릿)은 3단이라 오른쪽 칸에 조이스틱이 이미 보인다 (3.2.0)
  if (wide) check('넓은 터치 화면: 3단이라 탭 없이 조이스틱이 보임', !(await page.isVisible('nav.tabs')) && (await page.isVisible('#stick')) && (await page.isVisible('#p-chat')));
  else await page.tap('[data-tab=move]');
  await page.waitForFunction(() => document.getElementById('pos').textContent.startsWith('X '), null, { timeout: 30000 });
  check('이동 탭이 화면 폭 안에 들어감', await fits());
  // 지도 (3.4.0): 이동 칸 맨 위 — 남는 자리만 쓰고 조이스틱을 밀어내지 않는다
  const mb = await page.locator('#map').boundingBox().catch(() => null);
  const sb = await page.locator('#stick').boundingBox();
  const pm = await page.locator('#p-move').boundingBox();
  console.log('        지도', mb && Math.round(mb.y) + '+' + Math.round(mb.height), '· 조이스틱', Math.round(sb.y) + '+' + Math.round(sb.height), '· 이동 칸', Math.round(pm.y) + '+' + Math.round(pm.height));
  if (label === '폰') check('지도가 조이스틱 위에 160px 넘게 보임', !!mb && mb.height > 160 && mb.y >= pm.y && mb.y + mb.height <= sb.y);
  if (wide) check('지도가 100px 넘게 보이고 조이스틱은 스크롤 없이 칸 안에', !!mb && mb.height > 100 && sb.y + sb.height <= pm.y + pm.height + 1);
  // 가로 태블릿 (3.6.3, 사용자 요청 "1 고치고" — 조이스틱 줄 때문에 지도가 113px 이던 것): 지도가 이동 칸을 거의 다 쓰고,
  // 조이스틱(왼쪽 아래)·점프·웅크리기·문(오른쪽 아래)을 지도 위에 겹친다. 가운데(내 화살표)는 비우고 웨이포인트 단추와 겹치지 않는다
  if (wide) {
    const ov = await page.evaluate(() => {
      const r = (s) => document.querySelector(s).getBoundingClientRect();
      const map = r('.map-box'), pm = r('#p-move'), wps = r('#btn-wps'), zoom = r('.map-zoom');
      const stick = r('#stick'), btns = ['#btn-jump', '#btn-sneak', '#btn-door'].map(r), ctl = [stick, ...btns];
      const cx = map.left + map.width / 2, cy = map.top + map.height / 2;
      const inMap = (c) => c.left >= map.left - 0.5 && c.right <= map.right + 0.5 && c.top >= map.top - 0.5 && c.bottom <= map.bottom + 0.5;
      const near = (c) => cx >= c.left - 10 && cx <= c.right + 10 && cy >= c.top - 10 && cy <= c.bottom + 10; // 내 화살표(지도 가운데) 둘레 10px
      const overlap = (a, b) => a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
      const cut = ['#btn-sneak', '#btn-door'].some((s) => { const e = document.querySelector(s); return e.scrollWidth > e.clientWidth + 1; });
      return { mapW: Math.round(map.width), mapH: Math.round(map.height), pmW: Math.round(pm.width), pmH: Math.round(pm.height), stickW: Math.round(stick.width),
        inMap: ctl.every(inMap), center: ctl.some(near), corners: stick.right < cx && btns.every((c) => c.left > cx), low: ctl.every((c) => c.top > map.top + map.height * 0.35),
        wps: !ctl.some((c) => overlap(c, wps)) && !overlap(wps, zoom), cut,
        scroll: document.getElementById('p-move').scrollHeight > document.getElementById('p-move').clientHeight + 1 };
    });
    console.log('        지도 위 조이스틱', JSON.stringify(ov));
    check('가로 태블릿: 지도가 이동 칸을 거의 다 쓰고 조이스틱·버튼은 지도 아래 양쪽 모서리에 겹침 (가운데·웨이포인트 단추는 비움, 스크롤 없이, 글자 안 잘림)',
      ov.inMap && !ov.center && ov.corners && ov.low && ov.wps && !ov.cut && !ov.scroll && ov.mapH >= ov.pmH - 70 && ov.mapW >= ov.pmW - 30 && ov.stickW >= 96);
    // 가장 긴 단추 글(영어의 철문 닫기 "Close iron door")도 잘리지 않고, 그래도 지도 가운데(내 화살표)는 비워 둔다
    const long = await page.evaluate(() => {
      const btn = document.getElementById('btn-sneak'), old = btn.textContent;
      btn.textContent = 'Close iron door';
      const m = document.querySelector('.map-box').getBoundingClientRect(), r = btn.getBoundingClientRect();
      const res = { cut: btn.scrollWidth > btn.clientWidth + 1, clear: r.left > m.left + m.width / 2 + 10, w: Math.round(r.width) };
      btn.textContent = old;
      return res;
    });
    console.log('        긴 단추 글', JSON.stringify(long));
    check('가로 태블릿: 긴 단추 글(영어 "Close iron door")도 안 잘리고 지도 가운데는 비움', !long.cut && long.clear);
    // 조이스틱과 버튼 사이(지도 아래쪽 가운데)를 누르면 지도가 받는다 — 겹친 줄이 누르기를 가로채지 않는다
    await page.waitForTimeout(1200); // 첫 지도 답
    const mbx = await page.locator('#map').boundingBox();
    await page.tap('#map', { position: { x: mbx.width / 2, y: mbx.height - 24 } });
    const wpT = await page.waitForSelector('.dialog h2', { timeout: 3000 }).then((h) => h.textContent(), () => null);
    if (wpT) { await page.locator('.dialog .actions .ghost').tap(); await page.waitForSelector('#shade', { state: 'hidden' }); }
    check('가로 태블릿: 조이스틱과 버튼 사이의 지도를 누르면 웨이포인트 창', wpT === '웨이포인트 만들기');
    // 낮은 가로 태블릿 (3.6.3 마지막 검토): 실제 크롬은 위 상태 줄·탭 줄·주소창(+ 아래 버튼 줄)을 빼서 Tab S4 가로가 545~590px 높이 → 이동 칸이 낮다.
    // 그때도 조이스틱·버튼이 −·+·웨이포인트 단추를 덮지 않고(누르려다 점프), 칸이 스크롤되지 않고, 가운데는 비우고, 가장 긴 단추 글도 안 잘린다
    for (const h of [600, 550]) {
      await page.setViewportSize({ width: device.viewport.width, height: h });
      await page.waitForTimeout(500);
      const lo = await page.evaluate(() => {
        const r = (s) => document.querySelector(s).getBoundingClientRect();
        const sneak = document.getElementById('btn-sneak'), old = sneak.textContent;
        sneak.textContent = 'Close iron door';
        const map = r('.map-box'), top = [...document.querySelectorAll('.map-zoom button'), document.getElementById('btn-wps')].map((e) => e.getBoundingClientRect());
        const stick = r('#stick'), btns = ['#btn-jump', '#btn-sneak', '#btn-door'].map(r), ctl = [stick, ...btns];
        const cx = map.left + map.width / 2, cy = map.top + map.height / 2;
        const overlap = (a, b) => a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom;
        const pm = document.getElementById('p-move');
        const res = { pmH: Math.round(pm.getBoundingClientRect().height), mapH: Math.round(map.height), stickW: Math.round(stick.width),
          inMap: ctl.every((c) => c.left >= map.left - 0.5 && c.right <= map.right + 0.5 && c.top >= map.top - 0.5 && c.bottom <= map.bottom + 0.5),
          center: ctl.some((c) => cx >= c.left - 10 && cx <= c.right + 10 && cy >= c.top - 10 && cy <= c.bottom + 10),
          cover: ctl.some((c) => top.some((t) => overlap(c, t))),
          cut: ['btn-sneak', 'btn-door'].some((id) => { const e = document.getElementById(id); return e.scrollWidth > e.clientWidth + 1 || e.scrollHeight > e.clientHeight + 1; }),
          scroll: pm.scrollHeight > pm.clientHeight + 1 };
        sneak.textContent = old;
        return res;
      });
      console.log(`        높이 ${h}px`, JSON.stringify(lo));
      check(`낮은 가로 태블릿(높이 ${h}px): 조이스틱·버튼이 −·+·웨이포인트 단추를 안 덮고 스크롤 없이, 가운데는 비우고 긴 단추 글도 안 잘림`,
        lo.inMap && !lo.center && !lo.cover && !lo.cut && !lo.scroll);
    }
    await page.setViewportSize(device.viewport);
    await page.waitForTimeout(500);
  }
  // 폰·세로 태블릿(한 칸)은 예전처럼 지도 아래 조이스틱 줄
  if (!wide && mb) check('한 칸 화면: 조이스틱 줄은 지도 아래 그대로', sb.y >= mb.y + mb.height - 0.5);
  // 웨이포인트 (3.4.0): 지도를 손가락으로 누르면 그 칸의 웨이포인트 창 (화면 안에 들어가야 함)
  if (label === '폰' && mb) {
    await page.waitForTimeout(1200); // 첫 지도 답
    await page.tap('#map', { position: { x: mb.width / 2 + 30, y: mb.height / 2 } });
    const wpTitle = await page.waitForSelector('.dialog h2', { timeout: 3000 }).then((h) => h.textContent(), () => null);
    const wpFits = wpTitle ? await page.evaluate(() => { const r = document.getElementById('dialog').getBoundingClientRect(); return r.left >= 0 && r.right <= window.innerWidth + 1; }) : false;
    await page.screenshot({ path: `${S}/shots/touch-${label}-waypoint.png` });
    if (wpTitle) { await page.locator('.dialog .actions .ghost').tap(); await page.waitForSelector('#shade', { state: 'hidden' }); }
    console.log('        웨이포인트 창', wpTitle, '· 화면 안', wpFits);
    check('지도를 누르면 웨이포인트 창', wpTitle === '웨이포인트 만들기' && wpFits);
  }
  const coord = async () => { const t = (await page.textContent('#pos')).split('·'); return { x: parseFloat(t[0].replace('X', '')), z: parseFloat(t[2].replace('Z', '')) }; };
  const p0 = await coord();
  const box = await page.locator('#stick').boundingBox();
  const cx = box.x + box.width / 2, cy = box.y + box.height / 2;
  const moves = [];
  page.on('request', (r) => { if (r.method() === 'POST' && r.url().endsWith('/move')) moves.push(JSON.parse(r.postData() || '{}')); });
  await touch('touchStart', [[cx, cy, 1]]);
  await touch('touchMove', [[cx + box.width / 2 - 6, cy, 1]]); // 오른쪽(동쪽)으로 끝까지
  await page.waitForTimeout(700);
  // 조이스틱을 누른 채 다른 손가락으로 점프
  const jb = await page.locator('#btn-jump').boundingBox();
  await touch('touchStart', [[cx + box.width / 2 - 6, cy, 1], [jb.x + jb.width / 2, jb.y + jb.height / 2, 2]]);
  await page.waitForTimeout(250);
  const jumpOn = await page.evaluate(() => document.getElementById('btn-jump').classList.contains('on'));
  await page.screenshot({ path: `${S}/shots/touch-${label}-move.png` });
  await touch('touchEnd', [[cx + box.width / 2 - 6, cy, 1]]); // 점프 손가락만 뗌
  await page.waitForTimeout(500);
  await touch('touchEnd', []);
  await page.waitForTimeout(900);
  const p1 = await coord();
  await page.waitForTimeout(1200);
  const p2 = await coord();
  console.log('        x', p0.x, '→', p1.x, '→', p2.x);
  check('조이스틱을 손가락으로 끌어 걷기', p1.x - p0.x > 3);
  // 3.7.0: 입력 녹음 {run, from, f: [[틱 수, 동, 남, 비트(1 점프)]…], end} — 걷는 중에 점프만 더 눌린 틱이 있고, 다 떼고 멈추면 end
  const frames = moves.flatMap((m) => m.f || []);
  console.log('        조이스틱 녹음: 조각', moves.length, '· 동쪽', frames.some((x) => x[1] >= 80), '· 동쪽+점프', frames.some((x) => x[1] >= 80 && x[3] === 1), '· 마지막', JSON.stringify(moves.at(-1)));
  check('조이스틱을 누른 채 점프 버튼도 눌림', jumpOn && frames.some((x) => x[1] >= 80 && x[3] === 0) && frames.some((x) => x[1] >= 80 && x[3] === 1) && moves.at(-1).end === true);
  check('손을 떼면 멈춤', p1.x === p2.x);
  check('조이스틱을 끌어도 화면이 스크롤되지 않음', await page.evaluate(() => window.scrollY === 0 && document.getElementById('p-move').scrollTop === 0));
  // 웅크리기 버튼 (3.1.0): 눌러서 켜고 끔, 켜 둔 동안 이동과 같은 주기로 다시 보냄 (클라우드는 1.5초 동안 소식이 없으면 푼다)
  moves.length = 0;
  await page.tap('#btn-sneak');
  await page.waitForTimeout(1600);
  const sneakSends = moves.filter((m) => m.sneak === true && !m.run).length;
  const sneakLabel = await page.textContent('#btn-sneak');
  await page.tap('#btn-sneak');
  await page.waitForTimeout(500);
  console.log('        웅크리기 켠 동안 보낸 수', sneakSends, '·', sneakLabel);
  check('웅크리기 버튼: 켜 둔 동안 다시 보내고 다시 누르면 끔', sneakSends >= 3 && sneakLabel.includes('웅크리는 중') && moves.length > 0 && moves[moves.length - 1].sneak === false);
  check('문·NPC 버튼: 손이 닿는 것이 없으면 흐리게', (await page.isVisible('#btn-door')) && (await page.isDisabled('#btn-door')) && (await page.textContent('#btn-door')) === '문 · NPC');
  // 이 버튼에 나오는 글은 모두 안 잘린다 (3.14.0 — 문과 NPC 가 번갈아, 영어의 "Close iron door" 가 가장 길다)
  const cutTexts = await page.evaluate(() => { const b = document.getElementById('btn-door'), old = b.textContent;
    const cut = ['문 · NPC', 'NPC 누르기', '철문 닫기', 'Door · NPC', 'Use NPC', 'Close iron door'].filter((s) => { b.textContent = s; return b.scrollWidth > b.clientWidth + 1 || b.scrollHeight > b.clientHeight + 1; });
    b.textContent = old; return cut; });
  console.log('        잘린 글', JSON.stringify(cutTexts));
  check('문·NPC 버튼: 나올 수 있는 글이 모두 안 잘림', cutTexts.length === 0);

  // 세로로 든 큰 태블릿(834px, iPad Pro 11)도 한 칸: 3단이면 오른쪽 칸이 260px 안팎이라 웅크리기·문 단추 글자가 잘렸다 (3.6.2)
  if (label === '태블릿') {
    await page.setViewportSize({ width: 834, height: 1112 });
    await page.waitForTimeout(400);
    const one = await page.evaluate(() => getComputedStyle(document.querySelector('#session > .tabs')).display !== 'none');
    if (one) { await page.tap('#session > .tabs [data-tab=move]'); await page.waitForTimeout(300); }
    const cut = await page.evaluate(() => ['btn-sneak', 'btn-door'].some((id) => { const b = document.getElementById(id); return b.scrollWidth > b.clientWidth + 1; }));
    console.log('        834px 세로: 한 칸', one, '· 단추 글자 잘림', cut);
    check('세로로 든 큰 태블릿(834px)도 한 칸, 이동 버튼 글자가 안 잘림', one && !cut);
    await page.setViewportSize(device.viewport);
  }

  check('브라우저 오류 없음', problems.length === 0);
  if (problems.length) console.log(problems);
  await page.tap('#btn-toggle');
  await page.tap('.dialog .actions .primary');
  // 계정을 지워 둔다 (다음 기기 시험이 서버별 계정 수 제한에 걸리지 않게)
  await page.evaluate(() => fetch('/api/account', { method: 'DELETE', headers: { 'X-Jamsu': '1' } }));
  await ctx.close();
}

(async () => {
  const browser = await chromium.launch();
  const results = [];
  await run(browser, '폰', devices['Galaxy S9+'], results);
  await run(browser, '태블릿', devices['Galaxy Tab S4'], results);
  await run(browser, '가로 태블릿', devices['Galaxy Tab S4 landscape'], results, true);
  const failed = results.filter((r) => !r[1]);
  console.log('RESULT touch ' + (results.length - failed.length) + '/' + results.length + (failed.length ? ' 실패: ' + failed.map((f) => f[0]).join(', ') : ''));
  await browser.close();
  process.exit(failed.length ? 1 : 0);
})().catch((e) => { console.error('FAIL', e.message.split('\n')[0]); process.exit(1); });
