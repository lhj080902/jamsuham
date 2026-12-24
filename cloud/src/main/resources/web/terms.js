// 약관 동의 창(닫을 수 없음)과 화면 아래 바닥글의 사업자 정보.
import { el, t, dialog, actions, lockDialog, legalHref, toast } from './ui.js';
import { api } from './api.js';
import { state } from './state.js';

/**
 * 약관 동의 창을 띄운다 ([version] = 서버가 알려 준 약관 버전). 끝나면 'agreed' (동의함) 또는 'deleted' (만 14세 미만 → 서버가 회원을 지움) 로 답한다.
 * 동의하기 전에는 닫을 수 없다. 나이는 고르게 하지 않고 단추 하나로 함께 확인한다 (3.11.2 — 약관 8번이 "이용자가 동의 화면에서 확인한다" 고 한다).
 */
export function askTerms(version) {
  return new Promise((resolve) => consentWindow(version, resolve));
}

/** 서버에 동의를 보낸다. 되면 창을 닫고([close]) 결과로 답한다 */
async function send(version, age, resolve, close) {
  try {
    const r = await api('POST', 'terms', { version, age });
    close();
    resolve(r.deleted ? 'deleted' : 'agreed');
  } catch (e) {
    toast(e.message);
    if (e.code === 'terms_outdated') { setTimeout(() => location.reload(), 1200); return; }
    consentWindow(version, resolve); // 다시 누를 수 있게
  }
}

function consentWindow(version, resolve) {
  dialog((d, close) => {
    lockDialog();
    const doc = (kind, ko, en) => {
      const a = el('a', null, t(ko, en));
      a.href = legalHref(kind);
      a.target = '_blank';
      a.rel = 'noopener noreferrer';
      return a;
    };
    const say = el('p');
    say.append(t('[시작하기]를 누르면 ', 'By pressing [Get started], you agree to the '), doc('terms', '이용 약관', 'Terms of Service'), t('과 ', ' and the '),
      doc('privacy', '개인정보처리방침', 'Privacy Policy'), t('에 동의하고, 만 14세 이상(미성년자는 보호자의 동의를 받음)임을 확인하는 것으로 봅니다.', ', and confirm that you are 14 or older (with the consent of your parent or guardian if you are a minor).'));
    d.append(el('h2', null, t('잠수크래프트 시작하기', 'Get started with Jamsucraft')), say);
    const row = actions(d,
      [t('만 14세 미만입니다', "I'm under 14"), 'ghost small apart', () => under14Window(version, resolve)],
      [t('시작하기', 'Get started'), 'primary', () => { ok.disabled = true; send(version, 'over14', resolve, close); }]);
    const ok = row.lastChild;
    ok.id = 'btn-agree';
  });
}

/** 만 14세 미만이라고 했을 때의 확인 창: 확인하면 받은 정보를 모두 지운다 */
function under14Window(version, resolve) {
  dialog((d, close) => {
    lockDialog();
    d.append(
      el('h2', null, t('가입할 수 없습니다', 'You cannot sign up')),
      el('p', null, t('가입할 수 없습니다. 받은 정보를 모두 지웁니다.', 'You cannot sign up. All the information received so far will be deleted.')),
    );
    actions(d,
      [t('돌아가기', 'Go back'), 'ghost', () => consentWindow(version, resolve)],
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
