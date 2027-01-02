// 실시간 연결과 서버 목록·서버 화면.
import { $, el, t, toast, placeToast, dialog, closeDialog, actions, confirmBox, messageBox, hhmm, duration, bytes, plain, isEnglish, bubbles, copyText } from './ui.js';
import { state, isActive, addressKey, accountOf, onlyServers } from './state.js';
import { api, act } from './api.js';
import { showLogin } from './login.js';
import { addLine, drawChat, chatToBottom, appendSpans, redrawChat, clickAction } from './chat.js';
import { setPacks, glyphHooks, glyphStamp, glyphDiag } from './glyphs.js';
import { leaveServer, onLive, onMotion, renderMove, renderDoor } from './move.js';
import { renderMap } from './map.js';
import { refreshWaypointList } from './waypoint.js';
import { renderInventory } from './inventory.js';
import { onLicense, renderLicenseBadge } from './license.js';
import { isWide, isFour } from './layout.js';
import { checkVersion } from './version.js';
import { applyBlocks, isBlocked, confirmBlock, unblock } from './blocks.js';
import { openReport } from './report.js';
import { adopt, isLight, current, change } from './settings.js';
import { syncBack, startBack, wasViewing } from './nav.js';
import { onDeposit, onFeedbackNews, onRole, catchUp } from './admin.js';
import { folds } from './fold.js';
import { linked } from './link.js';
import { onFeedback } from './feedback.js';
import { readWindow } from './windowrules.js';
import { windowHooks, planWindow, windowWhy, buildPicture, showPicture, pictureUp } from './window.js';

let source = null;
let heardAt = 0; // 소식 연결에서 마지막으로 무엇이든 들은 때

// ------------------------------------------------------------ 실시간 연결
export function stopStream() {
  if (source) { source.close(); source = null; }
}

function lost() {
  onLive(false);
  $('conn').hidden = false;
  $('conn').textContent = t('다시 연결 중…', 'Reconnecting…');
}

// 말없이 죽은 연결 (3.16.1): 공유기·터널이 끊겼거나 컴퓨터가 잠들었다 깨면 브라우저는 계속 붙어 있는 줄 안다. 서버는 조용해도 15초마다 ping 을 보내므로
// 두 번을 거르면 새로 붙는다. 붙는 중이면 더 일찍 — 다시 붙을지 묻는 요청(me)이 답을 못 받고 있어도 여기서 풀린다
function listen() {
  if (!source || Date.now() - heardAt < (source.readyState === EventSource.OPEN ? 30_000 : 15_000)) return;
  lost();
  startStream();
}
setInterval(listen, 5000);
document.addEventListener('visibilitychange', listen); // 가려 둔 탭을 다시 볼 때는 바로

export function startStream() {
  stopStream();
  const es = new EventSource('/api/events');
  source = es;
  heardAt = Date.now();
  const on = (type, fn) => es.addEventListener(type, (ev) => {
    if (source !== es) return;
    heardAt = Date.now();
    let data;
    try { data = JSON.parse(ev.data); } catch (_) { return; } // 깨진 이벤트 하나 때문에 화면 전체가 멈추지 않게
    fn(data);
  });
  es.onopen = () => { heardAt = Date.now(); $('conn').hidden = true; onLive(true); };
  es.onerror = () => {
    if (source !== es) return;
    lost();
    // 브라우저가 알아서 다시 붙지만, 로그인이 풀려 영영 닫힌 경우는 직접 확인한다
    if (es.readyState === EventSource.CLOSED) {
      setTimeout(async () => {
        if (source !== es) return;
        try {
          const me = await api('GET', 'me');
          if (source !== es) return; // 답이 늦어 벌써 새로 붙었다
          // 서버 업데이트로 약관이 바뀌면 동의할 때까지 실시간 연결은 403 — 되풀이하지 말고 새로 불러와(새 화면 코드도 받는다) 동의 창을 띄운다
          if (me.member && me.member.termsRequired) { location.reload(); return; }
          startStream();
        } catch (e) { if (e.status === 401) showLogin(); else setTimeout(() => { if (source === es) startStream(); }, 3000); }
      }, 1500);
    }
  };
  on('ping', () => {});
  on('hello', onHello);
  on('license', (d) => onLicense(d));
  on('line', (d) => addLine(d));
  on('status', (d) => { const s = state.sessions.get(d.sid); if (s) { s.status = d.status; settle(d.sid); renderList(); if (d.sid === state.selected) { renderSessionHead(); renderMove(); if (shown('inv')) renderInventory(); if (shown('players')) renderPlayers(); } if (shown('status')) renderStatus(); } });
  on('players', (d) => { const s = state.sessions.get(d.sid); if (s) { s.players = d.players; if (d.sid === state.selected) { renderTabs(); if (shown('players')) renderPlayers(); } } });
  on('vitals', (d) => { const s = state.sessions.get(d.sid); if (s) { s.vitals = d.vitals; if (d.sid === state.selected && shown('status')) renderStatus(); } });
  on('traffic', (d) => { const s = state.sessions.get(d.sid); if (s) { s.traffic = d.traffic; if (d.sid === state.selected && shown('status')) renderStatus(); } });
  on('menu', (d) => { const s = state.sessions.get(d.sid); if (s) { s.menu = d.menu; renderList(); if (d.sid === state.selected) renderMenuNotice(); } });
  on('window', onWindow);
  // 서버 창(다이얼로그)의 주소 열기·복사 버튼 — 메뉴 창으로는 못 하니 보고 있는 화면이 묻고 한다 (새 탭은 확인 창의 [열기] 를 누를 때 열어서 팝업 차단에 안 걸림)
  on('dialogAction', (d) => {
    if (d.sid !== state.selected || typeof d.value !== 'string') return;
    if (d.action === 'open_url') clickAction({ a: 'OPEN_URL', v: d.value });
    else if (d.action === 'copy_to_clipboard') confirmBox(t('복사', 'Copy'), d.value, t('복사', 'Copy'), () => copyText(d.value));
  });
  on('death', (d) => { const s = state.sessions.get(d.sid); if (s) { s.death = d.death; renderList(); if (d.sid === state.selected) { renderDeath(); if (shown('status')) renderStatus(); } } });
  on('pos', (d) => { const s = state.sessions.get(d.sid); if (s) { s.pos = d.pos; if (d.sid === state.selected && shown('move')) renderMove(); } });
  on('motion', onMotion);
  on('inventory', (d) => { const s = state.sessions.get(d.sid); if (s) { s.inventory = d.inventory; s.locked = d.locked || []; if (d.sid === state.selected && shown('inv')) renderInventory(); } });
  on('waypoints', (d) => { const s = state.sessions.get(d.sid); if (s) { s.waypoints = d.waypoints || []; if (d.sid === state.selected) { renderMap(); refreshWaypointList(); } } });
  on('door', (d) => { const s = state.sessions.get(d.sid); if (s) { s.door = d.door || null; if (d.sid === state.selected) renderDoor(); } });
  on('npc', (d) => { const s = state.sessions.get(d.sid); if (s) { s.npc = d.npc || null; if (d.sid === state.selected) { renderDoor(); renderMap(); } } });
  on('pack', (d) => { const s = state.sessions.get(d.sid); if (s) { s.packs = d.packs || []; setPacks(d.sid, s.packs); if (d.sid === state.selected && shown('status')) renderStatus(); } });
  on('blocks', (d) => applyBlocks(d.blocks));
  on('settings', (d) => adopt(d.settings));
  on('deposit', onDeposit);
  on('feedback', onFeedback);
  on('feedbackNews', onFeedbackNews);
  on('role', onRole);
  on('entry', (d) => {
    upsertSession(d.session); renderList(); if (d.session.entry.id === state.selected) renderSessionHead();
    // 다른 창에서 연결한 계정을 골랐으면 계정 목록부터 새로 받는다 (안 그러면 "계정 연결 필요" 로 보이고, 서버 설정 창이 첫 계정을 골라 둔다)
    if (d.session.account && !accountOf(d.session.account)) api('GET', 'me').then(applyAccounts, () => {});
  });
  on('entryRemoved', (d) => { state.sessions.delete(d.id); if (state.selected === d.id) select(null); renderList(); });
  on('presence', (d) => { state.presence = d.presence; renderList(); if (state.selected) renderSessionHead(); });
  on('newDevice', (d) => { if (!linked(d)) toast(t(`이 계정에 새 기기가 로그인했습니다: ${d.label} (본인이 아니면 계정 → 기기에서 로그아웃시키세요)`, `A new device signed in to this account: ${d.label} (if this wasn't you, sign it out under Account)`)); });
  on('bye', () => { leaveServer(); showLogin(t('로그아웃되었습니다', 'You have been signed out')); });
}

