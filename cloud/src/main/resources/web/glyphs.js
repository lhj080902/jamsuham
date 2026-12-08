// 리소스팩 그림 글자 그리기 (3.5.0) — 앱 Glyphs.kt 를 브라우저로. 판단은 glyphrules.js(node 로 시험), 여기는 받기·자르기·물들이기·다시 그리기.
// 서버가 팩에서 읽은 표(GET pack/<id>/fonts)와 그림 파일(GET pack/<id>/img/<n>)을 내준다 — 둘 다 1년 캐시(immutable), 주소의 g = 그 팩을 받은 때(gen).
import { el, t } from './ui.js';
import { state } from './state.js';
import {
  DEFAULT_FONT, isPrivateUse, mergeTables, glyphOf, textGlyph, advanceOf, heightEm,
  trimWidth, isSolid, tintRgba, backgroundMarks, describe,
} from './glyphrules.js';

/** chat.js·session.js 가 채운다: keep = 칸 안의 내용을 바꾸는 동안 채팅의 읽던 자리를 지키는 감싸개, changed = 고른 서버의 겹친 표가 바뀜 */
export const glyphHooks = { keep: (fn) => fn(), changed: () => {} };

const SHEET_BYTES = 64 * 1024 * 1024; // 풀어 둔 그림 합계 (앱과 같음)
const MADE_BYTES = 24 * 1024 * 1024; // 만든 글자 합계 (앱과 같음)
const MAX_CELL_PIXELS = 2048 * 2048; // 칸이 이보다 크면 그리지 않는다 (앱과 같음)
const LOADS = 4; // 동시에 받는 그림 파일
const RETRY_MS = 60_000; // 받지 못한 그림 파일을 다시 받아 보기까지
const LONG_BAR = 5; // 가로가 세로의 이 배보다 길고 꽉 찬 그림은 배경 띠 (앱 BACKGROUND_ASPECT)
const DIAG_MAX = 64; // 상태 칸에 모아 두는 이름 수
const PENDING = Symbol('pending'); // 그림 파일을 받는 중

// ------------------------------------------------------------ 서버마다 겹친 표

/** 서버 id → {key: 겹친 팩들('id:gen')의 열쇠, want: 그 목록, set: 겹친 표 또는 null, partial: 받지 못한 표가 있음} */
const sets = new Map();
/** 'id:gen' → 표를 받는 Promise (실패한 것은 지워서 다음 소식에 다시 받는다) */
const tables = new Map();
/** 겹친 표가 바뀔 때마다 하나씩 — 바뀐 것이 없으면 다시 그리지 않는 칸(접속자·인벤토리)의 열쇠에 넣는다 */
let stamp = 0;

function table(id, gen) {
  const k = id + ':' + gen;
  let p = tables.get(k);
  if (!p) {
    p = fetch(`/api/pack/${id}/fonts?g=${gen}`, { credentials: 'same-origin' })
      .then((r) => (r.ok ? r.json() : null))
      .catch(() => null)
      .then((tb) => { if (!tb && tables.get(k) === p) tables.delete(k); return tb; });
    tables.set(k, p);
  }
  return p;
}

/** 어느 서버도 쓰지 않는 표는 버린다 */
function pruneTables() {
  const used = new Set();
  for (const e of sets.values()) for (const k of e.want) used.add(k);
  for (const k of [...tables.keys()]) if (!used.has(k)) tables.delete(k);
}

/**
 * 서버의 팩 목록(세션의 packs — 받은 차례)을 받아 ready 인 팩들의 표를 받고 겹친다. 그림 글자가 꺼져 있으면(모두 off) 표 없음.
 * 새 표가 올 때까지는 예전 표를 그대로 쓴다. 고른 서버의 표가 바뀌면 glyphHooks.changed()
 */
export function setPacks(sid, packs) {
  const ready = (packs || []).filter((p) => p && p.state === 'ready' && /^[0-9a-f]{40}$/.test(String(p.id)));
  const want = ready.map((p) => p.id + ':' + (p.gen || 0));
  const key = want.join(',');
  const cur = sets.get(sid);
  if (cur && cur.key === key && !cur.partial) return;
  const entry = { key, want, set: cur ? cur.set : null, partial: false };
  sets.set(sid, entry);
  if (!ready.length) {
    entry.set = null;
    pruneTables();
    if (cur && cur.set) { stamp++; if (sid === state.selected) glyphHooks.changed(); }
    return;
  }
  Promise.all(ready.map((p) => table(p.id, p.gen || 0))).then((list) => {
    if (sets.get(sid) !== entry) return; // 그사이 새 소식이 왔다
    entry.partial = list.some((tb) => !tb);
    entry.set = list.some(Boolean) ? mergeTables(ready.map((p, i) => ({ id: p.id, gen: p.gen || 0, table: list[i] }))) : null;
    pruneTables();
    stamp++;
    if (sid === state.selected) glyphHooks.changed();
  });
}

