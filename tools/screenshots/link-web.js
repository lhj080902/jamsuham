// 눌러 보기(link.sh)의 웹 쪽: 시험용 클라우드(127.0.0.1:18787, -Djamsu.devLogin=true)에 앱의 시험 계정(Jamsu_Diver)으로 로그인해 웹·모드가 하는 일을 대신한다.
//   node link-web.js setup              로그인, 약관 동의, 서버 두 개 (pair = 폰의 첫 서버와 같은 주소, web = 웹에만 있는 서버). 토큰은 $LINK_STATE 파일에만 둔다
//   node link-web.js code               연결 코드 하나를 만들어 찍는다
//   node link-web.js join <코드>         모드를 넣은 게임이 그 코드(앱에서 만든 것)로 이어진다. 그 뒤의 game 은 이 게임이 한다
//   node link-web.js servers            한 줄에 하나: <id> <상태> <누가 들어가 있나: cloud|app|app(rest)|game|-> <이름>
//   node link-web.js has <id> <이름> [명령어]  웹의 그 서버가 이 이름과 자동 명령어 하나를 가질 때까지 30초 기다린다
//   node link-web.js rename <id> <이름>  웹에서 이름을 고친다 (나머지 설정은 그대로)
//   node link-web.js wait <id> <누구>   그 서버에 그쪽이 들어갈 때까지 30초 기다린다 (- = 아무도 없음). 못 보면 종료 코드 1
//   node link-web.js start|stop <id>    웹의 [시작](이어받기)·[끊기]
//   node link-web.js phone2 start|leave|stop <id>  이 앱을 넣은 다른 폰(Galaxy Tab)이 하는 [시작·들어가기]·[이 폰만 나가기]·[잠수 끄기]. 처음 부를 때 웹에서 만든 코드로 이어진다
//   node link-web.js in <id> <수>       그 클라우드 잠수에 들어와 있는 폰이 그 수가 될 때까지 30초 기다리고 이름을 찍는다
//   node link-web.js at <id>            그 잠수의 자리 "x z" (소수 첫째 자리까지)
//   node link-web.js game <id> <초> [quit]  모드를 넣은 게임이 그 서버에 들어가 <초> 동안 있다가 나온 뒤 잠수를 다시 켜 달라고 한다 (quit = 켜 달라고 하지 않음)
//   node link-web.js feedback <첫 글> [글자]  웹에서 보이는 그 건의·문의의 한 줄 "<번호> <종류> <상태> 사진 <수>장 글 <수>개 새 답|본 것 <함께 보낸 것>" (없으면 "없음") 에 그 글자가 나올 때까지 30초 기다린다
//   node link-web.js google             가짜 구글 푸시(18786). 클라우드가 보낸 것을 LINK_GOOGLE 파일에 한 줄씩 적는다 (끝나지 않는다)
//   node link-web.js pushed [초]        클라우드가 구글에 보낸 것 가운데 아직 안 꺼낸 다음 것의 내용(잠근 글)을 찍는다. 그 안(기본 20초)에 안 오면 종료 코드 1
//   node link-web.js reply <번호> <상태> <글>  운영자(시험 닉네임 WebAdmin)가 상태를 바꾸고 답한다
// 환경 변수: LINK_STATE (토큰을 둘 파일), LINK_GOOGLE (구글에 온 것을 둘 파일), LINK_HOST (서버 주소의 앞부분, 기본 10.0.2.2 = 에뮬레이터에서 본 PC)
const fs = require('fs');
const BASE = 'http://127.0.0.1:18787/api/';
const STATE = process.env.LINK_STATE || '/tmp/link-web.json';
const HOST = process.env.LINK_HOST || '10.0.2.2';
const GOOGLE = process.env.LINK_GOOGLE || '/tmp/link-google.jsonl';
const [cmd, id, arg, how] = process.argv.slice(2);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const saved = () => JSON.parse(fs.readFileSync(STATE, 'utf8'));

async function call(method, path, body, token) {
  const r = await fetch(BASE + path, { method, headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) }, body: body ? JSON.stringify(body) : undefined });
  const o = await r.json().catch(() => ({}));
  if (!r.ok) throw new Error(`${method} ${path} → ${r.status} ${o.error || ''} ${o.message || ''}`);
  return o;
}
const web = (method, path, body) => call(method, path, body, saved().token);

/** 운영자 (시험 닉네임 WebAdmin — link-host.sh 의 admins) */
async function admin() {
  const { token } = await call('POST', 'login/dev', { name: 'WebAdmin', client: 'app' });
  await call('POST', 'terms', { version: (await call('GET', 'info')).termsVersion, age: 'adult' }, token);
  return (method, path, body) => call(method, path, body, token);
}

