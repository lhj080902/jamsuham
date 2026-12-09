// 도트 지도 (3.4.0): 오른쪽 칸 맨 위(좁은 화면은 [지도] 탭). 앱 MapPanel.onDraw 와 같은 그림 — 블록 한 칸 = 칸 크기(2~16px).
// 격자(위에서 본 색)는 클라우드가 만들고(POST servers/{id}/map), 지도가 보일 때만 1초에 한 번·하나씩 묻는다.
// 같은 격자면 클라우드가 격자를 빼고 답한다(key). 위치는 실시간 pos 소식(움직이는 동안 0.25초)을 쓰고 없으면 지도 답의 위치.
// 3.6.2: 위치 소식 사이를 이어 그린다(glide.js — 약 0.3초 늦게 따라감), 지형은 화면 밖으로 10칸 더 받고 격자 가운데에서 멀어지면 1초를 기다리지 않는다.
import { $, t } from './ui.js';
import { state } from './state.js';
import { isLight } from './settings.js';
import { api } from './api.js';
import { shown } from './session.js';
import { renderMove } from './move.js';
import { openWaypoint, openWaypointList } from './waypoint.js';
import { glider, gridDrift, GRID_MARGIN } from './glide.js';

const CELL_KEY = 'jamsu_map_cell';
const OTHER = '#4DABF7'; // 다른 플레이어 (앱과 같은 색)

function loadCell() {
  let v = 6;
  try { v = Number(localStorage.getItem(CELL_KEY) || 6); } catch (_) { v = 6; }
  return Number.isFinite(v) ? Math.min(16, Math.max(2, Math.round(v / 2) * 2)) : 6;
}

// sid = 지금 격자·답이 속한 서버. grid = { x0, z0, size, feet, world, canvas, dy } (dy −128 = 빈칸)
// glide = 화면에 그리는 내 위치(위치 소식 사이를 이어 그림), frame = 기다리는 그림 주기, early = 마지막으로 일찍 물은 시각, look = renderMap 이 읽어 둔 색
const m = { cell: loadCell(), sid: null, key: null, grid: null, view: null, busy: false, failed: false, soon: null, radius: 0,
  glide: glider(), frame: 0, early: 0, look: null };

