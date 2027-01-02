// 끊겼다는 신호 없이 죽은 연결에서 화면이 다시 붙는지 (Playwright, 3.16.1). 화면과 클라우드 사이에 이 파일이 중계를 두고 일부러 말없이 멈춘다.
// 먼저 띄울 것: 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true). 마인크래프트 서버는 필요 없다.
// 실행: node web-quiet-test.js <폴더>   → 끝줄 `RESULT quiet n/n` (1분쯤 — 장면 다섯을 한꺼번에)
const ENGINE = process.env.ENGINE || 'chromium';
const engine = require('playwright')[ENGINE];
const net = require('net');
const CLOUD = 18787;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const results = [];
const check = (name, ok, more = '') => { results.push(!!ok); console.log(`  ${ok ? 'OK   ' : '실패 '} ${name}${more ? ' — ' + more : ''}`); };

/**
 * 중계 하나. ok 그대로 · freeze 공유기가 지금 연결들을 잊은 것처럼: 서버가 보내는 것은 말없이 사라지고, 브라우저가 무언가 보내야 그때 끊긴다 (소식 연결은 듣기만 해서 모른다)
 * · dark 지금 것도 새 것도 말없이 멈춤 · bad 지금 것을 끊고 새 것에는 502
 */
function relay() {
  let mode = 'ok', streams = 0;
  const conns = new Set();
  const server = net.createServer((c) => {
    const one = { c, s: null, frozen: false };
    conns.add(one);
    c.on('error', () => {});
    c.on('close', () => { conns.delete(one); if (one.s) one.s.destroy(); });
    if (mode === 'dark') { one.frozen = true; return; }
    if (mode === 'bad') { c.once('data', () => c.end('HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/html\r\nContent-Length: 3\r\nConnection: close\r\n\r\n502')); return; }
    const s = one.s = net.connect(CLOUD, '127.0.0.1');
    s.on('error', () => {});
    s.on('close', () => { if (!one.frozen) c.destroy(); });
    c.on('data', (d) => {
      if (one.frozen) { if (mode !== 'dark') c.resetAndDestroy(); return; }
      if (String(d).includes('GET /api/events')) streams++;
      s.write(d);
    });
    s.on('data', (d) => { if (!one.frozen) c.write(d); });
  });
  return new Promise((done) => server.listen(0, '127.0.0.1', () => done({
    base: `http://127.0.0.1:${server.address().port}/`,
    /** 화면이 소식 연결을 연 횟수 */
    streams: () => streams,
    set(to) {
      if (to === 'freeze' || to === 'dark') for (const o of conns) o.frozen = true;
      if (to === 'bad') for (const o of [...conns]) o.c.destroy();
      mode = to === 'freeze' ? 'ok' : to;
    },
  })));
}

/** 새 회원으로 중계를 거쳐 들어온 화면 */
async function visit(browser, name) {
  const via = await relay();
  const ctx = await browser.newContext({ locale: 'ko-KR' });
  const pg = await ctx.newPage();
  const errors = [];
  pg.on('pageerror', (e) => errors.push(e.message));
  await pg.goto(via.base);
  const api = (method, path, body) => pg.evaluate(([method, path, body]) => fetch('/api/' + path, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: body && JSON.stringify(body) }).then((r) => r.json()), [method, path, body]);
  const info = await api('GET', 'info');
  await api('POST', 'login/dev', { name });
  await api('POST', 'terms', { version: info.termsVersion, age: 'adult' });
  await api('POST', 'settings', { seenNotes: info.version });
  await api('PUT', 'servers/r1', { name: '처음 이름', address: 'mc.example.net' });
  await pg.reload();
  await pg.waitForFunction(() => document.body.innerText.includes('처음 이름') && document.getElementById('conn').hidden);
  const cookie = (await ctx.cookies()).map((c) => `${c.name}=${c.value}`).join('; ');
  let n = 0;
  return {
    pg, via, errors,
    /** 다른 기기에서 서버 이름을 바꾸고(중계를 거치지 않고) 화면에 보일 때까지. 걸린 초, 안 보이면 null */
    async news(sec) {
      const to = `${name} ${++n}번째`;
      const r = await fetch(`http://127.0.0.1:${CLOUD}/api/servers/r1`, { method: 'PUT', headers: { cookie, 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: JSON.stringify({ name: to, address: 'mc.example.net' }) });
      if (r.status !== 200) throw new Error('이름 바꾸기 ' + r.status);
      const t0 = Date.now();
      return pg.waitForFunction((x) => document.body.innerText.includes(x), to, { timeout: sec * 1000, polling: 100 }).then(() => (Date.now() - t0) / 1000, () => null);
    },
    /** '다시 연결 중' 안내가 보일 때까지. 걸린 초, 안 보이면 null */
    async told(sec) {
      const t0 = Date.now();
      return pg.waitForFunction(() => !document.getElementById('conn').hidden, null, { timeout: sec * 1000, polling: 100 }).then(() => (Date.now() - t0) / 1000, () => null);
    },
  };
}
const sec = (x) => (x === null ? '안 됨' : x.toFixed(1) + '초');

