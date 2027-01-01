// 서버 창(1.21.6+ 다이얼로그)을 게임이 놓는 자리 그대로 (3.16.0) — 순수 함수만. 그리기·누르기는 window.js.
// core 의 WindowLayout.kt(놓기)·WindowFont.kt(글자)·Wire.kt(소식) 와 같은 규칙이다: 한쪽을 고치면 다른 쪽도 (tools/test-server/cloud/window-test.mjs 가 견줌).
// 창 = Wire.window 의 JSON 그대로. 자리의 단위는 칸(마인크래프트 화소), 더하기는 게임처럼 float (f32).
import { DEFAULT_FONT } from './glyphrules.js';

const f32 = Math.fround;
const LINE = 9, PAD = 4, GAP = 10, MAX_WIDTH = 1024;
const MAX_SIZE = 1024; // 이것보다 길면 그리지 않고(목록으로), 가운데에서 이 반보다 먼 것은 버린다
const MAX_AREA = 40 * 1024 * 1024; // 그릴 넓이의 합 (칸). 큰 그림을 수없이 겹친 창에 화면이 멎지 않게 — 실제 창은 30만쯤
const VANILLA = new Set(['minecraft:uniform', 'minecraft:alt', 'minecraft:illageralt']); // 팩에 없어도 바닐라에 있는 글꼴. 우리는 그 모양을 모른다
const NO_FONTS = { fonts: new Map(), spaces: new Map(), plain: new Set(), holes: new Set() };

// ------------------------------------------------------------ 소식

const isLine = (l, styles) => Array.isArray(l) && l.every((p) => Array.isArray(p) && typeof p[0] === 'string' && !!styles[p[1]]);

/** 소식에 실려 온 창: 통째이거나 [prev] 에 이어지는 조각({id, rev, from, lines: {줄 번호: 줄}}, 번호는 본문들을 이어서 셈). 닫혔거나 이어지지 않거나 이상하면 null */
export function readWindow(prev, e) {
  if (!e || typeof e !== 'object') return null;
  if (!('from' in e)) {
    const { styles, hovers, body, buttons } = e;
    if (![styles, hovers, body, buttons].every(Array.isArray)) return null;
    const lines = [...body.map((b) => b.lines), ...hovers];
    return styles.every((s) => s.h === undefined || hovers[s.h]) && lines.every((ls) => Array.isArray(ls) && ls.every((l) => isLine(l, styles))) ? e : null;
  }
  if (!prev || e.id !== prev.id || e.from !== prev.rev) return null;
  const lines = prev.body.flatMap((b) => b.lines);
  for (const [k, l] of Object.entries(e.lines)) {
    if (!(k in lines) || !isLine(l, prev.styles)) return null;
    lines[k] = l;
  }
  let n = 0;
  return { ...prev, rev: e.rev, body: prev.body.map((b) => ({ ...b, lines: lines.slice(n, (n += b.lines.length)) })) };
}

// ------------------------------------------------------------ 보통 글자 (WindowFont)

const make = (rows, w, sx, sy, dx, advance, bold, device = false) => ({ rows, w, sx, sy, dx, advance, bold, device });
/** 게임의 기본 글꼴에도 없는 글자: 5×8 테두리 */
const MISSING = make([31, 17, 17, 17, 17, 17, 17, 31], 5, 1, 1, 0, 6, 1);
const isHan = (cp) => (cp >= 0x3400 && cp <= 0x4DBF) || (cp >= 0x4E00 && cp <= 0x9FFF) || (cp >= 0xF900 && cp <= 0xFAFF);

