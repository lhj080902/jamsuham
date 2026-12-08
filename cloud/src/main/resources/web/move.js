// 이동·웅크리기·문
// 조이스틱·키보드로 정한 방향을 클라우드에 보낸다. 누르고 있는 동안 계속 다시 보내고(0.45초마다),
// 클라우드는 1.5초 동안 소식이 없으면 스스로 멈춘다 (탭을 닫거나 연결이 끊겨도 혼자 계속 걸어가지 않게). 웅크리기도 같다.
// 키보드는 어느 탭에서든 먹는다 — 글을 쓰는 중이거나(입력칸) 창이 열려 있으면 빼고.
import { $, t, toast } from './ui.js';
import { state } from './state.js';
import { api } from './api.js';
import { showLogin } from './login.js';
import { renderMap, nearbyCount } from './map.js';

export const mv = { east: 0, south: 0, jump: false, sneak: false, sentKey: '0.00,0.00,false,false', sentAt: 0, loop: null, sid: null, stick: [0, 0], keys: new Set(), jumpHeld: false, sneakOn: false, pointer: null };
const mvKey = () => mv.east.toFixed(2) + ',' + mv.south.toFixed(2) + ',' + mv.jump + ',' + mv.sneak;
const mvActive = () => mv.east !== 0 || mv.south !== 0 || mv.jump || mv.sneak;
/** 마우스·키보드가 주 입력인 기기: 조이스틱·점프 대신 키 안내 (style.css 의 같은 조건) */
const keyboardMode = () => window.matchMedia('(hover: hover) and (pointer: fine)').matches;

async function mvSend(force) {
  const key = mvKey();
  const now = Date.now();
  if (!mv.sid || (!force && key === mv.sentKey && now - mv.sentAt < 450)) return;
  mv.sentKey = key;
  mv.sentAt = now;
  try {
    await api('POST', `servers/${mv.sid}/move`, { east: mv.east, south: mv.south, jump: mv.jump, sneak: mv.sneak });
    $('move-msg').hidden = true;
  } catch (e) {
    if (e.status === 401) { showLogin(); return; }
    $('move-msg').textContent = e.message;
    $('move-msg').hidden = false;
  }
}

/** 조이스틱·키보드·점프·웅크리기 버튼의 지금 상태를 하나로 합쳐 보낸다 */
function mvApply() {
  let east = mv.stick[0], south = mv.stick[1];
  if (east === 0 && south === 0) {
    const k = mv.keys;
    east = (k.has('KeyD') || k.has('ArrowRight') ? 1 : 0) - (k.has('KeyA') || k.has('ArrowLeft') ? 1 : 0);
    south = (k.has('KeyS') || k.has('ArrowDown') ? 1 : 0) - (k.has('KeyW') || k.has('ArrowUp') ? 1 : 0);
  }
  const jump = mv.jumpHeld || mv.keys.has('Space');
  // 웅크리기 = 버튼으로 켜 둠(터치) 또는 Shift 를 누르고 있음 (왼쪽·오른쪽 따로 — 하나만 떼도 다른 쪽이 눌려 있으면 유지)
  const sneak = mv.sneakOn || mv.keys.has('ShiftLeft') || mv.keys.has('ShiftRight');
  const was = mvActive();
  if (!was) mv.sid = state.selected;
  mv.east = east; mv.south = south; mv.jump = jump; mv.sneak = sneak;
  const now = mvActive();
  $('btn-jump').classList.toggle('on', jump);
  renderSneak();
  if (now && !mv.loop) mv.loop = setInterval(() => mvSend(false), 120);
  if (!now && mv.loop) { clearInterval(mv.loop); mv.loop = null; }
  // 움직이기 시작할 때와 멈출 때는 바로 보낸다. 누른 채 방향만 바꾸는 것은 위의 반복이 0.12초 안에 보낸다
  if (now !== was) mvSend(true);
}

export function moveStop() {
  if (!mvActive() && mv.keys.size === 0 && mv.pointer == null && !mv.jumpHeld && !mv.sneakOn) return;
  mv.stick = [0, 0];
  mv.keys.clear();
  mv.jumpHeld = false;
  mv.sneakOn = false;
  mv.pointer = null;
  $('knob').style.transform = '';
  mvApply();
}

