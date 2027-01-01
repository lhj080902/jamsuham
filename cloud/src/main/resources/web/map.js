// 도트 지도 (3.4.0): 오른쪽 칸 맨 위(좁은 화면은 [지도] 탭). 앱 MapPanel.onDraw 와 같은 그림 — 블록 한 칸 = 칸 크기(2~16px).
// 격자(위에서 본 색)는 클라우드가 만들고(POST servers/{id}/map), 지도가 보일 때만 1초에 한 번·하나씩 묻는다.
// 같은 격자면 클라우드가 격자를 빼고 답한다(key). 지형은 화면 밖으로 10칸 더 받고 격자 가운데에서 멀어지면 1초를 기다리지 않는다.
// 3.7.0: 내 자리는 이 화면이 걷는 중이면 그 계산(steer.js), 아니면 노트북이 알린 자리를 이어 그린 것(follow.js — 0.15초 뒤).
// 다른 플레이어는 0.3초 뒤에서 이어 그린다. 움직이는 것이 있는 동안만 그림 주기마다 그린다.
import { $, t } from './ui.js';
import { state } from './state.js';
import { isLight } from './settings.js';
import { api } from './api.js';
import { shown } from './session.js';
import { renderMove, renderPos, steer } from './move.js';
import { openWaypoint, openWaypointList } from './waypoint.js';
import { GRID_MARGIN, SNAP, NEW_CLOCK, gridDrift, serverClock, track, turn } from './follow.js';

const CELL_KEY = 'jamsu_map_cell';
const OTHER = '#4DABF7'; // 다른 플레이어 (앱과 같은 색)
const NPC = '#FF922B'; // NPC (앱과 같은 색)
/** 내 자리를 아는 길이 바뀔 때(걷기 시작·끝) 보이던 자리와의 차이를 없애는 시간 */
const EASE_MS = 200;
/** 노트북의 소식이 이만큼 없었으면(지도를 안 보던 동안) 이어 그리지 않고, 늘 오는 pos 소식의 자리를 쓴다 */
const STALE_MS = 2500;
/** 둘레 블록이 바뀐 지형을 받은 뒤 이만큼은 또 바뀌어도 1초 주기에 맡긴다 */
const CHANGED_MS = 1200;
/** 지형을 키워 둔 그림의 한 변 한도(화소), 만들어 두는 이름표 수 */
const TERRAIN_PX = 4096, LABELS = 400;
const LABEL_FONT = 'bold 11px system-ui, sans-serif';
/** 이름표 그림의 높이와 글자 밑줄의 자리 (번짐이 잘리지 않게) */
const LABEL_H = 20, LABEL_BASE = 14;

function loadCell() {
  let v = 6;
  try { v = Number(localStorage.getItem(CELL_KEY) || 6); } catch (_) { v = 6; }
  return Number.isFinite(v) ? Math.min(16, Math.max(2, Math.round(v / 2) * 2)) : 6;
}

// sid = 지금 격자·답이 속한 서버. grid = { x0, z0, size, feet, world, canvas, dy } (dy −128 = 빈칸)
// frame = 기다리는 그림 주기, early = 마지막으로 일찍 물은 시각, changed = 둘레 블록이 바뀐 지형을 받은 시각, look = renderMap 이 읽어 둔 색
const m = { cell: loadCell(), sid: null, key: null, grid: null, view: null, busy: false, failed: false, soon: null, radius: 0,
  frame: 0, early: 0, changed: 0, look: null, names: null, namesOf: null };

// 움직임 — me·t = 노트북이 마지막으로 알린 내 상태와 그 시각(노트북의 시계), heardAt = 그것을 받은 때, clock = 그 시계의 지금 값
// mine = 따라가기, others = 엔티티 번호 → { u 계정 번호(모르면 없음), t 마지막 소식, path }, gone = 사라진 번호 → 그 소식의 시각
// at·from·off·offAt = 화면에 보인 내 자리, 그것을 안 길, 없애는 중인 차이. yaw·drawnAt = 보이는 화살표 방향과 그린 때
const mo = { me: null, t: -Infinity, heardAt: 0, clock: serverClock(), mine: track(150, 100), others: new Map(), gone: new Map(),
  at: null, from: null, off: null, offAt: 0, yaw: null, drawnAt: 0 };