/** 글꼴 자료(windowfont.json 과 unifont.bin 을 푼 것)로 글자를 찾는 것. letter(cp): 게임에 없는 글자면 [MISSING], 우리에게만 없는 글자면 null */
export function makeFont(table, data) {
  const chars = (o, value) => new Map(Object.entries(o).map(([ch, v]) => [ch.codePointAt(0), value(v)]));
  const spaces = chars(table.space, Number);
  const pixel = chars(table.pixel, (v) => v);
  const widths = new Map();
  for (const [a, s] of Object.entries(table.widths)) for (const ch of s) widths.set(ch.codePointAt(0), Number(a));
  const blocks = []; // {from, count, w, at}
  for (let i = 4; i < data.length;) { // 앞의 넷은 "JWF1"
    const b = { from: data[i] | (data[i + 1] << 8) | (data[i + 2] << 16), count: data[i + 4] | (data[i + 5] << 8), w: data[i + 6], at: i + 7 };
    blocks.push(b);
    i = b.at + b.count * b.w * 2;
  }

  function unifont(cp) {
    const b = blocks.find((x) => cp >= x.from && cp < x.from + x.count);
    if (!b) return null;
    const n = b.w / 8;
    const at = b.at + (cp - b.from) * n * 16;
    return [Array.from({ length: 16 }, (_, y) => { let v = 0; for (let k = 0; k < n; k++) v = (v << 8) | data[at + y * n + k]; return v; }), b.w];
  }

  /** 칠한 점이 있는 세로줄만 남긴다 ([range] 가 정해 둔 범위면 그대로). 칠한 점이 없으면 원래 폭 */
  function trim([rows, w], range) {
    const all = rows.reduce((a, r) => a | r, 0);
    const left = range ? range[2] : all ? w - (32 - Math.clz32(all)) : 0;
    const right = range ? range[3] : all ? w - 1 - (31 - Math.clz32(all & -all)) : w - 1;
    const nw = right - left + 1;
    return [rows.map((v) => Math.floor((v * 65536) / 2 ** (16 + w - 1 - right)) % 2 ** nw), nw];
  }

  function build(cp) {
    if (spaces.has(cp)) return make([], 0, 1, 1, 0, spaces.get(cp), 1);
    const fixed = widths.get(cp);
    if (pixel.has(cp)) return make(pixel.get(cp), fixed - 1, 1, 1, 0, fixed, 1);
    const bits = unifont(cp);
    if (fixed !== undefined) {
      // 게임의 글꼴 그림에 있는 글자: Unifont 의 모양을 그 폭 안에 (좁으면 가운데, 넓으면 눌러서)
      const [rows, w] = bits ? trim(bits, null) : [[], 0];
      const room = fixed - 1;
      return w * 0.5 <= room ? make(rows, w, 0.5, 0.5, Math.floor(room - w * 0.5) / 2, fixed, 1) : make(rows, w, f32(room / w), 0.5, 0, fixed, 1);
    }
    if (isHan(cp)) return make([], 0, 0.5, 0.5, 0, 9, 0.5, true);
    if (!bits) return cp < 0x10000 ? MISSING : null;
    const [rows, w] = trim(bits, table.ranges.find((r) => cp >= r[0] && cp <= r[1]));
    return make(rows, w, 0.5, 0.5, 0, Math.floor(w / 2) + 1, 0.5);
  }

  const made = new Map();
  return { letter: (cp) => { if (!made.has(cp)) made.set(cp, build(cp)); return made.get(cp); } };
}

// ------------------------------------------------------------ 놓기 (WindowLayout)

const UNKNOWN = Symbol('unknown'); // 폭을 모르는 글자가 있다

