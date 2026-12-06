// 돌아오는 방식의 마이크로소프트 로그인 시험 (Playwright). 가짜 마이크로소프트(localhost:18802)는 이 시험이 스스로 띄운다.
// 먼저 띄울 것: 클라우드 서버 — 빈 데이터 폴더에 cloud.properties =
//   port=18801 / publicUrl=http://127.0.0.1:18801 / msClientId=11111111-2222-3333-4444-555555555555 / premiumMode=open
// 실행 환경 변수 JAVA_OPTS="-Djamsu.devLogin=true -Djamsu.msAuthorizeUrl=http://localhost:18802/authorize -Djamsu.msTokenUrl=http://localhost:18802/token"
// 로 `jamsu-cloud <cloud.properties>`. 시험 MC 서버는 필요 없다 (가짜 로그인 주소와 dev: 토큰은 devLogin 일 때만 받는다).
// localhost 와 127.0.0.1 은 서로 다른 사이트라 "마이크로소프트"를 다녀오는 길이 실제처럼 사이트를 넘나드는 리디렉션이 된다 (세션 쿠키 설계 시험).
// 가짜 마이크로소프트: /authorize → redirect_uri 로 code-<다음 사람> (다음 사람이 deny 면 error=access_denied),
//   /token → PKCE(S256)를 확인하고 비밀값(client_secret)이 오면 거절, 맞으면 access_token "dev:<닉네임>".
// 실행: node web-login-test.js <스크린샷 폴더>   → 끝줄 `RESULT web-login n/n`
const { chromium } = require('playwright');
const fs = require('fs');
const http = require('http');
const crypto = require('crypto');
const path = require('path');
const S = process.argv[2];
const BASE = 'http://127.0.0.1:18801';
const MS_PORT = 18802;

/** 가짜 마이크로소프트: 다음에 "로그인할 사람"(next)과 마지막으로 받은 요청을 기억한다 */
const ms = { next: 'WebUser1', lastAuthorize: null, lastToken: null, challenges: new Map() };
const fakeMs = http.createServer((req, res) => {
  const url = new URL(req.url, 'http://localhost');
  if (req.method === 'GET' && url.pathname === '/authorize') {
    const q = Object.fromEntries(url.searchParams);
    ms.lastAuthorize = q;
    const back = new URL(q.redirect_uri);
    if (ms.next === 'deny') {
      back.searchParams.set('error', 'access_denied');
      back.searchParams.set('error_description', 'The user has denied access');
    } else {
      const code = `code-${ms.next}`;
      ms.challenges.set(code, q.code_challenge);
      back.searchParams.set('code', code);
    }
    back.searchParams.set('state', q.state);
    res.writeHead(302, { Location: back.toString() });
    res.end();
    return;
  }
  if (req.method === 'POST' && url.pathname === '/token') {
    let body = '';
    req.on('data', (c) => { body += c; });
    req.on('end', () => {
      const f = Object.fromEntries(new URLSearchParams(body));
      // verifier 는 길이만 기억한다
      ms.lastToken = { ...f, code_verifier: f.code_verifier ? `(${f.code_verifier.length} chars)` : undefined };
      const want = ms.challenges.get(f.code);
      const got = f.code_verifier ? crypto.createHash('sha256').update(f.code_verifier).digest('base64url') : null;
      res.setHeader('Content-Type', 'application/json');
      if (!want || got !== want || f.client_secret !== undefined || f.grant_type !== 'authorization_code') {
        res.writeHead(400);
        res.end(JSON.stringify({ error: 'invalid_grant', error_description: 'AADSTS70002: PKCE check failed (fake)' }));
        return;
      }
      ms.challenges.delete(f.code);
      res.end(JSON.stringify({ access_token: 'dev:' + f.code.slice(5), refresh_token: 'r1', expires_in: 3600 }));
    });
    return;
  }
  res.writeHead(404);
  res.end();
});

