// 화면 도우미: 글자 만들기·언어·알림·대화상자.
// 서버에서 온 글자는 모두 textContent 로만 넣는다 (HTML 로 해석하지 않음).

export const $ = (id) => document.getElementById(id);
export const el = (tag, cls, text) => {
  const e = document.createElement(tag);
  if (cls) e.className = cls;
  if (text != null) e.textContent = text;
  return e;
};

// ------------------------------------------------------------ 언어
// 처음 값은 브라우저 언어 — settings.js 가 읽히자마자 이 브라우저·회원의 설정(lang)으로 맞춘다
let english = !(navigator.language || 'ko').toLowerCase().startsWith('ko');
export const isEnglish = () => english;
export const setEnglish = (on) => { english = on; };
export const t = (ko, en) => (english ? en : ko);
/** 약관·방침 페이지 주소 (kind = 'terms' | 'privacy'), 지금 언어에 맞는 쪽 */
export const legalHref = (kind) => `${kind}-${english ? 'en' : 'ko'}.html`;
export function applyLang() {
  document.documentElement.lang = english ? 'en' : 'ko';
  document.title = t('잠수크래프트 클라우드', 'Jamsucraft Cloud');
  for (const e of document.querySelectorAll('[data-t]')) {
    const [ko, en] = e.dataset.t.split('|');
    e.textContent = t(ko, en);
  }
  for (const a of document.querySelectorAll('a[data-legal]')) a.href = legalHref(a.dataset.legal);
  $('btn-lang').textContent = english ? '한국어' : 'EN';
  $('btn-notes').title = t('패치노트', 'Patch notes');
  $('btn-notes').setAttribute('aria-label', t('패치노트', 'Patch notes'));
  $('btn-settings').title = t('설정', 'Settings');
  $('btn-settings').setAttribute('aria-label', t('설정', 'Settings'));
  $('input').placeholder = t('채팅 또는 /명령어', 'Chat or /command');
}

export function toast(text) {
  const e = $('toast');
  e.textContent = text;
  e.hidden = false;
  placeToast();
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { e.hidden = true; }, 3200);
}

/**
 * 알림 자리 (3.9.0): 지금 쓰는 단추를 가리지 않게 그 위 8px 에 — 창이 떠 있으면 창의 단추 줄, 아니면 [맨 아래로]·채팅 입력칸·지도의 조이스틱 줄 가운데
 * 처음 보이는 것. 없으면 화면 아래 24px. 창·탭이 바뀔 때마다 부른다
 */
export function placeToast() {
  const e = $('toast');
  if (e.hidden) return;
  const over = ($('shade').hidden ? ['#chat-down', '#send', '#p-move .pad-row'] : ['#dialog .actions'])
    .map((s) => document.querySelector(s)).find((x) => x && x.getClientRects().length);
  // 100% = 화면 높이 (고정된 칸의 %)
  e.style.bottom = over ? `calc(100% - ${Math.round(over.getBoundingClientRect().top) - 8}px)` : '';
}

// ------------------------------------------------------------ 불러오는 중
/** [e] 를 0.2초 뒤부터 보이게 — 답이 그 안에 오면 아무것도 깜빡이지 않는다 */
function late(e) {
  e.classList.add('late');
  clearTimeout(e.lateTimer); // 바로 앞에 연 창의 타이머가 이 창을 일찍 보이게 하지 않게
  e.lateTimer = setTimeout(() => e.classList.remove('late'), 200);
  return e;
}
/** 떠오르는 작은 거품 세 개 (픽셀 디자인은 네모) */
export function bubbles() {
  const b = el('span', 'bub');
  b.append(el('i'), el('i'), el('i'));
  return b;
}
/** 목록·창 안에서 답을 기다리는 동안의 한 줄 */
export function loading() {
  const p = el('p', 'muted loading');
  p.append(bubbles(), t('불러오는 중', 'Loading'));
  return late(p);
}

