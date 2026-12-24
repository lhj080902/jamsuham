// 화면이 먼저 걷는 판단(web/steer.js) 시험 — 서버·브라우저 없이 node 로 돈다.
// 실행: harness walktrace <파일> 로 지형을 만들고 → node tools/test-server/cloud/steer-test.mjs <파일> [부른 차례를 적을 파일 — harness pilot 이 읽는다]
// (마지막 줄 RESULT steer n/n, 하나라도 실패면 종료 코드 1)
// 노트북은 흉내다: 엔진의 InputTape 와 같은 규칙으로 조각을 받아 50ms 마다 walk.js 로 한 틱씩 걷고, 0.1초마다 내 상태를 보낸다.
import { readFileSync } from 'node:fs';
import { region, bodyFrom, step } from '../../../cloud/src/main/resources/web/walk.js';
import { pilot as webPilot } from '../../../cloud/src/main/resources/web/steer.js';
import { recorder } from './record.mjs';

const rec = recorder(process.argv[3]);
const pilot = rec.object('pilot', webPilot);

const results = [];
function check(name, actual, expected) {
  const pass = JSON.stringify(actual) === JSON.stringify(expected);
  results.push(pass);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass ? '' : `\n        기대: ${JSON.stringify(expected)}\n        실제: ${JSON.stringify(actual)}`));
}
const scenes = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const scene = (name) => scenes.find((c) => c.name === name);
const flat = scene('평지 대각선'), wallScene = scene('벽 타기'), stairScene = scene('계단·반 블록 오르기');
const rest = (x, z, y = 64) => ({ x, y, z, vx: 0, vy: 0, vz: 0, ground: true, sneak: false });
/** 높이 64 의 끝없는 평지에서 [x0] 칸부터 40칸 (청크 끝에 막히지 않게) */
function floor(x0, k = `floor${x0}`) {
  const cells = Uint8Array.from({ length: 40 * 40 * 32 }, (_, i) => (i < 40 * 40 * 16 ? 2 : 0));
  return { k, x0, y0: 48, z0: -16, sx: 40, sy: 32, sz: 40, minY: -64, shapes: [[], [0, 0, 0, 32, 32, 32], [0, 0, 0, 32, 32, 32]], cells: Buffer.from(cells).toString('base64') };
}
const dist = (a, b) => Math.hypot(a.x - b.x, a.y - b.y, a.z - b.z);

/** 정해진 순서의 난수 (실패를 그대로 다시 볼 수 있게) */
function rng(seed) {
  let s = seed;
  return () => { s = (s * 1103515245 + 12345) % 2147483648; return s / 2147483648; };
}

/** 노트북: 엔진의 InputTape(offer·poll·drop) + Body */
function laptop(near, start) {
  const r = region(near);
  const b = bodyFrom(start);
  let run = null, tick = 0, queue = [], gone = [], startAt = 0, ended = false, dryAt = null, yaw = 0;
  const drop = () => {
    if (run === null) return;
    gone.push(run);
    if (gone.length > 8) gone.shift();
    run = null; tick = 0; queue = []; ended = false; dryAt = null;
  };
  return {
    b,
    plays: [], // 재생한 틱의 시각
    get run() { return run; },
    get lag() { return queue.length; },
    offer({ run: id, from, f, end }, now) {
      const frames = f.flatMap(([n, e, s, k]) => Array.from({ length: n }, () => [e, s, k]));
      if (gone.includes(id)) return;
      if (id !== run) {
        if (from !== 0 || !frames.length) return;
        drop();
        run = id;
        startAt = now + 100;
      }
      const next = tick + queue.length;
      if (ended || from < 0 || from > next) return;
      const fresh = frames.slice(next - from), take = fresh.slice(0, 60 - queue.length);
      queue.push(...take);
      if (!end || take.length < fresh.length) return;
      ended = true;
      if (!queue.length) drop();
    },
    tick(now) {
      let f = [0, 0, 0];
      if (run !== null) {
        if (!ended && now < startAt) return;
        if (!queue.length) {
          dryAt ??= now;
          if (now - dryAt < 1500) return;
          drop();
        } else {
          f = queue.shift();
          dryAt = null;
          tick++;
          this.plays.push(now);
          if (ended && !queue.length) drop();
        }
      }
      if (f[0] || f[1]) yaw = Math.atan2(-f[0], f[1]) * 180 / Math.PI;
      step(b, f, r);
    },
    /** 새 접속: 녹음을 모르는 새 엔진 */
    fresh() { drop(); gone = []; },
    me: () => ({ ...(run === null ? {} : { run }), tick, next: tick + queue.length, ...b, yaw }),
  };
}

