// 운영 화면의 회원 탭(지금 사용 중도 여기)·회원 창·관리자 탭 (3.9.0).
// 서버에서 온 글자(회원 이름·서버 이름·사유)는 모두 textContent 로만 넣는다.
import { el, t, toast, day, endDay, longDay, dayTime, when, duration, dialog, loadingDialog, closeDialog, windowOpen, justOpened, actions, confirmBox } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { field, btn, num, text, newRef, guard, loader, running, addDays, pickFilter, showNumber, refreshAdminCount } from './admin.js';

const FILTERS = [['', '전체', 'All'], ['using', '지금 사용 중', 'In use now'], ['active', '이용권 있음', 'Licensed'], ['soon', '곧 끝남', 'Ending soon'], ['suspended', '정지', 'Suspended'], ['none', '이용권 없음', 'No licence']];
const SOON_DAYS = 7; // 서버의 "곧 끝남" 과 같은 날수

/** 회원을 찾는 칸: 입력이 멈추면 [find] */
function searchBox(id, find) {
  const q = text('', '', 40);
  q.id = id;
  q.placeholder = t('이름·닉네임·UUID 로 찾기', 'Search by name, nickname or UUID');
  let timer = null;
  q.oninput = () => { clearTimeout(timer); timer = setTimeout(find, 250); };
  return q;
}

// ------------------------------------------------------------ 회원의 글
const roleTag = (role) => el('span', 'role', role === 'owner' ? t('주인', 'Owner') : t('관리자', 'Staff'));
const sessionsText = (n) => t(`동시 ${n}개`, `${n} concurrent`);

/** 이름 + 주인·관리자 표시 + (이름과 다른) 계정들을 옅게 */
function nameOf(m) {
  const n = el('span', 'nm', m.name);
  if (m.role) n.append(roleTag(m.role));
  const others = m.accounts.map((a) => a.name).filter((x) => x !== m.name);
  if (others.length) n.append(el('span', 'alts', others.join(', ')));
  return n;
}

/** 남은 기간 → [글, 색] */
function leftOf(m) {
  if (m.suspended) return [t('정지됨', 'Suspended'), 'stop'];
  if (m.source === 'none') return [t('이용권 없음', 'No licence'), 'none'];
  if (m.source !== 'license') return [t('무료 이용', 'Free access'), 'inf'];
  if (m.forever) return [t('무기한', 'Unlimited'), 'inf'];
  const n = m.daysLeft;
  return [n ? t(`${n}일 남음`, `${n} day${n === 1 ? '' : 's'} left`) : t('오늘 끝남', 'Ends today'), n <= SOON_DAYS ? 'soon' : ''];
}

/** 이용권이 없을 때: 끝난 날, 한 번도 없었으면 가입한 날 */
const sinceText = (m) => (m.source === 'none' && m.until ? t(`${endDay(m.until)} 끝남`, `ended ${endDay(m.until)}`) : t(`${longDay(m.createdAt)} 가입`, `joined ${longDay(m.createdAt)}`));

/** 줄의 끝: 정지 사유 · 끝나는 날과 동시 수 · 가입한 날 */
function moreOf(m) {
  if (m.suspended) return m.suspendReason || '';
  if (m.source !== 'license') return sinceText(m);
  return (m.forever ? '' : t(`${endDay(m.until)} 까지 · `, `until ${endDay(m.until)} · `)) + sessionsText(m.sessions);
}

const onlineFor = (s) => duration(Math.max(0, Date.now() - (s.since || Date.now())));
const waiting = (s) => (s.state === 'WAITING_RECONNECT' ? t('재접속 대기', 'waiting to reconnect') : t('접속하는 중', 'connecting'));

/** 지금 무엇을 하는지: 바다마을 야생 2시간 13분, 산호섬 RPG 재접속 대기 · 사이트 열어 둠 */
function usingText(now) {
  const servers = now.servers.map((s) => `${s.name || s.address} ${s.state === 'ONLINE' ? onlineFor(s) : waiting(s)}`).join(', ');
  return [servers, now.screens && t('사이트 열어 둠', 'site open')].filter(Boolean).join(' · ');
}

// ------------------------------------------------------------ 회원 탭
let seen = null; // 보고 있는 목록: { list, load, filter, day = 받은 날(한국) }

