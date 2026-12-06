// 운영자 화면: 입금 확인 · 키 · 회원 · 판매 설정.
// 서버에서 온 글자(회원 이름·입금자·메모·사유)는 모두 textContent 로만 넣는다.
import { $, el, t, toast, kst, dialog, actions, confirmBox, copyText } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { renderLicensePane, won } from './license.js';

let tab = 'deposits';

export function openAdmin() {
  state.adminOpen = true;
  renderLicensePane();
  showAdminTab(tab);
  refreshAdminCount();
}

export function closeAdmin() {
  state.adminOpen = false;
  renderLicensePane();
}

/** 머리 줄 [운영] 옆의 대기 입금 수 "(n)" */
export async function refreshAdminCount() {
  if (!state.admin) return;
  const s = await api('GET', 'admin/summary').catch(() => null);
  if (!s) return;
  $('admin-count').textContent = s.pendingDeposits > 0 ? `(${s.pendingDeposits})` : '';
}

export function wireAdmin() {
  $('btn-admin').onclick = openAdmin;
  $('admin-back').onclick = closeAdmin;
  for (const b of document.querySelectorAll('.admin-tab')) b.onclick = () => showAdminTab(b.dataset.tab);
}

const TABS = { deposits: tabDeposits, keys: tabKeys, members: tabMembers, site: tabSite };

export function showAdminTab(name = tab) {
  tab = name;
  for (const b of document.querySelectorAll('.admin-tab')) b.classList.toggle('on', b.dataset.tab === name);
  const body = $('admin-body');
  body.replaceChildren();
  TABS[name](body);
}

// ------------------------------------------------------------ 공통
const field = (label, input) => { const w = el('div', 'field'); w.append(el('label', null, label), input); return w; };
const btn = (label, cls, fn) => { const b = el('button', cls, label); b.type = 'button'; b.onclick = fn; return b; };
const num = (cls, value, min, max) => { const i = el('input', cls); i.type = 'number'; i.value = String(value); if (min != null) i.min = String(min); if (max != null) i.max = String(max); return i; };
const text = (cls, value, max) => { const i = el('input', cls); i.value = value || ''; if (max) i.maxLength = max; i.autocomplete = 'off'; return i; };
/** 요청마다 새 번호 (같은 번호를 다시 보내면 서버가 한 번만 반영한다) */
const newRef = () => crypto.randomUUID();
/** 눌려 있는 동안 같은 동작을 다시 받지 않고 버튼도 막는다 (두 번 눌러도 요청은 한 번) */
const guard = (fn) => {
  let busy = false;
  return async (ev) => {
    if (busy) return;
    busy = true;
    const b = ev && ev.currentTarget;
    if (b) b.disabled = true;
    try { await fn(); } finally { busy = false; if (b) b.disabled = false; }
  };
};
/** 기간 글자: 무기한 / 없음 / 한국 시각 */
const untilText = (ms, forever) => (forever ? t('무기한', 'Unlimited') : ms == null ? t('없음', 'None') : kst(ms));
const planName = (plans, id) => ((plans || []).find((p) => p.id === id) || {}).name || id;

// ------------------------------------------------------------ 입금 확인
function tabDeposits(body) {
  const all = el('input');
  all.type = 'checkbox';
  all.id = 'dep-all';
  const lab = el('label', 'check');
  lab.append(all, el('span', null, t('처리한 것도 보기', 'Show processed too')));
  const list = el('div');
  list.id = 'dep-list';
  body.append(lab, list);
  const load = async () => {
    const r = await act(() => api('GET', 'admin/deposits?status=' + (all.checked ? 'all' : 'pending')));
    if (!r) return;
    list.replaceChildren();
    if (!r.deposits.length) list.append(el('p', 'muted pad', t('입금 요청이 없습니다.', 'No deposit requests.')));
    for (const d of r.deposits) list.append(depositRow(d, load));
    refreshAdminCount();
  };
  all.onchange = load;
  load();
}

