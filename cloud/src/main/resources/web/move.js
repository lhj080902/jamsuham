// 이동
// 조이스틱·키보드로 정한 방향을 클라우드에 보낸다. 누르고 있는 동안 계속 다시 보내고(0.45초마다),
// 클라우드는 1.5초 동안 소식이 없으면 스스로 멈춘다 (탭을 닫거나 연결이 끊겨도 혼자 계속 걸어가지 않게).
import { $, t } from './ui.js';
import { state } from './state.js';
import { api } from './api.js';
import { showLogin } from './login.js';

export const mv = { east: 0, south: 0, jump: false, sentKey: '0.00,0.00,false', sentAt: 0, loop: null, sid: null, stick: [0, 0], keys: new Set(), jumpHeld: false, pointer: null };
const mvKey = () => mv.east.toFixed(2) + ',' + mv.south.toFixed(2) + ',' + mv.jump;
const mvActive = () => mv.east !== 0 || mv.south !== 0 || mv.jump;

async function mvSend(force) {
  const key = mvKey();
  const now = Date.now();
  if (!mv.sid || (!force && key === mv.sentKey && now - mv.sentAt < 450)) return;
  mv.sentKey = key;
  mv.sentAt = now;
  try {
    await api('POST', `servers/${mv.sid}/move`, { east: mv.east, south: mv.south, jump: mv.jump });
    $('move-msg').hidden = true;
  } catch (e) {
    if (e.status === 401) { showLogin(); return; }
    $('move-msg').textContent = e.message;
    $('move-msg').hidden = false;
  }
}

/** 조이스틱·키보드·점프 버튼의 지금 상태를 하나로 합쳐 보낸다 */
function mvApply() {
  let east = mv.stick[0], south = mv.stick[1];
  if (east === 0 && south === 0) {
    const k = mv.keys;
    east = (k.has('d') || k.has('arrowright') ? 1 : 0) - (k.has('a') || k.has('arrowleft') ? 1 : 0);
    south = (k.has('s') || k.has('arrowdown') ? 1 : 0) - (k.has('w') || k.has('arrowup') ? 1 : 0);
  }
  const jump = mv.jumpHeld || mv.keys.has(' ');
  const was = mvActive();
  if (!was) mv.sid = state.selected;
  mv.east = east; mv.south = south; mv.jump = jump;
  const now = mvActive();
  $('btn-jump').classList.toggle('on', jump);
  if (now && !mv.loop) mv.loop = setInterval(() => mvSend(false), 120);
  if (!now && mv.loop) { clearInterval(mv.loop); mv.loop = null; }
  // 움직이기 시작할 때와 멈출 때는 바로 보낸다. 누른 채 방향만 바꾸는 것은 위의 반복이 0.12초 안에 보낸다
  if (now !== was) mvSend(true);
}

export function moveStop() {
  if (!mvActive() && mv.keys.size === 0 && mv.pointer == null && !mv.jumpHeld) return;
  mv.stick = [0, 0];
  mv.keys.clear();
  mv.jumpHeld = false;
  mv.pointer = null;
  $('knob').style.transform = '';
  mvApply();
}

export function renderMove() {
  const s = state.sessions.get(state.selected);
  const online = !!s && s.status.state === 'ONLINE';
  $('stick').classList.toggle('off', !online);
  $('btn-jump').disabled = !online;
  const p = s && s.pos;
  $('pos').textContent = !online ? t('서버에 접속하면 움직일 수 있습니다', 'Connect to the server to move')
    : !p ? t('주변 지형을 받는 중… (잠시 뒤 움직일 수 있습니다)', 'Receiving terrain… (you can move in a moment)')
      : `X ${p.x.toFixed(1)}  ·  Y ${p.y.toFixed(1)}  ·  Z ${p.z.toFixed(1)}` + (p.world ? '  ·  ' + p.world.replace(/^minecraft:/, '') : '');
  if (!online) { $('move-msg').hidden = true; moveStop(); }
}

export function wireMove() {
  const stick = $('stick');
  const at = (ev) => {
    const r = stick.getBoundingClientRect();
    const R = r.width / 2;
    let dx = (ev.clientX - (r.left + R)) / R;
    let dy = (ev.clientY - (r.top + R)) / R;
    const len = Math.hypot(dx, dy);
    if (len > 1) { dx /= len; dy /= len; }
    $('knob').style.transform = `translate(${dx * R * 0.6}px, ${dy * R * 0.6}px)`;
    // 가운데 근처는 멈춤. 화면 위쪽 = 북쪽(-Z), 오른쪽 = 동쪽(+X)
    mv.stick = len < 0.2 ? [0, 0] : [Math.round(dx * 100) / 100, Math.round(dy * 100) / 100];
    mvApply();
  };
  const end = (ev) => {
    if (ev.pointerId !== mv.pointer) return;
    mv.pointer = null;
    mv.stick = [0, 0];
    $('knob').style.transform = '';
    mvApply();
  };
  stick.addEventListener('pointerdown', (ev) => {
    if (stick.classList.contains('off')) return;
    mv.pointer = ev.pointerId;
    try { stick.setPointerCapture(ev.pointerId); } catch (_) { /* 잡지 못해도 움직임은 받는다 */ }
    at(ev);
    ev.preventDefault();
  });
  stick.addEventListener('pointermove', (ev) => { if (ev.pointerId === mv.pointer) at(ev); });
  for (const type of ['pointerup', 'pointercancel', 'lostpointercapture']) stick.addEventListener(type, end);

  const jump = $('btn-jump');
  jump.addEventListener('pointerdown', (ev) => { if (jump.disabled) return; mv.jumpHeld = true; mvApply(); ev.preventDefault(); });
  for (const type of ['pointerup', 'pointercancel', 'pointerleave']) jump.addEventListener(type, () => { if (mv.jumpHeld) { mv.jumpHeld = false; mvApply(); } });

  // 키보드 (이동 탭을 보고 있고, 글자를 입력하는 중이 아닐 때만)
  const KEYS = new Set(['w', 'a', 's', 'd', 'arrowup', 'arrowdown', 'arrowleft', 'arrowright', ' ']);
  const usable = (ev) => state.tab === 'move' && !$('session').hidden && $('shade').hidden && !$('main').hidden &&
    !['INPUT', 'TEXTAREA', 'SELECT'].includes(ev.target.tagName) && !ev.ctrlKey && !ev.metaKey && !ev.altKey;
  document.addEventListener('keydown', (ev) => {
    const k = ev.key.toLowerCase();
    if (!KEYS.has(k) || !usable(ev)) return;
    ev.preventDefault();
    const s = state.sessions.get(state.selected);
    if (!s || s.status.state !== 'ONLINE' || mv.keys.has(k)) return;
    mv.keys.add(k);
    mvApply();
  });
  document.addEventListener('keyup', (ev) => {
    const k = ev.key.toLowerCase();
    if (mv.keys.delete(k)) mvApply();
  });
  // 다른 창으로 가거나 탭이 가려지면 손을 뗀 것으로 본다 (키를 뗀 것을 못 받을 수 있다)
  window.addEventListener('blur', moveStop);
  document.addEventListener('visibilitychange', () => { if (document.hidden) moveStop(); });
  window.addEventListener('pagehide', moveStop);
}