/** [first] = 처음 거르기 (위의 숫자를 눌러 왔으면 그것) */
export function tabMembers(body, first) {
  const q = searchBox('mem-q', () => load());
  const chips = el('div', 'chips');
  chips.id = 'mem-chips';
  const total = el('p', 'muted small-text');
  total.id = 'mem-total';
  total.hidden = true;
  const list = el('div');
  list.id = 'mem-list';
  const here = { list, filter: first, day: day(Date.now()) };
  const load = loader(list, () => api('GET', `admin/members?filter=${here.filter}&q=${encodeURIComponent(q.value.trim())}`), (r) => {
    here.day = day(Date.now());
    const using = here.filter === 'using';
    const cut = r.total > r.members.length;
    total.hidden = !using && !cut;
    total.textContent = [using && t(`${r.total}명 · 잠수 ${r.sessions}개`, `${r.total} members · ${r.sessions} AFK sessions`),
      cut && t(`${r.members.length}명까지만 보입니다. 이름으로 찾아 주세요`, `showing the first ${r.members.length}; search by name`)].filter(Boolean).join(' · ');
    const held = list.contains(document.activeElement) && document.activeElement.dataset.id; // 저절로 새로 받아도 키보드 자리는 그대로
    list.replaceChildren(...r.members.map((m) => memberRow(m, using, load)));
    if (held) { const b = list.querySelector(`[data-id="${held}"]`); if (b) b.focus({ preventScroll: true }); }
    if (!r.members.length) list.append(el('p', 'muted pad', q.value.trim() ? t('찾는 회원이 없습니다.', 'No matching members.') : t('회원이 없습니다.', 'No members.')));
    if (!q.value.trim()) showNumber(here.filter, r.total);
  });
  here.load = load;
  seen = here;
  for (const [f, ko, en] of FILTERS) {
    const b = btn(t(ko, en), 'chip', () => { here.filter = f; pickFilter(f); mark(); load(); });
    b.dataset.filter = f;
    chips.append(b);
  }
  const mark = () => { for (const b of chips.children) b.classList.toggle('on', b.dataset.filter === here.filter); };
  mark();
  body.append(q, chips, total, list);
  load();
}

/** 10초마다 부른다: "지금 사용 중" 을 보는 동안만 새로 받는다 (창이 떠 있거나 화면을 가렸으면 쉼). 다른 거르기는 한국 날짜가 바뀌었을 때만 — 남은 날 */
export function tickMembers() {
  if (!seen || !state.adminOpen || !seen.list.isConnected || document.hidden || windowOpen()) return;
  if (seen.filter === 'using' || seen.day !== day(Date.now())) seen.load(true);
}

function memberRow(m, using, load) {
  const row = btn('', 'ghost mem2 mem-row' + (using ? ' using' : ''), () => openMember(m, load));
  row.dataset.id = m.id;
  const [left, cls] = leftOf(m);
  row.append(nameOf(m), el('span', 'left ' + cls, left), el('span', 'more', using ? usingText(m.now) : moreOf(m)), el('span', 'go', '›'));
  return row;
}

// ------------------------------------------------------------ 회원 창
/** 회원 창을 연다. 목록의 값은 받은 지 오래됐을 수 있어 새로 받는다 — 미리 보기가 실제로 늘어날 날과 같게 */
async function openMember({ id, name }, load) {
  const still = loadingDialog(name);
  const r = await act(() => Promise.all([api('GET', 'admin/members?q=' + encodeURIComponent(id)), api('GET', `admin/members/${id}/ledger`)]));
  if (!still()) return;
  const m = r && r[0].members.find((x) => x.id === id);
  if (m) memberDialog(m, r[1].entries, load);
  else { closeDialog(); load(); } // 그 사이 탈퇴함 (까닭은 알림으로)
}