function renderSneak() {
  const b = $('btn-sneak');
  b.classList.toggle('on', mv.sneak);
  b.textContent = (mv.sneak ? t('웅크리는 중', 'Sneaking') : t('웅크리기', 'Sneak')) + (keyboardMode() ? ' (Shift)' : '');
}

// 문 버튼: 손이 닿는 문(클라우드의 door 소식)에 따라. 문이 없으면 흐리게 (앱의 지도 탭과 같은 글자)
const DOOR_LABEL = { open: ['문 열기', 'Open door'], close: ['문 닫기', 'Close door'], ironOpen: ['철문 열기', 'Open iron door'], ironClose: ['철문 닫기', 'Close iron door'] };
export function renderDoor() {
  const s = state.sessions.get(state.selected);
  const aim = s && s.status.state === 'ONLINE' ? s.door : null;
  const l = DOOR_LABEL[aim] || DOOR_LABEL.open;
  const b = $('btn-door');
  b.textContent = t(l[0], l[1]) + (keyboardMode() ? ' (F)' : '');
  b.disabled = !DOOR_LABEL[aim];
}

// 문을 누른 결과 (앱 MapPanel.pressDoor 와 같은 문구). SENT·BUSY 는 따로
const DOOR_MSG = {
  NOT_READY: ['아직 주변 정보를 받는 중입니다', 'Still loading the surroundings'],
  MENU_OPEN: ['서버 메뉴가 열려 있어 문을 누를 수 없습니다', "Can't use a door while a server menu is open"],
  NO_DOOR: ['손이 닿는 곳에 문이 없습니다', 'No door within reach'],
  SNEAK_OFFHAND: ['웅크린 채 왼손에 아이템이 있으면 문 대신 그 아이템이 쓰여서 누르지 않았습니다',
    "While sneaking with an item in your off hand, the item would be used instead, so the door wasn't clicked"],
  NO_EMPTY_SLOT: ['핫바와 가방에 빈칸이 없어 누르지 않았습니다 (손에 든 아이템이 대신 쓰이지 않게 빈손으로 누릅니다)',
    "No empty slot in your hotbar or backpack, so the door wasn't clicked (it's clicked with an empty hand so your held item isn't used)"],
  MOVING: ['핫바가 가득이라 손에 든 아이템을 가방에 잠깐 넣고 누릅니다 — 멈춘 뒤에 다시 눌러 주세요',
    'Your hotbar is full, so the held item goes into the backpack for a moment — stop walking and press again'],
  NO_EMPTY_HOTBAR: ['이 서버(1.16 이하)에서는 핫바에 빈칸이 있어야 누를 수 있습니다 (손에 든 아이템이 대신 쓰이지 않게 빈손으로 누릅니다)',
    "On this server (1.16 or older) you need an empty hotbar slot (the door is clicked with an empty hand so your held item isn't used)"],
  NOT_ONLINE: ['접속 중일 때만 쓸 수 있습니다', 'Only available while connected'],
  NO_ANSWER: ['서버가 답하지 않았습니다', "The server didn't answer"],
};

/** 손이 닿는 문 우클릭 (문 버튼·F). 보냈으면 클라우드가 1.5초 뒤 확인까지 해서 답한다 */
export async function pressDoor() {
  const sid = state.selected;
  const s = state.sessions.get(sid);
  if (!s || s.status.state !== 'ONLINE') return;
  let r;
  try {
    r = await api('POST', `servers/${sid}/door`);
  } catch (e) {
    if (e.status === 401) { showLogin(); return; }
    toast(e.message);
    return;
  }
  const m = DOOR_MSG[r.result];
  if (m) { toast(t(m[0], m[1])); return; }
  if (r.result !== 'SENT') return; // BUSY = 연달아 누름: 앞의 누르기가 끝나기 전에는 조용히 넘긴다
  if (r.check === 'stash_failed') {
    toast(t('손에 든 아이템을 가방으로 옮기지 못해 누르지 않았어요 (서버가 막았거나 답이 없음) — 핫바 한 칸을 비우면 누를 수 있어요',
      "Couldn't move the held item into the backpack, so the door wasn't clicked (blocked or no answer) — free a hotbar slot"));
  } else if (r.check === 'not_closed' || r.check === 'not_opened') {
    const base = r.check === 'not_closed' ? t('문이 닫히지 않았어요 — 서버가 막았을 수 있어요', "The door didn't close — the server may have blocked it")
      : t('문이 열리지 않았어요 — 서버가 막았을 수 있어요', "The door didn't open — the server may have blocked it");
    toast(base + (r.iron ? t(' (철문은 서버가 허락할 때만 열려요)', ' (iron doors only open when the server allows it)') : ''));
  }
}