/** 글자를 놓는 자리. [measure](그림 글자) → {w, h, trim} 칸의 크기와 오른쪽의 투명한 세로줄을 뺀 폭, 아직 못 받았으면 null */
function placer(styles, set, font, measure) {
  const fonts = set || NO_FONTS;
  const forms = new Map();
  const pending = new Set(), marks = [], hits = [];

  function find(name, cp) {
    const space = fonts.spaces.get(name)?.get(cp);
    if (space !== undefined) return { advance: f32(space), step: 1 };
    const g = fonts.fonts.get(name)?.get(cp);
    if (g) {
      const cell = measure(g);
      if (!cell) pending.add(g);
      const scale = f32(g.h / (cell ? cell.h : 1));
      return { g, cell, scale, advance: Math.trunc(0.5 + f32((cell ? cell.trim : 0) * scale)) + 1, step: 1 };
    }
    const letter = fonts.holes.has(name) || fonts.holes.has('*') ? null
      : name === DEFAULT_FONT || fonts.plain.has(name) ? font.letter(cp)
      : VANILLA.has(name) ? null : MISSING;
    if (!letter) throw UNKNOWN;
    return { letter, advance: letter.advance, step: letter.bold };
  }
  function form(name, cp) {
    let m = forms.get(name);
    if (!m) forms.set(name, (m = new Map()));
    let f = m.get(cp);
    if (!f) m.set(cp, (f = find(name, cp)));
    return f;
  }

  function items(line) {
    const out = [];
    for (const [text, n] of line) {
      const s = styles[n];
      for (const ch of text) {
        let cp = ch.codePointAt(0);
        if (cp >= 0xD800 && cp <= 0xDFFF) cp = 0xFFFD; // 짝 없는 대리 글자
        const f = form(s.f || DEFAULT_FONT, cp);
        out.push({ cp, n, s, f, advance: s.b ? f32(f.advance + f.step) : f.advance });
      }
    }
    return out;
  }

  /** [max] 칸에 맞춰 접는다: 마지막 띄어쓰기에서(그 띄어쓰기는 버림), 없으면 넘친 글자 앞에서. [more] = 뒤에 줄이 더 있음 */
  function fold(line, max, more) {
    const out = [];
    for (let from = 0; ;) {
      let width = 0, any = false, space = -1, cut = -1;
      for (let i = from; i < line.length; i++) {
        if (line[i].cp === 32) space = i;
        width = f32(width + line[i].advance);
        if (any && width > max) { cut = space >= 0 ? space : i; break; }
        if (line[i].advance !== 0) any = true;
      }
      if (cut < 0) { out.push(line.slice(from)); return out; }
      out.push(line.slice(from, cut));
      from = line[cut].cp === 32 ? cut + 1 : cut;
      if (from === line.length && !more) return out;
    }
  }

  /** 한 줄을 왼쪽 [left], 위 [top] 부터 */
  function put(line, left, top) {
    let x = left, start = left;
    const bars = [];
    line.forEach((i, n) => {
      const { s, f } = i;
      const color = s.c ?? 0xFFFFFF;
      let shadow = s.sh ?? ((0xFF << 24) | ((color >> 2) & 0x3F3F3F));
      if (shadow >>> 24 === 0) shadow = 0;
      const drop = shadow !== 0 ? f.step : 0;
      const look = { cp: i.cp, color, shadow, step: f.step, bold: !!s.b, italic: !!s.i, top };
      let y = top;
      let end = top + LINE; // 누르는 곳의 아래 (빈칸)
      if (f.g) {
        y = top + 7 - f.g.asc;
        end = y + f.g.h + drop;
        if (f.g.h > 0 && f.cell.trim > 0) marks.push({ ...look, g: f.g, x, y, w: f32(f.cell.w * f.scale), h: f.g.h, seen: f32(f.cell.trim * f.scale) });
      } else if (f.letter && (f.letter.rows.length || f.letter.device)) {
        const l = f.letter;
        const w = l.device ? 8 : f32(l.w * l.sx);
        end = top + 8 + drop;
        marks.push({ ...look, letter: l, x: f32(x + l.dx), y: top, w, h: 8, seen: w });
      }
      const press = s.p ?? -1, hover = s.h ?? -1;
      if ((press >= 0 || hover >= 0) && i.advance > 0) hits.push({ x0: x, y0: y, x1: f32(x + i.advance), y1: end, press, hover });
      // 밑줄·취소선은 같은 모양이 이어지는 동안 하나로: 첫 글자의 1칸 왼쪽부터, 글자들 다음에 그린다
      if (n === 0 || line[n - 1].n !== i.n) start = x;
      x = f32(x + i.advance);
      if ((s.u || s.s) && (n === line.length - 1 || line[n + 1].n !== i.n) && x > start) {
        const w = f32(f32(x - start) + 1);
        const bar = (by) => bars.push({ ...look, cp: 0, bold: false, italic: false, x: f32(start - 1), y: by, w, h: 1, seen: w });
        if (s.s) bar(top + 3.5);
        if (s.u) bar(top + 8);
      }
    });
    for (const b of bars) marks.push(b);
  }

  const width = (line) => Math.ceil(line.reduce((w, i) => f32(w + i.advance), 0));
  return { pending, marks, hits, items, fold, put, width };
}

const none = (why, pending = []) => ({ width: 0, height: 0, marks: [], hits: [], box: { x0: 0, y0: 0, x1: 0, y1: 0 }, why, pending });

function finish(p, width, height) {
  const half = MAX_SIZE / 2;
  const near = { x0: width / 2 - half, y0: height / 2 - half, x1: width / 2 + half, y1: height / 2 + half };
  const far = (x0, y0, x1, y1) => x1 <= near.x0 || x0 >= near.x1 || y1 <= near.y0 || y0 >= near.y1;
  const marks = p.marks.filter((m) => !far(m.x, m.y, f32(m.x + m.w), m.y + m.h));
  if (marks.reduce((a, m) => a + m.w * m.h, 0) > MAX_AREA) return none('big');
  let b = null;
  for (const m of marks) {
    const x1 = f32(m.x + m.seen), y1 = m.y + m.h;
    b = b ? { x0: Math.min(b.x0, m.x), y0: Math.min(b.y0, m.y), x1: Math.max(b.x1, x1), y1: Math.max(b.y1, y1) } : { x0: m.x, y0: m.y, x1, y1 };
  }
  b = b || { x0: 0, y0: 0, x1: width, y1: height };
  return {
    width, height, marks, hits: p.hits.filter((h) => !far(h.x0, h.y0, h.x1, h.y1)), why: null, pending: [],
    box: { x0: Math.max(b.x0, near.x0), y0: Math.max(b.y0, near.y0), x1: Math.min(b.x1, near.x1), y1: Math.min(b.y1, near.y1) },
  };
}