function memberDialog(m, entries, load) {
  dialog((box, close) => {
    const done = (r, msg) => {
      if (!r) return;
      toast(r.duplicate ? t('이미 처리한 요청입니다', 'Already processed') : msg);
      close();
      load();
      refreshAdminCount();
    };
    const head = el('h2', null, m.name);
    if (m.role) head.append(roleTag(m.role));
    const [left, cls] = leftOf(m);
    box.append(head, el('div', 'big-left left ' + cls, left), el('div', 'muted small-text', aboutText(m)));
    if (m.now) box.append(el('div', 'set-section', t('지금', 'Now')), ...nowRows(m.now));
    const mine = state.owner || !m.role; // 주인·관리자의 이용권은 주인만 (서버도 막는다)
    if (!mine) box.append(el('div', 'note-box', t('주인과 관리자의 이용권은 주인만 바꿀 수 있습니다.', "Only the owner can change the owner's or staff members' licences.")));
    else {
      if (!m.forever) box.append(...extendPart(m, done));
      box.append(...setPart(m, done));
    }
    box.append(el('div', 'set-section', entries.length < 200 ? t('기록', 'History') : t('기록 (최근 200개)', 'History (latest 200)')), history(entries));
    if (state.owner && !m.role) {
      const leave = btn(t('대신 탈퇴시키기', 'Delete this membership'), 'ghost small leave-for', () => leaveDialog(m, load));
      box.append(leave);
    }
    const ref = newRef();
    const stop = m.suspended
      ? [t('정지 풀기', 'Lift suspension'), 'plain apart', guard(async () => done(await act(() => api('POST', `admin/members/${m.id}/unsuspend`, { ref })), t('정지를 풀었습니다', 'Suspension lifted')))]
      : [t('이용 정지', 'Suspend'), 'danger apart', () => suspendDialog(m, load)];
    actions(box, ...(mine ? [stop] : []), [t('닫기', 'Close'), 'primary', close]);
  });
}

/** 큰 글 아래 한 줄: 2027. 1. 24. 오후 6:49 까지 · 동시 2개 · 계정 Coral_Min */
function aboutText(m) {
  const accounts = m.accounts.map((a) => a.name).join(', ');
  const until = m.forever ? m.suspended && t('무기한', 'Unlimited') : t(`${dayTime(m.until)} 까지`, `until ${dayTime(m.until)}`);
  return [m.suspended && m.suspendReason, ...(running(m) ? [until, sessionsText(m.sessions)] : [sinceText(m)]),
    accounts ? t(`계정 ${accounts}`, `account ${accounts}`) : t('연결된 계정 없음', 'no linked account')].filter(Boolean).join(' · ');
}

/** 켜 둔 잠수 하나씩(서버 이름 / 주소 · 상태 · 마인크래프트 계정)과 사이트를 열어 둔 화면 수 */
function nowRows(now) {
  const rows = now.servers.map((s) => {
    const row = el('div', 'now-row');
    const st = s.state === 'ONLINE' ? t(`접속 중 ${onlineFor(s)}`, `online ${onlineFor(s)}`) : waiting(s);
    row.append(el('div', null, s.name || s.address), el('div', 'muted small-text', [s.address, st, s.account].filter(Boolean).join(' · ')));
    return row;
  });
  if (now.screens) rows.push(el('div', 'now-row muted small-text', t(`사이트를 열어 둔 화면 ${now.screens}개`, `site open on ${now.screens} screen${now.screens === 1 ? '' : 's'}`)));
  return rows;
}

/** 기간 늘리기: 고르거나 적은 날수로 언제까지가 되는지 미리 보여 주고 단추 하나 */
function extendPart(m, done) {
  const quick = [7, 30, 90];
  const days = num('', 30, 1, 3650);
  days.setAttribute('aria-label', t('늘릴 날수', 'Days to add'));
  let ref; // 성공할 때까지 같은 번호 — 오류 뒤 다시 눌러도 한 번만 늘어난다. 날수를 바꾸면 다른 요청
  const choices = quick.map((n) => btn(t(`${n}일`, `${n} days`), 'choice', () => { days.value = String(n); sync(); }));
  const to = el('span', 'grow');
  const go = btn('', 'primary small', guard(async () => done(await act(() => api('POST', `admin/members/${m.id}/extend`, { days: Number(days.value), ref })), t('기간을 늘렸습니다', 'Extended'))));
  const sync = () => {
    ref = newRef();
    const n = Number(days.value);
    const ok = Number.isInteger(n) && n >= 1 && n <= 3650;
    choices.forEach((c, i) => c.classList.toggle('on', quick[i] === n));
    to.textContent = ok ? `${running(m) ? endDay(m.until) : t('이용권 없음', 'No licence')} → ${endDay(addDays(m, n))}` : t('1~3650 사이로 적어 주세요', 'Enter 1 to 3650');
    go.textContent = ok ? t(`${n}일 늘리기`, `Add ${n} days`) : t('늘리기', 'Add');
    go.disabled = !ok;
  };
  days.oninput = sync;
  sync();
  const pick = el('div', 'ext');
  pick.append(...choices, days, t('일', 'days'));
  const line = el('div', 'ext-line');
  line.append(to, go);
  return [el('div', 'set-section', t('기간 늘리기', 'Add time')), pick, line];
}

