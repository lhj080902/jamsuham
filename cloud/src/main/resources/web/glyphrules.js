// 리소스팩 그림 글자 규칙 (3.5.0) — 앱 Glyphs.kt·엔진 PackFonts.FontSet 과 같은 판단.
// 다른 모듈을 가져오지 않는 순수 함수라 node 로 시험한다 (tools/test-server/cloud/glyphs-test.mjs).
// 표(fonts.json)는 서버가 팩에서 읽어 만든 것: {images: [[가로, 세로]…], fonts: {글꼴: [[cp, 그림, 열, 행, 열 수, 행 수, 높이, ascent]…]}, spaces: {글꼴: [[cp, 가로 이동]…]}}

export const DEFAULT_FONT = 'minecraft:default';

/** 개인 사용 영역 글자 (엔진 ChatText.isPrivateUse) */
export function isPrivateUse(cp) {
  return (cp >= 0xE000 && cp <= 0xF8FF) || cp >= 0xF0000;
}

const isInt = (v) => Number.isInteger(v);

/**
 * 팩들의 표를 겹친다. [list] = [{id, gen, table}] (서버가 보낸 차례). 뒤의 팩이 같은 (글꼴, 글자)를 덮는다 (바닐라·엔진 merge 와 같은 차례).
 * 글자 하나는 그림이거나 빈칸이거나 하나뿐이다 — 뒤의 팩이 빈칸으로 정하면 앞 팩의 그림을, 그림으로 정하면 앞 팩의 빈칸을 지운다 (3.9.2).
 * 글자 하나 G = {pk: 팩 id, gen, img: 그림 번호, col, row, cols, rows, h: 높이, asc, sw·sh: 그림 가로세로}.
 * plain = 바닐라 기본 글꼴로 이어지는 글꼴, holes = 다 읽지 못해 표에 없는 글자를 모르는 글꼴 ('*' = 모든 글꼴) — 서버 창 그리기(3.16.0), 엔진 FontSet 과 같음.
 * any = 모든 글꼴을 합친 표 (기본 글꼴 먼저, 그다음 다른 글꼴을 나온 차례로 비어 있을 때만) — 글꼴이 안 맞는 개인 사용 영역 글자용
 */
export function mergeTables(list) {
  const fonts = new Map();
  const spaces = new Map();
  const plain = new Set();
  const holes = new Set();
  for (const item of list || []) {
    const table = item && item.table;
    if (!table || typeof table !== 'object') continue;
    const images = Array.isArray(table.images) ? table.images : [];
    for (const [names, all] of [[table.plain, plain], [table.holes, holes]]) for (const f of Array.isArray(names) ? names : []) if (typeof f === 'string') all.add(f);
    for (const [font, rows] of Object.entries(table.spaces || {})) {
      if (!Array.isArray(rows)) continue;
      let m = spaces.get(font);
      if (!m) spaces.set(font, (m = new Map()));
      for (const r of rows) {
        if (!Array.isArray(r) || !isInt(r[0]) || typeof r[1] !== 'number' || !Number.isFinite(r[1])) continue;
        m.set(r[0], r[1]);
        fonts.get(font)?.delete(r[0]);
      }
    }
    for (const [font, rows] of Object.entries(table.fonts || {})) {
      if (!Array.isArray(rows)) continue;
      let m = fonts.get(font);
      if (!m) fonts.set(font, (m = new Map()));
      for (const r of rows) {
        if (!Array.isArray(r) || r.length < 8 || !r.every(isInt)) continue;
        const [cp, img, col, row, cols, nrows, h, asc] = r;
        const size = images[img];
        if (!Array.isArray(size) || !isInt(size[0]) || !isInt(size[1]) || cols <= 0 || nrows <= 0) continue;
        m.set(cp, { pk: item.id, gen: item.gen, img, col, row, cols, rows: nrows, h, asc, sw: size[0], sh: size[1] });
        spaces.get(font)?.delete(cp);
      }
    }
  }
  const any = new Map();
  const def = fonts.get(DEFAULT_FONT);
  if (def) for (const [cp, g] of def) any.set(cp, g);
  for (const [font, m] of fonts) if (font !== DEFAULT_FONT) for (const [cp, g] of m) if (!any.has(cp)) any.set(cp, g);
  if (holes.has(DEFAULT_FONT)) for (const f of plain) holes.add(f);
  return { fonts, spaces, any, plain, holes };
}

/**
 * 그 글자의 그림 (지정 글꼴에 없으면 개인 사용 영역 글자는 다른 글꼴에서 — 서버가 글꼴 지정을 빼먹는 경우).
 * 지정 글꼴이 빈칸으로 정한 글자는 다른 글꼴의 그림으로 바꾸지 않는다 (엔진 FontSet.glyphFor, 3.9.2 — "1칸 띄우기" 자리에 남의 그림이 나와 칭호가 막대로 깨졌다)
 */
export function glyphOf(set, font, cp) {
  if (!set) return undefined;
  const f = font || DEFAULT_FONT;
  const g = set.fonts.get(f)?.get(cp);
  if (g) return g;
  if (set.spaces.get(f)?.has(cp)) return undefined;
  return isPrivateUse(cp) ? set.any.get(cp) : undefined;
}

