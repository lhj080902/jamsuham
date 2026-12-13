// 화면 설정(디자인·밝기·글자 크기·채팅 글자·시간 표시)을 그리기 전에 적용한다 (3.6.0).
// <head> 에서 style.css 바로 뒤에 읽는 일반 스크립트(모듈이 아님 — 모듈은 문서를 다 읽은 뒤에 돈다).
// 값은 이 브라우저의 마지막 설정(localStorage 'jamsu_settings'). 본 화면은 settings.js 가 서버 값을 받아 window.jamsuLook 을 다시 부르고,
// 약관·방침 페이지는 이것만 쓴다. 틀린 값·깨진 저장값은 기본값으로 (오류를 내지 않는다)
(function () {
  var THEMES = ['classic', 'pixel', 'clean'];
  var SCALE = { small: 0.9, normal: 1, large: 1.15, huge: 1.3 };

  /** [s] 를 화면에 적용하고 어둡게인지 돌려준다 */
  window.jamsuLook = function (s) {
    s = s && typeof s === 'object' ? s : {};
    var theme = THEMES.indexOf(s.theme) >= 0 ? s.theme : 'classic';
    var dark = s.night === 'dark' ? true
      : s.night === 'light' ? false
        : !(window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches);
    var chat = typeof s.chatSize === 'number' && s.chatSize >= 10 && s.chatSize <= 24 ? Math.round(s.chatSize) : 14;
    var root = document.documentElement;
    root.setAttribute('data-look', theme + '-' + (dark ? 'dark' : 'light'));
    root.style.colorScheme = dark ? 'dark' : 'light';
    root.style.setProperty('--ts', String(SCALE.hasOwnProperty(s.textScale) ? SCALE[s.textScale] : 1));
    root.style.setProperty('--chat-size', chat + 'px');
    root.classList.toggle('no-time', s.timestamps === false);
    root.classList.toggle('no-motion', s.motion === false);
    return dark;
  };

  var saved = null;
  try { saved = JSON.parse(localStorage.getItem('jamsu_settings') || 'null'); } catch (e) { saved = null; }
  window.jamsuLook(saved);
})();