export function upsertSession(snap) {
  const old = state.sessions.get(snap.entry.id);
  const s = old || { lines: [], lastSeq: 0, history: [], historyAt: -1 };
  s.entry = snap.entry;
  s.account = snap.account || null;
  s.status = snap.status;
  s.players = snap.players || { players: [], header: [], footer: [] };
  s.vitals = snap.vitals || null;
  s.menu = snap.menu || null;
  s.window = readWindow(null, snap.window);
  s.death = snap.death || null;
  s.traffic = snap.traffic || s.traffic || null;
  s.pos = snap.pos || null;
  s.inventory = snap.inventory || null;
  s.locked = snap.locked || [];
  s.door = snap.door || null;
  s.npc = snap.npc || null;
  s.waypoints = snap.waypoints || [];
  s.packs = snap.packs || [];
  s.packGlyphs = snap.packGlyphs !== false;
  state.sessions.set(snap.entry.id, s);
  setPacks(snap.entry.id, s.packs);
  return s;
}

// 고른 서버의 리소스팩 그림 글자 표가 바뀌면(받음·설정 끔/켬) 그림 글자가 들어가는 칸을 다시 그린다
glyphHooks.changed = () => {
  redrawChat();
  if (shown('players')) renderPlayers();
  if (shown('inv')) renderInventory();
  if (shown('status')) renderStatus();
  refreshMenu();
};
windowHooks.changed = refreshMenu;

export function onHello(d) {
  state.clockAhead = d.serverTime - Date.now();
  adopt(d.member && d.member.settings); // 끊긴 동안 다른 기기에서 바꾼 화면 설정
  if (d.member) onRole(d.member); // 끊긴 동안 관리자에서 빠졌거나 추가됐을 수 있다
  if (!state.fresh) catchUp(); // 끊긴 동안 온 입금 요청과 문의
  onFeedback({ unread: d.feedbackUnread }); // 끊긴 동안 온 답
  state.account = d.account;
  state.accounts = d.accounts || [];
  state.limits = d.limits;
  state.presence = d.presence;
  applyBlocks(d.blocks); // 끊긴 동안 다른 창에서 차단했으면 이미 받은 줄에서도 지운다
  const seen = new Set();
  for (const snap of d.sessions) { upsertSession(snap); seen.add(snap.entry.id); }
  for (const id of [...state.sessions.keys()]) if (!seen.has(id)) state.sessions.delete(id);
  if (state.fresh) { state.fresh = false; openFirst(); startBack(); } // 로그인하고(새로고침하고) 처음 받은 목록
  else if (state.selected && !state.sessions.has(state.selected)) select(null);
  if (JSON.stringify(d.license) !== JSON.stringify(state.license)) onLicense(d.license); // 끊긴 동안 이용 기간이 늘었거나 끝났다 (그대로면 다시 그리지 않는다 — 넣던 키가 지워지지 않게)
  renderAccount();
  renderList();
  renderSession();
  refreshWaypointList(); // 끊긴 동안 다른 창에서 바꿨을 수 있다
  checkVersion(); // 다시 연결됐으면 그동안 서버가 업데이트됐을 수 있다
}

/** me 의 계정 정보로 화면을 고친다 (계정 창을 열 때, 다른 창에서 연결한 계정이 보일 때) */
export function applyAccounts(me) {
  state.account = me.account;
  state.accounts = me.accounts || [];
  renderAccount();
  renderList();
  renderSessionHead();
}

// ------------------------------------------------------------ 그리기
export function renderAccount() {
  const a = state.account;
  if (!a) { $('acct').textContent = ''; return; } // 계정이 모두 다른 회원에게 옮겨 갔을 때
  $('acct').textContent = a.name;
}

function statusText(s) {
  const st = s.status;
  if (st.state === 'ONLINE' && st.onlineSinceMs) return t('접속 중 · ', 'Online · ') + duration(Date.now() - st.onlineSinceMs);
  if (st.state === 'WAITING_RECONNECT' && st.nextAttemptAtMs) {
    const left = Math.max(0, Math.round((st.nextAttemptAtMs - Date.now()) / 1000));
    return (st.message || t('재접속 대기', 'Waiting to reconnect')) + ' (' + left + t('초', 's') + ')';
  }
  return st.message || t('꺼짐', 'Off');
}

const dotClass = (s) => (s.status.state === 'ONLINE' ? 'online' : isActive(s) ? 'busy' : 'stopped');

/**
 * 이 서버를 클라우드 말고 어느 매체가 잡고 있는지 (클라우드는 점과 상태가 말해 준다). 같은 서버 주소라도 계정이 다르면 다른 잠수다 —
 * 이 줄의 것(sid)이거나, 주소가 같고 계정이 같은 것 (어느 한쪽이라도 계정을 모르면 예전처럼 주소만 본다).
 * 게임 → 폰 → 그 밖의 차례로 하나씩만: 갑자기 꺼졌다 다시 들어오면 앞의 표시가 사라질 때까지(150초) 둘이 온다. 폰이 둘이면 들어가 있는 쪽 (rest = 게임에 비켜 주고 쉬는 중)
 */