/** 서버의 겹친 표 또는 null */
export function glyphSetOf(sid) {
  const e = sets.get(sid);
  return (e && e.set) || null;
}

/** 겹친 표가 바뀐 횟수 (renderPlayers·renderInventory 의 "바뀐 것 없음" 열쇠에) */
export const glyphStamp = () => stamp;

// ------------------------------------------------------------ 그림 파일

/** 'pk:gen:img' → {key, url, name, state: idle|queued|loading|ready|broken, canvas, ctx, w, h, bytes, failedAt, waiters} (Map 차례 = 오래 안 쓴 것부터) */
const sheets = new Map();
let sheetTotal = 0;
const loadQueue = [];
let loading = 0;
/** 받지 못한 그림 이름 / 팩에 없는 글자 '글꼴 U+XXXX' (상태 칸) */
const broken = new Set();
const missing = new Set();

function sheetOf(g) {
  const key = `${g.pk}:${g.gen}:${g.img}`;
  let s = sheets.get(key);
  if (!s) {
    s = { key, url: `/api/pack/${g.pk}/img/${g.img}?g=${g.gen}`, name: `${g.pk.slice(0, 8)}/img/${g.img}`, state: 'idle', canvas: null, ctx: null, w: 0, h: 0, bytes: 0, failedAt: 0, waiters: new Set() };
    sheets.set(key, s);
  }
  return s;
}

function touchSheet(s) {
  sheets.delete(s.key);
  sheets.set(s.key, s);
}

/** 그림 파일이 아직이면 받기를 부탁하고 [wait] 에 알린다. 받는 중이면 true, 받을 수 없으면(실패한 지 얼마 안 됨) false */
function pending(s, wait) {
  if (s.state === 'idle' || (s.state === 'broken' && Date.now() - s.failedAt >= RETRY_MS)) {
    s.state = 'queued';
    loadQueue.push(s);
    pump();
  }
  if (s.state !== 'queued' && s.state !== 'loading') return false;
  if (wait) wait(s);
  return true;
}

function pump() {
  while (loading < LOADS && loadQueue.length) {
    const s = loadQueue.shift();
    loading++;
    s.state = 'loading';
    load(s).finally(() => { loading--; pump(); });
  }
}

async function load(s) {
  let ok = false;
  try {
    const img = new Image();
    img.src = s.url;
    await img.decode();
    const w = img.naturalWidth;
    const h = img.naturalHeight;
    if (w > 0 && h > 0 && w * h * 4 <= SHEET_BYTES) {
      const canvas = document.createElement('canvas');
      canvas.width = w;
      canvas.height = h;
      const ctx = canvas.getContext('2d', { willReadFrequently: true });
      ctx.drawImage(img, 0, 0);
      Object.assign(s, { canvas, ctx, w, h, bytes: w * h * 4, state: 'ready' });
      sheetTotal += s.bytes;
      touchSheet(s);
      evictSheets(s);
      broken.delete(s.name);
      ok = true;
    }
  } catch (_) { /* 받지 못했거나 풀지 못한 그림 */ }
  if (!ok) {
    s.state = 'broken';
    s.failedAt = Date.now();
    if (broken.size < DIAG_MAX) broken.add(s.name);
  }
  wake(s);
}

/** 풀어 둔 그림 합계가 넘치면 오래 안 쓴 것부터 내린다 (다시 필요하면 브라우저 캐시에서 받는다) */
function evictSheets(keep) {
  for (const s of sheets.values()) {
    if (sheetTotal <= SHEET_BYTES) break;
    if (s.state !== 'ready' || s === keep) continue;
    sheetTotal -= s.bytes;
    s.canvas.width = 0; // 메모리를 바로 돌려준다
    Object.assign(s, { canvas: null, ctx: null, bytes: 0, state: 'idle' });
  }
}

// ------------------------------------------------------------ 칸 자르기·물들이기

