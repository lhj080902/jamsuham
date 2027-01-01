// 건의·문의 (3.13.0): 회원이 글과 사진을 보내고, 보낸 것의 상태와 답을 보는 화면. 이용권이 없어도 쓸 수 있고, 정지된 동안에는 읽기만 한다.
// 소식은 쓰는 도중에도 온다 → 건마다 요소를 하나씩 두고 바뀐 곳만 고쳐서(cards), 쓰던 글·커서와 펼친 것이 그대로다. 운영 화면의 탭(inbox.js)도 같이 쓴다.
// 서버에서 온 글자는 모두 textContent 로만 넣는다
import { $, el, t, toast, dialog, closeDialog, windowOpen, actions, confirmBox, copyText, when } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { showPanes } from './license.js';
import { btn, loader } from './admin.js';
import { address } from './report.js';

export const KIND = { idea: () => t('건의', 'Suggestion'), bug: () => t('버그', 'Bug'), ask: () => t('문의', 'Question'), pay: () => t('이용권·입금', 'Licence · payment') };
export const STATUS = { new: () => t('접수됨', 'Received'), working: () => t('처리중', 'In progress'), done: () => t('처리완료', 'Done'), rejected: () => t('기각', 'Declined') };
const KEY = 'jamsu_feedback';
// 서버의 한도와 같다 (Feedback.kt)
export const TEXT_MAX = 2000;
const PICS_MAX = 3, PIC_MAX = 2 * 1024 * 1024, PIC_SIDE = 4096;

let form = null; // 쓰던 글 { kind, text, adds: { 건 번호: 덧붙이던 글 } } — 이 브라우저에도 남긴다. 로그인할 때마다 새것이 된다
let sending = false; // 새 글을 보내는 중. 화면을 닫았다 열어도 그대로라 같은 글이 두 번 가지 않는다
const adding = new Set(); // 글을 덧붙이는 중인 건
let picked = []; // 보내기 전의 사진 [{ blob, canvas }] — 새로고침하면 다시 고른다
let items = []; // 마지막으로 받은 내 것들 (최근 것부터)
const uploads = new Map(); // 건 번호 → 아직 올리지 못한 사진 { left: [blob], n: 그 첫 장이 몇 번째인지, busy, why, over }
let reload = () => {};
let paint = () => {};

/** 정지된 동안에는 보낼 수 없다 (서버도 막는다) */
const stopped = () => !!state.license && state.license.source === 'suspended';
const why = (e) => (e.status ? e.message : t('인터넷 연결이 끊겼습니다. 다시 해 주세요', 'The connection was lost. Please try again'));

// ------------------------------------------------------------ 여닫기·소식
export function openFeedback() {
  closeDialog();
  state.feedbackOpen = true;
  showPanes();
  renderFeedback();
}

export function closeFeedback() {
  state.feedbackOpen = false;
  showPanes();
}

/** 로그인할 때마다: 앞사람이 쓰던 것과 보던 것을 비운다 */
export function resetFeedback() {
  state.feedbackOpen = false;
  form = null;
  sending = false;
  adding.clear();
  picked = [];
  items = [];
  uploads.clear();
  $('fb-body').replaceChildren();
  setUnread(0);
}

/** 스스로 나갈 때(로그아웃·탈퇴): 쓰던 글을 이 브라우저에서도 지운다. 저절로 로그아웃된 것이면 남긴다 — 다시 로그인하면 이어서 쓴다 */
export function forgetFeedback() {
  try { localStorage.removeItem(KEY); } catch (_) { /* 저장소를 못 쓰는 브라우저 */ }
  resetFeedback();
}

export function wireFeedback() {
  $('btn-feedback').onclick = openFeedback;
  $('fb-back').onclick = closeFeedback;
  document.addEventListener('visibilitychange', () => { if (state.feedbackOpen && !document.hidden) reload(true); }); // 가려진 동안 온 답은 돌아와서 본 것이 된다
  document.addEventListener('paste', (ev) => {
    const data = ev.clipboardData;
    const shots = [...((data && data.files) || [])].filter((f) => f.type.startsWith('image/'));
    if (!shots.length || !state.feedbackOpen || windowOpen() || !$('fb-pick') || sending) return;
    if (data.getData('text/plain') || $('fb-list').contains(ev.target)) return; // 표·문서처럼 글이 함께 있으면 글을. 덧붙이는 글에는 사진이 없다
    ev.preventDefault();
    addPics(shots);
  });
}

