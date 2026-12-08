// 큰 화면(3단)과 좁은 화면(한 칸 + 위 탭)의 경계, 그리고 넓은 화면에서 칸 사이 막대를 끌어 크기 바꾸기.
// 경계는 style.css 의 @media (max-width: 760px) 와 같은 조건이어야 한다
const NARROW = '(max-width: 760px)';
const KEY = 'jamsu_layout';
// 기본 크기와 한도 (설계 6.6 — 시안 docs/superpowers/specs/2026-12-05-web-layout-a.html 의 값)
const DEF = { side: 190, right: 340, map: 420 }; // 지도 칸 420 (3.4.0 — 지도가 조이스틱 위에 들어가서)
const SIDE_MIN = 130, SIDE_MAX = 300; // 서버 목록
const RIGHT_MIN = 200, RIGHT_FOLD = 170, CHAT_MIN = 340; // 오른쪽 칸 (170px 밑으로 밀면 접힘, 채팅은 340px 남김)
const MAP_MIN = 170, LOW_MIN = 190; // 지도 칸 (그 아래 상태·접속자 칸은 190px 남김)
const HANDLE = 10; // style.css 의 .handle.v 너비·.handle.h 높이

/** 넓은 화면(3단)인가 */
export const isWide = () => !window.matchMedia(NARROW).matches;

const byId = (id) => document.getElementById(id);
const clamp = (v, lo, hi) => Math.min(Math.max(v, lo), Math.max(lo, hi));

/** 브라우저에 기억해 둔 크기 — 숫자가 아니거나 음수인 값은 그 값만 기본값으로 (저장소를 못 쓰면 모두 기본값) */
function load() {
  let v = null;
  try { v = JSON.parse(localStorage.getItem(KEY) || 'null'); } catch (_) { v = null; }
  const o = v && typeof v === 'object' ? v : {};
  const ok = (n) => typeof n === 'number' && Number.isFinite(n) && n >= 0;
  return { side: ok(o.side) ? o.side : DEF.side, right: ok(o.right) ? o.right : DEF.right, map: ok(o.map) ? o.map : DEF.map };
}
const st = load(); // 사용자가 고른 크기 (창이 작으면 줄여서 보여 줘도 이 값은 그대로). right 0 = 접음
const eff = { side: DEF.side, right: DEF.right, map: DEF.map }; // 지금 보여 주는 크기

function save() {
  try { localStorage.setItem(KEY, JSON.stringify(st)); } catch (_) { /* 저장 못 해도 화면은 그대로 */ }
}

/** 오른쪽 칸이 가질 수 있는 가장 큰 너비 — 채팅이 340px 남게 (창 너비는 늘 보이는 .layout 으로 잰다) */
function rightMax() {
  const cs = getComputedStyle(document.querySelector('.sess-body'));
  const pad = parseFloat(cs.paddingLeft) + parseFloat(cs.paddingRight);
  return document.querySelector('.layout').getBoundingClientRect().width - eff.side - HANDLE - pad - CHAT_MIN - HANDLE;
}

/** 지도 칸이 가질 수 있는 가장 큰 높이 — 그 아래 칸이 190px 남게 (오른쪽 칸이 안 보이면 한도 없음) */
function mapMax() {
  const h = byId('rightcol').getBoundingClientRect().height;
  return h > 0 ? h - LOW_MIN - HANDLE : Infinity;
}

/** 고른 크기를 지금 창에 맞춰 보여 준다 (창이 좁아지면 채팅이 먼저 준다) */
function apply() {
  const main = byId('main'), rc = byId('rightcol'), reopen = byId('reopen');
  if (!isWide()) {
    // 좁은 화면은 CSS 그대로 — 크기를 남기지 않고, 접어 둔 오른쪽 칸도 푼다 (그 안의 패널이 위 탭으로 보여야 하므로)
    for (const k of ['--side', '--right', '--map']) main.style.removeProperty(k);
    rc.hidden = false;
    reopen.hidden = true;
    return;
  }
  eff.side = clamp(st.side, SIDE_MIN, SIDE_MAX);
  eff.right = st.right === 0 ? 0 : clamp(st.right, RIGHT_MIN, rightMax());
  eff.map = clamp(st.map, MAP_MIN, mapMax());
  main.style.setProperty('--side', eff.side + 'px');
  if (eff.right) main.style.setProperty('--right', eff.right + 'px');
  main.style.setProperty('--map', eff.map + 'px');
  rc.hidden = eff.right === 0;
  reopen.hidden = eff.right !== 0;
}

/** 막대 하나: 끌면 [set](끌기 시작 때 크기, 움직인 거리), 두 번 누르면 [reset]. 놓치면(pointercancel·lostpointercapture) 거기서 끝 */
function wireHandle(handle, axis, current, set, reset) {
  let id = null, from = 0, start = 0;
  const pos = (e) => (axis === 'x' ? e.clientX : e.clientY);
  const end = () => {
    if (id === null) return;
    id = null;
    handle.classList.remove('on');
    document.body.style.userSelect = '';
    save();
  };
  handle.addEventListener('pointerdown', (e) => {
    if (e.button !== 0 || !isWide()) return;
    e.preventDefault();
    id = e.pointerId;
    from = pos(e);
    start = current();
    try { handle.setPointerCapture(id); } catch (_) { /* 이미 뗀 손가락 */ }
    handle.classList.add('on');
    document.body.style.userSelect = 'none'; // 끄는 동안 글자가 선택되지 않게
  });
  handle.addEventListener('pointermove', (e) => {
    if (e.pointerId !== id) return;
    set(start, pos(e) - from);
    apply();
  });
  for (const type of ['pointerup', 'pointercancel', 'lostpointercapture']) handle.addEventListener(type, end);
  handle.addEventListener('dblclick', () => { reset(); apply(); save(); });
}

/** 화면이 경계를 넘나들 때마다 [onModeChange] 를 부르고, 넓은 화면의 막대 셋·◀ 다시 열기를 붙인다 */
export function wireLayout(onModeChange) {
  window.matchMedia(NARROW).addEventListener('change', () => { apply(); onModeChange(); });
  wireHandle(byId('h-side'), 'x', () => eff.side,
    (s, d) => { st.side = Math.round(clamp(s + d, SIDE_MIN, SIDE_MAX)); },
    () => { st.side = DEF.side; });
  wireHandle(byId('h-right'), 'x', () => eff.right,
    (s, d) => { const w = s - d; st.right = w < RIGHT_FOLD ? 0 : Math.round(clamp(w, RIGHT_MIN, rightMax())); },
    () => { st.right = DEF.right; });
  wireHandle(byId('h-map'), 'y', () => eff.map,
    (s, d) => { st.map = Math.round(clamp(s + d, MAP_MIN, mapMax())); },
    () => { st.map = DEF.map; });
  byId('reopen').onclick = () => { st.right = DEF.right; apply(); save(); };
  // 창 크기·알림 줄 때문에 칸 높이가 바뀌면 다시 맞춘다 (다음 그림에서 — 관찰 중에 크기를 바꾸면 브라우저가 경고한다)
  let queued = false;
  const later = () => { if (queued) return; queued = true; requestAnimationFrame(() => { queued = false; apply(); }); };
  const ro = new ResizeObserver(later);
  ro.observe(document.querySelector('.layout'));
  ro.observe(byId('rightcol'));
  apply();
}