/** 'pk:gen:img|열|행' → {w: 자른 폭, h: 칸 높이, x0, y0, solid} 또는 null (그릴 것 없음 — 모두 투명·너무 큼·그림 밖) */
const cells = new Map();
/** 'pk:gen:img|열|행|색' → {url: data URL, bytes} (Map 차례 = 오래 안 쓴 것부터) */
const made = new Map();
let madeTotal = 0;

/** 글자의 칸 (칸마다 한 번 잰다). 그림 파일을 받는 중이면 PENDING, 받을 수 없으면 null */
function cellInfo(g, wait) {
  const s = sheetOf(g);
  const ck = `${s.key}|${g.col}|${g.row}`;
  if (cells.has(ck)) return cells.get(ck);
  if (s.state !== 'ready') return pending(s, wait) ? PENDING : null;
  touchSheet(s);
  let info = null;
  const cw = Math.floor(s.w / g.cols);
  const ch = Math.floor(s.h / g.rows);
  if (cw > 0 && ch > 0 && cw * ch <= MAX_CELL_PIXELS) {
    const x0 = g.col * cw;
    const y0 = g.row * ch;
    if (x0 + cw <= s.w && y0 + ch <= s.h) {
      const w = trimWidth(s.ctx.getImageData(x0, y0, cw, ch).data, cw, ch);
      // 꽉 찬 그림인지는 긴 띠(가로 > 세로×5)에서만 쓴다
      if (w > 0) info = { w, h: ch, x0, y0, solid: w > ch * LONG_BAR && isSolid(s.ctx.getImageData(x0, y0, w, ch).data, w, ch) };
    }
  }
  if (cells.size >= 8192) cells.clear();
  cells.set(ck, info);
  return info;
}

/** 자른 칸에 글자 색을 곱한 그림의 data URL (칸·색마다 한 번). 그림 파일을 내려 두었으면 다시 받는다 → PENDING */
function glyphUrl(g, info, tint, wait) {
  const s = sheetOf(g);
  const mk = `${s.key}|${g.col}|${g.row}|${tint == null ? '' : tint}`;
  const hit = made.get(mk);
  if (hit) {
    made.delete(mk);
    made.set(mk, hit);
    return hit.url;
  }
  if (s.state !== 'ready') return pending(s, wait) ? PENDING : null;
  touchSheet(s);
  const data = s.ctx.getImageData(info.x0, info.y0, info.w, info.h);
  const c = document.createElement('canvas');
  c.width = info.w;
  c.height = info.h;
  c.getContext('2d').putImageData(tint == null ? data : new ImageData(tintRgba(data.data, tint), info.w, info.h), 0, 0);
  const url = c.toDataURL('image/png');
  const bytes = info.w * info.h * 4;
  made.set(mk, { url, bytes });
  madeTotal += bytes;
  for (const [k, v] of made) {
    if (madeTotal <= MADE_BYTES) break;
    made.delete(k);
    madeTotal -= v.bytes;
  }
  return url;
}

/**
 * 그림 글자 하나: <img class="glyph"> (글자 크기 기준 높이 heightEm, 폭은 자른 칸의 비율대로), 일부러 그리지 않는 것이면 true(높이 0 이하 = 빈칸 용도,
 * 빈칸 없이 오는 아주 긴 꽉 찬 띠), 지금 그릴 수 없으면 false (받는 중이면 [wait] 에 알림)
 */
function glyphNode(g, tint, wait) {
  if (g.h <= 0) return true;
  const info = cellInfo(g, wait);
  if (!info || info === PENDING) return false;
  if (info.w > info.h * LONG_BAR && info.solid) return true;
  const url = glyphUrl(g, info, tint, wait);
  if (!url || url === PENDING) return false;
  const img = document.createElement('img');
  img.className = 'glyph';
  img.alt = '';
  img.draggable = false;
  img.src = url;
  const em = heightEm(g.h);
  img.style.height = em + 'em';
  img.style.width = (info.w / info.h) * em + 'em';
  return img;
}

function miss(font, cp) {
  if (missing.size < DIAG_MAX) missing.add(`${font || DEFAULT_FONT} U+${cp.toString(16).toUpperCase().padStart(4, '0')}`);
}

// ------------------------------------------------------------ 조각 그리기

/** 그림 파일을 기다리는 감싸개 → 다시 그릴 때 쓸 [spans, clickable, spanEl] */
const args = new WeakMap();
const redraw = new Set();
let redrawFrame = 0;

