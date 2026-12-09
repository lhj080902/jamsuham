// 지도 이어 그리기 판단(web/glide.js) 시험 — 서버·브라우저 없이 node 로 돈다.
// 실행: node tools/test-server/cloud/glide-test.mjs   (마지막 줄 RESULT glide n/n, 하나라도 실패면 종료 코드 1)
import { glider, gridDrift, GLIDE_MS, SNAP, GRID_MARGIN } from '../../../cloud/src/main/resources/web/glide.js';

const results = [];
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
function check(name, actual, expected) {
  const pass = same(actual, expected);
  results.push(pass);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass ? '' : `\n        기대: ${JSON.stringify(expected)}\n        실제: ${JSON.stringify(actual)}`));
}
const P = (x, y = 64, z = -3.5, world = 'minecraft:overworld') => ({ x, y, z, world });
const X = (p) => (p ? Math.round(p.x * 1000) / 1000 : null);

check('constants', [GLIDE_MS, SNAP, GRID_MARGIN], [300, 16, 10]);

// 처음 위치는 이어 그리지 않고 바로
let g = glider();
check('empty: at() null', g.at(0), null);
check('empty: not busy', g.busy(0), false);
g.to(P(0), 0);
check('first target: shown at once', g.at(0), P(0));
check('first target: not busy', g.busy(0), false);

// 새 위치: 0.3초 동안 곧게
g.to(P(1), 1000);
check('glide start = where it was', X(g.at(1000)), 0);
check('glide middle', X(g.at(1150)), 0.5);
check('glide end', X(g.at(1300)), 1);
check('after the end stays', X(g.at(5000)), 1);
check('busy while gliding', g.busy(1299), true);
check('not busy at the end', g.busy(1300), false);

// 도중에 새 위치: 지금 보이는 자리에서 다시 (튀지 않음)
g = glider();
g.to(P(0), 0);
g.to(P(1), 1000);
const before = X(g.at(1150));
g.to(P(3), 1150);
check('new target mid-glide: no jump', X(g.at(1150)), before);
check('new target mid-glide: halfway of the new leg', X(g.at(1300)), 1.75);
check('new target mid-glide: arrives', X(g.at(1450)), 3);

// 같은 위치를 또 넣어도 다시 시작하지 않는다
g.to(P(3), 2000);
check('same position again: not busy', g.busy(2000), false);
check('same position again: stays', X(g.at(2000)), 3);

// y 도 이어 그린다
g = glider();
g.to(P(0, 64), 0);
g.to(P(0, 66), 1000);
check('y glides', g.at(1150).y, 65);

// 16칸 넘게 떨어지면(순간이동) 바로
g = glider();
g.to(P(0), 0);
g.to(P(17), 1000);
check('far jump: shown at once', X(g.at(1000)), 17);
check('far jump: not busy', g.busy(1000), false);
g.to(P(17, 64, -3.5 + 15), 2000);
check('16 or less: glides', g.busy(2000), true);

// 월드가 바뀌면 바로
g = glider();
g.to(P(0), 0);
g.to(P(1, 64, -3.5, 'minecraft:the_nether'), 1000);
check('world change: shown at once', g.at(1000), P(1, 64, -3.5, 'minecraft:the_nether'));
check('world change: not busy', g.busy(1000), false);

// 비우면 처음처럼 (서버를 바꿈·끊김)
g.clear();
check('clear: at() null', g.at(1000), null);
g.to(P(5), 1100);
check('after clear: first target at once', X(g.at(1100)), 5);

// 넣은 값을 나중에 바꿔도 영향 없음 (받은 위치 객체를 그대로 두지 않는다)
g = glider();
const q = P(0);
g.to(q, 0);
q.x = 99;
check('target is copied', X(g.at(0)), 0);

// gridDrift: 격자 가운데(블록 칸의 가운데)에서 가로·세로 중 큰 쪽
const grid = { x0: -20, z0: -30, size: 41, world: 'minecraft:overworld' };
check('drift at the grid center', gridDrift(P(0.5, 64, -9.5), grid), 0);
check('drift east', gridDrift(P(7.5, 64, -9.5), grid), 7);
check('drift north', gridDrift(P(0.5, 64, -16.5), grid), 7);
check('drift takes the larger axis', gridDrift(P(3.5, 64, -15.5), grid), 6);
check('drift other world = Infinity', gridDrift(P(0.5, 64, -9.5, 'minecraft:the_nether'), grid) === Infinity, true);
check('drift with no world on one side = number', gridDrift(P(0.5, 64, -9.5, ''), grid), 0);

const passed = results.filter(Boolean).length;
console.log(`RESULT glide ${passed}/${results.length}`);
if (passed !== results.length) process.exit(1);
