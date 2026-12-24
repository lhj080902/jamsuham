// 화면 설정 (3.6.0): 회원마다 서버에 저장하고(POST settings — 바꾼 키만 보내면 서버가 합친다), 같은 회원의 모든 기기에 같이 적용한다.
// 쓰는 값 = 기본값 ⊕ 이 브라우저의 마지막 값(localStorage 'jamsu_settings') ⊕ 서버 값(있는 키만).
// 그리기 전의 적용은 look.js(window.jamsuLook) — 여기서는 서버 값을 받아 다시 적용하고, 언어·색이 바뀌면 화면을 다시 그리게 한다.
// 서버 값은 me·hello·실시간 settings 소식으로만 받는다: POST 의 답은 쓰지 않는다 (다른 기기의 더 새 소식을 늦게 온 답이 덮지 않게).
// 이 화면이 바꾼 것은 한 번에 하나씩 차례대로 보내고, 보내는 중인 키는 서버 소식이 와도 이 화면 값을 둔다 (빨리 여러 번 바꿀 때 늦게 온 내 소식이 되돌리지 않게)
import { el, t, toast, dialog, actions, isEnglish, setEnglish } from './ui.js';
import { api } from './api.js';
import { refitGlyphs } from './glyphs.js';
import { compareVersions } from './patchnotes.js';

export const DEFAULTS = Object.freeze({ theme: 'classic', night: 'system', lang: 'system', textScale: 'normal', chatSize: 14, timestamps: true, newPackGlyphs: true, motion: true, takeNoAsk: false });
const KEY = 'jamsu_settings';
const CHOICES = { theme: ['classic', 'pixel', 'clean'], night: ['system', 'light', 'dark'], lang: ['system', 'ko', 'en'], textScale: ['small', 'normal', 'large', 'huge'] };

/** 모르는 키·틀린 값을 뺀 것 (서버 WebSettings 와 같은 규칙) */
function clean(o) {
  const out = {};
  if (!o || typeof o !== 'object') return out;
  for (const [k, v] of Object.entries(o)) {
    if (CHOICES[k]) { if (CHOICES[k].includes(v)) out[k] = v; }
    else if (k === 'timestamps' || k === 'newPackGlyphs' || k === 'motion' || k === 'takeNoAsk') { if (typeof v === 'boolean') out[k] = v; }
    else if (k === 'chatSize') { if (Number.isInteger(v) && v >= 10 && v <= 24) out[k] = v; }
    else if (k === 'seenNotes') { if (typeof v === 'string' && /^\d{1,4}(\.\d{1,4}){2}$/.test(v)) out[k] = v; } // 마지막으로 본 패치노트 (notes.js)
  }
  return out;
}

function save() {
  try { localStorage.setItem(KEY, JSON.stringify(local)); } catch (_) { /* 저장소를 못 쓰는 브라우저 — 이번 화면에서만 */ }
}

/** 이 브라우저의 마지막 값. 처음이면 3.5.0 까지의 언어 단추 값(jamsu_lang)을 옮겨 온다 */
let local = (() => {
  try {
    const raw = localStorage.getItem(KEY);
    if (raw != null) return clean(JSON.parse(raw));
    const lang = localStorage.getItem('jamsu_lang');
    if (lang === 'ko' || lang === 'en') {
      localStorage.setItem(KEY, JSON.stringify({ lang }));
      localStorage.removeItem('jamsu_lang');
      return { lang };
    }
  } catch (_) { /* 깨진 저장값·저장소를 못 쓰는 브라우저 → 기본값 */ }
  return {};
})();

const lightMedia = window.matchMedia('(prefers-color-scheme: light)');

/** 지금 쓰는 값 */
export const current = () => ({ ...DEFAULTS, ...local });
/** 밝은 화면인가 (채팅·이름 색을 배경에 맞춰 고를 때) */
export function isLight() {
  const n = current().night;
  return n === 'light' || (n === 'system' && lightMedia.matches);
}
const wantsEnglish = (lang) => lang === 'en' || (lang === 'system' && !(navigator.language || 'ko').toLowerCase().startsWith('ko'));

/**
 * main.js 가 채운다: relang = 언어가 바뀌었을 때 화면 글 전부, redraw(recolor) = 색·글자가 바뀌었을 때 열린 칸
 * (recolor = 밝게/어둡게가 바뀌어 채팅 줄의 색을 다시 고를 때), keep(fn) = fn 이 글자 크기를 바꿔도 채팅의 읽던 자리 그대로
 */
export const lookHooks = { relang: () => {}, redraw: () => {}, keep: (fn) => fn() };

