// 뒤로 가기 (3.9.0). 화면에 열려 있는 겹마다 방문 기록을 하나씩 둔다: 서버 화면(한 칸 화면에서만) < 운영 화면 < 건의·문의 < 창.
// 뒤로 가면 맨 위 겹을 닫고(화면의 ← 나 Esc 와 똑같이), 화면의 단추로 닫으면 기록도 하나 되돌린다 —
// 그래서 여러 번 여닫아도 뒤로 가기 한 번에 한 겹이고, 겹이 없을 때만 사이트 밖으로 나간다.
// 기록 하나의 값은 { back: [그 자리에서 열려 있던 겹들] } — 새로고침해도 남아서 얼마나 쌓여 있는지 알 수 있다
import { $, windowOpen } from './ui.js';
import { state } from './state.js';
import { isWide } from './layout.js';

/** 지금 자리의 방문 기록에 적힌 겹들 */
const here = () => (history.state && Array.isArray(history.state.back) ? history.state.back : []);

/** 새로고침하기 전에 서버를 보고 있었나 (불러올 때 한 번) */
export const wasViewing = here().includes('server');

/** 지금 화면에 열려 있는 겹들. 로그인 화면에는 없고, 이용권 화면이 서버 화면을 가리면 서버도 겹이 아니다 */
function open() {
  if ($('main').hidden) return [];
  const on = [];
  if (state.selected && !isWide() && !state.needsLicense) on.push('server');
  if (state.adminOpen) on.push('admin');
  if (state.feedbackOpen) on.push('feedback');
  if (windowOpen()) on.push('window');
  return on;
}

let close = {}; // 겹마다 닫는 함수
let started = false;
let queued = false;
let pending = null; // 우리가 부른 go 가 닿을 깊이 (그 popstate 를 기다리는 동안)
let timer = 0;

/** [closers] = { server, admin, feedback, window } 겹마다 닫는 함수 (main.js 가 준다) */
export function wireBack(closers) {
  close = closers;
  window.addEventListener('popstate', onPop);
}

/** 이때부터 방문 기록을 화면에 맞춘다: 로그인해서 첫 서버 목록을 받은 뒤, 또는 로그인 화면이 뜰 때 (새로고침 전에 남은 기록도 이때 치운다) */
export function startBack() {
  started = true;
  syncBack();
}

/** 겹이 생기거나 닫혔을 때 — 한 차례에 여러 번 불러도 (창을 닫고 바로 다른 창을 여는 것처럼) 한 번만 맞춘다 */
export function syncBack() {
  if (!started || queued) return;
  queued = true;
  setTimeout(() => { queued = false; settle(); }, 0);
}

function settle() {
  if (pending !== null) return; // 되돌리는 중 — popstate 가 오면 다시 맞춘다
  const now = here(), want = open();
  try {
    if (want.length < now.length) {
      pending = want.length;
      // popstate 가 오지 않으면(되돌아갈 자리가 없는 브라우저) 지금 자리의 값만 고치고 만다
      timer = setTimeout(() => { pending = null; history.replaceState({ back: open() }, ''); }, 1000);
      history.go(want.length - now.length);
      return;
    }
    if (want.slice(0, now.length).join() !== now.join()) history.replaceState({ back: want.slice(0, now.length) }, '');
    for (let n = now.length + 1; n <= want.length; n++) history.pushState({ back: want.slice(0, n) }, '');
  } catch (_) { /* 사파리는 잠깐 사이에 너무 많이 바꾸면 막는다 — 뒤로 가기만 예전처럼 된다 */ }
}

function onPop() {
  if (!started) return;
  const mine = pending !== null && here().length === pending;
  clearTimeout(timer);
  pending = null;
  // 우리가 되돌린 것이 아니면 사람이 누른 것: 그 자리의 깊이까지 위에서부터 닫는다
  if (!mine) for (let on = open(), n = on.length; n > here().length; n--) close[on[n - 1]]();
  settle(); // 앞으로 가기로 겹보다 깊은 자리에 왔으면 여기서 되돌아온다
}
