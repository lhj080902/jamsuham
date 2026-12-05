// 계정 창.
import { el, t, dialog, actions, confirmBox } from './ui.js';
import { api, act } from './api.js';
import { showLogin } from './login.js';

export async function accountDialog() {
  const me = await act(() => api('GET', 'me'));
  if (!me) return;
  dialog((d, close) => {
    d.append(el('h2', null, t('계정', 'Account')));
    const a = me.account;
    const kv = el('div', 'kv');
    kv.append(el('span', null, t('닉네임', 'Nickname')), el('span', null, a.name));
    kv.append(el('span', null, 'UUID'), el('span', null, a.uuid));
    kv.append(el('span', null, t('프리미엄', 'Premium')), el('span', null, a.premium ? (a.premiumUntil ? t('사용 중 · ', 'Active · ') + new Date(a.premiumUntil - 1).toLocaleDateString() + t('까지', '') : t('사용 중', 'Active')) : t('아님', 'No')));
    kv.append(el('span', null, t('동시 잠수', 'Concurrent AFK')), el('span', null, t(`서버 ${me.limits.sessions}개까지`, `up to ${me.limits.sessions} server(s)`)));
    d.append(kv);
    d.append(el('label', null, t('로그인한 기기', 'Signed-in devices')));
    for (const dev of me.devices) {
      const row = el('div', 'device');
      row.append(el('span', 'grow', dev.label + (dev.current ? t(' (이 기기)', ' (this device)') : '')), el('span', 'muted', new Date(dev.lastSeenAt).toLocaleDateString()));
      if (!dev.current) {
        // 본인이 한 로그인이 아닌 기기가 있으면 여기서 로그아웃시킨다
        const out = el('button', 'ghost small', t('로그아웃', 'Sign out'));
        out.type = 'button';
        out.onclick = async () => { if (await act(() => api('POST', `devices/${dev.id}/revoke`, {}))) row.remove(); };
        row.append(out);
      }
      d.append(row);
    }
    d.append(el('p', 'hint', t('연결 해제를 누르면 모든 잠수를 끊고, 서버에 저장된 이 계정의 로그인 정보·서버 목록을 모두 지웁니다.', 'Unlink stops all AFK sessions and deletes this account’s sign-in data and server list from the server.')));
    actions(d,
      [t('연결 해제(삭제)', 'Unlink (delete)'), 'danger', () => confirmBox(t('연결 해제', 'Unlink'), t('모든 잠수를 끊고 서버에 저장된 정보를 지울까요?', 'Stop all AFK sessions and delete the stored data?'), t('해제', 'Unlink'), async () => { await act(() => api('DELETE', 'account')); showLogin(); }, true)],
      [t('로그아웃', 'Sign out'), 'plain', async () => { close(); await act(() => api('POST', 'logout', {})); showLogin(); }],
      [t('닫기', 'Close'), 'primary', close]);
  });
}
