// 게임·앱 연결: 마인크래프트 모드(3.10.0)와 폰 앱(3.11.0)을 이 회원에 잇는다 — 계정 창의 "게임·앱 연결" 칸, [모드 받기] 창, 연결 코드 창, 기기 줄의 '운영 허용'.
// 코드는 5분 동안 한 번만, 게임이든 앱이든 하나에 쓸 수 있다. 그 코드로 연결되면 newDevice 소식(kind 'game'·'app')이 와서 코드 창이 저절로 닫힌다
import { $, el, t, toast, dialog, closeDialog, loadingDialog, justOpened, actions, copyText } from './ui.js';
import { state } from './state.js';
import { api, act } from './api.js';
import { accountDialog } from './account.js';

/** 모드가 있는 마인크래프트 버전 (오래된 것부터). 파일 주소는 늘 같다 — 모드를 새로 내면 그 자리의 파일이 바뀐다 */
const VERSIONS = ['1.20.1', '1.21.4', '26.3', '26.4', '26.4.1'];
const modFile = (version) => `https://github.com/lhj080902/jamsuham/releases/download/mod/jamsucraft-${version}.jar`;

/** 새 탭으로 여는 바깥 주소 */
function link(cls, href, text) {
  const a = el('a', cls, text);
  a.href = href;
  a.target = '_blank';
  a.rel = 'noopener';
  return a;
}

/** 계정 창과 이용권 화면의 "게임·앱 연결" 칸 */
export function linkSection() {
  const box = el('div', 'link-section');
  box.append(el('label', null, t('게임·앱 연결', 'Link the game or app')),
    el('p', 'hint', t('게임이나 폰 앱에서도 잠수를 켜고 끌 수 있습니다. 게임으로는 잠수 중인 서버에 바로 들어가고, 앱은 서버 목록을 웹과 함께 씁니다.', 'Start and stop AFK from the game or the phone app too. In the game you can go straight into a server you are AFK on, and the app shares your server list with the web.')));
  const row = el('div', 'row');
  for (const [label, open] of [[t('모드 받기', 'Get the mod'), modDialog], [t('연결 코드 만들기', 'Create a link code'), codeDialog]]) {
    const b = el('button', 'plain small', label);
    b.type = 'button';
    b.onclick = open;
    row.append(b);
  }
  box.append(row);
  return box;
}

/** [모드 받기]: 마인크래프트 버전을 고르면 그 버전의 파일을 받게 한다 + 넣는 법. 로그인 화면에서도 연다 (3.11.1 — 연결 코드는 로그인해야 만든다) */
export function modDialog() {
  const signedIn = $('login').hidden;
  dialog((d, close) => {
    const row = el('div', 'choices');
    const get = link('button primary', '', '');
    const pick = (version) => {
      for (const b of row.children) {
        b.classList.toggle('on', b.textContent === version);
        b.setAttribute('aria-pressed', String(b.textContent === version));
      }
      get.href = modFile(version);
      get.textContent = t(`${version} 용 모드 받기`, `Download for ${version}`);
    };
    for (const version of VERSIONS) {
      const b = el('button', 'choice', version);
      b.type = 'button';
      b.onclick = () => pick(version);
      row.append(b);
    }
    pick(VERSIONS[VERSIONS.length - 1]);
    const steps = el('ol', 'steps');
    const step = (...parts) => { const li = el('li'); li.append(...parts); steps.append(li); };
    step(link(null, 'https://fabricmc.net/use/installer/', 'Fabric Loader'), t(' 를 같은 마인크래프트 버전으로 설치합니다.', ' — install it for the same Minecraft version.'));
    step(link(null, 'https://modrinth.com/mod/fabric-api', 'Fabric API'), t(' 를 같은 버전으로 받아, 모드 파일과 함께 마인크래프트 폴더 안의 mods 폴더에 넣습니다.', ' — download it for the same version and put it, together with the mod file, in the mods folder inside your Minecraft folder.'));
    step(t('Fabric 으로 게임을 켭니다.', 'Start the game with Fabric.'));
    step(signedIn ? t('아래의 [연결 코드 만들기] 를 누르고, 게임의 멀티플레이 화면 오른쪽 위에 있는 [잠수크래프트] 단추를 눌러 그 코드를 적습니다.',
      "Press [Create a link code] below, then press the [Jamsucraft] button at the top right of the game's Multiplayer screen and enter that code.")
      : t("이 사이트에 로그인해 '게임·앱 연결' 의 [연결 코드 만들기] 를 누르고, 게임의 멀티플레이 화면 오른쪽 위에 있는 [잠수크래프트] 단추를 눌러 그 코드를 적습니다.",
        "Sign in on this site and press [Create a link code] under 'Link the game or app', then press the [Jamsucraft] button at the top right of the game's Multiplayer screen and enter that code."));
    d.append(el('h2', null, t('모드 받기', 'Get the mod')), el('div', 'set-label', t('마인크래프트 버전', 'Minecraft version')), row, get, steps);
    actions(d, [t('닫기', 'Close'), 'ghost', close], ...(signedIn ? [[t('연결 코드 만들기', 'Create a link code'), 'plain', codeDialog]] : []));
  });
  $('dialog').scrollTop = 0; // 계정 창을 내린 자리에서 열리지 않게 (설정 창과 같음)
}