/** 웹이 처음 받는 소식 (hello): 회원의 서버와 잠수 상태, 누가 어디에 들어가 있는지 */
async function hello() {
  const stop = new AbortController();
  const r = await fetch(BASE + 'events', { headers: { Authorization: 'Bearer ' + saved().token }, signal: stop.signal });
  let buf = '';
  const text = new TextDecoder();
  try {
    for await (const part of r.body) {
      buf += text.decode(part, { stream: true });
      const m = buf.match(/^event: ?hello\r?\n(?:.*\r?\n)*?data: ?(.*)\r?\n\r?\n/m);
      if (m) return JSON.parse(m[1]);
    }
  } finally { stop.abort(); }
}
async function list() {
  const h = await hello();
  return h.sessions.map(({ entry, status }) => {
    const here = h.presence.filter((p) => p.sid === entry.id);
    const p = here.find((x) => x.holder === 'game') || here[0];
    return { id: entry.id, state: status.state, name: entry.name, who: !p ? '-' : p.rest ? p.holder + '(rest)' : p.holder };
  });
}

const claim = async (code, as = { client: 'game', version: '1.21.4', os: 'Linux' }) => (await call('POST', 'link/claim', { code, ...as })).token;

async function game(sid, seconds, back) {
  const token = saved().game || await claim((await web('POST', 'link/code', {})).code);
  const run = 'run-' + Math.random().toString(36).slice(2, 12).padEnd(10, '0');
  const stream = new AbortController();
  fetch(BASE + `events?only=control&run=${run}`, { headers: { Authorization: 'Bearer ' + token }, signal: stream.signal })
    .then(async (r) => { for await (const _ of r.body); }).catch(() => {});
  await sleep(500);
  // 모드가 접속하기 전에 하는 것과 같은 차례: 이 자리의 잠수를 내보내고 → 들어가고 → 1분마다 알리고 → 나온 지 10초 뒤 다시 켜 달라고
  await call('POST', `servers/${sid}/stop`, { take: true, run }, token);
  await sleep(1500);
  await call('POST', 'presence', { run, playing: sid }, token);
  await sleep(seconds * 1000);
  await call('POST', 'presence', { run, playing: null }, token);
  if (back) {
    await sleep(10000);
    await call('POST', `servers/${sid}/start`, { restore: true }, token);
  }
  await sleep(1000);
  stream.abort();
}