// ------------------------------------------------------------ 대화상자
/** main.js 가 채운다: 창이 열리거나 닫힐 때마다 */
export const dialogHooks = { changed: () => {} };
const changed = () => { placeToast(); dialogHooks.changed(); };
let locked = false; // 닫을 수 없는 창 (약관 동의)
let openedAt = 0;
/** 창을 연 바로 뒤(0.35초)인가 — 단추를 두 번 누른 둘째 누름이 방금 뜬 창을 닫거나 그 창의 단추를 누르지 않게 */
export const justOpened = () => performance.now() - openedAt < 350;
/** 닫을 수 있는 창이 떠 있는가 */
export const windowOpen = () => !$('shade').hidden && !locked;
/** 지금 열려 있는(또는 곧 만들) 창을 닫을 수 없게 한다 — 바깥을 눌러도 Esc 로도 안 닫힘. 다음 dialog() 때 풀림 */
export const lockDialog = () => { locked = true; };
/** [same] = 새 창이 아니라 떠 있는 창의 내용만 바뀜 (움직이는 서버 메뉴는 쉬지 않고 바뀐다 — 그때마다 justOpened 를 새로 세면 바깥을 눌러도 영영 안 닫힌다) */
export function dialog(build, same = false) {
  const d = $('dialog');
  d.replaceChildren();
  locked = false;
  const close = () => { locked = false; $('shade').hidden = true; d.replaceChildren(); dialog.onClose = null; changed(); };
  build(d, close);
  const fresh = $('shade').hidden;
  $('shade').classList.remove('late');
  $('shade').hidden = false;
  if (fresh) d.scrollTop = 0; // 사파리는 닫은 창을 내려 둔 자리를 되살린다. 떠 있는 채 바뀌는 창(저절로 바뀌는 서버 메뉴)은 보던 자리 그대로
  if (!same) openedAt = performance.now();
  changed();
  return close;
}
/**
 * 답을 받아야 내용을 아는 창: 제목과 거품을 먼저 띄운다 (0.2초 안에 답이 오면 보이지 않고 지나간다).
 * 돌려주는 함수 = 아직 이 창인가 — 그동안 닫았거나 다른 창을 열었으면 false (내용을 띄우지 않는다)
 */
export function loadingDialog(title) {
  const h = el('h2', null, title);
  dialog((d, close) => {
    d.append(h, loading());
    actions(d, [t('닫기', 'Close'), 'primary', close]);
  });
  late($('shade'));
  return () => h.isConnected;
}
export function closeDialog() {
  if (locked) return;
  const f = dialog.onClose;
  $('shade').hidden = true;
  $('dialog').replaceChildren();
  dialog.onClose = null;
  if (f) f();
  changed();
}
export function actions(d, ...buttons) {
  const row = el('div', 'actions');
  for (const [label, cls, fn] of buttons) {
    const b = el('button', cls, label);
    b.type = 'button';
    b.onclick = fn;
    row.append(b);
  }
  d.append(row);
  return row;
}
export function confirmBox(title, message, okLabel, onOk, danger) {
  dialog((d, close) => {
    d.append(el('h2', null, title), el('p', null, message));
    actions(d, [t('취소', 'Cancel'), 'ghost', close], [okLabel, danger ? 'danger' : 'primary', () => { close(); onOk(); }]);
  });
}
export function messageBox(title, message) {
  dialog((d, close) => {
    d.append(el('h2', null, title), el('p', null, message));
    actions(d, [t('확인', 'OK'), 'primary', close]);
  });
}

// ------------------------------------------------------------ 값 → 글자
export function copyText(v) {
  const done = () => toast(t('복사했습니다', 'Copied'));
  if (navigator.clipboard && window.isSecureContext) navigator.clipboard.writeText(v).then(done, () => {});
  else {
    const ta = el('textarea');
    ta.value = v;
    document.body.append(ta);
    ta.select();
    try { document.execCommand('copy'); done(); } catch (_) { /* 복사 불가 */ }
    ta.remove();
  }
}

