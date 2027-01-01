// 리소스팩 그림 글자 그리기 (3.5.0) — 앱 Glyphs.kt 를 브라우저로. 판단은 glyphrules.js(node 로 시험), 여기는 받기·자르기·물들이기·다시 그리기.
// 서버가 팩에서 읽은 표(GET pack/<id>/fonts)와 그림 파일(GET pack/<id>/img/<n>)을 내준다 — 둘 다 1년 캐시(immutable), 주소의 g = 그 팩을 받은 때(gen).
import { el, t } from './ui.js';
import { state } from './state.js';
import {
  DEFAULT_FONT, isPrivateUse, mergeTables, glyphOf, textGlyph, advanceOf, heightEm,
  trimWidth, isSolid, tintRgba, backgroundMarks, describe, fitRgba, SHARP, paleKind, inkRgba,
  planRuns, composeRun, runPlacement,
} from './glyphrules.js';

/**
 * chat.js·session.js 가 채운다: keep = 칸 안의 내용을 바꾸는 동안 채팅의 읽던 자리를 지키는 감싸개, changed = 고른 서버의 겹친 표가 바뀜,
 * ink = 밝은 화면에서 이 색의 흰 글자 그림을 그릴 색 (보통 글자와 같은 색), 어둡게면 null
 */
export const glyphHooks = { keep: (fn) => fn(), changed: () => {}, ink: () => null };

const SHEET_BYTES = 64 * 1024 * 1024; // 풀어 둔 그림 합계 (앱과 같음)
const MADE_BYTES = 24 * 1024 * 1024; // 만든 글자 합계 (앱과 같음)
const MAX_CELL_PIXELS = 2048 * 2048; // 칸이 이보다 크면 그리지 않는다 (앱과 같음)
const MAX_FIT_PIXELS = 1024 * 1024; // 화면 크기로 맞춘 그림이 이보다 크면 원본을 그대로 쓴다 (악의적인 아주 긴 칸)
const LOADS = 4; // 동시에 받는 그림 파일
const RETRY_MS = 60_000; // 받지 못한 그림 파일을 다시 받아 보기까지
const LONG_BAR = 5; // 가로가 세로의 이 배보다 길고 꽉 찬 그림은 배경 띠 (앱 BACKGROUND_ASPECT)
const DIAG_MAX = 64; // 상태 칸에 모아 두는 이름 수
const PENDING = Symbol('pending'); // 그림 파일을 받는 중
const BUSY_MS = 500, BUSY_TRIES = 20; // 한꺼번에 받는 것이 많아 거절된(429) 그림 파일을 다시 받기까지, 몇 번까지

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
  const entry = { key, want, set: cur ? cur.set : null, partial: false, done: false };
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
    entry.done = true;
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

/** 서버의 팩 표: 'none' 쓸 팩이 없음, 'wait' 받는 중, 'bad' 받지 못한 표가 있음, 'ready' (서버 창 — 빠진 표가 있는 채로 그리면 자리가 밀린다) */
export function tableState(sid) {
  const e = sets.get(sid);
  if (!e || !e.want.length) return 'none';
  return !e.done ? 'wait' : e.partial ? 'bad' : 'ready';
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
  let again = 0;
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
  } catch (_) {
    // 받지 못했거나 풀지 못한 그림. <img> 는 까닭을 알려 주지 않아서 한 번 물어본다: 붐벼서 거절됐거나 이제는 받아지면 곧 다시 (받아지는데 못 푸는 그림은 몇 번만)
    again = await fetch(s.url, { credentials: 'same-origin' }).then((r) => (r.status === 429 ? 1 : r.ok ? BUSY_TRIES / 4 : 0), () => 0);
  }
  if (again && (s.tries = (s.tries || 0) + again) < BUSY_TRIES) {
    s.state = 'queued';
    setTimeout(() => { loadQueue.push(s); pump(); }, BUSY_MS);
    return;
  }
  s.tries = 0;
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
/**
 * 'pk:gen:img|열|행|색|밝기' → {key, w, h, rgba: 자르고 물들인 원본 화소, pale: 테두리가 필요한지, urls: Map('가로x세로' 또는 원본이면 '' → data URL), bytes}
 * (Map 차례 = 오래 안 쓴 것부터). 화면에 있는 그림은 [drawn] 이 들고 있어서, 여기서 내려가도 크기를 다시 맞출 수 있다
 */