let drawnLook = null;
let drawnLight = null;
/** 열려 있는 설정 창을 다시 그리는 함수 (닫히면 스스로 지운다) */
let openDraw = null;
function apply() {
  const s = current();
  lookHooks.keep(() => {
    if (window.jamsuLook) window.jamsuLook(s);
    refitGlyphs();
  });
  const en = wantsEnglish(s.lang);
  const relang = en !== isEnglish();
  if (relang) setEnglish(en);
  const light = isLight();
  const look = [s.theme, light, s.textScale, s.chatSize, s.timestamps].join();
  const redraw = drawnLook !== null && look !== drawnLook;
  const recolor = drawnLight !== null && light !== drawnLight;
  drawnLook = look;
  drawnLight = light;
  if (relang) lookHooks.relang();
  if (redraw) lookHooks.redraw(recolor);
  if (openDraw) openDraw();
}

/** 키 → 이 화면이 바꿔서 아직 보내는 중(또는 보낼 차례를 기다리는) 수 */
const sending = {};
let queue = Promise.resolve();

/** 서버 값을 받는다 (me·hello·settings 소식) — 서버에 있는 키가 이긴다. 이 화면이 보내는 중인 키는 빼고 */
export function adopt(server) {
  const s = clean(server);
  for (const k of Object.keys(s)) if (sending[k]) delete s[k];
  // 본 패치노트는 되돌리지 않는다: 저장을 못 하고 창이 꺼졌어도 이 브라우저에서는 팝업이 다시 뜨지 않게
  if (s.seenNotes && local.seenNotes && compareVersions(s.seenNotes, local.seenNotes) < 0) delete s.seenNotes;
  local = { ...local, ...s };
  save();
  apply();
}

/** 이 화면에서 바꾼다: 바로 적용·저장하고 서버에도. 실패하면 알림 (화면의 값은 두고, 다음 hello 가 맞춘다) */
export function change(patch) {
  const p = clean(patch);
  const keys = Object.keys(p);
  local = { ...local, ...p };
  save();
  apply();
  for (const k of keys) sending[k] = (sending[k] || 0) + 1;
  queue = queue.then(() => api('POST', 'settings', p)).catch((e) => {
    if (e.status !== 401) toast(t('설정을 저장하지 못했습니다', "Couldn't save the settings"));
  }).finally(() => {
    for (const k of keys) if (--sending[k] <= 0) delete sending[k];
  });
  return queue;
}

const THEMES = [['classic', '기본 (밤하늘)', 'Classic (night sky)'], ['pixel', '픽셀 (마인크래프트)', 'Pixel (Minecraft)'], ['clean', '깔끔 (둥근 파랑)', 'Clean (soft blue)']];

/**
 * 설정 창 (앱 SettingsActivity 의 화면·채팅·새 서버 기본값). 저장 단추 없이 바꾸면 바로 적용·저장하고,
 * 값이 바뀔 때마다(이 창·다른 기기·컴퓨터의 밝게/어둡게) 창 안을 다시 그린다 — 언어가 바뀌면 창 글도
 */