/** 그 서버의 지난 지도를 버린다 (서버를 바꿈, 접속이 끊김) */
function reset(sid) {
  m.sid = sid;
  m.key = null;
  m.grid = null;
  m.view = null;
  m.failed = false;
  m.glide.clear(); // 다음 위치는 이어 그리지 않고 바로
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

/** 화면 기준 내 위치 { x, y, z } (실시간 위치가 있으면 그것, 없으면 지도 답) */
function me(s) {
  const p = s && s.pos;
  if (p) return p;
  return m.view ? { x: m.view.x, y: m.view.y, z: m.view.z } : null;
}

/** 화면 가운데에 그리는 내 위치 — 위치 소식 사이를 이어 그린 자리. 그리기·누르기 모두 이것을 기준으로 해서 보이는 대로 눌린다 */
function shownPos(s) {
  return (m.sid === state.selected && m.glide.at(performance.now())) || me(s);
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
  let res = null;
  try {
    res = await api('POST', `servers/${sid}/map`, { r, k: m.key });
  } catch (_) {
    res = { error: 'failed' }; // 로그아웃·서버 삭제는 실시간 소식이 따로 처리한다
  } finally {
    m.busy = false;
  }
  if (m.sid !== sid || sid !== state.selected) return; // 그사이 서버를 바꿈 — 늦게 온 답은 버린다
  if (res.error) {
    m.failed = true; // 마지막 지도는 그대로 둔다
  } else if (!res.view) {
    reset(sid); // 접속 전·지형 받는 중 (안내는 #pos 가 한다)
  } else {
    m.failed = false;
    if (res.view.grid) m.grid = decode(res.view.grid);
    m.view = res.view;
    m.key = res.view.key;
  }
  renderMove(); // 위치 줄의 "주변 N명" 도 (가만히 있으면 위치 소식이 오지 않는다) — 지도도 그 안에서 그린다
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
  const p = shownPos(session());
  if (!c || !p) return null;
  return pointOf(wp, p, c.clientWidth, c.clientHeight);
}

/** 지도 위 화면 자리 → 블록 { x, y, z }. y = 그 칸 격자의 맨 위 블록 + 1 (빈칸·격자 밖이면 내 발 높이) */
export function mapCellAt(clientX, clientY) {
  const c = $('map');
  const p = shownPos(session());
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

/** 내 발 높이에서 위아래 5칸 안의 다른 플레이어 수 (지도 답 기준 — 아직 없으면 null) */
export function nearbyCount() {
  return m.view && m.sid === state.selected ? m.view.players.length : null;
}

function label(g, text, x, y, color, light) {
  g.fillStyle = color;
  g.shadowColor = light ? '#FFFFFF' : '#000000';
  g.shadowBlur = 2;
  g.fillText(text, x, y);
  g.shadowBlur = 0;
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
  const at = online(s) ? me(s) : null;
  if (at) {
    const now = performance.now();
    m.glide.to(at, now); // 새 위치면 지금 보이는 자리에서 0.3초 동안 이어 그린다 (같은 위치면 그대로)
    // 지형 격자의 가운데에서 5칸 넘게 벗어나면(빠르게 밀려남·순간이동) 1초를 기다리지 않고 바로 묻는다 — 0.4초에 한 번까지, 받기에 실패하는 동안은 1초 주기만
    if (m.grid && !m.busy && !m.failed && now - m.early >= 400 && gridDrift(at, m.grid) > GRID_MARGIN / 2) {
      m.early = now;
      fetchMap();
    }
  }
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

/** 지도 그림 (renderMap 이 읽어 둔 색으로). 이어 그리는 동안은 그림 주기마다 다시 그리고 다 따라가면 멈춘다 */
function draw() {
  const c = $('map');
  const s = session();
  // 서버를 바꾼 사이에 남은 그림 주기 — 옛 서버의 격자를 새 위치에 그리지 않는다 (renderMap 이 곧 다시 그린다)
  if (!c || !m.look || m.sid !== state.selected) return;
  const w = c.clientWidth, h = c.clientHeight;
  if (!w || !h) return;
  const dpr = window.devicePixelRatio || 1;
  const pw = Math.round(w * dpr), ph = Math.round(h * dpr);
  if (c.width !== pw || c.height !== ph) { c.width = pw; c.height = ph; }
  const g = c.getContext('2d');
  g.setTransform(dpr, 0, 0, dpr, 0, 0);
  const { light, accent } = m.look;
  g.fillStyle = light ? '#E9EEF4' : '#101720';
  g.fillRect(0, 0, w, h);
  const p = online(s) ? shownPos(s) : null;
  if (!p || !m.view) return;
  const cell = m.cell, cx = w / 2, cy = h / 2;
  const world = worldNow(s);
  const sx = (x) => cx + (x - p.x) * cell;
  const sy = (z) => cy + (z - p.z) * cell;

  // 격자 (다른 월드의 것은 그리지 않는다 — 월드를 옮긴 직후)
  const grid = m.grid;
  if (grid && grid.world === world) {
    g.imageSmoothingEnabled = false;
    g.drawImage(grid.canvas, sx(grid.x0), sy(grid.z0), grid.size * cell, grid.size * cell);
  }

  // 손이 닿는 문 (문 버튼이 누를 칸) — 강조색 테두리
  const v = m.view;
  if (v.door && s.door) {
    g.strokeStyle = accent;
    g.lineWidth = 2;
    g.strokeRect(sx(v.door.x), sy(v.door.z), cell, cell);
  }

  g.font = 'bold 11px system-ui, sans-serif';
  g.textAlign = 'center';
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
    label(g, text, Math.min(Math.max(x, 40), w - 40), ly, light ? '#1B2430' : '#FFFFFF', light);
  }

  // 다른 플레이어 (클라우드가 내 발 높이 위아래 5칸 안만 보낸다)
  const names = new Map(((s.players && s.players.players) || []).map((q) => [q.u, q.n]));
  for (const o of v.players) {
    const ox = sx(o.x), oz = sy(o.z);
    if (ox < -20 || oz < -20 || ox > w + 20 || oz > h + 20) continue;
    g.beginPath();
    g.arc(ox, oz, 5, 0, Math.PI * 2);
    g.fillStyle = OTHER;
    g.fill();
    g.strokeStyle = '#FFFFFF';
    g.lineWidth = 2;
    g.stroke();
    const n = names.get(o.u);
    if (n) label(g, n, ox, oz - 8, OTHER, light);
  }

  // 나 (바라보는 방향으로 향한 화살표)
  const yaw = (v.yaw || 0) * Math.PI / 180;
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
  g.textAlign = 'left';
  g.fillText('N ↑', 9, 22);

  // 아직 이어 그리는 중이면 다음 그림 주기에 다시 (화면이 뒤로 가면 브라우저가 쉬었다가 돌아오면 잇는다)
  if (!m.frame && m.glide.busy(performance.now())) m.frame = requestAnimationFrame(() => { m.frame = 0; draw(); });
}

/** 지도를 누름 (앱 tapAt 과 같음): 가까운(22px 안) 웨이포인트면 고치기, 아니면 그 칸에 새로. 접속 중이 아니면 지금 위치 없이 새로 */
function tapAt(clientX, clientY) {
  const sid = state.selected;
  const s = session();
  if (!s) return;
  if (!online(s) || !me(s)) { openWaypoint(sid, null, null); return; }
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