function depositRow(d, reload) {
  const row = el('div', 'admin-row dep');
  const info = el('div', 'grow');
  info.append(el('div', null, `${d.id} · ${d.memberName || d.member} · ${d.depositor}`));
  info.append(el('div', 'muted small-text', `${d.planName} · ${won(d.amount)} · ${kst(d.createdAt)}`));
  if (d.status !== 'pending') {
    const label = { confirmed: t('확인됨', 'Confirmed'), rejected: t('거절됨', 'Rejected'), cancelled: t('취소함', 'Cancelled') }[d.status] || d.status;
    info.append(el('div', 'small-text', label + (d.decidedAt ? ' · ' + kst(d.decidedAt) : '') + (d.reason ? ' · ' + d.reason : '')));
  }
  row.append(info);
  if (d.status === 'pending') {
    row.append(btn(t('확인', 'Confirm'), 'primary small dep-confirm', guard(async () => {
      // 탈퇴한 회원·번호 충돌은 서버가 409 와 이유를 준다 (그대로 띄운다)
      if (await act(() => api('POST', `admin/deposits/${d.id}/confirm`, {}))) { toast(t('입금을 확인했습니다', 'Deposit confirmed')); reload(); }
    })));
    row.append(btn(t('거절', 'Reject'), 'plain small dep-reject', () => rejectDialog(d, reload)));
  }
  return row;
}

function rejectDialog(d, reload) {
  dialog((box, close) => {
    box.append(el('h2', null, t(`${d.id} 거절`, `Reject ${d.id}`)));
    const reason = text('reject-reason', '', 100);
    box.append(field(t('거절 사유 (회원에게 보입니다)', 'Reason (shown to the member)'), reason));
    actions(box, [t('취소', 'Cancel'), 'ghost', close], [t('거절하기', 'Reject'), 'danger', guard(async () => {
      if (!reason.value.trim()) { toast(t('사유를 적어 주세요', 'Enter a reason')); return; }
      if (await act(() => api('POST', `admin/deposits/${d.id}/reject`, { reason: reason.value.trim() }))) { close(); reload(); }
    })]);
  });
}

// ------------------------------------------------------------ 키
async function tabKeys(body) {
  const site = await act(() => api('GET', 'admin/site'));
  if (!site) return;
  const plans = site.plans || [];
  const form = el('div', 'admin-form');
  const sel = el('select');
  sel.id = 'key-plan';
  for (const p of plans) { const o = el('option', null, `${p.name} · ${t(`${p.days}일`, `${p.days} days`)} · ${t(`동시 ${p.sessions}개`, `${p.sessions} concurrent`)}`); o.value = p.id; sel.append(o); }
  const custom = el('option', null, t('직접 정하기', 'Custom'));
  custom.value = '';
  sel.append(custom);
  const days = num('', 30, 1, 3650);
  days.id = 'key-days';
  const forever = el('input');
  forever.type = 'checkbox';
  forever.id = 'key-forever';
  const foreverLab = el('label', 'check');
  foreverLab.append(forever, el('span', null, t('무기한', 'Unlimited')));
  const sessions = num('', 2, 1, 10);
  sessions.id = 'key-sessions';
  const customBox = el('div', 'row wrap');
  customBox.append(field(t('일수', 'Days'), days), field(t('동시 잠수 수', 'Concurrent'), sessions), foreverLab);
  const count = num('', 1, 1, 50);
  count.id = 'key-count';
  const memo = text('', '', 100);
  memo.id = 'key-memo';
  const syncCustom = () => { customBox.hidden = sel.value !== ''; days.disabled = forever.checked; };
  sel.onchange = syncCustom;
  forever.onchange = syncCustom;
  syncCustom();
  const made = el('div', 'keys-made-wrap');
  made.hidden = true;
  const madeText = el('pre', 'keys-made');
  madeText.id = 'keys-made';
  made.append(madeText, btn(t('모두 복사', 'Copy all'), 'plain small', () => copyText(madeText.textContent)));
  const list = el('div');
  list.id = 'keys-list';
  const loadList = async () => {
    const r = await act(() => api('GET', 'admin/keys'));
    if (!r) return;
    list.replaceChildren();
    if (!r.keys.length) list.append(el('p', 'muted pad', t('만든 키가 없습니다.', 'No keys yet.')));
    for (const k of r.keys) list.append(keyRow(k, plans, loadList));
  };
  const make = btn(t('만들기', 'Create'), 'primary', guard(async () => {
    const o = { count: Number(count.value), memo: memo.value.trim() };
    if (sel.value) o.plan = sel.value;
    else if (forever.checked) { o.forever = true; o.sessions = Number(sessions.value); }
    else { o.days = Number(days.value); o.sessions = Number(sessions.value); }
    const r = await act(() => api('POST', 'admin/keys', o));
    if (!r) return;
    madeText.textContent = r.keys.map((k) => k.key).join('\n');
    made.hidden = false;
    loadList();
  }));
  make.id = 'key-make';
  form.append(field(t('요금제', 'Plan'), sel), customBox, field(t('개수 (1~50)', 'Count (1-50)'), count), field(t('메모', 'Memo'), memo), make);
  body.append(form, made, el('h3', null, t('만든 키', 'Keys')), list);
  loadList();
}