export const hhmm = (ms) => { const d = new Date(ms); return String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0'); };

// 한국 시간 (이용 기간·입금·기록은 모두 이 시각으로 보인다)
const KST = { timeZone: 'Asia/Seoul', year: 'numeric', month: '2-digit', day: '2-digit' };
const kstFull = new Intl.DateTimeFormat('ko-KR', { ...KST, hour: '2-digit', minute: '2-digit' });
export const kst = (ms) => kstFull.format(new Date(ms));

// 운영 화면의 날짜 (3.9.0). 모두 한국 시각
const seoul = (ko, en) => {
  const f = [new Intl.DateTimeFormat('ko-KR', { timeZone: 'Asia/Seoul', ...ko }), new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Seoul', ...en })];
  return (ms) => f[english ? 1 : 0].format(ms);
};
const YMD = { year: 'numeric', month: 'numeric', day: 'numeric' };
const clock = new Intl.DateTimeFormat('en-GB', { timeZone: 'Asia/Seoul', hour: '2-digit', minute: '2-digit' });
/** 2027. 3. 13. */
export const day = seoul(YMD, { ...YMD, month: 'short' });
/** 2027. 3. 13. 오후 6:49 */
export const dayTime = seoul({ dateStyle: 'medium', timeStyle: 'short' }, { dateStyle: 'medium', timeStyle: 'short' });
const withYear = seoul({ ...YMD, month: 'long' }, { ...YMD, month: 'short' }), noYear = seoul({ month: 'long', day: 'numeric' }, { month: 'short', day: 'numeric' });
const thisYear = (ms) => day(ms).match(/\d{4}/)[0] === day(Date.now()).match(/\d{4}/)[0];
/** 12월 13일, 다른 해는 2025년 12월 13일 */
export const longDay = (ms) => (thisYear(ms) ? noYear : withYear)(ms);
/** 이용 기간이 끝나는 날 (밤 12시 정각에 끝나면 그 앞날 — 서버의 남은 날과 같은 셈) */
export const endDay = (ms) => day(ms - 1);
export const SOON_DAYS = 7; // 서버의 "곧 끝남" 과 같은 날수
const koreanDay = (ms) => Math.floor((ms + 9 * 3600000) / 86400000);
/** 이용 기간의 남은 날 (3.12.1): 한국 날짜의 차이 (0 = 오늘 끝남) — 서버의 daysLeft(License.kt) 와 같은 셈. 이미 지났으면 -1 (서버가 끝났다고 알리기 전 몇 분) */
export const daysLeft = (until, now) => (until > now ? koreanDay(until - 1) - koreanDay(now) : -1);
export const leftText = (n) => (n > 0 ? t(`${n}일 남음`, `${n} day${n === 1 ? '' : 's'} left`) : n ? t('끝남', 'Ended') : t('오늘 끝남', 'Ends today'));
/** 때: 오늘이면 '오늘 18:49', 올해면 '12. 13. 18:49', 다른 해는 연도까지 */
export function when(ms) {
  const d = day(ms);
  const text = d === day(Date.now()) ? t('오늘', 'today') : thisYear(ms) ? d.replace(/^\d{4}\. |, \d{4}$/, '') : d;
  return text + ' ' + clock.format(ms);
}
/** 얼마 전: 방금 · 3분 전 · 2시간 전, 하루가 넘으면 때 */
export function ago(ms) {
  const m = Math.floor((Date.now() - ms) / 60000);
  if (m < 1) return t('방금', 'just now');
  if (m < 60) return t(`${m}분 전`, `${m}m ago`);
  return m < 1440 ? t(`${Math.floor(m / 60)}시간 전`, `${Math.floor(m / 60)}h ago`) : when(ms);
}

export function duration(ms) {
  const m = Math.floor(ms / 60000), h = Math.floor(m / 60), d = Math.floor(h / 24);
  if (d > 0) return t(`${d}일 ${h % 24}시간`, `${d}d ${h % 24}h`);
  if (h > 0) return t(`${h}시간 ${m % 60}분`, `${h}h ${m % 60}m`);
  return t(`${m}분`, `${m}m`);
}

export const bytes = (n) => (n >= 1048576 ? (n / 1048576).toFixed(1) + ' MB' : Math.max(0, Math.round(n / 1024)) + ' KB');

export const plain = (spans) => (spans || []).map((x) => x.t || '').join('');