/** 코드 창의 제목 — 창이 닫히거나 다른 창이 그 자리에 열리면 문서에서 떨어진다 (session.js 의 menuMark 와 같은 방법) */
let codeMark = null;
const codeTitle = () => (codeMark = el('h2', null, t('게임·앱 연결', 'Link the game or app')));

const leftText = (sec) => {
  const m = Math.floor(sec / 60), s = sec % 60;
  return m ? t(`${m}분 ${s}초 남았습니다`, `${m}m ${s}s left`) : t(`${s}초 남았습니다`, `${s}s left`);
};

/** [연결 코드 만들기]: 새 코드와 남은 시간 (앞에 만든 코드는 못 쓰게 된다) */
async function codeDialog() {
  const still = loadingDialog(t('게임·앱 연결', 'Link the game or app'));
  const r = await act(() => api('POST', 'link/code', {}));
  if (!still()) return;
  if (!r) { closeDialog(); return; }
  // 서버 시각으로 센다 — 컴퓨터 시계가 틀려도 맞게 (내림: hello 가 오는 데 걸린 만큼 더 남은 것으로 세므로)
  const left = () => Math.floor((r.expiresAt - Date.now() - state.clockAhead) / 1000);
  const time = el('p', 'code-left', leftText(left()));
  dialog((d, close) => {
    const row = el('div', 'code-row');
    const copy = el('button', 'plain', t('복사', 'Copy'));
    copy.type = 'button';
    copy.onclick = () => copyText(r.code);
    row.append(el('div', 'code', r.code), copy);
    const ways = el('ul', 'steps');
    ways.append(el('li', null, t('게임: 멀티플레이 화면의 [잠수크래프트] 단추를 눌러 적습니다.', 'Game: press the [Jamsucraft] button on the Multiplayer screen and enter it there.')),
      el('li', null, t("앱: 설정 → '웹과 연결'에 적습니다 (2.9.0부터. Google Play에서 받은 앱에는 아직 없습니다).", "App: enter it under Settings → 'Link with the web' (2.9.0 and later; not in the Google Play version yet).")));
    d.append(codeTitle(), row, time, ways,
      el('p', 'hint', t('연결하면 내 서버 목록과 상태가 게임이나 앱에 보이고, 목록에 있는 서버에 게임이나 폰으로 들어가 있는지를 잠수크래프트가 알게 됩니다.', 'Once linked, the game or app shows your server list and its status, and Jamsucraft can tell when you are on a server in that list with the game or your phone.')),
      el('p', 'warn', t('이 코드를 다른 사람에게 알려 주지 마세요.', "Don't share this code with anyone.")));
    actions(d, [t('닫기', 'Close'), 'ghost', close]);
  });
  const timer = setInterval(() => {
    const sec = left();
    if (time.isConnected && sec > 0) { time.textContent = leftText(sec); return; }
    clearInterval(timer);
    if (time.isConnected) lateDialog();
  }, 1000);
}

/** 코드 창에서 시간이 지났을 때 */
function lateDialog() {
  dialog((d, close) => {
    d.append(codeTitle(), el('p', 'warn', t('시간이 지났습니다', 'The time is up')));
    actions(d, [t('닫기', 'Close'), 'ghost', close], [t('새 코드 만들기', 'Create a new code'), 'primary', codeDialog]);
  }, true);
}

/** newDevice 소식: 코드 창이 떠 있을 때 게임이나 앱이 연결됐으면 창을 닫고 알린다. false = 여기서 맡지 않음 (session.js 가 새 기기 알림을 띄운다) */
export function linked(dev) {
  if (!['game', 'app'].includes(dev.kind) || !codeMark || !codeMark.isConnected) return false;
  closeDialog();
  toast(t(`연결했습니다: ${dev.label}`, `Linked: ${dev.label}`));
  return true;
}

/** 계정 창 기기 줄의 '운영 허용' (주인·관리자에게만): 그 게임에서 운영 기능을 쓸 수 있게 한다. 켤 때만 묻는다 */
export function opsSwitch(dev) {
  const send = (on) => act(() => api('POST', `devices/${dev.id}/ops`, { on }));
  const l = el('label', 'check');
  const c = el('input');
  c.type = 'checkbox';
  c.checked = dev.ops === true;
  c.onchange = async () => {
    if (!c.checked) { if (!(await send(false))) c.checked = true; return; }
    const back = () => accountDialog('devices'); // 스위치는 서버의 값으로 다시 그려진다 (거절됐으면 꺼진 채)
    dialog((d) => {
      d.append(el('h2', null, t('운영 허용', 'Allow admin')), el('p', 'muted', dev.label),
        el('p', null, t('이 컴퓨터를 쓰는 사람은 운영 기능(입금 확인, 회원 기간 조정)을 쓸 수 있습니다. 켤까요?', 'Anyone using this computer will be able to use the admin functions (confirm deposits, change access periods). Turn it on?')));
      actions(d, [t('취소', 'Cancel'), 'ghost', back], [t('켜기', 'Turn on'), 'primary', async () => { if (justOpened()) return; await send(true); back(); }]);
    });
  };
  l.append(c, t('운영 허용', 'Allow admin'));
  return l;
}
