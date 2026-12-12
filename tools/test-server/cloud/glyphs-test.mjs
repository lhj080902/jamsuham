// 웹 그림 글자 규칙(web/glyphrules.js) 시험 — 서버·브라우저 없이 node 로 돈다 (3.5.0). 규칙은 앱 Glyphs.kt·엔진 PackFonts.FontSet 과 같다.
// 실행: node tools/test-server/cloud/glyphs-test.mjs   (마지막 줄 RESULT glyphs n/n, 하나라도 실패면 종료 코드 1)
import {
  DEFAULT_FONT, isPrivateUse, mergeTables, glyphOf, textGlyph, advanceOf, heightEm,
  trimWidth, isSolid, tintRgba, backgroundMarks, describe, fitRgba, SHARP, BOOST, paleKind, inkRgba,
} from '../../../cloud/src/main/resources/web/glyphrules.js';

const results = [];
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
function check(name, actual, expected) {
  const pass = same(actual, expected);
  results.push(pass);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass ? '' : `\n        기대: ${JSON.stringify(expected)}\n        실제: ${JSON.stringify(actual)}`));
}

// 표 둘 (fonts.json 모양: 줄 = [cp, 그림, 열, 행, 열 수, 행 수, 높이, ascent])
const T1 = {
  images: [[16, 8], [19, 10]],
  fonts: {
    'minecraft:default': [[0xE001, 0, 0, 0, 2, 1, 8, 7], [0xE002, 0, 1, 0, 2, 1, 8, 7], [0xE020, 0, 0, 0, 2, 1, -130, 7]],
    'server:rank': [[0xE100, 1, 0, 0, 1, 1, 10, 8]],
  },
  spaces: { 'minecraft:default': [[0xE011, -40], [0xE012, -1], [0xE013, 4]] },
};
const T2 = {
  images: [[16, 8]],
  fonts: { 'minecraft:default': [[0xE001, 0, 1, 0, 2, 1, 8, 7]] },
  spaces: {},
};
const set = mergeTables([{ id: 'T1', gen: 1, table: T1 }, { id: 'T2', gen: 2, table: T2 }]);
const one = mergeTables([{ id: 'T1', gen: 1, table: T1 }]);
const ko = (k) => k;

check('DEFAULT_FONT', DEFAULT_FONT, 'minecraft:default');
check('isPrivateUse', [0xE000, 0xF8FF, 0xF0000, 0xDFFF, 0xF900, 0x41].map(isPrivateUse), [true, true, true, false, false, false]);

// 겹치기: 뒤의 팩이 같은 (글꼴, 글자) 를 덮는다
const e1 = set.fonts.get(DEFAULT_FONT).get(0xE001);
const e2 = set.fonts.get(DEFAULT_FONT).get(0xE002);
check('merge: 0xE001 은 뒤의 팩(T2) 것', [e1.pk, e1.gen, e1.col, e1.sw, e1.sh], ['T2', 2, 1, 16, 8]);
check('merge: 0xE002 는 T1 것', [e2.pk, e2.col, e2.cols, e2.rows, e2.h, e2.asc], ['T1', 1, 2, 1, 8, 7]);
check('merge: 빈칸 글자', [advanceOf(set, null, 0xE011), advanceOf(set, DEFAULT_FONT, 0xE012), advanceOf(set, 'server:rank', 0xE011)], [-40, -1, undefined]);

// 찾기: 지정 글꼴에 없고 개인 사용 영역이면 다른 글꼴(기본 글꼴 먼저)에서
check('glyphOf: 다른 글꼴의 개인 사용 영역 글자는 any 로', glyphOf(set, 'server:rank', 0xE001)?.pk, 'T2');
check('glyphOf: 개인 사용 영역이 아니면 없음', glyphOf(set, 'server:rank', 0x41), undefined);
check('textGlyph: 지정 글꼴만', textGlyph(set, 'server:rank', 0xE001), undefined);
check('glyphOf: 지정 글꼴', glyphOf(set, 'server:rank', 0xE100)?.sw, 19);
check('표가 없으면 없음', [glyphOf(null, null, 0xE001), advanceOf(null, null, 0xE011)], [undefined, undefined]);