const made = new Map();
let madeTotal = 0;

/** 칸이 그림의 어디인가 {x0, y0, cw, ch}. 너무 크거나 그림 밖이면 null */
function cellRect(s, g) {
  const cw = Math.floor(s.w / g.cols);
  const ch = Math.floor(s.h / g.rows);
  const x0 = g.col * cw, y0 = g.row * ch;
  return cw > 0 && ch > 0 && cw * ch <= MAX_CELL_PIXELS && x0 + cw <= s.w && y0 + ch <= s.h ? { x0, y0, cw, ch } : null;
}

/** 글자의 칸 (칸마다 한 번 잰다). 그림 파일을 받는 중이면 PENDING, 받을 수 없으면 null */
function cellInfo(g, wait) {
  const s = sheetOf(g);
  const ck = `${s.key}|${g.col}|${g.row}`;
  if (cells.has(ck)) return cells.get(ck);
  if (s.state !== 'ready') return pending(s, wait) ? PENDING : null;
  touchSheet(s);
  let info = null;
  const r = cellRect(s, g);
  if (r) {
    const w = trimWidth(s.ctx.getImageData(r.x0, r.y0, r.cw, r.ch).data, r.cw, r.ch);
    // 꽉 찬 그림인지는 긴 띠(가로 > 세로×5)에서만 쓴다
    if (w > 0) info = { w, h: r.ch, x0: r.x0, y0: r.y0, solid: w > r.ch * LONG_BAR && isSolid(s.ctx.getImageData(r.x0, r.y0, w, r.ch).data, w, r.ch) };
  }
  if (cells.size >= 8192) cells.clear();
  cells.set(ck, info);
  return info;
}

/** 서버 창이 잰 칸: 'pk:gen:img|열|행' → {key, w, h 칸의 크기, trim 오른쪽의 투명한 세로줄을 뺀 폭, x0, y0} */
const measured = new Map();

/** 그림 파일이 아직이면 받기를 부탁하고 'wait' — 오거나 실패하면 [wake]() 를 부른다. 받을 수 없으면 null, 있으면 [use](그림 파일) 의 답 */
function withSheet(g, wake, use) {
  const s = sheetOf(g);
  if (s.state !== 'ready') return pending(s, () => s.waiters.add(wake)) ? 'wait' : null;
  touchSheet(s);
  return use(s);
}

/** 서버 창(window.js)이 쓰는 칸 (한 번 재면 그림 파일을 내려도 안다). 채팅과 달리 모두 투명한 칸도 알려 준다 — 자리는 차지한다. 답은 [withSheet] 와 같다 */
export function windowCell(g, wake) {
  const key = `${sheetOf(g).key}|${g.col}|${g.row}`;
  return measured.get(key) || withSheet(g, wake, (s) => {
    const r = cellRect(s, g);
    if (!r) return null;
    const c = { key, w: r.cw, h: r.ch, trim: trimWidth(s.ctx.getImageData(r.x0, r.y0, r.cw, r.ch).data, r.cw, r.ch), x0: r.x0, y0: r.y0 };
    if (measured.size >= 8192) measured.clear();
    measured.set(key, c);
    return c;
  });
}

/** 잰 칸 [c] 의 화소 (투명한 줄은 빼고). 답은 [withSheet] 와 같다 */
export const windowPixels = (g, c, wake) => withSheet(g, wake, (s) => s.ctx.getImageData(c.x0, c.y0, c.trim, c.h).data);

/**
 * 자른 칸에 글자 색을 곱한 화소 (칸·색·밝기마다 한 번). 그림 파일을 내려 두었으면 다시 받는다 → PENDING.
 * 밝은 화면에서 묻히는 그림은 [paleKind] 로 가려 흰 글자면 보통 글자처럼 진하게 그리고, 색이 섞인 것이면 pale 을 켠다 (테두리는 style.css)
 */
