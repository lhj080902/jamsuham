// 인벤토리 탭: 앱 InventoryPanel 과 같은 묶음·문구. 사용·버리기·잠금은 클라우드가 판단한다
// (화면이 그린 뒤 바뀐 칸 = changed, 잠근 아이템 = locked — 잠금 열쇠는 서버가 아이템 종류·이름으로 만들고, 화면은 잠긴 칸 번호만 안다)
import { $, el, t, toast, confirmBox, plain, isEnglish } from './ui.js';
import { state } from './state.js';
import { api } from './api.js';
import { showLogin } from './login.js';
import { appendSpans } from './chat.js';
import { glyphStamp } from './glyphs.js';
import { isLight } from './settings.js';
import { folds } from './fold.js';

const range = (a, b) => Array.from({ length: b - a + 1 }, (_, i) => a + i);

/** 거절 코드 → 문구 (앱과 같은 글자) */
const failText = (code) => (code === 'locked' ? t('잠긴 아이템은 버릴 수 없습니다', "Locked items can't be dropped")
  : code === 'menu_open' ? t('서버 메뉴가 열려 있으면 버릴 수 없습니다. 메뉴를 닫고 다시 해 주세요', "Can't drop while a server menu is open. Close it and try again")
  : code === 'changed' ? t('아이템이 바뀌었습니다. 다시 확인해 주세요', 'The item changed. Check again')
  : code === 'too_many' ? t('잠금은 서버마다 200개까지입니다', 'Up to 200 locks per server')
  : t('접속 중일 때만 쓸 수 있습니다', 'Only available while connected'));

async function send(sid, kind, body) {
  try {
    await api('POST', `servers/${sid}/inventory/${kind}`, body);
    return true;
  } catch (e) {
    if (e.status === 401) { showLogin(); return false; }
    toast(e.status === 409 || e.status === 404 ? failText(e.code) : e.message);
    return false;
  }
}

async function drop(sid, it, shown, all) {
  if (!(await send(sid, 'drop', { slot: it.slot, item: it.id, all }))) return;
  const n = all ? it.count : 1;
  toast(t(`'${shown}' ${n}개 버림`, `Dropped ${n} '${shown}'`));
}

const rows = folds();

/** 아이템 한 줄 (누르면 펼쳐짐). [part] = 묶음 이름 — 손에 든 것은 핫바에도 있다 */
function row(sid, part, it, label, heldMark, locked, online) {
  const name = el('span', 'fold-name');
  appendSpans(name, it.name);
  if (!plain(it.name)) name.textContent = it.id; // 글자가 그림 글자로 바뀌었어도 이름이 있으면 그대로
  const head = [el('span', 'inv-label' + (heldMark ? ' held' : ''), label), name];
  if (locked) head.push(el('span', 'fold-mark', t('잠김', 'Locked')));
  if (it.count > 1) head.push(el('span', 'inv-count', '×' + it.count));
  return rows.row([sid, part, it.slot, it.id].join('|'), 'inv-row', head, () => details(sid, it, locked, online));
}