const FAST = { name: '왕복 100ms', delay: () => 50 };
const SLOW = { name: '왕복 300ms + 흔들림', delay: (rand) => 100 + rand() * 100 };

/**
 * 창과 노트북을 함께 돌린다 (시각은 흉내). 창마다 그림 [frame]ms + 25ms 타이머(실제 move.js 처럼), 노트북은 50ms 틱·100ms 소식.
 * 길마다 순서가 지켜진다. keys = [[ms, 동, 남, 비트]…], at = [[ms, 함수]…]
 */
function world({ net = FAST, near = flat.near, start = rest(3.5, 3.5), frame = 1000 / 60, timer = 25, seed = 1, windows = 1 } = {}) {
  const rand = rng(seed);
  const lap = laptop(near, start);
  const w = { now: 0, lap, views: [], online: true };
  const events = [];
  const later = (at, fn) => { let i = events.length; while (i > 0 && events[i - 1].at > at) i--; events.splice(i, 0, { at, fn }); };
  const pipe = () => { let last = 0; return (fn) => { last = Math.max(last, w.now + net.delay(rand)); later(last, fn); }; };
  const up = pipe();
  w.pilots = Array.from({ length: windows }, (_, i) => {
    const p = pilot('abcdefg'[i]);
    p.live(true);
    p.region(near);
    p.me(lap.me(), 0, 0);
    const down = pipe();
    p.down = (fn) => down(fn);
    p.send = () => {
      const piece = p.out(w.now);
      if (!piece) return;
      const back = pipe(), at = w.now;
      up(() => { if (w.online) lap.offer(piece, w.now); back(() => p.done(w.now - at)); });
    };
    p.hold = (e, s, k) => { p.press(e, s, k, w.now); p.send(); };
    return p;
  });
  const p = w.pilots[0];
  const every = (ms, first, fn) => { const go = (at) => later(at, () => { fn(); go(at + ms); }); go(first); };
  every(50, 13, () => lap.tick(w.now));
  let told = JSON.stringify(lap.me());
  every(100, 31, () => {
    const me = lap.me(), text = JSON.stringify(me), t = w.now;
    if (text === told || !w.online) return;
    told = text;
    for (const q of w.pilots) q.down(() => q.me(me, t, w.now));
  });
  // 1초마다의 지도 답에도 내 상태가 있다
  every(1000, 700, () => { if (w.online) { const me = lap.me(), t = w.now, asked = t - net.delay(rand); for (const q of w.pilots) q.down(() => { q.took(w.now - asked); q.me(me, t, w.now); }); } });
  if (timer) every(timer, timer, () => { if (!w.frozen) for (const q of w.pilots) { q.tick(w.now); q.send(); } });
  every(frame, frame, () => {
    if (w.frozen) return;
    for (const q of w.pilots) q.tick(w.now);
    if (!timer) for (const q of w.pilots) q.send();
    const v = p.view(w.now);
    if (v) w.last = v;
    w.views.push(v && { at: w.now, ...v });
  });
  w.until = (ms) => {
    while (events.length && events[0].at <= ms) { const e = events.shift(); w.now = e.at; e.fn(); }
    w.now = ms;
    return w;
  };
  w.keys = (list) => { for (const [ms, e, s, k = 0] of list) later(ms, () => p.hold(e, s, k)); return w; };
  w.at = (ms, fn) => { later(ms, fn); return w; };
  w.p = p;
  return w;
}

