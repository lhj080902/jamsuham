// 로그인 화면.
import { $, el, t, copyText, closeDialog } from './ui.js';
import { state, onlyServers } from './state.js';
import { api } from './api.js';
import { stopStream } from './session.js';
import { startBack } from './nav.js';
import { enter } from './main.js';
import { modDialog } from './link.js';

let pollTimer = null;

export function showLogin(errorText) {
  stopStream();
  clearInterval(pollTimer);
  state.account = null;
  closeDialog();
  $('main').hidden = true;
  $('login').hidden = false;
  startBack();
  $('login-start').hidden = false;
  $('login-code').hidden = true;
  $('login-error').hidden = !errorText;
  $('login-error').textContent = errorText || '';
  $('login-dev').hidden = !state.dev;
}

/** 로그인 화면의 요금제 목록과 공지, 잠수할 수 있는 서버 (state.site). 가격은 0 보다 클 때만 보인다 */
export function renderLoginInfo() {
  const site = state.site;
  const only = onlyServers();
  $('login-servers').textContent = onlyText(only);
  $('login-servers').hidden = !only;
  const plans = $('plans');
  plans.replaceChildren();
  const list = (site && site.plans) || [];
  for (const p of list) {
    const row = el('div', 'plan');
    row.append(el('b', null, p.name));
    const parts = [t(`${p.days}일`, `${p.days} days`), t(`동시 잠수 ${p.sessions}개`, `${p.sessions} simultaneous AFK`)];
    if (p.price > 0) parts.push(t(`${p.price.toLocaleString('ko-KR')}원`, `KRW ${p.price.toLocaleString('en-US')}`));
    row.append(el('span', 'muted', parts.join(' · ')));
    plans.append(row);
  }
  plans.hidden = list.length === 0;
  const notice = (site && site.notice) || '';
  $('site-notice').textContent = notice;
  $('site-notice').hidden = !notice.trim();
}

/** 로그인 화면과 이용권 화면에: 사기 전에 어느 서버에서 되는지 알 수 있게 */
export const onlyText = (only) => t(`지금 클라우드 잠수는 ${only} 에서만 됩니다.`, `Cloud AFK currently works only on ${only}.`);

async function startMsLogin() {
  // 돌아오는 방식: 서버가 마이크로소프트 로그인 페이지로 보내고, 끝나면 첫 화면으로 돌아온다 (결과는 주소의 # 뒤)
  if (state.loginMode === 'redirect') { location.href = '/api/login/start?mode=signin'; return; }
  $('login-error').hidden = true;
  $('btn-ms').disabled = true;
  try {
    const d = await api('POST', 'login/device', {});
    $('user-code').textContent = d.userCode;
    $('btn-open').href = d.directUrl || d.url;
    $('login-start').hidden = true;
    $('login-code').hidden = false;
    const until = Date.now() + d.expiresInSec * 1000;
    const tick = async () => {
      const left = Math.max(0, Math.round((until - Date.now()) / 1000));
      $('code-wait').textContent = t(`로그인을 기다리는 중… (남은 시간 ${Math.floor(left / 60)}분 ${left % 60}초)`, `Waiting for sign-in… (${Math.floor(left / 60)}m ${left % 60}s left)`);
      if (left <= 0) { showLogin(t('로그인 시간이 지났습니다. 다시 시도해 주세요', 'The sign-in timed out. Please try again')); return; }
      if (tick.busy || left % 3 !== 0) return;
      tick.busy = true;
      try {
        const r = await api('POST', 'login/device/poll', { id: d.id });
        if (r.state === 'done') { clearInterval(pollTimer); await enter(); }
        else if (r.state === 'error') showLogin(r.message || t('로그인에 실패했습니다', 'Sign-in failed'));
      } catch (e) {
        showLogin(loginErrorText(e));
      } finally {
        tick.busy = false;
      }
    };
    clearInterval(pollTimer);
    pollTimer = setInterval(tick, 1000);
    tick();
  } catch (e) {
    showLogin(e.message);
  } finally {
    $('btn-ms').disabled = false;
  }
}

