// 지도에서 노트북이 알린 자리를 이어 그리는 판단(web/follow.js) 시험 — 서버·브라우저 없이 node 로 돈다.
// 실행: node tools/test-server/cloud/follow-test.mjs [부른 차례를 적을 파일 — harness pilot 이 읽는다]   (마지막 줄 RESULT follow n/n, 하나라도 실패면 종료 코드 1)
import * as web from '../../../cloud/src/main/resources/web/follow.js';
import { recorder } from './record.mjs';

const { GRID_MARGIN, SNAP } = web;
const rec = recorder(process.argv[2]);
const serverClock = rec.object('serverClock', web.serverClock), track = rec.object('track', web.track);
const turn = rec.func('turn', web.turn), gridDrift = rec.func('gridDrift', web.gridDrift);

const results = [];
function check(name, actual, expected) {
  const pass = JSON.stringify(actual) === JSON.stringify(expected);
  results.push(pass);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass ? '' : `\n        기대: ${JSON.stringify(expected)}\n        실제: ${JSON.stringify(actual)}`));
}
const r3 = (v) => Math.round(v * 1000) / 1000;
const X = (p) => (p ? r3(p.x) : null);

check('정한 값', [GRID_MARGIN, SNAP], [10, 8]);

// ---- 노트북 시계: 가장 빨리 온 소식을 기준으로
let c = serverClock();
check('시계: 소식이 없으면 null', c.at(1000), null);
c.seen(5000, 1080); // 80ms 걸려 옴
check('시계: 방금 받은 소식의 시각', c.at(1080), 5000);
c.seen(5100, 1150); // 50ms 걸려 옴 — 더 빠른 길
c.seen(5200, 1340); // 140ms 걸려 옴
check('시계: 늦게 온 소식에 흔들리지 않음', c.at(1340), 5290);
for (let i = 0; i < 30; i++) c.seen(6000 + i * 100, 2070 + i * 100); // 이제 늘 70ms
check('시계: 최근 30개만 봄', c.at(5000), 8930);
c.seen(100, 9000); // 다른 컴퓨터가 맡음 — 시계가 새로 시작
check('시계: 크게 달라진 시계는 바로 따라감', c.at(9000), 100);
c.seen(50_000, 9100);
check('시계: 앞선 새 시계도 바로', c.at(9100), 50_000);

// ---- 이어 그리기
/** 10Hz 로 온 곧은 걷기(초당 4.317칸)를 16ms 마다 읽는다 */
function walk(tr, step, from, to) {
  const out = [];
  let sent = from;
  for (let now = from; now <= to; now += 16) {
    while (sent <= now) { tr.push(sent, { x: 4.317 * (sent - from) / 1000, z: 0 }); sent += step; }
    out.push(tr.at(now));
  }
  return out;
}
let tr = track(150, 100);
check('아직 자리가 없으면 null', [tr.at(0), tr.busy(0)], [null, false]);
const steps = walk(tr, 100, 0, 3000).map((p) => p.x).slice(20).map((x, i, a) => (i ? x - a[i - 1] : null)).slice(1);
check('곧은 걷기: 그림마다의 속도 차이 20% 안', Math.max(...steps) / Math.min(...steps) <= 1.2, true);
tr = track(150, 100);
tr.push(0, { x: 0, z: 0, y: 64 });
tr.push(100, { x: 1, z: 2, y: 65 });
check('0.15초 뒤에서 따라감', [tr.at(150), tr.at(200), tr.at(250)], [{ x: 0, z: 0, y: 64 }, { x: 0.5, z: 1, y: 64.5 }, { x: 1, z: 2, y: 65 }]);
check('높이가 없는 자리는 높이 없이', (() => { const o = track(300, 200); o.push(0, { x: 1, z: 2 }); return o.at(0); })(), { x: 1, z: 2 });
check('따라잡으면 더 그리지 않음', [tr.busy(200), tr.busy(250), X(tr.at(9000))], [true, false, 1]);
tr.push(50, { x: 99, z: 99 });
check('뒤늦게 온 옛 자리는 버림', X(tr.at(9000)), 1);
const kept = { x: 2, z: 0 };
tr.push(9000, kept);
kept.x = 50;
check('넣은 값을 나중에 바꿔도 그대로', X(tr.at(99_000)), 2);

// 가만히 있다가 움직이기 시작: 움직이기 직전까지는 제자리
const other = track(300, 200);
other.push(0, { x: 0, z: 0 });
other.push(10_000, { x: 0.8, z: 0 });
check('가만히 있던 사람: 0.2초 전까지 제자리, 그 뒤 이어서', [X(other.at(9000)), X(other.at(10_100)), X(other.at(10_200)), X(other.at(10_300))], [0, 0, 0.4, 0.8]);
other.push(10_200, { x: 1.6, z: 0 });
check('걷는 중에는 끼우지 않음', [X(other.at(10_300)), X(other.at(10_400)), X(other.at(10_500))], [0.8, 1.2, 1.6]);

