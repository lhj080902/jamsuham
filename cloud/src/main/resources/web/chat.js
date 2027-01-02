// 채팅 줄 그리기와 보내기. 찾기는 브라우저의 Ctrl+F 에 맡긴다 (3.3.0 사용자 결정 — 따로 검색 칸을 두지 않음).
import { $, el, t, hhmm, confirmBox, copyText, plain, placeToast } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { playerCompletion, applyCompletion, MAX_CHIPS } from './complete.js';
import { wireLineMenu } from './linemenu.js';
import { openChatLog } from './chatlog.js';
import { drawSpans, glyphHooks } from './glyphs.js';
import { isLight } from './settings.js';
import { expectMenu } from './session.js';

/** 브라우저에 남기는 줄 수 (서버가 다시 보내 주는 것은 1,500줄) */
export const MAX_LINES = 10000;

let shownSid = null; // 채팅 칸에 그려 둔 서버
// 그 서버의 아직 안 그린 새 줄 — 한 장면에 한 번 몰아서 그린다 (바쁜 서버에서 줄마다 그리면 1만 줄 칸을 줄마다 다시 배치한다)
let queue = [];
let frame = 0;
/** 읽던 자리: 맨 아래였는가, 아니면 칸 맨 위에 걸친 줄과 그 줄이 칸 위에서 떨어진 거리(px) */
const reading = { bottom: true, node: null, offset: 0 };
let missed = 0; // 위를 읽는 동안 온 줄 수 (▼ 단추에)
/** 읽던 자리를 맞춘 칸 크기 — 크기가 바뀌고 아직 맞추기 전에 생긴 스크롤(브라우저가 끝을 당긴 것)은 읽던 자리로 치지 않는다 */
const fitted = { w: -1, h: -1 };
/** 칸에 그린 줄(.line) → 그 줄의 자료 (줄 메뉴·지우기가 쓴다) */
const lineOf = new WeakMap();

export function addLine(d) {
  const s = state.sessions.get(d.sid);
  if (!s || d.seq <= s.lastSeq) return; // 다시 붙을 때 겹쳐 온 줄
  s.lastSeq = d.seq;
  s.lines.push(d);
  if (s.lines.length > MAX_LINES) s.lines.shift();
  if (d.sid !== shownSid) return;
  queue.push(d);
  if (queue.length > MAX_LINES) queue.shift(); // 창이 뒤에 있어 그리지 못하는 동안 (requestAnimationFrame 이 쉰다)
  if (!frame) frame = requestAnimationFrame(flush);
}

const atBottom = (box) => box.scrollHeight - box.scrollTop - box.clientHeight < 60;
const toBottom = (box) => { box.scrollTop = box.scrollHeight; };
/** 크기를 맞춘 채 보이는가 (숨어 있으면 — 좁은 화면의 다른 탭 — 잴 수 없다) */
const measurable = (box) => box.clientHeight > 0 && box.clientWidth === fitted.w && box.clientHeight === fitted.h;

/** 칸 맨 위에 걸친 줄의 번호, 줄이 없으면 -1 (offsetTop 은 #chat 기준 — style.css 의 position: relative) */
function topIndex(box) {
  const rows = box.children;
  const y = box.scrollTop;
  let lo = 0, hi = rows.length - 1, found = -1;
  while (lo <= hi) {
    const mid = (lo + hi) >> 1;
    if (rows[mid].offsetTop + rows[mid].offsetHeight > y) { found = mid; hi = mid - 1; } else lo = mid + 1;
  }
  return found;
}

