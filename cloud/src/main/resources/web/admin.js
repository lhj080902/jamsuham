// 운영 화면: 위의 숫자 다섯 개 · 입금 확인 · 키 · 회원 · 판매 설정 · 관리자 (뒤의 둘은 주인만 — 서버도 막는다).
// 서버에서 온 글자(회원 이름·입금자·메모·사유)는 모두 textContent 로만 넣는다.
import { $, el, t, toast, kst, when, ago, endDay, dialog, closeDialog, justOpened, actions, confirmBox, copyText, loading } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { renderLicensePane, won } from './license.js';

let tab = 'deposits';
let filter = ''; // 회원 탭의 거르기 ('' = 전체, 나머지는 서버의 이름 그대로 — using·active·soon·suspended·none)
let reload = () => {}; // 지금 탭의 목록을 새로 받는다
const OWNER_ONLY = new Set(['site', 'staff']);

export function openAdmin() {
  state.adminOpen = true;
  renderLicensePane();
  showAdminTab();
  refreshAdminCount();
}

export function closeAdmin() {
  state.adminOpen = false;
  renderLicensePane();
}

let sumSeq = 0; // 늦게 온 예전 답이 그 뒤의 소식을 덮지 않게

/** 대기 입금 수: 머리 줄 [운영] 옆의 "(n)" 와 운영 화면의 첫 숫자 */
function showPending(n) {
  $('admin-count').textContent = n > 0 ? `(${n})` : '';
  showNumber('deposits', n);
}

function showNumber(go, n) {
  const b = document.querySelector(`#admin-sum [data-go=${go}]`);
  b.querySelector('b').textContent = String(n);
  b.classList.toggle('zero', !n);
}

/** 숫자들을 새로 받는다 (운영 화면이 닫혀 있어도 [운영] 옆의 대기 입금 수는 보인다). 30초마다, 그리고 무엇을 처리할 때마다 */
export async function refreshAdminCount() {
  if (!state.admin) return;
  const my = ++sumSeq;
  const s = await api('GET', 'admin/summary').catch(() => null);
  if (!s || my !== sumSeq) return;
  showPending(s.pendingDeposits);
  showNumber('using', s.usingMembers);
  showNumber('active', s.activeMembers);
  showNumber('soon', s.soonMembers);
  showNumber('suspended', s.suspendedMembers);
  for (const e of $('admin-body').querySelectorAll('[data-ago]')) e.textContent = ago(Number(e.dataset.ago)); // "3분 전" 도 흐른다
}

export function wireAdmin() {
  $('btn-admin').onclick = openAdmin;
  $('admin-back').onclick = closeAdmin;
  for (const b of document.querySelectorAll('.admin-tab')) b.onclick = () => showAdminTab(b.dataset.tab, { filter: '' });
  for (const b of $('admin-sum').children) b.onclick = () => (b.dataset.go === 'deposits' ? showAdminTab('deposits') : showAdminTab('members', { filter: b.dataset.go }));
}

const TABS = { deposits: tabDeposits, keys: tabKeys, members: tabMembers, site: tabSite, staff: () => {} };

/** [name] 탭을 연다 (없으면 지금 탭을 다시). [filter] = 회원 탭의 거르기 */
export function showAdminTab(name = tab, { filter: f = filter } = {}) {
  tab = OWNER_ONLY.has(name) && !state.owner ? 'deposits' : name;
  filter = f;
  reload = () => {};
  markTabs();
  const box = el('div'); // 탭마다 새 상자 — 답을 늦게 받은 탭이 그 사이 연 다른 탭에 붙지 않게
  $('admin-body').replaceChildren(box);
  TABS[tab](box);
}

function markTabs() {
  for (const b of document.querySelectorAll('.admin-tab')) {
    b.hidden = OWNER_ONLY.has(b.dataset.tab) && !state.owner;
    b.classList.toggle('on', b.dataset.tab === tab);
  }
  for (const b of $('admin-sum').children) b.classList.toggle('sel', b.dataset.go === (tab === 'members' ? filter : tab));
}

