// 이동·웅크리기·문·NPC
// 방향·점프 (3.7.0): 누르는 즉시 이 화면이 먼저 걷고(steer.js), 그동안의 입력을 0.1초마다 보낸다. 노트북은 같은 입력을 그대로 따라 걷고
// 결과를 motion 소식으로 알린다. 서서 웅크리기: 켜 둔 동안 0.45초마다 보낸다.
// 어느 쪽이든 노트북은 1.5초 동안 소식이 없으면 스스로 멈춘다 (탭을 닫거나 연결이 끊겨도 혼자 계속 걸어가지 않게).
// 키보드는 어느 탭에서든 먹는다 — 글을 쓰는 중이거나(입력칸) 창이 열려 있으면 빼고.
import { $, t, toast } from './ui.js';
import { state } from './state.js';
import { api } from './api.js';
import { showLogin } from './login.js';
import { pilot } from './steer.js';
import { renderMap, nearbyCount, currentWorld, shownPos, moved, wake } from './map.js';
import { expectMenu } from './session.js';

/** 이 창의 조종 (창마다 다른 글자 — 두 창이 같이 움직여도 녹음 번호가 겹치지 않게) */
export const steer = pilot(Math.random().toString(36).slice(2, 10));

// 앞줄 = 지금 눌려 있는 것, now = 그것을 합친 [동, 남, 비트(1 점프, 2 웅크리기)] (방향은 -100~100 정수)
// stream = 실시간 연결이 이어져 있는지, told·toldAt = 서서 웅크리는 중이라고 알렸는지와 그 시각
const mv = { stick: [0, 0], keys: new Set(), jumpHeld: false, sneakOn: false, pointer: null,
  now: [0, 0, 0], timer: null, stream: false, told: false, toldAt: 0 };
const online = () => { const s = state.sessions.get(state.selected); return !!s && s.status.state === 'ONLINE'; };
const sneaking = () => (mv.now[2] & 2) !== 0;
/** 마우스·키보드가 주 입력인 기기: 조이스틱·점프 대신 키 안내 (style.css 의 같은 조건) */
const keyboardMode = () => window.matchMedia('(hover: hover) and (pointer: fine)').matches;

async function send(body) {
  const sid = state.selected;
  try {
    await api('POST', `servers/${sid}/move`, body);
    $('move-msg').hidden = true;
  } catch (e) {
    if (e.status === 401) { leaveServer(); showLogin(); return; }
    if (sid !== state.selected || !online()) return; // 서버를 바꾸거나 접속이 끊기는 사이에 간 것
    $('move-msg').textContent = e.message;
    $('move-msg').hidden = false;
  }
}

/** 조이스틱·키보드·점프·웅크리기 버튼의 지금 상태를 하나로 합쳐 조종에 넘긴다 */
function mvApply() {
  let [east, south] = mv.stick;
  if (east === 0 && south === 0) {
    const k = mv.keys;
    east = (k.has('KeyD') || k.has('ArrowRight') ? 100 : 0) - (k.has('KeyA') || k.has('ArrowLeft') ? 100 : 0);
    south = (k.has('KeyS') || k.has('ArrowDown') ? 100 : 0) - (k.has('KeyW') || k.has('ArrowUp') ? 100 : 0);
  }
  const jump = mv.jumpHeld || mv.keys.has('Space');
  // 웅크리기 = 버튼으로 켜 둠(터치) 또는 Shift 를 누르고 있음 (왼쪽·오른쪽 따로 — 하나만 떼도 다른 쪽이 눌려 있으면 유지)
  const sneak = mv.sneakOn || mv.keys.has('ShiftLeft') || mv.keys.has('ShiftRight');
  mv.now = [east, south, (jump ? 1 : 0) | (sneak ? 2 : 0)];
  $('btn-jump').classList.toggle('on', jump);
  renderSneak();
  steer.live(mv.stream && online());
  steer.press(...mv.now, performance.now());
  pump();
  wake();
}