export function loginErrorText(e) {
  if (e.code === 'not_premium' && e.data && e.data.name) {
    return t(
      `${e.data.name} 계정은 클라우드 잠수(프리미엄)를 쓸 수 있는 계정이 아닙니다.\n운영자에게 아래 닉네임을 알려 주세요.\n\n닉네임: ${e.data.name}\nUUID: ${e.data.uuid}`,
      `The account ${e.data.name} doesn't have cloud AFK (premium).\nSend this nickname to the operator.\n\nNickname: ${e.data.name}\nUUID: ${e.data.uuid}`);
  }
  return e.message;
}

/**
 * 돌아오는 방식 로그인의 결과: 콜백이 첫 화면 주소의 # 뒤에 적어 보낸다 (login_error=코드 / linked=닉네임[&moved=1]).
 * 읽고 나면 주소에서 지운다 (새로 고침해도 다시 뜨지 않게). 결과가 없으면 null
 */
export function takeLoginResult() {
  const p = new URLSearchParams(location.hash.slice(1));
  const error = p.get('login_error');
  const linked = p.get('linked');
  if (error === null && linked === null) return null;
  history.replaceState(null, '', '/');
  if (error !== null) return { error };
  // 닉네임 모양이 아니면(누가 주소를 꾸며 보냈으면) 알리지 않는다
  return /^[A-Za-z0-9_]{1,16}$/.test(linked) ? { linked, moved: p.get('moved') === '1' } : null;
}

/** 돌아오는 방식 로그인의 오류 코드 → 문구. [limits] = me 의 limits (계정 수 문구에 씀, 없으면 숫자 없이). 모르는 코드는 ms_error 문구 */
export function loginResultText(code, limits) {
  switch (code) {
    case 'access_denied': return t('로그인을 취소했습니다', 'Sign-in was cancelled');
    case 'state': return t('로그인 시간이 지났거나 다른 브라우저에서 시작한 로그인입니다. 처음부터 다시 해 주세요', 'The sign-in expired or was started in another browser. Please start over');
    case 'no_minecraft': return t('이 마이크로소프트 계정에서 마인크래프트 자바 에디션을 찾지 못했습니다', 'Minecraft: Java Edition was not found on this Microsoft account');
    case 'limit_accounts':
      return limits && limits.accounts
        ? t(`마인크래프트 계정은 회원 한 명에 ${limits.accounts}개까지 연결할 수 있습니다`, `You can link up to ${limits.accounts} Minecraft accounts per member`)
        : t('연결할 수 있는 마인크래프트 계정 수를 모두 썼습니다', 'You have already linked as many Minecraft accounts as allowed');
    case 'login_required': return t('로그인이 풀렸습니다. 다시 로그인한 뒤 계정을 추가해 주세요', 'You were signed out. Sign in again, then add the account');
    case 'not_configured': return t('이 서버에는 마이크로소프트 로그인이 설정되어 있지 않습니다', 'Microsoft sign-in is not set up on this server');
    case 'rate_limited': return t('로그인 시도가 너무 많습니다. 10분 뒤 다시 시도해 주세요', 'Too many sign-in attempts. Please try again in 10 minutes');
    case 'busy': return t('로그인 요청이 너무 많습니다. 잠시 뒤 다시 시도해 주세요', 'Too many sign-in requests. Please try again shortly');
    default: return t('마이크로소프트 로그인에 실패했습니다. 잠시 뒤 다시 시도해 주세요', 'Microsoft sign-in failed. Please try again shortly');
  }
}

async function devLogin() {
  try {
    await api('POST', 'login/dev', { name: $('dev-name').value.trim() || 'Tester' });
    await enter();
  } catch (e) {
    showLogin(e.message);
  }
}

export function wireLogin() {
  $('btn-ms').onclick = startMsLogin;
  $('btn-cancel').onclick = () => showLogin();
  $('btn-copy').onclick = () => copyText($('user-code').textContent);
  $('btn-dev').onclick = devLogin;
  $('btn-mod').onclick = modDialog;
}