function tinted(g, info, tint, wait) {
  const s = sheetOf(g);
  const ink = glyphHooks.ink(tint == null ? 0xFFFFFF : tint);
  const key = `${s.key}|${g.col}|${g.row}|${tint == null ? '' : tint}|${ink == null ? '' : 'light'}`;
  const hit = made.get(key);
  if (hit) {
    made.delete(key);
    made.set(key, hit);
    return hit;
  }
  if (s.state !== 'ready') return pending(s, wait) ? PENDING : null;
  touchSheet(s);
  const data = s.ctx.getImageData(info.x0, info.y0, info.w, info.h).data;
  const kind = ink == null ? '' : paleKind(data, info.w, info.h);
  const rgba = kind === 'letter' ? inkRgba(data, ink) : tint == null ? data : tintRgba(data, tint);
  const m = { key, w: info.w, h: info.h, rgba, pale: kind === 'pale', urls: new Map(), bytes: 0 };
  made.set(key, m);
  grow(m, info.w * info.h * 4);
  return m;
}

/** [m] 이 [bytes] 만큼 커졌다. 합계가 넘치면 오래 안 쓴 것부터 내린다 */
function grow(m, bytes) {
  m.bytes += bytes;
  if (made.get(m.key) !== m) return; // 이미 내려가 화면의 그림만 들고 있는 것
  madeTotal += bytes;
  for (const [k, v] of made) {
    if (madeTotal <= MADE_BYTES) break;
    made.delete(k);
    madeTotal -= v.bytes;
  }
}

/** 그림의 data URL (크기마다 한 번): 화면 화소 [tw]×[th] 에 맞춘 것, tw 가 0 이면 원본 그대로 */
function urlOf(m, tw, th) {
  const k = tw ? tw + 'x' + th : '';
  let url = m.urls.get(k);
  if (!url) {
    const c = document.createElement('canvas');
    c.width = tw || m.w;
    c.height = th || m.h;
    c.getContext('2d').putImageData(new ImageData(tw ? fitRgba(m.rgba, m.w, m.h, tw, th) : m.rgba, c.width, c.height), 0, 0);
    url = c.toDataURL('image/png');
    m.urls.set(k, url);
    grow(m, c.width * c.height * 4);
  }
  return url;
}

// ------------------------------------------------------------ 화면 화소에 맞추기 (3.7.0)

/** 그림 글자 <img> → {m: 물들인 화소, em: 높이(글자 크기 배수)} */
const drawn = new WeakMap();
/** 아직 크기를 안 정한 감싸개. 글자 크기는 문서에 붙은 뒤에야 안다 — 그리는 쪽이 만들고 바로 붙이므로 마이크로태스크면 붙은 뒤이고 화면에 나오기 전이다 */
let unfitted = [];

function fitSoon(wrap) {
  if (!unfitted.length) queueMicrotask(() => {
    const list = unfitted;
    unfitted = [];
    const late = list.filter((w) => !w.isConnected);
    if (late.length < list.length) glyphHooks.keep(() => fitAll(list.filter((w) => w.isConnected)));
    if (late.length) requestAnimationFrame(() => glyphHooks.keep(() => fitAll(late))); // 조금 늦게 붙는 것 — 한 번만 더
  });
  unfitted.push(wrap);
}

/** 감싸개들의 그림 글자를 지금 글자 크기·화면 배율에 맞춘다 (크기를 다 읽은 뒤에 고친다) */
function fitAll(wraps) {
  const dpr = window.devicePixelRatio || 1;
  const sizes = wraps.map((w) => parseFloat(getComputedStyle(w).fontSize) * dpr);
  wraps.forEach((w, i) => { for (const img of w.querySelectorAll('img.glyph')) fitGlyph(img, sizes[i], dpr); });
}

/** 글자 크기 [font](화면 화소)에서 원본 한 줄이 [SHARP] 화소보다 작으면 화소 수에 딱 맞는 그림, 아니면(크기를 모를 때도) 원본을 그대로 키운다 */
function fitGlyph(img, font, dpr) {
  const { m, em } = drawn.get(img);
  const px = em * font;
  const th = Math.max(1, Math.round(px));
  const tw = Math.max(1, Math.round((px * m.w) / m.h));
  const fit = px / m.h < SHARP && tw * th <= MAX_FIT_PIXELS;
  const url = fit ? urlOf(m, tw, th) : urlOf(m, 0, 0);
  if (img.src !== url) img.src = url;
  img.classList.toggle('fit', fit);
  img.style.height = fit ? th / dpr + 'px' : em + 'em';
  img.style.width = fit ? tw / dpr + 'px' : (m.w / m.h) * em + 'em';
}

/** 글자 크기나 화면 배율이 바뀜: 화면에 있는 그림 글자를 모두 다시 맞춘다. 줄 높이가 바뀌므로 읽던 자리를 지키는 감싸개(keep) 안에서 부른다 */
export function refitGlyphs() {
  fitAll([...new Set([...document.querySelectorAll('img.glyph')].map((img) => img.closest('.spans')))]);
}