function holders(s) {
  const key = addressKey(s.entry.address);
  const found = state.presence.filter((p) => p.holder !== 'cloud' && (p.sid === s.entry.id || (p.key === key && (!p.account || !s.account || p.account === s.account))));
  return ['game', 'app', 'other'].map((kind) => found.find((p) => p.holder === kind && !p.rest) || found.find((p) => p.holder === kind)).filter(Boolean);
}
/** 폰의 이름 (서버가 주는 이름표는 "앱 · Galaxy S24") */
const phoneName = (label) => label.replace(/^앱 · /, '');
function holderText(p) {
  if (p.holder === 'app') return p.rest ? t('폰이 쉬는 중 — 게임이 끝나면 다시 잠수합니다', 'Your phone is waiting — it goes AFK again when you stop playing') : t(`폰에서 잠수 중 · ${phoneName(p.label)}`, `AFK on your phone · ${phoneName(p.label)}`);
  if (p.holder === 'game') return t('🖥 게임에서 플레이 중', '🖥 Playing in the game');
  return t('🖥 다른 클라이언트(PC 게임 등)에서 접속해 끊겼습니다', '🖥 Disconnected: joined from another client (e.g. PC)');
}

export function renderList() {
  renderLicenseBadge(); // 머리 줄의 동시 n/m
  const box = $('servers');
  box.replaceChildren();
  $('no-servers').hidden = state.sessions.size > 0;
  for (const [id, s] of state.sessions) {
    const row = el('div', 'server' + (id === state.selected ? ' on' : ''));
    row.append(el('span', 'dot ' + dotClass(s)));
    const body = el('div', 'grow');
    body.append(el('div', 'name', s.entry.name || s.entry.address), el('div', s.status.state === 'ONLINE' ? 'st on' : 'st', statusText(s)), el('div', 'addr', s.entry.address));
    if (!accountOf(s.account)) body.append(el('div', 'acct-need', t('계정 연결 필요', 'Account needed')));
    for (const p of holders(s)) body.append(el('div', 'where ' + p.holder, holderText(p)));
    const tags = el('div', 'tags');
    if (s.menu) tags.append(el('span', 'tag menu', t('메뉴 열림', 'Menu open')));
    if (s.death) tags.append(el('span', 'tag death', t('사망', 'Died')));
    if (tags.childElementCount) body.append(tags);
    row.append(body);
    row.onclick = () => pick(id);
    box.append(row);
  }
}

/** 사람이 목록에서 서버를 고르거나(null = 목록으로) 돌아갈 때. 폰의 옆으로 밀리는 움직임은 이때부터만 (사이트를 열 때는 안 움직이게) */
export function pick(id) {
  document.body.classList.add('slide');
  select(id);
}

export function select(id) {
  leaveServer();
  state.selected = id;
  if (id) { try { localStorage.setItem(LAST_SERVER, id); } catch (_) { /* 기억 못 해도 화면은 그대로 */ } }
  document.body.classList.toggle('viewing', !!id);
  renderList();
  renderSession();
  syncBack();
}

const LAST_SERVER = 'jamsu_last_server'; // 이 브라우저에서 마지막으로 본 서버 (3.9.0)

/**
 * 사이트를 열었을 때 보일 서버: 여러 칸 화면은 보던 서버 → 잠수 중인 첫 서버 → 첫 서버.
 * 한 칸 화면은 서버를 보다가 새로고침했을 때만 그 서버이고, 새로 열면 목록부터
 */
function openFirst() {
  let last = null;
  try { last = localStorage.getItem(LAST_SERVER); } catch (_) { /* 저장소를 못 쓰는 브라우저 */ }
  if (!state.sessions.has(last)) last = null;
  const ids = [...state.sessions.keys()];
  state.tab = 'chat';
  if (isWide()) select(last || ids.find((id) => isActive(state.sessions.get(id))) || ids[0] || null);
  else select(wasViewing ? last : null);
}

/** 서버 화면 전체를 그린다. 채팅은 다른 서버를 골랐을 때만 다시 그린다(chat.js drawChat) — force = 테마가 바뀌어 색을 다시 칠할 때 */
export function renderSession() {
  const s = state.sessions.get(state.selected);
  $('session').hidden = !s;
  $('empty').hidden = !!s;
  if (!s) { drawChat(null); return; }
  drawChat(state.selected);
  $('suggest').hidden = true;
  renderSessionHead();
  renderTabs();
  renderMenuNotice();
  renderDeath();
  showTab(state.tab);
}

export function renderSessionHead() {
  const s = state.sessions.get(state.selected);
  if (!s) return;
  $('s-name').textContent = s.entry.name || s.entry.address;
  $('s-status').textContent = statusText(s);
  // 이 서버에서 쓰는 마인크래프트 계정 (없으면 서버 설정에서 골라야 한다)
  const acc = accountOf(s.account);
  // "계정:" 글은 따로 두어 폰(560px 이하)에서는 숨긴다 — 상태와 한 줄이라 계정 이름이 말줄임에 잘리지 않게 (3.6.3)
  if (acc) $('s-acct').replaceChildren(el('span', 'acct-label', t('계정: ', 'Account: ')), acc.name);
  else $('s-acct').textContent = t('계정 연결 필요', 'Account needed');
  $('s-acct').className = 'small-text ' + (acc ? 'muted' : 'warn');
  $('s-dot').className = 'dot ' + dotClass(s);
  const b = $('btn-toggle');
  const w = busy.get(state.selected);
  const on = w ? !w.want : isActive(s);
  // 게임이나 폰을 끊고 시작할 때는 그쪽이 나올 때까지(8초쯤까지) 그렇게 적는다 — 나오면 presence 소식이 와서 다시 그린다
  const here = holders(s);
  const leaving = w && w.take && here.find((p) => p.holder !== 'other' && !p.rest);
  const label = w ? (on ? t('끊는 중', 'Stopping') : !leaving ? t('시작하는 중', 'Starting') : leaving.holder === 'app' ? t('폰 끊는 중', 'Stopping phone') : t('게임 끊는 중', 'Leaving game')) : on ? t('끊기', 'Disconnect') : t('시작', 'Start');
  if (b.textContent !== label) b.replaceChildren(...(w ? [bubbles()] : []), label);
  b.className = (on ? 'plain' : 'primary') + ' small';
  b.disabled = !!w;
  const sm = $('btn-smenu');
  sm.hidden = !(s.status.state === 'ONLINE' && s.status.serverMenu);
  sm.title = t('서버 메뉴', 'Server menu');
  sm.setAttribute('aria-label', sm.title);
  // 폰은 따로 한 줄 — 그 줄의 [끊기] 가 폰의 것임이 보이게
  const phone = here.find((p) => p.holder === 'app'), others = here.filter((p) => p !== phone);
  $('s-presence').hidden = others.length === 0;
  $('s-presence').textContent = others.map(holderText).join(' · ');
  $('s-phone').hidden = !phone;
  $('s-phone-text').textContent = phone ? holderText(phone) : '';
}

export function renderTabs() {
  const s = state.sessions.get(state.selected);
  const n = s ? s.players.players.length : 0;
  $('tab-players').textContent = $('side-players').textContent = t('접속자 ', 'Players ') + n;
}