/** 끝나는 날을 직접 정하기 (접어 둠): 날짜·무기한·이용권 없음과 동시 수. 지금 값이 채워져 있다 */
function setPart(m, done) {
  const mode = el('select');
  for (const [v, ko, en] of [['date', '이날까지', 'Until this day'], ['forever', '무기한', 'Unlimited'], ['none', '이용권 없음', 'No licence']]) { const o = el('option', null, t(ko, en)); o.value = v; mode.append(o); }
  mode.value = m.forever ? 'forever' : 'date';
  const date = el('input');
  date.type = 'date';
  if (running(m) && !m.forever) date.value = new Date(m.until - 1 + 9 * 3600000).toISOString().slice(0, 10); // 한국 날짜
  const sessions = num('', m.sessions || 2, 0, 10);
  let ref = newRef();
  for (const c of [mode, date, sessions]) c.addEventListener('input', () => { ref = newRef(); date.hidden = mode.value !== 'date'; });
  date.hidden = mode.value !== 'date';
  const set = btn(t('이대로 정하기', 'Set this'), 'plain', guard(async () => {
    const o = { sessions: Number(sessions.value), ref, until: null };
    if (mode.value === 'forever') o.forever = true;
    else if (mode.value === 'date') {
      if (!date.value) { toast(t('날짜를 골라 주세요', 'Pick a date')); return; }
      o.until = Date.parse(date.value + 'T23:59:59+09:00'); // 그날 한국 시간 끝까지
    }
    done(await act(() => api('POST', `admin/members/${m.id}/set`, o)), t('이용 기간을 정했습니다', 'Updated'));
  }));
  const part = el('div', 'set-part');
  part.append(mode, date, field(t('동시 잠수 수', 'Concurrent'), sessions), set);
  part.hidden = true;
  const link = btn('', 'ghost fold-link', () => { part.hidden = !part.hidden; label(); if (!part.hidden) part.scrollIntoView({ block: 'nearest' }); });
  const label = () => {
    link.textContent = t('끝나는 날을 직접 정하기 ', 'Set the end date yourself ') + (part.hidden ? '▼' : '▲');
    link.setAttribute('aria-expanded', String(!part.hidden));
  };
  label();
  return [link, part];
}

/** 이용 기간이 바뀐 기록 (최근 것부터): 때 | 무엇을 | 처리한 사람 */
function history(entries) {
  const box = el('div', 'hist');
  for (const e of entries) box.append(el('span', 'm', when(e.at)), el('span', null, historyText(e)), el('span', 'm by', e.byName || ''));
  if (!entries.length) box.append(el('span', 'm', t('없음', 'None')));
  return box;
}

function historyText(e) {
  const whole = (x) => x.replaceAll(' ', '\u00a0'); // 날짜와 "동시 2개" 가 줄 끝에서 갈라지지 않게
  const to = e.foreverAfter ? t('무기한', 'unlimited') : whole(endDay(e.untilAfter || 0));
  const added = (head, ko, en) => head + (e.days ? t(`${ko}${e.days}일 늘림`, `${en}${e.days} days added`) : '') + ` → ${to}`;
  let s;
  if (e.kind === 'key') s = added(t('키를 넣음', 'Key used'), ', ', ', ');
  else if (e.kind === 'deposit') s = added(t(`입금 ${e.ref.replace('dep:', '')} 확인`, `Deposit ${e.ref.replace('dep:', '')} confirmed`), ', ', ', ');
  else if (e.kind === 'admin_extend') s = added('', '직접 ', '');
  else if (e.kind === 'admin_set') s = e.foreverAfter || e.untilAfter ? t(`끝나는 날을 직접 정함 → ${to}`, `End date set → ${to}`) : t('이용권을 없앰', 'Licence removed');
  else if (e.kind === 'suspend') return t('이용 정지', 'Suspended') + (e.note ? ` (${e.note})` : '');
  else if (e.kind === 'unsuspend') return t('정지를 풂', 'Suspension lifted');
  else s = e.kind;
  if (e.sessionsBefore !== e.sessionsAfter) s += ' · ' + whole(e.sessionsBefore ? t(`동시 ${e.sessionsBefore}개 → ${e.sessionsAfter}개`, `${e.sessionsBefore} → ${e.sessionsAfter} concurrent`) : sessionsText(e.sessionsAfter));
  return e.note ? `${s} · ${e.note}` : s;
}

