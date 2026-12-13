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
  clearTimeout(toast.timer);
  toast.timer = setTimeout(() => { e.hidden = true; }, 3200);
}

// ------------------------------------------------------------ 대화상자
let locked = false; // 닫을 수 없는 창 (약관 동의)
/** 지금 열려 있는(또는 곧 만들) 창을 닫을 수 없게 한다 — 바깥을 눌러도 Esc 로도 안 닫힘. 다음 dialog() 때 풀림 */
export const lockDialog = () => { locked = true; };
export function dialog(build) {
  const d = $('dialog');
  d.replaceChildren();
  locked = false;
  const close = () => { locked = false; $('shade').hidden = true; d.replaceChildren(); dialog.onClose = null; };
  build(d, close);
  $('shade').hidden = false;
  return close;
}
export function closeDialog() {
  if (locked) return;
  const f = dialog.onClose;
  $('shade').hidden = true;
  $('dialog').replaceChildren();
  dialog.onClose = null;
  if (f) f();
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
const kstDay = new Intl.DateTimeFormat('ko-KR', KST);
export const kst = (ms) => kstFull.format(new Date(ms));
export const kstDate = (ms) => kstDay.format(new Date(ms));

export function duration(ms) {
  const m = Math.floor(ms / 60000), h = Math.floor(m / 60), d = Math.floor(h / 24);
  if (d > 0) return t(`${d}일 ${h % 24}시간`, `${d}d ${h % 24}h`);
  if (h > 0) return t(`${h}시간 ${m % 60}분`, `${h}h ${m % 60}m`);
  return t(`${m}분`, `${m}m`);
}

export const bytes = (n) => (n >= 1048576 ? (n / 1048576).toFixed(1) + ' MB' : Math.max(0, Math.round(n / 1024)) + ' KB');

export const plain = (spans) => (spans || []).map((x) => x.t || '').join('');