/** 글자 부분(t)의 글자를 팩이 그림으로 바꿨는지 — 지정 글꼴만 본다 (기본 글꼴의 한자 등) */
export function textGlyph(set, font, cp) {
  return set ? set.fonts.get(font || DEFAULT_FONT)?.get(cp) : undefined;
}

/** 빈칸 글자(space 공급자)의 가로 이동, 아니면 undefined */
export function advanceOf(set, font, cp) {
  return set ? set.spaces.get(font || DEFAULT_FONT)?.get(cp) : undefined;
}

/** 그림 글자의 높이 (글자 크기 배수): 바닐라 기본 글자 높이 8 = 0.95em, 0.4~2.5 */
export function heightEm(h) {
  return Math.min(2.5, Math.max(0.4, (0.95 * h) / 8));
}

/** 오른쪽 끝에서부터 모두 투명한 열을 뺀 폭 (바닐라와 같음). 모두 투명이면 0 */
export function trimWidth(rgba, w, h) {
  let tw = w;
  while (tw > 0) {
    let any = false;
    for (let y = 0; y < h; y++) {
      if (rgba[(y * w + tw - 1) * 4 + 3] !== 0) { any = true; break; }
    }
    if (any) break;
    tw--;
  }
  return tw;
}

/** 보이는(알파 128 이상) 화소가 75% 이상인 꽉 찬 그림인지 (긴 칭호는 글자 사이가 비어 있어서 아님) */
export function isSolid(rgba, w, h) {
  if (w * h === 0) return false;
  let n = 0;
  for (let i = 0; i < w * h; i++) if (rgba[i * 4 + 3] >= 128) n++;
  return n >= w * h * 0.75;
}

/** 글자 색을 곱한 새 화소 배열 (바닐라처럼 — 알파 그대로) */
export function tintRgba(rgba, color) {
  const r = (color >> 16) & 0xff;
  const g = (color >> 8) & 0xff;
  const b = color & 0xff;
  const out = new Uint8ClampedArray(rgba.length);
  for (let i = 0; i < rgba.length; i += 4) {
    out[i] = Math.floor((rgba[i] * r) / 255);
    out[i + 1] = Math.floor((rgba[i + 1] * g) / 255);
    out[i + 2] = Math.floor((rgba[i + 2] * b) / 255);
    out[i + 3] = rgba[i + 3];
  }
  return out;
}

/**
 * 밝은 화면에서 묻히는 그림인지 (3.8.0): 'letter' = 흰색·회색뿐인 밝은 그림(흰 글자) → [inkRgba] 로 글자처럼 그린다,
 * 'pale' = 색이 있으면서 가장자리가 밝은 그림(색 그림에 흰 글자가 섞인 것, 연한 색 글자) → 테두리를 두른다, '' = 그대로 두어도 보인다.
 * 투명한 곳과 맞닿은 화소의 1/3 이상이 밝은지(보통 글자의 readable 과 같은 기준 200)만 본다 — 색 배지 안의 흰 글자는 이미 잘 보인다
 */
export function paleKind(rgba, w, h) {
  const seen = (x, y) => x >= 0 && y >= 0 && x < w && y < h && rgba[(y * w + x) * 4 + 3] >= 128;
  let all = 0, gray = 0, edge = 0, bright = 0;
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      if (!seen(x, y)) continue;
      const p = (y * w + x) * 4;
      const r = rgba[p], g = rgba[p + 1], b = rgba[p + 2];
      all++;
      if (Math.max(r, g, b) - Math.min(r, g, b) <= 24) gray++;
      if (seen(x - 1, y) && seen(x + 1, y) && seen(x, y - 1) && seen(x, y + 1)) continue;
      edge++;
      if (0.299 * r + 0.587 * g + 0.114 * b > 200) bright++;
    }
  }
  if (!edge || bright * 3 < edge) return '';
  return gray >= all * 0.9 ? 'letter' : 'pale';
}

/** 흰색·회색 그림을 [color] 한 가지로 그린다: 밝을수록 진하고 어두울수록 옅다 (검은 그림자·검은 글자는 투명해져 바탕이 비친다) */
export function inkRgba(rgba, color) {
  const out = new Uint8ClampedArray(rgba.length);
  for (let i = 0; i < rgba.length; i += 4) {
    const lum = 0.299 * rgba[i] + 0.587 * rgba[i + 1] + 0.114 * rgba[i + 2];
    out.set([(color >> 16) & 0xff, (color >> 8) & 0xff, color & 0xff, (rgba[i + 3] * lum) / 255], i);
  }
  return out;
}

/** 원본 한 줄이 화면 화소로 이만큼은 되어야 원본 화소를 그대로 키운다. 그보다 작으면 [fitRgba] */
export const SHARP = 2;
/** 고르게 줄이면 얇은 획이 옅어진다 — 투명도에 곱해 되살린다 */
export const BOOST = 1.4;

/** 원본 [n] 칸을 [t] 칸에 고르게 나눈 것: 칸마다 [[원본 칸, 몫]…] (몫의 합 = 1) */
function shares(n, t) {
  const size = n / t;
  return Array.from({ length: t }, (_, k) => {
    const from = k * size, to = from + size;
    const out = [];
    for (let i = Math.floor(from); i < n && i < to; i++) out.push([i, (Math.min(to, i + 1) - Math.max(from, i)) / size]);
    return out;
  });
}