/** 틱을 세고 보낼 것을 보낸다 — 무엇이든 눌려 있거나 녹음이 열려 있는 동안 25ms 마다 (지도가 안 보여도 걷도록 그리기와 따로) */
function pump() {
  const now = performance.now();
  const on = online();
  steer.live(mv.stream && on);
  // 접속이 끊김: 녹음을 버린다. 계속 누르고 있으면 다시 들어가서 자리를 받았을 때 새로 연다
  if (!on && steer.open()) {
    steer.hide();
    steer.press(...mv.now, now);
  }
  steer.tick(now);
  const piece = steer.out(now);
  if (piece) send(piece).finally(() => steer.done(performance.now() - now));
  // 서서 웅크리기. 녹음이 열려 있는 동안은 녹음에 들어 있고, 닫히면 바로 이어받는다
  if (!on || steer.open()) {
    mv.told = false;
  } else if (sneaking() ? !mv.told || now - mv.toldAt >= 450 : mv.told) {
    mv.told = sneaking();
    mv.toldAt = now;
    send({ sneak: mv.told });
  }
  const busy = steer.open() || mv.now.some((v) => v !== 0);
  if (busy && !mv.timer) mv.timer = setInterval(pump, 25);
  if (!busy && mv.timer) { clearInterval(mv.timer); mv.timer = null; }
}

/** 모두 뗀 것으로 본다. 누르고 있던 키는 다시 눌러야 먹는다 */
function release() {
  mv.stick = [0, 0];
  mv.keys.clear();
  mv.jumpHeld = false;
  mv.sneakOn = false;
  mv.pointer = null;
  $('knob').style.transform = '';
  mvApply();
}

/** 창을 가리거나 닫음: 몸이 멈추기를 기다리지 않고 마지막 조각을 바로 보낸다 */
function leave() {
  const last = steer.hide() || (mv.told ? { sneak: false } : null);
  if (last) api('POST', `servers/${state.selected}/move`, last, { keepalive: true }).catch(() => { /* 1.5초 뒤 노트북이 스스로 멈춘다 */ });
  mv.told = false;
  release();
}

/** 다른 서버를 고르기 바로 전(로그인이 풀렸을 때도): 이 서버의 캐릭터는 멈추고 조종은 처음부터 */
export function leaveServer() {
  leave();
  steer.reset();
}

/** 실시간 연결이 이어짐·끊김 */
export function onLive(on) { mv.stream = on; }

/** 움직임 소식 (motion, 초당 10번까지 — 고른 서버 것만) */
export function onMotion(d) {
  if (d.sid === state.selected && online()) moved(d.t, d.me, d.o, d.g);
}

function renderSneak() {
  const b = $('btn-sneak');
  b.classList.toggle('on', sneaking());
  b.textContent = (sneaking() ? t('웅크리는 중', 'Sneaking') : t('웅크리기', 'Sneak')) + (keyboardMode() ? ' (Shift)' : '');
}

// 문·NPC 버튼: 손이 닿는 것 가운데 누를 것 하나에 따라 글이 바뀐다. 클라우드의 npc 소식이 있으면 NPC, 없으면 door 소식의 문, 둘 다 없으면 흐리게 (앱의 지도 탭과 같은 글자)
const DOOR_LABEL = { open: ['문 열기', 'Open door'], close: ['문 닫기', 'Close door'], ironOpen: ['철문 열기', 'Open iron door'], ironClose: ['철문 닫기', 'Close iron door'] };
export function renderDoor() {
  const s = state.sessions.get(state.selected);
  const l = online() ? (s.npc ? ['NPC 누르기', 'Use NPC'] : DOOR_LABEL[s.door]) : null;
  const b = $('btn-door');
  b.textContent = (l ? t(l[0], l[1]) : t('문 · NPC', 'Door · NPC')) + (keyboardMode() ? ' (F)' : '');
  b.disabled = !l;
}