function flush() {
  frame = 0;
  const items = queue;
  queue = [];
  if (!items.length) return;
  const box = $('chat');
  const live = measurable(box);
  const bottom = live ? atBottom(box) : reading.bottom;
  const drop = Math.max(0, box.childElementCount + items.length - MAX_LINES);
  // 앞에서 줄이 빠지는데 위로 올려 읽는 중이면: 남는 줄 가운데 칸 맨 위에 걸친 줄(그 줄도 빠지면 남는 첫 줄)을 제자리에 둔다.
  // 브라우저의 스크롤 고정(overflow-anchor)은 끄고 직접 한다 — 사파리에 없고, 같이 돌면 두 번 당긴다
  let anchor = null, offset = 0;
  if (live && !bottom && drop) {
    const i = Math.max(topIndex(box), drop);
    if (i < box.childElementCount) { anchor = box.children[i]; offset = anchor.offsetTop - box.scrollTop; }
  }
  const frag = document.createDocumentFragment();
  for (const d of items) frag.append(lineNode(d));
  box.append(frag);
  for (let i = 0; i < drop; i++) box.firstElementChild.remove();
  if (!bottom) { missed += items.length; renderDown(); }
  if (!live) return; // 보이거나 크기를 맞출 때 restore 가 읽던 자리로 되돌린다
  if (bottom) toBottom(box);
  else if (anchor) box.scrollTop = anchor.offsetTop - offset;
  else if (drop) box.scrollTop = 0;
}

/** 스크롤할 때마다 읽던 자리를 적어 둔다 */
function remember() {
  const box = $('chat');
  if (!measurable(box)) return;
  reading.bottom = atBottom(box);
  reading.node = null;
  renderDown();
  if (reading.bottom) return;
  const i = topIndex(box);
  if (i < 0) return;
  reading.node = box.children[i];
  reading.offset = reading.node.offsetTop - box.scrollTop;
}

/** ▼ 맨 아래로 (3.9.0): 위를 읽는 동안만 보이고, 그동안 온 줄이 있으면 그 수도. 스크롤할 때마다 부르므로 바뀔 때만 손댄다 */
function renderDown() {
  if (reading.bottom) missed = 0;
  const b = $('chat-down');
  const text = missed ? t('▼ 새 채팅 ', '▼ New chat ') + (missed > 999 ? '999+' : missed) : t('▼ 맨 아래로', '▼ To the bottom');
  if (b.textContent !== text) b.textContent = text;
  if (b.hidden === reading.bottom) return;
  b.hidden = reading.bottom;
  placeToast();
}

/** 칸 크기가 바뀌면(창 크기·화면 모양·숨었다 보임) 적어 둔 읽던 자리로 — 맨 아래였으면 맨 아래 */
function restore() {
  const box = $('chat');
  fitted.w = box.clientWidth;
  fitted.h = box.clientHeight;
  if (!box.clientHeight) return;
  if (reading.bottom) toBottom(box);
  else if (reading.node && reading.node.isConnected) box.scrollTop = reading.node.offsetTop - reading.offset;
  else box.scrollTop = 0; // 보던 줄까지 앞에서 빠졌다
}

/** 줄의 글자만 (시간 없이) — 쓴 사람 짐작·복사·신고에 */
export const lineText = (d) => plain(d.spans);

/** 줄 칸(.line) → 그 줄의 자료 */
export const lineData = (row) => lineOf.get(row) || null;

/**
 * 받은 줄 가운데 pred 에 맞는 것을 지운다 (숨기기·차단). 그 서버를 그려 두었으면 칸에서도 지우고,
 * 위로 올려 읽는 중이면 칸 맨 위에 걸친 줄(그 줄도 지워지면 그 다음 남는 줄)을 제자리에 둔다 — flush 와 같은 방법
 */
