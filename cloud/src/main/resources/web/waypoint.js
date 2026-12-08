// 웨이포인트 (3.4.0): 앱 MapPanel 의 openWaypointDialog·openWaypointList 와 같은 창. 저장은 클라우드(회원·서버별, 다른 창과 같이 — 실시간 waypoints 소식)
import { $, el, t, toast, dialog, actions } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { renderMap, wpVisible, currentWorld } from './map.js';

// 앱과 같은 색표 8개
const COLORS = [0xFF5252, 0xFFA726, 0xFFEB3B, 0x66BB6A, 0x26C6DA, 0x42A5F5, 0xAB47BC, 0xEC407A];
const hex = (c) => '#' + (c >>> 0).toString(16).padStart(6, '0').slice(-6);

let listSid = null; // 목록 창이 열려 있으면 그 서버

const live = (s) => !!s && s.status.state === 'ONLINE' && !!s.pos;

/** 서버의 답(목록)을 바로 반영한다 (실시간 소식도 곧 같은 목록을 보낸다) */
function apply(sid, list) {
  const s = state.sessions.get(sid);
  if (!s || !list) return;
  s.waypoints = list;
  if (sid === state.selected) renderMap();
}

/** 가로 거리 (블록 가운데까지, 지도의 가장자리 표시와 같은 값). 지금 위치를 모르거나 다른 월드면 null */
function distance(s, wp) {
  if (!live(s) || !wpVisible(wp, currentWorld())) return null;
  return Math.floor(Math.hypot(wp.x + 0.5 - s.pos.x, wp.z + 0.5 - s.pos.z));
}

/** 만들기(wp = null) 또는 고치기. at = 처음 채울 좌표 {x, y, z} (없으면 지금 위치) */
export function openWaypoint(sid, wp, at) {
  const s = state.sessions.get(sid);
  if (!s) return;
  listSid = null;
  const n = (s.waypoints || []).length;
  const here = live(s) ? { x: Math.floor(s.pos.x), y: Math.floor(s.pos.y), z: Math.floor(s.pos.z) } : null;
  const start = wp || at || here || { x: 0, y: 64, z: 0 };
  let color = wp ? wp.color : COLORS[n % COLORS.length];
  dialog((d, close) => {
    d.append(el('h2', null, wp ? t('웨이포인트 수정', 'Edit waypoint') : t('웨이포인트 만들기', 'New waypoint')));
    const input = (id, value, ph, max) => { const i = el('input'); i.id = id; i.value = value; i.placeholder = ph; i.autocomplete = 'off'; if (max) i.maxLength = max; return i; };
    d.append(el('label', null, t('이름', 'Name')));
    const name = input('wp-name', wp ? wp.name : t(`웨이포인트 ${n + 1}`, `Waypoint ${n + 1}`), t('예: 집, 광산 입구', 'e.g. Home, Mine entrance'), 30);
    d.append(name);
    d.append(el('label', null, t('월드 (멀티버스 등 월드가 여러 개인 서버 구분용)', 'World (to tell worlds apart on multi-world servers)')));
    const world = input('wp-world', wp ? wp.world : currentWorld(), t('예: minecraft:overworld', 'e.g. minecraft:overworld'), 64);
    d.append(world);
    d.append(el('label', null, t('좌표 X / Y / Z', 'Coordinates X / Y / Z')));
    const row = el('div', 'wp-xyz');
    const num = (id, v) => { const i = input(id, String(v), '0'); i.inputMode = 'numeric'; return i; };
    const x = num('wp-x', start.x), y = num('wp-y', start.y), z = num('wp-z', start.z);
    row.append(x, y, z);
    d.append(row);
    if (live(s)) {
      const b = el('button', 'ghost small', t('지금 내 위치로', 'Use my position'));
      b.type = 'button';
      b.onclick = () => {
        const now = state.sessions.get(sid);
        if (!live(now)) return;
        x.value = String(Math.floor(now.pos.x));
        y.value = String(Math.floor(now.pos.y));
        z.value = String(Math.floor(now.pos.z));
        world.value = currentWorld();
      };
      d.append(b);
    }
    d.append(el('label', null, t('색', 'Color')));
    const colors = el('div', 'wp-colors');
    const paint = () => { for (const b of colors.children) b.classList.toggle('on', Number(b.dataset.c) === color); };
    for (const c of COLORS) {
      const b = el('button');
      b.type = 'button';
      b.dataset.c = String(c);
      b.style.background = hex(c);
      b.setAttribute('aria-label', hex(c));
      b.onclick = () => { color = c; paint(); };
      colors.append(b);
    }
    paint();
    d.append(colors);
    // 저장·삭제는 한 번에 하나 (답이 오기 전에 두 번 눌러도 한 번만 보낸다)
    let busy = false;
    const once = (fn) => async () => {
      if (busy) return;
      busy = true;
      try { await fn(); } finally { busy = false; }
    };
    const save = once(async () => {
      const coords = [x, y, z].map((i) => i.value.trim());
      if (!coords.every((v) => /^-?\d+$/.test(v))) { toast(t('좌표를 숫자로 입력해 주세요', 'Please enter numbers for the coordinates')); return; }
      const body = { name: name.value.trim() || t('웨이포인트', 'Waypoint'), world: world.value.trim(), x: Number(coords[0]), y: Number(coords[1]), z: Number(coords[2]), color };
      if (wp) body.id = wp.id;
      const r = await act(() => api('POST', `servers/${sid}/waypoints`, body)); // 거절 이유는 서버의 글 그대로
      if (!r) return;
      close();
      apply(sid, r.waypoints);
    });
    const buttons = [];
    if (wp) {
      buttons.push([t('삭제', 'Delete'), 'danger', once(async () => {
        const r = await act(() => api('POST', `servers/${sid}/waypoints/remove`, { id: wp.id }));
        if (!r) return;
        close();
        apply(sid, r.waypoints);
      })]);
    }
    buttons.push([t('취소', 'Cancel'), 'ghost', close], [t('저장', 'Save'), 'primary', save]);
    actions(d, ...buttons);
    // Enter = 저장 (이 창의 입력칸에만 건다 — 창 틀(#dialog)은 모든 창이 같이 써서, 거기에 걸면 창을 닫은 뒤에도 남아 다른 창의 Enter 에도 저장한다)
    for (const i of [name, world, x, y, z]) i.addEventListener('keydown', (e) => { if (e.key === 'Enter' && !e.isComposing) { e.preventDefault(); save(); } });
    // 마우스·키보드 기기만 이름을 골라 둔다 (폰은 화면 키보드가 바로 올라와 창을 가린다)
    if (window.matchMedia('(hover: hover) and (pointer: fine)').matches) setTimeout(() => name.select(), 0);
  });
}