// ---------------- 평소: 화면이 먼저 걷고, 노트북은 같은 길을 걷는다
const PLAYS = [
  { name: '곧게', keys: [[0, 100, 0], [2000, 0, 0]] },
  { name: '톡톡 누르기', keys: [[0, 100, 0], [40, 0, 0], [200, 100, 0], [260, 0, 0], [330, 100, 0], [480, 0, 0], [500, 0, 100], [530, 0, 0]] },
  { name: '떼고 0.1~1초 안에 다시', keys: [[0, 100, 0], [400, 0, 0], [500, 100, 0], [900, 0, 0], [1300, 0, 100], [1700, 0, 0], [2700, -100, 0], [3000, 0, 0]] },
  { name: 'A → D', start: rest(8.5, 8.5), keys: [[0, -100, 0], [600, 100, 0], [1200, 0, 0]] },
  { name: 'A·D 를 같이 눌렀다 하나만', start: rest(8.5, 8.5), keys: [[0, -100, 0], [500, 0, 0], [900, 100, 0], [1300, 0, 0]] },
  { name: '점프하며 걷기', keys: [[0, 71, 71, 1], [1900, 0, 0]] },
  { name: '제자리 점프 한 번', keys: [[0, 0, 0, 1], [80, 0, 0]] },
  { name: '계단', near: stairScene.near, start: stairScene.start, keys: [[0, 100, 0], [2200, 0, 0]] },
  { name: '벽 타기', near: wallScene.near, start: wallScene.start, keys: [[0, 100, 60], [1500, 100, 0, 1], [2300, 0, 0]] },
  { name: '웅크리고 걷기', keys: [[0, 100, 0, 2], [1500, 100, 0], [2000, 0, 0]] },
  { name: '조이스틱을 돌리기', start: rest(8.5, 8.5), keys: Array.from({ length: 60 }, (_, i) => [i * 33, Math.round(100 * Math.cos(i / 9)), Math.round(100 * Math.sin(i / 9))]).concat([[2000, 0, 0]]) },
];
for (const net of [FAST, SLOW]) {
  const w0 = world({ net });
  w0.keys([[0, 100, 0]]).until(16);
  check(`${net.name}: 누른 그 순간 첫 틱`, w0.p.view(16).x > 3.5, true);
  let seed = 7;
  for (const play of PLAYS) {
    const w = world({ net, near: play.near, start: play.start, seed: seed++ }).keys(play.keys);
    const end = play.keys[play.keys.length - 1][0];
    w.until(end + 2500);
    check(`${net.name}: ${play.name} — 고침 0번, 멈춘 자리 같음, 뗀 뒤 닫힘`, [w.p.fixes, dist(w.last, w.lap.b) <= 1e-9, w.p.open(), w.lap.run], [0, true, false, null]);
  }
  // 그림마다의 움직임: 곧게 걷는 동안 멈춘 그림·튀는 그림이 없다
  const s = world({ net, seed: 3 }).keys([[0, 100, 0]]).until(2200);
  const per = s.views.filter((v) => v.at > 600).map((v, i, a) => (i ? (v.x - a[i - 1].x) / (v.at - a[i - 1].at) * 1000 : null)).slice(1);
  check(`${net.name}: 그림마다 같은 빠르기 (${Math.min(...per).toFixed(2)}~${Math.max(...per).toFixed(2)}칸/초)`, Math.min(...per) > 4.2 && Math.max(...per) < 4.4, true);
}

// ---------------- 방해
for (const net of [FAST, SLOW]) {
  let w = world({ net, start: rest(3.5, 8.5) }).keys([[0, 100, 0], [800, 0, 0]]).at(500, () => { w.lap.b.vz = -0.6; });
  w.until(1500);
  const shown = () => w.p.view(w.now) ?? w.last;
  check(`${net.name}: 밀려나면 1초 안에 실제 자리 (고침 ${w.p.fixes}번, 차이 ${dist(shown(), w.lap.b).toFixed(4)})`, [w.p.fixes > 0, dist(shown(), w.lap.b) <= 0.001], [true, true]);
  const jumps = (list) => list.filter((v, i, a) => i && Math.hypot(v.x - a[i - 1].x, v.z - a[i - 1].z) > 0.5).length;
  check(`${net.name}: 고치는 동안 튀지 않음`, jumps(w.views.filter(Boolean)), 0);
  w = world({ net, start: rest(2.5, 3.5) }).keys([[0, 100, 0], [800, 0, 0]]).at(500, () => { w.lap.b.z = 14.5; });
  w.until(1500);
  check(`${net.name}: 8칸 넘는 순간이동은 바로 (그림 한 장에)`, [jumps(w.views.filter(Boolean)), dist(shown(), w.lap.b) <= 0.001], [1, true]);
}
{
  const w = world({ start: rest(3.5, 8.5) }).keys([[0, 100, 0]]).at(500, () => { w.lap.b.z = 12.5; });
  w.until(2000);
  const z = w.views.map((v) => v.z), moved = z.map((v, i) => (i ? v - z[i - 1] : 0)).filter((d) => d > 1e-6);
  check(`4칸 어긋나면 약 0.2초에 걸쳐 (그림 ${moved.length}장, 가장 크게 ${Math.max(...moved).toFixed(2)}칸)`, moved.length >= 11 && moved.length <= 14 && Math.max(...moved) < 0.45, true);
}