export function removeLines(sid, pred) {
  const s = state.sessions.get(sid);
  if (!s) return;
  let j = 0;
  for (const d of s.lines) if (!pred(d)) s.lines[j++] = d;
  s.lines.length = j;
  if (sid !== shownSid) return;
  queue = queue.filter((d) => !pred(d));
  const box = $('chat');
  const gone = new Set();
  for (const row of box.children) { const d = lineOf.get(row); if (d && pred(d)) gone.add(row); }
  if (!gone.size) return;
  const live = measurable(box);
  const bottom = live ? atBottom(box) : reading.bottom;
  let anchor = null, offset = 0;
  if (live && !bottom) {
    let i = topIndex(box);
    while (i >= 0 && i < box.childElementCount && gone.has(box.children[i])) i++;
    if (i >= 0 && i < box.childElementCount) { anchor = box.children[i]; offset = anchor.offsetTop - box.scrollTop; }
  } else if (!live && reading.node && gone.has(reading.node)) {
    // 숨어 있는 동안 읽던 줄이 지워지면 그 다음 남는 줄을 읽던 줄로 (없으면 앞의 남는 줄)
    let n = reading.node.nextElementSibling;
    while (n && gone.has(n)) n = n.nextElementSibling;
    if (!n) { n = reading.node.previousElementSibling; while (n && gone.has(n)) n = n.previousElementSibling; }
    reading.node = n;
  }
  for (const row of gone) row.remove();
  if (!live) return;
  if (bottom) toBottom(box);
  else if (anchor) box.scrollTop = anchor.offsetTop - offset;
}

/** fn 이 줄 높이를 바꿔도(늦게 온 그림 글자, 화면 설정의 글자 크기·디자인) 읽던 자리 그대로 — 칸 맨 위의 줄을 같은 거리에, 맨 아래였으면 맨 아래 */
export function keepReading(fn) { remember(); fn(); restore(); }

/** 읽던 자리 지키기, 줄 메뉴(오른쪽 클릭·길게 누르기), 채팅 기록 창 단추를 건다 (시작할 때 한 번) */
export function wireChat() {
  const box = $('chat');
  box.addEventListener('scroll', remember, { passive: true });
  new ResizeObserver(restore).observe(box);
  // 늦게 온 그림 글자가 줄 안에 들어가 줄 높이가 바뀌어도 읽던 자리 그대로 (줄 칸은 그대로라 칸 기준으로 적어 둔 자리가 맞다)
  glyphHooks.keep = keepReading;
  glyphHooks.ink = (rgb) => (dark() ? null : parseInt(readable(rgb).slice(1), 16));
  wireLineMenu(box);
  $('btn-chatlog').onclick = () => openChatLog(state.selected);
  $('chat-down').onclick = chatToBottom;
}

/**
 * 고른 서버의 채팅을 칸에 그린다(맨 아래로). 그 서버를 이미 그려 두었으면 그대로 둔다 — 실시간 연결이 다시 붙어 hello 가 와도,
 * 언어·화면 설정을 바꿔도 읽던 자리를 잃지 않게 (밝게/어둡게가 바뀌어 색을 다시 고를 때는 redrawChat)
 */
export function drawChat(sid) {
  if (sid === shownSid) { renderDown(); return; } // (언어가 바뀌었을 수 있다)
  shownSid = sid;
  queue = [];
  const box = $('chat');
  const s = sid != null ? state.sessions.get(sid) : null;
  const frag = document.createDocumentFragment();
  if (s) for (const d of s.lines) frag.append(lineNode(d));
  box.replaceChildren(frag);
  chatToBottom();
}

/**
 * 그려 둔 서버의 줄을 모두 다시 그린다 (그림 글자 표가 바뀜 — 그림이 생기거나 사라져 줄 높이가 바뀐다).
 * 맨 아래였으면 맨 아래로, 아니면 칸 맨 위에 걸친 줄을 같은 자료로 새로 그린 줄로 바꿔 같은 거리에 둔다 (숨어 있으면 읽던 자리만 새 줄로)
 */