function fillList(d, sid) {
  const s = state.sessions.get(sid);
  const list = (s && s.waypoints) || [];
  const world = currentWorld();
  d.append(el('h2', null, t(`웨이포인트 (${list.length}개)`, `Waypoints (${list.length})`)));
  const box = el('div', 'wp-list');
  if (!list.length) box.append(el('p', 'muted', t('웨이포인트가 없습니다. 지도를 누르거나 아래 버튼으로 만드세요', 'No waypoints. Tap the map or use the button below to create one')));
  // 다른 월드의 것을 뒤로, 그다음 이름 순 (앱과 같음)
  const sorted = [...list].sort((a, b) => (wpVisible(a, world) === wpVisible(b, world) ? (a.name < b.name ? -1 : a.name > b.name ? 1 : 0) : wpVisible(a, world) ? -1 : 1));
  for (const wp of sorted) {
    const row = el('button', 'wp-row');
    row.type = 'button';
    const sw = el('span', 'wp-swatch');
    sw.style.background = hex(wp.color);
    const texts = el('span', 'wp-texts');
    const dist = distance(s, wp);
    texts.append(el('b', null, wp.name),
      el('span', 'muted small-text', `${wp.x}, ${wp.y}, ${wp.z} · ${wp.world || t('월드 미지정', 'No world')}` + (dist === null ? '' : ` · ${dist}m`)));
    row.append(sw, texts);
    row.onclick = () => openWaypoint(sid, wp, null);
    box.append(row);
  }
  d.append(box);
  return actions(d, [t('닫기', 'Close'), 'ghost', () => { listSid = null; d.closeList(); }], [t('+ 지금 위치에 추가', '+ Add at my position'), 'primary', () => openWaypoint(sid, null, null)]);
}

export function openWaypointList(sid) {
  if (!state.sessions.get(sid)) return;
  dialog((d, close) => {
    d.closeList = close;
    listSid = sid;
    fillList(d, sid);
  });
}

/** 목록 창이 열려 있으면 다시 채운다 (실시간 waypoints 소식·다시 연결) */
export function refreshWaypointList() {
  const d = $('dialog');
  if (listSid === null || !d.querySelector('.wp-list')) { listSid = null; return; }
  const close = d.closeList;
  d.replaceChildren();
  d.closeList = close;
  fillList(d, listSid);
}