/** 움직임을 처음부터 (서버·월드를 바꿈, 접속이 끊김): 다음 자리는 이어 그리지 않고 바로 */
function resetMotion() {
  Object.assign(mo, { me: null, t: -Infinity, heardAt: 0, clock: serverClock(), at: null, from: null, off: null, yaw: null });
  mo.mine.clear();
  mo.others.clear();
  mo.gone.clear();
}

/** 그 서버의 지난 지도를 버린다 (서버를 바꿈, 접속이 끊김) */
function reset(sid) {
  m.sid = sid;
  m.key = null;
  m.grid = null;
  m.view = null;
  m.failed = false;
  steer.region(null);
  resetMotion();
}

const session = () => state.sessions.get(state.selected);
const online = (s) => !!s && s.status.state === 'ONLINE';

/** 지금 월드 이름 (실시간 위치 → 지도 답) */
function worldNow(s) {
  return (s && s.pos && s.pos.world) || (m.view && m.view.world && m.sid === state.selected ? m.view.world : '') || '';
}

/** 고른 서버의 지금 월드 이름 (모르면 빈 글자) */
export const currentWorld = () => worldNow(session());

/** 앱과 같음: 웨이포인트 월드와 지금 월드가 둘 다 비어 있지 않고 다르면 안 보인다 */
export function wpVisible(wp, world) {
  return !(wp.world && world && wp.world !== world);
}

/** 노트북이 알린 움직임: 내 상태, 자리가 바뀐 사람 [[번호, x, z]…], 안 보이게 된 번호 (motion 소식) 또는 [all] = 모든 사람 (지도 답) */
export function moved(t, me, others = [], gone = [], all = null) {
  const now = performance.now();
  if (me) steer.me(me, t, now);
  if (m.sid !== state.selected) return; // 서버를 막 바꿈 — 첫 지도 답에 다 들어 있다
  // 다른 컴퓨터가 맡음(시계도 번호도 새것), 지도를 한참 안 봤음(옛 자리에서 미끄러져 오지 않게)
  if (t < mo.t - NEW_CLOCK || now - mo.heardAt > STALE_MS) resetMotion();
  mo.clock.seen(t, now);
  mo.heardAt = now;
  if (me) {
    if (steer.view(now)) mo.mine.clear(); // 이 화면이 걷는 동안은 마지막 자리만 — 다 걷고 따라가기로 바뀔 때 0.15초 전 자리로 밀리지 않게
    mo.mine.push(t, me);
    if (t >= mo.t) { mo.me = me; mo.t = t; }
  }
  for (const [id, x, z] of others) other(id).push(t, { x, z });
  for (const id of gone) { mo.others.delete(id); mo.gone.set(id, t); }
  if (all) seePlayers(t, all);
  askEarly();
  wake();
}

function other(id) {
  let o = mo.others.get(id);
  if (!o) {
    const path = track(300, 200);
    o = { u: null, t: -Infinity, path, push(t, p) { o.t = Math.max(o.t, t); path.push(t, p); } };
    mo.others.set(id, o);
  }
  return o;
}

/** 지도 답의 플레이어 전체 목록. 답을 만든 뒤에 사라졌다고 온 사람은 되살리지 않고, 그 뒤에 본 사람은 지우지 않는다 */
function seePlayers(t, list) {
  const here = new Set();
  for (const p of list) {
    here.add(p.id);
    if (mo.gone.get(p.id) > t) continue;
    const o = other(p.id);
    o.u = p.u;
    o.push(t, p);
  }
  for (const [id, o] of mo.others) if (!here.has(id) && o.t <= t) mo.others.delete(id);
  for (const [id, at] of mo.gone) if (at <= t) mo.gone.delete(id);
}