function suspendDialog(m, load) {
  dialog((box, close) => {
    box.append(el('h2', null, t('이용을 정지할까요?', 'Suspend this member?')), el('div', 'big-left', m.name),
      el('p', null, t('켜 둔 잠수가 바로 멈추고, 회원에게는 이용권 화면과 사유가 보입니다. 남은 기간은 그대로 흐릅니다.', 'Running AFK sessions stop at once, and the member sees the licence screen with the reason. The remaining time keeps running.')));
    const reason = text('susp-reason', '', 200);
    let ref = newRef(); // 이 창에서 성공할 때까지 같은 번호
    reason.oninput = () => { ref = newRef(); };
    box.append(field(t('사유 (회원에게 보입니다)', 'Reason (shown to the member)'), reason));
    actions(box, [t('취소', 'Cancel'), 'ghost', () => openMember(m, load)], [t('정지하기', 'Suspend'), 'danger', guard(async () => {
      if (!await act(() => api('POST', `admin/members/${m.id}/suspend`, { reason: reason.value.trim(), ref }))) return;
      toast(t('정지했습니다', 'Suspended'));
      close();
      load();
      refreshAdminCount();
    })]);
  });
}

/** 로그인할 수 없는 회원이 메일로 탈퇴를 요청했을 때 주인이 대신 지운다 (3.11.2). 되돌릴 수 없어 닉네임을 그대로 적어야 눌린다 */
function leaveDialog(m, load) {
  dialog((box, close) => {
    box.append(el('h2', null, t('이 회원을 탈퇴시킬까요?', 'Delete this membership?')), el('div', 'big-left', m.name),
      el('p', null, t('본인이 요청했을 때만 하세요. 켜 둔 잠수가 끊기고 로그인 정보·서버 목록·채팅 기록·차단 목록·기기가 바로 지워집니다. 남은 이용 기간도 사라지며 되돌릴 수 없습니다. 입금 기록은 남습니다.',
        'Do this only when the member has asked for it. Running AFK sessions stop, and the sign-in data, server list, chat logs, block list and devices are deleted at once. The remaining access period is lost, and this cannot be undone. Deposit records are kept.')));
    const name = text('leave-name', '', 40);
    box.append(field(t('닉네임을 그대로 적어 주세요', 'Type the nickname to confirm'), name));
    const go = actions(box, [t('취소', 'Cancel'), 'ghost', () => openMember(m, load)], [t('탈퇴시키기', 'Delete'), 'danger', guard(async () => {
      if (!await act(() => api('POST', `admin/members/${m.id}/leave`, { name: name.value.trim() }))) return;
      toast(t('탈퇴시켰습니다', 'Membership deleted'));
      close();
      load();
      refreshAdminCount();
    })]).lastChild;
    go.disabled = true;
    name.oninput = () => { go.disabled = name.value.trim() !== m.name; };
  });
}

// ------------------------------------------------------------ 관리자 탭 (주인만)
export function tabStaff(body) {
  const list = el('div');
  list.id = 'staff-list';
  const load = loader(list, () => api('GET', 'admin/staff'), (r) => list.replaceChildren(...r.staff.map((m) => staffRow(m, load))));
  const found = el('div');
  found.id = 'staff-found';
  let seq = 0;
  const find = async () => {
    const my = ++seq;
    const name = q.value.trim();
    const r = name && await act(() => api('GET', 'admin/members?q=' + encodeURIComponent(name)));
    if (my !== seq) return;
    found.replaceChildren();
    if (!r) return;
    for (const m of r.members.slice(0, 8)) found.append(foundRow(m, () => { q.value = ''; find(); load(); }));
    if (!r.total) found.append(el('p', 'muted small-text', t('찾는 회원이 없습니다. 한 번이라도 로그인한 회원만 찾을 수 있습니다.', 'No matching members. Only people who have signed in at least once can be found.')));
    if (r.total > 8) found.append(el('p', 'muted small-text', t(`그 밖에 ${r.total - 8}명이 더 있습니다. 이름을 더 적어 주세요.`, `${r.total - 8} more. Type more of the name.`)));
  };
  const q = searchBox('staff-q', find);
  body.append(list, el('h3', null, t('관리자 추가', 'Add staff')), q, found, el('div', 'note-box', t(
    '관리자는 입금 확인·키·회원만 다룹니다. 판매 설정(계좌번호)과 관리자 추가는 주인만 할 수 있고, 주인과 다른 관리자의 이용권은 관리자가 바꿀 수 없습니다.\n\n믿는 사람만 추가해 주세요. 관리자는 키를 만들 수 있어서 마음먹으면 자기 이용권도 만들 수 있습니다. 누가 만든 키인지는 키 목록에 남습니다.',
    "Staff handle deposits, keys and members only. Only the owner can change the sales settings (bank account) and add staff, and staff cannot change the owner's or other staff members' licences.\n\nAdd only people you trust. Staff can create keys, so they could give themselves a licence. The key list shows who made each key.")));
  load();
}