(async () => {
  fs.mkdirSync(S + '/shots', { recursive: true });
  await new Promise((ok) => fakeMs.listen({ port: MS_PORT, host: '::', ipv6Only: false }, ok));
  const browser = await chromium.launch();
  const results = [];
  const problems = [];
  const check = (name, pass) => { results.push([name, pass]); console.log((pass ? '  통과  ' : '  실패  ') + name); };
  const newPage = async () => {
    const ctx = await browser.newContext({ viewport: { width: 1280, height: 800 }, locale: 'ko-KR' });
    const page = await ctx.newPage();
    page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') problems.push(m.type() + ': ' + m.text()); });
    page.on('pageerror', (e) => problems.push('pageerror: ' + e.message));
    return { ctx, page };
  };
  const toastText = async (page) => {
    await page.waitForSelector('.toast', { timeout: 5000 }).catch(() => null);
    return (await page.locator('.toast').allInnerTexts()).join(' | ');
  };

  // 1. 로그인 (마이크로소프트 → 돌아옴 → 약관 동의 → 첫 화면)
  const { ctx, page } = await newPage();
  await page.goto(BASE + '/');
  await page.waitForSelector('#login:not([hidden])');
  check('로그인 화면: 마이크로소프트 버튼이 보임', await page.isVisible('#btn-ms'));
  ms.next = 'WebUser1';
  await page.click('#btn-ms');
  // 처음 로그인한 회원은 약관 동의 창부터 (만 19세 이상 → 동의합니다)
  const terms = await page.waitForSelector('.dialog input[type=radio]', { timeout: 15000 }).catch(() => null);
  if (terms) {
    await page.locator('.dialog label', { hasText: '만 19세 이상' }).click();
    await page.click('.dialog .actions .primary');
  }
  await page.waitForSelector('#main:not([hidden])', { timeout: 15000 }).catch(() => null);
  check('버튼 → 마이크로소프트 → 돌아와서 약관 동의 → 본 화면 (Strict 세션 쿠키가 meta refresh 뒤에 실림)', !!terms && await page.isVisible('#main'));
  check('주소에 # 이 남지 않음', page.url() === BASE + '/');
  const cookies = await ctx.cookies(BASE);
  const sess = cookies.find((c) => c.name === 'jamsu_session');
  check('세션 쿠키: HttpOnly·Strict, state 쿠키는 지워짐', !!sess && sess.httpOnly && sess.sameSite === 'Strict' && !cookies.some((c) => c.name === 'jamsu_oauth'));
  const last = { authorize: ms.lastAuthorize || {}, token: ms.lastToken || {} };
  check('마이크로소프트로 보낸 주소: 계정 고르기·S256·돌아올 주소', last.authorize.prompt === 'select_account' && last.authorize.code_challenge_method === 'S256' &&
    last.authorize.redirect_uri === BASE + '/api/login/callback' && last.authorize.response_mode === 'query');
  check('토큰 요청: 비밀값 없음, verifier 43자 (가짜 서버가 PKCE 를 확인함)', last.token.client_secret === undefined && last.token.code_verifier === '(43 chars)');
  const me1 = await page.evaluate(async () => (await fetch('/api/me', { headers: { 'X-Jamsu': '1' } })).json());
  check('me → WebUser1', !!me1.member && me1.member.name === 'WebUser1');
  const device = (await fetch(BASE + '/api/login/device', { method: 'POST', headers: { 'X-Jamsu': '1', 'Content-Type': 'application/json' }, body: '{}' })).status;
  check('publicUrl 이 있으면 기기 코드 로그인 404', device === 404);

  // 2. 계정 추가 → #linked → 알림 + 계정 창
  ms.next = 'WebUser2';
  await page.click('#btn-account');
  await page.waitForSelector('button.acct-add');
  await page.click('button.acct-add');
  await page.waitForSelector('#main:not([hidden])', { timeout: 15000 });
  const t2 = await toastText(page);
  await page.waitForSelector('.dialog .acct-row', { timeout: 5000 }).catch(() => null);
  const rows = await page.locator('.dialog .acct-row').count();
  check('계정 추가 → "WebUser2 계정을 연결했습니다" + 계정 창에 2개', t2.includes('WebUser2 계정을 연결했습니다') && rows === 2);
  check('계정 추가 뒤 주소에 # 이 남지 않음', page.url() === BASE + '/');
  await page.screenshot({ path: path.join(S, 'shots', 'login-linked.png') });
  await page.keyboard.press('Escape');
  await page.waitForSelector('#shade', { state: 'hidden' });

  // 3. 로그인한 채로 취소 → 알림
  ms.next = 'deny';
  await page.click('#btn-account');
  await page.waitForSelector('button.acct-add');
  await page.click('button.acct-add');
  await page.waitForSelector('#main:not([hidden])', { timeout: 15000 });
  const t3 = await toastText(page);
  check('로그인한 채로 취소 → 알림 "로그인을 취소했습니다" (본 화면 그대로)', t3.includes('로그인을 취소했습니다') && await page.isVisible('#main'));

  // 4. 계정 수 한도 → 알림에 숫자
  for (const n of ['WebUser3', 'WebUser4', 'WebUser5']) {
    ms.next = n;
    await page.goto(BASE + '/api/login/start?mode=link');
    await page.waitForSelector('#main:not([hidden])', { timeout: 15000 });
  }
  ms.next = 'WebUser6';
  await page.goto(BASE + '/api/login/start?mode=link');
  await page.waitForSelector('#main:not([hidden])', { timeout: 15000 });
  const t4 = await toastText(page);
  check('6번째 계정 → 알림 "마인크래프트 계정은 회원 한 명에 5개까지 연결할 수 있습니다"', t4.includes('마인크래프트 계정은 회원 한 명에 5개까지 연결할 수 있습니다'));
  await page.screenshot({ path: path.join(S, 'shots', 'login-limit.png') });

  // 5. 로그인하지 않은 채로 취소 → 로그인 화면 글
  const b = await newPage();
  await b.page.goto(BASE + '/');
  await b.page.waitForSelector('#login:not([hidden])');
  ms.next = 'deny';
  await b.page.click('#btn-ms');
  await b.page.waitForSelector('#login-error:not([hidden])', { timeout: 15000 }).catch(() => null);
  check('로그인 전 취소 → 로그인 화면에 "로그인을 취소했습니다"', (await b.page.textContent('#login-error')) === '로그인을 취소했습니다' && b.page.url() === BASE + '/');
  await b.page.screenshot({ path: path.join(S, 'shots', 'login-cancel.png') });

  // 6. 모르는 코드·이상한 값 → ms_error 문구, 이상한 닉네임 → 알리지 않음
  const c = await newPage();
  await c.page.goto(BASE + '/#login_error=%3Cimg%20src%3Dx%3E');
  await c.page.waitForSelector('#login-error:not([hidden])', { timeout: 10000 }).catch(() => null);
  check('모르는 코드 → "마이크로소프트 로그인에 실패했습니다…" (글자로만)', (await c.page.textContent('#login-error')) === '마이크로소프트 로그인에 실패했습니다. 잠시 뒤 다시 시도해 주세요' &&
    (await c.page.locator('#login-error img').count()) === 0);
  // 같은 문서 안의 # 이동은 다시 읽지 않으므로 다른 문서를 거친다 (실제로는 콜백 페이지에서 넘어온다)
  await page.goto('about:blank');
  await page.goto(BASE + '/#linked=%3Cb%3Ex%3C%2Fb%3E');
  await page.waitForSelector('#main:not([hidden])', { timeout: 15000 });
  await page.waitForTimeout(500);
  // 알림 칸(#toast)은 늘 있고 hidden 으로 감춘다
  check('닉네임 모양이 아닌 linked → 알림 없음, 주소 정리', !(await page.isVisible('#toast')) && page.url() === BASE + '/');

  // 7. 다른 브라우저에서 시작한 로그인의 돌아오는 주소 → state 오류
  ms.next = 'WebUser7';
  const d = await newPage();
  const resp = await d.page.request.get(BASE + '/api/login/start?mode=signin', { maxRedirects: 0 });
  const loc = resp.headers()['location'] || '';
  const state = new URL(loc).searchParams.get('state');
  const e = await newPage();
  await e.page.goto(BASE + `/api/login/callback?code=code-WebUser7&state=${encodeURIComponent(state)}`);
  await e.page.waitForSelector('#login-error:not([hidden])', { timeout: 15000 }).catch(() => null);
  check('남의 돌아오는 주소 → 로그인 화면에 state 문구', ((await e.page.textContent('#login-error')) || '').startsWith('로그인 시간이 지났거나'));

  // 로그아웃 상태의 me 401 은 원래 나는 것 (web-test.js 와 같은 거르기)
  const real = problems.filter((p) => !p.includes('401'));
  check('화면 오류·CSP 경고 없음', real.length === 0);
  if (real.length) console.log(real.join('\n'));
  await browser.close();
  fakeMs.close();
  const ok = results.filter((r) => r[1]).length;
  console.log(`RESULT web-login ${ok}/${results.length}` + (ok === results.length ? '' : ' 실패: ' + results.filter((r) => !r[1]).map((r) => r[0]).join(', ')));
  process.exit(ok === results.length ? 0 : 1);
})().catch((err) => { console.error(err); process.exit(2); });