/** 이 패널이 지금 보이는가 — 좁은 화면은 위 탭 하나. 넓은 화면은 채팅·지도가 늘 보이고, 3단은 지도 아래 탭 하나, 4칸은 상태가 늘 보이고 접속자·인벤토리 가운데 하나 */
export function shown(name) {
  if (!isWide()) return state.tab === name;
  if (name === 'chat' || name === 'move') return true;
  return isFour() ? name === 'status' || state.sideTab === name : state.lowTab === name;
}

/** 세션의 위 탭 버튼 — 운영자 화면의 탭(.admin-tab)도 data-tab 을 쓰므로 범위를 좁힌다 */
export const SESSION_TABS = '#session nav.tabs [data-tab]';

export function showTab(name, clicked) {
  const chatWasShown = !$('p-chat').hidden; // 화면 모양이 바뀐 뒤에 불려도 실제로 보이던 것을 보려고 DOM 에서
  state.tab = name;
  if (name === 'players' || name === 'inv') state.sideTab = state.lowTab = name;
  if (name === 'status') state.lowTab = name;
  for (const b of document.querySelectorAll(SESSION_TABS)) b.classList.toggle('on', b.dataset.tab === name);
  for (const b of document.querySelectorAll('[data-side]')) b.classList.toggle('on', shown(b.dataset.side));
  for (const p of ['chat', 'players', 'inv', 'status', 'move']) $('p-' + p).hidden = !shown(p);
  // 탭을 바꿔도 이동·웅크리기는 멈추지 않는다 (키는 어느 탭에서든 먹는다 — 손을 뗄 때 멈춤)
  if (shown('move')) renderMove();
  if (shown('inv')) renderInventory();
  if (shown('players')) renderPlayers();
  if (shown('status')) renderStatus();
  // 보이던 채팅의 탭을 다시 누르면 맨 아래로. 숨었다 다시 보이거나 화면 모양이 바뀔 때는 읽던 자리 그대로 (chat.js 가 칸 크기가 바뀔 때 되돌린다)
  if (clicked && name === 'chat' && chatWasShown) chatToBottom();
  placeToast();
}

let playersDrawn = null; // 마지막으로 그린 접속자 칸의 열쇠
const people = folds();

export function renderPlayers() {
  const s = state.sessions.get(state.selected);
  const box = $('p-players');
  // 바뀐 것이 없으면 다시 그리지 않는다 — 펼친 줄에 [차단]·[신고] 가 있어서 소식마다 새로 그리면 누르려던 버튼이 사라진다 (인벤토리와 같음).
  // 밝게/어둡게도 넣는다: 칭호 색은 배경에 맞춰 고른다
  const light = isLight();
  const me = s ? String((accountOf(s.account) || {}).name || '').toLowerCase() : '';
  const key = s ? JSON.stringify([state.selected, isEnglish(), light, isActive(s), s.players, state.blocks, me, glyphStamp()]) : null;
  if (key !== null && key === playersDrawn && box.childElementCount) return;
  playersDrawn = key;
  people.fresh();
  box.replaceChildren();
  if (!s) return;
  const pl = s.players;
  if (pl.header && pl.header.length) { const h = el('div', 'tabtext'); appendSpans(h, pl.header); box.append(h); }
  if (!pl.players.length) box.append(el('p', 'muted', isActive(s) ? t('접속자 목록을 아직 받지 못했습니다', 'No player list yet') : t('접속 중이 아닙니다', 'Not connected')));
  // 엔진이 이미 정렬해 보낸다(순서 값 큰 것 → 관전자는 뒤 → 이름) — 받은 순서 그대로
  for (const p of pl.players) {
    const face = el('span', 'face');
    const skin = (p.s || '').replace(/^http:/, 'https:');
    if (/^https:\/\/textures\.minecraft\.net\/texture\/[0-9a-f]+$/.test(skin)) face.style.backgroundImage = `url("${skin}")`;
    else face.textContent = (p.n || '?').slice(0, 1).toUpperCase();
    const name = el('span', 'fold-name');
    if (p.d && p.d.some((x) => x.t && x.t.trim())) appendSpans(name, p.d); else name.textContent = p.n;
    const blocked = isBlocked(p.n);
    const head = [face, name, ...(blocked ? [el('span', 'fold-mark', t('차단함', 'Blocked'))] : []), el('span', 'ping', p.p + 'ms')];
    // 누르면 [차단]·[신고] (이미 차단했으면 [해제]). 내 줄은 누를 것이 없다
    const buttons = () => {
      const b = el('button', 'small', blocked ? t('해제', 'Unblock') : t('차단', 'Block'));
      b.type = 'button';
      b.onclick = () => (blocked ? unblock(p.n) : confirmBlock(p.n, p.u || null));
      const r = el('button', 'small', t('신고', 'Report'));
      r.type = 'button';
      r.onclick = () => openReport({ sid: state.selected, name: p.n, uuid: p.u || null, line: null });
      const row = el('div', 'fold-btns');
      row.append(b, r);
      return [row];
    };
    // 열쇠는 UUID — 탭 목록을 꾸미는 플러그인은 이름이 같은 줄을 여럿 보낸다
    box.append(people.row(state.selected + '|' + (p.u || p.n), 'player', head, p.n.toLowerCase() === me ? null : buttons));
  }
  if (pl.footer && pl.footer.length) { const f = el('div', 'tabtext'); appendSpans(f, pl.footer); box.append(f); }
}

export function renderStatus() {
  const s = state.sessions.get(state.selected);
  const box = $('p-status');
  box.replaceChildren();
  if (!s) return;
  const v = s.vitals;
  const bar = (label, value, max, cls) => {
    const w = el('div', 'stat');
    const l = el('div', 'label');
    l.append(el('span', null, label), el('span', null, value));
    const b = el('div', 'bar ' + (cls || ''));
    const fill = el('i');
    fill.style.width = Math.max(0, Math.min(100, max)) + '%';
    b.append(fill);
    w.append(l, b);
    return w;
  };
  if (v) {
    const hp = Math.round(v.h * 10) / 10;
    box.append(bar(t('체력', 'Health') + (v.a > 0 ? t(` (+흡수 ${v.a})`, ` (+${v.a} absorption)`) : ''), `${hp} / ${v.m}`, (v.h / (v.m || 20)) * 100));
    box.append(bar(t('허기', 'Hunger'), `${v.f} / 20`, (v.f / 20) * 100, 'food'));
  } else {
    box.append(el('p', 'muted', t('접속하면 체력·허기가 보입니다', 'Health and hunger appear once connected')));
  }
  const kv = el('div', 'kv');
  const add = (k, val) => { if (val != null && val !== '') kv.append(el('span', null, k), el('span', null, String(val))); };
  const st = s.status;
  add(t('상태', 'State'), statusText(s));
  add(t('서버 주소', 'Address'), s.entry.address);
  add(t('서버 버전', 'Server version'), st.serverVersion);
  add(t('재접속', 'Reconnects'), st.reconnectCount ? t(`${st.reconnectCount}회`, `${st.reconnectCount}`) : null);
  if (s.traffic) add(t('데이터 (서버 컴퓨터)', 'Data (server side)'), bytes(s.traffic.rx + s.traffic.tx));
  if (s.death) add(t('마지막 사망', 'Last death'), hhmm(s.death.at) + ' · ' + deathText(s.death));
  add(t('실행 위치', 'Running on'), isActive(s) ? t('클라우드 (폰을 꺼도 유지됩니다)', 'Cloud (stays on when your phone is off)') : null);
  const e = s.entry;
  add(t('자동 재접속', 'Auto-reconnect'), e.autoReconnect ? (e.reconnectOnKick ? t('켜짐 (킥당해도 재접속)', 'On (also after kicks)') : t('켜짐', 'On')) : t('꺼짐', 'Off'));
  add(t('접속 후 자동 실행', 'Run after joining'), e.joinCommands.length ? e.joinCommands.join(' → ') : t('없음', 'None'));
  add(t('메뉴 자동 클릭', 'Menu auto-click'), e.autoClickRules.length ? t(`규칙 ${e.autoClickRules.length}개`, `${e.autoClickRules.length} rule(s)`) : t('없음', 'None'));
  box.append(kv);
  box.append(packSection(s.packs || []));
}

