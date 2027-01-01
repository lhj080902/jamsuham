// 잠수크래프트 클라우드 웹 화면 — 시작점.
// 이 파일 끝의 boot() 가 유일한 최상위 실행이다 (다른 모듈은 선언만 한다).
import { $, t, toast, placeToast, applyLang, isEnglish, closeDialog, justOpened, dialogHooks } from './ui.js';
import { state } from './state.js';
import { api, act, onLoginRequired } from './api.js';
import { showLogin, wireLogin, takeLoginResult, loginResultText, renderLoginInfo } from './login.js';
import { askTerms, renderFooters } from './terms.js';
import { wireMove } from './move.js';
import { wireMap } from './map.js';
import { sendChat, suggest, scheduleSuggest, cancelSuggest, wireChat, keepReading, redrawChat } from './chat.js';
import { accountDialog, showLinked } from './account.js';
import { renderLicensePane } from './license.js';
import { wireAdmin, refreshAdminCount, showAdminTab, closeAdmin } from './admin.js';
import { tickMembers } from './members.js';
import { startStream, renderAccount, renderList, renderSession, renderSessionHead, pick, showTab, SESSION_TABS, openMenu, openServerMenu, toggle, stopPhone, editServer } from './session.js';
import { wireLayout } from './layout.js';
import { checkVersion, renderUpdateBar } from './version.js';
import { adopt, change, lookHooks, settingsDialog } from './settings.js';
import { notesDialog, showNewNotes } from './notes.js';
import { wireBack, syncBack } from './nav.js';
import { wireFeedback, closeFeedback, resetFeedback, renderFeedback, setUnread } from './feedback.js';
import { forgetInbox } from './inbox.js';

/** 로그인돼 있으면 본 화면으로. [result] = 돌아오는 방식 로그인의 결과 (takeLoginResult) */
export async function enter(result) {
  let me;
  try {
    me = await api('GET', 'me');
  } catch (e) {
    // 로그인돼 있지 않으면 로그인 화면에 (돌아오는 방식의 로그인이 실패했으면 그 까닭을)
    showLogin(result && result.error ? loginResultText(result.error) : e.status === 401 ? '' : e.message);
    return;
  }
  // 약관에 동의하기 전에는 본 화면을 열지 않는다 (서버도 다른 요청을 403 으로 막는다). 만 14세 미만을 골랐으면 서버가 회원을 지웠다
  if (me.member.termsRequired) {
    $('login').hidden = true;
    $('main').hidden = true;
    if (await askTerms(me.termsVersion) === 'deleted') {
      showLogin(t('만 14세 미만은 가입할 수 없어 받은 정보를 모두 지웠습니다', 'Under-14s cannot sign up, so all the information received was deleted'));
      return;
    }
    try {
      me = await api('GET', 'me');
    } catch (e) {
      showLogin(e.status === 401 ? '' : e.message);
      return;
    }
  }
  state.account = me.account;
  state.accounts = me.accounts || [];
  state.limits = me.limits;
  state.license = me.license;
  state.admin = !!me.member.admin;
  state.owner = !!me.member.owner;
  state.adminOpen = false;
  if (state.memberId !== me.member.id) forgetInbox();
  state.memberId = me.member.id;
  state.fresh = true;
  resetFeedback();
  adopt(me.member.settings); // 회원의 화면 설정 (다른 기기에서 바꾼 것 — 이 브라우저의 마지막 값보다 이긴다)
  $('login').hidden = true;
  $('main').hidden = false;
  renderAccount();
  renderLicensePane();
  refreshAdminCount();
  startStream();
  // 로그인한 채로 돌아온 결과 (계정 추가)
  if (result && result.error) toast(loginResultText(result.error, me.limits));
  else if (result && result.linked) showLinked(result.linked, result.moved);
  else showNewNotes(me.member.createdAt); // 새 버전이 되고 처음 열었으면 바뀐 것을 한 번
}