export function settingsDialog() {
  let box = null;
  dialog((d, close) => {
    box = d;
    let mark = null;
    const draw = () => {
      if (mark && !mark.isConnected) { openDraw = null; return; } // 창이 닫혔거나 다른 창이 열렸다
      const s = current();
      const keepScroll = d.scrollTop;
      const focused = d.contains(document.activeElement) ? document.activeElement.dataset.k : null;
      d.replaceChildren();
      mark = el('h2', null, t('설정', 'Settings'));
      d.append(mark);
      const section = (title) => d.append(el('h3', 'set-section', title));
      const label = (text) => d.append(el('div', 'set-label', text));
      const choices = (key, list) => {
        const row = el('div', 'choices');
        for (const [value, ko, en] of list) {
          const b = el('button', 'choice' + (s[key] === value ? ' on' : ''), t(ko, en));
          b.type = 'button';
          b.setAttribute('aria-pressed', String(s[key] === value));
          b.dataset.k = key + ':' + value;
          b.onclick = () => change({ [key]: value });
          row.append(b);
        }
        d.append(row);
      };
      const check = (key, ko, en) => {
        const l = el('label', 'check');
        const c = el('input');
        c.type = 'checkbox';
        c.checked = s[key] !== false;
        c.dataset.k = key;
        c.onchange = () => change({ [key]: c.checked });
        l.append(c, t(ko, en));
        d.append(l);
      };
      section(t('화면', 'Appearance'));
      label(t('디자인', 'Design'));
      // 견본은 그 디자인의 색표(data-look)로 그린다 — 지금 밝기 그대로
      const cards = el('div', 'theme-cards');
      const shade = isLight() ? 'light' : 'dark';
      for (const [value, ko, en] of THEMES) {
        const on = s.theme === value;
        const b = el('button', 'theme-card' + (on ? ' on' : ''));
        b.type = 'button';
        b.dataset.look = value + '-' + shade;
        b.dataset.k = 'theme:' + value;
        b.setAttribute('aria-pressed', String(on));
        const mini = el('div', 'mini');
        const top = el('div', 'mini-top');
        top.append(el('b', null, t('서버', 'Server')), el('span', 'mini-ok', t('● 잠수 중', '● AFK')));
        mini.append(top, el('span', 'mini-btn', t('시작', 'Start')));
        b.append(mini, el('span', 'theme-name', (on ? '✓ ' : '') + t(ko, en)));
        b.onclick = () => change({ theme: value });
        cards.append(b);
      }
      d.append(cards);
      label(t('밝기', 'Brightness'));
      choices('night', [['system', '기기 설정 따라', 'Follow system'], ['light', '밝게', 'Light'], ['dark', '어둡게', 'Dark']]);
      label(t('언어 · Language', 'Language · 언어'));
      choices('lang', [['system', '기기 설정 따라', 'Follow system'], ['ko', '한국어', '한국어'], ['en', 'English', 'English']]);
      d.append(el('p', 'hint', t('서버가 보내는 채팅과 메뉴 글자는 서버가 정한 언어 그대로 나옵니다.', "Chat and menu text sent by the server stays in the server's language.")));
      label(t('글자 크기', 'Text size'));
      choices('textScale', [['small', '작게', 'Small'], ['normal', '보통', 'Normal'], ['large', '크게', 'Large'], ['huge', '아주 크게', 'Extra large']]);
      check('motion', '화면 움직임 (창·탭·알림이 부드럽게 나타남)', 'Motion (windows, tabs and notices ease in)');
      d.append(el('p', 'hint', t('기기에서 동작 줄이기를 켜 두면 늘 꺼집니다.', 'Always off when your device is set to reduce motion.')));
      section(t('채팅', 'Chat'));
      label(t('채팅 글자 크기', 'Chat text size'));
      const size = el('div', 'chat-size');
      const dec = el('button', 'size-dec', '−');
      const inc = el('button', 'size-inc', '+');
      dec.type = 'button';
      inc.type = 'button';
      dec.dataset.k = 'chatSize:-';
      inc.dataset.k = 'chatSize:+';
      dec.setAttribute('aria-label', t('채팅 글자 작게', 'Smaller chat text'));
      inc.setAttribute('aria-label', t('채팅 글자 크게', 'Larger chat text'));
      dec.disabled = s.chatSize <= 10;
      inc.disabled = s.chatSize >= 24;
      dec.onclick = () => change({ chatSize: Math.max(10, current().chatSize - 1) });
      inc.onclick = () => change({ chatSize: Math.min(24, current().chatSize + 1) });
      const sample = el('span', 'size-sample', t('가나다 ABC 123 · ', 'Hello ABC 123 · ') + s.chatSize);
      sample.style.fontSize = s.chatSize + 'px';
      size.append(dec, sample, inc);
      d.append(size);
      check('timestamps', '채팅 줄 앞에 시간 표시', 'Show time before each chat line');
      section(t('새 서버 기본값', 'Defaults for new servers'));
      check('newPackGlyphs', '리소스팩 그림 글자(칭호·아이콘) 표시', 'Show resource pack glyphs (titles, icons)');
      d.append(el('p', 'hint', t('서버를 새로 추가할 때 이 값으로 시작합니다. 서버마다 서버 설정에서 따로 바꿀 수 있습니다.', 'New servers start with these values. You can still change them per server.')));
      section(t('게임·앱 연결', 'Linked game and app'));
      check('takeNoAsk', '게임이나 폰이 들어가 있는 서버의 잠수를 켤 때 묻지 않고 이어받기', 'Take over from the game or phone without asking');
      d.append(el('p', 'hint set-foot', t('설정은 이 회원으로 로그인한 모든 기기에 같이 적용됩니다.', 'Settings apply to every device signed in to this member.')));
      actions(d, [t('닫기', 'Close'), 'primary', close]);
      d.scrollTop = keepScroll;
      if (focused) { const again = [...d.querySelectorAll('[data-k]')].find((x) => x.dataset.k === focused); if (again) again.focus(); }
    };
    openDraw = draw;
    draw();
  });
  box.scrollTop = 0; // 창 칸은 창끼리 같이 쓴다 — 앞 창을 내린 자리에서 열리지 않게 (다시 그릴 때는 그 자리를 둔다)
}

// "기기 설정 따라" 면 컴퓨터의 밝게/어둡게가 바뀔 때 바로 따라간다
lightMedia.addEventListener('change', () => { if (current().night === 'system') apply(); });
apply();
