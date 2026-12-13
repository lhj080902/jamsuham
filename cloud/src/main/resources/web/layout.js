// 큰 화면(3단)과 좁은 화면(한 칸 + 위 탭)의 경계, 그리고 넓은 화면에서 칸 사이 막대를 끌어 크기 바꾸기.
// 경계는 style.css 의 @media (max-width: 900px) 와 같은 조건이어야 한다 (3.6.2 전에는 760px — 세로로 든 태블릿도 한 칸으로)
const NARROW = '(max-width: 900px)';
// 창이 이만큼 넓으면 4칸 (3.6.2): 접속자·인벤토리 상자를 지도 아래에서 채팅과 오른쪽 칸 사이로 옮긴다 (CSS 는 .sess-body > .side-box 로 맞춤)
const FOUR = '(min-width: 1200px)';
const TOUCH = '(hover: none), (pointer: coarse)'; // style.css 의 가로 태블릿 규칙과 같은 조건
const KEY = 'jamsu_layout';
// 기본 크기와 한도 (설계 6.6 — 시안 docs/superpowers/specs/2026-12-05-web-layout-a.html 의 값)
const DEF = { side: 190, right: 340, map: 420, mid: 260 }; // 지도 칸 420 (3.4.0 — 지도가 조이스틱 위에 들어가서), mid = 4칸의 접속자·인벤토리 칸
const SIDE_MIN = 130, SIDE_MAX = 300; // 서버 목록
const RIGHT_MIN = 200, RIGHT_FOLD = 170, CHAT_MIN = 340; // 오른쪽 칸 (170px 밑으로 밀면 접힘, 채팅은 340px 남김)
const MAP_MIN = 170, LOW_MIN = 190, LOW_MIN3 = 250; // 지도 칸 (그 아래 칸은 190px 남김 — 3단의 컴퓨터는 250px, 접속자 네 줄이 보이게)
const MID_MIN = 200, MID_FOLD = 170; // 4칸의 접속자·인벤토리 칸 (170px 밑으로 밀면 접힘)
const REOPEN = 32; // 접은 칸 대신 서는 ◀ 단추 자리 (style.css 의 .reopen 너비 26 + 왼쪽 여백 6)
const HANDLE = 10; // style.css 의 .handle.v 너비·.handle.h 높이

/** 넓은 화면(3단)인가 */
export const isWide = () => !window.matchMedia(NARROW).matches;

/** 4칸인가 (창이 1200px 이상) */
export const isFour = () => isWide() && window.matchMedia(FOUR).matches;

const byId = (id) => document.getElementById(id);
const clamp = (v, lo, hi) => Math.min(Math.max(v, lo), Math.max(lo, hi));

/** 브라우저에 기억해 둔 크기 — 숫자가 아니거나 음수인 값은 그 값만 기본값으로 (저장소를 못 쓰면 모두 기본값) */
function load() {
  let v = null;
  try { v = JSON.parse(localStorage.getItem(KEY) || 'null'); } catch (_) { v = null; }
  const o = v && typeof v === 'object' ? v : {};
  const ok = (n) => typeof n === 'number' && Number.isFinite(n) && n >= 0;
  return { side: ok(o.side) ? o.side : DEF.side, right: ok(o.right) ? o.right : DEF.right, map: ok(o.map) ? o.map : DEF.map, mid: ok(o.mid) ? o.mid : DEF.mid };
}
const st = load(); // 사용자가 고른 크기 (창이 작으면 줄여서 보여 줘도 이 값은 그대로). right·mid 0 = 접음
const eff = { side: DEF.side, right: DEF.right, map: DEF.map, mid: DEF.mid }; // 지금 보여 주는 크기

function save() {
  try { localStorage.setItem(KEY, JSON.stringify(st)); } catch (_) { /* 저장 못 해도 화면은 그대로 */ }
}

/** 채팅을 340px 남기고 오른쪽 칸(4칸이면 접속자·인벤토리 칸과 합쳐서)이 가질 수 있는 너비 (창 너비는 늘 보이는 .layout 으로 잰다) */
function room() {
  const cs = getComputedStyle(document.querySelector('.sess-body'));
  const pad = parseFloat(cs.paddingLeft) + parseFloat(cs.paddingRight);
  const handles = isFour() ? 3 : 2; // 서버 목록 옆·오른쪽 칸 앞 막대 (+ 4칸이면 접속자·인벤토리 칸 앞 막대)
  return document.querySelector('.layout').getBoundingClientRect().width - eff.side - pad - CHAT_MIN - handles * HANDLE;
}

/** 오른쪽 칸이 가질 수 있는 가장 큰 너비 — 4칸이면 접속자·인벤토리 칸의 지금 너비(접었으면 ◀ 단추)를 빼고 (끌어도 그 칸을 밀지 않는다) */
const rightMax = () => room() - (isFour() ? eff.mid || REOPEN : 0);

/** 4칸의 접속자·인벤토리 칸이 가질 수 있는 가장 큰 너비 — 오른쪽 칸의 지금 너비(접었으면 ◀ 단추)를 빼고 */
const midMax = () => room() - (eff.right || REOPEN);

/** 지도 칸이 가질 수 있는 가장 큰 높이 — 그 아래 칸이 남게 (오른쪽 칸이 안 보이면 한도 없음) */
function mapMax() {
  const h = byId('rightcol').getBoundingClientRect().height;
  const low = isFour() || window.matchMedia(TOUCH).matches ? LOW_MIN : LOW_MIN3; // 가로 태블릿의 지도는 줄이지 않는다
  return h > 0 ? h - low - HANDLE : Infinity;
}