/** 리소스팩 그림 글자 묶음 — 앱 StatusPanel.showPacks 와 같은 글 (웹에는 '앱이 뒤에 있어 내림' 상태가 없다). 읽지 못한 그림·팩에 없는 글자는 이 브라우저에서 그리며 모은 것 */
function packSection(packs) {
  const w = el('div', 'packs');
  w.append(el('div', 'label', t('리소스팩 그림 글자 (칭호·아이콘)', 'Resource pack glyphs (titles, icons)')));
  let head, sub;
  if (!packs.length) {
    head = t('서버가 리소스팩을 보내지 않았습니다', 'The server did not send a resource pack');
    sub = t('리소스팩이 없는 서버는 칭호가 글자 그대로 보입니다', 'Without a resource pack, titles are shown as plain text');
  } else {
    const total = packs.reduce((n, p) => n + (p.state === 'ready' ? p.glyphs || 0 : 0), 0);
    head = packs.every((p) => p.state === 'off') ? t('꺼져 있음 (서버 설정에서 켤 수 있습니다)', 'Off (can be turned on in server settings)')
      : packs.some((p) => p.state === 'loading') ? t('받는 중…', 'Downloading…')
      : total > 0 ? t(`그림 글자 ${total}개 사용 중`, `Using ${total} glyphs`)
      : packs.some((p) => p.state === 'failed') ? t('불러오지 못함', 'Failed to load')
      : t('리소스팩에 그림 글자가 없습니다', 'The resource pack has no glyphs');
    const { broken, missing } = glyphDiag();
    const lines = [];
    if (broken.length) lines.push(t(`읽지 못한 그림 ${broken.length}개: `, `${broken.length} unreadable images: `) + broken.slice(0, 3).join(', '));
    if (missing.length) lines.push(t(`팩에 없는 글자 ${missing.length}개: `, `${missing.length} glyphs missing from pack: `) + missing.slice(0, 4).join(', '));
    for (const p of packs) {
      const report = p.report || '';
      const took = report.split('\n').find((x) => x.startsWith('받는 데') || x.startsWith('Download took'));
      const st = p.state === 'off' ? t('꺼짐', 'Off')
        : p.state === 'failed' ? t(`실패: ${p.note || ''}`, `Failed: ${p.note || ''}`)
        : p.state === 'loading' ? t('받는 중', 'Downloading')
        : t(`글자 ${p.glyphs || 0}개 · 글꼴 ${p.fonts || 0}개`, `${p.glyphs || 0} glyphs · ${p.fonts || 0} fonts`) + (took ? ' · ' + took : '');
      let line = `• ${st}\n  ${p.url}`;
      if (report && ((p.state === 'ready' && !p.glyphs) || missing.length)) line += t('\n  [팩 안 모습]\n  ', '\n  [Pack contents]\n  ') + report.replace(/\n/g, '\n  ');
      lines.push(line);
    }
    sub = lines.join('\n');
  }
  w.append(el('p', 'pack-head', head), el('p', 'pack-sub', sub));
  return w;
}

function deathText(d) {
  const parts = [];
  if (d.killer) parts.push(t('누구: ', 'Killer: ') + d.killer);
  if (d.cause) parts.push(t('원인: ', 'Cause: ') + d.cause);
  if (d.weapon) parts.push(t('무기: ', 'Weapon: ') + d.weapon);
  return parts.length ? parts.join(' · ') : (d.message || t('사망했습니다', 'You died'));
}

export function renderDeath() {
  const s = state.sessions.get(state.selected);
  const d = s && s.death;
  $('s-death').hidden = !d;
  if (d) $('s-death-text').textContent = t('사망 ', 'Died ') + hhmm(d.at) + ' · ' + deathText(d);
}

export function renderMenuNotice() {
  const s = state.sessions.get(state.selected);
  const m = s && s.menu;
  $('s-menu').hidden = !m;
  if (m) $('s-menu-text').textContent = t('서버 메뉴: ', 'Server menu: ') + (plain(m.title) || t('(제목 없음)', '(untitled)'));
  // 열어 둔 메뉴 창이 지금 떠 있으면 내용도 맞춘다. 다른 창으로 바뀌었으면(자동 클릭 확인 창, 그 뒤에 연 설정 창 등) 건드리지 않는다
  if (menuUp()) {
    if (m) openMenu();
    else {
      // 서버가 닫고 곧 다른 메뉴를 열 수 있다 (다이얼로그의 목록 → 고른 창): 그 메뉴는 창으로 바로
      showNext = { sid: state.selected, until: Date.now() + 1500 };
      closeDialog();
    }
  } else popUp();
}

/** 이때까지 새로 열린 메뉴는 알림 줄만이 아니라 메뉴 창으로 바로 보여 준다. was = 그때 이미 열려 있던 것 (화면에서만 닫아 둔 창) */
let showNext = { sid: null, until: 0 };
/** 열려 있는 메뉴의 번호. 서버 창은 제목이 같으면 같은 상자(w)에서 바뀌므로 창의 번호로 */
const menuKey = (s) => (s.window ? 'window ' + s.window.id : s.menu ? 'chest ' + s.menu.w : null);

/**
 * 메뉴를 열려고 했다(☰·NPC·명령어): 5초 안에 열린 메뉴는 창으로. 누르지 못했으면 on = false 로 없던 일로.
 * 화면에서만 닫아 둔 창이 있으면 다른 것으로 바뀔 때 보여 준다. 같은 창을 다시 연 것이면 바뀐 것이 없어 소식이 오지 않는다 → [again] 이면 1초 뒤에는 그 창이라도
 */