/**
 * 화면 가운데에 그리는 내 위치 { x, y, z } (모르면 null): 이 화면이 걷는 중이면 그 자리 → 노트북이 알린 자리를 이어 그린 것 → 마지막으로 들은 자리.
 * 그리기·누르기·거리·위치 줄이 모두 이것을 기준으로 해서 보이는 대로 눌린다
 */
export function shownPos() {
  if (m.sid !== state.selected) return null;
  const now = performance.now();
  const s = session();
  let from = 'steer', p = steer.view(now);
  if (!p && now - mo.heardAt < STALE_MS) { from = 'follow'; p = mo.mine.at(mo.clock.at(now)); }
  if (!p) { from = 'heard'; p = (s && s.pos) || m.view; }
  if (!p) return null;
  if (mo.from !== from) {
    // 아는 길이 바뀜: 보이던 자리에서 미끄러져 간다 (멀면 바로)
    const off = mo.at && { x: mo.at.x - p.x, y: mo.at.y - p.y, z: mo.at.z - p.z };
    mo.off = off && Math.hypot(off.x, off.y, off.z) <= SNAP ? off : null;
    mo.offAt = now;
    mo.from = from;
  }
  const left = mo.off ? 1 - (now - mo.offAt) / EASE_MS : 0;
  if (left <= 0) mo.off = null;
  mo.at = mo.off ? { x: p.x + mo.off.x * left, y: p.y + mo.off.y * left, z: p.z + mo.off.z * left } : { x: p.x, y: p.y, z: p.z };
  return mo.at;
}

/** 반경 = 칸이 다 덮이게 (앱과 같은 계산) + 화면 밖 여유 10칸 (걸어도 가장자리가 비지 않게 — 서버는 162 까지만 준다) */
function radiusFor(w, h) {
  return Math.min(160, Math.max(4, Math.ceil(Math.max(w, h) / 2 / m.cell))) + GRID_MARGIN;
}

/** 지도를 물어도 되는가: 문서가 보이고, 지도 칸이 보이고(오른쪽 칸을 접으면 크기 0), 고른 서버가 접속 중 */
function wanted() {
  const c = $('map');
  return document.visibilityState === 'visible' && shown('move') && !!c && c.clientWidth > 0 && c.clientHeight > 0 && online(session());
}

function decode(g) {
  const bin = atob(g.cells);
  const n = g.size * g.size;
  const img = new ImageData(g.size, g.size);
  const dy = new Int8Array(n);
  for (let i = 0; i < n; i++) {
    const d = (bin.charCodeAt(i * 4 + 3) << 24) >> 24;
    dy[i] = d;
    if (d === -128) continue; // 빈칸(아직 안 받은 청크·아래로 블록 없음)은 투명 — 바탕색이 보인다
    img.data[i * 4] = bin.charCodeAt(i * 4);
    img.data[i * 4 + 1] = bin.charCodeAt(i * 4 + 1);
    img.data[i * 4 + 2] = bin.charCodeAt(i * 4 + 2);
    img.data[i * 4 + 3] = 255;
  }
  const canvas = document.createElement('canvas');
  canvas.width = canvas.height = g.size;
  canvas.getContext('2d').putImageData(img, 0, 0);
  return { x0: g.x0, z0: g.z0, size: g.size, feet: g.feet, world: g.world, canvas, dy };
}

