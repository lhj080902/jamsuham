// 이용권: 머리 줄 표시, 이용권 화면(이용 기간이 없을 때), 계정 창의 이용권 칸, 키 넣기·입금 요청.
// 서버에서 온 글자(사유·입금자 이름·공지·계좌)는 모두 textContent 로만 넣는다.
import { $, el, t, toast, loading, kst, dayTime, daysLeft, leftText, SOON_DAYS } from './ui.js';
import { state, isActive, onlyServers } from './state.js';
import { api, act } from './api.js';
import { syncBack } from './nav.js';
import { onlyText } from './login.js';
import { linkSection } from './link.js';
import { feedbackLink, syncFeedback } from './feedback.js';

export const won = (n) => t(`${n.toLocaleString('ko-KR')}원`, `KRW ${n.toLocaleString('en-US')}`);

/** 남은 날 — 서버의 시각으로 (이 컴퓨터의 시계가 틀려도 같게) */
const left = (a) => daysLeft(a.until, Date.now() + state.clockAhead);

/** 머리 줄에 쓰는 짧은 글 ('' = 보이지 않음: premiumMode=open 이라 이용권이 필요 없을 때). 기한이 있으면 남은 날 (3.12.1). [short] = 폰 위 줄용 ('D-남은 날') */
function allowanceLabel(a, short = false) {
  if (!a || a.source === 'open') return '';
  if (a.source === 'suspended') return t('정지됨', 'Suspended');
  if (!a.active) return t('이용권 없음', 'No licence');
  const free = a.source === 'free';
  if (a.forever) return free ? t('무료 이용', 'Free access') : t('무기한', 'Unlimited');
  const n = left(a);
  if (short) return n > 0 ? t(`D-${n}`, `${n}d`) : n ? leftText(n) : t('D-DAY', 'Today');
  return (free ? t('무료 이용 ', 'Free access: ') : t('이용권 ', 'Licence: ')) + leftText(n);
}

export function renderLicenseBadge() {
  const a = state.license;
  const b = $('lic');
  let text = allowanceLabel(a);
  if (text && a.active && a.sessions > 0) {
    const n = [...state.sessions.values()].filter(isActive).length;
    text += t(` · 동시 ${n}/${a.sessions}`, ` · ${n}/${a.sessions} concurrent`);
  }
  b.hidden = !text;
  b.title = text && statusText(a); // 끝나는 때까지 (누르면 나오는 계정 창의 글과 같다)
  b.classList.toggle('soon', !!text && a.active && !a.forever && left(a) <= SOON_DAYS);
  // 좁은 화면(700px 이하)은 짧은 글만 보인다 (style.css 의 .lic-long·.lic-short) — 동시 접속 수는 빼고, 누르면 계정 창의 이용권 칸
  b.replaceChildren(el('span', 'lic-long', text), el('span', 'lic-short', allowanceLabel(a, true)));
  $('btn-admin').hidden = !state.admin;
  document.querySelector('.top').classList.toggle('ops', state.admin);
}

/** 이용 기간이 없고 운영자가 아니면 이용권 화면만 보이고 서버 목록·세션은 숨긴다 */
export function renderLicensePane() {
  const a = state.license;
  state.needsLicense = !!a && !a.active && !state.admin;
  showPanes();
  if (state.needsLicense) fill($('license-pane'), true);
  renderLicenseBadge();
}

/** 위 줄 아래에 보이는 것 하나: 건의·문의 > 이용권 화면 > 운영 화면 > 서버 목록·세션 */
export function showPanes() {
  const top = state.feedbackOpen ? 'feedback' : state.needsLicense ? 'license-pane' : state.adminOpen ? 'admin' : null;
  for (const id of ['feedback', 'license-pane', 'admin']) $(id).hidden = id !== top;
  document.querySelector('#main .layout').hidden = !!top;
  syncBack();
}

