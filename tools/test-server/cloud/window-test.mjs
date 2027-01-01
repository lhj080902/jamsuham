// 서버 창을 놓는 규칙(web/windowrules.js) 시험 — 서버·브라우저 없이 node 로 돈다 (3.16.0). 엔진의 WindowLayout·WindowFont·Wire 가 적은 답(무작위 창 1만 개)과 하나하나 견준다.
// 실행: harness window window.json && node tools/test-server/cloud/window-test.mjs window.json   (마지막 줄 RESULT window n/n, 하나라도 실패면 종료 코드 1)
import fs from 'node:fs';
import readline from 'node:readline';
import zlib from 'node:zlib';
import { mergeTables } from '../../../cloud/src/main/resources/web/glyphrules.js';
import {
  makeFont, readWindow, placeWindow, placeTip, pressAt, hoverAt, targetOf, fitScale, drawScale, keepInside, zoomAt, tooSmall, makeAim,
} from '../../../cloud/src/main/resources/web/windowrules.js';

const results = [];
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
function check(name, actual, expected = true) {
  const pass = same(actual, expected);
  results.push(pass);
  const short = (v) => JSON.stringify(v)?.slice(0, 400);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass ? '' : `\n        기대: ${short(expected)}\n        실제: ${short(actual)}`));
}

// ------------------------------------------------------------ 엔진의 답과 견주기
const res = new URL('../../../core/src/main/resources/jamsuham/', import.meta.url);
const font = makeFont(JSON.parse(fs.readFileSync(new URL('windowfont.json', res), 'utf8')), new Uint8Array(zlib.gunzipSync(fs.readFileSync(new URL('unifont.bin.gz', res)))));
const hash = (l) => l.rows.reduce((h, v) => (Math.imul(h, 31) + v) | 0, 7);
const letter = (l) => (l ? [l.w, l.sx, l.sy, l.dx, l.advance, l.bold, l.device ? 1 : 0, l.rows.length, hash(l)] : null);
const box = (b) => [b.x0, b.y0, b.x1, b.y1];
const placed = (p) => ({
  size: [p.width, p.height], ...(p.why ? { why: p.why } : {}), pending: [...new Set(p.pending.map((g) => String(g.img)))].sort().join(','), box: box(p.box),
  marks: p.marks.map((m) => [m.g ? `${m.g.img}|${m.g.col}|${m.g.row}` : m.letter ? 'L' + hash(m.letter) : '', m.cp, m.x, m.y, m.w, m.h, m.seen, m.color, m.shadow, m.step, m.bold ? 1 : 0, m.italic ? 1 : 0, m.top]),
  hits: p.hits.map((h) => [h.x0, h.y0, h.x1, h.y1, h.press, h.hover]),
});