/** 지도에 보이는 주변 플레이어 수 (내 발 높이 위아래 5칸, 앱과 같은 글자) */
function nearbyText() {
  const n = nearbyCount();
  return n === null ? '' : t(`주변 ${n}명`, `${n} nearby`);
}

export function renderMove() {
  const s = state.sessions.get(state.selected);
  const online = !!s && s.status.state === 'ONLINE';
  $('stick').classList.toggle('off', !online);
  $('btn-jump').disabled = !online;
  $('btn-sneak').disabled = !online;
  renderSneak();
  renderDoor();
  const p = s && s.pos;
  $('pos').textContent = !online ? t('서버에 접속하면 움직일 수 있습니다', 'Connect to the server to move')
    : !p ? t('주변 지형을 받는 중… (잠시 뒤 움직일 수 있습니다)', 'Receiving terrain… (you can move in a moment)')
      // 두 줄 (앱과 같음): 좌표 / 월드 · 주변 N명 — 늘 두 줄 자리를 잡아서 글이 길어져도 지도 크기가 흔들리지 않는다
      : `X ${p.x.toFixed(1)}  ·  Y ${p.y.toFixed(1)}  ·  Z ${p.z.toFixed(1)}\n` + [p.world ? p.world.replace(/^minecraft:/, '') : '', nearbyText()].filter(Boolean).join('  ·  ');
  if (!online) { $('move-msg').hidden = true; moveStop(); }
  renderMap();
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

  // 웅크리기 버튼은 눌러서 켜고 끈다 (켜 둔 동안 위의 반복이 계속 다시 보낸다)
  $('btn-sneak').addEventListener('click', () => {
    const s = state.sessions.get(state.selected);
    if (!s || s.status.state !== 'ONLINE') return;
    mv.sneakOn = !mv.sneakOn;
    mvApply();
  });
  $('btn-door').addEventListener('click', pressDoor);

  // 키보드: 어느 탭에서든. 글을 쓰는 중(입력칸)·창이 열려 있을 때·한글 조합 중에는 빼고, 서버 화면이 보일 때만.
  // 키는 글자(ev.key)가 아니라 자리(ev.code)로 본다 — 맥의 한글 입력 상태(W 자리가 'ㅈ')나 다른 자판에서도 같은 자리이고,
  // 누르는 사이 한/영이 바뀌어도 뗄 때 같은 키로 맞는다
  const KEYS = new Set(['KeyW', 'KeyA', 'KeyS', 'KeyD', 'ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight', 'Space', 'ShiftLeft', 'ShiftRight']);
  const typing = () => { const a = document.activeElement; return !!a && (['INPUT', 'TEXTAREA', 'SELECT'].includes(a.tagName) || a.isContentEditable); };
  const usable = (ev) => !ev.isComposing && !typing() && $('shade').hidden && !$('main').hidden && $('session').getClientRects().length > 0 &&
    !ev.ctrlKey && !ev.metaKey && !ev.altKey;
  document.addEventListener('keydown', (ev) => {
    const k = ev.code;
    if (!usable(ev)) return;
    if (k === 'KeyF') {
      ev.preventDefault();
      if (!ev.repeat) pressDoor();
      return;
    }
    if (!KEYS.has(k)) return;
    ev.preventDefault();
    const s = state.sessions.get(state.selected);
    if (!s || s.status.state !== 'ONLINE' || mv.keys.has(k)) return;
    mv.keys.add(k);
    mvApply();
  });
  document.addEventListener('keyup', (ev) => {
    if (mv.keys.delete(ev.code)) mvApply();
  });
  // 다른 창으로 가거나 탭이 가려지면 손을 뗀 것으로 본다 (키를 뗀 것을 못 받을 수 있다)
  window.addEventListener('blur', moveStop);
  document.addEventListener('visibilitychange', () => { if (document.hidden) moveStop(); });
  window.addEventListener('pagehide', moveStop);
}