export function expectMenu(sid, on, again = true) {
  const mine = showNext = { sid, until: on ? Date.now() + 5000 : 0, was: on ? menuKey(state.sessions.get(sid)) : null };
  if (again && mine.was) setTimeout(() => { mine.was = null; popUp(); }, 1000);
}

function popUp() {
  const s = state.sessions.get(state.selected);
  if (!s || !s.menu || menuUp() || showNext.sid !== state.selected || Date.now() >= showNext.until || (showNext.was && showNext.was === menuKey(s))) return;
  showNext.until = 0;
  openMenu();
}

/** 서버 메뉴 (3.9.5) — 1.21.6+ 서버의 빠른 동작·일시 정지 화면 다이얼로그를 메뉴 창으로 연다 */
export function openServerMenu() {
  const sid = state.selected;
  if (!sid) return;
  expectMenu(sid, true);
  act(async () => {
    try {
      await api('POST', `servers/${sid}/menu/open`, {});
    } catch (e) {
      expectMenu(sid, false);
      throw e;
    }
  });
}

/**
 * 메뉴 창의 제목 — 창이 닫히거나 다른 창이 그 자리에 열리면 문서에서 떨어진다. 메뉴 창이 떠 있는지는 이것으로만 본다:
 * 창을 바꾸는 dialog() 와 확인 창의 버튼은 메뉴 창의 onClose 를 부르지 않아서 openMenu.sid 가 남는다
 */
let menuMark = null;
/** 고른 서버의 메뉴 창이 지금 떠 있는가 */
const menuUp = () => openMenu.sid === state.selected && !!menuMark && menuMark.isConnected;

/** 서버 창의 소식 (3.16.0): 통째로 오거나 바뀐 줄만 온다 */
function onWindow(d) {
  const s = state.sessions.get(d.sid);
  if (!s) return;
  s.window = readWindow(s.window, d.window);
  // 앞 모습이 달라 잇지 못했다 → 다시 붙어서 통째로 받는다 (10초에 한 번까지)
  if (d.window && 'from' in d.window && !s.window && Date.now() - rejoinedAt > 10_000) { rejoinedAt = Date.now(); startStream(); return; }
  // 창이 닫혔다는 소식은 메뉴가 닫혔다는 소식보다 먼저 온다 → 닫히는 사이에 버튼 목록이 번쩍하지 않게 잠깐 두고 본다
  if (d.sid === state.selected) { if (s.window) { refreshMenu(); popUp(); } else setTimeout(refreshMenu, 300); }
}
let rejoinedAt = 0;

const LIST_KEY = 'jamsu_window'; // 'list' = 서버 창도 버튼 목록으로 보겠다고 고름 (이 브라우저에서)
const listWanted = () => { try { return localStorage.getItem(LIST_KEY) === 'list'; } catch (_) { return false; } };
function wantList(on) {
  try { if (on) localStorage.setItem(LIST_KEY, 'list'); else localStorage.removeItem(LIST_KEY); } catch (_) { /* 저장소를 못 쓰는 브라우저 */ }
  openMenu();
}

/** 메뉴 창을 무엇으로 보여 줄까: {plan 그림(또는 받는 중), why 그림 대신 목록인 까닭, key 이것이 같으면 틀을 다시 만들지 않는다} */
function menuLook(sid, s) {
  const w = s.window;
  if (!w || w.why === 'empty') return { key: 'list' }; // 상자 메뉴, 또는 본문 없이 단추만 있는 서버 창
  if (!w.why && listWanted()) return { key: 'list wanted' };
  const plan = planWindow(sid, s);
  return plan.why ? { why: plan.why, key: 'list ' + plan.why } : { plan, key: 'picture ' + w.close };
}

/** 창 소식·그림이 왔다: 떠 있는 메뉴 창이 그림이면 이어서 그리고, 목록이면 보여 주는 방법이 바뀔 때만 다시 만든다 (누르던 단추가 사라지지 않게) */
function refreshMenu() {
  const s = state.sessions.get(state.selected);
  if (!menuUp() || !s || !s.menu || document.hidden) return;
  const look = menuLook(state.selected, s);
  if (look.plan || look.key !== openMenu.key) openMenu(look);
}

function menuTitle(h, m) {
  h.replaceChildren();
  appendSpans(h, m.title);
  if (!plain(m.title)) h.textContent = t('서버 메뉴', 'Server menu');
}

/** 서버가 띄운 메뉴 창(상자 화면)을 보여 주고 누를 수 있게 한다. 서버 창(다이얼로그)이면 게임 화면처럼 그리고, 그릴 수 없으면 버튼 목록으로 */
export function openMenu(ready) {
  const sid = state.selected;
  const s = state.sessions.get(sid);
  if (!s || !s.menu) return;
  const m = s.menu;
  const same = menuUp(); // 떠 있는 메뉴 창의 내용만 바뀜
  const look = ready && ready.key ? ready : menuLook(sid, s);
  if (same && look.plan && look.key === openMenu.key && pictureUp()) {
    menuTitle(menuMark, m);
    showPicture(look.plan, s.window);
    return;
  }
  openMenu.sid = sid;
  openMenu.key = look.key;
  const leave = [t('메뉴 닫기', 'Close menu'), 'ghost', () => {
    act(() => api('POST', `servers/${sid}/menu/close`, {}));
    if (!look.plan) closeDialog(); // 그림은 게임의 ESC 처럼: 서버가 닫거나 앞 창으로 바꿔 줄 때까지 그대로
  }];
  const hide = [t('창만 닫기', 'Hide'), 'plain', closeDialog];
  const footer = (d, ...more) => {
    const row = actions(d, ...more, leave, hide);
    if (s.window && !s.window.close) row.children[more.length].disabled = true; // ESC 로 닫을 수 없는 창 — 닫아도 바로 다시 열린다
  };
  dialog((d, close) => {
    dialog.onClose = () => { openMenu.sid = null; };
    const h = el('h2');
    menuMark = h;
    menuTitle(h, m);
    d.append(h);
    if (look.plan) {
      d.append(...buildPicture(sid));
      footer(d, [t('목록으로', 'List'), 'plain apart', () => wantList(true)]);
      return;
    }
    if (look.why) d.append(el('p', 'muted win-why', windowWhy(look.why)));
    // 서버 창(1.21.6+ 다이얼로그를 메뉴로 흉내 낸 것): 칸 번호·자동 클릭 추가는 빼고, 창의 글(종이)은 버튼이 아니라 글로 맨 위에 넓게
    const grid = el('div', m.dialog ? 'items dlg' : 'items');
    const items = m.items.filter((i) => i.slot < m.slots);
    if (!items.length) d.append(el('p', 'muted', t('메뉴에 아이템이 없습니다', 'This menu has no items')));
    for (const it of items) {
      if (m.dialog && it.id === 'minecraft:paper') {
        const txt = el('div', 'item text');
        const name = el('div');
        appendSpans(name, it.name);
        txt.append(name);
        if (it.lore && it.lore.length) {
          const lore = el('div', 'lore');
          it.lore.forEach((l, i) => { if (i) lore.append('\n'); appendSpans(lore, l); });
          txt.append(lore);
        }
        grid.append(txt);
        continue;
      }
      const b = el('button', 'item plain');
      b.type = 'button';
      if (!m.dialog) b.append(el('span', 'slot', '#' + it.slot));
      const name = el('div');
      appendSpans(name, it.name);
      if (!plain(it.name)) name.textContent = it.id;
      if (it.count > 1) name.append(' ×' + it.count);
      b.append(name);
      if (it.lore && it.lore.length) {
        const lore = el('div', 'lore');
        it.lore.forEach((l, i) => { if (i) lore.append('\n'); appendSpans(lore, l); });
        b.append(lore);
      }
      b.onclick = () => act(() => api('POST', `servers/${sid}/menu/click`, { slot: it.slot }));
      if (m.dialog) { grid.append(b); continue; }
      // 다음부터 이 메뉴가 열리면 자동으로 누르게 규칙에 넣는다 (앱에서 아이템을 길게 누르는 것과 같음)
      const auto = el('button', 'ghost auto', t('＋ 자동 클릭에 추가', '+ Add to auto-click'));
      auto.type = 'button';
      auto.onclick = () => addRule(sid, m, it);
      const wrap = el('div', 'itemwrap');
      wrap.append(b, auto);
      grid.append(wrap);
    }
    d.append(grid);
    footer(d, ...(look.key === 'list wanted' ? [[t('그림으로', 'Picture'), 'plain apart', () => wantList(false)]] : []));
  }, same);
  if (look.plan) showPicture(look.plan, s.window);
}
openMenu.sid = null;