function keyRow(k, plans, reload) {
  const row = el('div', 'admin-row key-row');
  const info = el('div', 'grow');
  info.append(el('div', 'mono', k.key));
  const what = k.plan ? planName(plans, k.plan) + ' · ' : '';
  info.append(el('div', 'small-text', what + (k.forever ? t('무기한', 'Unlimited') : t(`${k.days}일`, `${k.days} days`)) + ' · ' + t(`동시 ${k.sessions}개`, `${k.sessions} concurrent`) + (k.memo ? ' · ' + k.memo : '')));
  const status = k.usedBy ? t('쓴 회원: ', 'Used by ') + (k.usedByName || k.usedBy) + ' · ' + kst(k.usedAt) : k.revokedAt ? t('취소됨', 'Revoked') : t('안 씀', 'Unused');
  info.append(el('div', 'muted small-text', status + ' · ' + kst(k.createdAt)));
  row.append(info, btn(t('복사', 'Copy'), 'plain small', () => copyText(k.key)));
  if (!k.usedBy && !k.revokedAt) {
    row.append(btn(t('취소', 'Revoke'), 'ghost small', () => confirmBox(t('키 취소', 'Revoke key'), t('이 키를 쓸 수 없게 할까요?', 'Make this key unusable?'), t('취소하기', 'Revoke'),
      async () => { if (await act(() => api('POST', `admin/keys/${encodeURIComponent(k.key)}/revoke`, {}))) reload(); }, true)));
  }
  return row;
}

// ------------------------------------------------------------ 회원
function tabMembers(body) {
  const q = text('', '', 40);
  q.id = 'mem-q';
  q.placeholder = t('이름·닉네임·UUID 로 찾기', 'Search by name, nickname or UUID');
  const list = el('div');
  list.id = 'mem-list';
  body.append(q, list);
  let timer = null;
  let seq = 0;
  const load = async () => {
    const my = ++seq;
    const r = await act(() => api('GET', 'admin/members?q=' + encodeURIComponent(q.value.trim())));
    if (!r || my !== seq) return;
    list.replaceChildren();
    if (!r.members.length) list.append(el('p', 'muted pad', t('회원이 없습니다.', 'No members.')));
    for (const m of r.members) list.append(memberRow(m, load));
  };
  q.oninput = () => { clearTimeout(timer); timer = setTimeout(load, 250); };
  load();
}

const memberStatus = (m) => (m.suspended ? t('정지됨', 'Suspended') : m.active ? t('이용 중', 'Active') : t('이용 없음', 'Inactive'));

function memberRow(m, reload) {
  const row = el('div', 'admin-row mem-row');
  row.tabIndex = 0;
  const info = el('div', 'grow');
  info.append(el('div', null, m.name));
  const names = m.accounts.map((a) => a.name).join(', ');
  info.append(el('div', 'muted small-text', t(`계정 ${m.accounts.length}개`, `${m.accounts.length} account(s)`) + (names ? ' · ' + names : '')));
  info.append(el('div', 'small-text', `${untilText(m.until, m.forever)} · ${t(`동시 ${m.sessions}`, `${m.sessions} concurrent`)} · ${memberStatus(m)}`));
  row.append(info);
  row.onclick = () => memberDialog(m, reload);
  row.onkeydown = (ev) => { if (ev.key === 'Enter') memberDialog(m, reload); };
  return row;
}

const KIND = {
  key: () => t('키', 'Key'), deposit: () => t('입금', 'Deposit'), admin_extend: () => t('운영자 연장', 'Admin extend'), admin_set: () => t('운영자 지정', 'Admin set'),
  suspend: () => t('정지', 'Suspend'), unsuspend: () => t('정지 풀기', 'Unsuspend'),
};
const byText = (by) => (by === 'system' ? t('시스템', 'System') : (by || '').startsWith('member:') ? t('회원 본인', 'Member') : (by || '').startsWith('admin:') ? t('운영자 ', 'Admin ') + by.slice(6, 14) : by);

function ledgerRow(e) {
  const row = el('div', 'ledger-row small-text');
  const parts = [kst(e.at), (KIND[e.kind] ? KIND[e.kind]() : e.kind) + (e.days ? ` ${e.days}${t('일', 'd')}` : '')];
  parts.push(`${untilText(e.untilBefore, e.foreverBefore)} → ${untilText(e.untilAfter, e.foreverAfter)}`);
  if (e.sessionsBefore !== e.sessionsAfter) parts.push(t(`동시 ${e.sessionsBefore} → ${e.sessionsAfter}`, `${e.sessionsBefore} → ${e.sessionsAfter} concurrent`));
  if (e.suspendedBefore !== e.suspendedAfter) parts.push(e.suspendedAfter ? t('정지', 'suspended') : t('정지 풀림', 'unsuspended'));
  parts.push(t('근거 ', 'ref ') + e.ref, byText(e.by));
  if (e.note) parts.push(e.note);
  row.textContent = parts.join(' · ');
  return row;
}