/** [work] 가 놓다가 모르는 글자를 만나면 "glyph" */
function guard(work) {
  try { return work(); } catch (e) { if (e === UNKNOWN) return none('glyph'); throw e; }
}

/**
 * 창의 본문을 놓는다 → {width, height, marks 그릴 것, hits 누르는 네모, box 보이는 범위, why, pending}. 왼쪽 위가 (0, 0), 나중 것이 위.
 * why = 그리지 못하는 까닭("glyph" 모르는 글자가 있음, "big" 너무 김), pending = 아직 받지 못한 그림 글자 — 둘 가운데 하나라도 있으면 그릴 것이 없다.
 * mark = {g 팩의 그림 | letter 보통 글자 | 둘 다 없으면 칠한 네모, x, y, w, h, seen(투명한 줄을 뺀 폭), color, shadow(0xAARRGGBB, 0 = 없음), step, bold, italic, top(줄의 위)}
 */
export function placeWindow(win, set, font, measure) {
  return guard(() => {
    const p = placer(win.styles, set, font, measure);
    const bodies = win.body.map((b) => {
      const w = Math.min(Math.max(b.w, 1), MAX_WIDTH);
      return [w, b.lines.flatMap((l, i) => p.fold(p.items(l), w - 2 * PAD, i < b.lines.length - 1))];
    });
    if (p.pending.size) return none(null, [...p.pending]);
    const width = Math.max(0, ...bodies.map(([w]) => w));
    const height = bodies.reduce((h, [, ls]) => h + ls.length * LINE + 2 * PAD, 0) + GAP * Math.max(bodies.length - 1, 0);
    if (height > MAX_SIZE) return none('big');
    let y = 0;
    for (const [w, lines] of bodies) {
      lines.forEach((l, i) => p.put(l, Math.trunc((width - w) / 2) + Math.trunc(w / 2) - Math.trunc(p.width(l) / 2), y + PAD + i * LINE));
      y += lines.length * LINE + 2 * PAD + GAP;
    }
    return finish(p, width, height);
  });
}

/** 설명 상자의 글: 왼쪽에 맞추고 줄 간격 10(첫 줄 다음은 12), [max] 칸에서 접는다 */
export function placeTip(lines, styles, set, font, max, measure) {
  return guard(() => {
    const p = placer(styles, set, font, measure);
    const folded = lines.flatMap((l, i) => p.fold(p.items(l), max, i < lines.length - 1));
    if (p.pending.size) return none(null, [...p.pending]);
    folded.forEach((l, i) => p.put(l, 0, i * 10 + (i > 0 ? 2 : 0)));
    return finish(p, Math.max(0, ...folded.map(p.width)), folded.length === 1 ? 8 : folded.length * 10);
  });
}

const has = (h, x, y) => x >= h.x0 && x < h.x1 && y >= h.y0 && y < h.y1;
/** 그 자리를 누르면 되는 것: 겹쳤으면 나중 것, 누를 수 없는 것은 막지 않는다 (게임과 같음) */
export const pressAt = (p, x, y) => p.hits.findLast((h) => h.press >= 0 && has(h, x, y));
export const hoverAt = (p, x, y) => p.hits.findLast((h) => h.hover >= 0 && has(h, x, y));

/** [hit] 과 누르는 것이 같고 서로 붙어 있는 네모들을 모은 범위 — 사람이 보는 단추 하나 */
export function targetOf(p, hit) {
  let b = { x0: hit.x0, y0: hit.y0, x1: hit.x1, y1: hit.y1 };
  for (let k = 0; k < 20; k++) {
    let n = b;
    for (const h of p.hits) {
      if (h.press === hit.press && h.x0 <= f32(n.x1 + 1) && h.x1 >= f32(n.x0 - 1) && h.y0 <= n.y1 + 1 && h.y1 >= n.y0 - 1) {
        n = { x0: Math.min(n.x0, h.x0), y0: Math.min(n.y0, h.y0), x1: Math.max(n.x1, h.x1), y1: Math.max(n.y1, h.y1) };
      }
    }
    if (n.x0 === b.x0 && n.y0 === b.y0 && n.x1 === b.x1 && n.y1 === b.y1) return b;
    b = n;
  }
  return b;
}

