// 채팅 줄 메뉴 (3.3.0): 컴퓨터 = 줄 오른쪽 클릭, 터치 = 0.5초 길게 누르기 (10px 넘게 움직이면 취소, 메뉴를 띄운 손가락을 뗄 때의 click 은 막음).
// 채팅 줄 = [복사][이 채팅 신고][이 채팅 숨기기][쓴 사람 차단][그림 글자 정보], 안내·오류 줄 = [복사][이 채팅 숨기기][그림 글자 정보] (앱의 줄 길게 누르기와 같은 일).
import { el, t, dialog, actions, copyText } from './ui.js';
import { state, accountOf } from './state.js';
import { namesIn } from './author.js';
import { lineText, lineData, removeLines } from './chat.js';
import { confirmBlock, askBlockName } from './blocks.js';
import { openReport } from './report.js';
import { describeSpans } from './glyphs.js';

const HOLD_MS = 500;
const SLOP_PX = 10;

/** 이 줄을 쓴 것으로 보이는 접속자 [{name, uuid}] — 이 서버에서 쓰는 내 계정은 뺀다. 글자로 짐작하므로 없거나 여럿일 수 있다 (앱 senders) */
export function senders(sid, d) {
  const s = state.sessions.get(sid);
  if (!s) return [];
  const players = (s.players && s.players.players) || [];
  const me = String((accountOf(s.account) || {}).name || '').toLowerCase();
  const out = [];
  for (const n of namesIn(lineText(d), players.map((p) => p.n))) {
    if (me && n.toLowerCase() === me) continue;
    const p = players.find((x) => x.n === n);
    if (p && !out.some((o) => o.name === p.n)) out.push({ name: p.n, uuid: p.u || null });
  }
  return out;
}

/** 줄 메뉴를 건다 (채팅 칸에 한 번) */
export function wireLineMenu(box) {
  let press = null; // 누르고 있는 손가락 { x, y, row, timer }
  let holding = false; // 길게 눌러 메뉴를 띄운 손가락이 아직 닿아 있다 — 뗄 때 브라우저가 그 자리(이제 메뉴 위)에 click 을 보내지 않게 막는다
  let lastRow = null, lastAt = 0; // 같은 누르기에 메뉴가 두 번 뜨지 않게 (길게 누르기와 브라우저의 contextmenu 가 둘 다 올 수 있다)

  const open = (row) => {
    if (row === lastRow && Date.now() - lastAt < 1000) return;
    const d = lineData(row);
    if (!d || !state.selected) return;
    lastRow = row;
    lastAt = Date.now();
    showMenu(state.selected, d);
  };
  const cancel = () => { if (press) { clearTimeout(press.timer); press = null; } };

  box.addEventListener('contextmenu', (ev) => {
    const row = ev.target.closest('.line');
    if (!row || !box.contains(row)) return;
    // 채팅 글을 골라 둔 채 오른쪽 클릭하면 브라우저 메뉴(고른 글 복사)를 그대로 둔다
    const sel = window.getSelection();
    if (sel && !sel.isCollapsed && box.contains(sel.anchorNode)) return;
    ev.preventDefault();
    if (press) holding = true; // 터치를 길게 눌러 온 contextmenu (안드로이드 크롬)
    cancel();
    open(row);
  });
  box.addEventListener('touchstart', (ev) => {
    cancel();
    holding = false;
    if (ev.touches.length !== 1) return;
    const row = ev.target.closest('.line');
    if (!row) return;
    const p = ev.touches[0];
    press = { x: p.clientX, y: p.clientY, row, timer: setTimeout(() => {
      if (!press) return;
      const r = press.row;
      press = null;
      holding = true;
      open(r);
    }, HOLD_MS) };
  }, { passive: true });
  box.addEventListener('touchmove', (ev) => {
    if (!press) return;
    const p = ev.touches[0];
    if (!p || Math.hypot(p.clientX - press.x, p.clientY - press.y) > SLOP_PX) cancel();
  }, { passive: true });
  // 터치 이벤트는 뗄 때도 누르기 시작한 칸으로 온다 — 여기서 막으면 뒤따르는 click 이 생기지 않는다
  const release = (ev) => {
    cancel();
    if (holding && ev.cancelable) ev.preventDefault();
    holding = false;
  };
  box.addEventListener('touchend', release, { passive: false });
  box.addEventListener('touchcancel', release, { passive: false });
}

function showMenu(sid, d) {
  const chat = d.kind === 'CHAT';
  dialog((dlg, close) => {
    dlg.append(el('p', 'line-preview', lineText(d).slice(0, 300)));
    const menu = el('div', 'line-menu');
    const item = (label, fn) => {
      const b = el('button', 'plain', label);
      b.type = 'button';
      b.onclick = fn;
      menu.append(b);
    };
    item(t('복사', 'Copy'), () => { close(); copyText(lineText(d)); });
    if (chat) item(t('이 채팅 신고', 'Report this message'), () => {
      const who = senders(sid, d);
      const one = who.length === 1 ? who[0] : null;
      openReport({ sid, name: one ? one.name : null, uuid: one ? one.uuid : null, line: lineText(d) });
    });
    item(t('이 채팅 숨기기', 'Hide this message'), () => { close(); removeLines(sid, (x) => x === d); });
    if (chat) item(t('쓴 사람 차단', 'Block the sender'), () => blockSender(sid, d));
    item(t('그림 글자 정보', 'Glyph info'), () => showGlyphInfo(d));
    dlg.append(menu);
    actions(dlg, [t('닫기', 'Close'), 'ghost', close]);
  });
}

/** 그림 글자 정보: 이 줄의 그림 글자·빈칸이 리소스팩에서 어떻게 읽혔는지 (앱의 그림 글자 진단 창) — 복사해서 문의에 붙일 수 있게 */
function showGlyphInfo(d) {
  const text = describeSpans(d.spans);
  dialog((dlg, close) => {
    dlg.append(el('h2', null, t('그림 글자 정보', 'Glyph info')), el('pre', 'glyph-info', text));
    actions(dlg, [t('복사', 'Copy'), 'ghost', () => copyText(text)], [t('닫기', 'Close'), 'primary', close]);
  });
}

/** 쓴 사람 차단: 1명 = 확인, 여럿 = 고르기, 없음 = 닉네임 입력 (앱과 같음) */
function blockSender(sid, d) {
  const who = senders(sid, d);
  if (who.length === 1) { confirmBlock(who[0].name, who[0].uuid); return; }
  if (!who.length) { askBlockName(); return; }
  dialog((dlg, close) => {
    dlg.append(el('h2', null, t('누구를 차단할까요?', 'Who do you want to block?')));
    const menu = el('div', 'line-menu');
    for (const p of who) {
      const b = el('button', 'plain', p.name);
      b.type = 'button';
      b.onclick = () => confirmBlock(p.name, p.uuid);
      menu.append(b);
    }
    dlg.append(menu);
    actions(dlg, [t('취소', 'Cancel'), 'ghost', close]);
  });
}
