// 서버 요청. 서버가 보내는 JSON 모양은 core 의 Wire.kt 와 같다 (키를 바꾸면 함께 고칠 것).
import { t, toast } from './ui.js';

/** [body] 가 Blob(사진)이면 그대로, 아니면 JSON 으로. [keepalive] = 창을 닫는 중에 보내는 것도 끝까지 나가게 */
export async function api(method, path, body, { keepalive = false } = {}) {
  const raw = body === undefined || body instanceof Blob;
  const res = await fetch('/api/' + path, {
    method,
    headers: { 'X-Jamsu': '1', ...(raw ? {} : { 'Content-Type': 'application/json' }) },
    body: raw ? body : JSON.stringify(body),
    credentials: 'same-origin',
    cache: 'no-store',
    keepalive,
  });
  let data = {};
  try { data = await res.json(); } catch (_) { /* 본문 없음 */ }
  if (!res.ok) throw failure(res, data);
  return data;
}

/** 글 그대로 받는 GET (채팅 기록 하루치 — text/plain). 실패하면 api 와 같은 오류 */
export async function apiText(path) {
  const res = await fetch('/api/' + path, { headers: { 'X-Jamsu': '1' }, credentials: 'same-origin', cache: 'no-store' });
  if (res.ok) return res.text();
  let data = {};
  try { data = await res.json(); } catch (_) { /* 본문 없음 */ }
  throw failure(res, data);
}

function failure(res, data) {
  const err = new Error(data.message || t('요청에 실패했습니다', 'Request failed') + ' (' + res.status + ')');
  err.status = res.status;
  err.code = data.error;
  err.data = data;
  return err;
}

// 로그인이 풀렸을 때 부를 것 (main.js 가 등록 — 순환 import 를 피하려고)
let loginRequired = () => {};
export function onLoginRequired(cb) { loginRequired = cb; }

/** 서버 요청을 하고, 실패하면 이유를 띄운다. 로그인이 풀렸으면 로그인 화면으로 */
export async function act(fn) {
  try {
    return await fn();
  } catch (e) {
    if (e.status === 401) { loginRequired(); return undefined; }
    toast(e.message);
    return undefined;
  }
}