// 높이 (em)
check('heightEm', [heightEm(8), heightEm(1), heightEm(40), heightEm(10)], [0.95, 0.4, 2.5, 1.1875]);

// 자르기·꽉 참·물들이기
const rgba = (alphas) => alphas.flatMap((a) => [10, 20, 30, a]);
check('trimWidth: 오른쪽 두 열 투명 → 2', trimWidth(rgba([255, 255, 0, 0, 0, 9, 0, 0]), 4, 2), 2);
check('trimWidth: 모두 투명 → 0', trimWidth(rgba([0, 0, 0, 0, 0, 0, 0, 0]), 4, 2), 0);
check('isSolid: 75% → true', isSolid(rgba([255, 255, 255, 0]), 4, 1), true);
check('isSolid: 50% → false', isSolid(rgba([255, 255, 0, 0]), 4, 1), false);
check('isSolid: 알파 127 은 안 셈', isSolid(rgba([127, 127, 127, 127]), 4, 1), false);
const src = [255, 200, 0, 255];
check('tintRgba: 곱하고 알파 그대로', Array.from(tintRgba(src, 0xFFAA00)), [255, 133, 0, 255]);
check('tintRgba: 새 배열 (원본 그대로)', src, [255, 200, 0, 255]);

// 배경 띠: 이어진 음수 빈칸의 합 ≥ 바로 앞에 이어진 그림들 폭 합 × 0.5
const cell = (w, h) => () => ({ w, h, solid: false });
check('배경 띠: 그림 6×8 뒤에 -40', [...backgroundMarks([{ g: '' }], set, cell(6, 8))], ['0:1:0']);
check('배경 띠: 그림 4×8 뒤에 -1 → 아님', [...backgroundMarks([{ g: '' }], set, cell(4, 8))], []);
check('배경 띠: 그림 크기를 아직 모르면(null) 폭 0 → 아님', [...backgroundMarks([{ g: '' }], set, () => null)], []);
check('배경 띠: 글자 부분(t)과 조각을 넘어', [...backgroundMarks([{ t: 'a' }, { g: '' }], set, cell(6, 8))], ['0:0:1']);
check('배경 띠: 표가 없으면 없음', [...backgroundMarks([{ g: '' }], null, cell(6, 8))], []);
const negCell = (g) => (g.h < 0 ? { w: 1, h: 1, solid: true } : { w: 6, h: 8, solid: false });
check('음수 높이 그림(-130, 1×1) 앞의 그림 → 배경', [...backgroundMarks([{ g: '' }], one, negCell)], ['0:1:0']);
check('음수 높이 그림: 크기를 모르면 1×1 로 셈', [...backgroundMarks([{ g: '' }], one, (g) => (g.h < 0 ? null : { w: 6, h: 8, solid: false }))], ['0:1:0']);
check('글자 밖(서로게이트) 위치는 UTF-16', [...backgroundMarks([{ g: '\u{1F600}' }], set, cell(6, 8))], ['0:1:2']);