/**
 * w×h 그림을 tw×th 로: 칸마다 덮는 원본의 평균. 브라우저처럼 가까운 화소 하나만 고르면 한 화소짜리 획이 통째로 빠진다.
 * 색은 투명도만큼만 섞고(투명한 곳의 검정이 번지지 않게), 투명도는 [BOOST] 배
 */
export function fitRgba(rgba, w, h, tw, th) {
  const out = new Uint8ClampedArray(tw * th * 4);
  const cols = shares(w, tw);
  shares(h, th).forEach((rows, y) => cols.forEach((across, x) => {
    let r = 0, g = 0, b = 0, a = 0;
    for (const [j, sy] of rows) for (const [i, sx] of across) {
      const p = (j * w + i) * 4;
      const k = rgba[p + 3] * sx * sy;
      r += rgba[p] * k;
      g += rgba[p + 1] * k;
      b += rgba[p + 2] * k;
      a += k;
    }
    if (a) out.set([r / a, g / a, b / a, a * BOOST], (y * tw + x) * 4); // 반올림과 255 한도는 배열이 한다
  }));
  return out;
}

/**
 * 조각들의 글자를 차례대로: {key: "조각:부분(0 = t, 1 = g):UTF-16 위치", font, cp, part, tint: 곱할 글자 색(흰색·없음 = null), bold}
 */
function sequence(spans) {
  const seq = [];
  (spans || []).forEach((sp, si) => {
    const tint = sp.c != null && sp.c !== 0xFFFFFF ? sp.c : null;
    // 누르는 동작·설명 (다르면 겹쳐 그리는 묶음을 나눈다 — 값으로 견준다)
    const act = sp.ck || sp.h ? JSON.stringify([sp.ck || null, sp.h || null]) : '';
    for (const [part, s] of [[0, sp.t || ''], [1, sp.g || '']]) {
      for (let i = 0; i < s.length;) {
        const cp = s.codePointAt(i);
        seq.push({ key: `${si}:${part}:${i}`, font: sp.f, cp, part, tint, bold: !!sp.b, act });
        i += cp > 0xffff ? 2 : 1;
      }
    }
  });
  return seq;
}

/**
 * 뒤로 당기는 빈칸이면 그 가로 이동(음수), 아니면 null (앱 negativeAdvance).
 * ① 빈칸 글자의 음수 이동 ② 높이가 음수인 그림 글자 (1×1 그림에 높이 -130 → 약 -130 이동 — 크기를 아직 모르면 1×1 로 셈)
 */
function negativeAdvance(set, font, cp, cellOf) {
  const a = advanceOf(set, font, cp);
  if (a !== undefined) return a < 0 ? a : null;
  const g = glyphOf(set, font, cp);
  if (!g || g.h >= 0) return null;
  const c = cellOf(g);
  const w = c ? c.w : 1;
  const h = c ? c.h : 1;
  return w * (g.h / Math.max(1, h));
}

/** 그림 글자의 마인크래프트 가로 이동(대략): 자른 폭을 글자 높이에 맞춘 값 + 1. 크기를 아직 모르면 0 */
function glyphAdvance(g, cellOf) {
  const c = cellOf(g);
  if (!c) return 0;
  return c.w * (g.h / Math.max(1, c.h)) + 1;
}

/**
 * 한 줄에서 배경으로 깔리는 그림 글자의 위치들 (앱 Glyphs.backgroundMarks): 서버는 배경 띠 그림 뒤에 "뒤로 당기는 빈칸"을 넣어 그 위에 글자를 겹쳐 쓴다.
 * 겹쳐 그릴 수 없으므로 이어진 음수 빈칸의 합이 바로 앞에 이어진 그림들 폭 합의 절반 이상이면 그 그림들을 건너뛴다 (-1~-2 같은 글자 사이 좁히기는 무시).
 * [cellOf](G) = {w, h, solid}(자른 크기) 또는 null(아직 모름). 앞의 그림들 크기를 하나도 모르면(폭 합 0) 정하지 않는다 — 그림이 오면 다시 판단한다.
 * 돌려주는 것 = Set of "조각:부분:위치"
 */
export function backgroundMarks(spans, set, cellOf) {
  const marks = new Set();
  if (!set) return marks;
  const seq = sequence(spans);
  let idx = 0;
  while (idx < seq.length) {
    if (negativeAdvance(set, seq[idx].font, seq[idx].cp, cellOf) == null) { idx++; continue; }
    // 이어진 음수 빈칸들의 합 (예: -130, -66, -10, -8 → -214)
    let total = 0;
    let end = idx;
    while (end < seq.length) {
      const a = negativeAdvance(set, seq[end].font, seq[end].cp, cellOf);
      if (a == null) break;
      total += a;
      end++;
    }
    // 바로 앞에 이어진 (보이는) 그림 글자들
    let width = 0;
    const run = [];
    for (let j = idx - 1; j >= 0; j--) {
      const p = seq[j];
      const g = glyphOf(set, p.font, p.cp);
      if (!g || g.h <= 0) break;
      width += glyphAdvance(g, cellOf);
      run.push(p.key);
    }
    if (run.length && width > 0 && -total >= width * 0.5) for (const k of run) marks.add(k);
    idx = end;
  }
  return marks;
}

// ------------------------------------------------------------ 겹쳐 그리기 (3.9.2)

