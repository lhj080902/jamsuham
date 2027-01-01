// 계정 창.
import { $, el, t, toast, dialog, closeDialog, loadingDialog, actions, confirmBox } from './ui.js';
import { api, act } from './api.js';
import { state } from './state.js';
import { showLogin } from './login.js';
import { applyAccounts } from './session.js';
import { licenseSection } from './license.js';
import { blockListSection } from './blocks.js';
import { linkSection, opsSwitch } from './link.js';
import { feedbackLink, forgetFeedback } from './feedback.js';

/** 계정을 연결했다는 알림 + 계정 창 (시험 계정 추가와 돌아오는 방식의 계정 추가가 같이 쓴다) */
export function showLinked(name, moved) {
  toast(moved ? t(`${name} 계정을 다른 회원에게서 옮겨 왔습니다`, `Moved ${name} from another member`) : t(`${name} 계정을 연결했습니다`, `Linked ${name}`));
  accountDialog();
}

/** [focus] = 'license' 면 이용권 칸, 'devices' 면 로그인한 기기가 보이게 한다 */
export async function accountDialog(focus) {
  const still = loadingDialog(t('계정', 'Account'));
  const me = await act(() => api('GET', 'me'));
  if (!still()) return;
  if (!me) { closeDialog(); return; }
  // 서버 목록의 "계정 연결 필요"·서버 머리의 계정 이름이 이 목록을 본다 (다른 창에서 연결·해제했거나 다른 회원이 가져갔을 수 있다)
  applyAccounts(me);
  let filled = null;
  dialog((d, close) => {
    d.append(el('h2', null, t('계정', 'Account')));
    const a = me.account;
    const kv = el('div', 'kv');
    if (a) {
      kv.append(el('span', null, t('닉네임', 'Nickname')), el('span', null, a.name));
      kv.append(el('span', null, 'UUID'), el('span', null, a.uuid));
    }
    kv.append(el('span', null, t('동시 잠수', 'Concurrent AFK')), el('span', null, t(`서버 ${me.limits.sessions}개까지`, `up to ${me.limits.sessions} server(s)`)));
    d.append(kv, feedbackLink());

    // 이용권 (기한·동시 수, 키 넣기, 입금 요청)
    const lic = el('div', 'lic-section');
    lic.id = 'lic-section';
    d.append(lic);
    filled = licenseSection(lic);

    // 이 회원에 연결한 마인크래프트 계정들 (서버마다 이 가운데 하나를 골라 잠수한다)
    d.append(el('label', null, t('연결한 계정', 'Linked accounts')));
    if (!state.accounts.length) d.append(el('p', 'hint', t('연결한 마인크래프트 계정이 없습니다.', 'No Minecraft account is linked.')));
    for (const acc of state.accounts) {
      const row = el('div', 'acct-row');
      const name = el('span', 'grow', acc.name);
      if (acc.needsLogin) name.append(el('span', 'warn small-text', ' · ' + t('다시 로그인 필요', 'Sign in again')));
      row.append(name);
      if (state.accounts.length >= 2) {
        const un = el('button', 'ghost small', t('연결 해제', 'Unlink'));
        un.type = 'button';
        un.onclick = () => confirmBox(t('계정 연결 해제', 'Unlink account'),
          t(`${acc.name} 계정의 연결을 해제할까요? 이 계정의 잠수를 끊고 서버에 저장된 이 계정의 로그인 정보를 지웁니다. 이 계정을 쓰던 서버는 서버 설정에서 다른 계정을 골라야 합니다.`,
            `Unlink ${acc.name}? AFK on this account stops and its stored sign-in data is deleted. Servers that used it need another account in their settings.`),
          t('해제', 'Unlink'),
          async () => { if (await act(() => api('DELETE', 'accounts/' + encodeURIComponent(acc.uuid)))) accountDialog(); }, true);
        row.append(un);
      }
      d.append(row);
    }
    if (state.loginMode === 'redirect') {
      const add = el('button', 'plain small acct-add', t('계정 추가', 'Add account'));
      add.type = 'button';
      add.onclick = () => { location.href = '/api/login/start?mode=link'; };
      d.append(add);
    }
    if (state.dev) {
      // 시험 모드: 닉네임으로 시험 계정을 이 회원에 연결한다
      const row = el('div', 'row acct-add');
      const nick = el('input');
      nick.maxLength = 16;
      nick.autocomplete = 'off';
      nick.placeholder = 'Tester2';
      const add = el('button', 'plain small', t('시험 계정 추가', 'Add test account'));
      add.type = 'button';
      add.onclick = async () => {
        const name = nick.value.trim();
        if (!name) return;
        const r = await act(() => api('POST', 'login/dev', { name, mode: 'link' }));
        if (r) showLinked(r.account.name, r.moved);
      };
      row.append(nick, add);
      d.append(row);
    }

    // 마인크래프트 모드 (3.10.0)·폰 앱 (3.11.0)
    const link = linkSection();
    link.id = 'link-section';
    d.append(link);

    // 차단한 사용자 (회원 단위 — 모든 서버·모든 화면에 같이)
    d.append(el('label', null, t('차단한 사용자', 'Blocked users')));
    d.append(blockListSection());
    d.append(el('p', 'hint', t('차단한 사람의 채팅은 모든 서버·모든 화면에서 보이지 않습니다. 채팅 줄을 오른쪽 클릭(폰은 길게 누르기)하거나 접속자 칸에서 차단할 수 있습니다.',
      'Chat from blocked users is hidden on all your servers and screens. Block someone by right-clicking a chat line (long-press on a phone) or from the Players list.')));

    const devices = el('label', null, t('로그인한 기기', 'Signed-in devices'));
    devices.id = 'dev-section';
    d.append(devices);
    const rows = new Map(); // 기기 id → 줄
    for (const dev of me.devices) {
      const row = el('div', 'device');
      rows.set(dev.id, row);
      const name = el('span', 'grow', dev.label + (dev.current ? t(' (이 기기)', ' (this device)') : ''));
      if (dev.kind === 'game' && me.member.admin) name.append(opsSwitch(dev));
      row.append(name, el('span', 'muted', new Date(dev.lastSeenAt).toLocaleDateString()));
      if (!dev.current) {
        // 본인이 한 로그인이 아닌 기기가 있으면 여기서 로그아웃시킨다
        const out = el('button', 'ghost small', t('로그아웃', 'Sign out'));
        out.type = 'button';
        out.onclick = async () => {
          const r = await act(() => api('POST', `devices/${dev.id}/revoke`, {}));
          if (!r) return;
          // 폰을 로그아웃시키면 그 폰에서 만든 코드로 이은 게임도 함께 로그아웃된다 (3.11.2)
          for (const id of [dev.id, ...r.games]) if (rows.has(id)) rows.get(id).remove();
          if (r.games.length) toast(t('그 폰에서 이은 게임도 함께 로그아웃했습니다', 'The game linked from that phone was signed out too'));
        };
        row.append(out);
      }
      d.append(row);
    }
    d.append(el('p', 'hint', t('회원 탈퇴를 누르면 모든 잠수를 끊고, 서버에 저장된 모든 계정의 로그인 정보·서버 목록·기기를 지웁니다.', 'Delete membership stops all AFK sessions and deletes every account’s sign-in data, the server list and devices from the server.')));
    // 되돌릴 수 없는 단추는 늘 보이는 아래 줄이 아니라 내용의 맨 끝에 (3.9.0)
    const leave = el('button', 'danger leave', t('회원 탈퇴', 'Delete membership'));
    leave.type = 'button';
    leave.onclick = () => confirmBox(t('회원 탈퇴', 'Delete membership'), t('모든 잠수를 끊고 서버에 저장된 정보를 모두 지울까요? 남은 이용 기간은 사라집니다.', 'Stop all AFK sessions and delete all stored data? Your remaining access period will be lost.'), t('탈퇴', 'Delete'), async () => { await act(() => api('DELETE', 'account')); forgetFeedback(); showLogin(); }, true);
    d.append(leave);
    actions(d,
      [t('로그아웃', 'Sign out'), 'plain', async () => { close(); await act(() => api('POST', 'logout', {})); forgetFeedback(); showLogin(); }],
      [t('닫기', 'Close'), 'primary', close]);
  });
  // 창이 보인 다음에 (숨겨진 동안은 스크롤되지 않는다)
  const at = { license: 'lic-section', devices: 'dev-section' }[focus];
  if (at) { await filled; const e = $(at); if (e) e.scrollIntoView(); }
}
