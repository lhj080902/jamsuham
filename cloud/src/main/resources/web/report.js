// 신고 (3.3.0): 앱 Reports 와 같은 창. 서비스는 따로 받지 않는다 — 내용을 채운 메일 작성 창(mailto:)을 열고, 이용자가 자기 메일로 보낸다.
// 브라우저는 메일 앱이 열렸는지 알 수 없어서, 열고 나면 늘 [복사] 창을 띄운다.
import { el, t, dialog, actions, copyText } from './ui.js';
import { state } from './state.js';
import { block } from './blocks.js';

/** 판매 설정에 사업자 메일이 없을 때 받는 주소 (앱 AppInfo.CONTACT_EMAIL 과 같음) */
const CONTACT = 'jamsucraft@naver.com';
/** 메일 본문에 싣는 채팅 줄 길이 — 메일 앱이 받는 주소 길이에 한도가 있다 */
const MAX_LINE = 1000;

/** 받는 주소: 판매 설정의 사업자 메일, 없거나 주소 모양이 아니면 기본 주소 */
export const address = () => {
  const v = String((state.site && state.site.business && state.site.business.email) || '').trim();
  return /^[^\s?&#@]+@[^\s?&#@]+$/.test(v) ? v : CONTACT;
};

/** 한국 시간 `yyyy-MM-dd HH:mm +0900` (앱 신고 메일의 시각과 같은 모양) */
function kstStamp(ms) {
  const d = new Date(ms + 9 * 3600 * 1000);
  const p = (n) => String(n).padStart(2, '0');
  return `${d.getUTCFullYear()}-${p(d.getUTCMonth() + 1)}-${p(d.getUTCDate())} ${p(d.getUTCHours())}:${p(d.getUTCMinutes())} +0900`;
}

/** 신고 메일의 본문 (한 줄에 하나씩, 앱 Reports.body 와 같은 차례) */
export function reportBody({ server, name, uuid, reason, details, line, version, timeMs }) {
  const out = [t('신고 대상 닉네임: ', 'Reported nickname: ') + (name || t('(모름)', '(unknown)'))];
  if (uuid) out.push('UUID: ' + uuid);
  out.push(t('서버: ', 'Server: ') + server);
  out.push(t('사유: ', 'Reason: ') + reason);
  if (details) out.push(t('설명: ', 'Details: ') + details);
  if (line != null) out.push(t('채팅 내용: ', 'Message: ') + String(line).slice(0, MAX_LINE));
  out.push(t('시각: ', 'Time: ') + kstStamp(timeMs));
  out.push(t('웹 버전: ', 'Web version: ') + 'v' + (version || '?'));
  return out.join('\n');
}

/** 신고 창. name·uuid = 신고할 사람(모르면 null), line = 신고할 채팅(접속자 칸에서 신고하면 null) */
export function openReport({ sid, name, uuid, line }) {
  const reasons = [t('욕설·괴롭힘', 'Abuse or harassment'), t('스팸·광고', 'Spam or ads'), t('부적절한 닉네임·내용', 'Inappropriate name or content'), t('기타', 'Other')];
  dialog((d, close) => {
    d.append(el('h2', null, t('신고', 'Report')));
    if (name) d.append(el('p', 'report-who', t(`신고할 사용자: ${name}`, `User: ${name}`)));
    if (line != null) d.append(el('p', 'report-line', String(line).slice(0, 300)));
    d.append(el('label', null, t('사유', 'Reason')));
    const radios = reasons.map((r, i) => {
      const l = el('label', 'check');
      const c = el('input');
      c.type = 'radio';
      c.name = 'report-reason';
      c.checked = i === 0;
      l.append(c, r);
      d.append(l);
      return c;
    });
    d.append(el('label', null, t('설명 (선택)', 'Details (optional)')));
    const details = el('textarea');
    details.maxLength = 1000;
    d.append(details);
    let alsoBlock = null;
    if (name) {
      const l = el('label', 'check');
      alsoBlock = el('input');
      alsoBlock.type = 'checkbox';
      alsoBlock.checked = true;
      l.append(alsoBlock, t('이 사용자도 차단', 'Also block this user'));
      d.append(l);
    }
    d.append(el('p', 'hint', t('잠수크래프트는 서버의 사용자를 제재할 수 없습니다. 서버 운영진에게도 신고해 주세요.',
      "Jamsucraft can't take action against players on a server. Please report to the server staff too.")));
    d.append(el('p', 'hint', t("'신고 보내기'를 누르면 내용이 채워진 메일 작성 창이 열립니다. 메일을 보내야 신고가 전달됩니다.",
      "'Send report' opens an email draft with the report filled in. The report is delivered when you send that email.")));
    actions(d, [t('취소', 'Cancel'), 'ghost', close], [t('신고 보내기', 'Send report'), 'primary', () => {
      const s = state.sessions.get(sid);
      const body = reportBody({
        server: s ? s.entry.address : '?',
        name, uuid,
        reason: reasons[Math.max(0, radios.findIndex((c) => c.checked))],
        details: details.value.trim(),
        line, version: state.version, timeMs: Date.now(),
      });
      const subject = t('[잠수크래프트 신고] ', '[Jamsucraft report] ') + (name || String(line || '').slice(0, 40));
      const to = address();
      openMail(`mailto:${to}?subject=${encodeURIComponent(subject)}&body=${encodeURIComponent(body)}`);
      if (name && alsoBlock && alsoBlock.checked) block(name, uuid);
      afterSend(to, subject + '\n' + body);
    }]);
  });
}

/** 메일 앱을 연다 (링크를 눌러 여는 것 — 페이지는 그대로 남는다) */
function openMail(href) {
  const a = el('a');
  a.href = href;
  a.hidden = true;
  document.body.append(a);
  a.click();
  a.remove();
}

/** 메일 창이 열리지 않았을 때를 위해: 내용을 복사해서 직접 보내는 안내 */
function afterSend(to, text) {
  dialog((d, close) => {
    d.append(el('h2', null, t('신고', 'Report')));
    d.append(el('p', null, t(`메일 창이 열리지 않았으면 [복사] 해서 ${to} 로 보내 주세요.`, `If no email window opened, press [Copy] and send it to ${to}.`)));
    actions(d, [t('복사', 'Copy'), 'plain', () => copyText(text)], [t('닫기', 'Close'), 'primary', close]);
  });
}