/** 바닐라 글자의 기준선: 그림 위 = 7 − ascent (ascent 7 · 높이 8 인 보통 글자가 0~8) */
const BASELINE = 7;
/** 이만큼(마인크래프트 단위)보다 더 겹쳐야 겹친 것으로 본다 — 가로 이동을 반올림해서 생기는 반 칸 이하의 겹침은 무시 */
const OVERLAP = 0.5;
/**
 * 한 장으로 합치는 묶음의 한도 (악의적인 줄): 그림 수, 칸 넓이 합계(마인크래프트 단위, [runWork]). 넘으면 합치지 않고 예전처럼 하나씩 그린다.
 * 합칠 때의 일은 넓이 합계 × k² 이라 이 한도 안에서 k 를 고른다 ([composeRun])
 */
const MAX_RUN_PARTS = 4096;
const MAX_RUN_WORK = 4 * 1024 * 1024;
const runWork = (lay) => lay.parts.reduce((sum, p) => sum + (Math.ceil(p.w * p.scale) + 1) * (Math.ceil(p.h * p.scale) + 1) * (p.bold ? 2 : 1), 0);
/** 원본 화소 합계 한도 (합칠 때 칸 화소를 모두 들고 있어야 한다)와 한 장에 담는 범위의 한도 (마인크래프트 단위의 넓이 — 한 칸에 화소 하나로도 넘으면 담을 수 없다) */
const MAX_RUN_SOURCE = 1024 * 1024;
const MAX_RUN_AREA = 1024 * 1024;
const runSource = (lay) => lay.parts.reduce((sum, p) => sum + p.w * p.h, 0);
const runArea = (lay) => Math.ceil(lay.right - lay.left - 1e-6) * Math.ceil(lay.bottom - lay.top - 1e-6);

/**
 * 그림 글자·빈칸 글자가 이어진 묶음을 마인크래프트처럼 놓는다: 펜 x 는 0 에서 시작, 빈칸은 그 가로 이동만큼 옮기고,
 * 그림 글자는 x 에 그린 뒤 (int)(0.5 + 자른 폭 × 배율) + 1 만큼 옮긴다 (굵게는 +1 — 그림도 한 칸 옆에 한 번 더). 높이가 0 이하인 그림은 그리지 않고 같은 셈으로 옮긴다.
 * 그림의 위 = 7 − ascent, 아래 = 위 + 높이 (마인크래프트 단위, 아래로 갈수록 큼). 긴 꽉 찬 띠는 하나씩 그릴 때처럼 그리지 않고, 그 자리 가운데 아무것도 쓰지 않는 곳은
 * 줄에서 뺀다 ([hiddenCuts] — 3.9.4: 도스온라인의 장착 칭호 배지도 이 띠에 걸려 숨는데, 칭호 앞 그림 바로 뒤에 오면 그 폭만큼 빈칸이 남았다).
 * [items] = sequence 의 글자들. [cellOf](G) = {w: 자른 폭, h: 칸 높이, solid: 긴 꽉 찬 띠} / null(그릴 것 없음 — 투명·못 읽음) / undefined(아직 모름 → 결과도 undefined — 그래도 묶음의 그림은 모두 묻는다).
 * [place] = {at: 마인크래프트 자리 → 뺀 자리 (없으면 그대로), origin: 이 묶음이 시작하는 자리} — [planRuns] 는 묶음으로 나누기 전의 이어진 곳 전체로 정해 넘긴다
 * (묶음을 나눠도 자리가 같게). 주지 않으면 이 묶음만 보고 정함.
 * 돌려주는 것 = {parts: [{g, key, x, top, scale, w, h, tint, bold}], end: 마지막 펜 자리, left·right·top·bottom: 그린 범위, overlap: 앞에 그린 것과 반 칸 넘게 겹침,
 *   mc: {left, right, end} 숨긴 띠의 자리를 빼기 전(마인크래프트 자리)의 그린 범위·끝 — 배경 띠 판단은 이것으로 ([planRuns])}
 */
export function layoutRun(items, set, cellOf, place = { at: hiddenCuts(items, set, cellOf).at, origin: 0 }) {
  const { at, origin } = place;
  const base = at ? at(origin) : 0;
  const pos = at ? (v) => at(origin + v) - base : (v) => v; // 묶음 안의 펜 자리 → 그리는 자리
  let pen = 0; // 마인크래프트의 펜 자리
  let mcLeft = Infinity, mcRight = -Infinity; // 그린 범위의 마인크래프트 자리 (빼기 전)
  let reach = -Infinity;
  let overlap = false;
  let unknown = false;
  const parts = [];
  const box = { left: Infinity, right: -Infinity, top: Infinity, bottom: -Infinity };
  for (const it of items) {
    const bold = it.bold ? 1 : 0;
    const g = it.part === 0 ? textGlyph(set, it.font, it.cp) : glyphOf(set, it.font, it.cp);
    if (!g) {
      const a = advanceOf(set, it.font, it.cp);
      if (a !== undefined) pen += a + bold; // 팩에 없는 글자는 그리지도 옮기지도 않는다 (예전과 같음)
      continue;
    }
    const c = cellOf(g);
    // 크기를 모르는 그림: 멈추지 않고 나머지 그림도 끝까지 묻는다 (웹은 물을 때 그림 파일을 받기 시작한다 — 멈추면 뒤의 파일은 앞의 것이 온 뒤에야 받는다)
    if (c === undefined) { unknown = true; continue; }
    const w = c ? c.w : 0;
    const scale = g.h / Math.max(1, c ? c.h : 1);
    const adv = Math.trunc(0.5 + w * scale) + 1 + bold;
    if (c && !c.solid && g.h > 0 && w > 0) {
      const x = pos(pen);
      const right = x + w * scale + bold;
      if (x < reach - OVERLAP) overlap = true;
      reach = Math.max(reach, right);
      const top = BASELINE - g.asc;
      parts.push({ g, key: it.key, x, top, scale, w, h: c.h, tint: it.tint, bold: !!bold });
      box.left = Math.min(box.left, x);
      box.right = Math.max(box.right, right);
      box.top = Math.min(box.top, top);
      box.bottom = Math.max(box.bottom, top + g.h);
      mcLeft = Math.min(mcLeft, pen);
      mcRight = Math.max(mcRight, pen + w * scale + bold);
    }
    pen += adv;
  }
  return unknown ? undefined : { parts, end: pos(pen), ...box, overlap, mc: { left: mcLeft, right: mcRight, end: pen } };
}