// 이용권 칸이 들어 있는 상자들 (이용 기간이 바뀌면 열려 있는 것을 다시 그린다. 이용권 화면은 renderLicensePane 이 따로 그린다)
const live = new Set();
const seqOf = new WeakMap();

/** 이용 기간이 바뀌었다는 실시간 소식 (키·입금 확인·운영자의 연장·지정·정지) */
export function onLicense(allowance) {
  state.license = allowance;
  renderLicensePane();
  syncFeedback();
  for (const box of [...live]) {
    if (!box.isConnected) { live.delete(box); continue; }
    fill(box, false);
  }
}

/** 계정 창의 이용권 칸: [container] 안에 그린다 */
export function licenseSection(container) {
  live.add(container);
  return fill(container, false);
}

const STATUS = {
  pending: () => t('확인 대기', 'Waiting for confirmation'),
  confirmed: () => t('확인됨', 'Confirmed'),
  rejected: () => t('거절됨', 'Rejected'),
  cancelled: () => t('취소함', 'Cancelled'),
};

/** 서버 요청 하나를 하고 실패하면 [errBox] 에 이유를 적는다 (로그인이 풀렸으면 로그인 화면으로) */
async function call(fn, errBox) {
  errBox.hidden = true;
  try {
    return await fn();
  } catch (e) {
    if (e.status === 401) { await act(() => { throw e; }); return undefined; }
    errBox.textContent = e.message;
    errBox.hidden = false;
    return undefined;
  }
}

function statusText(a) {
  if (a.source === 'suspended') return t('이용이 정지되었습니다.', 'Your access is suspended.') + (a.reason ? t(' 사유: ', ' Reason: ') + a.reason : '');
  if (!a.active) return t('이용권이 없습니다. 이용권 키를 넣거나 입금한 뒤 요청해 주세요.', 'You have no licence. Enter a licence key or request one by bank transfer.');
  const sessions = t(`동시 잠수 ${a.sessions}개`, `${a.sessions} concurrent`);
  if (a.source === 'open') return t('이용권 없이 쓸 수 있습니다. ', 'No licence is needed. ') + sessions;
  const period = a.forever ? '' : leftText(left(a)) + t(` · ${dayTime(a.until)} 까지 · `, ` · until ${dayTime(a.until)} · `);
  if (a.source === 'free') return t('무료 이용권을 쓰고 있습니다. ', 'You have free access. ') + period + sessions;
  return (a.forever ? t('이용 기간: 무기한 · ', 'Access: unlimited · ') : t('이용 기간: ', 'Access: ') + period) + sessions;
}

