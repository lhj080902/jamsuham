// 서버가 업데이트되면 열려 있던 창은 옛 화면(js·css)을 계속 쓴다 → 서버 버전이 바뀌었으면 '새로고침' 알림.
// 저절로 새로고침하지는 않는다 (쓰던 채팅이 날아가지 않게). 확인하지 못하면 아무것도 하지 않는다
import { $, t } from './ui.js';
import { state } from './state.js';
import { api } from './api.js';

let newer = null; // 알림에 띄운 새 버전

/** 다시 연결(hello)·창으로 돌아올 때 부른다 */
export async function checkVersion() {
  if (!state.version) return;
  let info;
  try { info = await api('GET', 'info'); } catch (_) { return; }
  const v = info && typeof info.version === 'string' ? info.version : null;
  if (!v) return;
  newer = v === state.version ? null : v;
  renderUpdateBar();
}

/** 알림 줄 (언어를 바꿀 때도 부른다) */
export function renderUpdateBar() {
  $('update-bar').hidden = !newer;
  if (newer) $('update-text').textContent = t(`새 버전(v${newer})이 나왔습니다. 새로고침하면 적용됩니다`, `A new version (v${newer}) is available. Reload to apply it`);
}
