// 화면 설정 (3.6.0): 회원마다 서버에 저장하고(POST settings — 바꾼 키만 보내면 서버가 합친다), 같은 회원의 모든 기기에 같이 적용한다.
// 쓰는 값 = 기본값 ⊕ 이 브라우저의 마지막 값(localStorage 'jamsu_settings') ⊕ 서버 값(있는 키만).
// 그리기 전의 적용은 look.js(window.jamsuLook) — 여기서는 서버 값을 받아 다시 적용하고, 언어·색이 바뀌면 화면을 다시 그리게 한다.
// 서버 값은 me·hello·실시간 settings 소식으로만 받는다: POST 의 답은 쓰지 않는다 (다른 기기의 더 새 소식을 늦게 온 답이 덮지 않게)
import { t, toast, isEnglish, setEnglish } from './ui.js';
import { api } from './api.js';

export const DEFAULTS = Object.freeze({ theme: 'classic', night: 'system', lang: 'system', textScale: 'normal', chatSize: 14, timestamps: true, newPackGlyphs: true });
const KEY = 'jamsu_settings';
const CHOICES = { theme: ['classic', 'pixel', 'clean'], night: ['system', 'light', 'dark'], lang: ['system', 'ko', 'en'], textScale: ['small', 'normal', 'large', 'huge'] };

/** 모르는 키·틀린 값을 뺀 것 (서버 WebSettings 와 같은 규칙) */
function clean(o) {
  const out = {};
  if (!o || typeof o !== 'object') return out;
  for (const [k, v] of Object.entries(o)) {
    if (CHOICES[k]) { if (CHOICES[k].includes(v)) out[k] = v; }
    else if (k === 'timestamps' || k === 'newPackGlyphs') { if (typeof v === 'boolean') out[k] = v; }
    else if (k === 'chatSize') { if (Number.isInteger(v) && v >= 10 && v <= 24) out[k] = v; }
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

/** main.js 가 채운다: relang = 언어가 바뀌었을 때 화면 글 전부, redraw = 색·글자가 바뀌었을 때 채팅·접속자·인벤토리 */
export const lookHooks = { relang: () => {}, redraw: () => {} };

let drawnLook = null;
function apply() {
  const s = current();
  if (window.jamsuLook) window.jamsuLook(s);
  const en = wantsEnglish(s.lang);
  const relang = en !== isEnglish();
  if (relang) setEnglish(en);
  const look = [s.theme, isLight(), s.textScale, s.chatSize, s.timestamps].join();
  const redraw = drawnLook !== null && look !== drawnLook;
  drawnLook = look;
  if (relang) lookHooks.relang();
  if (redraw) lookHooks.redraw();
}

/** 서버 값을 받는다 (me·hello·settings 소식) — 서버에 있는 키가 이긴다 */
export function adopt(server) {
  local = { ...local, ...clean(server) };
  save();
  apply();
}

/** 이 화면에서 바꾼다: 바로 적용·저장하고 서버에도. 실패하면 알림 (화면의 값은 두고, 다음 hello 가 맞춘다) */
export async function change(patch) {
  const p = clean(patch);
  local = { ...local, ...p };
  save();
  apply();
  try {
    await api('POST', 'settings', p);
  } catch (e) {
    if (e.status !== 401) toast(t('설정을 저장하지 못했습니다', "Couldn't save the settings"));
  }
}

// "기기 설정 따라" 면 컴퓨터의 밝게/어둡게가 바뀔 때 바로 따라간다
lightMedia.addEventListener('change', () => { if (current().night === 'system') apply(); });
apply();