/** 실시간 소식: 입금 요청이 생겼거나 처리됨 (운영 화면을 쓰는 사람의 열려 있는 화면마다) */
export function onDeposit(d) {
  sumSeq++;
  showPending(d.pending);
  if (d.deposit.status === 'pending') toast(t(`새 입금 요청: ${d.deposit.depositor} ${won(d.deposit.amount)}`, `New deposit request: ${d.deposit.depositor} ${won(d.deposit.amount)}`));
  if (!state.adminOpen || deciding) return;
  refreshAdminCount();
  if (tab === 'deposits') reload();
}

/** 실시간 소식: 내 권한이 바뀜 (관리자로 추가됨·빠짐, 정지). 빠졌으면 보던 운영 화면을 창까지 닫는다 */
export function onRole(r) {
  if (state.admin === !!r.admin && state.owner === !!r.owner) return;
  state.admin = !!r.admin;
  state.owner = !!r.owner;
  if (state.adminOpen && !state.admin) {
    closeDialog();
    closeAdmin();
    toast(t('관리자에서 빠져 운영 화면을 닫았습니다', 'You are no longer staff, so the admin screen was closed'));
    return;
  }
  renderLicensePane();
  refreshAdminCount();
  if (!state.adminOpen) return;
  if (OWNER_ONLY.has(tab) && !state.owner) showAdminTab('deposits');
  else markTabs();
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
/** 이름이 붙은 체크 칸 → [label, input] */
const check = (id, label) => { const l = el('label', 'check'), i = el('input'); i.type = 'checkbox'; i.id = id; l.append(i, el('span', null, label)); return [l, i]; };
/**
 * 목록 하나 ([list] = 빈 상자): 처음에는 거품을 띄우고, [get] 의 답을 [draw] 로 그린다. 돌려주는 함수 = 새로 받기 (늦게 온 예전 답은 버린다).
 * 실패하면 까닭은 알림으로 나가고 보이던 것은 그대로
 */
const loader = (list, get, draw) => {
  let seq = 0;
  list.append(loading());
  return async () => {
    const my = ++seq;
    const r = await act(get);
    if (my !== seq || !list.isConnected) return;
    if (r) draw(r);
    else for (const e of list.querySelectorAll('.loading')) e.remove();
  };
};
/** 기간 글자: 무기한 / 없음 / 한국 시각 */
const untilText = (ms, forever) => (forever ? t('무기한', 'Unlimited') : ms == null ? t('없음', 'None') : kst(ms));

// ------------------------------------------------------------ 입금 확인
let deciding = 0; // 내가 처리하는 중인 입금 수 — 그동안 온 소식으로는 목록을 새로 받지 않는다 (끝나면 받는다. 줄이 사라지는 움직임이 끊기지 않게)

function tabDeposits(body) {
  const [lab, all] = check('dep-all', t('처리한 것도 보기', 'Show handled ones too'));
  const list = el('div');
  list.id = 'dep-list';
  body.append(lab, list);
  reload = loader(list, () => api('GET', 'admin/deposits?status=' + (all.checked ? 'all' : 'pending')), (r) => {
    list.replaceChildren(...r.deposits.map(depositRow));
    if (!r.deposits.length) list.append(el('p', 'muted pad', all.checked ? t('입금 요청이 없습니다.', 'No deposit requests.') : t('기다리는 입금 요청이 없습니다.', 'No deposit requests waiting.')));
  });
  all.onchange = reload;
  reload();
}

/** 입금자와 금액 (크게) */
function whoLine(d, cls) {
  const w = el('div', cls);
  w.append(el('span', null, d.depositor), el('span', 'won', won(d.amount)));
  return w;
}

const DECIDED = { confirmed: () => t('확인됨', 'Confirmed'), rejected: () => t('거절됨', 'Rejected'), cancelled: () => t('회원이 취소함', 'Cancelled by the member') };

function depositRow(d) {
  const row = el('div', 'dep2 dep');
  row.dataset.id = d.id;
  const info = el('div', 'grow');
  const sub = el('div', 'muted small-text');
  const at = el('span', null, ago(d.createdAt));
  at.dataset.ago = d.createdAt;
  sub.append(`${d.memberName || t('탈퇴한 회원', 'Deleted member')} · ${d.planName} (${t(`${d.days}일 · 동시 ${d.sessions}개`, `${d.days} days · ${d.sessions} concurrent`)}) · `, at, ` · ${d.id}`);
  info.append(whoLine(d, 'who'), sub);
  row.append(info);
  if (d.status !== 'pending') {
    const label = DECIDED[d.status] ? DECIDED[d.status]() : d.status;
    info.append(el('div', 'small-text', [label, d.decidedAt && when(d.decidedAt), d.decidedByName, d.reason].filter(Boolean).join(' · ')));
  } else if (d.current && d.current.role && !state.owner) {
    row.append(el('span', 'muted small-text', t('주인만 확인할 수 있습니다', 'Only the owner can confirm this')));
  } else {
    // 탈퇴한 회원(current 없음)의 입금은 늘릴 기간이 없다 — 거절하고 돌려주는 것만
    if (d.current) row.append(btn(t('입금 확인', 'Confirm'), 'primary small dep-confirm', () => confirmDialog(d)));
    row.append(btn(t('거절', 'Reject'), 'plain small dep-reject', () => rejectDialog(d)));
  }
  return row;
}

/** 지금 기한 [c] = { until, forever } 로 아직 쓸 수 있는가 */
const running = (c) => !!c.forever || (c.until || 0) > Date.now();
/** 지금 기한에 [days] 를 더하면 끝나는 때 (서버의 License.credit 과 같은 식) */
const addDays = (c, days) => Math.max(Date.now(), c.until || 0) + days * 86400000;

/** 통장과 맞춰 보게 묻는 창: 이름과 금액을 크게, 확인하면 이용 기간이 언제까지가 되는지 */
function confirmDialog(d) {
  const c = d.current;
  const name = d.memberName;
  const sessions = running(c) && c.sessions !== d.sessions ? t(`동시 ${c.sessions}개 → ${d.sessions}개`, `${c.sessions} → ${d.sessions} concurrent`) : t(`동시 ${d.sessions}개`, `${d.sessions} concurrent`);
  const lines = [t('통장에 들어온 이름·금액과 같은지 봐 주세요.', 'Check that the name and amount match your bank account.')];
  if (c.forever) lines.push(t(`${name} 은(는) 무기한이라 확인해도 이용 기간은 그대로입니다.`, `${name} has unlimited access, so the period will not change.`), '', sessions);
  else {
    lines.push(t(`확인하면 ${name} 의 이용 기간이 ${d.days}일 늘어납니다.`, `Confirming adds ${d.days} days to ${name}'s access.`), '');
    const now = running(c) ? endDay(c.until) : t('이용권 없음', 'No licence');
    lines.push(`${now} → ${t(`${endDay(addDays(c, d.days))} 까지`, `until ${endDay(addDays(c, d.days))}`)} · ${sessions}`);
  }
  if (c.suspended) lines.push('', t('정지된 회원입니다. 확인해도 정지는 그대로입니다.', 'This member is suspended. Confirming does not lift the suspension.'));
  dialog((box, close) => {
    box.append(el('h2', null, t('입금을 확인할까요?', 'Confirm this deposit?')), whoLine(d, 'who big-left'), el('p', null, lines.join('\n')));
    const go = guard(() => decide(d, close, 'confirm', {}, t('입금을 확인했습니다', 'Deposit confirmed')));
    actions(box, [t('취소', 'Cancel'), 'ghost', close], [t('입금 확인', 'Confirm'), 'primary', (ev) => { if (!justOpened()) go(ev); }]);
  });
}

function rejectDialog(d) {
  dialog((box, close) => {
    box.append(el('h2', null, t('입금을 거절할까요?', 'Reject this deposit?')), whoLine(d, 'who big-left'));
    const reason = text('reject-reason', '', 100);
    box.append(field(t('거절 사유 (회원에게 보입니다)', 'Reason (shown to the member)'), reason));
    actions(box, [t('취소', 'Cancel'), 'ghost', close], [t('거절하기', 'Reject'), 'danger', guard(async () => {
      if (!reason.value.trim()) { toast(t('사유를 적어 주세요', 'Enter a reason')); return; }
      await decide(d, close, 'reject', { reason: reason.value.trim() }, t('거절했습니다', 'Rejected'));
    })]);
  });
}

/** 입금 하나를 처리하고([what] = confirm·reject) 목록과 숫자를 새로. 내가 처리한 줄은 옆으로 사라진 뒤에 */
async function decide(d, close, what, body, done) {
  deciding++;
  try {
    let failed = null;
    await act(() => api('POST', `admin/deposits/${d.id}/${what}`, body).catch((e) => { failed = e; throw e; }));
    // 연결이 끊긴 것처럼 다시 누르면 될 것은 창을 그대로 둔다. 서버가 거절했으면(다른 사람이 먼저 처리함·탈퇴한 회원) 닫고 새로 받는다
    if (failed && !(failed.status >= 400 && failed.status < 500)) return;
    close();
    if (!failed) {
      toast(done);
      await leave(document.querySelector(`#dep-list [data-id="${d.id}"]`));
    }
  } finally { deciding--; }
  if (tab === 'deposits') reload();
  refreshAdminCount();
}

/** 처리한 줄이 옆으로 사라지고 아래 줄이 올라온다 (0.18초, style.css 의 .dep2.gone). 처리한 것도 보는 중이면 그대로 */
function leave(row) {
  if (!row || $('dep-all').checked) return undefined;
  row.style.marginBottom = -row.offsetHeight + 'px';
  row.classList.add('gone');
  return new Promise((r) => setTimeout(r, 180));
}

// ------------------------------------------------------------ 키
async function tabKeys(body) {
  body.append(loading());
  const site = await act(() => api('GET', 'admin/site'));
  body.replaceChildren();
  if (!site) return;
  const plans = site.plans || [];
  const sel = el('select');
  sel.id = 'key-plan';
  for (const p of plans) { const o = el('option', null, `${p.name} · ${t(`${p.days}일`, `${p.days} days`)} · ${t(`동시 ${p.sessions}개`, `${p.sessions} concurrent`)}`); o.value = p.id; sel.append(o); }
  const custom = el('option', null, t('직접 정하기', 'Custom'));
  custom.value = '';
  sel.append(custom);
  const days = num('', 30, 1, 3650);
  days.id = 'key-days';
  const [foreverLab, forever] = check('key-forever', t('무기한', 'Unlimited'));
  const sessions = num('', 2, 1, 10);
  sessions.id = 'key-sessions';
  const customBox = el('div', 'row key-custom');
  customBox.append(field(t('일수', 'Days'), days), field(t('동시 잠수 수', 'Concurrent'), sessions), foreverLab);
  const count = num('', 1, 1, 50);
  count.id = 'key-count';
  const memo = text('', '', 100);
  memo.id = 'key-memo';
  memo.placeholder = t('예: 이벤트 당첨', 'e.g. event prize');
  const syncCustom = () => { customBox.hidden = sel.value !== ''; days.disabled = forever.checked; };
  sel.onchange = syncCustom;
  forever.onchange = syncCustom;
  syncCustom();
  const made = el('div', 'keys-made-wrap');
  made.hidden = true;
  const madeText = el('pre', 'keys-made');
  madeText.id = 'keys-made';
  made.append(madeText, btn(t('모두 복사', 'Copy all'), 'plain small', () => copyText(madeText.textContent)));
  const head = el('div', 'row list-head');
  const total = el('b', 'grow');
  total.id = 'keys-count';
  const [allLab, all] = check('keys-all', t('쓴 키·취소한 키도 보기', 'Show used and revoked keys too'));
  head.append(total, allLab);
  const list = el('div');
  list.id = 'keys-list';
  reload = loader(list, () => api('GET', 'admin/keys' + (all.checked ? '' : '?unused=1')), (r) => {
    total.textContent = all.checked ? t(`키 ${r.keys.length}개`, `${r.keys.length} keys`) : t(`안 쓴 키 ${r.keys.length}개`, `${r.keys.length} unused keys`);
    list.replaceChildren(...r.keys.map((k) => keyRow(k, plans)));
  });
  all.onchange = reload;
  const make = btn(t('키 만들기', 'Create keys'), 'primary', guard(async () => {
    const o = { count: Number(count.value), memo: memo.value.trim() };
    if (sel.value) o.plan = sel.value;
    else if (forever.checked) { o.forever = true; o.sessions = Number(sessions.value); }
    else { o.days = Number(days.value); o.sessions = Number(sessions.value); }
    const r = await act(() => api('POST', 'admin/keys', o));
    if (!r) return;
    madeText.textContent = r.keys.map((k) => k.key).join('\n');
    made.hidden = false;
    reload();
  }));
  make.id = 'key-make';
  const form = el('div', 'key-form');
  const cell = (cls, e) => { e.classList.add(cls); return e; };
  form.append(cell('k-plan', field(t('요금제', 'Plan'), sel)), cell('k-count', field(t('개수', 'Count'), count)), cell('k-memo', field(t('메모 (회원에게 안 보임)', 'Memo (not shown to members)'), memo)), make, customBox);
  body.append(form, made, head, list);
  reload();
}

function keyRow(k, plans) {
  const row = el('div', 'admin-row key-row');
  const info = el('div', 'grow');
  // 요금제로 만든 키는 이름만. 그 뒤 요금제를 고쳤거나 직접 정한 키는 날수와 동시 수까지
  const p = plans.find((x) => x.id === k.plan);
  const same = p && p.days === k.days && p.sessions === k.sessions;
  const what = [k.plan && (p ? p.name : k.plan), !same && (k.forever ? t('무기한', 'Unlimited') : t(`${k.days}일`, `${k.days} days`)), !same && t(`동시 ${k.sessions}개`, `${k.sessions} concurrent`), k.memo];
  const by = k.mine ? '' : k.createdByName || '';
  what.push(t(`${when(k.createdAt)} ${by ? by + ' ' : ''}만듦`, `made ${when(k.createdAt)}${by ? ' by ' + by : ''}`));
  info.append(el('div', 'mono', k.key), el('div', 'muted small-text', what.filter(Boolean).join(' · ')));
  if (k.usedBy) info.append(el('div', 'small-text', t(`${k.usedByName || '탈퇴한 회원'} 사용 · ${when(k.usedAt)}`, `Used by ${k.usedByName || 'a deleted member'} · ${when(k.usedAt)}`)));
  else if (k.revokedAt) info.append(el('div', 'small-text', t(`취소됨 · ${when(k.revokedAt)}`, `Revoked · ${when(k.revokedAt)}`)));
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
    const r = await act(() => api('GET', `admin/members?filter=${filter}&q=${encodeURIComponent(q.value.trim())}`));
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
  body.append(loading());
  const site = await act(() => api('GET', 'admin/site'));
  body.replaceChildren();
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
  const bar = el('div', 'save-bar');
  bar.append(save);
  body.append(el('h3', null, t('요금제', 'Plans')), plansBox, add, field(t('계좌 안내 (로그인한 회원에게만 보입니다)', 'Bank details (shown to signed-in members only)'), bank),
    el('h3', null, t('사업자 정보', 'Business information')), bizBox, field(t('공지', 'Notice'), notice), bar);
}
