// 로그인 화면.
import { $, t, copyText } from './ui.js';
import { state } from './state.js';
import { api } from './api.js';
import { stopStream } from './session.js';
import { enter } from './main.js';

let pollTimer = null;

export function showLogin(errorText) {
  stopStream();
  clearInterval(pollTimer);
  state.account = null;
  $('main').hidden = true;
  $('login').hidden = false;
  $('login-start').hidden = false;
  $('login-code').hidden = true;
  $('login-error').hidden = !errorText;
  $('login-error').textContent = errorText || '';
  $('login-dev').hidden = !state.dev;
}

async function startMsLogin() {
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
}