/**
 * 숨기는 긴 꽉 찬 띠의 자리 가운데 줄에서 뺄 곳 (3.9.4, 엔진 GlyphRuns.cuts 와 같음): [items](sequence 의 이어진 글자들)를 마인크래프트처럼 놓았을 때 띠가 차지하는 범위에서
 * 다른 것이 쓰는 곳 — 그린 그림·앞으로 옮기는 빈칸(띄어쓰기)이 지나가는 곳, 이어진 곳의 시작(0) 앞(앞의 글이 쓴다), 끝 펜 뒤(뒤의 글이 쓴다) — 을 뺀 나머지.
 * 그 위에 겹쳐 쓴 배경 띠는 그대로 두고, 아무것도 쓰지 않는 칭호 배지는 통째로 빠져 뒤의 것이 그만큼 왼쪽으로 온다 (뒤로 당겨 그 자리로 돌아온 그림도 같이 — 그림끼리의 자리는 그대로).
 * 돌려주는 것 = {at: 마인크래프트 자리 → 뺀 만큼 왼쪽으로 옮긴 자리 (뺄 곳이 없으면 null), pens: 글자마다 그 앞의 펜 자리}.
 * 크기를 모르는 그림은 없는 것으로 친다 (그 묶음은 어차피 다 올 때까지 안 그린다 — 오면 다시 정함)
 */
export function hiddenCuts(items, set, cellOf) {
  let pen = 0;
  const pens = new Array(items.length);
  const bars = [];
  const used = [];
  for (let k = 0; k < items.length; k++) {
    const it = items[k];
    pens[k] = pen;
    const bold = it.bold ? 1 : 0;
    const g = it.part === 0 ? textGlyph(set, it.font, it.cp) : glyphOf(set, it.font, it.cp);
    let adv;
    let bar = false;
    if (!g) {
      const a = advanceOf(set, it.font, it.cp);
      if (a === undefined) continue;
      adv = a + bold;
    } else {
      const c = cellOf(g);
      if (c === undefined) continue;
      const w = c ? c.w : 0;
      adv = Math.trunc(0.5 + w * (g.h / Math.max(1, c ? c.h : 1))) + 1 + bold;
      bar = !!(c && c.solid && g.h > 0 && w > 0);
    }
    if (bar) bars.push([pen, pen + adv]);
    else if (adv > 0) used.push([pen, pen + adv]);
    pen += adv;
  }
  if (!bars.length) return { at: null, pens };
  used.push([-Infinity, 0], [pen, Infinity]);
  return { at: shiftLeft(subtractRanges(mergeRanges(bars), mergeRanges(used))), pens };
}

/** 범위들 [a, b) 를 시작 순서로 놓고 겹치거나 맞닿은 것을 합친다 */
function mergeRanges(list) {
  list.sort((p, q) => p[0] - q[0]);
  const out = [];
  for (const [a, b] of list) {
    const last = out[out.length - 1];
    if (last && a <= last[1]) { if (b > last[1]) last[1] = b; } else out.push([a, b]);
  }
  return out;
}

/** 차례로 놓인 범위들 [from] 에서 [minus] 가 덮는 곳을 뺀다 (둘 다 [mergeRanges] 결과) */
function subtractRanges(from, minus) {
  const out = [];
  let j = 0;
  for (const [a, b] of from) {
    while (j < minus.length && minus[j][1] <= a) j++;
    let s = a;
    for (let k = j; s < b; k++) {
      if (k >= minus.length || minus[k][0] >= b) { out.push([s, b]); break; }
      if (minus[k][0] > s) out.push([s, minus[k][0]]);
      s = Math.max(s, minus[k][1]);
    }
  }
  return out;
}

/** 뺄 범위들(차례대로, 겹치지 않음) → 자리 v 를 그 앞에서 뺀 만큼 왼쪽으로 (범위 안이면 그 시작으로). 뺄 곳이 없으면 null */
function shiftLeft(cut) {
  if (!cut.length) return null;
  const before = [];
  let total = 0;
  for (const [a, b] of cut) { before.push(total); total += b - a; }
  return (v) => {
    let lo = 0;
    let hi = cut.length; // 끝이 v 보다 뒤인 첫 범위
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      if (cut[mid][1] > v) hi = mid; else lo = mid + 1;
    }
    if (lo === cut.length) return v - total;
    return v - before[lo] - (cut[lo][0] < v ? v - cut[lo][0] : 0);
  };
}

