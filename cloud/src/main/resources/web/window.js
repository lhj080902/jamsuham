// 서버 창(1.21.6+ 다이얼로그)을 게임 화면처럼 그리고 그 그림을 누르기 (3.16.0). 설계 docs/superpowers/specs/2026-12-29-ingame-windows-design.md.
// 놓는 규칙과 크기는 windowrules.js(node 로 시험), 그림 파일은 glyphs.js 가 받은 것을 함께 쓴다. 여기는 그릴 수 있는지 보기, canvas 에 그리기, 설명 상자, 누르기와 손가락.
// 메뉴 창의 제목·단추 줄과 버튼 목록은 session.js 의 openMenu 가 만든다. 누르면 나가는 값은 화면에 오지 않는다 — 창 번호·차례·누르는 번호만 돌려보낸다.
import { el, t, toast } from './ui.js';
import { api, act } from './api.js';
import { appendSpans } from './chat.js';
import { glyphSetOf, tableState, windowCell, windowPixels } from './glyphs.js';
import { makeFont, placeWindow, placeTip, pressAt, hoverAt, targetOf, fitScale, drawScale, keepInside, zoomAt, tooSmall, makeAim, TAP_ZOOM } from './windowrules.js';

/** session.js 가 채운다: 기다리던 그림·글꼴이 왔거나 다시 봐야 할 때가 됐다 */
export const windowHooks = { changed: () => {} };

const WAIT_MS = 5000; // 그림을 이만큼 기다려도 다 안 오면 버튼 목록으로 (오면 그때 그림으로)
const FONT_RETRY_MS = 30_000;
const HOLD_MS = 450, DOUBLE_MS = 300, SLOP = 8, MARK_MS = 300;
const TIP_WIDTH = 320; // 설명 상자의 글을 접는 폭 (칸)
const TILE_BYTES = 64 * 1024 * 1024; // 색을 입혀 둔 그림 칸의 합계
const TOUCH = '(hover: none), (pointer: coarse)'; // style.css 의 꽉 찬 창과 같은 조건

// ------------------------------------------------------------ 그릴 수 있나

const WHY = {
  input: () => t('글을 쓰거나 고르는 칸이 있는 창이라 버튼 목록으로 보여 드립니다', 'This window has input fields, so it is shown as a button list'),
  big: () => t('창이 너무 커서 버튼 목록으로 보여 드립니다', 'This window is too large to draw, so it is shown as a button list'),
  glyph: () => t('모양을 알 수 없는 글자가 있는 창이라 버튼 목록으로 보여 드립니다', 'This window has characters we cannot draw, so it is shown as a button list'),
  off: () => t('이 서버의 리소스팩 그림 글자를 꺼 두셔서 버튼 목록으로 보여 드립니다', 'Resource pack glyphs are off for this server, so this is shown as a button list'),
  image: () => t('창의 그림을 받지 못해 버튼 목록으로 보여 드립니다', 'The window images could not be downloaded, so this is shown as a button list'),
  slow: () => t('창의 그림을 아직 받는 중입니다. 다 받으면 그림으로 바꿔 드립니다', 'Still downloading the window images. It will switch to the picture when ready'),
};
/** 그림 대신 목록인 까닭 한 줄 */
export const windowWhy = (why) => (WHY[why] || WHY.big)();

let font = null;
let fontJob = null;
let fontFailedAt = -FONT_RETRY_MS;
/** 보통 글자의 글꼴 (창을 처음 그릴 때 한 번 받는다). 자료가 바뀌면 ?v= 를 올릴 것 — 7일 동안 저장된다 */
function loadFont() {
  if (font || fontJob || performance.now() - fontFailedAt < FONT_RETRY_MS) return;
  const get = (name) => fetch(`/${name}?v=1`).then((r) => { if (!r.ok) throw new Error(name); return r; });
  fontJob = Promise.all([get('windowfont.json').then((r) => r.json()), get('unifont.bin').then((r) => r.arrayBuffer())])
    .then(([table, data]) => { font = makeFont(table, new Uint8Array(data)); }, () => { fontFailedAt = performance.now(); })
    .then(() => { fontJob = null; windowHooks.changed(); });
}

let soon = 0;
/** 그림 파일 여럿이 한꺼번에 와도 한 번만 다시 본다 */
const changedSoon = () => { if (!soon) soon = setTimeout(() => { soon = 0; windowHooks.changed(); }, 0); };

