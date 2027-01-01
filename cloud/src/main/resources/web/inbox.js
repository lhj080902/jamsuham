// 운영 화면의 건의·문의 탭 (3.13.0): 볼 것·처리중·끝난 것, 답하기와 상태 바꾸기, 기각하면서 이용 막기. 한 건의 틀과 주고받은 글은 보낸 사람의 화면(feedback.js)과 같이 쓴다.
// 여럿이 함께 보므로 쓰는 도중에도 목록이 바뀐다 → 열어 둔 동안 아는 줄의 차례는 그대로 두고 새것만 위로, 쓰던 답이 있는 줄은 이 목록에서 빠져도 남긴다.
// 서버에서 온 글자는 모두 textContent 로만 넣는다
import { $, el, t, toast, ago, dialog, loadingDialog, closeDialog, justOpened, actions, confirmBox } from './ui.js';
import { api, act } from './api.js';
import { btn, guard, loader, newRef, running, pickFilter, showNumber, refreshAdminCount } from './admin.js';
import { leftOf, openMember } from './members.js';
import { TEXT_MAX, cards, frame, talk } from './feedback.js';

const LISTS = { wait: () => t('볼 것', 'To see'), working: () => t('처리중', 'In progress'), closed: () => t('끝난 것', 'Closed') };
const NONE = { wait: () => t('볼 건의·문의가 없습니다.', 'Nothing to see right now.'), working: () => t('처리중인 것이 없습니다.', 'Nothing in progress.'), closed: () => t('끝난 것이 없습니다.', 'Nothing closed yet.') };
const MOVED = { working: () => t('처리중으로 옮겼습니다', 'Moved to in progress'), done: () => t('처리완료로 옮겼습니다', 'Marked as done'), rejected: () => t('기각했습니다', 'Declined') };
const MOST = 200; // 서버가 한 번에 주는 수 (HttpFeedback.kt)
const closed = (x) => x.status === 'done' || x.status === 'rejected';

const drafts = new Map(); // 건 번호 → 쓰던 답. 다른 목록·다른 탭에 다녀와도 남고, 새로고침하면 없어진다
const reasons = new Map(); // 건 번호 → 기각하는 창에 쓰던 까닭. 답 칸과 따로 둔다 — 기각을 그만두고 [처리중으로] 를 누르면 보낸 사람에게 가 버린다
/** 다른 운영자가 로그인하면: 앞사람이 쓰던 것을 비운다 */
export const forgetInbox = () => { drafts.clear(); reasons.clear(); };
let load = () => {};

/** 탭을 그린다. [first] = 처음 볼 목록(없으면 볼 것). 돌려주는 함수 = 보던 목록을 새로 받기 */
export function tabFeedback(body, first) {
  const chips = el('div', 'chips'), none = el('p', 'muted pad');
  let list = el('div');
  chips.id = 'in-chips';
  const show = (which) => {
    for (const b of chips.children) b.classList.toggle('on', b.dataset.status === which);
    const old = list;
    list = el('div');
    list.id = 'in-list';
    old.replaceWith(list);
    none.hidden = true;
    load = follow(list, which, (r, shown) => {
      name('wait', r.waiting);
      name('working', r.working);
      none.hidden = shown > 0 && r.items.length < MOST;
      none.textContent = shown ? t(`${MOST}개까지만 보입니다.`, `Showing the latest ${MOST}.`) : NONE[which]();
    });
    load();
  };
  const name = (which, n) => { chips.querySelector(`[data-status=${which}]`).textContent = LISTS[which]() + (n == null ? '' : ' ' + n); };
  for (const which of Object.keys(LISTS)) {
    const b = btn(LISTS[which](), 'chip', () => { pickFilter(which); show(which); });
    b.dataset.status = which;
    chips.append(b);
  }
  body.append(chips, list, none);
  show(first || 'wait');
  return (quiet) => load(quiet);
}

/** 목록 하나를 받아 [list] 에 맞춰 나간다. 그릴 때마다 [told](서버의 답, 보이는 줄의 수) */
function follow(list, which, told) {
  let rows = [], fill = null;
  const get = async () => {
    const r = await api('GET', 'admin/feedback?status=' + which);
    const got = new Set(r.items.map((x) => x.id));
    // 쓰던 답이 있는데 목록에서 빠진 줄: 그 사이 무엇이 바뀌었는지 보이게 그 건만 새로. 지워졌으면 까닭을 알리고 뺀다
    r.stay = await Promise.all(rows.filter((x) => drafts.has(x.id) && !got.has(x.id)).map((x) => api('GET', 'admin/feedback/' + x.id).then((y) => y.item, (e) => {
      if (e.status === 404) { drafts.delete(x.id); toast(e.message); }
      return x;
    })));
    return r;
  };
  return loader(list, get, (r) => {
    const now = new Map([...r.items, ...r.stay].map((x) => [x.id, x]));
    const known = new Set(rows.map((x) => x.id)), here = new Set(r.items.map((x) => x.id));
    rows = [...r.items.filter((x) => !known.has(x.id)), ...rows.filter((x) => here.has(x.id) || drafts.has(x.id)).map((x) => now.get(x.id) || x)];
    if (!fill) { list.replaceChildren(); fill = cards(list, row); }
    keepPlace(list, () => fill(rows));
    told(r, rows.length);
  });
}