// ---------------- 느린 인터넷(왕복 1.1~1.3초): 4초 누르면 끝까지 걷고 되돌아가지 않는다 — 언제 눌러도 (1초마다의 지도 답이 첫 확인보다 먼저 올 수 있다)
{
  const bad = [];
  for (let i = 0; i < 20; i++) {
    const at = 2000 + i * 53;
    const w = world({ net: { delay: (rand) => 550 + rand() * 100 }, near: floor(-8), start: rest(0.5, 3.5), seed: i + 1 }).keys([[at, 100, 0], [at + 4000, 0, 0]]);
    w.until(at + 9000);
    const seen = w.views.filter(Boolean);
    if (w.lap.b.x < 17 || w.p.fixes || dist(w.last, w.lap.b) > 1e-9 || seen.some((v, j) => j && v.x < seen[j - 1].x - 0.01)) bad.push(`${at}ms: ${(w.lap.b.x - 0.5).toFixed(1)}칸`);
  }
  check('왕복 1.1~1.3초: 4초 누르면 16.5칸 넘게 걷고 되돌아가지 않음', bad, []);
}

// ---------------- 두 창
{
  const w = world({ windows: 2, start: rest(8.5, 8.5) });
  const [a, b] = w.pilots;
  a.hold(100, 0, 0);
  w.until(800);
  b.hold(-100, 0, 0);
  w.until(1500);
  const mid = [a.open(), b.open(), w.lap.run];
  w.until(2500); // 먼저 창은 계속 누르고 있다
  const still = [a.open(), a.fixes >= 0];
  b.hold(0, 0, 0);
  w.until(4500);
  const afterB = a.open(); // 나중 창이 끝나도 먼저 창은 뗄 때까지
  a.hold(0, 0, 0);
  a.hold(0, 100, 0);
  w.until(4600);
  check('두 창: 나중 창만, 먼저 창은 뗄 때까지 안 엶', [mid, still, afterB, a.open()], [[false, true, 'b-1'], [false, true], false, true]);
}

// ---------------- 느린 화면
{
  const go = (frame, timer) => { const w = world({ frame, timer }).keys([[0, 100, 0], [1510, 0, 0]]); w.until(4500); return w; };
  const at60 = go(1000 / 60, 25), at22 = go(45, 0);
  check('초당 22장이어도 고침 0번, 걸은 거리 같음', [at22.p.fixes, at22.last.x === at60.last.x], [0, true]);
  const w = world({}).keys([[0, 100, 0]]);
  w.until(1000);
  const n0 = w.p.spot().tick;
  w.frozen = true;
  w.until(1300);
  w.frozen = false;
  w.p.tick(1300);
  w.p.tick(1310);
  const n1 = w.p.spot().tick;
  w.keys([[2000, 0, 0]]).until(4500);
  check('화면이 0.3초 멈추면 4틱만 하고 나머지는 버림, 고침 0번', [n1 - n0, w.p.fixes, dist(w.last, w.lap.b) <= 1e-9], [4, 0, true]);
}

// ---------------- 잠수가 끊겼다 다시 붙음 (새 엔진은 녹음을 모른다)
{
  const again = (keys) => {
    const w = world({ start: rest(3.5, 8.5) }).keys(keys);
    w.until(900);
    const run = w.p.spot()?.run;
    w.lap.fresh();
    Object.assign(w.lap.b, rest(6.5, 8.5));
    w.until(2200);
    return { run, w, moved: w.lap.b.x - 6.5 };
  };
  const idle = again([[0, 100, 0], [880, 0, 0]]), held = again([[0, 100, 0]]);
  check('다시 붙음: 손을 뗐으면 안 걸음, 누르고 있으면 새 번호로', [idle.run, idle.w.p.open(), idle.moved, held.run, held.w.p.spot()?.run, held.moved > 2], ['a-1', false, 0, 'a-1', 'a-2', true]);
}