let waiting = null; // 그림을 기다리는 창 {sid, id, until 이때까지는 받는 중이라고, why 그 뒤에 목록으로 보여 줄 까닭}

/** 서버 [sid] 의 창을 지금 어떻게 보여 줄까: {why} = 버튼 목록으로(까닭), {wait} = 그림을 받는 중, {win, set, placed} = 그림 */
export function planWindow(sid, s) {
  const plan = prepare(sid, s);
  const { id } = s.window;
  if (!plan.wait) {
    // 못 받아서 목록인 창은 다시 받아 보는 동안에도 목록 그대로 — 1분마다 '받는 중' 으로 번쩍하지 않게
    waiting = plan.why === 'image' ? { sid, id, until: 0, why: 'image' } : null;
    return plan;
  }
  if (!waiting || waiting.sid !== sid || waiting.id !== id) {
    waiting = { sid, id, until: performance.now() + WAIT_MS, why: 'slow' };
    setTimeout(() => windowHooks.changed(), WAIT_MS + 50);
  }
  return performance.now() < waiting.until ? plan : { why: waiting.why };
}

function prepare(sid, s) {
  const win = s.window;
  if (win.why) return { why: win.why };
  const has = (st) => s.packs.some((p) => p.state === st);
  if (has('off')) return { why: 'off' };
  const tables = tableState(sid);
  if (has('failed') || tables === 'bad') return { why: 'image' };
  loadFont();
  if (has('loading') || tables === 'wait' || fontJob) return { wait: true };
  if (!font) return { why: 'image' };
  const set = glyphSetOf(sid);
  let lost = false;
  const placed = placeWindow(win, set, font, (g) => {
    const c = windowCell(g, changedSoon);
    if (!c) lost = true;
    return c && c !== 'wait' ? c : null;
  });
  if (placed.why) return { why: placed.why };
  // 하나라도 못 받은 그림이 있으면 그 줄의 그림과 누르는 자리가 모두 밀린다 → 다 올 때까지 그리지 않는다
  const ready = lost ? null : placed.pending.length ? 'wait' : paintTiles(placed.marks);
  return ready === 'ok' ? { win, set, placed } : ready === 'wait' ? { wait: true } : { why: ready || 'image' };
}

// ------------------------------------------------------------ 그리기

/** 색을 입힌 그림 칸: '칸|색(ARGB)' → canvas */
const tiles = new Map();
let tileBytes = 0;
const tileKey = (g, argb) => `${windowCell(g, changedSoon).key}|${argb >>> 0}`;
const WHITE = 0xFF000000;

/** 그릴 그림 칸을 모두 만들어 둔다 → 'ok', 내려 둔 그림 파일을 다시 받는 중이면 'wait', 너무 많으면 'big', 받을 수 없으면 null */
function paintTiles(marks) {
  if (tileBytes > TILE_BYTES) { tiles.clear(); tileBytes = 0; }
  const used = new Set();
  let need = 0;
  let out = 'ok';
  for (const m of marks) {
    if (!m.g) continue;
    for (const argb of m.shadow ? [m.shadow, m.color | WHITE] : [m.color | WHITE]) {
      const key = tileKey(m.g, argb);
      if (used.has(key)) continue;
      used.add(key);
      const c = windowCell(m.g, changedSoon);
      if ((need += c.trim * c.h * 4) > TILE_BYTES) return 'big';
      if (tiles.has(key)) continue;
      const px = windowPixels(m.g, c, changedSoon);
      if (!px) return null;
      if (px === 'wait') { out = 'wait'; continue; }
      const canvas = el('canvas');
      canvas.width = c.trim;
      canvas.height = c.h;
      canvas.getContext('2d').putImageData(new ImageData(tint(px, argb), c.trim, c.h), 0, 0);
      tiles.set(key, canvas);
      tileBytes += c.trim * c.h * 4;
    }
  }
  return out;
}

/** 화소에 색을 곱한다. 게임처럼 진하기가 0.1 이 안 되는 점은 그리지 않는다 (누르는 자리로만 쓰는 거의 투명한 띠) */
function tint(px, argb) {
  const a = argb >>> 24, r = (argb >> 16) & 255, g = (argb >> 8) & 255, b = argb & 255;
  const out = new Uint8ClampedArray(px.length);
  for (let i = 0; i < px.length; i += 4) {
    const alpha = (px[i + 3] * a) / 255;
    if (alpha < 25.5) continue;
    out[i] = (px[i] * r) / 255;
    out[i + 1] = (px[i + 1] * g) / 255;
    out[i + 2] = (px[i + 2] * b) / 255;
    out[i + 3] = alpha;
  }
  return out;
}