/** 메뉴 자동 클릭 규칙을 하나 추가한다: "메뉴 제목 > 아이템 이름" */
export function addRule(sid, menu, item) {
  const s = state.sessions.get(sid);
  if (!s) return;
  const title = plain(menu.title).trim() || '*';
  const name = plain(item.name).trim();
  const rule = title + ' > ' + (name || '#' + item.slot);
  confirmBox(t('자동 클릭 규칙 추가', 'Add auto-click rule'),
    t(`다음부터 이 메뉴가 열리면 자동으로 누릅니다.\n\n${rule}\n\n(서버 설정에서 고치거나 지울 수 있습니다. 다음 접속부터 적용됩니다)`, `From now on this is clicked automatically when this menu opens.\n\n${rule}\n\n(Edit or delete it in the server settings. Applies from the next connection)`),
    t('추가', 'Add'), async () => {
      const rules = s.entry.autoClickRules.filter((r) => r !== rule).concat(rule).slice(-20);
      const r = await act(() => api('PUT', 'servers/' + sid, { ...s.entry, autoClickRules: rules }));
      if (r) toast(t('추가했습니다', 'Added'));
    });
}

// ------------------------------------------------------------ 동작
/**
 * 시작·끊기를 시켜 둔 서버 (3.9.0): sid → { want = 잠수 중이기를 바라는가, take = 게임·폰을 끊고 시작하는가, answered, timer }. 그동안 단추가 "시작하는 중"·"끊는 중" 으로 잠긴다.
 * 답이 왔고 상태도 바라던 쪽이면 풀고, 상태 소식이 늦어도 답이 온 지 2초 뒤에는 푼다. 거절되면 바로 푼다
 */
const busy = new Map();

async function order(sid, want, path, body) {
  const b = { want, take: !!body.take, answered: false, timer: 0 };
  busy.set(sid, b);
  renderSessionHead();
  try { await api('POST', `servers/${sid}/${path}`, body); } catch (e) { release(sid); throw e; }
  b.answered = true;
  b.timer = setTimeout(() => release(sid), 2000);
  settle(sid);
}

function settle(sid) {
  const b = busy.get(sid);
  if (b && b.answered && isActive(state.sessions.get(sid)) === b.want) release(sid);
}

function release(sid) {
  clearTimeout((busy.get(sid) || {}).timer);
  busy.delete(sid);
  renderSessionHead();
}

export async function toggle() {
  const sid = state.selected;
  const s = state.sessions.get(sid);
  if (!s || busy.has(sid)) return;
  if (isActive(s)) {
    confirmBox(t('연결 끊기', 'Disconnect'), t(`${s.entry.name || s.entry.address} 잠수를 끊을까요?`, `Stop AFK on ${s.entry.name || s.entry.address}?`), t('끊기', 'Disconnect'),
      () => act(() => order(sid, false, 'stop', {})));
    return;
  }
  await start(sid);
}

/** 폰 줄의 [끊기] (3.11.0): 폰에서 하는 잠수를 끝낸다 — 게임에 비켜 주고 쉬는 것도. 게임은 그대로 둔다 */
export function stopPhone() {
  const sid = state.selected, s = state.sessions.get(sid);
  const phone = s && holders(s).find((p) => p.holder === 'app');
  if (!phone) return;
  const server = s.entry.name || s.entry.address, name = phoneName(phone.label);
  confirmBox(t('연결 끊기', 'Disconnect'), t(`폰(${name})에서 하는 ${server} 잠수를 끊을까요?`, `Stop AFK on ${server} on your phone (${name})?`), t('끊기', 'Disconnect'),
    () => act(() => api('POST', `servers/${sid}/stop`, {})));
}

/** [opts] = { take = 그 서버의 게임·폰을 끊고, force = 다른 곳에서 접속 중일 수 있어도 }. 거절되면 묻고, 답한 것을 더해 다시 보낸다 */
export async function start(sid, opts = {}) {
  try {
    await order(sid, true, 'start', opts);
  } catch (e) {
    if (e.status === 401) { showLogin(); return; }
    if (e.code === 'in_use') {
      // 다른 매체에서 이미 이 서버에 접속 중
      const take = () => start(sid, { ...opts, take: true });
      if (e.data.canTake && current().takeNoAsk && !opts.take) take(); // 묻지 않는 것은 한 번만 — 그래도 누가 있다고 하면 묻는다
      else if (e.data.canTake) askTake(e.data, take);
      else if (e.data.canForce) confirmBox(t('다른 곳에서 접속 중일 수 있습니다', 'May be connected elsewhere'), e.message + '\n' + t('계속할까요?', 'Continue?'), t('그래도 시작', 'Start anyway'), () => start(sid, { ...opts, force: true }));
      else messageBox(t('이미 실행 중입니다', 'Already running'), e.message);
    } else {
      messageBox(t('시작할 수 없습니다', "Couldn't start"), e.message);
    }
  }
}