// 진단 글 (앱 Glyphs.describe 와 같은 줄)
const d = describe([{ t: '', g: '', c: 0xFFAA00 }], one, cell(6, 8), ko);
check('describe: 배경 그림 줄', d.includes('#0 U+E001 minecraft:default #FFAA00 → 그림 6×8 h8 [배경(뒤 빈칸)]'), true);
check('describe: 뒤로 빈칸 줄', d.includes('#0 U+E011 minecraft:default #FFAA00 → 뒤로 빈칸 -40'), true);
const d2 = describe([{ t: '[관리자] 철수', g: '', f: 'server:rank' }], one, () => null, ko);
check('describe: 그림 못 읽음·빈칸·팩에 없음·조각 글자', [
  d2.includes('#0 U+E100 server:rank - → 그림 그림 못 읽음 h10'),
  d2.includes('#0 U+E012 server:rank - → 빈칸') === false && d2.includes('#0 U+E0FF server:rank - → 팩에 없음'),
  d2.includes('#0 "[관리자] 철수" -'),
], [true, true, true]);
const d3 = describe([{ t: 'x', g: '', c: 0xFF }], one, cell(4, 8), ko);
check('describe: 기본 글꼴 빈칸 글자 (뒤로·앞으로)', [d3.includes('#0 U+E012 minecraft:default #0000FF → 뒤로 빈칸 -1'), d3.includes('#0 U+E013 minecraft:default #0000FF → 빈칸 +4')], [true, true]);
const wide = describe([{ g: '' }], one, () => ({ w: 60, h: 8, solid: true }), ko);
check('describe: 긴 띠', wide.includes('→ 그림 60×8 h8 [긴 띠]'), true);
check('describe: 표가 없으면', describe([{ g: '' }], null, cell(6, 8), ko), '이 서버의 리소스팩 그림 글자를 아직 불러오지 않았습니다');
check('describe: 그림 글자가 없는 줄', describe([{ t: '   ' }], one, cell(6, 8), ko), '이 줄에는 그림 글자가 없습니다');
check('describe: 영어', describe([{ t: '' }], null, cell(6, 8), (k, e) => e), "Resource pack glyphs for this server aren't loaded yet");
const many = describe([{ g: ''.repeat(200) }], one, cell(6, 8), ko).split('\n').length;
check('describe: 줄 수 한도 (앱처럼 81줄)', many, 81);

// ---- 화면 화소 수에 맞춘 그림 (3.7.0): 줄일 때 한 화소짜리 획이 통째로 빠지지 않게 면적 평균 + 투명도 1.4배
const WHITE = [255, 255, 255, 255];
/** w×h 그림: [px](x, y) 가 준 [r, g, b, a] (없으면 투명) */
function draw(w, h, px) {
  const a = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) for (let x = 0; x < w; x++) a.set(px(x, y) || [0, 0, 0, 0], (y * w + x) * 4);
  return a;
}
const peak = (a) => { let m = 0; for (let i = 3; i < a.length; i += 4) m = Math.max(m, a[i]); return m; };
const all = (n) => Array.from({ length: n }, (_, i) => i);
for (const [h, th] of [[16, 13], [24, 13], [32, 13], [16, 20], [32, 20]]) {
  check(`${h}줄 → ${th}줄: 한 화소짜리 가로획이 어느 줄에 있어도 남음`, all(h).filter((row) => peak(fitRgba(draw(h, h, (x, y) => y === row && WHITE), h, h, th, th)) < 64), []);
  check(`${h}줄 → ${th}줄: 세로획도`, all(h).filter((col) => peak(fitRgba(draw(h, h, (x) => x === col && WHITE), h, h, th, th)) < 64), []);
}
check('맞춤: 투명한 곳은 투명', peak(fitRgba(draw(16, 16, () => null), 16, 16, 13, 13)), 0);
check('맞춤: 꽉 찬 흰 칸은 그대로 흰색', [...new Set(fitRgba(draw(16, 16, () => WHITE), 16, 16, 13, 13))], [255]);
check('맞춤: 투명한 검정이 색에 섞이지 않음', (() => { const a = fitRgba(draw(16, 16, (x, y) => (x + y) % 2 && [255, 0, 0, 255]), 16, 16, 13, 13); return [...a.slice(0, 3)]; })(), [255, 0, 0]);
check('맞춤: 색은 투명도만큼 (진한 빨강 + 옅은 파랑)', [...fitRgba(draw(2, 1, (x) => (x ? [0, 0, 255, 50] : [255, 0, 0, 200])), 2, 1, 1, 1)], [204, 0, 51, 175]);
// 폭과 높이가 다르고 키우는 쪽(19×10 → 32×17)이어도 제자리: 왼쪽 위·오른쪽 아래 구석의 점
const corner = (cx, cy) => { const a = fitRgba(draw(19, 10, (x, y) => x === cx && y === cy && WHITE), 19, 10, 32, 17); const on = []; for (let i = 0; i < 32 * 17; i++) if (a[i * 4 + 3]) on.push([i % 32, Math.floor(i / 32)]); return on; };
check('맞춤: 구석의 점은 구석에', [corner(0, 0), corner(18, 9)], [[[0, 0], [1, 0], [0, 1], [1, 1]], [[30, 15], [31, 15], [30, 16], [31, 16]]]);
check('맞춤: 정한 값', [SHARP, BOOST], [2, 1.4]);

