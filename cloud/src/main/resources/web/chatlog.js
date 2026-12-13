// 채팅 기록 창 (3.3.0): 서버마다 켜서 쓴다(기본 꺼짐 — 개인정보처리방침의 약속). 켜 두면 서버가 그 서버의 채팅을 날짜(한국 시간)별 파일로 30일 동안 둔다.
// 날짜를 누르면 그날 기록을 보고(앞 2MB 까지), .txt 로 내려받고, 모두 지울 수 있다.
import { el, t, dialog, closeDialog, loadingDialog, loading, actions, confirmBox, bytes } from './ui.js';
import { state } from './state.js';
import { api, apiText, act } from './api.js';

/** 보기 칸에 넣는 글자 수 — 하루 파일은 10MB 까지라 통째로 넣으면 창이 굳는다 (전체는 내려받기로) */
const MAX_VIEW = 2 * 1024 * 1024;

/** 한국 날짜 yyyy-MM-dd (기록 파일의 날짜와 같은 기준) */
const kstDay = (ms) => new Date(ms + 9 * 3600 * 1000).toISOString().slice(0, 10);
/** 파일 이름에 못 쓰는 글자는 _ 로 */
const safeName = (s) => String(s || '').replace(/[\/:*?"<>|\u0000-\u001f]/g, '_').trim().slice(0, 60) || 'server';

export async function openChatLog(sid) {
  const s = state.sessions.get(sid);
  if (!s) return;
  const name = s.entry.name || s.entry.address;
  const still = loadingDialog(t('채팅 기록 · ', 'Chat log · ') + name);
  const info = await act(() => api('GET', `servers/${sid}/chatlogs`));
  if (!still()) return;
  if (!info) { closeDialog(); return; }
  dialog((d, close) => {
    const box = el('div', 'chatlog');
    box.append(el('h2', null, t('채팅 기록 · ', 'Chat log · ') + name));

    const sw = el('label', 'check');
    const on = el('input');
    on.type = 'checkbox';
    on.checked = !!info.on;
    on.onchange = async () => {
      const want = on.checked;
      on.disabled = true;
      const r = await act(() => api('POST', `servers/${sid}/chatlogs`, { on: want }));
      on.disabled = false;
      if (!r) on.checked = !want;
    };
    sw.append(on, t('이 서버의 채팅 기록', 'Keep a chat log for this server'));
    box.append(sw);
    box.append(el('p', 'hint', t('켜면 이 서버의 채팅을 서버에 30일 동안 저장합니다. 비밀번호 명령어는 가려서 적고, 끄면 새 줄을 적지 않습니다(이미 적은 기록은 30일 뒤에 지워집니다).',
      'When on, chat from this server is saved on the server for 30 days. Password commands are masked. Turning it off stops new lines (saved logs are deleted after 30 days).')));

    box.append(el('label', null, t('날짜', 'Dates')));
    const days = el('div', 'log-days');
    if (!info.days.length) days.append(el('p', 'hint', t('저장된 기록이 없습니다', 'No saved logs')));
    const today = kstDay(Date.now());
    const view = el('pre', 'log-view');
    view.hidden = true;
    const note = el('p', 'hint');
    note.hidden = true;
    const down = el('button', 'plain small log-download', t('.txt 내려받기', 'Download .txt'));
    down.type = 'button';
    down.hidden = true;
    let shown = null; // 보고 있는 날 { date, text }
    for (const day of info.days) {
      const row = el('button', 'log-day');
      row.type = 'button';
      row.dataset.date = day.date;
      row.append(el('span', 'grow', day.date + (day.date === today ? t(' (오늘)', ' (today)') : '')), el('span', 'muted', bytes(day.bytes)));
      row.onclick = async () => {
        const wait = loading(); // 하루치가 크면 오래 걸린다
        days.after(wait);
        const got = await act(() => apiText(`servers/${sid}/chatlogs/${day.date}`));
        wait.remove();
        if (got === undefined) return;
        for (const x of days.children) x.classList.toggle('on', x === row);
        shown = { date: day.date, text: got };
        let text = got;
        const cut = text.length > MAX_VIEW;
        if (cut) text = text.slice(0, Math.max(text.lastIndexOf('\n', MAX_VIEW) + 1, 1));
        view.textContent = text;
        view.hidden = false;
        view.scrollTop = 0;
        note.textContent = t('앞부분만 보입니다 — 전체는 내려받아 보세요.', 'Only the beginning is shown — download the file to see all of it.');
        note.hidden = !cut;
        down.hidden = false;
      };
      days.append(row);
    }
    box.append(days, view, note);
    down.onclick = () => { if (shown) download(name, shown.date, shown.text); };
    box.append(down);
    d.append(box);
    const clear = el('button', 'danger small log-clear', t('이 서버 기록 모두 지우기', 'Delete all logs for this server'));
    clear.type = 'button';
    clear.hidden = !info.days.length;
    clear.onclick = () => confirmBox(t('채팅 기록 지우기', 'Delete chat logs'), t(`${name} 의 채팅 기록을 모두 지울까요? 되돌릴 수 없습니다.`, `Delete all chat logs for ${name}? This can't be undone.`),
      t('지우기', 'Delete'), async () => { if (await act(() => api('DELETE', `servers/${sid}/chatlogs`))) openChatLog(sid); }, true);
    const row = actions(d, [t('닫기', 'Close'), 'primary', close]);
    row.prepend(clear);
  });
}

/** 하루치 기록을 .txt 로 (머리 세 줄 + 빈 줄 + 파일 전체) */
function download(name, date, text) {
  const head = [t('잠수크래프트 채팅 기록 · ', 'Jamsucraft chat log · ') + name, t('날짜: ', 'Date: ') + date, t('(* = 안내, ! = 오류)', '(* = notice, ! = error)'), ''].join('\n') + '\n';
  const url = URL.createObjectURL(new Blob([head + text], { type: 'text/plain;charset=utf-8' }));
  const a = el('a');
  a.href = url;
  a.download = `jamsucraft-${safeName(name)}-${date}.txt`;
  a.hidden = true;
  document.body.append(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10000);
}