/** 화면 배율이 바뀌면 (확대·다른 모니터로 옮김) */
function watchScale() {
  window.matchMedia(`(resolution: ${window.devicePixelRatio}dppx)`).addEventListener('change', () => { glyphHooks.keep(refitGlyphs); watchScale(); }, { once: true });
}
watchScale();

/**
 * 그림 글자 하나: <img class="glyph"> (그림과 크기는 문서에 붙은 뒤 [fitGlyph] 가 넣는다), 일부러 그리지 않는 것이면 true(높이 0 이하 = 빈칸 용도,
 * 빈칸 없이 오는 아주 긴 꽉 찬 띠), 지금 그릴 수 없으면 false (받는 중이면 [wait] 에 알림)
 */
function glyphNode(g, tint, wait) {
  if (g.h <= 0) return true;
  const info = cellInfo(g, wait);
  if (!info || info === PENDING) return false;
  if (info.w > info.h * LONG_BAR && info.solid) return true;
  const m = tinted(g, info, tint, wait);
  if (!m || m === PENDING) return false;
  const img = document.createElement('img');
  img.className = m.pale ? 'glyph pale' : 'glyph';
  img.alt = '';
  img.draggable = false;
  drawn.set(img, { m, em: heightEm(g.h) });
  return img;
}

/**
 * 겹쳐 그릴 칸의 물들인 화소 (칸·색마다 한 번 — [tinted] 와 달리 밝은 화면 손질 없이. 그것은 합친 그림에 한 번 한다).
 * 칸마다 보관해서 묶음의 그림 파일들이 한꺼번에 풀려 있지 않아도 된다 — 큰 그림 파일 둘이 서로를 내리며 끝없이 다시 받지 않게.
 * 받는 중이면 PENDING, 받을 수 없으면 null
 */
function rawCell(g, info, tint, wait) {
  const s = sheetOf(g);
  const key = `raw|${s.key}|${g.col}|${g.row}|${tint == null ? '' : tint}`;
  const hit = made.get(key);
  if (hit) {
    made.delete(key);
    made.set(key, hit);
    return hit.rgba;
  }
  if (s.state !== 'ready') return pending(s, wait) ? PENDING : null;
  touchSheet(s);
  const data = s.ctx.getImageData(info.x0, info.y0, info.w, info.h).data;
  const m = { key, w: info.w, h: info.h, rgba: tint == null ? data : tintRgba(data, tint), pale: false, urls: new Map(), bytes: 0 };
  made.set(key, m);
  grow(m, info.w * info.h * 4);
  return m.rgba;
}

/**
 * 겹쳐 그리는 묶음([planRuns]) 한 장 (3.9.2): <img class="glyph"> 하나. 마인크래프트 단위의 자리를 왼쪽 여백(그린 범위의 시작)·오른쪽 여백(펜이 끝나는 곳)·
 * vertical-align(마인크래프트 y 8 = 글자 기준선 — 하나씩 그리는 그림 글자와 같은 맞춤, 위아래 2.5em 까지)으로 옮긴다 ([runPlacement]).
 * 화소는 그림마다 그 조각의 글자 색을 곱해 합치고, 밝은 화면에서는 합친 그림을 [paleKind] 로 한 번 가린다.
 * 지금 그릴 수 없으면 false (받는 중이면 [wait] 에 알림 — 받을 그림 파일은 한꺼번에 부탁한다), 그릴 것이 없으면 true.
 * 받지 못한 그림 파일이 있으면 그것을 빼고 그리되 보관하지 않는다 (60초 뒤 다시 받아 볼 수 있게)
 */