// ---------------- 조각과 확인 (창 하나만)
const ready = (id = 'w') => { const p = pilot(id); p.live(true); p.region(flat.near); p.me({ tick: 0, next: 0, ...rest(3.5, 3.5), yaw: 0 }, 1000, 0); return p; };
{
  const p = ready();
  check('누르기 전: 조각 없음, 계산 안 함', [p.open(), p.out(0), p.spot(), p.view(0), p.yaw()], [false, null, null, null, null]);
  p.press(0, 0, 2, 0);
  check('웅크리기만으로는 안 엶', p.open(), false);
  p.press(100, 0, 0, 0);
  check('첫 조각은 바로', p.out(0), { run: 'w-1', from: 0, f: [[1, 100, 0, 0]], end: false });
  p.tick(50);
  check('그 사이는 0.1초마다', p.out(50), null);
  p.tick(100);
  check('확인 전에는 처음부터 전부', p.out(100), { run: 'w-1', from: 0, f: [[3, 100, 0, 0]], end: false });
  p.me({ run: 'w-1', tick: 1, next: 3, ...rest(3.5, 3.5), yaw: -90 }, 1200, 110);
  p.tick(150);
  p.tick(200);
  p.press(0, 0, 0, 210);
  p.tick(250);
  check('조각: 확인받은 다음부터 전부, 같은 입력은 묶음', p.out(250), { run: 'w-1', from: 3, f: [[2, 100, 0, 0], [1, 0, 0, 0]], end: false });
  check('문에 붙일 차례 = 지금까지의 틱', p.spot(), { run: 'w-1', tick: 6 });
  p.tick(300);
  p.tick(350);
  check('답을 기다리는 요청은 4개까지', [!!p.out(350), p.out(460)], [true, null]);
  p.done(100);
  check('답이 오면 다시 보냄', !!p.out(460), true);
}
{
  // 답이 1.2초 걸리는 인터넷: 넷을 몰아 보내고 쉬지 않고 0.3초마다 나누어 보낸다
  const p = ready();
  p.took(1200);
  p.press(100, 0, 0, 0);
  const sent = [];
  for (let t = 0; t <= 1800; t += 50) {
    p.tick(t);
    if (sent.includes(t - 1200)) p.done(1200);
    if (p.out(t)) sent.push(t);
  }
  check('답이 늦으면 걸린 시간의 1/4 마다', sent, [0, 300, 600, 900, 1200, 1500, 1800]);
  for (let i = 0; i < 3; i++) p.done(100);
  check('다시 빨라지면 0.1초마다', [!!p.out(1900), p.out(1950), !!p.out(2000)], [true, null, true]);
}
{
  const p = ready();
  p.press(100, 0, 0, 0);
  p.out(0);
  p.me({ run: 'w-1', tick: 1, next: 1, ...rest(3.5, 3.5), yaw: 0 }, 1100, 60);
  p.press(0, 100, 2, 70);
  p.tick(100);
  const hidden = p.hide(120);
  check('가릴 때: 빈 틱 하나와 end, 바로 닫힘', [hidden, p.open(), p.out(500), p.hide(130)], [{ run: 'w-1', from: 1, f: [[1, 100, 0, 0], [1, 0, 100, 2], [1, 0, 0, 0]], end: true }, false, null, null]);
  p.tick(600);
  check('가린 뒤에는 누르던 키로 다시 열지 않음', p.open(), false);
  p.press(100, 0, 0, 700);
  check('다음 녹음은 새 번호', p.out(700).run, 'w-2');
}
{
  // 몸이 멈춘 것을 확인하면 end 를 한 번
  const p = ready();
  p.press(100, 0, 0, 0);
  p.press(0, 0, 0, 30);
  p.out(30);
  for (let t = 50; t <= 600; t += 50) p.tick(t);
  const still = { ...rest(p.view(600).x, 3.5), yaw: -90 };
  p.me({ run: 'w-1', tick: 1, next: 13, ...still }, 1600, 610);
  const early = p.out(620).end;
  p.done();
  const moving = [{ vx: 0.01 }, { vz: 0.01 }, { vy: -0.1 }, { ground: false }].map((not, i) => {
    p.me({ run: 'w-1', tick: 9 + i, next: 13, ...still, ...not }, 1700 + i * 10, 730 + i * 100);
    const e = p.out(730 + i * 100).end;
    p.done();
    return e;
  });
  p.me({ run: 'w-1', tick: 13, next: 13, ...still }, 1800, 1050);
  const before = [p.open(), !!p.view(1050)];
  check('몸이 멈춘 뒤에야 end, 한 번만', [early, moving, before, p.out(1050), p.open(), p.view(1050), p.out(2000)], [false, [false, false, false, false], [true, true], { run: 'w-1', from: 13, f: [], end: true }, false, null, null]);
  const q = ready('q');
  q.press(0, 0, 1, 0);
  q.press(0, 0, 0, 20);
  for (let t = 50; t <= 3100; t += 50) { q.tick(t); if (t % 500 === 0) q.me({ run: 'q-1', tick: t / 50, next: t / 50, ...rest(3.5, 3.5), ground: false, vy: -1, yaw: 0 }, 1000 + t, t); }
  check('뗀 지 3초면 떨어지는 중이어도 닫음', [q.out(3100)?.end, q.open()], [true, false]);
}
{
  // 멈춘 것을 확인한 바로 그때 다시 누름: 닫지 않고 이어서 — 다시 떼어도 그 걸음이 멈출 때까지는 안 닫는다
  const p = ready();
  p.press(100, 0, 0, 0);
  p.press(0, 0, 0, 30);
  for (let t = 50; t <= 600; t += 50) p.tick(t);
  p.me({ run: 'w-1', tick: 13, next: 13, ...rest(p.view(600).x, 3.5), yaw: -90 }, 1600, 610);
  p.press(0, 100, 0, 620);
  const held = p.out(620).end;
  p.tick(650);
  p.press(0, 0, 0, 660);
  check('닫으려던 순간 다시 누르면 이어짐', [held, p.out(750).end, p.spot()], [false, false, { run: 'w-1', tick: 14 }]);
}
{
  const p = ready();
  p.live(false);
  p.press(100, 0, 0, 0);
  const dead = p.open();
  p.live(true);
  p.tick(50);
  const waiting = p.open();
  p.me({ tick: 0, next: 0, ...rest(3.5, 3.5), yaw: 0 }, 2000, 100);
  p.tick(110);
  check('실시간 연결이 끊긴 동안은 새로 안 엶, 이어져서 자리를 받으면 엶', [dead, waiting, p.open()], [false, false, true]);
  const q = ready();
  q.live(false);
  q.press(100, 0, 0, 0);
  q.me({ tick: 0, next: 0, ...rest(3.5, 3.5), yaw: 0 }, 2000, 100); // 지도 답은 실시간 연결이 끊겨 있어도 온다
  q.tick(110);
  const cut = q.open();
  q.press(0, 0, 0, 120);
  q.live(true);
  q.tick(130);
  check('끊긴 동안 온 지도 답으로도 안 엶, 그사이 떼었으면 이어져도 안 엶', [cut, q.open()], [false, false]);
  const after = ['hide', 'reset'].map((what) => {
    const o = ready();
    o.live(false);
    o.press(100, 0, 0, 0);
    o.me({ tick: 0, next: 0, ...rest(3.5, 3.5), yaw: 0 }, 2000, 100);
    o[what]();
    o.live(true);
    o.tick(110);
    return o.open();
  });
  check('끊긴 동안 가렸거나 서버를 바꿨으면 이어져도 안 엶', after, [false, false]);
}
{
  const p = ready();
  p.press(100, 0, 0, 0);
  for (let t = 50; t <= 1950; t += 50) p.tick(t);
  const at40 = p.open();
  p.tick(2000);
  const at41 = p.open();
  p.tick(2100);
  p.press(100, 100, 0, 2100);
  const still = p.open(); // 노트북의 지금 자리를 모르는데 옛 자리에서 다시 걸으면 화면이 되돌아간다
  p.me({ run: 'w-1', tick: 5, next: 5, ...rest(4.1, 3.5), yaw: 0 }, 3000, 2200);
  p.tick(2250);
  const closing = p.open();
  p.me({ tick: 0, next: 0, ...rest(5, 3.5), yaw: 0 }, 4500, 3700);
  p.tick(3750);
  const anew = [p.spot()?.run, p.view(3750).x];
  for (let t = 3800; t <= 6000; t += 50) p.tick(t); // 이번에도 아무 확인이 없음
  check('확인 못 받은 틱 40개를 넘으면 버리고, 노트북의 새 자리를 받으면 새로 엶', [at40, at41, still, closing, anew, p.open()], [true, false, false, false, ['w-2', 5], false]);
}
{
  const p = ready();
  p.press(100, 0, 0, 0);
  p.me({ run: 'other-9', tick: 50, next: 52, ...rest(3.5, 3.5), yaw: 0 }, 1100, 300);
  p.me({ tick: 0, next: 0, ...rest(3.5, 3.5), yaw: 0 }, 1200, 900);
  p.me({ run: 'other-9', tick: 68, next: 70, ...rest(3.5, 3.5), yaw: 0 }, 2000, 1900);
  const early = p.open();
  p.me({ run: 'other-9', tick: 70, next: 72, ...rest(3.5, 3.5), yaw: 0 }, 2100, 2000);
  check('첫 확인 전 2초 동안은 다른 번호를 넘기고, 그 뒤에는 짐', [early, p.open()], [true, false]);
  p.press(0, 0, 0, 2200);
  p.press(100, 0, 0, 2300);
  p.me({ run: 'w-2', tick: 0, next: 1, ...rest(3.5, 3.5), yaw: 0 }, 2300, 2400);
  p.me({ tick: 0, next: 0, ...rest(3.5, 3.5), yaw: 0 }, 2400, 2500);
  p.tick(2510);
  check('졌다가 다시 눌러 연 것은 노트북이 버려도 이어서 새로 엶', p.spot()?.run, 'w-3');
}
{
  const p = ready();
  p.press(100, 0, 0, 0);
  for (let t = 50; t <= 200; t += 50) p.tick(t);
  p.me({ run: 'w-1', tick: 3, next: 4, ...rest(9, 3.5), yaw: 0 }, 11_500, 210);
  const fixed = p.fixes;
  p.me({ run: 'w-1', tick: 1, next: 2, ...rest(1, 3.5), yaw: 0 }, 11_400, 220);
  check('늦게 온 옛 상태는 버림', [fixed, p.fixes], [1, 1]);
  p.me({ run: 'w-1', tick: 4, next: 5, ...rest(1, 3.5), yaw: 0 }, 20, 230);
  check('시계가 크게 뒤로 가면 새 시계로 봄', p.fixes, 2);
}
{
  // 노트북이 55틱 뒤에서 재생하고 있어도 견줄 수 있다 (60틱을 기억), 그보다 오래된 것은 넘긴다
  const p = ready();
  p.region(floor(-8));
  p.press(100, 0, 0, 0);
  for (let t = 50; t <= 4000; t += 50) { p.tick(t); p.me({ run: 'w-1', tick: 0, next: t / 50, ...rest(3.5, 3.5), yaw: 0 }, 1000 + t, t); }
  const n = p.spot().tick;
  p.me({ run: 'w-1', tick: n - 61, next: n, ...rest(0, 3.5), yaw: 0 }, 6000, 4001);
  const old = p.fixes;
  p.me({ run: 'w-1', tick: n - 60, next: n, ...rest(0, 3.5), yaw: 0 }, 6100, 4002);
  check('60틱 앞까지 견줌', [n > 61, old, p.fixes], [true, 0, 1]);
}
{
  // 고치는 중에 또 고쳐도 보이던 자리에서 이어진다, 두 번째가 순간이동이면 바로
  const p = ready();
  p.region(floor(-16));
  p.press(100, 0, 0, 0);
  for (let t = 50; t <= 200; t += 50) p.tick(t);
  p.me({ run: 'w-1', tick: 4, next: 4, ...rest(6.5, 3.5), yaw: 0 }, 1200, 210);
  p.tick(250);
  const before = p.view(260);
  p.me({ run: 'w-1', tick: 5, next: 5, ...rest(6.5, 7.5), yaw: 0 }, 1300, 260);
  const after = p.view(260);
  p.tick(300);
  p.me({ run: 'w-1', tick: 6, next: 6, ...rest(-9.5, 7.5), yaw: 0 }, 1400, 310);
  const jumped = p.view(310);
  check('고치는 중에 또 고쳐도 이어짐, 순간이동이면 바로', [dist(before, after) < 1e-9, before.x < 6.5, p.fixes, Math.abs(jumped.x + 9.5) < 0.3 && jumped.z === 7.5], [true, true, 3, true]);
}
{
  // 구역 끝으로 걸어 나감: 계산만 멈추고, 새 구역이 오면 노트북과 같은 자리였어도 다시 계산
  const p = ready();
  p.region(floor(-16));
  p.me({ tick: 0, next: 0, ...rest(18.2, 3.5), yaw: 0 }, 1100, 0); // 구역 끝에서 5칸 안이 되는 것은 x 19 부터
  p.press(100, 0, 0, 0);
  const inside = p.view(10) !== null;
  for (let t = 50; t <= 500; t += 50) p.tick(t);
  const out = p.view(500);
  const q = bodyFrom(rest(18.2, 3.5)), r = region(floor(-16));
  for (let i = 0; i < 3; i++) step(q, [100, 0, 0], r);
  const me = { run: 'w-1', tick: 3, next: 11, ...q, yaw: -90 };
  p.me(me, 1500, 510);
  const still = p.view(510);
  p.region(floor(-8));
  p.me(me, 1600, 520);
  check('구역 끝에서 계산을 멈추고, 새 구역이 오면 다시', [inside, out, still, p.view(520).x > 19, p.fixes], [true, null, null, true, 0]);
  p.me({ run: 'w-1', tick: 11, next: 11, ...rest(500, 3.5), yaw: 0 }, 1700, 530);
  check('노트북의 자리가 구역 밖이면 계산을 멈춤', [p.view(530), p.open()], [null, true]);
}
{
  const p = pilot('w');
  const keys = [floor(-8), null, { ...floor(0), cells: '' }].map((near) => { p.region(near); return p.regionKey(); });
  check('가진 구역의 열쇠: 없거나 모양이 틀리면 null', [pilot('w').regionKey(), ...keys], [null, 'floor-8', null, null]);
}
{
  const p = pilot('w');
  p.live(true);
  p.me({ tick: 0, next: 0, ...rest(3.5, 3.5), yaw: 0 }, 1000, 0);
  p.press(100, 0, 0, 0);
  check('구역이 없으면 기록만', [p.open(), p.view(0), p.out(0).f], [true, null, [[1, 100, 0, 0]]]);
  p.region(flat.near);
  p.tick(50);
  p.tick(100);
  p.me({ run: 'w-1', tick: 1, next: 1, ...rest(3.6, 3.5), yaw: 0 }, 1100, 110);
  p.tick(150);
  check('구역이 오면 다음 상태부터 계산 (고침은 아님)', [p.view(150).x > 3.6, p.fixes], [true, 0]);
  p.region(null);
  p.tick(200);
  check('구역이 없어지면 계산만 멈춤', [p.open(), p.view(200)], [true, null]);
  const far = ready('far');
  far.me({ tick: 0, next: 0, ...rest(1000, 1000), yaw: 0 }, 1100, 0);
  far.press(100, 0, 0, 0);
  check('구역 밖이면 기록만', [far.open(), far.view(10)], [true, null]);
}
{
  // 노트북에 밀린 틱이 7개면 한 틱을 52.5ms 로
  const ticksIn = (behind) => {
    const p = ready();
    p.press(100, 0, 0, 0);
    let n0 = 0;
    for (let t = 1; t <= 11_500; t++) {
      p.tick(t);
      if (t % 100 === 0) { const n = p.spot().tick; p.me({ run: 'w-1', tick: n - behind, next: n, ...rest(3.5, 3.5), yaw: 0 }, 1000 + t, t); }
      if (t === 1000) n0 = p.spot().tick;
    }
    return p.spot().tick - n0;
  };
  check('밀린 틱 7개면 52.5ms, 6개면 50ms', [ticksIn(7), ticksIn(6)], [200, 210]);
}
{
  const p = ready();
  p.press(100, 0, 0, 0);
  const east = p.yaw();
  p.press(0, -100, 0, 60);
  const north = p.yaw();
  p.press(0, 0, 0, 120);
  p.tick(150);
  const kept = p.yaw();
  p.hide(200);
  const none = p.yaw();
  p.press(0, 0, 1, 300);
  check('화살표: 누르는 즉시 그 방향, 떼어도 닫힐 때까지 그대로, 점프만이면 없음', [east, Math.abs(north), Math.abs(kept), none, p.yaw()], [-90, 180, 180, null, null]);
}
{
  const p = ready();
  p.press(100, 0, 0, 0);
  p.out(0);
  p.reset();
  p.tick(100);
  p.me({ tick: 0, next: 0, ...rest(12.5, 3.5), yaw: 0 }, 50, 110); // 다른 서버의 시계는 조금 작을 수 있다
  p.tick(150);
  const quiet = [p.open(), p.view(150)];
  p.press(0, 100, 0, 200);
  const blind = [p.open(), p.view(210), p.out(200).run]; // 지난 구역은 쓰지 않는다
  p.hide();
  p.region(flat.near);
  p.press(0, 100, 0, 300);
  check('서버를 바꿈: 다 잊고, 다시 눌러야 엶, 새 서버의 자리에서 시작', [quiet, blind, p.view(300).x], [[false, null], [true, null, 'w-2'], 12.5]);
}

rec.save();
const passed = results.filter(Boolean).length;
console.log(`RESULT steer ${passed}/${results.length}`);
if (passed !== results.length) process.exit(1);