const bad = { letters: 0, zoom: 0, aim: 0, place: 0, target: 0, point: 0, tip: 0, news: 0 };
let first = null;
function expect(kind, n, actual, expected) {
  if (same(actual, expected)) return;
  bad[kind]++;
  if (!first) {
    const [e, a] = [JSON.stringify(expected), JSON.stringify(actual)];
    let i = 0;
    while (e[i] === a[i]) i++;
    first = `${kind} ${n} (${i}번째 글자부터)\n        기대: …${e.slice(Math.max(0, i - 120), i + 120)}\n        실제: …${a.slice(Math.max(0, i - 120), i + 120)}`;
  }
}
let n = -1, asked = 0, drawn = 0, presses = 0, patches = 0, set = null, cells = null;
for await (const line of readline.createInterface({ input: fs.createReadStream(process.argv[2] || 'window.json', 'utf8') })) {
  const c = JSON.parse(line);
  if (n++ < 0) {
    c.letters.forEach((l, cp) => expect('letters', cp, letter(font.letter(cp)), l));
    c.more.forEach((l, i) => expect('letters', 0x10000 + i * 7, letter(font.letter(0x10000 + i * 7)), l));
    c.zooms.forEach(([w, h, rw, rh, scale, z, x, y, want, px, py, center, high, ...answer], i) => {
      const room = { w: rw, h: rh };
      const fit = fitScale({ w, h, roomW: rw, roomH: rh, touch: true });
      const pic = { w: w * fit, h: h * fit };
      const inside = keepInside({ z, x, y }, pic, room);
      const next = zoomAt(inside, want, px, py, pic, room, center === 1);
      expect('zoom', i, [fit, drawScale(scale, w, h), inside.x, inside.y, next.z, next.x, next.y, tooSmall(high, fit, z) ? 1 : 0], answer);
    });
    c.aims.forEach((steps, n) => {
      const aim = makeAim();
      for (let i = 0; i < steps.length; i += 3) {
        const [now, what, answer] = steps.slice(i, i + 3);
        if (what === 0) aim.show(i / 3, now);
        else if (what === 1) aim.clear();
        else { asked += answer >= 0; expect('aim', n, aim.pick(now) ?? -1, answer); }
      }
    });
    continue;
  }
  if (c.pack) { set = mergeTables([{ id: 'p', gen: 1, table: c.pack }]); cells = c.cells; }
  const measure = (g) => { const v = cells[`${g.img}|${g.col}|${g.row}`]; return v ? { w: v[0], h: v[1], trim: v[2] } : null; };
  const w = readWindow(null, c.w);
  const p = placeWindow(w, set, font, measure);
  if (!p.why && !p.pending.length) drawn++;
  expect('place', n, placed(p), c.out);
  expect('target', n, p.hits.slice(0, 6).map((h) => box(targetOf(p, h))), c.targets);
  for (const [x, y, press, hover] of c.points) {
    if (press >= 0) presses++;
    expect('point', n, [p.hits.indexOf(pressAt(p, x, y)), p.hits.indexOf(hoverAt(p, x, y))], [press, hover]);
  }
  expect('tip', n, w.hovers.map((h) => placed(placeTip(h, w.styles, set, font, c.max, measure))), c.tips);
  if ('from' in c.news) patches++;
  expect('news', n, readWindow(w, c.news), c.next);
}
check('엔진과 같은 글자 (폭·모양)', bad.letters, 0);
check(`엔진과 같은 자리 (창 ${n}개, 그릴 수 있는 것 ${drawn}개)`, [bad.place, n > 9000, drawn > 3000], [0, true, true]);
check('한 단추의 범위', bad.target, 0);
check('앱과 같은 크기·키우기 (무작위 2천 개)', bad.zoom, 0);
check(`앱과 같이 0.35초 전의 그림 (${asked}번)`, [bad.aim, asked > 5000], [0, true]);
check(`누르는 것·설명 (눌리는 자리 ${presses}곳)`, [bad.point, presses > 3000], [0, true]);
check('설명 상자', bad.tip, 0);
check(`바뀐 줄 잇기 (조각 ${patches}개)`, [bad.news, patches > 3000], [0, true]);
if (first) console.log('  처음 다른 것: ' + first);

// ------------------------------------------------------------ 소식 읽기
const W = { id: 5, rev: 1, title: [{ t: 'x' }], body: [{ w: 256, lines: [[['가', 0]], []] }, { w: 200, lines: [[['나', 0]]] }], styles: [{}], hovers: [], buttons: [], cols: 1, close: true };
check('닫힘·이상한 것은 null', [readWindow(W, null), readWindow(W, undefined), readWindow(W, 3), readWindow(W, { id: 5 }), readWindow(null, { id: 5, rev: 2, from: 1, lines: {} })], [null, null, null, null, null]);
check('앞 모습이 다르면 잇지 않음', [readWindow(W, { id: 6, rev: 2, from: 1, lines: {} }), readWindow(W, { id: 5, rev: 3, from: 2, lines: {} }), readWindow(W, { id: 5, rev: 2, from: 1, lines: { 9: [] } })], [null, null, null]);
const W2 = readWindow(W, { id: 5, rev: 2, from: 1, lines: { 2: [['다', 0]] } });
check('이어도 앞 모습은 그대로', [W2.rev, W2.body[1].lines, W.rev, W.body[1].lines, W2.body[0].lines], [2, [[['다', 0]]], 1, [[['나', 0]]], W.body[0].lines]);
check('없는 모양·설명 번호가 있으면 null', [readWindow(null, { ...W, body: [{ w: 9, lines: [[['가', 1]]] }] }), readWindow(null, { ...W, styles: [{ h: 0 }] }), readWindow(W, { id: 5, rev: 2, from: 1, lines: { 0: [['가', 7]] } })], [null, null, null]);
const wide = { id: 'p', gen: 1, table: { images: [[8, 8]], fonts: { 'minecraft:default': [[0xE000, 0, 0, 0, 1, 1, 2000, 7]] } } };
const stack = (n) => placeWindow({ ...W, body: [{ w: 200, lines: [[['\uE000'.repeat(n), 0]]] }] }, mergeTables([wide]), font, () => ({ w: 8, h: 8, trim: 8 })).why;
check('아주 큰 그림을 겹겹이 쌓은 창은 그리지 않음', [stack(10), stack(11)], [null, 'big']);
check('짝 없는 대리 글자는 U+FFFD', placeWindow({ ...W, body: [{ w: 200, lines: [[['\uD800A', 0]]] }] }, null, font, () => null).marks.map((m) => m.cp), [0xFFFD, 65]);
check('팩이 없는 서버도 놓음', placeWindow(W, null, font, () => null).marks.map((m) => [m.cp, m.x]), [[0xAC00, 124], [0xB098, 124]]);