/** 그림 파일이 왔거나 실패했다: 그것을 기다리던 감싸개들만 (다음 그림에서 한 번에) 다시 그린다. 떨어져 나간 감싸개는 버린다 */
function wake(s) {
  for (const w of s.waiters) redraw.add(w);
  s.waiters.clear();
  if (redraw.size && !redrawFrame) redrawFrame = requestAnimationFrame(redrawWaiting);
}

function redrawWaiting() {
  redrawFrame = 0;
  const list = [...redraw].filter((w) => w.isConnected);
  redraw.clear();
  if (!list.length) return;
  glyphHooks.keep(() => {
    for (const w of list) {
      const a = args.get(w);
      if (!a) continue;
      w.replaceChildren();
      fill(w, a[0], a[1], a[2]);
    }
  });
}

/**
 * 글자 조각들을 [parent] 에 붙인다: <span class="spans">(display: contents) 안에 조각마다 spanEl(조각, clickable) 로 만든 칸을 두고 글자와 그림 글자를 넣는다.
 * 고른 서버의 표가 없으면 예전과 같다(글자만, 글자가 빈 조각은 건너뜀). 필요한 그림 파일이 아직 없으면 지금은 글자만 넣고(그리지 못한 개인 사용 영역 글자는 뺌)
 * 그림이 오면 이 감싸개만 다시 그린다
 */
export function drawSpans(parent, spans, clickable, spanEl) {
  const wrap = el('span', 'spans');
  fill(wrap, spans, clickable, spanEl);
  parent.append(wrap);
  return wrap;
}

function fill(wrap, spans, clickable, spanEl) {
  const set = glyphSetOf(state.selected);
  if (!set) {
    for (const sp of spans || []) {
      if (!sp.t) continue;
      const e = spanEl(sp, clickable);
      e.textContent = sp.t;
      wrap.append(e);
    }
    return;
  }
  const waits = new Set();
  const wait = (s) => waits.add(s);
  const cellOf = (g) => { const c = cellInfo(g, wait); return c === PENDING ? null : c; };
  const skip = backgroundMarks(spans, set, cellOf);
  (spans || []).forEach((sp, si) => {
    const e = spanEl(sp, clickable);
    // 바닐라처럼 가공하지 않은 글자 색을 곱한다 (흰색이면 그대로)
    const tint = sp.c != null && sp.c !== 0xFFFFFF ? sp.c : null;
    const text = sp.t || '';
    let run = '';
    const flush = () => { if (run) { e.append(run); run = ''; } };
    if (text) {
      const font = set.fonts.get(sp.f || DEFAULT_FONT);
      if (!font || !font.size) run = text;
      else {
        // 기본 글꼴의 한자 등을 리소스팩이 그림으로 바꾼 경우: 그 글자만 그림으로
        for (let i = 0; i < text.length;) {
          const cp = text.codePointAt(i);
          if (!skip.has(`${si}:0:${i}`)) {
            const g = textGlyph(set, sp.f, cp);
            const node = g ? glyphNode(g, tint, wait) : false;
            if (node === true) { /* 일부러 그리지 않는 그림 */ } else if (node) { flush(); e.append(node); } else if (!isPrivateUse(cp)) run += String.fromCodePoint(cp);
          }
          i += cp > 0xffff ? 2 : 1;
        }
      }
    }
    flush();
    const gl = sp.g || '';
    for (let i = 0; i < gl.length;) {
      const cp = gl.codePointAt(i);
      if (!skip.has(`${si}:1:${i}`)) {
        const g = glyphOf(set, sp.f, cp);
        if (g) { const node = glyphNode(g, tint, wait); if (node && node !== true) e.append(node); } else if (advanceOf(set, sp.f, cp) === undefined) miss(sp.f, cp); // 빈칸 글자는 원래 그림이 없다
      }
      i += cp > 0xffff ? 2 : 1;
    }
    if (e.firstChild) wrap.append(e);
  });
  if (waits.size) {
    args.set(wrap, [spans, clickable, spanEl]);
    for (const s of waits) s.waiters.add(wrap);
  }
}

// ------------------------------------------------------------ 진단

/** 한 줄의 그림 글자 진단 글 (줄 메뉴의 "그림 글자 정보" — 앱 Glyphs.describe) */
export function describeSpans(spans) {
  return describe(spans, glyphSetOf(state.selected), (g) => { const c = cellInfo(g, null); return c === PENDING ? null : c; }, t);
}

/** 상태 칸용: 받지 못한 그림 이름, 팩에 없는 글자 (각 64개까지) */
export function glyphDiag() {
  return { broken: [...broken], missing: [...missing] };
}