function memberDialog(m, reload) {
  dialog((box, close) => {
    box.append(el('h2', null, m.name));
    const kv = el('div', 'kv');
    kv.append(el('span', null, t('계정', 'Accounts')), el('span', null, m.accounts.map((a) => a.name).join(', ') || t('계정 0개', '0 accounts')));
    kv.append(el('span', null, t('기한', 'Until')), el('span', null, untilText(m.until, m.forever)));
    kv.append(el('span', null, t('동시 잠수', 'Concurrent')), el('span', null, String(m.sessions)));
    kv.append(el('span', null, t('상태', 'Status')), el('span', null, memberStatus(m) + (m.suspended && m.suspendReason ? ' · ' + m.suspendReason : '')));
    box.append(kv);
    // 요청 번호는 창을 열 때 한 번 만들어 성공할 때까지 다시 쓴다 (오류 뒤 다시 눌러도 같은 번호, 성공하면 창이 닫힌다)
    const refs = { extend: newRef(), set: newRef(), unsuspend: newRef() };
    const done = (r, msg) => { if (r && !r.duplicate) { toast(msg); close(); reload(); } else if (r) { toast(t('이미 처리한 요청입니다', 'Already processed')); } };

    // 연장
    const days = num('', 30, 1, 3650);
    const extend = btn('', 'plain small', guard(async () => done(await act(() => api('POST', `admin/members/${m.id}/extend`, { days: Number(days.value), ref: refs.extend })), t('연장했습니다', 'Extended'))));
    const sync = () => { extend.textContent = t(`${days.value}일 연장`, `Extend ${days.value} days`); };
    days.oninput = () => { refs.extend = newRef(); sync(); }; // 내용이 바뀌면 다른 요청
    sync();
    const extRow = el('div', 'row');
    extRow.append(days, extend);
    box.append(el('label', null, t('연장', 'Extend')), extRow);

    // 기간 지정
    const mode = el('select');
    for (const [v, ko, en] of [['date', '날짜까지', 'Until date'], ['forever', '무기한', 'Unlimited'], ['none', '이용권 없음', 'No licence']]) { const o = el('option', null, t(ko, en)); o.value = v; mode.append(o); }
    const date = el('input');
    date.type = 'date';
    const sessions = num('', m.sessions || 2, 0, 10);
    const syncMode = () => { date.hidden = mode.value !== 'date'; };
    mode.onchange = syncMode;
    syncMode();
    const set = btn(t('기간 지정', 'Set'), 'plain small', guard(async () => {
      const o = { sessions: Number(sessions.value), ref: refs.set };
      if (mode.value === 'forever') { o.forever = true; o.until = null; }
      else if (mode.value === 'none') o.until = null;
      else {
        if (!date.value) { toast(t('날짜를 골라 주세요', 'Pick a date')); return; }
        o.until = Date.parse(date.value + 'T23:59:59+09:00'); // 그 날 한국 시간 끝까지
      }
      done(await act(() => api('POST', `admin/members/${m.id}/set`, o)), t('지정했습니다', 'Updated'));
    }));
    for (const c of [mode, date, sessions]) c.addEventListener('input', () => { refs.set = newRef(); });
    const setRow = el('div', 'row wrap');
    setRow.append(mode, date, field(t('동시', 'Concurrent'), sessions), set);
    box.append(el('label', null, t('기간 지정 (한국 시간)', 'Set period (Korea time)')), setRow);

    // 기록
    box.append(el('label', null, t('기록 (최근 200)', 'History (latest 200)')));
    const led = el('div', 'ledger');
    box.append(led);
    act(() => api('GET', `admin/members/${m.id}/ledger`)).then((r) => {
      if (!r) return;
      if (!r.entries.length) led.append(el('p', 'muted small-text', t('기록이 없습니다.', 'No entries.')));
      for (const e of r.entries) led.append(ledgerRow(e)); // 서버가 최근 것부터 준다
    });

    actions(box,
      m.suspended
        ? [t('정지 풀기', 'Unsuspend'), 'plain', guard(async () => done(await act(() => api('POST', `admin/members/${m.id}/unsuspend`, { ref: refs.unsuspend })), t('정지를 풀었습니다', 'Unsuspended')))]
        : [t('정지', 'Suspend'), 'danger', () => suspendDialog(m, reload, close)],
      [t('닫기', 'Close'), 'primary', close]);
  });
}