/** 놓은 것의 [x0], [y0] 칸부터 [w]×[h] 칸을 한 칸 [n] 화소로 그린다. 글자마다 그림자 → 굵은 그림자 → 글자 → 굵은 글자 차례 */
function paint(canvas, marks, n, x0, y0, w, h) {
  const ctx = canvas.getContext('2d');
  if (canvas.width !== w * n || canvas.height !== h * n) { canvas.width = w * n; canvas.height = h * n; } else ctx.clearRect(0, 0, canvas.width, canvas.height);
  const px = (v) => Math.round(v * n);
  for (const m of marks) {
    const draw = (dx, dy, argb) => {
      const x = m.x - x0 + dx, y = m.y - y0 + dy;
      if (!m.g && argb >>> 24 < 26) return;
      if (m.italic) ctx.setTransform(1, 0, -0.25, 1, n + ((m.top - y0 + dy) * n) / 4, 0);
      if (m.g) {
        const img = tiles.get(tileKey(m.g, argb));
        const tw = px(x + m.seen) - px(x), th = px(y + m.h) - px(y);
        ctx.imageSmoothingEnabled = tw < img.width || th < img.height; // 키울 때는 게임처럼 또렷하게, 줄일 때는 가는 줄이 사라지지 않게
        ctx.drawImage(img, px(x), px(y), tw, th);
      } else {
        ctx.fillStyle = `rgba(${(argb >> 16) & 255},${(argb >> 8) & 255},${argb & 255},${(argb >>> 24) / 255})`;
        if (m.letter) drawLetter(ctx, m, x * n, y * n, n);
        else ctx.fillRect(px(x), px(y), px(x + m.w) - px(x), px(y + m.h) - px(y));
      }
      if (m.italic) ctx.setTransform(1, 0, 0, 1, 0, 0);
    };
    if (m.shadow) {
      draw(m.step, m.step, m.shadow);
      if (m.bold) draw(2 * m.step, m.step, m.shadow);
    }
    draw(0, 0, m.color | WHITE);
    if (m.bold) draw(m.step, 0, m.color | WHITE);
  }
}

function drawLetter(ctx, m, left, top, n) {
  const l = m.letter;
  if (l.device) { // 모양을 갖고 있지 않은 한자: 기기의 글꼴로 8×8 칸에
    ctx.font = `${8 * n}px sans-serif`;
    ctx.fillText(String.fromCodePoint(m.cp), left, top + 7 * n, 8 * n);
    return;
  }
  const on = (bits, x) => (bits >> (l.w - 1 - x)) & 1;
  l.rows.forEach((bits, y) => {
    const a = Math.round(top + y * l.sy * n), b = Math.round(top + (y + 1) * l.sy * n);
    for (let x = 0; x < l.w; x++) {
      if (!on(bits, x)) continue;
      const from = x;
      while (x + 1 < l.w && on(bits, x + 1)) x++;
      const c = Math.round(left + from * l.sx * n);
      ctx.fillRect(c, a, Math.round(left + (x + 1) * l.sx * n) - c, b - a);
    }
  });
}

/** 그린 것의 범위를 칸에 맞춰 {x0, y0, w, h} */
function cellsOf(placed) {
  const b = placed.box;
  const x0 = Math.floor(b.x0), y0 = Math.floor(b.y0);
  return { x0, y0, w: Math.max(1, Math.ceil(b.x1) - x0), h: Math.max(1, Math.ceil(b.y1) - y0) };
}

// ------------------------------------------------------------ 떠 있는 그림

/**
 * 떠 있는 그림 하나 (메뉴 창은 하나뿐이다). win = 지금 보이는 창, plan = 그 그림(받는 중이면 null), area = 그린 칸의 범위, fit = 배율 1 일 때 한 칸의 px, pic = 그때의 크기, room = 보이는 칸의 크기, space = 그림을 놓을 수 있는 자리(한 번 재어 둔 것),
 * view = {z 키운 배율, x, y 그림 왼쪽 위의 자리}, spot = 그림이 놓인 자리와 크기, seen = 뜬 그림들(무엇을 보고 눌렀나), aimed = 그 가운데 지금 닿은 손가락이 보고 누른 것, fingers = 닿아 있는 손가락, mouse = 마우스가 있는 자리,
 * buttons = 진짜 단추의 칸, made = 그것을 무엇으로 만들었나, windows = 진짜 단추가 바뀌지 않은 동안 온 창들
 */
