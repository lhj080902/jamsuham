// 가짜 모장 인증 서버 (PC 시험용 — 26.4+ 정품 서버의 로그인을 끝까지 돌려 보려고).
// 실제 바닐라 서버를 online-mode=true 로 띄우고 이 서버를 보게 한다:
//   node tools/test-server/fake-session.js <포트>
//   java -Dminecraft.api.discovery.host=http://127.0.0.1:<포트>/minecraft/client -jar server.jar nogui
// 엔진(harness)은 -Djamsuham.sessionServer=http://127.0.0.1:<포트> 로 같은 곳에 들어간다 (JAVA_OPTS).
// 받는 토큰은 "test-token" 하나뿐. 들어간(join) serverId 를 기억했다가 서버의 hasJoined 에 같은 값일 때만 프로필을 준다.
// 들어간 기록은 GET /debug/joins 로 볼 수 있다 (harness vanilla 가 26.4 의 authenticationDigest 모양을 확인).
const http = require('http');

const port = Number(process.argv[2] || 25690);
const base = `http://127.0.0.1:${port}`;
const joins = []; // { profile, serverId, at }

function discovery() {
  const uri = (u) => ({ uri: base + u });
  return {
    environment: 'jamsu-test',
    product: 'minecraft',
    discovery: {
      authentication: { endpoints: { getPublicKeys: uri('/publickeys'), loginXbox: uri('/authentication/login_with_xbox') } },
      session: {
        endpoints: {
          getProfileById: uri('/session/minecraft/profile/{profileId}'),
          verify: uri('/session/minecraft/hasJoined'),
          join: uri('/session/minecraft/join'),
        },
      },
      profiles: {
        endpoints: {
          getManyByName: uri('/profiles/minecraft'),
          getByName: uri('/users/profiles/minecraft/{name}'),
          getTexture: { validUris: [base + '/texture/{textureId}'] },
        },
      },
    },
  };
}

function send(res, code, body) {
  if (body === undefined) { res.writeHead(code); res.end(); return; }
  const text = JSON.stringify(body);
  res.writeHead(code, { 'Content-Type': 'application/json', 'Content-Length': Buffer.byteLength(text) });
  res.end(text);
}

http.createServer((req, res) => {
  const url = new URL(req.url, base);
  let body = '';
  req.on('data', (c) => { body += c; if (body.length > 65536) req.destroy(); });
  req.on('end', () => {
    console.log(`${req.method} ${url.pathname}${url.search}`);
    if (req.method === 'GET' && url.pathname === '/minecraft/client') return send(res, 200, discovery());
    if (req.method === 'GET' && url.pathname === '/publickeys') return send(res, 200, { profilePropertyKeys: [], playerCertificateKeys: [] });
    if (req.method === 'POST' && url.pathname === '/session/minecraft/join') {
      let j;
      try { j = JSON.parse(body); } catch { return send(res, 400, { error: 'bad json' }); }
      if (j.accessToken !== 'test-token') return send(res, 403, { error: 'ForbiddenOperationException', errorMessage: 'Invalid token' });
      if (!/^[0-9a-f]{32}$/.test(j.selectedProfile || '') || typeof j.serverId !== 'string') return send(res, 400, { error: 'bad request' });
      joins.push({ profile: j.selectedProfile, serverId: j.serverId, at: Date.now() });
      console.log(`JOIN ${j.selectedProfile} serverId=${j.serverId}`);
      return send(res, 204);
    }
    if (req.method === 'GET' && url.pathname === '/session/minecraft/hasJoined') {
      const name = url.searchParams.get('username');
      const serverId = url.searchParams.get('serverId');
      const hit = joins.find((x) => x.serverId === serverId && Date.now() - x.at < 30000);
      console.log(`HASJOINED ${name} serverId=${serverId} -> ${hit ? 'ok' : 'none'}`);
      if (!hit) return send(res, 204);
      return send(res, 200, { id: hit.profile, name, properties: [] });
    }
    const prof = url.pathname.match(/^\/session\/minecraft\/profile\/([0-9a-f-]{32,36})$/);
    if (req.method === 'GET' && prof) {
      const id = prof[1].replace(/-/g, '');
      const hit = joins.find((x) => x.profile === id);
      return hit ? send(res, 200, { id, name: 'Tester', properties: [] }) : send(res, 204);
    }
    if (req.method === 'GET' && url.pathname === '/debug/joins') return send(res, 200, joins);
    send(res, 404, { error: 'not found' });
  });
}).listen(port, '127.0.0.1', () => console.log(`fake session :${port}`));