// ---- 밝은 바탕에서 묻히는 그림 (3.7.1): 투명한 곳과 맞닿은 화소가 밝으면 안 보인다
// 그림을 글자로 적는다: W 흰색, G 어두운 회색(그림자), K 검정, R 빨강, Y 금색, P 연한 노랑, A 밝은 회색, w 반투명 흰색(거의 안 보임), . 투명
const INK = { W: WHITE, G: [63, 63, 63, 255], K: [0, 0, 0, 255], R: [214, 48, 49, 255], Y: [255, 176, 0, 255], P: [255, 250, 150, 255], A: [170, 170, 170, 255], w: [255, 255, 255, 60] };
const art = (...rows) => [draw(rows[0].length, rows.length, (x, y) => INK[rows[y][x]]), rows[0].length, rows.length];
const kind = (...rows) => paleKind(...art(...rows));
check('밝은 바탕: 흰 글자 = 글자', kind('W.W', 'WWW', 'W.W'), 'letter');
check('밝은 바탕: 그림자가 있는 흰 글자도 글자', kind('W..W.', 'WGGWG', 'WWWWG', 'WGGWG', 'WG.WG', '.G..G'), 'letter');
check('밝은 바탕: 흰 바탕에 검은 글자도 글자 (뒤집어도 읽힌다)', kind('WWWWW', 'WKWKW', 'WKKKW', 'WKWKW', 'WWWWW'), 'letter');
check('밝은 바탕: 색 배지 안의 흰 글자는 그대로', kind('RRRRR', 'RWRWR', 'RWWWR', 'RWRWR', 'RRRRR'), '');
check('밝은 바탕: 검은 바탕의 흰 글자도 그대로', kind('KKKKK', 'KWKWK', 'KWWWK', 'KWKWK', 'KKKKK'), '');
check('밝은 바탕: 테두리를 두른 흰 글자도 그대로', kind('KKK', 'KWK', 'KWK', 'KKK'), '');
check('밝은 바탕: 색 그림에 흰 글자가 섞임 = 연한 그림', kind('.Y..W.W', 'YYY.W.W', 'YYY.WWW', '.Y..W.W'), 'pale');
check('밝은 바탕: 연한 색 글자 = 연한 그림', kind('P.P', 'PPP', 'P.P'), 'pale');
check('밝은 바탕: 금색·밝은 회색은 보통 글자처럼 그대로 (readable 의 기준 200)', [kind('Y.Y', 'YYY'), kind('A.A', 'AAA')], ['', '']);
check('밝은 바탕: 모두 투명·거의 안 보이는 화소뿐이면 그대로', [kind('...', '...'), kind('www', 'www')], ['', '']);
// 글자로 그리기: 색은 하나, 밝을수록 진하게 (검은 그림자·검은 글자는 투명해져 바탕이 비친다)
check('글자로: 흰색 = 그 색, 검정 = 투명, 회색 = 그만큼, 투명도는 곱함', [...inkRgba(art('WKGw')[0], 0x4A5566)],
  [0x4A, 0x55, 0x66, 255, 0x4A, 0x55, 0x66, 0, 0x4A, 0x55, 0x66, 63, 0x4A, 0x55, 0x66, 60]);

const passed = results.filter(Boolean).length;
console.log(`RESULT glyphs ${passed}/${results.length}`);
if (passed !== results.length) process.exit(1);
