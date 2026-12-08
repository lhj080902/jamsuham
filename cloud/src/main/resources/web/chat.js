// 채팅 줄 그리기와 보내기.
import { $, el, t, hhmm, confirmBox, copyText } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { playerCompletion, applyCompletion, MAX_CHIPS } from './complete.js';

export const MAX_LINES = 1500;

export function addLine(d) {
  const s = state.sessions.get(d.sid);
  if (!s || d.seq <= s.lastSeq) return; // 다시 붙을 때 겹쳐 온 줄
  s.lastSeq = d.seq;
  s.lines.push(d);
  if (s.lines.length > MAX_LINES) s.lines.splice(0, s.lines.length - MAX_LINES);
  if (d.sid !== state.selected) return;
  const box = $('chat');
  const atBottom = box.scrollHeight - box.scrollTop - box.clientHeight < 60;
  box.append(lineNode(d));
  while (box.childElementCount > MAX_LINES) box.firstElementChild.remove();
  if (atBottom) box.scrollTop = box.scrollHeight;
}

const dark = () => !window.matchMedia('(prefers-color-scheme: light)').matches;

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

/** 색·굵기·클릭 동작이 있는 글자 조각들을 [parent] 에 붙인다 */
export function appendSpans(parent, spans, clickable) {
  for (const sp of spans || []) {
    if (!sp.t) continue; // 리소스팩 그림 글자(g)는 웹에서는 그리지 않는다
    const e = el('span', null, sp.t);
    if (sp.c != null) e.style.color = readable(sp.c);
    if (sp.b) e.style.fontWeight = '700';
    if (sp.i) e.style.fontStyle = 'italic';
    if (sp.h) e.title = sp.h;
    if (clickable && sp.ck) {
      e.classList.add('click');
      e.onclick = () => clickAction(sp.ck);
    }
    parent.append(e);
  }
}

export function clickAction(ck) {
  const v = ck.v || '';
  if (ck.a === 'OPEN_URL') {
    if (!/^https?:\/\//i.test(v)) return;
    confirmBox(t('링크 열기', 'Open link'), v, t('열기', 'Open'), () => window.open(v, '_blank', 'noopener,noreferrer'));
  } else if (ck.a === 'RUN_COMMAND') {
    confirmBox(t('보내기', 'Send'), v, t('보내기', 'Send'), () => sendChat(v));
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
  return row;
}

export async function sendChat(text) {
  const sid = state.selected;
  const s = state.sessions.get(sid);
  const v = (text || '').trim();
  if (!s || !v) return false;
  const r = await act(() => api('POST', `servers/${sid}/chat`, { text: v }));
  if (!r) return false;
  s.history = s.history.filter((x) => x !== v);
  s.history.push(v);
  if (s.history.length > 50) s.history.shift();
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
