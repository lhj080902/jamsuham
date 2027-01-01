// 웹 이동 시험 (3.7.0, Playwright): 브라우저와 클라우드 사이에 지연을 넣고 실제로 걸어 본다.
// 설계의 성공 기준 1~9 — docs/superpowers/specs/2026-12-12-web-smooth-move-and-chat-text-design.md
// 먼저 띄울 것: 시험 MC 서버 `node server.js 1.21.4 <코스 포트> course`·`node server.js 1.21.4 <문 포트> door`,
// 클라우드 서버 (포트 18787, JAVA_OPTS=-Djamsu.devLogin=true, premiumMode=open, allowPrivateTargets=true — 새 데이터 폴더로)
// 실행: node web-walk-test.js <스크린샷 폴더> <코스 포트> <문 포트>   (지연 중계 18811·18812 는 스스로 띄운다, 약 4분)
const { chromium } = require('playwright');
const { spawn } = require('child_process');
const path = require('path');
const [S, COURSE, DOOR] = process.argv.slice(2);
const HOME = [10.5, 64, -3.5];
const WALK = 4.317; // 걷는 속도 (칸/초)
const SAME = 0.001;
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const dist = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]);
const f3 = (p) => p.map((v) => v.toFixed(3)).join(' ');

(async () => {
  const relays = [];
  const relay = (port, delay, jitter) => new Promise((done) => {
    const p = spawn(process.execPath, [path.join(__dirname, 'delay-relay.js'), port, 18787, delay, jitter], { stdio: ['ignore', 'pipe', 'inherit'] });
    relays.push(p);
    p.stdout.once('data', done);
  });
  const browser = await chromium.launch();
  const results = [];
  const check = (name, pass) => { results.push(!!pass); console.log((pass ? '  통과  ' : '  실패  ') + name); };
  const problems = [];
  try {
    await relay(18811, 50, 0);
    await relay(18812, 150, 50);
    const ctx = await browser.newContext({ viewport: { width: 1280, height: 800 }, locale: 'ko-KR', deviceScaleFactor: 1 });
    // 지도에 실제로 그려진 것을 적는다: 지형 그림의 자리 → 내 자리(칸, 정수만큼은 모름), 화살표의 끝 → 방향. 그리고 키를 누른 때
    await ctx.addInitScript(() => {
      window.__draws = [];
      window.__keys = [];
      window.__dots = []; // 다른 사람의 점 (지도 가운데에서 몇 칸 동쪽인지)
      const P = CanvasRenderingContext2D.prototype;
      const { drawImage, moveTo, arc } = P;
      let arrow = null;
      P.drawImage = function (img, x, y, w) {
        const c = this.canvas;
        if (c.id === 'map' && w > c.clientWidth) { // 화면보다 큰 그림 = 지형
          const cell = Number(localStorage.getItem('jamsu_map_cell') || 6);
          window.__draws.push({ t: performance.now(), x: (c.clientWidth / 2 - x) / cell, z: (c.clientHeight / 2 - y) / cell, a: arrow });
          if (window.__draws.length > 4000) window.__draws.splice(0, 2000);
        }
        return drawImage.apply(this, arguments);
      };
      P.moveTo = function (x, y) {
        const c = this.canvas;
        if (c.id === 'map') {
          const dx = x - c.clientWidth / 2, dy = y - c.clientHeight / 2;
          if (Math.abs(Math.hypot(dx, dy) - 12.6) < 0.01) arrow = Math.atan2(-dx, dy) * 180 / Math.PI;
        }
        return moveTo.apply(this, arguments);
      };
      P.arc = function (x, y, r) {
        if (this.canvas.id === 'map' && r === 5) window.__dots.push({ t: performance.now(), x: (x - this.canvas.clientWidth / 2) / Number(localStorage.getItem('jamsu_map_cell') || 6) });
        return arc.apply(this, arguments);
      };
      addEventListener('keydown', (e) => { if (!e.repeat) window.__keys.push([e.code, performance.now()]); }, true);
    });
    const open = async (port) => {
      const pg = await ctx.newPage();
      pg.on('pageerror', (e) => problems.push(`${port} pageerror: ${e.message}`));
      pg.on('console', (m) => { if (m.type() === 'error') problems.push(`${port} console: ${m.text()}`); });
      await pg.goto(`http://127.0.0.1:${port}/`);
      return pg;
    };

    // 지휘 창: 지연 없이 시험 서버에 명령을 보내고 실제 자리를 듣는다. 이 창에서는 걷지 않는다
    const boss = await open(18787);
    await boss.waitForSelector('#plans .plan');
    await boss.fill('#dev-name', 'Walker');
    await boss.click('#btn-dev');
    await boss.click('#btn-agree');
    await boss.waitForSelector('#main:not([hidden])');
    problems.length = 0; // 로그인 전의 401 은 원래 있는 것
    const sids = {};
    for (const [name, port] of [['코스', COURSE], ['문', DOOR]]) {
      sids[name] = `walk-${port}`;
      await boss.evaluate(async ([id, name, address]) => {
        const { api } = await import('/api.js');
        await api('PUT', 'servers/' + id, { name, address, walkOnJoin: false });
        await api('POST', `servers/${id}/start`, {});
      }, [sids[name], name, `127.0.0.1:${port}`]);
    }
    /** 채팅 명령을 보내고 [want] 로 시작하는 답 줄을 기다린다 → [그 줄, 받은 때(모든 창에서 같은 시계)] */
    const tell = async (where, text, want) => {
      const r = await boss.evaluate(async ([sid, text, want]) => {
        const { state } = await import('/state.js');
        const { api } = await import('/api.js');
        const { lineText } = await import('/chat.js');
        const s = state.sessions.get(sid);
        const before = s.lines[s.lines.length - 1];
        if (text) await api('POST', `servers/${sid}/chat`, { text });
        for (const end = performance.now() + 8000; performance.now() < end; await new Promise((r) => setTimeout(r, 5))) {
          const l = s.lines.slice(s.lines.lastIndexOf(before) + 1).find((d) => lineText(d).startsWith(want));
          if (l) return [lineText(l), performance.timeOrigin + performance.now()];
        }
        return null;
      }, [sids[where], text, want]);
      if (!r) throw new Error(`답이 없음: ${text} → ${want}`);
      return r;
    };
    /** 마인크래프트 서버가 아는 실제 자리와, 명령 clear 뒤 어느 1초에든 가장 많았던 이동 패킷 수 */
    const truth = async () => {
      const [l] = await tell('코스', 'stat', 'STAT');
      const v = (k) => Number(l.match(new RegExp(` ${k}=(\\S+)`))[1]);
      busiest = Math.max(busiest, v('max'));
      return { at: [v('x'), v('y'), v('z')], n: v('n'), max: v('max') };
    };
    let busiest = 0;
    // waitForFunction 은 async 함수를 기다려 주지 않는다(돌려준 약속이 곧 참) → 화면 안에서 기다린다
    await boss.evaluate(async (ids) => {
      const { state } = await import('/state.js');
      for (const end = performance.now() + 30000; !ids.every((id) => state.sessions.get(id) && state.sessions.get(id).status.state === 'ONLINE'); await new Promise((r) => setTimeout(r, 50))) {
        if (performance.now() > end) throw new Error('30초 안에 접속하지 못했습니다');
      }
    }, Object.values(sids));
    await sleep(2000);

    const inPage = {
      /** 화면에 보이는 자리 + 고친 횟수 */
      look: (pg) => pg.evaluate(async () => {
        const { shownPos } = await import('/map.js');
        const { steer } = await import('/move.js');
        const p = shownPos();
        return { at: p ? [p.x, p.y, p.z] : [NaN, NaN, NaN], fixes: steer.fixes, open: steer.open(), key: steer.regionKey(), run: (steer.spot() || {}).run || null };
      }),
      /** 걷기 녹음이 닫힐 때까지 */
      closed: async (pg) => { for (let i = 0; i < 100 && (await inPage.look(pg)).open; i++) await sleep(50); },
    };
    const choose = async (pg, name) => {
      await pg.locator('.server', { hasText: name }).click();
      await pg.waitForSelector('#session:not([hidden])');
      await pg.evaluate(() => document.activeElement && document.activeElement.blur());
    };
    /** 장애물을 놓고 [at] 에 세운 뒤, 화면이 그 자리와 새 지형을 알 때까지 */
    const ready = async (pg, blocks = [], at = HOME) => {
      await tell('코스', 'clear', 'CLEAR');
      if (blocks.length) await tell('코스', 'set ' + blocks.join(';'), 'SET');
      await tell('코스', 'tp ' + at.join(' '), 'TP');
      await sleep(1700); // 지도 답은 1초마다 — 새 지형까지
      for (let i = 0; i < 60; i++) { const l = await inPage.look(pg); if (dist(l.at, at) <= SAME && l.key) return l; await sleep(100); }
      return inPage.look(pg);
    };
    /** 멈춰 선(0.1초 넘게 같은 자리) 뒤에 그린 그림들이 마지막 자리에서 가장 멀리 벗어난 거리(칸) */
    const wobble = (pg) => pg.evaluate(() => {
      const d = window.__draws;
      const gap = (a, b) => { const f = (v) => Math.abs(v - Math.round(v)); return Math.hypot(f(a.x - b.x), f(a.z - b.z)); };
      let from = 0; // 지금 자리에 서기 시작한 그림
      for (let i = 1; i < d.length; i++) {
        if (gap(d[i], d[from]) > 1e-6) from = i;
        else if (d[i].t - d[from].t > 100) return Math.max(...d.slice(i).map((x) => gap(x, d[d.length - 1])));
      }
      return 0;
    });
    const hold = async (pg, key, ms) => { await pg.keyboard.down(key); await sleep(ms); await pg.keyboard.up(key); };

    for (const [n, port] of [['왕복 0.1초', 18811], ['왕복 0.3초+흔들림', 18812]]) {
      const pg = await open(port);
      await pg.waitForSelector('#main:not([hidden])', { timeout: 20000 });
      await pg.waitForSelector('.server');
      await choose(pg, '코스');

      // ------------------------------------------------ 1·2·7: 누르는 즉시, 고르게, 화살표
      await ready(pg);
      await pg.evaluate(() => { window.__draws.length = 0; window.__keys.length = 0; });
      await hold(pg, 'w', 2500);
      await inPage.closed(pg);
      const walk = await pg.evaluate(() => ({ draws: window.__draws, keys: window.__keys }));
      const down = walk.keys[0][1];
      const still = walk.draws.filter((d) => d.t < down).pop() || walk.draws[0];
      const near0 = (v) => Math.abs(v - Math.round(v)); // 지형 격자가 바뀌면 정수만큼 옮겨진다
      const moved = walk.draws.find((d) => d.t >= down && Math.hypot(near0(d.x - still.x), near0(d.z - still.z)) > 0.002);
      const firstMoveMs = moved ? moved.t - down : Infinity;
      console.log(`        ${n}: 누른 뒤 ${firstMoveMs.toFixed(0)}ms 에 첫 움직임, 그림 ${walk.draws.length}장`);
      check(`${n}: 1. 누르고 0.1초 안에 움직이기 시작`, firstMoveMs <= 100);
      const steady = walk.draws.filter((d) => d.t > down + 500 && d.t < down + 2450);
      let stuck = 0, fastest = 0, slowest = Infinity, widest = 0;
      for (let i = 1; i < steady.length; i++) {
        const a = steady[i - 1], b = steady[i], dt = b.t - a.t;
        if (dt < 3) continue; // 같은 그림 주기에 두 번 그린 것
        const v = Math.hypot(near0(b.x - a.x), near0(b.z - a.z)) / dt * 1000;
        if (v < 0.1 * WALK) stuck++;
        fastest = Math.max(fastest, v);
        slowest = Math.min(slowest, v);
        widest = Math.max(widest, dt);
      }
      console.log(`        ${n}: 곧게 걷는 동안 그림 ${steady.length}장, 빠르기 ${slowest.toFixed(2)}~${fastest.toFixed(2)}칸/초, 그림 사이 가장 길게 ${widest.toFixed(0)}ms`);
      check(`${n}: 2. 곧게 걷는 동안 멈춘 그림·튀는 그림 없음`, steady.length > 60 && stuck === 0 && fastest <= 1.5 * WALK);
      // 화살표: 북(180)을 보다가 남(0)으로 — 가장 많이 도는 경우, 그다음 동(-90)
      const turns = [];
      for (const [key, code, want] of [['s', 'KeyS', 0], ['d', 'KeyD', -90], ['a', 'KeyA', 90]]) {
        await pg.evaluate(() => { window.__draws.length = 0; window.__keys.length = 0; });
        await hold(pg, key, 500);
        turns.push(await pg.evaluate(([code, want]) => {
          const at = window.__keys.find((k) => k[0] === code)[1];
          const d = window.__draws.find((x) => x.t >= at && x.a !== null && Math.abs(((x.a - want) % 360 + 540) % 360 - 180) <= 1);
          return d ? Math.round(d.t - at) : Infinity;
        }, [code, want]));
        await sleep(200);
      }
      const arrowMs = Math.max(...turns);
      console.log(`        ${n}: 화살표가 누른 방향이 되기까지 ${turns.join('·')}ms`);
      check(`${n}: 7. 화살표가 0.2초 안에 누른 방향`, arrowMs <= 200);
      await inPage.closed(pg);

      // ------------------------------------------------ 3: 고침 0번, 멈춘 자리가 실제와 같음
      const k = pg.keyboard;
      const wall = [8, 9, 10, 11, 12].flatMap((x) => [`${x} 64 -7 stone`, `${x} 65 -7 stone`]);
      const steps = [0, 1, 2].flatMap((i) => [`10 ${64 + i} ${-6 - i} oak_stairs`, ...(i ? [`10 ${63 + i} ${-6 - i} stone`] : [])]).concat(['10 66 -9 stone', '10 66 -10 stone']);
      const plays = {
        평지: { act: async () => { await hold(pg, 'w', 1300); } },
        // 벽에 붙어 옆으로 미끄러진다
        벽: { blocks: wall, act: async () => { await k.down('w'); await sleep(900); await k.down('d'); await sleep(500); await k.up('d'); await sleep(200); await k.up('w'); }, reach: (p) => p[2] < -5.5 && p[2] > -5.8 },
        계단: { blocks: steps, act: async () => { await hold(pg, 'w', 1500); }, reach: (p) => p[1] >= 66 },
        점프: { blocks: ['10 64 -6 stone', '10 64 -7 stone'], act: async () => { await k.down('w'); await k.down(' '); await sleep(900); await k.up(' '); await sleep(150); await k.up('w'); }, reach: (p) => p[2] < -5 },
        // 두 칸짜리 단 위에서 웅크리고 걸으면 끝에서 멈춘다
        웅크리기: { blocks: ['10 64 -4 stone', '10 64 -5 stone'], at: [10.5, 65, -3.5], act: async () => { await k.down('Shift'); await hold(pg, 'w', 2600); await k.up('Shift'); }, reach: (p) => p[1] === 65 && p[2] < -5 },
        톡톡: { act: async () => { for (let i = 0; i < 8; i++) { await hold(pg, 'wd'[i % 2], 60); await sleep(90); } } },
        '떼고 다시': { act: async () => { for (const gap of [100, 250, 500, 1000]) { await hold(pg, 'w', 350); await sleep(gap); } await hold(pg, 'w', 200); } },
        'A→D': { act: async () => { await k.down('a'); await sleep(600); await k.down('d'); await k.up('a'); await sleep(700); await k.down('a'); await k.up('d'); await sleep(300); await k.up('a'); } },
      };
      let drift = 0;
      for (const [play, { blocks, at, act, reach }] of Object.entries(plays)) {
        const was = await ready(pg, blocks, at);
        await act();
        await pg.evaluate(() => { window.__draws.length = 0; });
        await inPage.closed(pg);
        await sleep(700);
        const real = await truth();
        const now = await inPage.look(pg);
        drift = Math.max(drift, await wobble(pg));
        const fixes = now.fixes - was.fixes, gap = dist(now.at, real.at);
        console.log(`        ${n} ${play}: 고침 ${fixes}번, 실제 ${f3(real.at)} 화면과 ${gap.toFixed(5)}칸, 움직인 거리 ${dist(real.at, at || HOME).toFixed(2)}칸, 패킷 1초에 ${real.max}개`);
        check(`${n}: 3. ${play}: 고침 0번, 자리 0.001칸 안`, fixes === 0 && gap <= SAME && dist(real.at, at || HOME) > 0.5 && (!reach || reach(real.at)));
      }
      console.log(`        ${n}: 멈춰 선 뒤 화면이 가장 많이 벗어난 거리 ${drift.toFixed(4)}칸`);
      check(`${n}: 3. 멈춰 선 뒤에는 화면이 움직이지 않음`, drift <= SAME);
      await pg.screenshot({ path: `${S}/shots/w-${port}.png` });

      // ------------------------------------------------ 4: 혼자 계산한 것과 달라지면 1초 안에 실제 자리
      const doorway = [8, 9, 11, 12].flatMap((x) => [`${x} 64 -6 stone`, `${x} 65 -6 stone`]);
      // 북쪽을 보는 나무 문 (상태 = 윗칸 0·아래 8 + 열림 0·닫힘 2 + 1)
      const surprises = {
        밀려나기: { act: () => tell('코스', 'vel 0.7 0.2 0.1', 'VEL') },
        순간이동: { act: () => tell('코스', 'tp 30.5 64 -20.5', 'TP') },
        '도중에 닫힌 문': { blocks: [...doorway, '10 64 -6 oak_door:9', '10 65 -6 oak_door:1'], walk: 200, more: 450, // 화면은 벌써 문을 지나간 뒤에야 안다
          act: () => tell('코스', 'set 10 64 -6 oak_door:11;10 65 -6 oak_door:3', 'SET') },
        '죽고 리스폰': { act: async () => { await tell('코스', 'die', 'DIE'); return tell('코스', '', 'RESPAWN'); } },
      };
      for (const [what, { blocks, walk: ahead = 700, more = 120, act }] of Object.entries(surprises)) {
        const was = await ready(pg, blocks);
        await k.down('w');
        await sleep(ahead);
        const [, t0] = await act();
        await sleep(more);
        await k.up('w');
        await sleep(Math.max(0, t0 + 1000 - (performance.timeOrigin + performance.now())));
        const shown = await inPage.look(pg);
        await inPage.closed(pg);
        await sleep(500);
        const real = await truth();
        const gap = dist(shown.at, real.at);
        console.log(`        ${n} ${what}: 1초 뒤 화면 ${f3(shown.at)} 실제 ${f3(real.at)} (${gap.toFixed(4)}칸), 고침 ${shown.fixes - was.fixes}번`);
        check(`${n}: 4. ${what} 뒤 1초 안에 실제 자리`, gap <= SAME);
      }

      // ------------------------------------------------ 다른 사람: 걷는 동안 점이 멈췄다 뛰지 않는다
      await ready(pg);
      await pg.evaluate(() => { window.__dots.length = 0; });
      await tell('코스', 'walker -4.5 -9.5 30', 'WALKER');
      await sleep(7000); // 30칸 = 6.95초
      const dots = await pg.evaluate(() => window.__dots);
      const paces = []; // 0.1초 동안의 빠르기들. 처음과 끝 1초쯤은 뺀다
      for (let i = 0, j = 0; i < dots.length; i++) {
        while (dots[i].t - dots[j].t > 110) j++;
        if (dots[j].x > dots[0].x + 4 && dots[i].x < dots[dots.length - 1].x - 4 && dots[i].t - dots[j].t > 80) paces.push((dots[i].x - dots[j].x) / (dots[i].t - dots[j].t) * 1000);
      }
      console.log(`        ${n}: 다른 사람의 점 ${dots.length}장, 0.1초마다의 빠르기 ${Math.min(...paces).toFixed(2)}~${Math.max(...paces).toFixed(2)}칸/초`);
      check(`${n}: 다른 사람의 점이 걷는 동안 멈추거나 튀지 않음`, paces.length > 150 && Math.min(...paces) > 1 && Math.max(...paces) < 2.2 * WALK);

      // ------------------------------------------------ 발 둘레 블록이 바뀜: 한 번이면 바로 새 지형, 쉬지 않고 바뀌면(자동 농장 옆) 1초에 한 번쯤만 묻는다
      const isMap = (r) => r.method() === 'POST' && r.url().endsWith('/map');
      const was = (await ready(pg)).key;
      await pg.waitForResponse((r) => isMap(r.request())); // 막 받은 참 — 다음 주기의 답은 1초 뒤
      const [, set] = await tell('코스', 'set 14 64 -9 stone', 'SET');
      for (let i = 0; i < 60 && (await inPage.look(pg)).key === was; i++) await sleep(10);
      const fresh = performance.timeOrigin + performance.now() - set;
      let asked = 0;
      const count = (r) => { if (isMap(r)) asked++; };
      await tell('코스', 'farm 12 64 -9', 'FARM');
      await sleep(1000);
      pg.on('request', count);
      await sleep(6000);
      pg.off('request', count);
      await tell('코스', 'clear', 'CLEAR');
      console.log(`        ${n}: 블록 하나가 바뀌고 ${fresh.toFixed(0)}ms 뒤 새 지형, 쉬지 않고 바뀌는 6초 동안 지도 요청 ${asked}번`);
      check(`${n}: 둘레 블록이 바뀌면 바로 새 지형을 받고, 쉬지 않고 바뀌어도 지도는 1초에 한 번쯤만 물음`, fresh < 750 && asked >= 5 && asked <= 8);

      // ------------------------------------------------ 8: 걸어가다 멈추는 즉시 F
      await tell('문', 'doors', 'DOORS');
      await tell('문', 'tp home', 'TP home');
      await choose(pg, '문');
      await sleep(2500);
      await hold(pg, 'w', 330);
      await k.press('f');
      const opened = await tell('문', '', 'DOOR').then(([l]) => l, () => '답 없음');
      const toast = await pg.evaluate(() => { const e = document.getElementById('toast'); return e.hidden ? '' : e.textContent; });
      console.log(`        ${n}: F → ${opened}${toast ? ' · 알림: ' + toast : ''}`);
      check(`${n}: 8. 걸어가다 멈추는 즉시 F → 문이 열림`, opened === 'DOOR open' && !toast);

      // ------------------------------------------------ 9: 두 창
      await choose(pg, '코스');
      const pg2 = await open(port);
      await pg2.waitForSelector('.server');
      await choose(pg2, '코스');
      await ready(pg2);
      await ready(pg);
      await k.down('w');
      await sleep(900);
      await pg2.keyboard.down('d');
      await sleep(1100);
      const t1 = await truth();
      const f1 = await inPage.look(pg);
      await sleep(600);
      const t2 = await truth();
      const f2 = await inPage.look(pg);
      await pg2.keyboard.up('d'); // 먼저 창은 아직 W 를 누르고 있다 — 다시 떼었다 누를 때까지 움직이지 않는다
      await sleep(2500);
      const t3 = await truth();
      const f9 = await inPage.look(pg), s9 = await inPage.look(pg2);
      await k.up('w');
      await sleep(800);
      const t4 = await truth();
      console.log(`        ${n}: 두 창 — 실제 ${[t1, t2, t3, t4].map((t) => f3(t.at)).join(' → ')} · 먼저 창 ${f3(f1.at)} → ${f3(f2.at)} → ${f3(f9.at)} · 나중 창 ${f3(s9.at)}`);
      const laterMoves = t1.at[2] < HOME[2] - 1 && t2.at[2] === t1.at[2] && t2.at[0] > t1.at[0] + 1 && dist(t3.at, t4.at) === 0 && t3.at[2] === t1.at[2];
      const firstFollows = !f1.open && !f9.open && f2.at[0] > f1.at[0] + 1 && dist(f9.at, t3.at) <= SAME && dist(s9.at, t3.at) <= SAME;
      check(`${n}: 9. 두 창: 나중 창만 움직이고 먼저 창은 따라감`, laterMoves && firstFollows);

      // ------------------------------------------------ 5: 가리면·닫으면 멈춤
      const stops = async (end) => {
        await ready(pg);
        await (end === 'close' ? pg2 : pg).keyboard.down('w');
        await sleep(900);
        const a = (await truth()).at;
        if (end === 'close') await pg2.close();
        else await pg.evaluate(() => {
          Object.defineProperty(document, 'hidden', { value: true, configurable: true });
          Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true });
          document.dispatchEvent(new Event('visibilitychange'));
        });
        const t0 = performance.now();
        await sleep(1900);
        const b = (await truth()).at;
        const took = performance.now() - t0;
        await sleep(1500);
        const c = (await truth()).at;
        console.log(`        ${n} ${end === 'close' ? '닫음' : '가림'}: ${f3(a)} → ${(took / 1000).toFixed(2)}초 뒤 ${f3(b)} → ${f3(c)}`);
        return a[2] < HOME[2] - 1 && took <= 2000 && dist(b, c) === 0;
      };
      const stillHidden = await stops('hide');
      await k.up('w');
      await pg.evaluate(() => { delete document.hidden; delete document.visibilityState; document.dispatchEvent(new Event('visibilitychange')); });
      const stillClosed = await stops('close');
      check(`${n}: 5. 가리면·닫으면 2초 안에 멈춤`, stillHidden && stillClosed);

      // ------------------------------------------------ 지도를 안 보는 동안(좁은 화면의 채팅 탭)도 걷고, 지도로 돌아오면 실제 자리
      await pg.setViewportSize({ width: 700, height: 800 });
      await pg.click('[data-tab=chat]');
      await ready(pg).catch(() => {});
      await pg.evaluate(() => document.activeElement && document.activeElement.blur());
      await hold(pg, 'w', 1800);
      await inPage.closed(pg);
      await sleep(500);
      const far = await truth();
      await pg.click('[data-tab=move]');
      await sleep(1500);
      const backAt = (await inPage.look(pg)).at;
      console.log(`        ${n}: 채팅 탭에서 걸은 실제 자리 ${f3(far.at)}, 지도로 돌아온 화면 ${f3(backAt)}`);
      check(`${n}: 지도를 안 보는 동안에도 걷고, 지도로 돌아오면 실제 자리`, far.at[2] < HOME[2] - 5 && dist(backAt, far.at) <= SAME);
      await pg.close();
      console.log(`        ${n}: 어느 1초에든 이동 패킷 가장 많이 ${busiest}개`);
      check(`${n}: 6. 어느 1초에도 이동 패킷 21개까지 (${busiest})`, busiest <= 21);
    }
    if (problems.length) console.log(problems.slice(0, 20).join('\n'));
    check('화면 오류 없음', problems.length === 0);
  } catch (e) {
    console.log('FAIL', e.stack);
    results.push(false);
  } finally {
    await browser.close();
    for (const p of relays) p.kill();
  }
  const passed = results.filter(Boolean).length;
  console.log(`RESULT walk-web ${passed}/${results.length}`);
  process.exit(passed === results.length ? 0 : 1);
})();
