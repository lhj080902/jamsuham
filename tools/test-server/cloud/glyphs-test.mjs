// 웹 그림 글자 규칙(web/glyphrules.js) 시험 — 서버·브라우저 없이 node 로 돈다 (3.5.0). 규칙은 앱 Glyphs.kt·엔진 PackFonts.FontSet 과 같다.
// 실행: node tools/test-server/cloud/glyphs-test.mjs   (마지막 줄 RESULT glyphs n/n, 하나라도 실패면 종료 코드 1)
import {
  DEFAULT_FONT, isPrivateUse, mergeTables, glyphOf, textGlyph, advanceOf, heightEm,
  trimWidth, isSolid, tintRgba, backgroundMarks, describe, fitRgba, SHARP, BOOST, paleKind, inkRgba,
  layoutRun, planRuns, composeRun, runPlacement,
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
// 줄 수 한도는 2,000개 (점을 하나씩 찍는 그림은 한 줄에 수백 글자 — 예전 81줄에서는 배지 부분이 잘렸다), 끝에 줄 데이터(다시 만들어 볼 수 있게)
const manySpans = (k) => [{ t: '', g: '\uE0FF'.repeat(k), c: 0xFFAA00 }];
const many = describe(manySpans(200), one, cell(6, 8), ko).split('\n');
const lots = describe(manySpans(2100), one, cell(6, 8), ko).split('\n');
check('describe: 줄 수 한도 2,000개 + 줄 데이터', [many.length, lots.length, lots[2000]], [201, 2002, '… 100개 더']);
check('describe: 끝 줄 = 줄 데이터 (그대로 읽힘)', JSON.parse(many[200].replace(/^줄 데이터: /, '')), manySpans(200));
check('describe: 줄 데이터 영어', describe(manySpans(1), one, cell(6, 8), (k, e) => e).split('\n').pop().startsWith('Line data: [{'), true);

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

// ---- 밝은 바탕에서 묻히는 그림 (3.8.0): 투명한 곳과 맞닿은 화소가 밝으면 안 보인다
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

// ---- 겹쳐 그리기 (3.9.2): 도스온라인 26.4 팩의 칭호 앞 픽셀 그림 — 점 하나짜리 그림을 찍고 -1 로 되돌리며 줄마다 -8 등으로 맨 앞에 돌아가 다음 줄
// 그림 pix_R_N = 가로 N × 세로 16, R 번째 줄에만 점 (높이 16 · ascent 6). 빈칸 E000 = +1, E010 -1, E011 -2, E012 -4, E013 -8.
// 다른 글꼴(other:x)에는 E000 이 5×22 그림으로 있다 — 예전에는 이것이 "1칸 띄우기" 자리에 나와 검은 막대가 됐다
const UI = 'dose_atm:ui';
const D = {
  images: [[1, 16], [2, 16], [1, 16], [2, 16], [1, 16], [2, 16], [5, 22], [40, 8], [20, 8], [16, 16]],
  fonts: {
    [UI]: [[0xE5D2, 0, 0, 0, 1, 1, 16, 6], [0xE5D3, 1, 0, 0, 1, 1, 16, 6], [0xE5E2, 2, 0, 0, 1, 1, 16, 6], [0xE5E3, 3, 0, 0, 1, 1, 16, 6],
      [0xE5F2, 4, 0, 0, 1, 1, 16, 6], [0xE5F3, 5, 0, 0, 1, 1, 16, 6], [0xE700, 9, 0, 0, 1, 1, 8, 7]],
    'other:x': [[0xE000, 6, 0, 0, 1, 1, 22, 20], [0xE5D2, 6, 0, 0, 1, 1, 22, 20]],
    'bg:x': [[0xE100, 7, 0, 0, 1, 1, 8, 7], [0xE104, 8, 0, 0, 1, 1, 8, 7]],
  },
  spaces: { [UI]: [[0xE000, 1], [0xE010, -1], [0xE011, -2], [0xE012, -4], [0xE013, -8]], 'bg:x': [[0xE101, -41], [0xE102, -10]] },
};
const dset = mergeTables([{ id: 'D', gen: 1, table: D }]);
check('glyphOf: 글꼴이 빈칸으로 정한 글자는 다른 글꼴의 그림으로 바꾸지 않음', [glyphOf(dset, UI, 0xE000), advanceOf(dset, UI, 0xE000)], [undefined, 1]);
check('glyphOf: 글꼴에 없는 개인 사용 영역 글자는 그대로 다른 글꼴에서', glyphOf(dset, 'none:x', 0xE000)?.img, 6);
check('glyphOf: 지정 글꼴의 그림이 먼저', glyphOf(dset, UI, 0xE5D2)?.img, 0);
// 여러 팩: 뒤의 팩이 정한 것 하나만 (그림 또는 빈칸)
const GA = { images: [[8, 8]], fonts: { 'f:a': [[0xE050, 0, 0, 0, 1, 1, 8, 7]] }, spaces: {} };
const SB = { images: [], fonts: {}, spaces: { 'f:a': [[0xE050, 3]] } };
const mAB = mergeTables([{ id: 'A', gen: 1, table: GA }, { id: 'B', gen: 1, table: SB }]);
const mBA = mergeTables([{ id: 'B', gen: 1, table: SB }, { id: 'A', gen: 1, table: GA }]);
check('merge: 뒤의 팩이 빈칸이면 빈칸만', [glyphOf(mAB, 'f:a', 0xE050), advanceOf(mAB, 'f:a', 0xE050)], [undefined, 3]);
check('merge: 뒤의 팩이 그림이면 그림만', [glyphOf(mBA, 'f:a', 0xE050)?.pk, advanceOf(mBA, 'f:a', 0xE050)], ['A', undefined]);
// 기본 글꼴로 이어지는 글꼴·다 읽지 못한 글꼴 (서버 창 그리기 — 엔진 FontSet.merge 와 같음)
const mP = mergeTables([{ id: 'A', gen: 1, table: { ...GA, plain: ['a:x', 7], holes: ['a:y'] } }, { id: 'B', gen: 1, table: { ...SB, plain: ['b:x'], holes: ['minecraft:default'] } }]);
check('merge: plain·holes 모두 모음, 기본 글꼴을 모르면 그것으로 이어지는 글꼴도', [[...mP.plain], [...mP.holes].sort()], [['a:x', 'b:x'], ['a:x', 'a:y', 'b:x', 'minecraft:default']]);
check('merge: 예전 표(plain·holes 없음)', [[...mAB.plain], [...mAB.holes]], [[], []]);

// 진단 글의 첫 37개 그대로 (#0 ~ #15) + 뒤의 보통 글자
const G = (c, g) => ({ c, f: UI, g });
const ICON = [
  G(0xD6497F, '\uE000\uE5D2\uE010'), G(0xF58FB5, '\uE5D2\uE010'), G(0xF58FB5, '\uE000\uE5D3\uE010'),
  G(0xD6497F, '\uE012\uE011\uE5E2\uE010'), G(0xFFFFFF, '\uE5E2\uE010'), G(0xF58FB5, '\uE5E3\uE010'), G(0xFFFFFF, '\uE5E2\uE010'), G(0xFFD9E0, '\uE5E3\uE010'), G(0xF07A7A, '\uE5E2\uE010'),
  G(0xD6497F, '\uE013\uE5F2\uE010'), G(0xFAC5C8, '\uE5F2\uE010'), G(0xF6F6F9, '\uE5F3\uE010'), G(0xFAC5C8, '\uE5F2\uE010'), G(0xFFFFFF, '\uE5F2\uE010'), G(0xB7B7BB, '\uE5F2\uE010'), G(0xF07A7A, '\uE5F2\uE010'),
  { t: '고아원총무', c: 0xFFFFFF },
];
const cellD = (g) => ({ w: g.sw, h: g.sh, solid: false });
const plan = planRuns(ICON, dset, cellD);
const lay = plan.runs.get('0:1:1'); // 묶음은 첫 그림 글자 자리에 (첫 글자는 빈칸 +1)
check('겹쳐 그리기: 그림 자리 (줄 0: 1·2·4, 줄 1: 0부터, 줄 2: 0부터)', lay && lay.parts.map((p) => p.x), [1, 2, 4, 0, 1, 2, 4, 5, 7, 0, 1, 2, 4, 5, 6, 7]);
check('겹쳐 그리기: 위 = 7 − ascent 6, 펜 끝 8, 범위 0~8 · 1~17, 겹침', lay && [lay.parts[0].top, lay.end, lay.left, lay.right, lay.top, lay.bottom, lay.overlap], [1, 8, 0, 8, 1, 17, true]);
check('겹쳐 그리기: 그림 글자 조각 16개의 글자 37개를 모두 덮고 보통 글자는 그대로', [plan.covered.size, plan.covered.has('16:0:0'), [...plan.runs.keys()]], [37, false, ['0:1:1']]);
// 그림: 줄 R 에만 점, 흰색 (조각의 글자 색을 곱한 것은 pixelsOf 가 준다)
const ROW = [0, 0, 1, 1, 2, 2];
const pix = (p) => draw(p.w, p.h, (x, y) => y === ROW[p.g.img] && [255, 255, 255, 255]);
const tinted = (p) => (p.tint == null ? pix(p) : tintRgba(pix(p), p.tint));
const comp = composeRun(lay, tinted);
const at = (o, x, y) => { const i = (y * o.w + x) * 4; return o.rgba[i + 3] ? (o.rgba[i] << 16) | (o.rgba[i + 1] << 8) | o.rgba[i + 2] : null; };
check('합치기: 투명한 가장자리를 잘라 8×3, 범위 0~8 · 1~4', comp && [comp.w, comp.h, comp.left, comp.right, comp.top, comp.bottom], [8, 3, 0, 8, 1, 4]);
check('합치기: 줄 0 = 비움·D6497F·F58FB5·비움·F58FB5·F58FB5·비움·비움', comp && all(8).map((x) => at(comp, x, 0)), [null, 0xD6497F, 0xF58FB5, null, 0xF58FB5, 0xF58FB5, null, null]);
check('합치기: 줄 1 = 조각 색 그대로 (흰색 = 곱하지 않음)', comp && all(8).map((x) => at(comp, x, 1)), [0xD6497F, 0xFFFFFF, 0xF58FB5, 0xF58FB5, 0xFFFFFF, 0xFFD9E0, 0xFFD9E0, 0xF07A7A]);
check('합치기: 줄 2', comp && all(8).map((x) => at(comp, x, 2)), [0xD6497F, 0xFAC5C8, 0xF6F6F9, 0xF6F6F9, 0xFAC5C8, 0xFFFFFF, 0xB7B7BB, 0xF07A7A]);
// 진단 글: 겹쳐 그리는 그림 표시, 예전의 "배경(뒤 빈칸)" 은 안 붙음
const diag = describe(ICON, dset, cellD, ko).split('\n');
check('진단: 1칸 빈칸은 빈칸, 점 그림은 겹쳐 그림', [diag[0], diag[1], diag[2]], [
  '#0 U+E000 dose_atm:ui #D6497F → 빈칸 +1', '#0 U+E5D2 dose_atm:ui #D6497F → 그림 1×16 h16 [겹쳐 그림]', '#0 U+E010 dose_atm:ui #D6497F → 뒤로 빈칸 -1']);
check('진단: 줄 끝 점도 배경이 아니라 겹쳐 그림', diag.find((l) => l.startsWith('#8 U+E5E2')), '#8 U+E5E2 dose_atm:ui #F07A7A → 그림 1×16 h16 [겹쳐 그림]');

// 겹치지 않는 묶음·배경 띠는 예전처럼 하나씩
const plain = planRuns([{ f: 'bg:x', g: '\uE104\uE104' }, { t: 'abc' }], dset, cellD);
check('겹치지 않는 그림 둘은 하나씩 (덮지 않음)', [plain.covered.size, plain.runs.size], [0, 0]);
const bar = planRuns([{ f: 'bg:x', g: '\uE104\uE102\uE104\uE101' }, { t: 'abc' }], dset, cellD);
check('겹친 배경 띠 뒤로 한참 당기면(위에 글자를 씀) 합치지 않음', [bar.covered.size, bar.runs.size], [0, 0]);
const barLay = layoutRun([{ font: 'bg:x', cp: 0xE104, part: 1 }, { font: 'bg:x', cp: 0xE102, part: 1 }, { font: 'bg:x', cp: 0xE104, part: 1 }, { font: 'bg:x', cp: 0xE101, part: 1 }], dset, cellD);
check('배경 띠 놓기: 0 과 11 에 그림, 펜 끝 -9', [barLay.parts.map((p) => p.x), barLay.end, barLay.right, barLay.overlap], [[0, 11], -9, 31, true]);
// 크기를 아직 모르는 그림이 있으면 그 묶음은 다 올 때까지 그리지 않음
const wait = planRuns(ICON, dset, (g) => (g.img === 3 ? undefined : cellD(g)));
check('아직 모르는 그림: 덮고 나중에', [wait.covered.size, wait.runs.get('0:1:1')], [37, null]);
// 모르는 그림이 앞에 있어도 묶음의 그림을 끝까지 다 묻는다 — 웹은 물을 때 그림 파일을 받기 시작하므로, 멈추면 뒤의 그림 파일은 앞의 것이 온 뒤에야 받는다 (3.9.2 시험에서 찾음)
const asked = [];
const askLay = layoutRun([{ font: 'bg:x', cp: 0xE104, part: 1 }, { font: UI, cp: 0xE5D2, part: 1 }, { font: UI, cp: 0xE700, part: 1 }], dset, (g) => { asked.push(g.img); return g.img === 8 ? undefined : cellD(g); });
check('아직 모르는 그림 뒤의 그림도 묻고 모른다고 돌려줌', [askLay, [...new Set(asked)]], [undefined, [8, 0, 9]]); // 배경 띠를 정할 때도 한 번 물으므로 처음 물은 차례만 본다
// 굵게: 그림마다 +1 옮기고 한 칸 옆에 한 번 더
const boldLay = layoutRun([{ font: UI, cp: 0xE5D2, part: 1, bold: true }, { font: UI, cp: 0xE010, part: 1, bold: true }, { font: UI, cp: 0xE5D2, part: 1, bold: true }], dset, cellD);
check('굵게: 가로 이동 +1 (그림 3, 빈칸 0)', [boldLay.parts.map((p) => p.x), boldLay.end], [[0, 3], 6]);
const boldComp = composeRun(boldLay, pix);
check('굵게: 점마다 두 칸', boldComp && [boldComp.w, all(boldComp.w).map((x) => at(boldComp, x, 0) != null)], [5, [true, true, false, true, true]]);
// 촘촘한 그림 (칸 16 을 높이 8 로 = 마인크래프트 한 칸에 화소 둘): 한 칸에 화소 2 개로 합친다
const fine = layoutRun([{ font: UI, cp: 0xE700, part: 1 }], dset, cellD);
const fineComp = composeRun(fine, (p) => draw(p.w, p.h, (x, y) => x === 15 && y === 15 && [255, 0, 0, 255]));
check('촘촘한 그림: 배율 0.5 → 한 칸에 화소 둘, 오른쪽 아래 점 하나', fineComp && [fine.parts[0].scale, fineComp.w, fineComp.h, fineComp.left, fineComp.right, fineComp.top, fineComp.bottom], [0.5, 1, 1, 7.5, 8, 7.5, 8]);
// 나중 그림이 위에, 반투명은 섞임
const two = { parts: [
  { x: 0, top: 0, scale: 1, w: 1, h: 1, bold: false, px: [255, 0, 0, 255] },
  { x: 0, top: 0, scale: 1, w: 1, h: 1, bold: false, px: [0, 0, 255, 128] },
], end: 2, left: 0, right: 1, top: 0, bottom: 1, overlap: true };
const mix = composeRun(two, (p) => new Uint8ClampedArray(p.px));
check('합치기: 반투명 파랑이 빨강 위에 (투명도대로 섞음)', mix && [...mix.rgba], [127, 0, 128, 255]);
check('합치기: 그린 것이 없으면 null', composeRun({ ...two }, () => null), null);
// 한도 (악의적인 줄 — 3.9.2): 그림이 4,096개를 넘거나 칸 넓이 합계(마인크래프트 단위)가 4×1024×1024 를 넘는 묶음은 합치지 않고 예전처럼 하나씩
const manyRun = (n) => planRuns([{ f: UI, g: '\uE5D3\uE011'.repeat(n) }], dset, cellD).covered.size;
check('한도: 겹친 그림 4,096개까지는 합치고 4,097개면 하나씩', [manyRun(4096), manyRun(4097)], [8192, 0]);
const BIG = { images: [[256, 256]], fonts: { 'big:x': [[0xE800, 0, 0, 0, 1, 1, 256, 7]] }, spaces: { 'big:x': [[0xE013, -8]] } };
const bset = mergeTables([{ id: 'B', gen: 1, table: BIG }]);
const bigRun = (n) => planRuns([{ f: 'big:x', g: ('\uE800' + '\uE013'.repeat(32)).repeat(n - 1) + '\uE800' }], bset, cellD).runs.size;
check('한도: 큰 그림을 겹친 묶음은 넓이 합계가 넘으면 하나씩 (2개는 합침, 100개는 하나씩)', [bigRun(2), bigRun(100)], [1, 0]);
// 넓이 합계 × k² 가 한도를 넘으면 k(한 칸의 화소 수)를 줄인다: 한 칸 8화소 그림 1,000개 → 81,000 × 64 > 한도 → k 7
const tinyRun = (n) => ({ parts: Array.from({ length: n }, () => ({ x: 0, top: 0, scale: 1 / 8, w: 64, h: 64, tint: null, bold: false })), end: 8, left: 0, right: 8, top: 0, bottom: 8, overlap: true });
const opaque64 = new Uint8ClampedArray(64 * 64 * 4).fill(255);
check('한도: 넓이 합계가 크면 칸당 화소를 줄여 합침 (10개는 8, 1,000개는 7)', [composeRun(tinyRun(10), () => opaque64)?.w, composeRun(tinyRun(1000), () => opaque64)?.w], [64, 56]);

// ---- 검토(2026-12-23)에서 더한 것
// 누르는 동작·설명이 다른 조각은 묶음을 나눈다 — 합친 그림은 첫 조각 자리에만 들어가 그 조각의 동작으로 눌린다 ([수락] [거절] 그림 버튼)
const BTN = '\uE5D3\uE011\uE5D2'; // 2칸 그림 → -2 → 1칸 그림 (겹침)
const ACC = { a: 'RUN_COMMAND', v: '/accept' };
const acts = (spans) => { const p = planRuns(spans, dset, cellD); return [p.covered.size, [...p.runs.keys()]]; };
check('누르는 동작이 다른 조각은 따로 (그림 버튼 둘 — 사이의 1칸은 뒤 묶음 앞에)', acts([{ f: UI, g: BTN, ck: ACC }, { f: UI, g: '\uE000' }, { f: UI, g: BTN, ck: { a: 'RUN_COMMAND', v: '/deny' } }]), [7, ['0:1:0', '2:1:0']]);
check('동작이 같으면(값이 같은 다른 객체여도) 한 묶음', acts([{ f: UI, g: BTN, ck: ACC }, { f: UI, g: BTN, ck: { a: 'RUN_COMMAND', v: '/accept' } }]), [6, ['0:1:0']]);
check('설명이 다르면 따로', acts([{ f: UI, g: BTN, h: 'A' }, { f: UI, g: BTN, h: 'B' }]), [6, ['0:1:0', '1:1:0']]);
// 동작이 다른 그림 글자 사이의 빈칸(뒤로 당기기 포함)은 버리지 않고 뒤 묶음의 앞에 붙인다 — 펜이 게임처럼 이어지게 (3.9.3: 도스온라인 칭호 앞 그림과 [검사장] 사이가 64칸쯤 벌어진 신고 — 그 줄의 뒷부분은 진단 글이 잘려 못 봤고, 이 장면은 그럴듯한 모양으로 다시 만든 것.
// 3.9.2 는 동작이 다른 빈칸만 모인 묶음을 그리지 않아 그 이동을 잃었다). 묶음 앞의 빈칸은 그 묶음에, 끝의 빈칸은 마지막 묶음에. 합친 그림은 첫 그림 글자의 조각에 (그 조각의 동작으로 눌리게)
const GU = 'gap:ui';
const GT = { images: [[2, 16], [1, 16]], fonts: { [GU]: [[0xE5D3, 0, 0, 0, 1, 1, 16, 6], [0xE5D2, 1, 0, 0, 1, 1, 16, 6]] },
  spaces: { [GU]: [[0xE000, 1], [0xE002, 4], [0xE003, 8], [0xE006, 64], [0xE011, -2], [0xE013, -8], [0xE016, -64]] } };
const gset = mergeTables([{ id: 'G', gen: 1, table: GT }]);
const gplan = (spans) => planRuns(spans, gset, cellD);
// 그림(설명 '칭호', 펜 끝 3) → 빈칸 −8 +8 +4 −64 (동작 없음) → +64 로 시작하는 그림(설명 '검사장'): 게임에서 둘째 그림은 펜 7 에서 시작
const tp = gplan([{ f: GU, g: BTN, h: '칭호' }, { f: GU, g: '\uE013\uE003\uE002\uE016' }, { f: GU, g: '\uE006' + BTN, h: '검사장' }]);
const t1 = tp.runs.get('0:1:0');
const t2 = tp.runs.get('2:1:1');
check('사이의 빈칸은 뒤 묶음 앞에: 둘째 그림이 게임처럼 펜 7 (첫 묶음 끝 3 + 둘째의 왼쪽 여백 4)',
  [[...tp.runs.keys()], tp.covered.size, t1 && t1.end, t2 && t2.left, t1 && t2 && t1.end + t2.left], [['0:1:0', '2:1:1'], 11, 3, 4, 7]);
const lead = gplan([{ t: 'x' }, { f: GU, g: '\uE000\uE000' }, { f: GU, g: BTN, ck: ACC }]);
check('앞의 빈칸은 동작이 달라도 그 묶음에 — 합친 그림은 첫 그림 글자의 조각(누르는 조각)에, 왼쪽 여백 2', [[...lead.runs.keys()], lead.runs.get('2:1:0')?.left], [['2:1:0'], 2]);
const tail = gplan([{ f: GU, g: BTN, h: 'A' }, { f: GU, g: '\uE002' }, { t: '이름' }]);
check('끝의 빈칸은 동작이 달라도 마지막 묶음에 (펜 끝 3 + 4)', tail.runs.get('0:1:0')?.end, 7);
check('끝의 뒤로 당기기도 마지막 묶음에 — 배경 띠 판단은 동작이 같을 때와 같다 (하나씩 그림)',
  planRuns([{ f: 'bg:x', g: '\uE104\uE102\uE104', h: 'x' }, { f: 'bg:x', g: '\uE101' }, { t: 'abc' }], dset, cellD).runs.size, 0);
// 앞 묶음과 동작이 같은 빈칸은 앞 묶음에 그대로 (3.9.2 와 같음): 배경 띠(조각 셋을 겹친 띠 → 뒤로 당김) 다음에 설명이 다른 그림이 와도 띠는 예전처럼 하나씩(배경이라 뺌)
check('앞 묶음과 동작이 같은 끝 빈칸은 앞 묶음에 — 배경 띠는 그대로 하나씩, 뒤의 다른 그림만 합침',
  [...planRuns([{ f: 'bg:x', g: '\uE104\uE102\uE104\uE101', h: 'x' }, { f: 'bg:x', g: '\uE104\uE102\uE104', h: 'y' }, { t: 'abc' }], dset, cellD).runs.keys()], ['1:1:0']);
// 숨기는 긴 꽉 찬 띠(도스온라인의 장착 칭호 — 배지 모양이라 이 띠에 걸린다)는 묶음 안에서도 자리를 차지하지 않는다 (3.9.4: '법봉이' 칭호 102×17 h8 이 숨으면서
// 토끼 그림과 [검사장] 사이에 그 폭만큼 빈칸이 남은 신고 — 사용자가 보낸 줄 데이터의 모양 그대로: 점 그림(뒤로 당겨 겹침) → 빈칸 −8 +8 +4 → 기본 글꼴의 칭호 그림 →
// 보통 글자 빈칸 → [검사장] 배지 그림 → 이름, 모두 같은 동작·설명). 배경 띠(뒤로 당겨 그 위에 그림)는 예전처럼 펜을 옮긴다
const TU = 'title:ui';
const TT = { images: [[1, 16], [102, 17], [59, 17], [60, 8], [8, 8], [5, 8], [1, 1], [4, 8], [28, 8]],
  fonts: { [TU]: [[0xE5D2, 0, 0, 0, 1, 1, 16, 6], [0xE700, 3, 0, 0, 1, 1, 8, 7], [0xE800, 4, 0, 0, 1, 1, 8, 7], [0xE801, 5, 0, 0, 1, 1, 8, 7], [0xE802, 6, 0, 0, 1, 1, -60, 0],
    [0xE803, 7, 0, 0, 1, 1, 8, 7], [0xE804, 8, 0, 0, 1, 1, 8, 7]],
    [DEFAULT_FONT]: [[0xE483, 1, 0, 0, 1, 1, 8, 7], [0xE145, 2, 0, 0, 1, 1, 8, 7]] },
  spaces: { [TU]: [[0xE000, 0], [0xE002, 4], [0xE003, 8], [0xE011, -2], [0xE013, -8], [0xE014, -41], [0xE015, -20], [0xE016, -5], [0xE017, -30], [0xE018, -31],
    [0xE019, -61], [0xE01A, -122], [0xE01B, -70], [0xE01C, -71], [0xE01D, -9], [0xE01E, 1], [0xE01F, -1], [0xE020, -3], [0xE021, -26]] } };
const tset = mergeTables([{ id: 'TT', gen: 1, table: TT }]);
const cellT = (g) => ({ w: g.sw, h: g.sh, solid: g.sw > g.sh * 5 }); // 웹 glyphs.js 처럼: 가로가 세로의 5배를 넘고 꽉 찬 그림 = 띠 (이 표의 그림은 모두 꽉 찼다고 침)
const INFO = { ck: { a: 'SUGGEST_COMMAND', v: '/정보 x' }, h: '전송: x' };
const TITLE = [{ ...INFO, f: TU, c: 0x1B1F24, g: '\uE5D2\uE011\uE5D2' }, { ...INFO, f: TU, g: '\uE013\uE003\uE002' }, { ...INFO, c: 0xFFFFFF, g: '\uE483' },
  { ...INFO, t: ' ' }, { ...INFO, c: 0xFFFFFF, g: '\uE145' }, { ...INFO, t: '김연수' }];
const tplan = planRuns(TITLE, tset, cellT);
const tlay = tplan.runs.get('0:1:0');
check('숨는 칭호는 묶음에서 자리도 차지하지 않음: 점 둘(0·0) 뒤 펜 6 에서 끝 (예전 55 — 칭호 폭 49 만큼 빈칸)',
  tlay && [tlay.parts.map((p) => p.x), tlay.right, tlay.end], [[0, 0], 1, 6]);
check('그 뒤의 [검사장] 배지는 따로 하나씩 (보통 글자 빈칸이 묶음을 끊음)', [[...tplan.runs.keys()], tplan.covered.has('4:1:0')], [['0:1:0'], false]);
check('진단 글: 칭호 그림은 겹쳐 그림 묶음 안의 긴 띠', describe(TITLE, tset, cellT, ko).split('\n').find((l) => l.startsWith('#2 U+E483')), '#2 U+E483 minecraft:default #FFFFFF → 그림 102×17 h8 [겹쳐 그림, 긴 띠]');
const under = layoutRun([0xE700, 0xE014, 0xE015, 0xE5D2, 0xE011, 0xE5D2].map((cp, i) => ({ key: `0:1:${i}`, font: TU, cp, part: 1 })), tset, cellT);
check('배경 띠(그 폭을 뒤로 당겨 위에 그림)는 펜을 옮긴다: 위의 점 둘이 띠 자리 0 에', [under.parts.map((p) => p.x), under.left, under.end], [[0, 0], 0, 2]);
// 숨긴 띠의 자리는 아무것도 쓰지 않는 곳만 뺀다 (3.9.4 마지막 검토 두 번 — 띠 위에 겹쳐 쓴 것·띄어쓰기·줄이 이어지는 자리는 그대로, 묶음을 나눠도 같은 자리).
// 칭호 뒤의 짧은 뒤로 당기기는 칭호 안에서 끝나므로 칭호의 시작 자리에 멈춘다 — 칭호 앞의 그림 위로 겹치지 않고, 묶음도 배경으로 잘못 보지 않는다
const tx = (lay) => lay && lay.parts.map((p) => p.x);
const tl = (cps) => layoutRun(cps.map((cp, i) => ({ key: `0:1:${i}`, font: cp === 0xE483 ? DEFAULT_FONT : TU, cp, part: 1 })), tset, cellT);
const back8 = planRuns([{ f: TU, g: '\uE5D2\uE011\uE5D2\uE013\uE003\uE002' }, { g: '\uE483' }, { f: TU, g: '\uE013' }, { t: 'abc' }], tset, cellT).runs.get('0:1:0');
check('칭호 뒤 −8: 칭호 시작(6)에 멈추고 한 장으로 (예전 규칙은 −2 로 당겨 배경으로 보고 점 그림이 깨짐)', back8 && [tx(back8), back8.end], [[0, 0], 6]);
const icon5 = tl([0xE800, 0xE483, 0xE016, 0xE801]);
check('그림 + 칭호 + −5 + 그림: 뒤 그림은 앞 그림 바로 뒤(9), 펜 끝은 그 그림 폭만큼 (15) — 앞 그림 위에 겹치지 않음', [tx(icon5), icon5.end], [[0, 9], 15]);
check('여러 조각의 배경 띠 (띠 띠 −122): 둘 다 배경 — 위의 점이 띠 자리(2)에', tx(tl([0xE5D2, 0xE700, 0xE700, 0xE01A, 0xE5D2])), [0, 2]);
check('0 칸 글자를 지나서 뒤로 당겨도 배경', tx(tl([0xE5D2, 0xE700, 0xE000, 0xE014, 0xE015, 0xE5D2])), [0, 2]);
check('앞뒤로 섞인 이동(−8 +8 −61)도 배경', tx(tl([0xE5D2, 0xE700, 0xE013, 0xE003, 0xE019, 0xE5D2])), [0, 2]);
check('띠 가운데로 되돌아와 그린 점: 그 앞의 쓰지 않는 띠 자리는 뺀다 (−31·−30 둘 다 띠 시작 0)', [tx(tl([0xE700, 0xE018, 0xE5D2])), tx(tl([0xE700, 0xE017, 0xE5D2]))], [[0], [0]]);
check('높이가 음수인 그림 글자로 뒤로 당겨도 같음 (−58 → 점이 앞 그림 바로 뒤 2)', tx(tl([0xE5D2, 0xE700, 0xE802, 0xE5D2])), [0, 2]);
check('팩에 없는 글자는 건너뛰고 본다: 띠 위의 점 0·2·12 (사이의 +8 띄어쓰기도 그대로)', tx(tl([0xE5D2, 0xE700, 0xE999, 0xE014, 0xE015, 0xE5D2, 0xE003, 0xE5D2])), [0, 2, 12]);
const capped = tl([0xE5D2, 0xE700, 0xE5D2, 0xE014, 0xE015]);
check('띠 끝의 마개 그림 뒤로 되돌아와 줄이 이어지면 마개는 띠 끝 자리 그대로 (61), 펜 끝 2', [tx(capped), capped.end], [[0, 61], 2]);
check('띠 위에 겹쳐 쓴 글의 띄어쓰기는 그대로 (점 0 · +4 · 점 6)', tx(tl([0xE700, 0xE019, 0xE5D2, 0xE002, 0xE5D2])), [0, 6]);
const stacked = tl([0xE5D2, 0xE700, 0xE019, 0xE700]);
check('겹쳐 놓은 띠 둘(칭호 테두리 + 내용)도 자리를 차지하지 않음: 펜 끝 2', [tx(stacked), stacked.end], [[0], 2]);
// 검토자의 장면: 마개 띠 마개 위에 글 (S1), 띠 그림 위에 글 (S2) — 예전 그대로, 띠 끝의 픽셀 그림 (S3) — 그림 모양 그대로 앞으로, 그림 뒤의 띠 (3번 — 예전에는 배경으로 잘못 봐서 하나씩)
const s1 = tl([0xE803, 0xE700, 0xE803, 0xE01C, ...Array(10).fill(0xE801)]);
check('S1 [마개 띠 마개 −71 글자 10]: 마개 0·66, 글자 0~54, 펜 끝 60 (예전과 같음)', [tx(s1), s1.end], [[0, 66, 0, 6, 12, 18, 24, 30, 36, 42, 48, 54], 60]);
const s2 = tl([0xE700, 0xE800, 0xE01B, 0xE801, 0xE801, 0xE801]);
check('S2 [띠 그림 −70 글자 3]: 그림 61, 글자 0·6·12 (예전과 같음 — 글자가 그림 위로 겹치지 않음)', [tx(s2), s2.end], [[61, 0, 6, 12], 18]);
check('S3 띠 끝에 점으로 찍은 그림: 그림 모양 그대로 띠 시작으로 [1,2,0,1,2]',
  tx(tl([0xE700, 0xE01F, 0xE01E, 0xE5D2, 0xE01F, 0xE5D2, 0xE01F, 0xE020, 0xE5D2, 0xE01F, 0xE5D2, 0xE01F, 0xE5D2])), [1, 2, 0, 1, 2]);
const s3b = planRuns([{ f: TU, g: '\uE5D2\uE011\uE5D2\uE800\uE01D\uE700' }, { t: 'abc' }], tset, cellT).runs.get('0:1:0');
check('그림 뒤에 놓인 띠: 한 장으로 [0,0,2], 펜 끝 11 (그림 바로 뒤)', s3b && [tx(s3b), s3b.end], [[0, 0, 2], 11]);
// 설명이 다른 조각으로 나뉘어도 자리가 같다 (2번): 앞 묶음 끝 + 뒤 묶음의 점 자리 = 한 묶음일 때의 점 자리 2
const split = (h2) => planRuns([{ f: TU, g: '\uE5D2\uE011\uE5D2\uE700', h: 'a' }, { f: TU, g: '\uE015\uE5D2\uE011\uE5D2', h: h2 }, { t: 'abc' }], tset, cellT);
const sameAct = split('a').runs.get('0:1:0');
const splitAct = split('b');
check('설명이 같으면 한 장: 점 0·0·2·2, 펜 끝 4', sameAct && [tx(sameAct), sameAct.end], [[0, 0, 2, 2], 4]);
check('설명이 달라 나뉘어도 같은 자리: 앞 묶음 끝 + 뒤 묶음의 점 = 2',
  [splitAct.runs.get('0:1:0')?.end + splitAct.runs.get('1:1:1')?.parts[0].x, splitAct.runs.get('0:1:0')?.end + splitAct.runs.get('1:1:1')?.end], [2, 4]);
// 악의적인 줄: 띠와 그림을 번갈아 1만 2천 쌍 (2만 4천 자) — 띠마다 앞의 뺀 자리를 모두 훑으면 몇 초가 걸린다 (검토에서 1.7초)
const evil = '\uE700\uE801'.repeat(11950);
const t0 = performance.now();
const evilPlan = planRuns([{ f: TU, g: evil }], tset, cellT);
const evilMs = performance.now() - t0;
check(`악의적인 줄: 띠와 그림 1만 2천 쌍도 0.3초 안 (${evilMs.toFixed(0)}ms)`, evilMs < 300 && evilPlan.covered.size >= 0, true);
// 뒤로 당기기가 설명이 다른 빈칸이라 뒤 묶음에 들어가도 줄 전체로 정한다 — 앞 묶음의 띠는 배경이라 펜 끝 63, 뒤 묶음은 그 자리에서 −61 (3.9.3 과 같음)
const cross = planRuns([{ f: TU, g: '\uE5D2\uE011\uE5D2\uE700', h: 'a' }, { f: TU, g: '\uE014\uE015\uE5D2\uE011\uE5D2', h: 'b' }, { t: 'abc' }], tset, cellT);
check('묶음을 건너는 뒤로 당기기: 앞 묶음 펜 끝 63, 뒤 묶음(첫 그림 글자 1:1:2 자리)의 점은 −61', [cross.runs.get('0:1:0')?.end, tx(cross.runs.get('1:1:2'))], [63, [-61, -61]]);
// [그림 · 숨긴 칭호 · 배지 −26] + 글(배지 위에 겹쳐 씀): 배경인지는 빼기 전 자리로 본다 — 뺀 자리로 보면 그린 폭만 줄어 배경으로 보이고 하나씩 그려져 그림이 깨진다 (3.9.4 마지막 검토)
const badge = planRuns([{ f: TU, g: '\uE5D2\uE011\uE5D2\uE002\uE700\uE804\uE021' }, { t: 'Admin' }], tset, cellT).runs.get('0:1:0');
check('그림 · 숨긴 칭호 · 글을 겹쳐 쓰는 배지: 한 장으로 (점 0·0, 배지 6, 펜 끝 9)', badge && [tx(badge), badge.end], [[0, 0, 6], 9]);
// 원본 화소 합계가 1024×1024 를 넘는 묶음은 하나씩 (합칠 때 칸 화소를 모두 들고 있어야 한다)
const S = { images: [[1024, 600], [512, 600]], fonts: { 'src:x': [[0xE900, 0, 0, 0, 1, 1, 8, 7], [0xE901, 1, 0, 0, 1, 1, 8, 7]] }, spaces: { 'src:x': [[0xE013, -8]] } };
const sset = mergeTables([{ id: 'S', gen: 1, table: S }]);
const srcRun = (g) => planRuns([{ f: 'src:x', g }], sset, cellD).runs.size;
check('한도: 원본 화소 합계가 1024×1024 를 넘는 묶음은 하나씩 (92만은 합침, 123만은 하나씩)', [srcRun('\uE900\uE013\uE901'), srcRun('\uE900\uE013\uE900')], [1, 0]);
// 그린 범위가 1024×1024 (마인크래프트 단위)를 넘는 묶음은 하나씩 (한 장에 담을 수 없다)
const B = { images: [[1, 8]], fonts: { 'box:x': [[0xE920, 0, 0, 0, 1, 1, 8, 1007], [0xE921, 0, 0, 0, 1, 1, 8, -993]] }, spaces: { 'box:x': [[0xE930, 1000], [0xE931, -1002], [0xE932, 100], [0xE933, -102]] } };
const boxset = mergeTables([{ id: 'B', gen: 1, table: B }]);
const boxRun = (g) => planRuns([{ f: 'box:x', g }], boxset, cellD).runs.size;
check('한도: 그린 범위가 1024×1024 를 넘는 묶음은 하나씩 (103×2008 은 합침, 1003×2008 은 하나씩)', [boxRun('\uE920\uE932\uE921\uE933\uE920\uE932'), boxRun('\uE920\uE930\uE921\uE931\uE920\uE930')], [1, 0]);
// 줄에 놓는 자리 (글자 크기 배수): 아래 끝은 기준선에서 위아래 2.5배까지 — ascent 가 엉뚱한 그림이 줄 높이를 수천 배로 늘리지 않게
const place = (box, end) => { const p = runPlacement(box, end); return [p.unit, p.left, p.right, p.drop, p.height].map((v) => Math.round(v * 1e6) / 1e6); };
check('자리: 도스온라인 아이콘 (0~8 · 1~4, 펜 끝 8)', place({ left: 0, right: 8, top: 1, bottom: 4 }, 8), [0.11875, 0, 0, -0.475, 0.35625]);
check('자리: 뒤로 당긴 그림 (왼쪽 여백 음수), 펜 끝까지 오른쪽 여백', place({ left: -2, right: 6, top: 0, bottom: 8 }, 10), [0.11875, -0.2375, 0.475, 0, 0.95]);
check('자리: 높은 그림은 2.5배로 줄임', place({ left: 0, right: 8, top: -32, bottom: 8 }, 8), [0.0625, 0, 0, 0, 2.5]);
check('자리: 아주 아래(ascent -10000)·아주 위는 2.5배에서 멈춤', [place({ left: 0, right: 8, top: 10000, bottom: 10003 }, 8)[3], place({ left: 0, right: 8, top: -10003, bottom: -10000 }, 8)[3]], [2.5, -2.5]);

const passed = results.filter(Boolean).length;
console.log(`RESULT glyphs ${passed}/${results.length}`);
if (passed !== results.length) process.exit(1);