function suspendDialog(m, reload) {
  dialog((box, close) => {
    box.append(el('h2', null, t(`${m.name} 정지`, `Suspend ${m.name}`)));
    box.append(el('p', null, t('정지하면 잠수가 멈추고 회원에게 이용권 화면과 사유가 보입니다.', 'Suspending stops AFK and shows the member the licence screen with the reason.')));
    const reason = text('susp-reason', '', 200);
    let ref = newRef(); // 이 창에서 성공할 때까지 같은 번호
    reason.addEventListener('input', () => { ref = newRef(); });
    box.append(field(t('사유 (회원에게 보입니다)', 'Reason (shown to the member)'), reason));
    actions(box, [t('취소', 'Cancel'), 'ghost', () => memberDialog(m, reload)], [t('정지하기', 'Suspend'), 'danger', guard(async () => {
      const r = await act(() => api('POST', `admin/members/${m.id}/suspend`, { reason: reason.value.trim(), ref }));
      if (r) { toast(t('정지했습니다', 'Suspended')); close(); reload(); }
    })]);
  });
}

// ------------------------------------------------------------ 판매 설정
const BIZ = [['name', '상호', 'Business name'], ['owner', '대표자', 'Representative'], ['regNo', '사업자등록번호', 'Business reg. no.'], ['mailOrderNo', '통신판매업 신고번호', 'Mail-order reg. no.'],
  ['address', '주소', 'Address'], ['phone', '전화', 'Phone'], ['email', '이메일', 'Email']];

async function tabSite(body) {
  const site = await act(() => api('GET', 'admin/site'));
  if (!site) return;
  const plansBox = el('div');
  plansBox.id = 'site-plans';
  const addRow = (p) => {
    const row = el('div', 'plan-row');
    row.dataset.id = p.id;
    const name = text('p-name', p.name, 30);
    const days = num('p-days', p.days, 1, 3650);
    const price = num('p-price', p.price, 0, 10000000);
    const sessions = num('p-sessions', p.sessions, 1, 10);
    row.append(field(t('이름', 'Name'), name), field(t('일수', 'Days'), days), field(t('가격(원)', 'Price (KRW)'), price), field(t('동시 수', 'Concurrent'), sessions),
      btn(t('삭제', 'Delete'), 'ghost small', () => row.remove()));
    plansBox.append(row);
  };
  for (const p of site.plans) addRow(p);
  const add = btn(t('+ 요금제 추가', '+ Add plan'), 'plain small', () => addRow({ id: 'p' + Math.random().toString(36).slice(2, 8), name: '', days: 30, price: 0, sessions: 2 }));
  const bank = el('textarea');
  bank.id = 'site-bank';
  bank.maxLength = 500;
  bank.value = site.bank || '';
  const biz = {};
  const bizBox = el('div', 'biz-form');
  for (const [k, ko, en] of BIZ) { biz[k] = text('', (site.business || {})[k], 100); bizBox.append(field(t(ko, en), biz[k])); }
  const notice = el('textarea');
  notice.id = 'site-notice-text';
  notice.maxLength = 200;
  notice.value = site.notice || '';
  const save = btn(t('저장', 'Save'), 'primary', async () => {
    const plans = [...plansBox.querySelectorAll('.plan-row')].map((r) => ({
      id: r.dataset.id, name: r.querySelector('.p-name').value.trim(), days: Number(r.querySelector('.p-days').value),
      price: Number(r.querySelector('.p-price').value), sessions: Number(r.querySelector('.p-sessions').value),
    }));
    if (plans.some((p) => !Number.isFinite(p.days) || !Number.isFinite(p.price) || !Number.isFinite(p.sessions))) { toast(t('일수·가격·동시 수는 숫자로 적어 주세요', 'Days, price and concurrent count must be numbers')); return; }
    const business = {};
    for (const [k] of BIZ) business[k] = biz[k].value.trim();
    if (await act(() => api('PUT', 'admin/site', { plans, bank: bank.value, business, notice: notice.value }))) toast(t('저장했습니다', 'Saved'));
  });
  save.id = 'site-save';
  body.append(el('h3', null, t('요금제', 'Plans')), plansBox, add, field(t('계좌 안내 (로그인한 회원에게만 보입니다)', 'Bank details (shown to signed-in members only)'), bank),
    el('h3', null, t('사업자 정보', 'Business information')), bizBox, field(t('공지', 'Notice'), notice), save);
}