export function wire() {
  wireMove();
  wireMap();
  wireChat();
  wireLogin();
  // 언어가 바뀌면(언어 단추·설정 창·다른 기기) 화면 글을 모두 다시, 색·글자가 바뀌면 채팅과 열린 칸을 다시 (채팅 색은 배경에 맞춰 고른다)
  lookHooks.relang = () => {
    applyLang();
    renderAccount(); renderList(); renderSession(); renderLoginInfo(); renderFooters(); renderLicensePane(); renderUpdateBar();
    if (state.adminOpen) showAdminTab();
    renderFeedback(); setUnread(state.feedbackUnread);
  };
  // 채팅 줄은 밝게/어둡게가 바뀔 때만 색을 다시 고른다(읽던 자리 그대로). 글자 크기·디자인·시간은 CSS 라 줄을 다시 만들지 않고 읽던 자리만 지킨다
  lookHooks.keep = keepReading;
  lookHooks.redraw = (recolor) => { if (recolor) redrawChat(); renderSession(); };
  $('btn-lang').onclick = () => change({ lang: isEnglish() ? 'ko' : 'en' });
  $('btn-account').onclick = accountDialog;
  $('btn-notes').onclick = notesDialog;
  $('btn-settings').onclick = settingsDialog;
  $('lic').onclick = () => accountDialog('license');
  wireAdmin();
  wireFeedback();
  $('btn-add').onclick = () => {
    if (state.sessions.size >= state.limits.servers) { toast(t(`서버는 ${state.limits.servers}개까지 저장할 수 있습니다`, `You can save up to ${state.limits.servers} servers`)); return; }
    editServer(null);
  };
  $('btn-back').onclick = () => pick(null);
  $('btn-edit').onclick = () => editServer(state.selected);
  $('btn-toggle').onclick = toggle;
  $('btn-phone-stop').onclick = stopPhone;
  $('btn-menu').onclick = () => openMenu();
  $('btn-smenu').onclick = openServerMenu;
  $('btn-death').onclick = () => act(() => api('POST', `servers/${state.selected}/death/clear`, {}));
  $('btn-reload').onclick = () => location.reload();
  // 창으로 돌아오면 서버가 그동안 업데이트됐는지 본다 (실시간 연결은 끊기지 않았을 수도 있어서)
  document.addEventListener('visibilitychange', () => { if (!document.hidden) checkVersion(); });
  // 세션의 위 탭만 (운영자 화면의 탭 .admin-tab 도 data-tab 을 쓴다)
  for (const b of document.querySelectorAll(SESSION_TABS)) b.onclick = () => showTab(b.dataset.tab, true);
  for (const b of document.querySelectorAll('[data-side]')) b.onclick = () => showTab(b.dataset.side);
  // 넓은 화면 ↔ 좁은 화면: 보이는 패널만 다시 정한다 (채팅은 다시 그리지 않아 읽던 자리가 그대로)
  wireLayout(() => { if (state.selected) showTab(state.tab); syncBack(); });
  wireBack({ window: closeDialog, feedback: closeFeedback, admin: closeAdmin, server: () => pick(null) });
  dialogHooks.changed = syncBack;
  window.addEventListener('resize', placeToast);
  $('dialog').addEventListener('animationend', placeToast); // 떠오르는 동안에는 창의 단추 줄이 아직 제자리가 아니다
  document.addEventListener('touchstart', () => {}, { passive: true }); // 아이폰은 터치 듣기가 하나라도 있어야 누르는 동안의 모양(:active)을 보여 준다
  $('shade').onclick = (ev) => { if (ev.target === $('shade') && !justOpened()) closeDialog(); };
  document.addEventListener('keydown', (ev) => { if (ev.key === 'Escape' && !$('shade').hidden) closeDialog(); });

  const input = $('input');
  $('send').onsubmit = async (ev) => {
    ev.preventDefault();
    const v = input.value;
    if (!v.trim()) return;
    cancelSuggest();
    if (await sendChat(v)) { input.value = ''; cancelSuggest(); }
  };
  input.addEventListener('keydown', (ev) => {
    // Esc = 입력칸에서 빠져나오기 (그 뒤로는 키보드가 이동·웅크리기·문 조작으로 간다)
    if (ev.key === 'Escape' && !ev.isComposing) { input.blur(); cancelSuggest(); return; }
    const s = state.sessions.get(state.selected);
    if (!s) return;
    if (ev.key === 'Tab') {
      ev.preventDefault();
      if (ev.isComposing) return; // 한글 조합 중에는 조합만 끝낸다
      // 추천이 떠 있으면 첫 번째로 완성, 없으면 바로 묻는다
      const first = $('suggest').hidden ? null : $('suggest').querySelector('button');
      if (first) first.click(); else { cancelSuggest(); suggest('tab'); }
      return;
    }
    if (ev.key !== 'ArrowUp' && ev.key !== 'ArrowDown') return;
    // ▲▼ 이전에 보낸 채팅·명령어
    if (!s.history.length) return;
    ev.preventDefault();
    if (s.historyAt < 0) s.historyAt = s.history.length;
    s.historyAt = Math.max(0, Math.min(s.history.length, s.historyAt + (ev.key === 'ArrowUp' ? -1 : 1)));
    input.value = s.history[s.historyAt] || '';
    cancelSuggest();
  });
  input.addEventListener('input', scheduleSuggest);

  // 접속 시간·재접속 초 표시를 계속 맞춘다
  setInterval(() => {
    if ($('main').hidden) return;
    renderList();
    renderSessionHead();
  }, 5000);
  setInterval(() => { if (!$('main').hidden) refreshAdminCount(); }, 30000);
  setInterval(() => { if (!$('main').hidden) tickMembers(); }, 10000);
}

export async function boot() {
  onLoginRequired(() => showLogin());
  applyLang();
  wire();
  const result = takeLoginResult();
  try {
    // 요금제·공지·사업자 정보 (로그인 없이 보임). 못 받아도 화면은 쓸 수 있다
    state.site = await api('GET', 'site').catch(() => null);
    renderLoginInfo();
    renderFooters();
    const info = await api('GET', 'info');
    for (const e of document.querySelectorAll('.foot-ver')) e.textContent = 'v' + info.version;
    state.version = info.version || null; // 이 화면(js·css)을 받은 서버 버전 — 바뀌면 version.js 가 새로고침 알림
    state.dev = !!info.dev;
    state.loginMode = info.loginMode || null;
    if (!info.msLogin && !info.dev) {
      showLogin(t('이 서버에는 아직 마이크로소프트 로그인이 설정되어 있지 않습니다 (운영자: cloud.properties 의 msClientId)', 'Microsoft sign-in is not set up on this server yet (operator: msClientId in cloud.properties)'));
      $('btn-ms').disabled = true;
      return;
    }
    $('btn-ms').hidden = !info.msLogin;
  } catch (e) {
    showLogin(e.message);
    return;
  }
  await enter(result);
}

boot();