/** 실시간 소식: 내 건의·문의가 바뀜. item 은 운영자가 답하거나 상태를 바꿨을 때만 온다 */
export function onFeedback(d) {
  setUnread(d.unread);
  if (d.item) toast(t(`건의·문의에 새 답이 있습니다 (${KIND[d.item.kind]()} · ${STATUS[d.item.status]()})`, `There is a new reply to your feedback (${KIND[d.item.kind]()} · ${STATUS[d.item.status]()})`));
  if (state.feedbackOpen) reload(true);
}

/** 새 답의 수: [건의·문의]와 [계정] 의 점, 계정 창·이용권 화면의 들어가는 단추 */
export function setUnread(n) {
  state.feedbackUnread = n;
  for (const b of [$('btn-feedback'), $('btn-account')]) {
    b.classList.toggle('new', n > 0);
    b.title = n > 0 ? t('건의·문의에 새 답이 있습니다', 'There is a new reply to your feedback') : '';
  }
  for (const e of document.querySelectorAll('.fb-open .fb-new')) count(e);
}
const count = (e) => {
  e.hidden = !state.feedbackUnread;
  e.textContent = t(`새 답 ${state.feedbackUnread}`, `${state.feedbackUnread} new`);
};

/** 계정 창과 이용권 화면의 들어가는 단추 */
export function feedbackLink() {
  const b = btn('', 'plain fb-open', openFeedback);
  const n = el('span', 'fb-new');
  count(n);
  b.append(el('span', null, t('건의·문의', 'Feedback')), n);
  return b;
}

// ------------------------------------------------------------ 화면
/** 화면을 처음부터 그린다 (열 때, 언어가 바뀔 때) */
export function renderFeedback() {
  if (!state.feedbackOpen) return;
  form = form || kept();
  const box = el('div'), list = el('div'), none = el('p', 'muted', t('아직 보낸 것이 없습니다.', 'Nothing sent yet.'));
  none.hidden = true;
  box.id = 'fb-form';
  list.id = 'fb-list';
  $('fb-body').replaceChildren(box, el('h3', null, t('보낸 것', 'Sent')), list, none);
  drawForm();
  let fill = null;
  paint = () => {
    if (!fill) { list.replaceChildren(); fill = cards(list, card); }
    fill(items);
    none.hidden = items.length > 0;
  };
  reload = loader(list, () => api('GET', 'feedback'), (r) => {
    items = r.items;
    setUnread(r.unread);
    for (const id of Object.keys(form.adds)) if (!items.some((x) => x.id === id)) keepAdd(id, ''); // 지운 건에 쓰던 것
    paint();
  });
  reload();
}

/** 이용 기간 소식이 왔을 때: 정지되거나 풀렸으면 쓰는 칸과 단추를 맞춘다 */
export function syncFeedback() {
  if (!state.feedbackOpen || stopped() === !$('fb-text')) return;
  drawForm();
  paint();
}

/** 서버가 돌려준 한 건을 목록에 넣는다 (있던 것이면 바꾸고, 새것이면 맨 위에) */
function take(item) {
  items = items.some((x) => x.id === item.id) ? items.map((x) => (x.id === item.id ? item : x)) : [item, ...items];
  paint();
}

// ------------------------------------------------------------ 쓰는 칸
/** 이 브라우저에 남은 글. 다른 회원의 것이면 없는 것이다 */
function kept() {
  try {
    const d = JSON.parse(localStorage.getItem(KEY) || 'null');
    if (d && d.member === state.memberId) return { kind: Object.hasOwn(KIND, d.kind) ? d.kind : '', text: String(d.text || ''), adds: { ...d.adds } };
  } catch (_) { /* 깨진 저장값·저장소를 못 쓰는 브라우저 */ }
  return { kind: '', text: '', adds: {} };
}
function keep() {
  try {
    if (form.kind || form.text || Object.keys(form.adds).length) localStorage.setItem(KEY, JSON.stringify({ member: state.memberId, ...form }));
    else localStorage.removeItem(KEY);
  } catch (_) { /* 저장 못 해도 이 화면에서는 쓸 수 있다 */ }
}
/** 그 건에 덧붙이던 글 ('' = 없음) */
function keepAdd(id, text) {
  if (text) form.adds[id] = text; else delete form.adds[id];
  keep();
}

