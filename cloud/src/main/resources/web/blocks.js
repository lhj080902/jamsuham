// 차단 목록 (3.3.0): 회원 단위로 서버에 있다 — 그 회원의 모든 서버·모든 화면이 같이 본다.
// 새 채팅 줄은 서버가 거르고(엔진 ChatAuthor 와 같은 규칙), 화면은 차단이 늘 때 이미 받은 줄을 지운다(서버가 다시 보내 주는 1,500줄 밖의 줄도).
import { el, t, dialog, actions, confirmBox } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { isFrom } from './author.js';
import { removeLines, lineText } from './chat.js';
import { renderPlayers, shown } from './session.js';

const lower = (n) => String(n || '').toLowerCase();
/** 계정 창의 "차단한 사용자" 목록 칸 (열려 있으면 차단이 바뀔 때 다시 채운다) */
let listBox = null;

/** 이 이름을 차단했는가 (대소문자 무시) */
export const isBlocked = (name) => state.blocks.some((b) => lower(b.name) === lower(name));

/**
 * 받은 줄을 지울 때 기준으로 삼은 차단 이름(소문자) — 실시간 소식(hello·blocks)으로만 바꾼다.
 * 서버는 차단하기 전에 받은 그 사람의 줄을 blocks 소식보다 먼저 보낸다. 차단의 답(POST)은 다른 연결로 와서 그 줄들보다 먼저 올 수 있으므로,
 * 답으로 지우면 그 뒤에 도착한 줄이 남는다 (3.3.0 검토 I2) — 지우는 것은 소식이 올 때
 */
let applied = new Set();

const cleanList = (list) => (Array.isArray(list) ? list.filter((b) => b && typeof b.name === 'string') : []);

/** 보이는 차단 목록(접속자 줄의 버튼·계정 창)만 바꾼다 — 차단·해제의 답 */
function showBlocks(list) {
  state.blocks = cleanList(list);
  if (state.selected && shown('players')) renderPlayers();
  if (listBox && listBox.isConnected) fillList(listBox);
}

/**
 * 실시간 소식(hello·blocks)의 차단 목록. 새로 차단한 이름이 있으면 모든 서버의 받은 줄에서
 * 그 사람의 채팅 줄을 지운다 — 이미 있던 이름의 줄은 그때 지웠고 그 뒤로는 서버가 걸러서 보낸다
 */
export function applyBlocks(list) {
  const next = cleanList(list);
  const added = next.map((b) => b.name).filter((n) => !applied.has(lower(n)));
  applied = new Set(next.map((b) => lower(b.name)));
  if (added.length) {
    const theirs = (d) => { if (d.kind !== 'CHAT') return false; const text = lineText(d); return added.some((n) => isFrom(text, n)); };
    for (const sid of state.sessions.keys()) removeLines(sid, theirs);
  }
  showBlocks(next);
}

/** 차단한다 (이미 했으면 그대로 성공). 받은 줄은 뒤이어 오는 blocks 소식이 지운다 */
export async function block(name, uuid) {
  const r = await act(() => api('POST', 'blocks', { name, uuid: uuid || undefined }));
  if (r) showBlocks(r.blocks);
  return !!r;
}

/** 물어본 뒤 차단 — 그 사람의 채팅이 이 회원의 모든 화면에서 사라진다 (앱 ChatPanel.confirmBlock 과 같은 창) */
export function confirmBlock(name, uuid) {
  confirmBox(t('차단', 'Block'),
    t(`'${name}' 님의 채팅을 숨길까요? 계정 창의 '차단한 사용자'에서 풀 수 있습니다.`, `Hide chat from '${name}'? You can undo this under 'Blocked users' in the Account window.`),
    t('차단', 'Block'), () => block(name, uuid));
}

/** 차단을 푼다 — 숨긴 줄은 돌아오지 않는다 (새 줄부터 보임) */
export async function unblock(name) {
  const r = await act(() => api('POST', 'blocks/remove', { name }));
  if (r) showBlocks(r.blocks);
  return !!r;
}

/** 쓴 사람을 접속자에서 찾지 못했을 때: 닉네임을 적어 차단 (앱과 같음) */
export function askBlockName() {
  dialog((d, close) => {
    d.append(el('h2', null, t('쓴 사람 차단', 'Block the sender')));
    d.append(el('p', 'hint', t('이 줄에서 쓴 사람을 찾지 못했습니다. 차단할 닉네임을 적어 주세요.', "Couldn't tell who wrote this line. Enter the nickname to block.")));
    const input = el('input');
    input.maxLength = 32;
    input.autocomplete = 'off';
    input.placeholder = t('차단할 닉네임', 'Nickname to block');
    d.append(input);
    const go = async () => { const name = input.value.trim(); if (name && (await block(name, null))) close(); };
    input.addEventListener('keydown', (ev) => { if (ev.key === 'Enter' && !ev.isComposing) go(); });
    actions(d, [t('취소', 'Cancel'), 'ghost', close], [t('차단', 'Block'), 'primary', go]);
    setTimeout(() => input.focus(), 0);
  });
}

/** 계정 창의 "차단한 사용자" 칸 */
export function blockListSection() {
  const box = el('div', 'blocks');
  listBox = box;
  fillList(box);
  return box;
}

function fillList(box) {
  box.replaceChildren();
  if (!state.blocks.length) box.append(el('p', 'hint', t('차단한 사용자가 없습니다', 'No blocked users')));
  for (const b of state.blocks) {
    const row = el('div', 'block-row');
    const off = el('button', 'ghost small', t('해제', 'Unblock'));
    off.type = 'button';
    off.onclick = () => unblock(b.name);
    row.append(el('span', 'grow', b.name), off);
    box.append(row);
  }
}