let v = null;
export const pictureUp = () => !!v && v.root.isConnected;

/** 그림 칸과 그 아래 줄·진짜 단추를 만든다. 내용은 [showPicture] 가 */
export function buildPicture(sid) {
  const root = el('div', 'win');
  const canvas = el('canvas');
  canvas.setAttribute('role', 'img');
  canvas.setAttribute('aria-label', t('서버가 보낸 창 그림 (글로 보려면 [목록으로])', 'Picture of the server window (choose List for text)'));
  const note = el('p', 'win-note', t('창 그림을 받는 중…', 'Downloading the window…'));
  root.append(canvas, note);
  const hint = el('span', null, t('두 손가락으로 키우기 · 길게 누르면 설명', 'Pinch to zoom · hold for details'));
  const whole = el('button', 'plain small', t('전체 보기', 'Show all'));
  whole.type = 'button';
  whole.onclick = () => zoom(1, 0, 0);
  const foot = el('div', 'win-foot');
  foot.append(hint, whole);
  const buttons = el('div', 'win-btns');
  v = { sid, root, canvas, note, hint, whole, win: null, plan: null, touch: false, area: null, fit: 1, pic: null, room: null, space: null, view: { z: 1, x: 0, y: 0 }, spot: '', seen: makeAim(), aimed: null, fingers: new Map(), mouse: null, tip: null, hold: 0, moved: false, held: false, grab: null, lastTap: null, buttons, made: '', windows: makeAim() };
  root.addEventListener('pointerdown', down);
  root.addEventListener('pointermove', move);
  root.addEventListener('pointerup', up);
  root.addEventListener('pointercancel', (e) => up(e, true));
  root.addEventListener('pointerleave', (e) => { if (e.pointerType === 'mouse') { v.mouse = null; hover(); } });
  root.addEventListener('contextmenu', (e) => e.preventDefault()); // 길게 누르기
  return [root, foot, buttons];
}

const buttonsOf = (win) => (win.exit ? [...win.buttons, win.exit] : win.buttons);

/**
 * 다이얼로그의 진짜 단추를 [win] 의 것으로: 그림 아래에, 한 줄에 놓는 수와 폭의 비율은 게임과 같게. 폭이 몇 칸뿐인 것은 게임에서도 안 보이는 단추다.
 * 보이는 것이 그대로면 누르던 단추가 사라지지 않게 두고, 누르는 번호는 누를 때 찾는다 — 그림의 상품 수가 바뀌면 번호만 밀린다
 */
function showButtons(win) {
  const all = buttonsOf(win);
  const title = (b) => (b.h === undefined ? '' : tipText(win.hovers[b.h]));
  const made = JSON.stringify([win.id, win.cols, win.buttons.length, all.map((b) => [b.t, b.w, title(b)])]);
  if (made !== v.made) {
    v.made = made;
    v.windows.clear();
    v.space = null;
    v.buttons.replaceChildren();
    let row = null;
    all.forEach((b, i) => {
      if (i % win.cols === 0 || b === win.exit) v.buttons.append((row = el('div')));
      if (b.w < 10) return;
      const e = el('button', 'plain');
      e.type = 'button';
      e.style.flexBasis = b.w * 1.6 + 'px';
      appendSpans(e, b.t);
      e.title = title(b);
      e.onclick = () => { const w = v.windows.pick(performance.now()); if (w) send(w, buttonsOf(w)[i].p); };
      row.append(e);
    });
    for (const r of [...v.buttons.children]) if (!r.childElementCount) r.remove();
  }
  v.windows.show(win, performance.now());
}