/** 함께 보내는 것: 웹 버전 · 브라우저(서버가 기기 목록에 쓰는 이름과 같게) · 기기 */
function about() {
  const ua = navigator.userAgent;
  const find = (list) => (list.find(([mark]) => ua.includes(mark)) || [])[1];
  return [t('웹 ', 'Web ') + (state.version || '?'),
    find([['Edg/', 'Edge'], ['Whale/', 'Whale'], ['SamsungBrowser/', t('삼성 인터넷', 'Samsung Internet')], ['Firefox/', 'Firefox'], ['Chrome/', 'Chrome'], ['Safari/', 'Safari']]),
    find([['Android', 'Android'], ['iPhone', 'iPhone'], ['iPad', 'iPad'], ['Windows', 'Windows'], ['CrOS', 'ChromeOS'], ['Mac OS', navigator.maxTouchPoints > 1 ? 'iPad' : 'Mac'], ['Linux', 'Linux']])].filter(Boolean).join(' · ');
}

/** 쓰는 칸 아래의 까닭 한 줄 ('' = 지움) */
function say(text) {
  const e = $('fb-error');
  if (!e) return;
  e.textContent = text;
  e.hidden = !text;
  if (text) e.scrollIntoView({ block: 'nearest' });
}

function drawForm() {
  const box = $('fb-form');
  box.replaceChildren();
  if (stopped()) {
    const to = address();
    const row = el('div', 'row');
    row.append(el('b', 'grow fb-mail', to), btn(t('복사', 'Copy'), 'plain small', () => copyText(to)));
    box.append(el('p', 'warn', t('이용이 정지된 동안에는 여기서 보낼 수 없습니다. 하실 말씀은 아래 주소로 메일을 보내 주세요.', "You can't send from here while your access is suspended. Please email the address below instead.")), row);
    return;
  }
  const kinds = el('div', 'choices');
  kinds.id = 'fb-kinds';
  const mark = () => {
    for (const b of kinds.children) {
      b.classList.toggle('on', b.dataset.kind === form.kind);
      b.setAttribute('aria-pressed', String(b.dataset.kind === form.kind));
    }
  };
  for (const [kind, name] of Object.entries(KIND)) {
    const b = btn(name(), 'choice', () => { form.kind = kind; keep(); mark(); });
    b.dataset.kind = kind;
    kinds.append(b);
  }
  mark();
  const area = el('textarea');
  area.id = 'fb-text';
  area.maxLength = TEXT_MAX;
  area.placeholder = t('있으면 좋겠는 것, 잘 안 되는 것, 궁금한 것을 적어 주세요', 'Tell us what you would like, what is not working, or what you want to know');
  area.value = form.text;
  area.oninput = () => { form.text = area.value; keep(); };

  const file = el('input');
  file.type = 'file';
  file.id = 'fb-file';
  file.accept = 'image/*';
  file.multiple = true;
  file.hidden = true;
  file.onchange = () => { addPics([...file.files]); file.value = ''; }; // 비워야 같은 사진을 다시 골라도 알아챈다
  const pick = btn(t('사진 붙이기', 'Add photos'), 'plain small', () => file.click());
  pick.id = 'fb-pick';
  const row = el('div', 'row');
  row.append(pick, file, el('span', 'hint grow', t(`${PICS_MAX}장까지`, `Up to ${PICS_MAX}`)), el('span', 'hint keys-only', t('화면 캡처는 Ctrl+V', 'Ctrl+V pastes a screenshot')));
  const pics = el('div', 'fb-pics');
  pics.id = 'fb-pics';
  const error = el('p', 'error');
  error.id = 'fb-error';
  error.hidden = true;
  const along = el('p', 'hint', t('함께 보냄: ', 'Sent along: ') + about());
  along.id = 'fb-about';
  const go = btn('', 'primary', send);
  go.id = 'fb-send';
  const foot = el('div', 'fb-foot');
  foot.append(el('p', 'hint grow', t('욕설·광고·장난은 기각하고 이용을 막을 수 있습니다.', 'Abuse, ads and pranks are declined, and access may be blocked.')), go);
  box.append(kinds, area, row, pics, error, along, foot);
  drawPics();
  lock();
}

function drawPics() {
  const box = $('fb-pics');
  if (!box) return;
  box.replaceChildren(...picked.map((p) => {
    const e = el('div', 'fb-thumb');
    const x = btn('✕', 'plain', () => { picked = picked.filter((q) => q !== p); drawPics(); say(''); });
    x.setAttribute('aria-label', t('사진 빼기', 'Remove photo'));
    e.append(p.canvas, x);
    return e;
  }));
}