function details(sid, it, locked, online) {
  const body = [];
  for (const l of (it.lore || []).slice(0, 12)) {
    if (!plain(l).trim()) continue;
    const d = el('div', 'lore');
    appendSpans(d, l);
    body.push(d);
  }
  body.push(el('div', 'inv-id', it.id));
  const shown = plain(it.name) || it.id;
  const btns = el('div', 'fold-btns');
  const button = (text, cls, fn) => { const b = el('button', cls, text); b.type = 'button'; b.disabled = !online; b.onclick = fn; btns.append(b); };
  // 사용 = 손에 들고 우클릭 한 번. 갑옷 칸은 못 씀
  if (it.slot >= 9 && it.slot <= 45) {
    button(t('사용 (우클릭)', 'Use (right-click)'), 'primary small', async () => {
      if (await send(sid, 'use', { slot: it.slot, item: it.id })) toast(t(`'${shown}' 사용`, `Used '${shown}'`));
    });
  }
  // 잠근 아이템: 버리기 버튼 대신 안내 글 (사용은 그대로 된다)
  if (!locked) {
    button(it.count > 1 ? t('1개 버리기', 'Drop 1') : t('버리기', 'Drop'), 'small', () => drop(sid, it, shown, false));
    if (it.count > 1) {
      button(t('전부 버리기', 'Drop all'), 'small', () => confirmBox(t('전부 버리기', 'Drop all'),
        t(`'${shown}' ${it.count}개를 모두 버릴까요?`, `Drop all ${it.count} of '${shown}'?`), t('버리기', 'Drop'), () => drop(sid, it, shown, true), true));
    }
  }
  button(locked ? t('잠금 해제', 'Unlock') : t('잠금', 'Lock'), 'small', () => send(sid, 'lock', { slot: it.slot, item: it.id, on: !locked }));
  body.push(btns);
  if (locked) body.push(el('div', 'hint', t('잠긴 아이템은 버릴 수 없습니다', "Locked items can't be dropped")));
  if (it.slot >= 9 && it.slot <= 35) body.push(el('div', 'hint', t('사용하면 지금 든 핫바 칸과 바뀝니다', 'Using it swaps it with the selected hotbar slot')));
  return body;
}

let drawn = null; // 마지막으로 그린 내용의 열쇠

export function renderInventory() {
  const box = $('p-inv');
  const sid = state.selected;
  const s = state.sessions.get(sid);
  // 바뀐 것이 없으면 다시 그리지 않는다 — 상태·탭 소식마다 새로 그리면 누르려던 버튼이 사라지거나 밀린 줄에 닿는다
  // 밝게/어둡게도 넣는다: 아이템 이름 색은 배경에 맞춰 고르므로(readable) 테마가 바뀌면 다시 그려야 한다
  const light = isLight();
  const key = s ? JSON.stringify([sid, isEnglish(), light, s.status.state === 'ONLINE', s.inventory || null, s.locked || [], glyphStamp()]) : null;
  if (key !== null && key === drawn && box.childElementCount) return;
  drawn = key;
  rows.fresh();
  box.replaceChildren();
  if (!s) return;
  const online = s.status.state === 'ONLINE';
  const inv = s.inventory || { slots: [], selected: 0 };
  const bySlot = new Map(inv.slots.map((i) => [i.slot, i]));
  const used = inv.slots.filter((i) => i.slot >= 5 && i.slot <= 45).length;
  box.append(el('div', 'inv-title', t(`인벤토리 · ${used}칸 사용 중`, `Inventory · ${used} slots used`)));
  box.append(el('p', 'hint', t('아이템을 누르면 사용·버리기·잠금이 나옵니다.', 'Press an item to use, drop or lock it.')));
  if (!used) { box.append(el('p', 'muted', t('비어 있거나 아직 서버에서 받지 못했습니다', 'Empty, or not received from the server yet'))); return; }
  const locked = new Set(s.locked || []);
  const sel = inv.selected || 0;
  const held = 36 + sel;
  const section = (title, slots, label, inHand) => {
    const items = slots.map((n) => bySlot.get(n)).filter(Boolean);
    if (!items.length && !inHand) return;
    box.append(el('h3', 'inv-head', title));
    if (!items.length) { box.append(el('p', 'muted', t('빈손', 'Empty hand'))); return; }
    for (const it of items) box.append(row(sid, title, it, label(it.slot), !inHand && it.slot === held, locked.has(it.slot), online));
  };
  section(t('손에 든 것', 'In hand'), [held], () => String(sel + 1), true);
  section(t('핫바', 'Hotbar'), range(36, 44), (n) => String(n - 35));
  const ARMOR = { 5: ['머리', 'Head'], 6: ['몸통', 'Chest'], 7: ['다리', 'Legs'], 8: ['발', 'Feet'], 45: ['왼손', 'Offhand'] };
  section(t('갑옷 · 왼손', 'Armor · Offhand'), [5, 6, 7, 8, 45], (n) => t(ARMOR[n][0], ARMOR[n][1]));
  section(t('가방', 'Backpack'), range(9, 35), (n) => String(n - 8));
}