function compositeNode(lay, wait) {
  const ink = glyphHooks.ink(0xFFFFFF);
  const key = `run|${ink == null ? '' : 'light'}|` + lay.parts.map((p) => `${sheetOf(p.g).key}|${p.g.col}|${p.g.row}|${p.tint == null ? '' : p.tint}|${p.x}|${p.top}|${p.scale}|${p.bold ? 1 : 0}`).join(';');
  let m = made.get(key);
  if (m) {
    made.delete(key);
    made.set(key, m);
  } else {
    const pixels = new Map();
    let waiting = false;
    let incomplete = false;
    for (const p of lay.parts) {
      const info = cellInfo(p.g, wait);
      const px = info === PENDING ? PENDING : info ? rawCell(p.g, info, p.tint, wait) : null;
      if (px === PENDING) waiting = true;
      else if (px) pixels.set(p, px);
      else if (sheetOf(p.g).state === 'broken') incomplete = true; // 받지 못한 그림은 빼고 그린다 (칸이 비어 그릴 것이 없는 그림은 원래 빠진다)
    }
    if (waiting) return false;
    const out = composeRun(lay, (p) => pixels.get(p) || null, MAX_FIT_PIXELS);
    if (!out) return true;
    const kind = ink == null ? '' : paleKind(out.rgba, out.w, out.h);
    const rgba = kind === 'letter' ? inkRgba(out.rgba, ink) : out.rgba;
    m = { key, w: out.w, h: out.h, rgba, pale: kind === 'pale', urls: new Map(), bytes: 0, box: { left: out.left, right: out.right, top: out.top, bottom: out.bottom } };
    if (!incomplete) {
      made.set(key, m);
      // 열쇠 글자도 센다 — 그림이 아주 작아도 묶음이 길면 열쇠가 수백 KB 다 (악의적인 줄)
      grow(m, out.w * out.h * 4 + key.length * 2);
    }
  }
  const pl = runPlacement(m.box, lay.end);
  const img = document.createElement('img');
  img.className = m.pale ? 'glyph pale' : 'glyph';
  img.alt = '';
  img.draggable = false;
  img.style.marginLeft = pl.left + 'em';
  img.style.marginRight = pl.right + 'em';
  img.style.verticalAlign = -pl.drop + 'em';
  drawn.set(img, { m, em: pl.height });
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

/** 그림 파일이 왔거나 실패했다: 그것을 기다리던 감싸개들만 (다음 그림에서 한 번에) 다시 그린다. 떨어져 나간 감싸개는 버린다. 함수(서버 창)면 부른다 */
function wake(s) {
  for (const w of s.waiters) if (typeof w === 'function') w(); else redraw.add(w);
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
  // 겹쳐 그리는 묶음 (3.9.2): 묶음의 글자는 하나씩 그리지 않고, 첫 글자 자리에 합친 그림 한 장
  const plan = planRuns(spans, set, (g) => { const c = cellInfo(g, wait); return c === PENDING ? undefined : c; });
  (spans || []).forEach((sp, si) => {
    const e = spanEl(sp, clickable);
    // 바닐라처럼 가공하지 않은 글자 색을 곱한다 (흰색이면 그대로)
    const tint = sp.c != null && sp.c !== 0xFFFFFF ? sp.c : null;
    const text = sp.t || '';
    let run = '';
    const flush = () => { if (run) { e.append(run); run = ''; } };
    const stack = (k) => {
      const lay = plan.runs.get(k);
      if (!lay) return; // 묶음의 첫 글자가 아니거나 아직 크기를 모름
      const node = compositeNode(lay, wait);
      if (node && node !== true) { flush(); e.append(node); }
    };
    if (text) {
      const font = set.fonts.get(sp.f || DEFAULT_FONT);
      if (!font || !font.size) run = text;
      else {
        // 기본 글꼴의 한자 등을 리소스팩이 그림으로 바꾼 경우: 그 글자만 그림으로
        for (let i = 0; i < text.length;) {
          const cp = text.codePointAt(i);
          if (plan.covered.has(`${si}:0:${i}`)) stack(`${si}:0:${i}`);
          else if (!skip.has(`${si}:0:${i}`)) {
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
      if (plan.covered.has(`${si}:1:${i}`)) {
        stack(`${si}:1:${i}`);
        if (!glyphOf(set, sp.f, cp) && advanceOf(set, sp.f, cp) === undefined) miss(sp.f, cp);
      } else if (!skip.has(`${si}:1:${i}`)) {
        const g = glyphOf(set, sp.f, cp);
        if (g) { const node = glyphNode(g, tint, wait); if (node && node !== true) e.append(node); } else if (advanceOf(set, sp.f, cp) === undefined) miss(sp.f, cp); // 빈칸 글자는 원래 그림이 없다
      }
      i += cp > 0xffff ? 2 : 1;
    }
    if (e.firstChild) wrap.append(e);
  });
  if (wrap.querySelector('img.glyph')) fitSoon(wrap);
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