/**
 * 한 줄에서 겹쳐 그려야 하는 묶음: 그림 글자·빈칸 글자가 이어진 곳(글자 부분은 팩이 그림으로 바꾼 글자만)을 [layoutRun] 으로 놓아 보고,
 * 그림끼리 겹치면(점 하나씩 찍고 뒤로 당겨 줄을 바꿔 그리는 픽셀 그림 — 도스온라인 26.4 칭호 앞 그림) 한 장으로 합쳐 그린다.
 * 끝이 그린 범위보다 한참 왼쪽인 묶음(배경 띠 — 그 위에 글자를 쓴다)과 겹치지 않는 묶음, 한도([MAX_RUN_PARTS]·[MAX_RUN_WORK])를 넘는 묶음은 예전처럼 하나씩 그린다 ([backgroundMarks] 가 배경을 뺀다).
 * 크기를 아직 모르는 그림이 있는 묶음은 다 올 때까지 그리지 않는다. 누르는 동작·설명이 다른 그림 글자 사이에서는 묶음을 나눈다 — 합친 그림은 묶음의 첫 그림 글자 자리에 들어가
 * 그 조각의 동작으로 눌린다 (그림 버튼 [수락] [거절]). 빈칸 글자는 나누지 않는다: 사이의 빈칸(뒤로 당기기 포함)은 뒤 묶음의 앞에, 끝의 빈칸은 마지막 묶음에 붙여
 * 펜이 게임처럼 이어지게 한다 (3.9.2 는 동작이 다른 빈칸만 모인 곳을 그리지 않아 그 이동을 잃었다).
 * 돌려주는 것 = {covered: Set(이 묶음들의 "조각:부분:위치"), runs: Map(묶음 첫 그림 글자의 위치 → layoutRun 결과, 아직 모르면 null)}
 */
export function planRuns(spans, set, cellOf) {
  const covered = new Set();
  const runs = new Map();
  if (!set) return { covered, runs };
  const seq = sequence(spans);
  const joins = (it) => it.part === 1 || !!textGlyph(set, it.font, it.cp);
  const drawn = (it) => !!(it.part === 0 ? textGlyph(set, it.font, it.cp) : glyphOf(set, it.font, it.cp));
  const add = (run, first, place) => {
    if (run.length < 2) return;
    const lay = layoutRun(run, set, cellOf, place);
    // 배경 띠(끝이 그린 범위보다 한참 왼쪽 — 뒤의 글이 그 위에 겹쳐 씀)인지는 숨긴 띠의 자리를 빼기 전의 자리로 본다: 빼고 나면 그린 폭만 줄어서
    // [그림 · 숨긴 칭호 · 글을 겹쳐 쓰는 배지] 가 배경으로 보여 하나씩 그려지고 그림이 다시 깨진다 (3.9.4 마지막 검토)
    if (lay !== undefined && (!lay.overlap || lay.mc.right - lay.mc.end > Math.max(2, (lay.mc.right - lay.mc.left) * 0.5) ||
      lay.parts.length > MAX_RUN_PARTS || runWork(lay) > MAX_RUN_WORK || runSource(lay) > MAX_RUN_SOURCE || runArea(lay) > MAX_RUN_AREA)) return;
    for (const it of run) covered.add(it.key);
    runs.set(first.key, lay === undefined ? null : lay);
  };
  for (let i = 0; i < seq.length;) {
    if (!joins(seq[i])) { i++; continue; }
    // 이어진 곳 [i, end) 을 그림 글자의 동작이 바뀌는 곳에서 나눈다. 빈칸 글자로는 나누지 않는다 (3.9.3): 앞 묶음과 동작이 같은 빈칸은 앞 묶음에(3.9.2 와 같음),
    // 그 뒤의 빈칸은 뒤 묶음의 앞에, 줄의 그림 글자가 끝난 뒤의 빈칸은 마지막 묶음에
    let end = i;
    while (end < seq.length && joins(seq[end])) end++;
    const cuts = hiddenCuts(seq.slice(i, end), set, cellOf); // 숨기는 띠의 자리는 이어진 곳 전체로 정한다 — 묶음을 나눠도 자리가 같게
    const place = (from) => ({ at: cuts.at, origin: cuts.pens[from - i] });
    let start = i;
    let first = null;
    let last = -1; // 지금 묶음의 끝 (그림 글자 + 바로 뒤의 같은 동작 빈칸)
    let tied = true; // 마지막 그림 글자 뒤로 같은 동작의 빈칸만 왔는지
    for (let k = i; k < end; k++) {
      if (!drawn(seq[k])) {
        if (first && tied && seq[k].act === first.act) last = k;
        else tied = false;
        continue;
      }
      if (first && seq[k].act !== first.act) {
        add(seq.slice(start, last + 1), first, place(start));
        start = last + 1;
        first = null;
      }
      if (!first) first = seq[k];
      last = k;
      tied = true;
    }
    if (first) add(seq.slice(start, end), first, place(start));
    i = end;
  }
  return { covered, runs };
}