/** 고른 크기를 지금 창에 맞춰 보여 준다 (창이 좁아지면 채팅이 먼저 준다 — 4칸이면 그다음 접속자·인벤토리 칸, 그다음 오른쪽 칸) */
function apply() {
  const main = byId('main'), rc = byId('rightcol'), reopen = byId('reopen');
  const box = document.querySelector('.side-box'), low = byId('right-low'), hMid = byId('h-mid'), reopenMid = byId('reopen-mid');
  const status = byId('p-status');
  const four = isFour(), three = isWide() && !four;
  // 접속자·인벤토리 상자: 4칸이면 채팅과 오른쪽 칸 사이(◀ 단추 앞), 아니면 지도 아래 (좁은 화면의 위 탭도 이 자리에서 풀린다)
  if (four && box.nextElementSibling !== reopenMid) reopenMid.before(box);
  else if (!four && box.parentElement !== low) low.append(box);
  // 상태 칸: 3단이면 그 상자의 탭 줄 아래로 들어가 세 탭 가운데 하나 (3.9.0), 아니면 지도 바로 아래
  if (three && status.parentElement !== box) box.querySelector('.side-tabs').after(status);
  else if (!three && status.parentElement !== low) low.prepend(status);
  byId('side-status').hidden = !three;
  hMid.hidden = !four;
  if (!isWide()) {
    // 좁은 화면은 CSS 그대로 — 크기를 남기지 않고, 접어 둔 칸도 푼다 (그 안의 패널이 위 탭으로 보여야 하므로)
    for (const k of ['--side', '--right', '--map', '--mid']) main.style.removeProperty(k);
    rc.hidden = false;
    reopen.hidden = true;
    box.hidden = false;
    reopenMid.hidden = true;
    return;
  }
  eff.side = clamp(st.side, SIDE_MIN, SIDE_MAX);
  if (four) {
    // 창에 다 안 들어가면 접속자·인벤토리 칸이 먼저 준다 (막대를 끌 때는 서로 밀지 않는다 — rightMax·midMax)
    const r = room();
    eff.right = st.right === 0 ? 0 : clamp(st.right, RIGHT_MIN, r - (st.mid === 0 ? REOPEN : MID_MIN));
    eff.mid = st.mid === 0 ? 0 : clamp(st.mid, MID_MIN, r - (eff.right || REOPEN));
  } else {
    eff.right = st.right === 0 ? 0 : clamp(st.right, RIGHT_MIN, rightMax());
  }
  eff.map = clamp(st.map, MAP_MIN, mapMax());
  main.style.setProperty('--side', eff.side + 'px');
  if (eff.right) main.style.setProperty('--right', eff.right + 'px');
  if (four && eff.mid) main.style.setProperty('--mid', eff.mid + 'px');
  main.style.setProperty('--map', eff.map + 'px');
  rc.hidden = eff.right === 0;
  reopen.hidden = eff.right !== 0;
  box.hidden = four && eff.mid === 0; // 3단에서는 4칸에서 접어 둔 것도 보인다
  reopenMid.hidden = !(four && eff.mid === 0);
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

/** 화면이 경계를 넘나들 때마다 [onModeChange] 를 부르고, 넓은 화면의 막대(4칸이면 넷)·◀ 다시 열기를 붙인다 */
export function wireLayout(onModeChange) {
  window.matchMedia(NARROW).addEventListener('change', () => { apply(); onModeChange(); });
  window.matchMedia(FOUR).addEventListener('change', () => { apply(); onModeChange(); });
  wireHandle(byId('h-side'), 'x', () => eff.side,
    (s, d) => { st.side = Math.round(clamp(s + d, SIDE_MIN, SIDE_MAX)); },
    () => { st.side = DEF.side; });
  wireHandle(byId('h-right'), 'x', () => eff.right,
    (s, d) => { const w = s - d; st.right = w < RIGHT_FOLD ? 0 : Math.round(clamp(w, RIGHT_MIN, rightMax())); },
    () => { st.right = DEF.right; });
  wireHandle(byId('h-map'), 'y', () => eff.map,
    (s, d) => { st.map = Math.round(clamp(s + d, MAP_MIN, mapMax())); },
    () => { st.map = DEF.map; });
  wireHandle(byId('h-mid'), 'x', () => eff.mid,
    (s, d) => { const w = s - d; st.mid = w < MID_FOLD ? 0 : Math.round(clamp(w, MID_MIN, midMax())); },
    () => { st.mid = DEF.mid; });
  byId('reopen').onclick = () => { st.right = DEF.right; apply(); save(); };
  byId('reopen-mid').onclick = () => { st.mid = DEF.mid; apply(); save(); };
  // 창 크기·알림 줄 때문에 칸 높이가 바뀌면 다시 맞춘다 (다음 그림에서 — 관찰 중에 크기를 바꾸면 브라우저가 경고한다)
  let queued = false;
  const later = () => { if (queued) return; queued = true; requestAnimationFrame(() => { queued = false; apply(); }); };
  const ro = new ResizeObserver(later);
  ro.observe(document.querySelector('.layout'));
  ro.observe(byId('rightcol'));
  apply();
}