(async () => {
  switch (cmd) {
    case 'setup': {
      const o = await call('POST', 'login/dev', { name: 'Jamsu_Diver', client: 'app' });
      fs.writeFileSync(STATE, JSON.stringify({ token: o.token }));
      const { termsVersion } = await call('GET', 'info');
      await web('POST', 'terms', { version: termsVersion, age: 'adult' });
      await web('PUT', 'servers/pair', { name: '웹에서 고친 이름', address: HOST + ':25565', walkOnJoin: false, joinCommands: [] });
      await web('PUT', 'servers/web', { name: '웹에만 있는 서버', address: HOST + ':25568', walkOnJoin: false });
      // 폰 알림(구글 푸시)의 두 파일. 구글은 이 파일의 가짜(google)
      const { privateKey } = require('crypto').generateKeyPairSync('rsa', { modulusLength: 2048, privateKeyEncoding: { type: 'pkcs8', format: 'pem' }, publicKeyEncoding: { type: 'spki', format: 'pem' } });
      await (await admin())('PUT', 'admin/push', {
        google: JSON.stringify({ project_info: { project_id: 'jamsu-link', project_number: '123456789012' }, client: [{ client_info: { mobilesdk_app_id: '1:123456789012:android:0123456789abcdef',
          android_client_info: { package_name: 'kr.jamsuham.app' } }, api_key: [{ current_key: 'AIzaSyFAKE-fake-FAKE-fake-FAKE-fake-FAKE' }] }] }),
        service: JSON.stringify({ type: 'service_account', project_id: 'jamsu-link', private_key_id: 'k', private_key: privateKey, client_email: 'link@jamsu-link.iam' }),
      });
      break;
    }
    case 'code': console.log((await web('POST', 'link/code', {})).code); break;
    case 'join': fs.writeFileSync(STATE, JSON.stringify({ ...saved(), game: await claim(id) })); break;
    case 'servers': for (const s of await list()) console.log(`${s.id} ${s.state} ${s.who} ${s.name}`); break;
    case 'wait': {
      let last;
      for (const end = Date.now() + 30000; Date.now() < end; await sleep(500)) {
        last = (await list()).find((s) => s.id === id);
        // 클라우드는 자리만 잡은 것이 아니라 서버에 들어간 것까지 본다
        if (last && last.who === arg && (arg !== 'cloud' || last.state === 'ONLINE')) { console.log(`${id}: ${arg}`); return; }
      }
      console.log(`${id}: ${arg} 를 기다렸지만 ${last ? `${last.who} (${last.state})` : '목록에 없음'}`);
      process.exitCode = 1;
      break;
    }
    case 'has': {
      let entry;
      for (const end = Date.now() + 30000; Date.now() < end; await sleep(500)) {
        entry = (await hello()).sessions.map((s) => s.entry).find((e) => e.id === id);
        if (entry && entry.name === arg && (!how || (entry.joinCommands || []).join() === how)) { console.log(`${id}: ${arg} ${how || ''}`); return; }
      }
      console.log(`${id}: 기다렸지만 ${entry ? `${entry.name} [${entry.joinCommands}]` : '목록에 없음'}`);
      process.exitCode = 1;
      break;
    }
    case 'rename': await web('PUT', 'servers/' + id, { ...(await hello()).sessions.map((s) => s.entry).find((e) => e.id === id), name: arg }); break;
    case 'start': await web('POST', `servers/${id}/start`, { take: true }); break;
    case 'stop': await web('POST', `servers/${id}/stop`, {}); break;
    case 'phone2': {
      const token = saved().phone2 || await claim((await web('POST', 'link/code', {})).code, { client: 'app', device: 'Galaxy Tab' });
      fs.writeFileSync(STATE, JSON.stringify({ ...saved(), phone2: token }));
      await call('POST', `servers/${arg}/${id}`, {}, token);
      break;
    }
    case 'in': {
      let names;
      for (const end = Date.now() + 30000; Date.now() < end; await sleep(500)) {
        names = ((await hello()).sessions.find((s) => s.entry.id === id)?.phones || []).map((p) => p.label);
        if (names.length === Number(arg)) { console.log(`${id}: ${names.join(', ') || '없음'}`); return; }
      }
      console.log(`${id}: 폰 ${arg}대를 기다렸지만 [${names}]`);
      process.exitCode = 1;
      break;
    }
    case 'at': {
      const { view } = await web('POST', `servers/${id}/map`, { r: 4 });
      console.log(`${view.x} ${view.z}`);
      break;
    }
    case 'feedback': {
      let row;
      for (const end = Date.now() + 30000; Date.now() < end; await sleep(500)) {
        const f = (await web('GET', 'feedback')).items.find((x) => x.messages[0].text.startsWith(id));
        row = f ? `${f.id} ${f.kind} ${f.status} 사진 ${f.pics.length}장 글 ${f.messages.length}개 ${f.unread ? '새 답' : '본 것'} ${f.about}` : '없음';
        if (row.includes(arg || '')) { console.log(row); return; }
      }
      console.log(`기다렸지만 ${row}`);
      process.exitCode = 1;
      break;
    }
    case 'reply': {
      const op = await admin();
      const { item } = await op('GET', 'admin/feedback/' + id);
      await op('POST', 'admin/feedback/' + id, { was: item.status, status: arg, text: how });
      break;
    }
    case 'google': {
      fs.writeFileSync(GOOGLE, '');
      require('http').createServer((q, r) => {
        let body = '';
        q.on('data', (d) => { body += d; }).on('end', () => {
          const send = q.url.endsWith('messages:send') && JSON.parse(body);
          if (send && !send.validate_only) fs.appendFileSync(GOOGLE, JSON.stringify(send.message) + '\n');
          const ok = q.url === '/token' ? { access_token: 'at', expires_in: 3599 } : send && !send.validate_only && { name: 'projects/jamsu-link/messages/1' };
          r.statusCode = ok ? 200 : 404;
          r.end(JSON.stringify(ok || { error: { code: 404, status: 'NOT_FOUND' } }));
        });
      }).listen(18786, '127.0.0.1');
      await new Promise(() => {});
      break;
    }
    case 'pushed': {
      const n = saved().pushed || 0;
      for (const end = Date.now() + 1000 * (id || 20); Date.now() < end; await sleep(300)) {
        const line = fs.readFileSync(GOOGLE, 'utf8').split('\n').slice(0, -1)[n];
        if (!line) continue;
        fs.writeFileSync(STATE, JSON.stringify({ ...saved(), pushed: n + 1 }));
        console.log(JSON.parse(line).data.e);
        return;
      }
      console.log('구글에 온 것이 없음');
      process.exitCode = 1;
      break;
    }
    case 'game': await game(id, Number(arg), how !== 'quit'); break;
    default: throw new Error('모르는 명령: ' + cmd);
  }
})().then(() => process.exit(process.exitCode || 0), (e) => { console.error(String(e.message || e)); process.exit(1); });