/** 마인크래프트 한 칸의 높이 (글자 크기 배수): 보통 글자 높이 8 = 0.95em ([heightEm] 과 같음) */
export const UNIT_EM = 0.95 / 8;
/** 합친 그림의 높이·위아래 자리의 한도 (글자 크기 배수, [heightEm] 의 최대와 같음) */
export const MAX_RUN_EM = 2.5;

/**
 * 합친 그림([composeRun] 의 범위 [box])을 줄에 놓는 자리 (em): unit 마인크래프트 한 칸, height 그림 높이(2.5em 까지 — 넘으면 한 칸을 줄임),
 * left 왼쪽 여백(그린 범위의 시작 — 뒤로 당긴 그림이면 음수), right 오른쪽 여백(펜 끝 [end] − 그린 범위의 끝 — 차지하는 폭은 펜 끝까지),
 * drop 그림 아래 끝이 글자 기준선보다 아래로 내려간 만큼 (y 8 = 기준선). 위아래 2.5em 까지 — ascent 가 엉뚱한 그림이 줄 높이를 수천 em 으로 늘리지 않게.
 * 엔진 GlyphRuns.placement 와 같음
 */
export function runPlacement(box, end) {
  const unit = Math.min(UNIT_EM, MAX_RUN_EM / (box.bottom - box.top));
  const drop = Math.max(-MAX_RUN_EM, Math.min(MAX_RUN_EM, (box.bottom - 8) * unit));
  return { unit, height: (box.bottom - box.top) * unit, left: box.left * unit, right: (end - box.right) * unit, drop };
}

/**
 * [layoutRun] 의 그림들을 한 장에 합친다: 화소는 가까운 것 하나(픽셀 그림 그대로), 나중 그림이 위에 (투명도대로 섞음 — 바닐라와 같음).
 * [pixelsOf](part) = 그 그림의 물들인 화소 (자른 폭 w × 칸 높이 h, RGBA) 또는 null(빼고 그림).
 * k = 마인크래프트 한 칸에 넣는 화소 수: 가장 촘촘한 그림의 화소가 뭉개지지 않게 1~8, 합친 그림이 [maxPixels] 를, 일(넓이 합계 × k²)이 [MAX_RUN_WORK] 를 넘지 않게.
 * 그린 것이 없으면 null. 돌려주는 것 = {w, h, rgba, left, right, top, bottom} — 투명한 가장자리를 잘라 낸 범위 (마인크래프트 단위)
 */
export function composeRun(lay, pixelsOf, maxPixels = 1024 * 1024) {
  if (!lay || !lay.parts.length) return null;
  let k = 1;
  for (const p of lay.parts) k = Math.max(k, Math.ceil(1 / p.scale - 1e-6));
  k = Math.min(8, k);
  const cells = (a, b) => Math.max(0, Math.ceil((b - a) * k - 1e-6));
  const work = runWork(lay);
  while (k > 1 && (cells(lay.left, lay.right) * cells(lay.top, lay.bottom) > maxPixels || work * k * k > MAX_RUN_WORK)) k--;
  const W = cells(lay.left, lay.right);
  const H = cells(lay.top, lay.bottom);
  if (!W || !H || W * H > maxPixels) return null;
  const out = new Uint8ClampedArray(W * H * 4);
  for (const p of lay.parts) {
    const src = pixelsOf(p);
    if (!src) continue;
    for (const shift of p.bold ? [0, 1] : [0]) {
      const x0 = Math.round((p.x + shift - lay.left) * k);
      const x1 = Math.round((p.x + shift + p.w * p.scale - lay.left) * k);
      const y0 = Math.round((p.top - lay.top) * k);
      const y1 = Math.round((p.top + p.h * p.scale - lay.top) * k);
      if (x1 <= x0 || y1 <= y0) continue;
      for (let y = Math.max(0, y0); y < Math.min(H, y1); y++) {
        const sy = Math.min(p.h - 1, Math.floor(((y - y0 + 0.5) * p.h) / (y1 - y0)));
        for (let x = Math.max(0, x0); x < Math.min(W, x1); x++) {
          const sx = Math.min(p.w - 1, Math.floor(((x - x0 + 0.5) * p.w) / (x1 - x0)));
          const s = (sy * p.w + sx) * 4;
          const sa = src[s + 3];
          if (!sa) continue;
          const d = (y * W + x) * 4;
          const da = out[d + 3];
          if (sa === 255 || !da) {
            out[d] = src[s]; out[d + 1] = src[s + 1]; out[d + 2] = src[s + 2]; out[d + 3] = sa;
            continue;
          }
          const a = sa / 255;
          const b = (da / 255) * (1 - a);
          const o = a + b;
          for (let c = 0; c < 3; c++) out[d + c] = (src[s + c] * a + out[d + c] * b) / o;
          out[d + 3] = o * 255;
        }
      }
    }
  }
  // 투명한 가장자리를 잘라 낸다 (칸 높이 16 에 점 한 줄뿐인 그림도 많다 — 줄 높이를 괜히 키우지 않게)
  let cx0 = W, cy0 = H, cx1 = -1, cy1 = -1;
  for (let y = 0; y < H; y++) for (let x = 0; x < W; x++) {
    if (!out[(y * W + x) * 4 + 3]) continue;
    if (x < cx0) cx0 = x;
    if (x > cx1) cx1 = x;
    if (y < cy0) cy0 = y;
    if (y > cy1) cy1 = y;
  }
  if (cx1 < 0) return null;
  const w = cx1 - cx0 + 1;
  const h = cy1 - cy0 + 1;
  const rgba = new Uint8ClampedArray(w * h * 4);
  for (let y = 0; y < h; y++) rgba.set(out.subarray(((cy0 + y) * W + cx0) * 4, ((cy0 + y) * W + cx0 + w) * 4), y * w * 4);
  return { w, h, rgba, left: lay.left + cx0 / k, right: lay.left + (cx1 + 1) / k, top: lay.top + cy0 / k, bottom: lay.top + (cy1 + 1) / k };
}