// ------------------------------------------------------------ 크기와 키우기

const MAX_SIDE = 4096; // 그림판의 한 변 (화소)
const TAP_ZOOM = 2.5, MAX_ZOOM = 6;
const MIN_TAP = 28; // 이보다 낮은 단추는 누르기 전에 먼저 키운다 (화면 px)

/**
 * 한 칸을 화면에 몇 px 로 그릴지. [w]×[h] 칸을 [roomW]×[roomH] px 에, [viewW]×[viewH] = 브라우저 창.
 * 컴퓨터: 다 들어가는 가장 큰 정수(화면 화소) — 정수로 1.4배 넘게 작아지면 꼭 맞게. 게임의 자동 화면 크기(320×240 이 들어가는 배수)보다 크게는 하지 않는다. 폰: 꼭 맞게, 3px 까지
 */
export function fitScale({ w, h, roomW, roomH, dpr, viewW, viewH, touch }) {
  const fit = Math.min(roomW / w, roomH / h);
  if (touch) return Math.min(fit, 3);
  const s = Math.min(fit * dpr, Math.max(1, Math.floor(Math.min(viewW / 320, viewH / 240) * dpr)));
  const n = Math.floor(s);
  return (n >= 1 && s / n < 1.4 ? n : s) / dpr;
}

/** 그림판에 한 칸을 몇 화소로 그릴지. [d] = 화면에 보일 한 칸의 화소. 반 칸짜리 점이 많아 짝수로 그리고 브라우저가 줄인다 (정수 배면 고르게 줄도록 그 배수로) */
export function drawScale(d, w, h) {
  const max = Math.floor(MAX_SIDE / Math.max(w, h));
  const n = Math.round(d);
  if (n >= 1 && Math.abs(d - n) < 1e-6) {
    const even = n % 2 ? 2 * n : n;
    if (even <= max) return even;
    if (n <= max) return n;
  }
  return Math.max(1, Math.min(2 * Math.ceil(d / 2), max - (max % 2)));
}

/** 보기 {z 배율, x, y 그림 왼쪽 위의 자리(px)}: 방보다 작으면 가운데, 크면 끝이 비지 않게. [pic] = 배율 1 일 때의 크기 */
export function keepInside(v, pic, room) {
  const at = (p, size, space) => (size <= space ? (space - size) / 2 : Math.min(0, Math.max(space - size, p)));
  return { z: v.z, x: at(v.x, pic.w * v.z, room.w), y: at(v.y, pic.h * v.z, room.h) };
}

/** 방의 ([px], [py]) 에 있는 점을 [z] 배로: 그 점이 손가락 아래에 그대로 있게, [center] 면 방 가운데로 */
export function zoomAt(v, z, px, py, pic, room, center) {
  const next = Math.min(Math.max(z, 1), MAX_ZOOM);
  const u = (px - v.x) / v.z, w = (py - v.y) / v.z;
  return keepInside({ z: next, x: (center ? room.w / 2 : px) - u * next, y: (center ? room.h / 2 : py) - w * next }, pic, room);
}

/** 손가락으로 누르기엔 낮은 단추인가 ([h] 칸, 한 칸 [fit] px). 한 번 키운 뒤에는 그대로 눌린다 */
export const tooSmall = (h, fit, z) => z < TAP_ZOOM && h * fit * z < MIN_TAP;
export { TAP_ZOOM };

// ------------------------------------------------------------ 무엇을 보고 눌렀나

const LOOK_MS = 350;

/**
 * 사람은 누르기 0.35초쯤 전의 그림을 보고 손을 뻗는다. 서버는 창을 1초에 두 번도 바꾸므로, 누른 순간의 그림에서 찾으면 막 밀려 온 다른 상품을 사게 된다.
 * 그래서 뜬 그림을 차례로 적어 두고(show) 그때 떠 있던 것을 돌려준다(pick) — 그것의 누르는 번호를 보내면 엔진이 지금 창에서 같은 것을 찾는다.
 * 다른 창이 떴거나 그림의 자리·크기가 바뀌었으면 비운다(clear) — 앞 그림의 어디를 보았는지 알 수 없으니 0.35초 동안은 누르지 않는다. 앱은 core 의 WindowAim
 */
export function makeAim() {
  let seen = [];
  return {
    show(pic, now) { while (seen.length > 1 && seen[1].now <= now - LOOK_MS) seen.shift(); seen.push({ pic, now }); },
    clear() { seen = []; },
    pick(now) { return seen.filter((s) => s.now <= now - LOOK_MS).pop()?.pic; },
  };
}