/** 떠 있는 그림에 [plan] 을 보여 준다. 같은 창이 다시 온 것이면 키운 자리와 손가락은 그대로 */
export function showPicture(plan, win) {
  const same = v.plan && v.win.id === win.id;
  if (plan.wait && same) return; // 새로 필요한 그림이 올 때까지 보던 그림 그대로 (누르면 그 그림의 번호로 나간다)
  v.win = win;
  v.plan = plan.wait ? null : plan;
  v.note.hidden = !plan.wait;
  v.canvas.hidden = !!plan.wait;
  if (!same) {
    v.view = { z: 1, x: 0, y: 0 };
    v.aimed = v.lastTap = null;
    grab(); // 앞 창을 키워 보던 자리로 이어서 끌리지 않게
    clearTimeout(v.hold);
    hideTip();
  }
  showButtons(win);
  if (v.plan) fit();
}

/** 크기를 정하고 그린다 */
function fit() {
  const a = (v.area = cellsOf(v.plan.placed));
  const touch = (v.touch = window.matchMedia(TOUCH).matches);
  const space = v.space || (v.space = spaceFor(touch));
  const was = v.pic;
  v.fit = fitScale({ w: a.w, h: a.h, roomW: space.w, roomH: space.h, dpr: window.devicePixelRatio || 1, viewW: innerWidth, viewH: innerHeight, touch });
  v.pic = { w: a.w * v.fit, h: a.h * v.fit };
  v.room = touch ? space : v.pic; // 컴퓨터는 칸이 그림만 하고, 폰은 남은 자리를 다 쓴다 (키우면 넓게 보이게)
  v.root.style.width = touch ? '' : v.pic.w + 'px';
  v.root.style.height = touch ? '' : v.pic.h + 'px';
  if (was && was.w !== v.pic.w) v.view = { z: v.view.z, x: (v.view.x * v.pic.w) / was.w, y: (v.view.y * v.pic.w) / was.w };
  v.view = keepInside(v.view, v.pic, v.room);
  place();
  draw();
  const r = v.root.getBoundingClientRect(), spot = [v.win.id, a.x0, a.y0, a.w, a.h, v.fit, r.left, r.top, v.room.w, v.room.h].join();
  if (spot !== v.spot) { v.spot = spot; v.seen.clear(); v.aimed = null; }
  v.seen.show(v.plan, performance.now());
  hover();
}

/** 그림을 놓을 수 있는 자리 (px): 컴퓨터는 화면에서 창의 나머지(제목·단추)와 여백을 뺀 만큼, 폰은 꽉 찬 창에서 남은 칸 */
function spaceFor(touch) {
  const { root } = v;
  if (touch) return { w: root.clientWidth, h: root.clientHeight };
  root.style.width = root.style.height = '0px';
  const d = root.parentElement, out = getComputedStyle(d.parentElement), inn = getComputedStyle(d);
  const px = (x) => parseFloat(x) || 0;
  return {
    w: d.parentElement.clientWidth - 2 * px(out.paddingLeft) - 2 * px(inn.paddingLeft),
    h: Math.max(120, d.parentElement.clientHeight - 2 * px(out.paddingTop) - d.offsetHeight),
  };
}

/** 그림을 지금 보기의 자리에 (그리지는 않는다 — 손가락이 움직이는 동안). [glide] = 짧게 미끄러지듯 */
function place(glide = false) {
  const { canvas, view, pic } = v;
  let { x, y } = view;
  if (view.z === 1) { // 화면 화소에 딱 맞게 (반 화소 어긋나면 전체가 흐려진다)
    const r = v.root.getBoundingClientRect(), dpr = window.devicePixelRatio || 1;
    x += Math.round((r.left + x) * dpr) / dpr - (r.left + x);
    y += Math.round((r.top + y) * dpr) / dpr - (r.top + y);
  }
  canvas.style.width = pic.w + 'px';
  canvas.style.height = pic.h + 'px';
  canvas.style.transition = glide ? 'transform .15s ease-out' : '';
  canvas.style.transform = `translate(${x}px, ${y}px) scale(${view.z})`;
  v.whole.hidden = view.z === 1;
  v.hint.hidden = view.z !== 1;
}

function draw() {
  if (paintTiles(v.plan.placed.marks) !== 'ok') return; // 설명 상자의 그림을 만드느라 비웠을 수 있다
  const { x0, y0, w, h } = v.area;
  paint(v.canvas, v.plan.placed.marks, drawScale(v.fit * v.view.z * (window.devicePixelRatio || 1), w, h), x0, y0, w, h);
}

/** 화면의 자리 → 칸 */
function cellAt(x, y) {
  const r = v.root.getBoundingClientRect(), k = v.fit * v.view.z;
  return [v.area.x0 + (x - r.left - v.view.x) / k, v.area.y0 + (y - r.top - v.view.y) / k];
}

