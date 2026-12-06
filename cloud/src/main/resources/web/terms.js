// 약관 동의 창(닫을 수 없음)과 화면 아래 바닥글의 사업자 정보.
import { el, t, dialog, actions, lockDialog, legalHref, toast } from './ui.js';
import { api } from './api.js';
import { state } from './state.js';

// 나이 선택지 (글자는 설계 6.5 그대로)
const AGES = [
  ['adult', '만 19세 이상', 'Age 19 or older'],
  ['minor_consent', '만 14~18세 — 보호자(법정대리인)의 동의를 받았습니다', 'Age 14 to 18 — I have the consent of my parent or legal guardian'],
  ['under14', '만 14세 미만', 'Under 14'],
];

/**
 * 약관 동의 창을 띄운다 ([version] = 서버가 알려 준 약관 버전). 끝나면 'agreed' (동의함) 또는 'deleted' (만 14세 미만 → 서버가 회원을 지움) 로 답한다.
 * 동의하기 전에는 닫을 수 없다.
 */
export function askTerms(version) {
  return new Promise((resolve) => consentWindow(version, resolve, null));
}

/** 서버에 동의를 보낸다. 되면 창을 닫고([close]) 결과로 답한다 */
async function send(version, age, resolve, close) {
  try {
    const r = await api('POST', 'terms', { version, age });
    close();
    resolve(r.deleted ? 'deleted' : 'agreed');
  } catch (e) {
    // (창은 열어 둔 채 다시 고르게 한다)
    if (e.code === 'terms_outdated') { toast(e.message); setTimeout(() => location.reload(), 1200); return; }
    toast(e.message);
    consentWindow(version, resolve, age);
  }
}

function consentWindow(version, resolve, chosen) {
  dialog((d, close) => {
    lockDialog();
    d.append(el('h2', null, t('이용 약관 동의', 'Agree to the terms')));
    const links = el('p', 'hint');
    for (const [kind, ko, en] of [['terms', '이용 약관', 'Terms of Service'], ['privacy', '개인정보처리방침', 'Privacy Policy']]) {
      const a = el('a', null, t(ko, en));
      a.href = legalHref(kind);
      a.target = '_blank';
      a.rel = 'noopener noreferrer';
      links.append(a, ' ');
    }
    d.append(el('p', null, t('서비스를 쓰려면 이용 약관과 개인정보처리방침에 동의해 주세요.', 'Please agree to the Terms of Service and the Privacy Policy to use the service.')), links);
    d.append(el('p', null, t('나이를 골라 주세요.', 'Choose your age.')));
    const group = el('div', 'ages');
    const ok = el('button', 'primary', t('동의합니다', 'I agree'));
    ok.type = 'button';
    let age = chosen;
    for (const [value, ko, en] of AGES) {
      const label = el('label', 'check');
      const radio = el('input');
      radio.type = 'radio';
      radio.name = 'age';
      radio.value = value;
      radio.checked = value === chosen;
      radio.onchange = () => { age = value; ok.disabled = false; };
      label.append(radio, el('span', null, t(ko, en)));
      group.append(label);
    }
    ok.disabled = !chosen;
    ok.onclick = () => {
      if (!age) return;
      ok.disabled = true;
      if (age === 'under14') under14Window(version, resolve);
      else send(version, age, resolve, close);
    };
    d.append(group);
    actions(d).append(ok);
  });
}

/** 만 14세 미만을 골랐을 때의 확인 창: 확인하면 받은 정보를 모두 지운다 */
function under14Window(version, resolve) {
  dialog((d, close) => {
    lockDialog();
    d.append(
      el('h2', null, t('가입할 수 없습니다', 'You cannot sign up')),
      el('p', null, t('가입할 수 없습니다. 받은 정보를 모두 지웁니다.', 'You cannot sign up. All the information received so far will be deleted.')),
    );
    actions(d,
      [t('돌아가기', 'Go back'), 'ghost', () => consentWindow(version, resolve, 'under14')],
      [t('확인', 'OK'), 'danger', () => send(version, 'under14', resolve, close)]);
  });
}

/** 화면 아래 바닥글의 사업자 정보 (state.site.business 의 빈 칸은 뺀다). 사업자 정보가 하나도 없으면 줄 자체를 숨긴다 */
export function renderFooters() {
  const b = (state.site && state.site.business) || {};
  const parts = [
    b.name,
    b.owner && t(`대표 ${b.owner}`, `Representative ${b.owner}`),
    b.regNo && t(`사업자등록번호 ${b.regNo}`, `Business reg. no. ${b.regNo}`),
    b.mailOrderNo && t(`통신판매업 신고 ${b.mailOrderNo}`, `Mail-order no. ${b.mailOrderNo}`),
    b.address,
    b.phone && t(`전화 ${b.phone}`, `Tel ${b.phone}`),
    b.email,
  ].filter((x) => x && String(x).trim());
  for (const e of document.querySelectorAll('.foot-biz')) {
    e.textContent = parts.join(' · ');
    e.hidden = parts.length === 0;
  }
}