let queue = Promise.resolve(), reading = 0;
/** 사진을 읽는 동안에는 보내지 못하고, 보내는 동안에는 고치지도 못한다 (화면을 닫았다 열어도) */
function lock() {
  if (!$('fb-text')) return;
  for (const b of $('fb-form').querySelectorAll('button')) b.disabled = sending || (reading > 0 && (b.id === 'fb-pick' || b.id === 'fb-send'));
  $('fb-text').readOnly = sending;
  $('fb-send').textContent = sending ? t('보내는 중…', 'Sending…') : t('보내기', 'Send');
}
/** 고르거나 붙여넣은 사진을 줄여서 붙인다. 하나씩 차례로 — 큰 사진 여럿을 한꺼번에 풀면 폰의 메모리가 모자란다 */
function addPics(files) {
  const busy = (n) => { reading += n; lock(); };
  busy(1);
  say('');
  queue = queue.then(async () => {
    const bad = [];
    for (const f of files) {
      if (picked.length >= PICS_MAX) { bad.push(t(`사진은 ${PICS_MAX}장까지 붙일 수 있습니다`, `You can add up to ${PICS_MAX} photos`)); break; }
      const p = await shrink(f).catch(() => null);
      if (p) { picked.push(p); drawPics(); }
      else bad.push(t(`${f.name} — 이 브라우저가 읽을 수 없는 사진입니다. JPG 나 PNG 로 바꾸거나 화면을 캡처해 붙여 주세요`, `${f.name} — this browser can't read that photo. Convert it to JPG or PNG, or attach a screenshot of it`));
    }
    busy(-1);
    say(bad.join('\n'));
  });
}

/** 보통은 긴 변 1,600 까지. 그러면 글자를 못 읽게 되는 긴 캡처는 짧은 변을 720 까지 남긴다 (긴 변은 서버의 한도까지) */
const scaleOf = (w, h) => Math.min(1, Math.max(1600 / Math.max(w, h), 720 / Math.min(w, h)), PIC_SIDE / Math.max(w, h));

/** 사진을 줄여 JPEG 로. <img> 로 풀어야 세워 찍은 사진의 방향이 맞고, 주소는 data: 로 — 이 사이트는 blob: 그림을 막는다 */
async function shrink(f) {
  const img = new Image();
  img.src = await new Promise((ok, no) => {
    const r = new FileReader();
    r.onload = () => ok(r.result);
    r.onerror = no;
    r.readAsDataURL(f);
  });
  await img.decode();
  const w = img.naturalWidth, h = img.naturalHeight, k = scaleOf(w, h);
  if (!w || !h) throw new Error('size');
  const canvas = el('canvas');
  canvas.width = Math.max(1, Math.round(w * k));
  canvas.height = Math.max(1, Math.round(h * k));
  const g = canvas.getContext('2d');
  g.fillStyle = '#fff'; // JPEG 에는 투명이 없다
  g.fillRect(0, 0, canvas.width, canvas.height);
  g.imageSmoothingQuality = 'high';
  g.drawImage(img, 0, 0, canvas.width, canvas.height);
  for (const quality of [0.85, 0.6, 0.4]) {
    const blob = await new Promise((r) => canvas.toBlob(r, 'image/jpeg', quality));
    if (blob && blob.size <= PIC_MAX) return { blob, canvas };
  }
  throw new Error('big');
}

// ------------------------------------------------------------ 보내기
async function send() {
  const mine = form, text = form.text.trim();
  say(!form.kind ? t('위에서 종류를 골라 주세요', 'Choose a type above') : !text ? t('내용을 적어 주세요', 'Please write something') : '');
  if (!form.kind || !text) return;
  sending = true;
  lock();
  let r, bad;
  try {
    r = await api('POST', 'feedback', { kind: form.kind, text, about: about() });
  } catch (e) {
    bad = e;
  }
  if (form !== mine) return; // 그 사이 로그아웃했다
  sending = false;
  lock();
  if (bad) {
    if (bad.status === 401) act(() => { throw bad; }); else say(why(bad));
    return;
  }
  // 글은 갔다. 사진은 그 건에 이어서 올린다 (사진이 안 가도 글은 남게 따로 보낸다)
  if (picked.length) uploads.set(r.item.id, { left: picked.map((p) => p.blob), n: 1 });
  form.kind = form.text = '';
  picked = [];
  keep();
  if ($('fb-form')) drawForm();
  take(r.item);
  upload(r.item.id);
}