/** 위에 줄이 늘거나 줄어도 보던 곳은 그 자리에: 쓰는 칸이, 아니면 맨 위에 보이는 줄이 기준. 맨 위를 보고 있었으면 새 줄이 보이게 둔다 */
function keepPlace(list, change) {
  const box = $('admin-body'), edge = box.getBoundingClientRect().top, typing = document.activeElement;
  const at = typing.tagName === 'TEXTAREA' && list.contains(typing) ? typing : box.scrollTop > 0 ? [...list.children].find((e) => e.getBoundingClientRect().bottom > edge) : null;
  const was = at && at.getBoundingClientRect().top;
  change();
  if (at && at.isConnected) box.scrollTop += at.getBoundingClientRect().top - was;
}

/** 한 건: 접으면 누가 보낸 것인지와 첫 글, 펼치면 주고받은 글과 답하는 칸 */
function row(first) {
  let cur = first;
  const f = frame(first, t('새 글', 'New message'), () => draw(cur));
  const from = el('div', 'in-from'), said = talk((m) => (m.staff ? m.byName || t('운영자', 'Staff') : cur.member.name));
  const who = btn('', 'ghost small in-name', () => openMember(cur.member, () => load(true)));
  from.append(who, el('span', 'muted', first.about));
  const clear = btn(t('사진 지우기', 'Delete photos'), 'danger small in-clear', () => confirmBox(t('사진 지우기', 'Delete photos'), t('이 건에 붙은 사진을 모두 지울까요? 글은 그대로 남습니다.', 'Delete every photo attached here? The text stays.'), t('지우기', 'Delete'), async () => {
    if (await act(() => api('DELETE', `admin/feedback/${cur.id}/pics`))) load(true);
  }, true));
  const area = el('textarea', 'in-reply');
  area.maxLength = TEXT_MAX;
  area.placeholder = t('답 (적으면 아래 단추를 누를 때 함께 보냅니다)', 'Reply (sent with the button you press below)');
  area.value = drafts.get(first.id) || '';
  area.oninput = () => { if (area.value.trim()) drafts.set(first.id, area.value); else drafts.delete(first.id); };
  const note = el('p', 'hint in-note', t('앱에서도 보입니다 — 가격·결제 이야기는 적지 마세요', 'Also shown in the app: do not mention prices or payment'));
  /** 적은 글과 함께 [status] 로. 상태가 그대로면 답만 보내는 것이라 글이 있어야 한다 */
  const move = (status) => guard(async () => {
    if (status === cur.status && !area.value.trim()) { area.focus(); return; }
    area.readOnly = true;
    await decide(cur, { status, text: area.value }, area);
    area.readOnly = false;
  });
  const reject = btn(t('기각…', 'Decline…'), 'danger small in-reject', () => openDecline(cur.id, area));
  const done = btn(t('처리완료', 'Done'), 'plain small in-done', move('done')), work = btn('', '', move('working'));
  const tools = el('div', 'fb-tools');
  tools.append(reject, el('span', 'grow'), done, work);
  f.body.append(from, said.root, clear, area, note, tools);

  const draw = (x) => {
    cur = x;
    const [text, cls] = leftOf(x.member), at = x.messages[x.messages.length - 1].at, time = el('span', null, ago(at)), over = closed(x);
    time.dataset.ago = at; // admin.js 가 30초마다 고친다
    const from = x.about.split(' · ')[0]; // "웹 3.13.0"
    f.info.replaceChildren(el('b', null, x.member.name), ' · ', el('span', 'left ' + cls, text), from && ' · ' + from, ' · ', time, x.pics.length ? t(` · 사진 ${x.pics.length}`, ` · ${x.pics.length} photo(s)`) : '');
    f.fresh.hidden = !x.waits || x.status === 'new'; // 처리중인 것에 보낸 사람이 덧붙였다 (새로 온 것은 "접수됨" 이 그 표시)
    f.draw(x);
    if (!f.open) return;
    said.draw(x);
    who.textContent = x.member.name;
    clear.hidden = !x.pics.length;
    area.hidden = over && !area.value; // 쓰는 사이에 끝났으면 쓰던 글은 보이게 둔다
    note.hidden = area.hidden || x.kind === 'pay';
    done.hidden = reject.hidden = over;
    work.className = (over ? 'plain' : 'primary') + ' small in-work';
    work.textContent = over ? t('처리중으로 되돌리기', 'Reopen') : x.status === 'working' ? t('답 보내기', 'Send reply') : t('처리중으로', 'In progress');
  };
  return { root: f.root, draw };
}