async function fetchMap() {
  if (m.busy || !wanted()) return;
  const sid = state.selected;
  if (m.sid !== sid) reset(sid);
  const c = $('map');
  const r = radiusFor(c.clientWidth, c.clientHeight);
  m.radius = r;
  m.busy = true;
  const at = performance.now();
  let res = null;
  try {
    res = await api('POST', `servers/${sid}/map`, { r, k: m.key, nk: steer.regionKey() });
  } catch (_) {
    res = { error: 'failed' }; // 로그아웃·서버 삭제는 실시간 소식이 따로 처리한다
  } finally {
    m.busy = false;
    steer.took(performance.now() - at);
  }
  if (m.sid !== sid || sid !== state.selected) return; // 그사이 서버를 바꿈 — 늦게 온 답은 버린다
  if (res.error) {
    m.failed = true; // 마지막 지도는 그대로 둔다
  } else if (!res.view) {
    reset(sid); // 접속 전·지형 받는 중 (안내는 #pos 가 한다)
  } else {
    const v = res.view;
    m.failed = false;
    if (v.grid) m.grid = decode(v.grid);
    if (m.view && m.view.world !== v.world) resetMotion();
    m.view = v;
    m.key = v.key;
    if (v.near) {
      if (areaOf(v.near.k) === areaOf(steer.regionKey())) m.changed = performance.now();
      steer.region(v.near);
    }
    moved(v.t, v.me, [], [], v.players);
  }
  renderMove(); // 위치 줄의 "주변 N명" 도 (가만히 있으면 위치 소식이 오지 않는다) — 지도도 그 안에서 그린다
}

/** 발 둘레 지형의 열쇠(x0:y0:z0:모양)에서 어느 구역인지 */
const areaOf = (key) => key && key.slice(0, key.lastIndexOf(':'));

/**
 * 발 둘레 지형이 가진 것과 다른가: 구역을 옮김(8칸 걸음), 문이 열림·블록이 바뀜. 블록만 바뀐 것은 방금도 바뀌어 새로 받은 참이면
 * 넘긴다 — 자동 농장 옆에서는 쉬지 않고 바뀌어서, 그때마다 물으면 지도 요청이 두세 배가 된다
 */
function newRegion(now) {
  const want = mo.me && mo.me.nk, have = steer.regionKey();
  return !!want && want !== have && (areaOf(want) !== areaOf(have) || now - m.changed > CHANGED_MS);
}

/**
 * 1초를 기다리지 않고 묻는 때: 지형 격자의 가운데에서 5칸 넘게 벗어남, 발 둘레 지형이 가진 것과 다름,
 * 누구인지 모르는 사람, 지도를 처음 보거나 다시 봄 — 0.4초에 한 번까지, 받기에 실패하는 동안은 1초 주기만
 */
function askEarly() {
  const now = performance.now();
  if (m.busy || m.failed || now - m.early < 400 || !wanted()) return;
  const p = shownPos();
  const need = (m.grid && p && gridDrift({ x: p.x, z: p.z, world: worldNow(session()) }, m.grid) > GRID_MARGIN / 2) ||
    newRegion(now) ||
    [...mo.others.values()].some((o) => !o.u) ||
    now - mo.heardAt > STALE_MS;
  if (!need) return;
  m.early = now;
  fetchMap();
}

/** 칸 크기·칸 넓이가 바뀌면 0.2초 뒤 한 번 바로 묻는다 */
function askSoon() {
  clearTimeout(m.soon);
  m.soon = setTimeout(fetchMap, 200);
}

function zoom(dir) {
  const next = Math.min(16, Math.max(2, m.cell + dir * 2));
  if (next === m.cell) return;
  m.cell = next;
  try { localStorage.setItem(CELL_KEY, String(next)); } catch (_) { /* 저장 못 해도 지금 화면은 바뀐다 */ }
  renderMap();
  askSoon();
}

/** 웨이포인트의 화면 자리 (가장자리로 옮기기 전) — p = 화면 가운데의 내 위치, w·h = 지도 크기. inside = 가장자리 14px 안 */
function pointOf(wp, p, w, h) {
  const x = w / 2 + (wp.x + 0.5 - p.x) * m.cell;
  const y = h / 2 + (wp.z + 0.5 - p.z) * m.cell;
  const edge = 14;
  return { x, y, inside: x >= edge && x <= w - edge && y >= edge && y <= h - edge };
}