/** 그 건의 남은 사진을 한 장씩 올린다. 몇 번째 장인지 함께 보내서, 들어갔는데 답만 끊긴 사진을 다시 보내도 한 장이다. 끊기면 남은 것만 다시 보낼 수 있게 두고, 서버가 거절하면(10분이 지났거나 둘 자리가 없음) 까닭을 보인다 */
async function upload(id) {
  const u = uploads.get(id);
  if (!u || u.busy) return;
  Object.assign(u, { busy: true, why: '', over: false });
  paint();
  try {
    while (u.left.length && uploads.get(id) === u) {
      const r = await api('POST', `feedback/${id}/pics?n=${u.n}`, u.left[0]);
      u.left.shift();
      u.n++;
      if (uploads.get(id) === u) take(r.item);
    }
  } catch (e) {
    Object.assign(u, { why: why(e), over: e.status >= 400 && e.status < 500 && e.status !== 429 });
    if (e.status === 401) act(() => { throw e; });
  }
  u.busy = false;
  if (!u.left.length) uploads.delete(id);
  paint();
}

// ------------------------------------------------------------ 보낸 것
/**
 * 건마다 줄 하나를 두고 맞춘다: 있던 줄은 떼었다 붙이지 않고 그 안에서 바뀐 곳만 고친다 (뗐다 붙이면 쓰던 칸의 커서가 사라진다).
 * [make](건) = { root, draw(건) }. 돌려주는 함수에 새 목록을 준다 — 차례가 바뀐 줄만 옮겨진다
 */
export function cards(list, make) {
  const have = new Map();
  return (all) => {
    const ids = new Set(all.map((x) => x.id));
    for (const [id, c] of have) if (!ids.has(id)) { c.root.remove(); have.delete(id); }
    let at = list.firstChild;
    for (const x of all) {
      if (!have.has(x.id)) have.set(x.id, make(x));
      const c = have.get(x.id);
      c.draw(x);
      if (c.root === at) at = at.nextSibling; else list.insertBefore(c.root, at);
    }
  };
}

/** 주고받은 글과 사진 (사진은 첫 글에). [who](글) = 그 글의 이름표. 글은 늘기만 하므로 새것만 붙이고, 사진은 바뀌었을 때만 다시 만든다 */
export function talk(who) {
  const root = el('div', 'talk');
  let shots = null, drawn = '';
  const draw = (x) => {
    for (const m of x.messages.slice(root.childElementCount)) {
      const e = el('div', 'msg' + (m.staff ? ' staff' : ''));
      const top = el('div', 'msg-top');
      top.append(el('b', null, who(m)), el('span', 'muted small-text', when(m.at)));
      e.append(top, el('p', null, m.text));
      root.append(e);
    }
    const now = x.pics.join();
    if (now === drawn) return;
    drawn = now;
    if (shots) shots.remove();
    shots = el('div', 'fb-shots');
    for (const n of x.pics) shots.append(shot(`/api/feedback/${x.id}/pics/${n}`));
    root.firstChild.append(shots);
  };
  return { root, draw };
}

/** 작은 사진. 누르면 크게, 받지 못했으면 다시 받는다 (백업에서 되살린 서버에는 사진이 없다) */
function shot(src) {
  const b = btn('', 'ghost fb-shot');
  const load = () => {
    const i = image(src);
    i.onerror = () => { b.replaceChildren(el('span', 'small-text', t('사진을 받지 못했습니다', 'Photo not loaded'))); b.onclick = load; };
    b.onclick = () => enlarge(src);
    b.replaceChildren(i);
  };
  load();
  return b;
}
const enlarge = (src) => dialog((d, close) => {
  const tab = el('a', 'button plain', t('새 탭에서 보기', 'Open in a new tab')); // 폰에서 벌려서 키워 볼 수 있다 (이 화면은 확대를 막아 두었다)
  tab.href = src;
  tab.target = '_blank';
  tab.rel = 'noopener noreferrer';
  d.append(image(src, 'fb-big'));
  actions(d, [t('닫기', 'Close'), 'primary', close]).prepend(tab);
});
const image = (src, cls) => { const i = el('img', cls); i.src = src; i.alt = t('붙인 사진', 'Attached photo'); return i; };