/** 게임(3.10.0)이나 폰(3.11.0)이 들어가 있는 서버의 잠수를 켤 때: 묻고 [take]. [holder]·[label] = 서버의 거절에 적힌 그쪽 */
function askTake({ holder, label }, take) {
  const [title, text] = holder === 'app'
    ? [t('클라우드에서 시작', 'Start in the cloud'), t(`폰(${phoneName(label)})에서 잠수 중입니다. 끊고 클라우드에서 시작할까요?`, `Your phone (${phoneName(label)}) is AFK on this server. Disconnect it and start AFK in the cloud?`)]
    : [t('게임에서 플레이 중입니다', 'Playing in the game'), t(`이 서버에서 게임을 하고 있습니다 (${label}). 게임을 끊고 잠수를 시작할까요?`, `You are playing on this server (${label}). Disconnect the game and start AFK?`)];
  dialog((d, close) => {
    const l = el('label', 'check');
    const never = el('input');
    never.type = 'checkbox';
    l.append(never, t('다음부터 묻지 않기', "Don't ask again"));
    d.append(el('h2', null, title), el('p', null, text), l);
    actions(d, [t('취소', 'Cancel'), 'ghost', close], [t('끊고 시작', 'Disconnect and start'), 'primary', () => {
      close();
      if (never.checked) change({ takeNoAsk: true });
      take();
    }]);
  });
}

export function editServer(sid) {
  const s = sid ? state.sessions.get(sid) : null;
  const e = s ? s.entry : { name: '', address: '', joinCommands: [], joinDelaySec: 3, joinIntervalSec: 3, autoReconnect: true, reconnectOnKick: true, autoClickRules: [], walkOnJoin: true };
  dialog((d, close) => {
    d.append(el('h2', null, s ? t('서버 설정', 'Server settings') : t('서버 추가', 'Add server')));
    const field = (label, node) => { d.append(el('label', null, label), node); return node; };
    const input = (value, ph) => { const i = el('input'); i.value = value || ''; i.placeholder = ph || ''; i.autocomplete = 'off'; return i; };
    const area = (lines, ph) => { const a = el('textarea'); a.value = (lines || []).join('\n'); a.placeholder = ph || ''; return a; };
    const check = (label, on) => { const l = el('label', 'check'); const c = el('input'); c.type = 'checkbox'; c.checked = on; l.append(c, label); d.append(l); return c; };
    const name = field(t('이름 (목록에 보이는 이름)', 'Name (shown in the list)'), input(e.name));
    const only = onlyServers();
    const address = field(t('주소', 'Address'), input(e.address, only ? only.split(', ')[0] : 'play.example.kr'));
    if (only) d.append(el('p', 'hint', t(`지금 클라우드 잠수는 ${only} 에서만 됩니다. 다른 서버는 넣어 두면 연결한 앱에서 폰으로 잠수할 수 있습니다`, `Cloud AFK currently works only on ${only}. Other servers can be saved here and used from the linked app on your phone`)));
    // 이 서버에서 쓸 마인크래프트 계정 (지금 계정, 없으면 첫 계정)
    let acct = null;
    if (state.accounts.length) {
      acct = el('select');
      for (const a of state.accounts) {
        const o = el('option', null, a.name + (a.needsLogin ? t(' (다시 로그인 필요)', ' (sign in again)') : ''));
        o.value = a.uuid;
        acct.append(o);
      }
      acct.value = accountOf(s && s.account) ? s.account : state.accounts[0].uuid;
      field(t('마인크래프트 계정', 'Minecraft account'), acct);
      if (s && isActive(s)) {
        acct.disabled = true;
        d.append(el('p', 'hint', t('잠수 중에는 계정을 바꿀 수 없습니다. 먼저 끊어 주세요', "You can't change the account during AFK. Disconnect first")));
      }
    }
    const version = field(t('버전 (비워 두면 자동 감지)', 'Version (blank = auto-detect)'), input(e.fixedVersion, t('자동', 'Auto')));
    const cmds = field(t('접속 후 자동 실행 (한 줄에 하나)', 'Run after joining (one per line)'), area(e.joinCommands, '/잠수'));
    d.append(el('p', 'hint', t('접속 중에 서버가 로비로 옮겨도 알아채고 다시 보냅니다 (/ 로 시작하는 것만)', "If the server moves you to the lobby while you're connected, the ones starting with / are sent again")));
    const delay = field(t('첫 명령어까지 기다릴 시간(초)', 'Delay before the first command (s)'), input(String(e.joinDelaySec)));
    const interval = field(t('명령어 사이 간격(초)', 'Interval between commands (s)'), input(String(e.joinIntervalSec)));
    const rules = field(t('메뉴 자동 클릭 (메뉴 제목 > 아이템 이름)', 'Menu auto-click (menu title > item name)'), area(e.autoClickRules, t('리소스팩 > 적용', 'Resource pack > Apply')));
    delay.inputMode = 'numeric'; interval.inputMode = 'numeric';
    d.append(el('label', null, ''));
    const reconnect = check(t('끊기면 자동 재접속', 'Auto-reconnect when disconnected'), e.autoReconnect);
    const kick = check(t('킥당해도 재접속', 'Reconnect after being kicked'), e.reconnectOnKick);
    const walk = check(t('들어가면 한두 걸음 걷기', 'Take a step or two after joining'), e.walkOnJoin);
    // 새 서버는 설정 창의 "새 서버 기본값" 으로 시작한다
    const glyphs = check(t('리소스팩 그림 글자(칭호·아이콘) 표시', 'Show resource pack glyphs (titles, icons)'), s ? s.packGlyphs !== false : current().newPackGlyphs !== false);
    if (s && isActive(s)) d.append(el('p', 'hint', t('바뀐 설정은 다음 접속부터 적용됩니다 (그림 글자 표시는 바로)', 'Changes apply from the next connection (glyph display changes right away)')));
    const lines = (a) => a.value.split('\n').map((x) => x.trim()).filter(Boolean);
    const buttons = [[t('취소', 'Cancel'), 'ghost', close], [t('저장', 'Save'), 'primary', async () => {
      if (!address.value.trim()) { toast(t('서버 주소를 입력해 주세요', 'Please enter the server address')); return; }
      const id = sid || 'w' + Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
      const r = await act(() => api('PUT', 'servers/' + id, {
        name: name.value.trim(), address: address.value.trim(), fixedVersion: version.value.trim() || undefined,
        joinCommands: lines(cmds), joinDelaySec: parseInt(delay.value, 10) || 0, joinIntervalSec: parseInt(interval.value, 10) || 0,
        autoReconnect: reconnect.checked, reconnectOnKick: kick.checked, autoClickRules: lines(rules), walkOnJoin: walk.checked, packGlyphs: glyphs.checked,
        account: acct && !acct.disabled ? acct.value : undefined, // 잠수 중이면 보내지 않음 (서버가 있던 계정을 그대로 둔다)
      }));
      if (r) { close(); if (!sid) setTimeout(() => select(id), 150); }
    }]];
    if (s) buttons.unshift([t('삭제', 'Delete'), 'danger apart', () => {
      confirmBox(t('서버 삭제', 'Delete server'), t(`${e.name || e.address} 을(를) 지울까요? 잠수 중이면 끊깁니다.`, `Delete ${e.name || e.address}? AFK will stop if running.`), t('삭제', 'Delete'),
        () => act(() => api('DELETE', 'servers/' + sid)), true);
    }]);
    actions(d, ...buttons);
  });
}