/** 웨이포인트의 화면 자리 (가장자리로 옮기기 전). inside = 가장자리 14px 안 */
export function mapPointOf(wp) {
  const c = $('map');
  const p = shownPos();
  if (!c || !p) return null;
  return pointOf(wp, p, c.clientWidth, c.clientHeight);
}

/** 지도 위 화면 자리 → 블록 { x, y, z }. y = 그 칸 격자의 맨 위 블록 + 1 (빈칸·격자 밖이면 내 발 높이) */
export function mapCellAt(clientX, clientY) {
  const c = $('map');
  const p = shownPos();
  if (!c || !p) return null;
  const r = c.getBoundingClientRect();
  const bx = Math.floor(p.x + (clientX - r.left - r.width / 2) / m.cell);
  const bz = Math.floor(p.z + (clientY - r.top - r.height / 2) / m.cell);
  let y = Math.floor(p.y);
  const g = m.grid;
  if (g && g.world === worldNow(session())) {
    const i = bx - g.x0, j = bz - g.z0;
    if (i >= 0 && j >= 0 && i < g.size && j < g.size && g.dy[j * g.size + i] !== -128) y = g.feet + g.dy[j * g.size + i] + 1;
  }
  return { x: bx, y, z: bz };
}

/** 내 발 높이에서 위아래 5칸 안의 다른 플레이어 수 (지도 답이 아직 없으면 null) */
export function nearbyCount() {
  return m.view && m.sid === state.selected ? mo.others.size : null;
}

const big = { canvas: document.createElement('canvas'), grid: null, k: 0 };
/**
 * 지형을 한 칸 = k 화소로 키운 그림 (격자가 오거나 칸 크기·화면 배율이 바뀔 때 다시). 소수 자리에 옮겨 그리면
 * 칸 경계만 1화소 안에서 부드러워져서, 천천히 걸어도 계단처럼 툭툭 옮겨지지 않는다
 */
function terrain(grid, k) {
  if (big.grid !== grid || big.k !== k) {
    const side = big.canvas.width = big.canvas.height = grid.size * k; // 크기를 넣으면 지워진다
    const g = big.canvas.getContext('2d');
    g.imageSmoothingEnabled = false;
    g.drawImage(grid.canvas, 0, 0, side, side);
    big.grid = grid;
    big.k = k;
  }
  return big.canvas;
}

const labels = new Map();

/** 이름표: 번짐이 있는 글자는 그리기가 느려서, 글자·색·배율마다 한 번 만들어 둔 그림을 옮겨 그린다. (x, y) = 글자 밑줄의 가운데 */
function label(g, text, x, y, color, light, dpr) {
  const key = [text, color, light, dpr].join('\n');
  let l = labels.get(key);
  if (l) {
    labels.delete(key); // 끝에 다시 넣어, 넘치면 오래 안 쓴 것부터 버린다
  } else {
    const c = document.createElement('canvas');
    const q = c.getContext('2d');
    q.font = LABEL_FONT;
    l = { c, w: Math.ceil(q.measureText(text).width) + 8 };
    c.width = Math.ceil(l.w * dpr);
    c.height = Math.ceil(LABEL_H * dpr);
    q.setTransform(dpr, 0, 0, dpr, 0, 0);
    q.font = LABEL_FONT; // 캔버스 크기를 바꾸면 글꼴이 처음으로 돌아간다
    q.textAlign = 'center';
    q.fillStyle = color;
    q.shadowColor = light ? '#FFFFFF' : '#000000';
    q.shadowBlur = 2;
    q.fillText(text, l.w / 2, LABEL_BASE);
  }
  labels.set(key, l);
  if (labels.size > LABELS) labels.delete(labels.keys().next().value);
  const px = (v) => Math.round(v * dpr) / dpr; // 화소에 맞춰야 글자가 흐려지지 않는다
  g.drawImage(l.c, px(x - l.w / 2), px(y - LABEL_BASE), l.c.width / dpr, l.c.height / dpr);
}