async function fill(container, full) {
  const seq = (seqOf.get(container) || 0) + 1;
  seqOf.set(container, seq);
  if (!container.childElementCount) container.append(loading());
  let info;
  try {
    info = await api('GET', 'license');
  } catch (e) {
    if (seqOf.get(container) !== seq) return;
    if (e.status === 401) { await act(() => { throw e; }); return; }
    container.replaceChildren(el('p', 'error', e.message));
    return;
  }
  if (seqOf.get(container) !== seq) return; // 더 새로 그리는 중
  const a = info.allowance;
  const reload = () => fill(container, full);
  const box = [];
  if (full) box.push(el('h2', null, t('이용권', 'Licence')));
  const status = el('p', 'lic-status' + (a.active ? '' : ' warn'), statusText(a));
  box.push(status);
  if (info.notice) box.push(el('p', 'site-notice', info.notice));

  // 키 넣기
  box.push(el('label', null, t('이용권 키', 'Licence key')));
  const keyRow = el('div', 'row');
  const key = el('input', 'lic-key');
  key.placeholder = 'JAMSU-XXXX-XXXX-XXXX';
  key.autocomplete = 'off';
  key.maxLength = 40;
  const redeem = el('button', 'plain lic-redeem', t('넣기', 'Apply'));
  redeem.type = 'button';
  const keyErr = el('p', 'error lic-error');
  keyErr.hidden = true;
  const submitKey = async () => {
    const v = key.value.trim();
    if (!v) return;
    redeem.disabled = true;
    const r = await call(() => api('POST', 'license/redeem', { key: v }), keyErr);
    redeem.disabled = false;
    if (r) { toast(t('이용권 키를 넣었습니다', 'Licence key applied')); onLicense(r.allowance); }
  };
  redeem.onclick = submitKey;
  key.addEventListener('keydown', (ev) => { if (ev.key === 'Enter') submitKey(); });
  keyRow.append(key, redeem);
  box.push(keyRow, keyErr);

  if (full && onlyServers()) box.push(el('p', 'site-notice', onlyText(onlyServers())));

  // 요금제 (가격은 0 보다 클 때만 보인다)
  if (full && info.plans.length) {
    box.push(el('label', null, t('요금제', 'Plans')));
    const list = el('div', 'plans');
    for (const p of info.plans) {
      const row = el('div', 'plan');
      row.append(el('b', null, p.name));
      const parts = [t(`${p.days}일`, `${p.days} days`), t(`동시 잠수 ${p.sessions}개`, `${p.sessions} concurrent`)];
      if (p.price > 0) parts.push(won(p.price));
      row.append(el('span', 'muted', parts.join(' · ')));
      list.append(row);
    }
    box.push(list);
  }

  // 입금 요청
  const payable = info.plans.filter((p) => p.price > 0);
  if (payable.length || info.deposits.length) {
    box.push(el('label', null, t('입금으로 이용권 받기', 'Get a licence by bank transfer')));
    if (info.bank) box.push(el('p', 'lic-bank', info.bank));
    if (!info.pending && payable.length) {
      const sel = el('select', 'lic-plan');
      for (const p of payable) { const o = el('option', null, `${p.name} · ${won(p.price)}`); o.value = p.id; sel.append(o); }
      const name = el('input', 'lic-depositor');
      name.maxLength = 20;
      name.autocomplete = 'off';
      name.placeholder = t('입금자 이름', 'Depositor name');
      const go = el('button', 'primary lic-deposit', t('입금했어요', 'I have paid'));
      go.type = 'button';
      const depErr = el('p', 'error lic-error');
      depErr.hidden = true;
      go.onclick = async () => {
        if (!name.value.trim()) { depErr.textContent = t('입금자 이름을 적어 주세요', 'Enter the depositor name'); depErr.hidden = false; return; }
        go.disabled = true;
        const r = await call(() => api('POST', 'license/deposit', { plan: sel.value, depositor: name.value.trim() }), depErr);
        go.disabled = false;
        if (r) reload();
      };
      const row = el('div', 'row lic-dep-form');
      row.append(name, go);
      box.push(sel, row, depErr);
      box.push(el('p', 'hint', t('요금제를 고르고, 계좌로 보낸 입금자 이름을 적은 뒤 눌러 주세요. 운영자가 입금을 확인하면 바로 이용할 수 있습니다.', 'Pick a plan, enter the name used on the transfer and press the button. Once the operator confirms the payment you can use the service.')));
    }
    for (const d of info.deposits) {
      const row = el('div', 'lic-dep ' + d.status);
      let text = `${d.id} · ${d.planName} · ${won(d.amount)} · ${STATUS[d.status] ? STATUS[d.status]() : d.status}`;
      if (d.status === 'rejected' && d.reason) text += t(` (사유: ${d.reason})`, ` (reason: ${d.reason})`);
      row.append(el('span', 'grow', text), el('span', 'muted small-text', kst(d.createdAt)));
      if (d.status === 'pending') {
        const cancel = el('button', 'ghost small lic-cancel', t('취소', 'Cancel'));
        cancel.type = 'button';
        cancel.onclick = async () => { if (await act(() => api('DELETE', 'license/deposit'))) reload(); };
        row.append(cancel);
      }
      box.push(row);
    }
  }
  // 이용권이 없어도 모드를 받고 게임·앱을 연결할 수 있다 (3.11.1)
  if (full) box.push(linkSection(), feedbackLink());
  container.replaceChildren(...box);
}