const scenes = {
  async '지금 연결만 말없이 죽음'(browser) {
    const v = await visit(browser, 'QuietFreeze');
    check('보통 때는 바로 보임', (await v.news(5)) !== null);
    v.via.set('freeze');
    const got = await v.news(45);
    check('말없이 죽은 연결을 알아채고 새로 붙음 (40초 안)', got !== null && got < 40, sec(got));
    check('새로 붙은 뒤에는 다시 바로 보임, 안내는 사라짐', (await v.news(5)) !== null && await v.pg.evaluate(() => document.getElementById('conn').hidden));
    return v;
  },
  async '말없이 끊겨 있다가 돌아옴'(browser) {
    const v = await visit(browser, 'QuietDark');
    v.via.set('dark');
    const told = await v.told(45);
    check("끊긴 동안 '다시 연결 중' 안내가 보임 (40초 안)", told !== null && told < 40, sec(told));
    await sleep(3000);
    v.via.set('ok');
    const got = await v.news(30);
    check('돌아오면 20초 안에 붙음', got !== null && got < 21, sec(got));
    return v;
  },
  async '다시 붙을지 묻는 요청이 답을 못 받음'(browser) {
    const v = await visit(browser, 'QuietMe');
    v.via.set('bad');
    await v.told(10);
    await sleep(700);
    v.via.set('dark'); // 1.5초 뒤의 me 가 여기서 멈춘다
    await sleep(4000);
    v.via.set('ok');
    const got = await v.news(30);
    check('20초 안에 붙음', got !== null && got < 21, sec(got));
    return v;
  },
  async '조용하지만 살아 있음'(browser) {
    const v = await visit(browser, 'QuietAlive');
    const before = v.via.streams();
    await sleep(52_000);
    check('새로 붙지 않음', v.via.streams() === before, `${before} → ${v.via.streams()}`);
    check('그대로 바로 보임', (await v.news(5)) !== null);
    return v;
  },
  async '로그아웃'(browser) {
    const v = await visit(browser, 'QuietOut');
    await v.pg.evaluate(() => fetch('/api/logout', { method: 'POST', headers: { 'X-Jamsu': '1' } }));
    await v.pg.waitForSelector('#login:not([hidden])', { timeout: 20_000 }).catch(() => {});
    const before = v.via.streams();
    await sleep(40_000);
    check('로그인 화면에서는 붙으려 하지 않음', v.via.streams() === before, `${before} → ${v.via.streams()}`);
    return v;
  },
};

(async () => {
  const browser = await engine.launch();
  await Promise.all(Object.entries(scenes).map(async ([name, run]) => {
    try {
      const v = await run(browser);
      check(`${name}: 화면 오류 없음`, !v.errors.length, v.errors.join(' | '));
    } catch (e) {
      check(`${name}: 끝까지 돎`, false, e.message);
    }
  }));
  await browser.close();
  console.log(`RESULT quiet ${results.filter(Boolean).length}/${results.length}`);
  process.exit(results.every(Boolean) ? 0 : 1);
})();