// 8칸 넘게 뛰면 바로, 그 안이면 이어서
other.push(10_400, { x: 9.7, z: 0 });
check('8칸 넘게 뛰면 바로', [X(other.at(10_400)), other.busy(10_400)], [9.7, false]);
other.push(10_600, { x: 9.7, z: 8 });
check('8칸까지는 이어서', other.busy(10_600), true);
// 다른 컴퓨터가 맡아 시계가 뒤로 가면 새로 시작
other.push(100, { x: 3, z: 0 });
check('시계가 크게 뒤로 가면 새로 시작', [X(other.at(100)), other.busy(100)], [3, false]);
other.clear();
check('비우면 처음처럼', other.at(0), null);

const late = track(300, 200);
late.push(0, { x: 0, z: 0 });
late.push(340, { x: 1, z: 0 });
check('조금 늦게 온 것(0.35초까지)은 곧게 이음', X(late.at(470)), 0.5);

// 노트북이 바쁘면 0.2초마다 오던 소식이 0.3초로 늘어진다 — 걷는 사람을 서 있던 것으로 보면 멈췄다 뛴다
const uneven = track(300, 200);
const gaps = [200, 300, 200, 200, 300, 300], seenX = [];
for (let now = 0, at = 0, i = 0; now <= 5000; now += 16) {
  while (at <= now) { uneven.push(at, { x: 4.317 * at / 1000, z: 0 }); at += gaps[i++ % gaps.length]; }
  if (now > 400) seenX.push(uneven.at(now).x);
}
const pace = seenX.slice(1).map((x, i) => (x - seenX[i]) / 0.016);
check(`소식이 0.2~0.3초로 들쭉날쭉해도 고르게 걸음 (${Math.min(...pace).toFixed(2)}~${Math.max(...pace).toFixed(2)}칸/초)`, Math.min(...pace) > 4.3 && Math.max(...pace) < 4.35, true);

// 가만히 서 있는 동안 1초마다 같은 자리가 온다 (지도 답) — 그릴 것이 없다
const still = track(150, 100);
still.push(0, { x: 1, z: 2, y: 64 });
still.push(1000, { x: 1, z: 2, y: 64 });
const quiet = still.busy(1000);
still.push(2000, { x: 1, z: 2, y: 65 });
check('같은 자리가 다시 와도 그릴 것 없음, 높이만 달라져도 이어 그림', [quiet, still.busy(2000), still.at(2100).y], [false, true, 64.5]);

// 오래 걸어도(읽지 않아도) 앞 자리를 쌓아 두지 않음 — 아주 옛 시각을 물으면 남아 있는 가장 앞 자리가 나온다
const long = track(150, 100);
for (let i = 0; i < 1000; i++) long.push(i * 100, { x: i, z: 0 });
check('앞 자리는 버림', X(long.at(0)) >= 985, true);

// ---- 화살표 돌리기
check('돌기: 가까운 쪽으로 (350 → 10 은 350 보다 커짐)', turn(350, 10, 16) > 350 && turn(350, 10, 16) < 370, true);
check('돌기: 반대쪽도 가까운 쪽으로', turn(10, 350, 16) < 10 && turn(10, 350, 16) > -10, true);
/** 16ms 마다 돌 때 목표까지 5도 안이 되는 데 걸리는 시간 */
const arrive = (from, to) => { let a = from, n = 0; while (Math.abs(((a - to) % 360 + 540) % 360 - 180) > 5 && n < 999) { a = turn(a, to, 16); n++; } return n * 16; };
check(`돌기: 약 0.1초 (90도 ${arrive(0, 90)}ms, 뒤로 돌기 ${arrive(0, 180)}ms)`, [arrive(0, 90), arrive(0, 180)].every((v) => v >= 48 && v <= 128), true);
let a = 0;
for (let i = 0; i < 20; i++) a = turn(a, 180, 16);
check('돌기: 끝나면 그 방향에 멈춤', [a, turn(a, 180, 16)].map((v) => r3(((v % 360) + 360) % 360)), [180, 180]);
check('돌기: 같은 방향이면 그대로', [turn(90, 90, 16), turn(-90, 270, 16), turn(450, 90, 16)], [90, -90, 450]);

// ---- 지형 격자를 일찍 다시 받을지 (격자 가운데에서 가로·세로 중 큰 쪽)
const P = (x, z, world = 'minecraft:overworld') => ({ x, y: 64, z, world });
const grid = { x0: -20, z0: -30, size: 41, world: 'minecraft:overworld' };
check('격자: 가운데', gridDrift(P(0.5, -9.5), grid), 0);
check('격자: 동쪽·북쪽', [gridDrift(P(7.5, -9.5), grid), gridDrift(P(0.5, -16.5), grid)], [7, 7]);
check('격자: 큰 쪽', gridDrift(P(3.5, -15.5), grid), 6);
check('격자: 다른 월드면 Infinity', gridDrift(P(0.5, -9.5, 'minecraft:the_nether'), grid) === Infinity, true);
check('격자: 월드를 모르면 거리만', gridDrift(P(0.5, -9.5, ''), grid), 0);

rec.save();
const passed = results.filter(Boolean).length;
console.log(`RESULT follow ${passed}/${results.length}`);
if (passed !== results.length) process.exit(1);
