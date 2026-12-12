// 브라우저의 걷기 계산(web/walk.js)이 엔진(Body.kt·World.kt)과 한 틱도 다르지 않은지 — 브라우저 없이 node 로 돈다.
// 실행: harness walktrace <파일> 로 엔진의 자취를 만들고 → node tools/test-server/cloud/walk-test.mjs <파일>
// (마지막 줄 RESULT walk n/n, 하나라도 실패면 종료 코드 1 — cloud.yml 이 이것이 통과해야 릴리스한다)
import { readFileSync } from 'node:fs';
import { region, covers, bodyFrom, step } from '../../../cloud/src/main/resources/web/walk.js';

const results = [];
function check(name, actual, expected) {
  const pass = JSON.stringify(actual) === JSON.stringify(expected);
  results.push(pass);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass ? '' : `\n        기대: ${JSON.stringify(expected)}\n        실제: ${JSON.stringify(actual)}`));
}

const cases = JSON.parse(readFileSync(process.argv[2], 'utf8'));
const values = (b) => [b.x, b.y, b.z, b.vx, b.vy, b.vz, b.ground, b.sneak];
/** 반올림 없이 똑같은지 */
const same = (b, p) => values(b).every((v, i) => v === p[i]);

for (const c of cases) {
  const r = region(c.near);
  const b = bodyFrom(c.start);
  let bad = -1, i = 0, got = null;
  for (const [n, e, s, k] of c.f) {
    for (let j = 0; j < n; j++, i++) {
      step(b, [e, s, k], r);
      if (bad < 0 && !same(b, c.path[i])) { bad = i; got = values(b); }
    }
  }
  check(`${c.name}: ${i}틱이 모두 똑같음`, bad, -1);
  if (bad >= 0) console.log(`        ${bad}번째 틱  엔진 ${JSON.stringify(c.path[bad])}\n                  화면 ${JSON.stringify(got)}`);
}
check('장면 수', cases.length, 35);

const near0 = cases[0].near, r0 = region(near0);
check('망가진 구역은 null: 칸이 모자람', region({ ...near0, cells: 'AA' }), null);
check('망가진 구역은 null: 모양의 숫자가 모자람', region({ ...near0, shapes: [[], [0, 0, 0, 32, 32]] }), null);
check('망가진 구역은 null: 없는 모양 번호', region({ ...near0, shapes: [[]] }), null);
check('망가진 구역은 null: 없음', region(null), null);
check('망가진 구역은 null: base64 가 아님', region({ ...near0, cells: '%%%' }), null);

const at = (x, y, z) => ({ x: r0.x0 + x, y: r0.y0 + y, z: r0.z0 + z });
check('구역 가운데에서는 covers 가 true', covers(r0, at(20, 16, 20)), true);
check('구역 끝에서는 covers 가 false', covers(r0, { x: r0.x0 + 4, y: 64, z: r0.z0 + 20 }), false);
check('covers 경계: 옆 5칸', [covers(r0, at(5, 16, 20)), covers(r0, at(34.9, 16, 20)), covers(r0, at(35, 16, 20)), covers(r0, at(20, 16, 4.9)), covers(r0, at(20, 16, 35))], [true, true, false, false, false]);
check('covers 경계: 아래 6칸·위 4칸', [covers(r0, at(20, 6, 20)), covers(r0, at(20, 5.9, 20)), covers(r0, at(20, 27.9, 20)), covers(r0, at(20, 28, 20))], [true, false, true, false]);

const me = { x: 1, y: 2, z: 3, vx: 0, vy: 0, vz: 0, ground: true, sneak: false, run: 'a' };
const copy = bodyFrom(me);
copy.x = 9;
check('bodyFrom 은 새 객체', [me.x, copy.run], [1, undefined]);

const passed = results.filter(Boolean).length;
console.log(`RESULT walk ${passed}/${results.length}`);
if (passed !== results.length) process.exit(1);