// 누르지 못한 까닭 (앱 MapPanel 과 같은 문구). SENT·BUSY 는 따로
const USE_MSG = {
  NOT_READY: ['아직 주변 정보를 받는 중입니다', 'Still loading the surroundings'],
  MENU_OPEN: ['서버 메뉴가 열려 있어 누를 수 없습니다', "Can't click while a server menu is open"],
  NO_DOOR: ['손이 닿는 곳에 문이나 NPC가 없습니다', 'No door or NPC within reach'],
  NO_NPC: ['손이 닿는 곳에 NPC가 없습니다', 'No NPC within reach'],
  MOVED: ['NPC가 움직여서 누르지 못했습니다', "The NPC moved — couldn't click it"],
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

/** 우클릭을 보낸다 (path = door·npc) → 클라우드의 답. 누르지 못한 까닭은 여기서 알린다 (연결이 안 되면 null) */
async function use(path, body) {
  let r;
  try {
    // 화면이 노트북보다 앞서 걷는 중이면 차례를 붙인다 — 노트북은 누른 순간의 자리까지 걸은 뒤에 누른다
    r = await api('POST', `servers/${state.selected}/${path}`, { ...body, ...steer.spot() });
  } catch (e) {
    if (e.status === 401) showLogin(); else toast(e.message);
    return null;
  }
  const m = USE_MSG[r.result];
  if (m) toast(t(m[0], m[1]));
  return r; // BUSY = 연달아 누름: 앞의 누르기가 끝나기 전에는 조용히 넘긴다
}

/** 문·NPC 버튼과 F: 지금 버튼에 적힌 것을 누른다 */
function press() {
  if (!online()) return;
  const s = state.sessions.get(state.selected);
  if (s.npc) pressNpc(state.selected, s.npc); else pressDoor();
}

/** NPC 우클릭. 그것이 연 메뉴는 창으로 바로 보인다 */
async function pressNpc(sid, npc) {
  expectMenu(sid, true); // 메뉴 소식이 답보다 먼저 올 수 있어서 누르기 전에
  const r = await use('npc', { id: npc.id });
  if (r && r.result === 'SENT') toast(t(`${npc.n} — 눌렀습니다`, `${npc.n} — clicked`));
  else if (!r || r.result !== 'BUSY') expectMenu(sid, false); // BUSY 면 앞의 누르기가 곧 메뉴를 연다
}

/** 손이 닿는 문 우클릭. 보냈으면 클라우드가 1.5초 뒤 확인까지 해서 답한다 */
async function pressDoor() {
  const r = await use('door');
  if (!r || r.result !== 'SENT') return;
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

const line = { at: 0, timer: null, coords: false };
/** 위치 줄: 화면에 보이는 자리. 걷는 동안 그림마다 불리지만 초당 10번까지만 바꾼다 */
export function renderPos() {
  const p = online() ? shownPos() : null;
  const wait = line.at + 100 - performance.now();
  if (p && line.coords && wait > 0) {
    line.timer ||= setTimeout(() => { line.timer = null; renderPos(); }, wait);
    return;
  }
  line.at = performance.now();
  line.coords = !!p;
  const text = !online() ? t('서버에 접속하면 움직일 수 있습니다', 'Connect to the server to move')
    : !p ? t('주변 지형을 받는 중… (잠시 뒤 움직일 수 있습니다)', 'Receiving terrain… (you can move in a moment)')
      // 두 줄 (앱과 같음): 좌표 / 월드 · 주변 N명 — 늘 두 줄 자리를 잡아서 글이 길어져도 지도 크기가 흔들리지 않는다
      : `X ${p.x.toFixed(1)}  ·  Y ${p.y.toFixed(1)}  ·  Z ${p.z.toFixed(1)}\n` + [currentWorld().replace(/^minecraft:/, ''), nearbyText()].filter(Boolean).join('  ·  ');
  if ($('pos').textContent !== text) $('pos').textContent = text;
}

export function renderMove() {
  const on = online();
  $('stick').classList.toggle('off', !on);
  $('btn-jump').disabled = !on;
  $('btn-sneak').disabled = !on;
  renderSneak();
  renderDoor();
  if (!on) {
    $('move-msg').hidden = true;
    if (mv.sneakOn) { mv.sneakOn = false; mvApply(); } // 켜 둔 웅크리기는 다시 접속하면 꺼진 채로. 누르고 있는 키·조이스틱은 그대로 둔다
  }
  renderMap();
  renderPos();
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
    mv.stick = len < 0.2 ? [0, 0] : [Math.round(dx * 100), Math.round(dy * 100)];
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
  $('btn-door').addEventListener('click', press);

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
      if (!ev.repeat) press();
      return;
    }
    if (!KEYS.has(k)) return;
    ev.preventDefault();
    if (ev.repeat || mv.keys.has(k)) return; // 누르고 있으면 되풀이해 온다 — 서버를 바꾸거나 다른 창에 다녀온 뒤에는 새로 눌러야 먹는다
    mv.keys.add(k);
    mvApply();
  });
  document.addEventListener('keyup', (ev) => {
    if (mv.keys.delete(ev.code)) mvApply();
  });
  // 다른 창으로 가거나 탭이 가려지면 손을 뗀 것으로 본다 (키를 뗀 것을 못 받을 수 있다)
  window.addEventListener('blur', release);
  document.addEventListener('visibilitychange', () => { if (document.hidden) leave(); });
  window.addEventListener('pagehide', leave);
}