const hex = (n, digits) => n.toString(16).toUpperCase().padStart(digits, '0');
/** 코틀린 "%.0f" 처럼 (반올림은 0 에서 먼 쪽) */
const whole = (x) => (x < 0 ? '-' : '') + Math.round(Math.abs(x));
/** 코틀린 "%+.0f" 처럼 */
const signed = (x) => (x < 0 ? '-' : '+') + Math.round(Math.abs(x));

/** 진단 글의 글자 줄 한도 (넘으면 "… N개 더") — 점을 하나씩 찍어 그리는 그림은 한 줄에 수백 글자다 (예전 81줄에서는 뒤쪽 배지가 잘렸다) */
const DESCRIBE_MAX = 2000;
/** 진단 글 끝의 줄 데이터 한도 (글자) */
const DESCRIBE_DATA_MAX = 100000;

/**
 * 진단 글 (앱 Glyphs.describe): 한 줄이 어떤 그림 글자·빈칸 글자로 이뤄졌는지. 줄 메뉴의 "그림 글자 정보" 창.
 * [t](한국어, 영어) = 화면 언어의 글. "단색 띠" 표시는 옮기지 않았다 (앱에서도 진단 창에만 있는 추정).
 * 한 장으로 합쳐 그리는 묶음([planRuns])의 그림에는 "겹쳐 그림" (3.9.2)
 */
export function describe(spans, set, cellOf, t) {
  if (!set) return t('이 서버의 리소스팩 그림 글자를 아직 불러오지 않았습니다', "Resource pack glyphs for this server aren't loaded yet");
  const skip = backgroundMarks(spans, set, cellOf);
  const stacked = planRuns(spans, set, (g) => cellOf(g) || null).covered;
  const out = [];
  let more = 0;
  const add = (line) => { if (out.length < DESCRIBE_MAX) out.push(line); else more++; };
  (spans || []).forEach((sp, si) => {
    const color = sp.c != null ? '#' + hex(sp.c, 6) : '-';
    const font = sp.f || DEFAULT_FONT;
    const one = (part, off, cp) => {
      if (out.length >= DESCRIBE_MAX) { if (glyphOf(set, sp.f, cp) || advanceOf(set, sp.f, cp) !== undefined || isPrivateUse(cp)) more++; return; }
      const g = glyphOf(set, sp.f, cp);
      const adv = advanceOf(set, sp.f, cp);
      const neg = negativeAdvance(set, sp.f, cp, cellOf);
      let what;
      if (neg != null) {
        what = t(`뒤로 빈칸 ${whole(neg)}`, `back-space ${whole(neg)}`) + (g ? ` (h${g.h})` : '');
      } else if (g) {
        const c = cellOf(g);
        const size = c ? `${c.w}×${c.h}` : t('그림 못 읽음', 'unreadable');
        const flags = [];
        if (stacked.has(`${si}:${part}:${off}`)) flags.push(t('겹쳐 그림', 'stacked'));
        else if (skip.has(`${si}:${part}:${off}`)) flags.push(t('배경(뒤 빈칸)', 'background(space)'));
        if (c && c.w > c.h * 5 && c.solid) flags.push(t('긴 띠', 'long bar'));
        what = t(`그림 ${size} h${g.h}`, `image ${size} h${g.h}`) + (flags.length ? ` [${flags.join(', ')}]` : '');
      } else if (adv !== undefined) {
        what = t(`빈칸 ${signed(adv)}`, `space ${signed(adv)}`);
      } else if (isPrivateUse(cp)) {
        what = t('팩에 없음', 'not in pack');
      } else {
        return;
      }
      add(`#${si} U+${hex(cp, 4)} ${font} ${color} → ${what}`);
    };
    for (const [part, s] of [[0, sp.t || ''], [1, sp.g || '']]) {
      for (let i = 0; i < s.length;) {
        const cp = s.codePointAt(i);
        one(part, i, cp);
        i += cp > 0xffff ? 2 : 1;
      }
    }
    if (sp.t && sp.t.trim()) add(`#${si} "${sp.t.slice(0, 16)}" ${color}`);
  });
  if (!out.length) return t('이 줄에는 그림 글자가 없습니다', 'No glyphs in this line');
  if (more) out.push(t(`… ${more}개 더`, `… ${more} more`));
  // 줄 데이터: 받은 조각 그대로 (서버 → 화면 모양) — 복사해 보내면 같은 팩으로 똑같이 다시 만들어 볼 수 있다
  const data = JSON.stringify(spans || []);
  out.push(t('줄 데이터: ', 'Line data: ') + (data.length > DESCRIBE_DATA_MAX ? data.slice(0, DESCRIBE_DATA_MAX) + '…' : data));
  return out.join('\n');
}