export function renderMap() {
  const c = $('map');
  if (!c) return;
  const s = session();
  if (m.sid !== state.selected) { reset(state.selected); if (online(s)) askSoon(); }
  else if (!online(s) && (m.view || m.grid)) reset(state.selected);
  const msg = $('map-msg');
  const failText = m.failed ? t('지도를 받지 못했습니다 — 다시 시도합니다', "Couldn't get the map — retrying") : '';
  if (msg.textContent !== failText) msg.textContent = failText;
  msg.hidden = !failText;
  const w = c.clientWidth, h = c.clientHeight;
  if (!w || !h) return;
  // 칸 넓이가 바뀌어 반경이 달라지면 기다리지 않고 묻는다
  if (online(s) && m.radius && radiusFor(w, h) !== m.radius) askSoon();
  askEarly();
  // 화면 색은 여기서 읽어 둔다 — 이어 그리는 그림 주기마다 읽지 않게 (디자인·밝기가 바뀌면 화면이 renderMap 을 다시 부른다)
  const css = getComputedStyle(document.documentElement);
  m.look = {
    light: isLight(),
    accent: css.getPropertyValue('--accent').trim() || '#FFC93C',
    card: css.getPropertyValue('--card').trim() || '#172231',
    text: css.getPropertyValue('--text').trim() || '#E6EDF3',
  };
  draw();
}

/** 다음 그림 주기에 그린다 (움직이기 시작함) */
export function wake() {
  if (!m.frame) m.frame = requestAnimationFrame(() => { m.frame = 0; draw(); });
}