/** 한 건을 처리하고 목록과 숫자를 새로. 되면 쓰던 글을 비우고, 안 되면(다른 사람이 먼저 처리함) 그대로 둔다. false = 연결이 끊긴 것처럼 다시 누르면 될 것 */
async function decide(x, body, area) {
  let again = false;
  const r = await act(() => api('POST', 'admin/feedback/' + x.id, { was: x.status, ...body }).catch((e) => { again = !(e.status >= 400 && e.status < 500); throw e; }));
  if (r) {
    area.value = '';
    drafts.delete(x.id);
    reasons.delete(x.id);
    toast(body.status === x.status ? t('답을 보냈습니다', 'Reply sent') : MOVED[body.status]());
  }
  load(true);
  refreshAdminCount();
  return !again;
}

// ------------------------------------------------------------ 기각
/** 기각하는 창을 연다. 돈을 낸 기간이 걸려 있어서 남은 이용권을 새로 받아 보인다 (이 목록에는 이용권 소식이 없다) */
async function openDecline(id, area) {
  const still = loadingDialog(t('기각할까요?', 'Decline this?'));
  const r = await act(() => api('GET', 'admin/feedback/' + id));
  if (!still()) return;
  if (r && !closed(r.item)) { declineDialog(r.item, area); return; }
  closeDialog();
  if (r) toast(t('그 사이 다른 사람이 끝낸 건입니다', 'Someone else has already closed this'));
  load(true);
}

function declineDialog(x, area) {
  const m = x.member, [left, cls] = leftOf(m);
  const staff = m.role && t('주인과 관리자가 보낸 것은 기각만 할 수 있습니다.', 'Anything from the owner or staff can only be declined.');
  const WAYS = [
    { act: '', name: t('기각만', 'Just decline'), go: t('기각', 'Decline') },
    { act: 'suspend', name: t('기각하고 이용 정지', 'Decline and suspend'), go: t('기각하고 정지', 'Decline and suspend'), off: staff,
      info: t('켜 둔 잠수가 바로 멈추고, 새로 사도 쓸 수 없습니다. 푸는 곳은 회원 창입니다.', 'Running AFK sessions stop at once and a new licence will not help. Lift it in the member window.') },
    { act: 'end', name: t('기각하고 남은 기간 없애기', 'Decline and remove the remaining time'), go: t('기각하고 기간 없애기', 'Decline and end access'),
      off: staff || (m.keeps ? t('무료 이용 명단에 있어 기간을 없애도 계속 쓸 수 있습니다.', 'On the free access list, so removing the time changes nothing.') : !running(m) && t('없앨 기간이 없습니다.', 'There is no time left to remove.')),
      info: t('이용권이 바로 끝나고 켜 둔 잠수가 멈춥니다. 새로 사면 다시 쓸 수 있습니다.', 'The licence ends at once and running AFK sessions stop. Buying a new one works again.') },
  ];
  dialog((d, close) => {
    const who = el('div', 'who big-left'), why = el('textarea', 'in-why'), ref = newRef(); // 창마다 번호 하나 — 다시 눌러도 이용권은 한 번만 바뀐다
    who.append(el('span', null, m.name), el('span', 'left ' + cls, left));
    why.maxLength = TEXT_MAX;
    why.value = reasons.get(x.id) ?? area.value; // 처음 열면 쓰던 답이 까닭이 된다
    why.oninput = () => reasons.set(x.id, why.value); // 창을 닫았다 열어도 남는다
    d.append(el('h2', null, t('기각할까요?', 'Decline this?')), who, el('div', 'line-preview', x.messages[0].text), el('label', null, t('까닭 (보낸 사람에게 보입니다)', 'Reason (shown to the sender)')), why);
    let way = WAYS[0];
    for (const w of WAYS) {
      const l = el('label', 'check in-way'), c = el('input'), text = el('div');
      c.type = 'radio';
      c.name = 'in-act';
      c.value = w.act;
      c.checked = w === way;
      c.disabled = !!w.off;
      c.onchange = () => { way = w; go.textContent = w.go; };
      text.append(w.name);
      if (w.off || w.info) text.append(el('div', 'muted small-text', w.off || w.info));
      l.append(c, text);
      d.append(l);
    }
    const send = guard(async () => {
      if (!why.value.trim()) { toast(t('까닭을 적어 주세요', 'Please write a reason')); why.focus(); return; }
      if (await decide(x, { status: 'rejected', text: why.value, ...(way.act && { act: way.act, ref }) }, area)) close();
    });
    const go = actions(d, [t('취소', 'Cancel'), 'ghost', close], [way.go, 'danger', (ev) => { if (!justOpened()) send(ev); }]).lastChild;
  });
}
