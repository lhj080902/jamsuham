// 웹의 게임(3.10.0)·폰 앱(3.11.0) 연결 시험 (Playwright + 가짜 게임·가짜 폰). 모드와 앱 대신 이 파일의 Game·Phone 이 코드로 연결하고, 가벼운 소식을 읽고, 들어가 있는 서버를 알린다:
// 계정 창의 [게임·앱 연결](모드 받기·연결 코드·시간이 지남·시계가 틀린 컴퓨터), 기기 줄의 '운영 허용', 목록의 "게임에서 플레이 중"·"폰에서 잠수 중"·"폰이 쉬는 중",
// 게임·폰이 있는 서버의 잠수 켜기(묻기·다음부터 묻지 않기·이어서 온 다른 거절), 폰 잠수 끊기, ⚙ 설정의 스위치, 폰 폭, 영어.
// 먼저 띄울 것 (web-ui-test.js 와 같음): 시험 MC 서버 `node server.js 1.21.4 25570 stay`,
// 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true,
// admins=50776f19-f0ac-31b6-a819-3ca65b299bb5 = 시험 닉네임 WebAdmin)
// 실행: node web-link-test.js <스크린샷 폴더>   → 끝줄 `RESULT link n/n`. (연결 코드는 회원마다 10분에 10번 — 한 번 돌릴 때 WebAdmin 은 4번 만든다.) 코드·토큰은 찍지 않는다.
// 아이폰 사파리의 엔진으로: ENGINE=webkit (먼저 npx playwright install webkit)
const ENGINE = process.env.ENGINE || 'chromium';
const engine = require('playwright')[ENGINE];
const fs = require('fs');
const S = process.argv[2];
const BASE = 'http://127.0.0.1:18787/';
const PHONE = { viewport: { width: 360, height: 640 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true };
const DESKTOP = { viewport: { width: 1280, height: 800 }, deviceScaleFactor: 1 };
const LABEL = '게임 · 26.4.1 (Windows)', APP_LABEL = '앱 · Galaxy S24';
const GAME = { client: 'game', version: '26.4.1', os: 'Windows' }, APP = { client: 'app', device: 'Galaxy S24' };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const newRun = () => 'run-' + Math.random().toString(36).slice(2, 12).padEnd(10, '0');

/** 코드를 토큰으로 바꾼다 (게임이나 앱에서 코드를 적고 [연결] 을 누른 것) */
async function claim(code, who = GAME) {
  const r = await fetch(BASE + 'api/link/claim', { method: 'POST', headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: JSON.stringify({ code, ...who }) });
  const o = await r.json().catch(() => ({}));
  return { status: r.status, error: o.error, token: o.token, name: o.member && o.member.name };
}

/** 켜 둔 게임 하나 (켤 때마다 새 run). takeover 를 받으면 [leaveAfter] ms 뒤 서버에서 나온다 */
class Game {
  constructor(token, leaveAfter = 300) {
    this.token = token;
    this.run = newRun();
    this.leaveAfter = leaveAfter;
    this.events = [];
    this.stop = new AbortController();
    this.closed = this.read().catch(() => {});
  }
  headers() { return { Authorization: 'Bearer ' + this.token, 'X-Jamsu': '1', 'Content-Type': 'application/json' }; }
  async read() {
    const r = await fetch(`${BASE}api/events?only=control&run=${this.run}`, { headers: this.headers(), signal: this.stop.signal });
    if (r.status !== 200) { this.events.push(['refused', r.status]); return; }
    let buf = '';
    const text = new TextDecoder();
    for await (const part of r.body) {
      buf += text.decode(part, { stream: true });
      for (let i = buf.indexOf('\n\n'); i >= 0; i = buf.indexOf('\n\n')) {
        const block = buf.slice(0, i);
        buf = buf.slice(i + 2);
        const name = (block.match(/^event: ?(.*)$/m) || [])[1];
        if (!name) continue;
        const data = JSON.parse((block.match(/^data: ?(.*)$/m) || [null, '{}'])[1]);
        this.events.push([name, data]);
        if (name === 'takeover') setTimeout(() => this.leave(data), this.leaveAfter);
        if (name === 'resume') this.play(data.sid);
      }
    }
  }
  got(name) { return this.events.filter((e) => e[0] === name).map((e) => e[1]); }
  async wait(name, ms = 5000) {
    for (const end = Date.now() + ms; Date.now() < end; await sleep(50)) if (this.got(name).length) return true;
    return false;
  }
  async post(path, body) {
    const r = await fetch(BASE + 'api/' + path, { method: 'POST', headers: this.headers(), body: JSON.stringify(body) });
    return { status: r.status, ...(await r.json().catch(() => ({}))) };
  }
  /** 서버에 들어갔다([sid]) / 나왔다(null) */
  play(sid) { return this.post('presence', { run: this.run, playing: sid }); }
  leave() { return this.play(null); }
  async quit() { await this.play(null).catch(() => {}); this.stop.abort(); await this.closed; }
}

/** 폰 앱 하나: 소식 연결은 하나이고 잠수마다 새 번호를 쓴다. 게임에 비켜 줄 때는 쉬는 중이라고, 그 밖에는 나왔다고 답한다 */
class Phone extends Game {
  seat = newRun();
  /** [sid] 에서 폰 잠수를 켠다 */
  afk(sid) { this.seat = newRun(); this.events.length = 0; return this.play(sid); }
  play(sid, more) { this.on = !!sid; return this.post('presence', { run: this.seat, playing: sid, ...more }); }
  /** 답하기 전에 그 잠수를 껐거나 새로 켰으면 답하지 않는다 */
  leave(d) { return this.on && d.run === this.seat ? (d.by === 'game' ? this.play(d.sid, { rest: true }) : this.play(null)) : null; }
}

(async () => {
  fs.mkdirSync(S + '/shots', { recursive: true });
  const browser = await engine.launch();
  const results = [];
  const problems = [];
  const games = [];
  const check = (name, pass) => { results.push([name, !!pass]); console.log((pass ? '  통과  ' : '  실패  ') + name); };
  const note = (...a) => console.log('        ', ...a.map((x) => (typeof x === 'string' ? x : JSON.stringify(x))));
  const papi = (pg, method, p, body) => pg.evaluate(([method, p, body]) => fetch('/api/' + p, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body ? JSON.stringify(body) : undefined })
    .then(async (r) => ({ status: r.status, json: await r.json().catch(() => null) })), [method, p, body]);
  const until = (pg, fn, arg, ms = 5000) => pg.waitForFunction(fn, arg, { timeout: ms }).then(() => true, () => false);
  /** 화면 사진 (창이 다 나타난 뒤에, 앞에 띄운 알림은 치우고) */
  const shot = async (pg, name) => { await pg.evaluate(() => { document.getElementById('toast').hidden = true; }); await sleep(200); await pg.screenshot({ path: `${S}/shots/link-${name}.png` }); };

  /** 새 브라우저 창에서 [name] 으로 로그인하고 [servers] = [[id, 이름, 포트]…] 를 넣은 본 화면. [init] = 페이지의 코드보다 먼저 돌 것 */
  async function open(name, device, servers = [], init) {
    const ctx = await browser.newContext({ locale: 'ko-KR', colorScheme: 'dark', ...(ENGINE === 'chromium' ? { permissions: ['clipboard-read', 'clipboard-write'] } : {}), ...device });
    if (init) await ctx.addInitScript(init);
    const pg = await ctx.newPage();
    pg.setDefaultTimeout(8000);
    await pg.goto(BASE);
    await pg.waitForSelector('#login:not([hidden])');
    await papi(pg, 'POST', 'login/dev', { name });
    await papi(pg, 'POST', 'terms', { version: 2, age: 'adult' });
    await papi(pg, 'POST', 'settings', { seenNotes: (await papi(pg, 'GET', 'info')).json.version }); // 업데이트 뒤 처음 열 때의 패치노트 창이 앞을 가리지 않게
    for (const [id, title, port] of servers) await papi(pg, 'PUT', 'servers/' + id, { name: title, address: '127.0.0.1:' + port, walkOnJoin: false });
    watch(pg, name);
    await ready(pg, servers.length);
    return pg;
  }
  function watch(pg, name) {
    pg.on('pageerror', (e) => problems.push(name + ' pageerror: ' + e.message));
    // (409·403 = 시험에서 일부러 거절한 것, stylesheet = 사파리의 엔진에서 화면 사진을 찍을 때 도구가 넣는 것)
    pg.on('console', (m) => { if (m.type() === 'error' && !/status of (409|403)|^Refused to apply a stylesheet/.test(m.text())) problems.push(name + ' console: ' + m.text()); });
  }
  async function ready(pg, n) {
    await pg.goto(BASE);
    await pg.waitForSelector('#main:not([hidden])');
    if (n) await pg.waitForFunction((n) => document.querySelectorAll('.server').length === n, n);
  }
  const closed = (pg) => pg.waitForSelector('#shade', { state: 'hidden', timeout: 3000 }).then(() => true, () => false);
  const esc = async (pg) => { await pg.keyboard.press('Escape'); return closed(pg); };
  /** 지금 떠 있는 창의 단추 [text] */
  const btn = (pg, text) => pg.locator('#dialog button', { hasText: new RegExp('^' + text + '$') });
  const title = (pg) => pg.evaluate(() => { const h = document.querySelector('#dialog h2'); return h && !document.getElementById('shade').hidden ? h.textContent : null; });
  const dialogText = (pg) => pg.evaluate(() => document.getElementById('dialog').textContent);
  /** 창의 글이 옆으로 넘치지 않는가 */
  const fits = (pg) => pg.evaluate(() => { const d = document.getElementById('dialog'); return d.scrollWidth <= d.clientWidth && [...d.querySelectorAll('*')].every((e) => !e.getClientRects().length || e.getBoundingClientRect().right <= d.getBoundingClientRect().right + 1); });
  /** 서버 머리의 폰 표시 줄이 화면 안에 있고, 글과 [끊기] 가 잘리거나 겹치지 않는가 */
  const stripFits = (pg) => pg.evaluate(() => {
    const t = document.getElementById('s-phone-text'), b = document.getElementById('btn-phone-stop');
    if (!t || !b || !b.getClientRects().length) return false;
    const r = b.getBoundingClientRect(), oneLine = parseFloat(getComputedStyle(b).fontSize) * 2;
    return r.right <= innerWidth && b.scrollWidth <= b.clientWidth && r.height - parseFloat(getComputedStyle(b).paddingTop) * 2 < oneLine && t.scrollWidth <= t.clientWidth && t.getBoundingClientRect().right <= r.left && document.documentElement.scrollWidth <= innerWidth;
  });
  const account = async (pg) => {
    await pg.click('#btn-account');
    await pg.waitForFunction(() => document.querySelector('#lic-section') && !document.querySelector('#lic-section .loading'));
  };
  const me = async (pg) => (await papi(pg, 'GET', 'me')).json;
  const linkedOf = async (pg, ...kinds) => (await me(pg)).devices.filter((d) => kinds.includes(d.kind));
  const gameOf = (pg) => linkedOf(pg, 'game');
  /** 코드 창의 코드·남은 시간 */
  const codeWindow = async (pg) => { await pg.waitForSelector('#dialog .code'); return pg.evaluate(() => ({ code: document.querySelector('#dialog .code').textContent.trim(), left: document.querySelector('#dialog .code-left').textContent })); };
  /** [복사] 가 코드의 오른쪽, 같은 줄에 있는가 */
  const copyBeside = (pg) => pg.evaluate(() => {
    const code = document.querySelector('#dialog .code'), copy = [...document.querySelectorAll('#dialog button')].find((b) => ['복사', 'Copy'].includes(b.textContent));
    if (!code || !copy) return false;
    const a = code.getBoundingClientRect(), b = copy.getBoundingClientRect();
    return b.left >= a.right && b.left - a.right < 20 && b.top < a.bottom && b.bottom > a.top;
  });
  const seconds = (left) => { const m = left.match(/^(?:(\d+)분 )?(\d+)초 남았습니다$/); return m ? (+m[1] || 0) * 60 + +m[2] : -1; };
  const button = (pg) => pg.evaluate(() => { const b = document.getElementById('btn-toggle'); return { text: b.textContent, locked: b.disabled }; });
  const row = (pg, i) => pg.evaluate((i) => { const r = document.querySelectorAll('.server')[i]; const w = r.querySelector('.where'); return { st: r.querySelector('.st').textContent, on: !!r.querySelector('.st.on'), where: w && w.textContent }; }, i);
  /** [i] 번째 줄의 "어디에서 하는 중" 글 모두 */
  const wheres = (pg, i) => pg.evaluate((i) => [...document.querySelectorAll('.server')[i].querySelectorAll('.where')].map((w) => w.textContent), i);
  /** 서버 머리 아래의 알림: 게임, 폰, 폰의 단추 (안 보이면 null). [below] = 폰이 게임 아래에 있는가 */
  const strips = (pg) => pg.evaluate(() => {
    const see = (id) => { const e = document.getElementById(id); return e && e.getClientRects().length ? e : null; };
    const game = see('s-presence'), phone = see('s-phone-text'), stop = see('btn-phone-stop');
    return { game: game && game.textContent, phone: phone && phone.textContent, stop: stop && stop.textContent, below: !!game && !!phone && phone.getBoundingClientRect().top >= game.getBoundingClientRect().bottom };
  });
  const online = (pg) => until(pg, () => document.getElementById('s-status').textContent.startsWith('접속 중 ·'), null, 20000); // ('접속 중…' 은 아직 연결하는 중)
  const off = async (pg) => { await pg.click('#btn-toggle'); await btn(pg, '끊기').click(); return until(pg, () => document.getElementById('btn-toggle').textContent === '시작', null, 8000); };
  const turnOn = async (token, leaveAfter, Kind = Game) => { const g = new Kind(token, leaveAfter); games.push(g); await g.wait('hello'); return g; };

  try {
    // ------------------------------------------------------------ 로그인하기 전 (3.11.1): 어느 서버에서 되는지 보이고, 모드는 누구나 받는다
    /** 이 창에는 클라우드 잠수가 [servers] 에서만 되는 것으로 보이게 (시험 서버는 모든 서버를 열어 둔다) */
    const onlyOn = (pg, ...servers) => pg.route('**/api/site', async (r) => { const a = await r.fetch(); await r.fulfill({ response: a, json: { ...(await a.json()), servers } }); });
    const visitor = await (await browser.newContext({ locale: 'ko-KR', colorScheme: 'dark', ...PHONE })).newPage();
    visitor.on('pageerror', (e) => problems.push('손님 pageerror: ' + e.message));
    const front = async () => {
      await visitor.goto(BASE);
      await visitor.waitForSelector('#plans .plan');
      return visitor.evaluate(() => {
        const see = (id) => { const e = document.getElementById(id); return e && e.getClientRects().length ? e.textContent : null; };
        return { servers: see('login-servers'), mod: see('btn-mod'), fits: document.documentElement.scrollWidth <= innerWidth };
      });
    };
    const frontAny = await front();
    await onlyOn(visitor, 'dose.kr');
    const frontDose = await front();
    await shot(visitor, 'login');
    note('로그인 화면: 모든 서버', frontAny, '· 도스온라인만', frontDose);
    check('로그인 화면: 잠수할 수 있는 서버가 정해져 있으면 보임 (모두 되면 안 보임)', frontAny.servers === null && !!frontDose.servers && frontDose.servers.includes('dose.kr') && frontDose.fits);
    await visitor.click('#btn-mod', { timeout: 2000 }).catch(() => {});
    const taken = await visitor.waitForSelector('#dialog a.button', { timeout: 2000 }).then(() => visitor.evaluate(() => {
      const d = document.getElementById('dialog');
      return { href: d.querySelector('a.button').href, buttons: [...d.querySelectorAll('.actions button')].map((b) => b.textContent), last: d.querySelector('.steps li:last-child').textContent, wide: d.scrollWidth > d.clientWidth };
    }), () => null);
    await shot(visitor, 'login-mod');
    note('로그인하지 않고 모드 받기', frontDose.mod, taken);
    check('로그인하지 않아도 모드 받기: 파일 주소, 코드는 로그인한 뒤에 만들라는 안내', frontDose.mod === '마인크래프트 모드 받기' && !!taken && taken.href.endsWith('/releases/download/mod/jamsucraft-26.4.1.jar') &&
      taken.buttons.join() === '닫기' && /로그인/.test(taken.last) && !taken.wide);
    await visitor.context().close();

    const pc = await open('WebAdmin', DESKTOP, [['g1', '바다마을', 25570], ['g2', '숲마을', 25999]]); // (g2 는 정말로 접속하지 않는다 — 주소가 같으면 그 줄에도 "플레이 중" 이 나온다)
    // 앞에 돌린 시험이 남긴 것
    for (const d of await linkedOf(pc, 'game', 'app')) await papi(pc, 'POST', `devices/${d.id}/revoke`, {});
    for (const id of ['g1', 'g2']) await papi(pc, 'POST', `servers/${id}/stop`, {});
    await papi(pc, 'POST', 'settings', { takeNoAsk: false, lang: 'system' });
    await until(pc, () => document.documentElement.lang === 'ko');
    const tab = await pc.context().newPage(); // 같은 회원의 다른 창
    watch(tab, 'WebAdmin 다른 창');
    await ready(tab, 2);

    // ------------------------------------------------------------ 서버 추가 창: 클라우드에서 되는 서버
    const addServer = async () => {
      await pc.click('#btn-add');
      await pc.waitForSelector('#dialog textarea');
      const o = await pc.evaluate(() => ({ hint: [...document.querySelectorAll('#dialog .hint')].map((x) => x.textContent).find((x) => x.includes('클라우드')) || null, address: document.querySelectorAll('#dialog input')[1].placeholder }));
      await esc(pc);
      await sleep(200); // 창을 닫으며 기록을 되돌리는 것(history.go)이 다음 주소로 가는 것과 겹치지 않게
      return o;
    };
    const anyServer = await addServer();
    await onlyOn(pc, 'dose.kr');
    await ready(pc, 2);
    const doseOnly = await addServer();
    await pc.unroute('**/api/site');
    await ready(pc, 2);
    note('서버 추가 창: 모든 서버', anyServer, '· 도스온라인만', doseOnly);
    check('서버 추가 창: 클라우드에서 되는 서버를 알림 (모두 되면 없음)', anyServer.hint === null && anyServer.address === 'play.example.kr' && !!doseOnly.hint && doseOnly.hint.includes('dose.kr') && doseOnly.address === 'dose.kr');

    // ------------------------------------------------------------ 모드 받기 → 연결 코드
    await account(pc);
    const block = await pc.evaluate(() => { const b = document.getElementById('link-section'); return b && { text: b.textContent, buttons: [...b.querySelectorAll('button')].map((x) => x.textContent) }; });
    note('게임·앱 연결 칸', block);
    check('계정 창: [게임·앱 연결] 칸의 설명과 단추 둘', !!block && block.text.includes('게임·앱 연결') && ['게임이나 폰 앱에서도 잠수를 켜고 끌 수 있습니다.', '잠수 중인 서버에 바로 들어'].every((x) => block.text.includes(x)) && block.buttons.join() === '모드 받기,연결 코드 만들기');
    await pc.locator('#link-section').scrollIntoViewIfNeeded();
    await shot(pc, 'account');
    await btn(pc, '모드 받기').click();
    await pc.waitForSelector('#dialog .choices');
    const mod = () => pc.evaluate(() => {
      const d = document.getElementById('dialog'), a = d.querySelector('a.button');
      return { on: [...d.querySelectorAll('.choice.on')].map((x) => x.textContent), all: [...d.querySelectorAll('.choice')].map((x) => x.textContent), text: a.textContent, href: a.href, target: a.target, rel: a.rel,
        links: [...d.querySelectorAll('a:not(.button)')].map((x) => [x.href, x.target, x.rel].join(' ')), color: getComputedStyle(a).color, accent: getComputedStyle(d.querySelector('.choice.on')).color };
    });
    const m1 = await mod();
    const jar = (v) => `https://github.com/lhj080902/jamsuham/releases/download/mod/jamsucraft-${v}.jar`;
    await shot(pc, 'mod');
    await btn(pc, '1\\.21\\.4').click();
    const m2 = await mod();
    const steps = await dialogText(pc);
    note('모드 받기', m1, '· 1.21.4 를 고르면', m2.on, m2.text);
    check('모드 받기: 다섯 버전, 처음에는 가장 새 것', m1.all.join() === '1.20.1,1.21.4,26.3,26.4,26.4.1' && m1.on.join() === '26.4.1' && m1.href === jar('26.4.1'));
    check('모드 받기: 버전을 고르면 그 버전의 파일을 새 탭으로', m2.on.join() === '1.21.4' && m2.href === jar('1.21.4') && m2.text.includes('1.21.4') && m2.target === '_blank' && m2.rel === 'noopener' && m2.color === m2.accent);
    check('모드 받기: 넣는 법 (Fabric Loader·Fabric API 주소, mods 폴더)', ['https://fabricmc.net/use/installer/ _blank noopener', 'https://modrinth.com/mod/fabric-api _blank noopener'].every((x) => m2.links.includes(x)) && /mods/.test(steps));

    await btn(pc, '연결 코드 만들기').click();
    const c1 = await codeWindow(pc);
    const codeText = await dialogText(pc);
    await shot(pc, 'code');
    await sleep(2000);
    const c2 = await codeWindow(pc);
    note('남은 시간', c1.left, '→', c2.left);
    check('연결 코드 창: 코드 8자와 남은 시간 (5분에서 줄어듦)', /^[A-HJKMNP-TV-Z2-9]{4}-[A-HJKMNP-TV-Z2-9]{4}$/.test(c1.code) && seconds(c1.left) >= 295 && seconds(c1.left) <= 300 && seconds(c2.left) <= seconds(c1.left) - 2 && c2.code === c1.code);
    const ways = await pc.evaluate(() => [...document.querySelectorAll('#dialog .steps li')].map((x) => x.textContent));
    note('적는 곳', ways);
    check('연결 코드 창: 적는 곳 두 줄 (게임, 앱)', ways.length === 2 && ways[0].startsWith('게임: ') && ways[0].includes('[잠수크래프트]') && ways[1].startsWith('앱: ') && ways[1].includes('설정') && ways[1].includes("'웹·게임 연결'"));
    check('연결 코드 창: 알게 되는 것·알려 주지 말라는 글', ['연결하면 내 서버 목록과 상태가 게임이나 앱에 보이고, 목록에 있는 서버에 게임이나 폰으로 들어가 있는지를 잠수크래프트가 알게 됩니다.', '이 코드를 다른 사람에게 알려 주지 마세요.'].every((x) => codeText.includes(x)));
    check('연결 코드 창: [복사] 는 코드 바로 옆', await copyBeside(pc));
    await btn(pc, '복사').click();
    // (사파리의 엔진은 시험에서 클립보드를 읽지 못해 알림으로만 본다)
    const copied = await until(pc, () => document.getElementById('toast').textContent === '복사했습니다') && (ENGINE !== 'chromium' || await pc.evaluate(() => navigator.clipboard.readText()) === c1.code);
    check('연결 코드 창: [복사]', copied && (await title(pc)) !== null);

    const seen = until(tab, (label) => document.getElementById('toast').textContent.startsWith('이 계정에 새 기기가 로그인했습니다: ' + label), LABEL);
    const linked = await claim(c1.code);
    const gone = await closed(pc);
    const said = await pc.evaluate(() => (document.getElementById('toast').hidden ? '' : document.getElementById('toast').textContent));
    note('연결', linked.status, linked.name, '· 알림', said);
    check('게임이 코드로 연결 → 창이 저절로 닫히고 알림', linked.status === 200 && linked.name === 'WebAdmin' && gone && said === '연결했습니다: ' + LABEL);
    check('코드 창이 없는 다른 창에는 지금처럼 새 기기 알림', await seen);

    // ------------------------------------------------------------ 기기 목록과 '운영 허용'
    const devices = (pg) => pg.evaluate(() => [...document.querySelectorAll('#dialog .device')].map((d) => { const c = d.querySelector('label.check'); return { text: d.textContent, ops: c && c.textContent, on: c && c.querySelector('input').checked, out: !!d.querySelector('button') }; }));
    const opsBox = '#dialog .device label.check input';
    await account(pc);
    const d1 = await devices(pc);
    note('기기', d1);
    const mine = d1.filter((d) => d.text.includes(LABEL));
    check('기기 목록: 연결한 게임이 보이고 [로그아웃] 이 있음', mine.length === 1 && mine[0].out);
    check("기기 목록: '운영 허용' 은 게임에만, 처음은 꺼짐 (주인)", mine.length === 1 && mine[0].ops === '운영 허용' && mine[0].on === false && d1.filter((d) => d.ops).length === 1);
    await pc.click(opsBox);
    const askOps = await dialogText(pc);
    await sleep(400);
    await shot(pc, 'ops-ask');
    await btn(pc, '취소').click();
    const back = await until(pc, () => document.querySelector('#dialog .device label.check input'));
    const stay = back && !(await pc.isChecked(opsBox)) && !(await gameOf(pc))[0].ops;
    check("'운영 허용' 을 켜면 묻고, [취소] 면 꺼진 채 계정 창으로", askOps.includes('이 컴퓨터를 쓰는 사람은 운영 기능(입금 확인, 회원 기간 조정)을 쓸 수 있습니다. 켤까요?') && stay);
    await pc.click(opsBox);
    await sleep(400); // (창이 뜬 바로 뒤의 누름은 받지 않는다)
    await btn(pc, '켜기').click();
    const onNow = await until(pc, () => { const c = document.querySelector('#dialog .device label.check input'); return c && c.checked; });
    const seenAt = await until(pc, () => { const d = document.getElementById('dialog').getBoundingClientRect(), r = document.querySelector('#dialog .device label.check').getBoundingClientRect(); return r.top >= d.top && r.bottom <= d.bottom; });
    await shot(pc, 'ops');
    const opsOn = (await gameOf(pc))[0].ops;
    await pc.click(opsBox);
    let opsOff = true;
    for (let i = 0; i < 40 && opsOff; i++) { opsOff = (await gameOf(pc))[0].ops; await sleep(50); }
    check("'운영 허용': 켜면 서버에도 켜지고 그 줄이 보이는 채로, 끌 때는 묻지 않음", onNow && seenAt && opsOn === true && opsOff === false && (await title(pc)) === '계정');
    // 거절되면 이유를 알리고 스위치는 그대로
    await pc.route('**/api/devices/*/ops', (r) => r.fulfill({ status: 403, contentType: 'application/json', body: JSON.stringify({ error: 'not_allowed', message: '시험용 거절입니다' }) }));
    await pc.click(opsBox);
    await sleep(400);
    await btn(pc, '켜기').click();
    const refused = await until(pc, () => document.getElementById('toast').textContent === '시험용 거절입니다' && !document.getElementById('toast').hidden);
    const kept = await until(pc, () => { const c = document.querySelector('#dialog .device label.check input'); return c && !c.checked; });
    await pc.unroute('**/api/devices/*/ops');
    check("'운영 허용' 이 거절되면 서버의 이유를 알리고 스위치는 꺼진 채", refused && kept);
    await esc(pc);

    // ------------------------------------------------------------ 게임에서 플레이 중
    await pc.locator('.server').first().click();
    const g1 = await turnOn(linked.token, 1200);
    const joined = await g1.play('g1');
    await until(pc, () => document.querySelector('.server .where.game'));
    const r1 = await row(pc, 0), r2 = await row(pc, 1);
    const head = await pc.evaluate(() => (document.getElementById('s-presence').hidden ? '' : document.getElementById('s-presence').textContent));
    await shot(pc, 'playing');
    note('플레이 중', joined, r1, '· 다른 서버', r2, '· 머리', head);
    check('게임이 서버에 들어가면 그 줄과 서버 머리에 "게임에서 플레이 중"', joined.status === 200 && r1.where === '🖥 게임에서 플레이 중' && r2.where === null && head === '🖥 게임에서 플레이 중');

    // 갑자기 꺼진 게임의 표시는 한동안(150초) 남는다 — 같은 PC 에서 다시 켜서 들어오면 앞의 것을 대신하고, 다른 PC 에서 들어오면 둘이 되지만 글은 한 번만
    const playing = async (n) => {
      let seen;
      for (const end = Date.now() + 5000; Date.now() < end && seen !== n; await sleep(100)) seen = await pc.evaluate(() => import('/state.js').then((x) => x.state.presence.filter((p) => p.holder === 'game').length));
      return seen === n;
    };
    const again = await turnOn(linked.token);
    await again.play('g1');
    await sleep(500);
    const one = await playing(1);
    await again.quit();
    const none = await playing(0);
    await g1.play('g1');
    const thisPc = (await gameOf(pc))[0].id;
    const otherPc = await turnOn((await claim((await papi(pc, 'POST', 'link/code', {})).json.code)).token);
    await otherPc.play('g1');
    const two = await playing(2);
    const twice = await pc.evaluate(() => [document.querySelector('.server').querySelectorAll('.where').length, document.getElementById('s-presence').textContent]);
    for (const d of (await gameOf(pc)).filter((d) => d.id !== thisPc)) await papi(pc, 'POST', `devices/${d.id}/revoke`, {});
    const oneLeft = await playing(1);
    note('같은 PC 에서 다시 켠 게임', one, none, '· 다른 PC 의 게임까지 표시가 둘', two, twice, '· 그 PC 를 로그아웃하면 하나', oneLeft);
    check('같은 PC 에서 다시 켠 게임이 들어오면 앞의 표시를 대신함', one && none);
    check('같은 서버에 게임 표시가 둘이어도 "게임에서 플레이 중" 은 한 번만', two && twice[0] === 1 && twice[1] === '🖥 게임에서 플레이 중' && oneLeft);

    // ------------------------------------------------------------ 게임 중인 서버의 잠수 켜기: 묻는다
    const ask = `이 서버에서 게임을 하고 있습니다 (${LABEL}). 게임을 끊고 잠수를 시작할까요?`;
    const asked = () => until(pc, (x) => document.getElementById('dialog').textContent.includes(x), ask);
    await pc.click('#btn-toggle');
    const q1 = await asked();
    await shot(pc, 'ask');
    const box1 = await pc.evaluate(() => { const l = document.querySelector('#dialog label.check'); return l && { text: l.textContent, on: l.querySelector('input').checked }; });
    await pc.check('#dialog label.check input').catch(() => {});
    await btn(pc, '취소').click();
    await sleep(400);
    const b1 = await button(pc);
    note('묻는 창', q1, box1, '· 취소한 뒤', b1);
    check('게임 중인 서버의 [시작]: 끊고 시작할지 묻고 "다음부터 묻지 않기" 는 꺼져 있음', q1 && !!box1 && box1.text === '다음부터 묻지 않기' && box1.on === false);
    check('[취소] 면 게임은 그대로이고 아무것도 저장하지 않음 (묻지 않기를 켰어도)', g1.got('takeover').length === 0 && b1.text === '시작' && !b1.locked && !(await me(pc)).member.settings.takeNoAsk);
    await pc.click('#btn-toggle');
    await asked();
    await btn(pc, '끊고 시작').click();
    const waiting = await until(pc, () => { const b = document.getElementById('btn-toggle'); return b.disabled && b.textContent === '게임 끊는 중'; }, null, 1000);
    const took = await g1.wait('takeover');
    await shot(pc, 'taking');
    const starting = await until(pc, () => { const b = document.getElementById('btn-toggle'); return b.disabled ? b.textContent === '시작하는 중' : b.textContent === '끊기'; }, null, 5000);
    const on1 = await online(pc);
    const r3 = await row(pc, 0);
    note('이어받기', g1.got('takeover'), '· 단추', waiting, starting, '· 켜진 뒤', r3);
    check('[끊고 시작]: 게임에 나오라고 알리고, 나올 때까지 단추는 "게임 끊는 중"', waiting && took && g1.got('takeover').length === 1 && g1.got('takeover')[0].sid === 'g1' && starting);
    check('게임이 나오면 잠수가 켜지고 "게임에서 플레이 중" 은 사라짐', on1 && r3.on && r3.where === null);
    check('"다음부터 묻지 않기" 를 안 켰으면 저장하지 않음', !(await me(pc)).member.settings.takeNoAsk);

    // ------------------------------------------------------------ 다음부터 묻지 않기
    await off(pc);
    const g2 = await turnOn(linked.token);
    await g2.play('g1');
    await until(pc, () => document.querySelector('.server .where.game'));
    await pc.click('#btn-toggle');
    await asked();
    await pc.check('#dialog label.check input');
    await btn(pc, '끊고 시작').click();
    const took2 = await g2.wait('takeover');
    const on2 = await online(pc);
    const saved = (await me(pc)).member.settings.takeNoAsk;
    await off(pc);
    const g3 = await turnOn(linked.token);
    await g3.play('g1');
    await until(pc, () => document.querySelector('.server .where.game'));
    await pc.click('#btn-toggle');
    const took3 = await g3.wait('takeover');
    const quiet = await pc.evaluate(() => document.getElementById('shade').hidden);
    const on3 = await online(pc);
    note('묻지 않기', [took2, on2, saved], '· 다음에는', [took3, quiet, on3]);
    check('"다음부터 묻지 않기" 를 켜고 시작하면 설정에 저장', took2 && on2 && saved === true);
    check('그 다음에는 묻지 않고 바로 이어받음', took3 && quiet && on3);

    // 잠수 중인 서버에 게임이 들어가면 잠수가 비킨다
    const g4 = await turnOn(linked.token);
    const over = await g4.play('g1');
    const aside = await until(pc, () => document.querySelector('.server .where.game') && !document.querySelector('.server .st.on') && document.getElementById('btn-toggle').textContent === '시작', null, 8000);
    note('잠수 중에 게임이 들어감', over, await row(pc, 0));
    check('잠수 중인 서버에 게임이 들어가면 잠수가 비키고 "게임에서 플레이 중"', over.took === true && aside);
    await g4.play(null);
    check('게임에서 나오면 표시가 사라짐', await until(pc, () => !document.querySelector('.server .where')));

    // ------------------------------------------------------------ ⚙ 설정
    await pc.click('#btn-settings');
    const sw = '#dialog [data-k="takeNoAsk"]';
    await pc.waitForSelector('#dialog .set-foot');
    const set1 = await pc.evaluate((sw) => { const c = document.querySelector(sw); return c && { on: c.checked, text: c.parentElement.textContent }; }, sw);
    if (set1) { await pc.locator(sw).scrollIntoViewIfNeeded(); await shot(pc, 'settings'); await pc.click(sw); }
    let after = true;
    for (let i = 0; i < 40 && after; i++) { after = (await me(pc)).member.settings.takeNoAsk; await sleep(50); }
    note('설정', set1, '→', after);
    check('⚙ 설정: 스위치가 켜져 있고, 끄면 서버에도 꺼짐', !!set1 && set1.on && set1.text === '게임이나 폰이 들어가 있는 서버의 잠수를 켤 때 묻지 않고 이어받기' && after === false);
    await esc(pc);
    const g5 = await turnOn(linked.token);
    await g5.play('g1');
    await until(pc, () => document.querySelector('.server .where.game'));
    await pc.click('#btn-toggle');
    check('스위치를 끄면 다시 묻는다', await asked());
    await btn(pc, '취소').click();
    await closed(pc);

    // ------------------------------------------------------------ 거절이 이어질 때 (답을 흉내 냄): 이미 답한 것을 더해 다시 보낸다
    const IN_GAME = [409, { error: 'in_use', message: '이 서버에서 게임을 하고 있습니다', holder: 'game', label: LABEL, canForce: false, canTake: true }];
    const ELSEWHERE = [409, { error: 'in_use', message: '다른 클라이언트에서 접속 중일 수 있습니다.', holder: 'other', label: '다른 클라이언트', canForce: true }];
    const play = async (answers, ...answer) => {
      const sent = [];
      await pc.route('**/api/servers/g2/start', (r) => { sent.push(r.request().postDataJSON()); const [status, o] = answers[sent.length - 1] || [200, { ok: true }]; return r.fulfill({ status, contentType: 'application/json', body: JSON.stringify(o) }); });
      await pc.click('#btn-toggle');
      const windows = [];
      for (const text of answer) { await btn(pc, text).click({ timeout: 3000 }).catch(() => windows.push('없음: ' + text)); await sleep(150); }
      await until(pc, () => !document.getElementById('shade').hidden || !document.getElementById('btn-toggle').disabled);
      windows.push(await title(pc));
      await pc.unroute('**/api/servers/g2/start');
      if (windows[windows.length - 1]) await esc(pc);
      await until(pc, () => !document.getElementById('btn-toggle').disabled);
      return { sent: sent.map((x) => Object.keys(x).filter((k) => x[k] === true).sort().join('+')), windows };
    };
    await pc.locator('.server').nth(1).click();
    const p1 = await play([IN_GAME, ELSEWHERE], '끊고 시작', '그래도 시작');
    const p2 = await play([ELSEWHERE, IN_GAME], '그래도 시작', '끊고 시작');
    const p3 = await play([IN_GAME, [409, { error: 'limit', message: '동시에 잠수할 수 있는 서버는 1개까지입니다' }]], '끊고 시작');
    note('이어진 거절', p1, p2, p3);
    check('게임을 끊고 시작 → "다른 곳에서 접속 중" → [그래도 시작]: 둘 다 실어 보냄', p1.sent.join() === ',take,force+take' && p1.windows.join() === '');
    check('[그래도 시작] → "게임을 하고 있습니다" → [끊고 시작]: 둘 다 실어 보냄', p2.sent.join() === ',force,force+take' && p2.windows.join() === '');
    check('게임을 끊고 시작이 다른 까닭으로 거절되면 그 이유', p3.sent.join() === ',take' && p3.windows.join() === '시작할 수 없습니다');
    // 묻지 않기를 켰는데 이어받은 뒤에도 게임 중이라고 하면 끝없이 보내지 않고 묻는다
    await papi(pc, 'POST', 'settings', { takeNoAsk: true });
    await until(pc, () => import('/settings.js').then((x) => x.current().takeNoAsk));
    const p4 = await play([IN_GAME, IN_GAME]);
    note('묻지 않기에서 거듭 게임 중', p4);
    check('묻지 않기: 저절로 이어받는 것은 한 번만, 그래도 게임 중이면 묻는다', p4.sent.join() === ',take' && p4.windows[0] !== null);
    await papi(pc, 'POST', 'settings', { takeNoAsk: false });
    await until(pc, () => import('/settings.js').then((x) => !x.current().takeNoAsk));

    // ------------------------------------------------------------ 폰 앱 연결 (3.11.0)
    await pc.locator('.server').first().click();
    await g5.play(null);
    await until(pc, () => !document.querySelector('.server .where'));
    await account(pc);
    await btn(pc, '연결 코드 만들기').click();
    const linkedApp = await claim((await codeWindow(pc)).code, APP);
    const goneApp = await closed(pc);
    const saidApp = await pc.evaluate(() => (document.getElementById('toast').hidden ? '' : document.getElementById('toast').textContent));
    note('폰 연결', linkedApp.status, '· 알림', saidApp);
    check('폰 앱도 같은 코드로 연결 → 창이 저절로 닫히고 알림', linkedApp.status === 200 && goneApp && saidApp === '연결했습니다: ' + APP_LABEL);
    await account(pc);
    const d3 = await devices(pc), app = d3.filter((d) => d.text.includes(APP_LABEL));
    await pc.locator('#dialog .device', { hasText: APP_LABEL }).scrollIntoViewIfNeeded().catch(() => {});
    await shot(pc, 'devices-app');
    note('기기', d3);
    check("기기 목록: 폰 앱에는 [로그아웃] 만 있고 '운영 허용' 은 게임에만 (주인)", app.length === 1 && app[0].out && !app[0].ops && d3.filter((d) => d.ops).length === 1);
    await esc(pc);

    // ------------------------------------------------------------ 폰에서 잠수 중: 표시와 [끊기]
    const IN_PHONE = '폰에서 잠수 중 · Galaxy S24', RESTING = '폰이 쉬는 중 — 게임이 끝나면 다시 잠수합니다', PLAYING = '🖥 게임에서 플레이 중';
    const lines = (n, ...want) => until(pc, (want) => [...document.querySelector('.server').querySelectorAll('.where')].map((w) => w.textContent).join('|') === want, want.join('|'), n);
    const phoneApp = await turnOn(linkedApp.token, 1200, Phone);
    const entered = await phoneApp.afk('g1');
    await lines(5000, IN_PHONE);
    const w1 = [await wheres(pc, 0), await wheres(pc, 1)], s1 = await strips(pc), b2 = await button(pc);
    await shot(pc, 'phone');
    note('폰 잠수', entered, w1, s1, b2);
    check('폰이 잠수를 켜면 그 줄에 "폰에서 잠수 중 · Galaxy S24" (다른 줄에는 없음)', entered.status === 200 && entered.leave === false && w1[0].join() === IN_PHONE && w1[1].length === 0);
    check('서버 머리: 폰 표시와 [끊기], 클라우드의 [시작] 은 그대로', s1.phone === IN_PHONE && s1.stop === '끊기' && s1.game === null && b2.text === '시작' && !b2.locked);
    await pc.click('#btn-phone-stop').catch(() => {});
    const askStop = await dialogText(pc);
    await shot(pc, 'phone-stop');
    await btn(pc, '취소').click().catch(() => {});
    await sleep(400);
    const left1 = [phoneApp.got('takeover').length, (await wheres(pc, 0)).join()];
    await pc.click('#btn-phone-stop').catch(() => {});
    await btn(pc, '끊기').click().catch(() => {});
    const stopped = await phoneApp.wait('takeover');
    const cleared = await lines(5000), s2 = await strips(pc);
    note('폰의 [끊기]', askStop, '· 취소하면', left1, '· 끊으면', phoneApp.got('takeover'), cleared, s2);
    check('폰의 [끊기]: 어느 폰의 어느 서버인지 묻고, [취소] 면 그대로', askStop.includes('Galaxy S24') && askStop.includes('바다마을') && left1[0] === 0 && left1[1] === IN_PHONE);
    check('폰의 [끊기] → 폰에 그만하라고 알리고 표시가 사라짐', stopped && phoneApp.got('takeover')[0].by === 'stop' && cleared && s2.phone === null && s2.stop === null);

    // ------------------------------------------------------------ 폰에서 잠수 중인 서버를 클라우드에서 켜기
    const askApp = '폰(Galaxy S24)에서 잠수 중입니다. 끊고 클라우드에서 시작할까요?';
    const askedApp = () => until(pc, (x) => document.getElementById('dialog').textContent.includes(x), askApp);
    await phoneApp.afk('g1');
    await lines(5000, IN_PHONE);
    await pc.click('#btn-toggle');
    const q2 = await askedApp();
    await shot(pc, 'phone-ask');
    const box2 = await pc.evaluate(() => { const l = document.querySelector('#dialog label.check'); return l && { text: l.textContent, on: l.querySelector('input').checked }; });
    await btn(pc, '취소').click();
    await sleep(400);
    note('묻는 창', q2, box2, '· 취소한 뒤', phoneApp.got('takeover').length, await button(pc));
    check('폰이 잠수 중인 서버의 [시작]: 끊고 시작할지 묻고 "다음부터 묻지 않기" 는 꺼져 있음', q2 && !!box2 && box2.text === '다음부터 묻지 않기' && box2.on === false);
    check('[취소] 면 폰은 그대로', phoneApp.got('takeover').length === 0 && (await wheres(pc, 0)).join() === IN_PHONE && (await button(pc)).text === '시작');
    await pc.click('#btn-toggle');
    await askedApp();
    await pc.check('#dialog label.check input');
    await btn(pc, '끊고 시작').click();
    const waiting2 = await until(pc, () => { const b = document.getElementById('btn-toggle'); return b.disabled && b.textContent === '폰 끊는 중'; }, null, 1000);
    const took4 = await phoneApp.wait('takeover');
    await shot(pc, 'phone-taking');
    const on4 = await online(pc);
    const r4 = [await row(pc, 0), await strips(pc)], saved2 = (await me(pc)).member.settings.takeNoAsk;
    note('폰을 끊고 시작', waiting2, phoneApp.got('takeover'), on4, r4, saved2);
    check('[끊고 시작]: 폰에 나오라고 알리고, 나올 때까지 단추는 "폰 끊는 중"', waiting2 && took4 && phoneApp.got('takeover').length === 1 && phoneApp.got('takeover')[0].by === 'start');
    check('폰이 나오면 클라우드에서 잠수가 켜지고 폰 표시는 사라짐, "묻지 않기" 는 게임과 같은 설정에 저장', on4 && r4[0].on && r4[0].where === null && r4[1].phone === null && saved2 === true);
    await off(pc);
    await phoneApp.afk('g1');
    await lines(5000, IN_PHONE);
    await pc.click('#btn-toggle');
    const took5 = await phoneApp.wait('takeover'), quiet2 = await pc.evaluate(() => document.getElementById('shade').hidden), on5 = await online(pc);
    note('묻지 않기', took5, quiet2, on5);
    check("'묻지 않기' 를 켰으면 폰에서도 묻지 않고 이어받음", took5 && quiet2 && on5);
    await papi(pc, 'POST', 'settings', { takeNoAsk: false });
    await until(pc, () => import('/settings.js').then((x) => !x.current().takeNoAsk));
    await off(pc);

    // ------------------------------------------------------------ 게임에 비켜 주고 쉬는 폰
    await phoneApp.afk('g1');
    await lines(5000, IN_PHONE);
    const g6 = await turnOn(linked.token);
    await g6.play('g1');
    const rested = await lines(5000, PLAYING, RESTING), s3 = await strips(pc);
    await shot(pc, 'resting');
    note('게임이 들어감', phoneApp.got('takeover'), await wheres(pc, 0), s3);
    check('게임이 들어가면 폰은 쉰다: 게임 표시가 먼저, 그 아래 "폰이 쉬는 중"', phoneApp.got('takeover')[0].by === 'game' && rested && s3.game === PLAYING && s3.phone === RESTING && s3.below);
    await g6.play(null);
    await g6.post('servers/g1/start', { run: g6.run }); // (모드는 게임에서 나온 뒤 잠수를 다시 켜 달라고 한다)
    const resumed = await phoneApp.wait('resume'), again2 = await lines(5000, IN_PHONE);
    note('게임이 끝남', phoneApp.got('resume'), await wheres(pc, 0));
    check('게임이 끝나면 쉬던 폰이 돌아와 다시 "폰에서 잠수 중"', resumed && again2);
    await g6.play('g1');
    await lines(5000, PLAYING, RESTING);
    phoneApp.events.length = 0;
    await pc.click('#btn-phone-stop').catch(() => {});
    await btn(pc, '끊기').click().catch(() => {});
    const ended = await phoneApp.wait('takeover'), only = await lines(5000, PLAYING);
    note('쉬는 폰의 [끊기]', phoneApp.got('takeover'), await wheres(pc, 0), g6.got('takeover').length);
    check('쉬는 폰의 [끊기]: 게임은 그대로 두고 폰만 끝냄', ended && phoneApp.got('takeover')[0].by === 'stop' && only && g6.got('takeover').length === 0);
    await g6.play(null);
    await lines(5000);

    // 둘씩 와도(갑자기 꺼졌던 게임, 폰 두 대) 한 줄씩 — 받은 것을 화면 안에서 바꿔 넣어 본다
    const LONG = '앱 · ' + 'W'.repeat(40); // 띄어쓰기 없는 긴 기기 이름 (서버는 40자까지 받는다)
    const many = await pc.evaluate(async ([game, app, long]) => {
      const { state } = await import('/state.js');
      const { renderList, renderSessionHead } = await import('/session.js');
      const keep = state.presence, at = { sid: 'g1', account: state.sessions.get('g1').account };
      const show = (...list) => {
        state.presence = list.map((p) => ({ ...at, ...p }));
        renderList(); renderSessionHead();
        return [...document.querySelector('.server').querySelectorAll('.where')].map((w) => w.textContent);
      };
      const G = { holder: 'game', label: game }, A = { holder: 'app', label: app }, R = { ...A, label: '앱 · Pixel 8', rest: true };
      const out = [show(A, G, R, G, A), show(R, A), show(R, R, G)];
      show({ ...A, label: long });
      const w = document.querySelector('.server .where');
      out.push(!!w && w.clientWidth > 0 && w.scrollWidth <= w.clientWidth);
      state.presence = keep;
      renderList(); renderSessionHead();
      return out;
    }, [LABEL, APP_LABEL, LONG]);
    note('여럿이 올 때', many);
    check('게임·폰이 둘씩 와도 한 줄씩, 게임 먼저, 폰은 들어가 있는 쪽', many[0].join('|') === [PLAYING, IN_PHONE].join('|') && many[1].join('|') === IN_PHONE && many[2].join('|') === [PLAYING, RESTING].join('|'));
    check('띄어쓰기 없는 긴 기기 이름도 목록에서 넘치지 않음', many[3]);

    // ------------------------------------------------------------ 영어
    await phoneApp.afk('g1');
    await lines(5000, IN_PHONE);
    await papi(pc, 'POST', 'settings', { lang: 'en' });
    await until(pc, () => document.documentElement.lang === 'en');
    const korean = [];
    const english = async (where, text) => { if (!text || /[가-힣]/.test(text.replaceAll(LABEL, ''))) korean.push(where + ': ' + text); };
    await english('폰 잠수', (await wheres(pc, 0)).join());
    await english('폰 잠수(머리)', Object.values(await strips(pc)).filter((x) => typeof x === 'string').join());
    await shot(pc, 'phone-en');
    await pc.click('#btn-phone-stop').catch(() => {});
    await english('폰 끊기', (await dialogText(pc)).replace('바다마을', ''));
    await esc(pc);
    await pc.click('#btn-toggle');
    await until(pc, () => document.getElementById('dialog').textContent.includes('Galaxy S24'));
    await english('폰에서 묻는 창', await dialogText(pc));
    await shot(pc, 'phone-ask-en');
    await esc(pc);
    await g5.play('g1');
    await until(pc, () => document.querySelector('.server').querySelectorAll('.where').length === 2 && !document.querySelector('.server').textContent.includes('Galaxy'));
    await english('게임과 쉬는 폰', (await wheres(pc, 0)).join());
    await english('게임과 쉬는 폰(머리)', Object.values(await strips(pc)).filter((x) => typeof x === 'string').join());
    await shot(pc, 'resting-en');
    await phoneApp.play(null);
    await pc.click('#btn-toggle');
    await until(pc, (label) => document.getElementById('dialog').textContent.includes(label), LABEL);
    await english('묻는 창', await dialogText(pc));
    await shot(pc, 'ask-en');
    await esc(pc);
    await account(pc);
    await english('계정 창', await pc.evaluate(() => document.getElementById('link-section').textContent));
    await english('기기 줄', await pc.evaluate(() => document.querySelector('#dialog .device label.check').textContent));
    await pc.click(opsBox);
    await english('운영 허용', await dialogText(pc));
    await btn(pc, 'Cancel').click();
    await until(pc, () => document.querySelector('#link-section button'));
    await pc.locator('#link-section button').first().click();
    await pc.waitForSelector('#dialog .choices');
    await english('모드 받기', await dialogText(pc));
    await shot(pc, 'mod-en');
    await pc.locator('#dialog .actions button').last().click();
    await pc.waitForSelector('#dialog .code');
    await english('코드 창', await dialogText(pc));
    await shot(pc, 'code-en');
    await esc(pc);
    await pc.click('#btn-settings');
    await pc.waitForSelector(sw);
    await english('설정', await pc.evaluate((sw) => document.querySelector(sw).parentElement.textContent, sw));
    await esc(pc);
    if (korean.length) note('우리말이 남은 곳', korean);
    check('영어: 목록·묻는 창·계정 창·모드 받기·코드 창·설정에 우리말이 안 남음', korean.length === 0);
    await papi(pc, 'POST', 'settings', { lang: 'system' });
    await until(pc, () => document.documentElement.lang === 'ko');

    // ------------------------------------------------------------ 기기 로그아웃
    await account(pc);
    await pc.locator('#dialog .device', { hasText: LABEL }).locator('button').click();
    const out = await until(pc, (label) => !document.querySelector('.server .where') && ![...document.querySelectorAll('#dialog .device')].some((d) => d.textContent.includes(label)), LABEL);
    note('로그아웃', out, await wheres(pc, 0), await wheres(pc, 1), (await devices(pc)).map((d) => d.text));
    check('기기 목록에서 게임을 로그아웃시키면 줄과 "게임에서 플레이 중" 이 사라짐', out && (await gameOf(pc)).length === 0);
    await esc(pc);
    // 폰을 로그아웃시키면 그 폰에서 만든 코드로 이은 게임도 함께 (3.11.2 — 잃어버린 폰)
    const lostApp = await claim((await papi(pc, 'POST', 'link/code', {})).json.code, { client: 'app', device: 'Lost Phone' });
    const lostCode = await fetch(BASE + 'api/link/code', { method: 'POST', headers: { Authorization: 'Bearer ' + lostApp.token, 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: '{}' }).then((r) => r.json());
    const lostGame = await claim(lostCode.code, { ...GAME, version: '1.21.4' });
    await account(pc);
    const lostRows = () => pc.evaluate(() => [...document.querySelectorAll('#dialog .device')].map((d) => d.textContent).filter((x) => /Lost Phone|1\.21\.4/.test(x)).length);
    const both = await lostRows();
    await pc.locator('#dialog .device', { hasText: 'Lost Phone' }).locator('button').click();
    await until(pc, () => ![...document.querySelectorAll('#dialog .device')].some((d) => d.textContent.includes('Lost Phone')));
    const told = await pc.evaluate(() => document.getElementById('toast').textContent);
    note('폰 로그아웃: 게임 연결', lostGame.status, '· 줄', both, '→', await lostRows(), '·', told);
    check('폰을 로그아웃시키면 그 폰에서 이은 게임의 줄도 함께 사라지고 알려 줌', lostGame.status === 200 && both === 2 && await lostRows() === 0 && (await gameOf(pc)).length === 0 && told === '그 폰에서 이은 게임도 함께 로그아웃했습니다');
    await esc(pc);

    // ------------------------------------------------------------ 개인정보처리방침
    const policy = async (page, about = /모드|Minecraft mod/) => { const text = await pc.evaluate((page) => fetch(page).then((r) => r.text()), page); return [...text.matchAll(/<li>(.*?)<\/li>/g)].map((x) => x[1]).filter((x) => about.test(x)); };
    const ko = await policy('privacy-ko.html'), en = await policy('privacy-en.html');
    const koApp = await policy('privacy-ko.html', /앱을 연결/), enApp = await policy('privacy-en.html', /link the Jamsucraft app/);
    note('방침: 앱', koApp, enApp);
    check('개인정보처리방침(한·영): 폰 앱이 알려 오는 것과 회원 정보로 저장되는 것', koApp.length === 1 && enApp.length === 1 && ['기기 이름', '잠수 중인지', '메모리', '서버 목록', '웨이포인트', '차단 목록', '회원 정보'].every((x) => koApp[0].includes(x)) && ['device name', 'AFK', 'memory', 'server list', 'waypoints', 'block list', 'membership data'].every((x) => enApp[0].includes(x)));
    check('개인정보처리방침(한·영): 모드가 보내는 것과 보내지 않는 것', ko.length === 2 && en.length === 2 && /운영체제/.test(ko[0]) && /채팅, 좌표, 게임 접근 토큰, 컴퓨터 이름/.test(ko[1]) && /operating system/.test(en[0]) && /chat, coordinates, the game access token/.test(en[1]));

    // ------------------------------------------------------------ 회원 탈퇴 안내 (앱과 Play 에서 여는 쪽, 폰 360px)
    const leave = await (await browser.newContext({ ...PHONE, locale: 'ko-KR' })).newPage();
    await leave.goto(BASE + 'delete-account.html');
    const leaveFits = await leave.evaluate(() => document.documentElement.scrollWidth <= innerWidth && getComputedStyle(document.querySelector('.legal-card')).maxWidth === '720px');
    await leave.screenshot({ path: `${S}/shots/link-delete-account.png` });
    await leave.click('.legal-lang a');
    const leaveEn = await leave.evaluate(() => { const r = document.querySelector('#en h1').getBoundingClientRect(); return document.querySelector('#en h1').textContent + ' ' + (r.top >= 0 && r.bottom <= innerHeight); });
    await leave.screenshot({ path: `${S}/shots/link-delete-account-en.png` });
    check('회원 탈퇴 안내: 폰 화면에 맞고, English 를 누르면 영어로 내려감', leaveFits && leaveEn === 'Delete your account and data true');
    await leave.close();

    // ------------------------------------------------------------ 관리자가 아닌 회원 (폰 360px)
    const guest = 'Link' + Date.now().toString(36).slice(-7);
    const phone = await open(guest, PHONE, [['p1', '바다마을', 25570]]);
    await phone.click('#btn-account');
    await phone.waitForSelector('#link-section');
    await phone.locator('#link-section').scrollIntoViewIfNeeded();
    await shot(phone, 'account-phone');
    const narrow = [await fits(phone)];
    await btn(phone, '모드 받기').click();
    await phone.waitForSelector('#dialog .choices');
    await shot(phone, 'mod-phone');
    narrow.push(await fits(phone));
    await btn(phone, '연결 코드 만들기').click();
    const pcode = await codeWindow(phone);
    await shot(phone, 'code-phone');
    narrow.push(await fits(phone));
    const beside = [await copyBeside(phone)];
    const plinked = await claim(pcode.code);
    await closed(phone);
    await account(phone);
    const d2 = await devices(phone);
    note('회원의 기기', d2);
    check("관리자가 아닌 회원: 연결은 되고 '운영 허용' 은 없음", plinked.status === 200 && d2.some((d) => d.text.includes(LABEL) && d.out) && d2.every((d) => !d.ops));
    await esc(phone);

    // 시간이 지난 코드
    await account(phone);
    await btn(phone, '연결 코드 만들기').click();
    const old = await codeWindow(phone);
    await phone.evaluate(() => { const real = Date.now; window.back = () => { Date.now = real; }; Date.now = () => real() + 5 * 60000; });
    const late = await until(phone, () => document.getElementById('dialog').textContent.includes('시간이 지났습니다'), null, 3000);
    const lateView = await phone.evaluate(() => ({ code: !!document.querySelector('#dialog .code'), buttons: [...document.querySelectorAll('#dialog .actions button')].map((b) => b.textContent) }));
    await shot(phone, 'code-late-phone');
    await phone.evaluate(() => window.back());
    await btn(phone, '새 코드 만들기').click();
    await until(phone, () => document.querySelector('#dialog .code'));
    const fresh = await codeWindow(phone);
    note('시간이 지남', late, lateView, '· 새 코드', fresh.left, fresh.code !== old.code);
    check('시간이 지나면 코드가 사라지고 [새 코드 만들기]', late && !lateView.code && lateView.buttons.join() === '닫기,새 코드 만들기');
    check('[새 코드 만들기] → 다른 코드와 새 남은 시간', fresh.code !== old.code && seconds(fresh.left) >= 295);
    // 이 코드로는 폰 앱을 연결해 잠수를 켜 둔다 — 서버 화면의 폰 표시 줄을 폰 폭에서 본다
    const guestApp = await turnOn((await claim(fresh.code, APP)).token, 300, Phone);
    await closed(phone);
    await guestApp.afk('p1');
    await phone.locator('.server').first().click();
    await until(phone, () => { const e = document.getElementById('btn-phone-stop'); return e && e.getClientRects().length; });
    await shot(phone, 'phone-phone');
    narrow.push(await stripFits(phone));
    await phone.evaluate(async (label) => {
      const { state } = await import('/state.js');
      state.presence = state.presence.map((p) => ({ ...p, label }));
      (await import('/session.js')).renderSessionHead();
    }, LONG);
    await shot(phone, 'phone-long');
    const longStrip = await stripFits(phone);
    await phone.click('#btn-phone-stop');
    await phone.waitForSelector('#dialog .actions');
    const longAsk = await phone.evaluate(() => { const d = document.getElementById('dialog'); return d.textContent.includes('WWWW') && d.scrollWidth <= d.clientWidth; });
    await esc(phone);
    check('폰(360px): 띄어쓰기 없는 긴 기기 이름도 서버 머리와 물음 창에서 넘치거나 [끊기] 를 덮지 않음', longStrip && longAsk);
    // 글자를 "아주 크게" 한 폰에서도, 영어로도 창 안에. 계정 창을 내린 자리가 아니라 맨 위(제목)부터
    const down = [];
    const scrolled = () => phone.evaluate(() => Math.round(document.getElementById('dialog').scrollTop));
    for (const lang of ['ko', 'en']) {
      await papi(phone, 'POST', 'settings', { textScale: 'huge', lang });
      await until(phone, (lang) => document.documentElement.lang === lang, lang);
      await shot(phone, 'phone-huge-' + lang);
      narrow.push(await stripFits(phone));
      await phone.click('#btn-account');
      await phone.waitForSelector('#link-section');
      narrow.push(await fits(phone));
      await phone.locator('#link-section button').first().scrollIntoViewIfNeeded();
      down.push(await scrolled());
      await phone.locator('#link-section button').first().click();
      await phone.waitForSelector('#dialog .choices');
      down.push(await scrolled());
      narrow.push(await fits(phone));
      await shot(phone, 'mod-huge-' + lang);
      await phone.locator('#dialog .actions button').last().click();
      await phone.waitForSelector('#dialog .code');
      down.push(await scrolled());
      narrow.push(await fits(phone));
      beside.push(await copyBeside(phone));
      await shot(phone, 'code-huge-' + lang);
      await esc(phone);
    }
    note('폰 폭에 들어감', narrow);
    check('폰(360px, 글자 "아주 크게"·영어 포함): 계정·모드 받기·코드 창과 폰 표시 줄이 화면 폭 안', narrow.length === 12 && narrow.every(Boolean));
    check('폰(360px, 글자 "아주 크게"·영어 포함): [복사] 가 코드 바로 옆', beside.length === 3 && beside.every(Boolean));
    note('내린 자리: 계정 창 → 모드 받기 → 코드 창 (한·영)', down);
    check('폰: 내려 둔 계정 창에서 열어도 모드 받기·코드 창은 맨 위부터', down[0] > 0 && down[3] > 0 && [1, 2, 4, 5].every((i) => down[i] === 0));
    await phone.context().close();

    // 컴퓨터 시계가 10분 빨라도 남은 시간은 서버 시각으로
    const fast = await open(guest, DESKTOP, [], () => { const real = Date.now; Date.now = () => real() + 10 * 60000; });
    await papi(fast, 'POST', 'settings', { textScale: 'normal', lang: 'system' });
    await until(fast, () => document.documentElement.lang === 'ko');
    await account(fast);
    await btn(fast, '연결 코드 만들기').click();
    const skew = await fast.waitForSelector('#dialog .code', { timeout: 3000 }).then(() => codeWindow(fast), () => ({ left: '코드 없음' }));
    note('시계가 10분 빠른 컴퓨터', skew.left);
    check('시계가 10분 빠른 컴퓨터에서도 남은 시간이 5분에서 시작', seconds(skew.left) >= 295);

    check('화면 오류 없음', problems.length === 0);
    if (problems.length) note(problems.slice(0, 5));
  } finally {
    for (const g of games) await g.quit();
    await browser.close();
  }
  const bad = results.filter((r) => !r[1]);
  console.log(`RESULT link ${results.length - bad.length}/${results.length}${bad.length ? ' 실패: ' + JSON.stringify(bad.map((r) => r[0])) : ''}`);
  process.exit(bad.length ? 1 : 0);
})().catch((e) => { console.log('FAIL', e); process.exit(1); });