/** 지도 그림 (renderMap 이 읽어 둔 색으로). 움직이는 것이 있는 동안은 그림 주기마다 다시 그리고 다 멈추면 쉰다 */
function draw() {
  const c = $('map');
  const s = session();
  // 서버를 바꾼 사이에 남은 그림 주기 — 옛 서버의 격자를 새 위치에 그리지 않는다 (renderMap 이 곧 다시 그린다)
  if (!c || !m.look || m.sid !== state.selected) return;
  const w = c.clientWidth, h = c.clientHeight;
  if (!w || !h) return;
  const now = performance.now();
  steer.tick(now);
  const there = mo.clock.at(now); // 노트북 시계로 지금
  const dpr = window.devicePixelRatio || 1;
  const pw = Math.round(w * dpr), ph = Math.round(h * dpr);
  if (c.width !== pw || c.height !== ph) { c.width = pw; c.height = ph; }
  const g = c.getContext('2d');
  g.setTransform(dpr, 0, 0, dpr, 0, 0);
  const { light, accent } = m.look;
  g.fillStyle = light ? '#E9EEF4' : '#101720';
  g.fillRect(0, 0, w, h);
  const p = online(s) ? shownPos() : null;
  if (!p || !m.view) return;
  renderPos();
  const cell = m.cell, cx = w / 2, cy = h / 2;
  const world = worldNow(s);
  const sx = (x) => cx + (x - p.x) * cell;
  const sy = (z) => cy + (z - p.z) * cell;

  // 격자 (다른 월드의 것은 그리지 않는다 — 월드를 옮긴 직후)
  const grid = m.grid;
  if (grid && grid.world === world) {
    g.imageSmoothingEnabled = true;
    const k = Math.max(1, Math.min(Math.round(cell * dpr), Math.floor(TERRAIN_PX / grid.size)));
    g.drawImage(terrain(grid, k), sx(grid.x0), sy(grid.z0), grid.size * cell, grid.size * cell);
  }

  // 손이 닿는 문 (문·NPC 버튼이 누를 칸) — 강조색 테두리. NPC 를 누를 차례면 그쪽에만
  const v = m.view;
  if (v.door && s.door && !s.npc) {
    g.strokeStyle = accent;
    g.lineWidth = 2;
    g.strokeRect(sx(v.door.x), sy(v.door.z), cell, cell);
  }

  // 웨이포인트 (보이는 월드만, 화면 밖이면 가장자리에 방향과 거리)
  const edge = 14;
  for (const wp of s.waypoints || []) {
    if (!wpVisible(wp, world)) continue;
    const pt = pointOf(wp, p, w, h);
    let x = pt.x, y = pt.y;
    if (!pt.inside) {
      const dx = x - cx, dy = y - cy;
      const k = Math.min((w / 2 - edge) / Math.max(Math.abs(dx), 0.001), (h / 2 - edge) / Math.max(Math.abs(dy), 0.001));
      x = cx + dx * k;
      y = cy + dy * k;
    }
    const r = pt.inside ? 7 : 5;
    g.beginPath();
    g.moveTo(x, y - r); g.lineTo(x + r, y); g.lineTo(x, y + r); g.lineTo(x - r, y); g.closePath();
    g.fillStyle = '#' + (wp.color >>> 0).toString(16).padStart(6, '0').slice(-6);
    g.fill();
    g.strokeStyle = '#FFFFFF';
    g.lineWidth = 2;
    g.stroke();
    const dist = Math.floor(Math.hypot(wp.x + 0.5 - p.x, wp.z + 0.5 - p.z));
    const text = pt.inside ? wp.name : `${wp.name} ${dist}m`;
    const ly = y - r - 4 < edge ? y + r + 12 : y - r - 4;
    label(g, text, Math.min(Math.max(x, 40), w - 40), ly, light ? '#1B2430' : '#FFFFFF', light, dpr);
  }

  // NPC (3.14.0, 이것도 위아래 5칸 안): 사람과 헷갈리지 않게 네모로. 버튼이 누를 것은 바깥에 강조색 테두리 하나 더(강조색이 주황에 가까운 디자인이 있어서
  // 흰 테두리 밖에). 월드를 막 옮겼으면 옛 월드의 답은 안 그린다
  g.lineWidth = 2;
  for (const n of (v.world === world && v.npcs) || []) {
    const nx = sx(n.x), nz = sy(n.z);
    if (nx < -20 || nz < -20 || nx > w + 20 || nz > h + 20) continue;
    const mine = !!s.npc && s.npc.id === n.id;
    g.fillStyle = NPC;
    g.fillRect(nx - 4.5, nz - 4.5, 9, 9);
    g.strokeStyle = '#FFFFFF';
    g.strokeRect(nx - 4.5, nz - 4.5, 9, 9);
    if (mine) {
      g.strokeStyle = accent;
      g.strokeRect(nx - 6.5, nz - 6.5, 13, 13);
    }
    label(g, n.n, nx, nz - (mine ? 11 : 9), NPC, light, dpr);
  }

  // 다른 플레이어 (클라우드가 내 발 높이 위아래 5칸 안만 보낸다)
  if (m.namesOf !== s.players) {
    m.namesOf = s.players;
    m.names = new Map(((s.players && s.players.players) || []).map((q) => [q.u, q.n]));
  }
  let moving = steer.open() || !!mo.off || mo.mine.busy(there);
  for (const o of mo.others.values()) {
    const q = o.path.at(there);
    moving ||= o.path.busy(there);
    const ox = sx(q.x), oz = sy(q.z);
    if (ox < -20 || oz < -20 || ox > w + 20 || oz > h + 20) continue;
    g.beginPath();
    g.arc(ox, oz, 5, 0, Math.PI * 2);
    g.fillStyle = OTHER;
    g.fill();
    g.strokeStyle = '#FFFFFF';
    g.lineWidth = 2;
    g.stroke();
    const n = m.names.get(o.u);
    if (n) label(g, n, ox, oz - 8, OTHER, light, dpr);
  }

  // 나 (바라보는 방향으로 향한 화살표): 걷는 중이면 누른 방향, 아니면 노트북이 알린 방향으로 약 0.1초에 걸쳐 돈다
  const want = steer.yaw() ?? (mo.me ? mo.me.yaw : v.yaw || 0);
  const turned = mo.yaw === null ? want : turn(mo.yaw, want, Math.min(34, now - mo.drawnAt)); // 쉬다가 그리면 그동안의 시간은 빼고
  moving ||= mo.yaw !== null && Math.abs(turned - mo.yaw) > 0.01;
  mo.yaw = turned;
  mo.drawnAt = now;
  const yaw = turned * Math.PI / 180;
  const fx = -Math.sin(yaw), fz = Math.cos(yaw), a = 9;
  g.beginPath();
  g.moveTo(cx + fx * a * 1.4, cy + fz * a * 1.4);
  g.lineTo(cx - fz * a * 0.8 - fx * a * 0.6, cy + fx * a * 0.8 - fz * a * 0.6);
  g.lineTo(cx + fz * a * 0.8 - fx * a * 0.6, cy - fx * a * 0.8 - fz * a * 0.6);
  g.closePath();
  g.fillStyle = accent;
  g.fill();
  g.strokeStyle = '#000000';
  g.lineWidth = 2;
  g.stroke();

  // 북쪽 표시
  g.fillStyle = m.look.card;
  g.beginPath();
  if (g.roundRect) g.roundRect(6, 6, 24, 22, 6); else g.rect(6, 6, 24, 22);
  g.fill();
  g.fillStyle = m.look.text;
  g.font = LABEL_FONT;
  g.textAlign = 'left';
  g.fillText('N ↑', 9, 22);

  // 움직이는 것이 있으면 다음 그림 주기에 다시 (화면이 뒤로 가면 브라우저가 쉬었다가 돌아오면 잇는다)
  if (moving) wake();
}