export function redrawChat() {
  if (shownSid == null || shownSid !== state.selected) return;
  const box = $('chat');
  const live = measurable(box);
  let bottom = reading.bottom;
  let top = null;
  let offset = reading.offset;
  if (live) {
    bottom = atBottom(box);
    const i = bottom ? -1 : topIndex(box);
    if (i >= 0) { top = box.children[i]; offset = top.offsetTop - box.scrollTop; }
  } else if (!bottom) top = reading.node;
  const topData = top ? lineOf.get(top) : null;
  let target = null;
  const frag = document.createDocumentFragment();
  for (const row of box.children) {
    const d = lineOf.get(row);
    if (!d) continue;
    const n = lineNode(d);
    if (d === topData) target = n;
    frag.append(n);
  }
  box.replaceChildren(frag);
  if (!live) {
    if (!bottom) reading.node = target; // 보일 때 restore 가 이 줄을 같은 거리에 둔다
    return;
  }
  if (bottom) toBottom(box);
  else if (target) box.scrollTop = target.offsetTop - offset;
  remember(); // 자리가 그대로면 scroll 소식이 오지 않는다 — 떨어져 나간 옛 줄을 읽던 줄로 들고 있지 않게
}

/** 맨 아래로 (서버를 골랐을 때, ▼ 단추, 보이던 채팅 탭을 다시 눌렀을 때) */
export function chatToBottom() {
  reading.bottom = true;
  reading.node = null;
  renderDown();
  toBottom($('chat'));
}

const dark = () => !isLight();

/** 채팅 색이 배경과 너무 비슷하면 읽을 수 있게 바꾼다 (앱의 Palette.readable 과 같은 규칙) */
export function readable(rgb) {
  const r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
  const lum = 0.299 * r + 0.587 * g + 0.114 * b;
  let c = rgb;
  if (dark()) { if (lum < 70) c = 0xB0B8C4; }
  else if (lum > 200) c = 0x4A5566;
  else if (rgb === 0xFFFF55) c = 0xB8860B;
  else if (rgb === 0x55FFFF) c = 0x008B8B;
  else if (rgb === 0x55FF55) c = 0x2E8B2E;
  return '#' + c.toString(16).padStart(6, '0');
}

/** 색·굵기·클릭 동작이 있는 글자 조각들을 [parent] 에 붙인다 (리소스팩 그림 글자는 고른 서버의 표가 있으면 그림으로 — glyphs.js) */
export function appendSpans(parent, spans, clickable) {
  drawSpans(parent, spans, clickable, spanEl);
}

/** 조각 하나의 칸: 색(배경에 맞춰 읽을 수 있게)·굵게·기울임·설명·누르기. 글자와 그림 글자는 glyphs.js 가 넣는다 */
function spanEl(sp, clickable) {
  const e = el('span');
  if (sp.c != null) e.style.color = readable(sp.c);
  if (sp.b) e.style.fontWeight = '700';
  if (sp.i) e.style.fontStyle = 'italic';
  if (sp.h) e.title = sp.h;
  if (clickable && sp.ck) {
    e.classList.add('click');
    e.classList.toggle('link', sp.ck.a === 'OPEN_URL');
    e.onclick = () => clickAction(sp.ck);
  }
  return e;
}