/** 화면의 ([x], [y]) 를 [z] 배로 ([center] = 그 자리를 가운데로) */
function zoom(z, x, y, center) {
  const r = v.root.getBoundingClientRect();
  v.view = zoomAt(v.view, z, x - r.left, y - r.top, v.pic, v.room, center);
  hideTip();
  place(true);
  draw();
}

window.addEventListener('resize', () => { if (pictureUp()) { v.space = null; if (v.plan) fit(); } });
document.addEventListener('visibilitychange', () => { if (!document.hidden) windowHooks.changed(); });

// ------------------------------------------------------------ 설명 상자

const tipText = (lines) => lines.map((l) => l.map(([s]) => s).join('')).join('\n').replace(/[\u{E000}-\u{F8FF}\u{F0000}-\u{10FFFF}]/gu, '').trim();

function hideTip() {
  if (v.tip) v.tip.remove();
  v.tip = null;
}

/** 마우스 아래에 누를 것이 있으면 손 모양, 설명이 있으면 설명 상자 */
function hover() {
  if (!v.mouse) { v.root.style.cursor = ''; if (!v.held) hideTip(); return; }
  const spot = v.plan ? cellAt(...v.mouse) : null;
  v.root.style.cursor = spot && pressAt(v.plan.placed, ...spot) ? 'pointer' : '';
  const hit = spot && hoverAt(v.plan.placed, ...spot);
  if (hit) showTip(hit.hover, ...v.mouse, false); else hideTip();
}

/** 설명 [n] 을 ([x], [y]) 곁에: 마우스면 오른쪽, 손가락이면 가리지 않게 위 */
function showTip(n, x, y, touch) {
  const { win, set } = v.plan;
  hideTip();
  const box = (v.tip = el('div', 'win-tip'));
  const lines = win.hovers[n];
  const p = placeTip(lines, win.styles, set, font, TIP_WIDTH, (g) => { const c = windowCell(g, changedSoon); return c && c !== 'wait' ? c : null; });
  if (!p.why && !p.pending.length && paintTiles(p.marks) === 'ok') {
    const a = cellsOf(p);
    const k = Math.min(Math.max(v.fit, 1.5), 3, (innerWidth - 40) / a.w, (innerHeight - 40) / a.h);
    const canvas = el('canvas');
    canvas.style.width = a.w * k + 'px';
    canvas.style.height = a.h * k + 'px';
    paint(canvas, p.marks, drawScale(k * (window.devicePixelRatio || 1), a.w, a.h), a.x0, a.y0, a.w, a.h);
    box.append(canvas);
  } else box.textContent = tipText(lines); // 그릴 수 없는 글자가 있거나 그림이 아직이면 글로
  v.root.parentElement.append(box);
  const { offsetWidth: w, offsetHeight: h } = box;
  const inside = (at, size, space) => Math.max(8, Math.min(at, space - size - 8));
  box.style.left = inside(touch ? x - w / 2 : x + 14 + w > innerWidth - 8 ? x - 14 - w : x + 14, w, innerWidth) + 'px';
  box.style.top = inside(!touch ? y - 14 : y - h - 28 >= 8 ? y - h - 28 : y + 28, h, innerHeight) + 'px';
}

// ------------------------------------------------------------ 누르기와 손가락

const NEWS = {
  changed: () => t('그사이 창이 바뀌어 누르지 않았습니다. 다시 눌러 주세요', 'The window changed, so nothing was pressed. Please press again'),
  closed: () => t('이미 닫힌 창이라 누르지 않았습니다', 'That window is already closed, so nothing was pressed'),
  no_answer: () => t('눌렀지만 답이 없습니다. 잠시 뒤 다시 해 주세요', 'No reply to the press. Please try again shortly'),
};

/** 창 [win] 의 [k] 번을 누른다. 그사이 창이 바뀌었으면 엔진이 지금 창에서 같은 것을 찾고, 없으면 누르지 않는다 */
async function send({ id, rev }, k) {
  const r = await act(() => api('POST', `servers/${v.sid}/window/press`, { id, rev, k }));
  if (r && NEWS[r.result]) toast(NEWS[r.result]());
}

