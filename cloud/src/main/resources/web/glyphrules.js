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
 * 글자 하나 G = {pk: 팩 id, gen, img: 그림 번호, col, row, cols, rows, h: 높이, asc, sw·sh: 그림 가로세로}.
 * any = 모든 글꼴을 합친 표 (기본 글꼴 먼저, 그다음 다른 글꼴을 나온 차례로 비어 있을 때만) — 글꼴이 안 맞는 개인 사용 영역 글자용
 */
export function mergeTables(list) {
  const fonts = new Map();
  const spaces = new Map();
  for (const item of list || []) {
    const table = item && item.table;
    if (!table || typeof table !== 'object') continue;
    const images = Array.isArray(table.images) ? table.images : [];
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
      }
    }
    for (const [font, rows] of Object.entries(table.spaces || {})) {
      if (!Array.isArray(rows)) continue;
      let m = spaces.get(font);
      if (!m) spaces.set(font, (m = new Map()));
      for (const r of rows) {
        if (Array.isArray(r) && isInt(r[0]) && typeof r[1] === 'number' && Number.isFinite(r[1])) m.set(r[0], r[1]);
      }
    }
  }
  const any = new Map();
  const def = fonts.get(DEFAULT_FONT);
  if (def) for (const [cp, g] of def) any.set(cp, g);
  for (const [font, m] of fonts) if (font !== DEFAULT_FONT) for (const [cp, g] of m) if (!any.has(cp)) any.set(cp, g);
  return { fonts, spaces, any };
}

/** 그 글자의 그림 (지정 글꼴에 없으면 개인 사용 영역 글자는 다른 글꼴에서 — 서버가 글꼴 지정을 빼먹는 경우) */
export function glyphOf(set, font, cp) {
  if (!set) return undefined;
  const g = set.fonts.get(font || DEFAULT_FONT)?.get(cp);
  if (g) return g;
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

/** 조각들의 글자를 차례대로: {key: "조각:부분(0 = t, 1 = g):UTF-16 위치", font, cp} */
function sequence(spans) {
  const seq = [];
  (spans || []).forEach((sp, si) => {
    for (const [part, s] of [[0, sp.t || ''], [1, sp.g || '']]) {
      for (let i = 0; i < s.length;) {
        const cp = s.codePointAt(i);
        seq.push({ key: `${si}:${part}:${i}`, font: sp.f, cp });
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

const hex = (n, digits) => n.toString(16).toUpperCase().padStart(digits, '0');
/** 코틀린 "%.0f" 처럼 (반올림은 0 에서 먼 쪽) */
const whole = (x) => (x < 0 ? '-' : '') + Math.round(Math.abs(x));
/** 코틀린 "%+.0f" 처럼 */
const signed = (x) => (x < 0 ? '-' : '+') + Math.round(Math.abs(x));

/**
 * 진단 글 (앱 Glyphs.describe): 한 줄이 어떤 그림 글자·빈칸 글자로 이뤄졌는지. 줄 메뉴의 "그림 글자 정보" 창.
 * [t](한국어, 영어) = 화면 언어의 글. "단색 띠" 표시는 옮기지 않았다 (앱에서도 진단 창에만 있는 추정)
 */
export function describe(spans, set, cellOf, t) {
  if (!set) return t('이 서버의 리소스팩 그림 글자를 아직 불러오지 않았습니다', "Resource pack glyphs for this server aren't loaded yet");
  const skip = backgroundMarks(spans, set, cellOf);
  const out = [];
  let n = 0;
  (spans || []).forEach((sp, si) => {
    const color = sp.c != null ? '#' + hex(sp.c, 6) : '-';
    const font = sp.f || DEFAULT_FONT;
    const one = (part, off, cp) => {
      if (n++ > 80) return;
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
        if (skip.has(`${si}:${part}:${off}`)) flags.push(t('배경(뒤 빈칸)', 'background(space)'));
        if (c && c.w > c.h * 5 && c.solid) flags.push(t('긴 띠', 'long bar'));
        what = t(`그림 ${size} h${g.h}`, `image ${size} h${g.h}`) + (flags.length ? ` [${flags.join(', ')}]` : '');
      } else if (adv !== undefined) {
        what = t(`빈칸 ${signed(adv)}`, `space ${signed(adv)}`);
      } else if (isPrivateUse(cp)) {
        what = t('팩에 없음', 'not in pack');
      } else {
        return;
      }
      out.push(`#${si} U+${hex(cp, 4)} ${font} ${color} → ${what}`);
    };
    for (const [part, s] of [[0, sp.t || ''], [1, sp.g || '']]) {
      for (let i = 0; i < s.length;) {
        const cp = s.codePointAt(i);
        one(part, i, cp);
        i += cp > 0xffff ? 2 : 1;
      }
    }
    if (sp.t && sp.t.trim() && n <= 80) out.push(`#${si} "${sp.t.slice(0, 16)}" ${color}`);
  });
  return out.length ? out.join('\n') : t('이 줄에는 그림 글자가 없습니다', 'No glyphs in this line');
}