function staffLine(m, sub) {
  const row = el('div', 'dep2 staff-row');
  const info = el('div', 'grow');
  info.append(nameOf(m), el('div', 'muted small-text', sub));
  row.append(info);
  return row;
}

function staffRow(m, load) {
  if (m.role === 'owner') return staffLine(m, t('설정 파일에 적힌 계정 · 여기서는 뺄 수 없음', 'Set in the config file · cannot be removed here'));
  const row = staffLine(m, [t(`${longDay(m.since)}에 추가`, `added ${longDay(m.since)}`), m.byName, m.suspended && t('정지된 동안 관리자 일을 할 수 없음', 'cannot work while suspended')].filter(Boolean).join(' · '));
  row.append(btn(t('빼기', 'Remove'), 'plain small', () => confirmBox(t('관리자에서 뺄까요?', 'Remove from staff?'),
    t(`${m.name}\n\n보고 있던 운영 화면이 바로 닫힙니다. 이용권과 만든 키는 그대로이고, 언제든 다시 추가할 수 있습니다.`, `${m.name}\n\nTheir admin screen closes at once. Their licence and the keys they made stay, and you can add them again at any time.`), t('빼기', 'Remove'),
    async () => { if (await act(() => api('DELETE', 'admin/staff/' + m.id))) { toast(t('관리자에서 뺐습니다', 'Removed from staff')); } load(); }, true)));
  return row;
}

/** 찾은 회원 한 줄. 이미 주인·관리자이거나 정지된 회원에는 단추가 없다 */
function foundRow(m, done) {
  const row = staffLine(m, `${leftOf(m)[0]} · ${t(`${longDay(m.createdAt)} 가입`, `joined ${longDay(m.createdAt)}`)}`);
  if (m.suspended) row.append(el('span', 'muted small-text', t('정지된 회원은 추가할 수 없습니다', 'Suspended members cannot be added')));
  else if (!m.role) row.append(btn(t('관리자로 추가', 'Add as staff'), 'primary small staff-add', () => addDialog(m, done)));
  return row;
}

function addDialog(m, done) {
  const lines = [t('입금 확인, 키 만들기, 회원의 기간 늘리기와 정지를 할 수 있게 됩니다.\n판매 설정과 관리자 추가는 할 수 없습니다. 언제든 뺄 수 있습니다.',
    'They will be able to confirm deposits, create keys, extend and suspend members.\nThey cannot change the sales settings or add staff. You can remove them at any time.')];
  if (m.accounts.length > 1) lines.push('', t(`이 회원의 계정: ${m.accounts.map((a) => a.name).join(', ')}\n어느 계정으로 로그인해도 관리자입니다.`, `This member's accounts: ${m.accounts.map((a) => a.name).join(', ')}\nThey are staff whichever account they sign in with.`));
  dialog((box, close) => {
    box.append(el('h2', null, t('관리자로 추가할까요?', 'Add as staff?')), el('div', 'big-left', m.name), el('p', null, lines.join('\n')));
    const go = guard(async () => {
      if (!await act(() => api('POST', 'admin/staff', { member: m.id }))) return;
      toast(t('관리자로 추가했습니다', 'Added as staff'));
      close();
      done();
    });
    actions(box, [t('취소', 'Cancel'), 'ghost', close], [t('관리자로 추가', 'Add as staff'), 'primary', (ev) => { if (!justOpened()) go(ev); }]);
  });
}