/** 한 번 누르기. 폰이면 작은 단추는 먼저 키우고, 빈 곳을 두 번 누르면 키우거나 되돌린다 */
function tap(x, y, touch) {
  const now = performance.now();
  if (!v.aimed) return; // 막 뜬 창이거나, 누르고 있는 사이에 다른 창으로 바뀌었다
  const { win, placed } = v.aimed;
  const hit = pressAt(placed, ...cellAt(x, y));
  if (!hit) {
    const last = v.lastTap;
    v.lastTap = touch ? { now, x, y } : null;
    if (touch && last && now - last.now < DOUBLE_MS && Math.hypot(x - last.x, y - last.y) < 30) { v.lastTap = null; zoom(v.view.z > 1 ? 1 : TAP_ZOOM, x, y, false); }
    return;
  }
  const b = targetOf(placed, hit);
  if (touch && tooSmall(b.y1 - b.y0, v.fit, v.view.z)) {
    zoom(TAP_ZOOM, x, y, true);
    v.seen.clear(); // 습관처럼 이어서 두 번 눌렀을 때, 커진 그림에서 그 자리에 온 다른 단추가 눌리지 않게
    v.seen.show(v.plan, now);
    return;
  }
  // 답(0.3~1초)이 오기 전에 눌렸다는 것을 알 수 있게 그 단추에 테두리를 잠깐
  const k = v.fit * v.view.z, mark = el('div', 'win-mark');
  Object.assign(mark.style, { left: v.view.x + (b.x0 - v.area.x0) * k + 'px', top: v.view.y + (b.y0 - v.area.y0) * k + 'px', width: (b.x1 - b.x0) * k + 'px', height: (b.y1 - b.y0) * k + 'px' });
  v.root.append(mark);
  setTimeout(() => mark.remove(), MARK_MS);
  send(win, hit.press);
}

const middle = ([a, b]) => (b ? [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2] : a);
const apart = ([a, b]) => (b ? Math.hypot(a[0] - b[0], a[1] - b[1]) : 0);
/** 지금 손가락 자리를 움직임의 시작으로 (손가락 수가 바뀔 때마다) */
function grab() {
  const at = [...v.fingers.values()];
  v.grab = { at, view: v.view };
}

function down(e) {
  if (e.button !== 0) return;
  const touch = e.pointerType !== 'mouse';
  v.root.setPointerCapture(e.pointerId);
  if (!v.fingers.size) { v.moved = v.held = false; v.aimed = v.seen.pick(performance.now()); if (touch) hideTip(); }
  v.fingers.set(e.pointerId, [e.clientX, e.clientY]);
  clearTimeout(v.hold);
  grab();
  if (v.fingers.size > 1) v.moved = true;
  else if (touch) v.hold = setTimeout(() => {
    const hit = pictureUp() && v.plan && hoverAt(v.plan.placed, ...cellAt(e.clientX, e.clientY));
    if (hit) { v.held = true; showTip(hit.hover, e.clientX, e.clientY, true); }
  }, HOLD_MS);
}

function move(e) {
  const at = [e.clientX, e.clientY];
  if (e.pointerType === 'mouse') { v.mouse = at; if (!v.fingers.size) { hover(); return; } }
  if (!v.fingers.has(e.pointerId)) return;
  v.fingers.set(e.pointerId, at);
  if (!v.moved) {
    if (apart([at, v.grab.at[0]]) < SLOP) return;
    v.moved = true;
    clearTimeout(v.hold);
    grab();
  }
  if (!v.plan || v.held || !v.touch) return;
  const now = [...v.fingers.values()], g = v.grab, r = v.root.getBoundingClientRect();
  const [mx, my] = middle(now), [gx, gy] = middle(g.at);
  const view = now[1] ? zoomAt(g.view, (g.view.z * apart(now)) / Math.max(1, apart(g.at)), gx - r.left, gy - r.top, v.pic, v.room, false) : g.view;
  v.view = keepInside({ z: view.z, x: view.x + mx - gx, y: view.y + my - gy }, v.pic, v.room);
  place();
}

function up(e, cancelled) {
  if (!v.fingers.delete(e.pointerId)) return;
  clearTimeout(v.hold);
  if (v.fingers.size) grab(); // 남은 손가락으로 이어서 끌기
  else if (v.moved) { if (v.plan) draw(); } // 바뀐 크기에 맞춰 또렷하게
  else if (!v.held && cancelled !== true) tap(e.clientX, e.clientY, v.touch && e.pointerType !== 'mouse');
}