// ------------------------------------------------------------ 크기
// 컴퓨터: 다 들어가는 정수 배. 정수로 줄이면 1.4배 넘게 작아질 때만 딱 맞게. 한 칸이 게임의 자동 크기보다 커지지는 않는다
const pc = (w, h, roomW, roomH, dpr = 1, viewW = roomW, viewH = roomH) => fitScale({ w, h, roomW, roomH, dpr, viewW, viewH, touch: false });
check('컴퓨터: 정수 배 (1920×1080, 1366×768)', [pc(402, 217, 1860, 860, 1, 1920, 950), pc(402, 217, 1306, 560, 1, 1366, 650)], [3, 2]);
check('컴퓨터: 정수로 너무 작아지면 딱 맞게', [pc(402, 217, 760, 700, 1, 1300, 900), pc(402, 217, 300, 700, 1, 1300, 900)], [760 / 402, 300 / 402]);
check('컴퓨터: 작은 창은 게임의 자동 크기까지만', pc(100, 50, 1860, 860, 1, 1920, 960), 4);
check('컴퓨터: 화면 배율 1.5 면 화면 화소로 정수', pc(402, 217, 1200, 700, 1.5, 1280, 800) * 1.5, 4);
const phone = (w, h, roomW, roomH, dpr = 3) => fitScale({ w, h, roomW, roomH, dpr, viewW: roomW, viewH: roomH, touch: true });
check('폰: 폭에 꼭 맞게, 높이도 넘지 않게, 한 칸 3화소까지', [phone(402, 217, 360, 600), phone(402, 217, 740, 290), phone(50, 20, 360, 600)], [360 / 402, 290 / 217, 3]);
check('그림판: 정수 배면 그 배수의 짝수, 아니면 작지 않은 짝수, 한 변 4,096까지', [drawScale(3, 402, 217), drawScale(2, 402, 217), drawScale((4 / 1.5) * 1.5, 402, 217), drawScale(2.69, 402, 217), drawScale(0.9, 402, 217), drawScale(10.8, 402, 217), drawScale(3, 1024, 1024), drawScale(6, 1024, 100)], [6, 2, 4, 4, 2, 10, 3, 4]);

// ------------------------------------------------------------ 키우기·옮기기. 보기 = {z 배율, x, y 그림 왼쪽 위의 자리}, 방 = 보이는 칸
const room = { w: 360, h: 500 }, pic = { w: 360, h: 195 };
const home = keepInside({ z: 1, x: 99, y: 99 }, pic, room);
check('들어가면 가운데', home, { z: 1, x: 0, y: 152.5 });
const big = zoomAt(home, 2.5, 180, 250, pic, room, true);
check('누른 자리를 가운데로 2.5배', [big.z, big.x + 180 * 2.5, big.y + (250 - 152.5) * 2.5], [2.5, 180, 250]);
check('구석을 키우면 끝에 맞춤', zoomAt(home, 2.5, 5, 155, pic, room, true), { z: 2.5, x: 0, y: (500 - 195 * 2.5) / 2 });
const held = zoomAt(big, 4, 100, 300, pic, room, false);
check('손가락 아래의 점은 그대로', [(100 - held.x) / held.z, (300 - held.y) / held.z].map((v) => Math.round(v * 1e6) / 1e6), [(100 - big.x) / big.z, (300 - big.y) / big.z].map((v) => Math.round(v * 1e6) / 1e6));
check('1배 아래·6배 위로는 안 됨', [zoomAt(home, 0.2, 9, 9, pic, room, false).z, zoomAt(home, 50, 9, 9, pic, room, false).z], [1, 6]);
check('작은 단추: 높이 28화소 아래이고 아직 덜 키웠을 때만', [tooSmall(18, 0.9, 1), tooSmall(36, 0.9, 1), tooSmall(18, 0.9, 1.5), tooSmall(18, 0.9, 2.5), tooSmall(8, 0.9, 2.5)], [true, false, true, false, false]);

const ok = results.filter(Boolean).length;
console.log(`RESULT window ${ok}/${results.length}`);
process.exit(ok === results.length ? 0 : 1);