/** 지도를 누름 (앱 tapAt 과 같음): 가까운(22px 안) 웨이포인트면 고치기, 아니면 그 칸에 새로. 접속 중이 아니면 지금 위치 없이 새로 */
function tapAt(clientX, clientY) {
  const sid = state.selected;
  const s = session();
  if (!s) return;
  if (!online(s) || !shownPos()) { openWaypoint(sid, null, null); return; }
  const r = $('map').getBoundingClientRect();
  const tx = clientX - r.left, ty = clientY - r.top;
  const world = worldNow(s);
  let near = null, best = Infinity;
  for (const wp of s.waypoints || []) {
    if (!wpVisible(wp, world)) continue;
    const pt = mapPointOf(wp);
    if (!pt) continue;
    const dd = Math.hypot(pt.x - tx, pt.y - ty);
    if (dd < best) { best = dd; near = wp; }
  }
  if (near && best < 22) openWaypoint(sid, near, null);
  else openWaypoint(sid, null, mapCellAt(clientX, clientY));
}

export function wireMap() {
  $('map').addEventListener('click', (e) => tapAt(e.clientX, e.clientY));
  $('btn-wps').onclick = () => { if (state.selected) openWaypointList(state.selected); };
  $('map-in').onclick = () => zoom(1);
  $('map-out').onclick = () => zoom(-1);
  // 지도 위 휠 = 칸 크기 (페이지는 스크롤하지 않음)
  $('map').addEventListener('wheel', (e) => {
    e.preventDefault();
    if (e.deltaY) zoom(e.deltaY < 0 ? 1 : -1);
  }, { passive: false });
  // 칸 크기가 바뀌면(막대·창·화면 모양) 다시 그린다 — 반경이 달라지면 renderMap 이 바로 묻는다
  new ResizeObserver(() => renderMap()).observe($('map'));
  setInterval(fetchMap, 1000);
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') askSoon(); });
}
