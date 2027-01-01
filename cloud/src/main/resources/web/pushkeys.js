// 운영 → 판매 설정의 "폰 알림" 칸 (3.15.0, 주인만): 구글(Firebase)의 두 파일을 넣으면 클라우드 잠수의 귓말·사망이 폰에 알림으로 간다.
// 어느 파일인지는 이름이 아니라 내용으로 가린다. 서버가 구글에 물어 맞는지 바로 답한다.
import { el, t, loading, confirmBox, toast } from './ui.js';
import { api, act } from './api.js';
import { btn } from './admin.js';

const LINES = [
  ['https://console.firebase.google.com 에서 프로젝트를 하나 만듭니다 (무료, 카드 없음. 애널리틱스는 꺼도 됩니다)', 'Create a project at https://console.firebase.google.com (free, no card; Analytics can stay off)'],
  ['프로젝트에 안드로이드 앱을 추가합니다. 패키지 이름은 kr.jamsuham.app 이고, 나머지 칸은 비워도 됩니다. google-services.json 을 받고 그 뒤 단계는 건너뜁니다', 'Add an Android app with the package name kr.jamsuham.app; the other fields can stay empty. Download google-services.json and skip the remaining steps'],
  ['프로젝트 설정(톱니바퀴) → 서비스 계정 → [새 비공개 키 생성] 을 눌러 파일을 하나 더 받습니다. 이 파일은 남에게 주지 마세요', 'Project settings (gear) → Service accounts → [Generate new private key] for the second file. Keep this one to yourself'],
  ['두 파일을 아래에 넣습니다', 'Put both files in below'],
];

export function pushKeys() {
  const box = el('div');
  box.id = 'push-keys';
  const state = el('p', 'hint');
  const why = el('p', 'why');
  why.hidden = true;
  const file = el('input');
  file.type = 'file';
  file.id = 'push-files';
  file.accept = '.json,application/json';
  file.multiple = true;
  file.hidden = true;
  const put = btn(t('파일 두 개 넣기', 'Choose the two files'), 'plain small', () => file.click());
  const off = btn(t('빼기', 'Remove'), 'ghost small', () => confirmBox(t('폰 알림 끄기', 'Turn off phone alerts'), t('구글의 두 파일을 지웁니다. 클라우드 잠수의 귓말·사망 알림이 모든 폰에서 멈춥니다.', "Deletes Google's two files. Whisper and death alerts for cloud AFK stop on every phone."),
    t('빼기', 'Remove'), async () => { const s = await act(() => api('DELETE', 'admin/push')); if (s) show(s); }, true));
  off.id = 'push-off';
  let picked = {};
  const say = (text) => { why.textContent = text; why.hidden = !text; };
  const show = (s) => {
    state.textContent = s.set ? t(`켜져 있습니다 (구글 프로젝트 ${s.project} · 등록한 폰 ${s.phones}대)`, `On (Google project ${s.project} · ${s.phones} registered phone${s.phones === 1 ? '' : 's'})`)
      : t('꺼져 있습니다. 구글의 두 파일을 넣으면 켜집니다', "Off. Put in Google's two files to turn it on");
    off.hidden = !s.set;
  };
  file.onchange = async () => {
    const files = [...file.files];
    file.value = ''; // 같은 파일을 다시 골라도 불리게
    for (const f of files) {
      const text = await f.text();
      let o = null;
      try { o = JSON.parse(text); } catch (_) { /* 아래에서 모르는 파일로 */ }
      if (o && o.project_info) picked.google = text;
      else if (o && o.type === 'service_account') picked.service = text;
      else return say(t(`${f.name}: 구글에서 받은 두 파일 가운데 하나가 아닙니다`, `${f.name} is not one of the two files from Google`));
    }
    if (!picked.google) return say(t('받았습니다. google-services.json 도 넣어 주세요', 'Got it. Now add google-services.json too'));
    if (!picked.service) return say(t('받았습니다. 서비스 계정의 비공개 키 파일도 넣어 주세요', "Got it. Now add the service account's private key file too"));
    say('');
    put.disabled = true;
    try {
      show(await api('PUT', 'admin/push', picked));
      picked = {};
      toast(t('폰 알림을 켰습니다', 'Phone alerts are on'));
    } catch (e) {
      say(e.message); // 고른 것은 그대로 둔다 — 틀린 쪽만 다시 고르면 된다
    } finally {
      put.disabled = false;
    }
  };
  const how = el('details');
  const steps = el('ol');
  for (const [ko, en] of LINES) steps.append(el('li', null, t(ko, en)));
  how.append(el('summary', null, t('두 파일을 받는 방법', 'How to get the two files')), steps);
  const row = el('div', 'row');
  row.append(put, off);
  box.append(el('h3', null, t('폰 알림 (구글 푸시)', 'Phone alerts (Google push)')), state, how, row, file, why);
  const wait = loading();
  box.append(wait);
  act(() => api('GET', 'admin/push')).then((s) => { wait.remove(); if (s) show(s); });
  return box;
}