/** 접었다 펼치는 한 건의 틀: 접으면 종류·상태·[info] 와 첫 글, 펼치면 [body]. [mark] = 볼 것이 있다는 표시의 글. 누르면 펼치거나 접고 [redraw] — 그 안에서 draw(건) 을 부른다 */
export function frame(first, mark, redraw) {
  const root = el('div', 'fb-item');
  root.dataset.id = first.id;
  const head = btn('', 'ghost fb-head', () => {
    f.open = !f.open;
    redraw();
    if (f.open) root.scrollIntoView({ block: 'nearest' });
  });
  const top = el('div', 'fb-top'), status = el('span'), chev = el('span', 'chev'), line = el('div', 'fb-line muted', first.messages[0].text);
  const f = { root, open: false, info: el('span', 'muted small-text grow'), fresh: el('span', 'fb-new', mark), body: el('div', 'fb-body') };
  top.append(el('b', null, KIND[first.kind]()), status, f.info, f.fresh, chev);
  head.append(top, line);
  root.append(head, f.body);
  f.draw = (x) => {
    root.classList.toggle('open', f.open);
    head.setAttribute('aria-expanded', String(f.open));
    chev.textContent = f.open ? '▲' : '▼';
    status.className = 'fb-st ' + x.status;
    status.textContent = STATUS[x.status]();
    line.hidden = f.open;
    f.body.hidden = !f.open;
  };
  return f;
}

/** 내가 보낸 한 건: 펼치면 주고받은 글과 덧붙이는 칸 */
function card(first) {
  let cur = first;
  const f = frame(first, t('새 답', 'New reply'), () => draw(cur));
  f.info.textContent = when(first.createdAt);
  const up = el('div', 'fb-up'), said = talk((m) => (m.staff ? t('운영자', 'Staff') : t('나', 'Me')));
  const area = el('textarea', 'fb-add');
  area.maxLength = TEXT_MAX;
  area.placeholder = t('덧붙일 말', 'Add a message');
  area.oninput = () => keepAdd(first.id, area.value);
  const more = btn(t('덧붙이기', 'Add'), 'plain small fb-more', async () => {
    if (!area.value.trim()) { area.focus(); return; }
    const mine = form;
    adding.add(first.id);
    draw(cur);
    const r = await act(() => api('POST', `feedback/${first.id}/messages`, { text: area.value }));
    if (form !== mine) return; // 그 사이 로그아웃했다
    adding.delete(first.id);
    if (r) { keepAdd(first.id, ''); take(r.item); } else paint();
  });
  const del = btn(t('지우기', 'Delete'), 'danger small fb-del', () => confirmBox(t('지우기', 'Delete'), t('이 건의·문의를 지울까요? 주고받은 글과 사진이 모두 지워집니다.', 'Delete this? The whole conversation and its photos will be deleted.'), t('지우기', 'Delete'), async () => {
    if (await act(() => api('DELETE', 'feedback/' + cur.id))) reload(true);
  }, true));
  const tools = el('div', 'fb-tools');
  tools.append(del, el('span', 'grow'), more);
  f.body.append(said.root, area, tools);
  f.body.before(up);

  const draw = (x) => {
    cur = x;
    f.draw(x);
    drawUpload(up, x.id);
    if (f.open) {
      said.draw(x);
      const text = form.adds[x.id] || '';
      if (area.value !== text) area.value = text; // 같으면 건드리지 않는다 (커서가 끝으로 간다)
      area.readOnly = more.disabled = adding.has(x.id);
      // 쓰는 사이에 끝났으면 쓰던 글은 보이게 둔다 (누르면 서버가 까닭을 말한다)
      area.hidden = more.hidden = stopped() || (x.closed && !text);
      del.hidden = stopped() || x.status === 'rejected';
      if (x.unread && !document.hidden) api('POST', `feedback/${x.id}/seen`, {}).catch(() => {}); // 본 것으로 — 모든 화면의 점이 사라진다
    }
    f.fresh.hidden = !x.unread || f.open;
  };
  return { root: f.root, draw: (x) => draw({ ...x, closed: x.status === 'done' || x.status === 'rejected' }) };
}

/** 사진을 올리는 중이거나 올리지 못했을 때의 한 줄 */
function drawUpload(box, id) {
  const u = uploads.get(id);
  box.hidden = !u;
  if (!u) return;
  const n = u.left.length;
  box.replaceChildren(el('span', 'grow', u.busy ? t(`사진 ${n}장을 올리는 중…`, `Uploading ${n} photo(s)…`) : t(`사진 ${n}장을 붙이지 못했습니다: `, `${n} photo(s) not attached: `) + u.why));
  if (u.busy) return;
  box.append(u.over ? btn(t('확인', 'OK'), 'plain small', () => { uploads.delete(id); paint(); }) : btn(t('다시 보내기', 'Send again'), 'plain small', () => upload(id)));
}