export function clickAction(ck) {
  const v = ck.v || '';
  if (ck.a === 'OPEN_URL') {
    if (!/^https?:\/\//i.test(v)) return;
    confirmBox(t('링크 열기', 'Open link'), v, t('열기', 'Open'), () => window.open(v, '_blank', 'noopener,noreferrer'));
  } else if (ck.a === 'RUN_COMMAND') {
    // 누르는 순간 내 이름으로 나가는 것은 명령어("/…")뿐 — 그 밖은 보내지 않고 입력칸에 넣는다, 보낼지는 사람이 정한다 (엔진 ClickRules.commandToRun 과 같음)
    const cmd = v.trim();
    if (cmd.startsWith('/')) confirmBox(t('보내기', 'Send'), cmd, t('보내기', 'Send'), () => sendChat(cmd));
    else { $('input').value = v; $('input').focus(); }
  } else if (ck.a === 'SUGGEST_COMMAND') {
    $('input').value = v;
    $('input').focus();
  } else if (ck.a === 'COPY') {
    copyText(v);
  }
}

export function lineNode(d) {
  const row = el('div', 'line ' + (d.kind === 'SYSTEM' ? 'system' : d.kind === 'ERROR' ? 'error' : ''));
  row.append(el('span', 'time', hhmm(d.t)));
  appendSpans(row, d.spans, true);
  lineOf.set(row, d);
  return row;
}

export async function sendChat(text) {
  const sid = state.selected;
  const s = state.sessions.get(sid);
  const v = (text || '').trim();
  if (!s || !v) return false;
  // 명령어로 연 서버 창(/메뉴)은 바로 보여 준다. 창 소식이 답보다 먼저 올 수 있어서 보내기 전에. 말이 붙은 명령어(/w 친구 안녕)로는 화면에서만 닫아 둔 창을 도로 띄우지 않는다
  if (v.startsWith('/')) expectMenu(sid, true, !v.includes(' '));
  const r = await act(() => api('POST', `servers/${sid}/chat`, { text: v }));
  if (!r) return false;
  // 비밀번호가 든 명령어(/login 등)는 입력 기록(↑)에 남기지 않는다 — 서버가 판단해 알려 준다 (화면의 '나: …' 줄은 서버가 가려서 보냄)
  if (!r.sensitive) {
    s.history = s.history.filter((x) => x !== v);
    s.history.push(v);
    if (s.history.length > 50) s.history.shift();
  }
  s.historyAt = -1;
  return true;
}

let suggestSeq = 0;
let suggestTimer = 0;

/** 치다가 0.25초 멈추면 추천을 저절로 (앱과 같음) — 입력창의 input 이벤트마다 */
export function scheduleSuggest() {
  cancelSuggest();
  if ($('input').value) suggestTimer = setTimeout(() => suggest('auto'), 250);
}

/** 기다리던 추천과 이미 보낸 추천 요청의 답을 버리고 버튼을 숨긴다 (글을 보냈을 때, ▲▼ 로 바꿨을 때, Tab 으로 바로 물을 때) */
export function cancelSuggest() {
  clearTimeout(suggestTimer);
  suggestSeq++;
  $('suggest').hidden = true;
}

/**
 * 추천 버튼을 띄운다. mode 'auto' = 치다가 멈췄을 때(실패해도 알림 없음), 'tab' = Tab 키.
 * 명령어는 마인크래프트 서버의 추천 — 비었고 인자 자리면 접속자 닉네임(저절로는 1글자부터).
 * 일반 채팅은 마지막 단어를 접속자 닉네임으로(저절로는 2글자부터, Tab 이면 0글자부터).
 */
export async function suggest(mode) {
  const sid = state.selected;
  const s = state.sessions.get(sid);
  if (!s) return;
  const auto = mode === 'auto';
  const input = $('input');
  const text = input.value;
  const seq = ++suggestSeq;
  const names = ((s.players && s.players.players) || []).map((p) => p.n);
  let r;
  if (text.startsWith('/')) {
    const ask = () => api('POST', `servers/${sid}/suggest`, { text });
    r = auto ? await ask().catch(() => undefined) : await act(ask);
    if (!r || !r.matches.length) r = text.includes(' ') ? playerCompletion(text, names, auto ? 1 : 0) : null;
  } else {
    r = playerCompletion(text, names, auto ? 2 : 0);
  }
  // 기다리는 사이 더 쳤거나, 다른 서버로 옮겼거나, 더 새 요청이 있으면 이 답은 버린다
  if (seq !== suggestSeq || state.selected !== sid || input.value !== text) return;
  const box = $('suggest');
  box.replaceChildren();
  if (!r || !r.matches.length) { box.hidden = true; return; }
  for (const m of r.matches.slice(0, MAX_CHIPS)) {
    const b = el('button', 'plain', m);
    b.type = 'button';
    b.onclick = () => {
      box.hidden = true;
      if (input.value !== text) return; // 버튼을 띄운 뒤 글이 바뀌었으면 옛 범위로 바꾸지 않는다
      input.value = applyCompletion(text, r, m);
      input.focus();
    };
    box.append(b);
  }
  box.hidden = false;
}
