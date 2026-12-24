// 웹 패치노트(web/patchnotes.js) 시험 — 서버·브라우저 없이 node 로 돈다. cloud.yml 이 릴리스하기 전에 돌린다 (지금 버전의 글이 없으면 릴리스하지 않는다).
// 실행: node tools/test-server/cloud/notes-test.mjs   (마지막 줄 RESULT notes n/n, 하나라도 실패면 종료 코드 1)
import { readFileSync } from 'node:fs';
import { NOTES, compareVersions, unseen } from '../../../cloud/src/main/resources/web/patchnotes.js';

const results = [];
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
function check(name, actual, expected) {
  const pass = same(actual, expected);
  results.push(pass);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass ? '' : `\n        기대: ${JSON.stringify(expected)}\n        실제: ${JSON.stringify(actual)}`));
}

// ---- 실제 글
const version = /^jamsucloud\.version=(.+)$/m.exec(readFileSync(new URL('../../../cloud/version.properties', import.meta.url), 'utf8'))[1].trim();
check('맨 위 글이 지금 버전의 것 (버전을 올리면 글도 적어야 한다)', NOTES[0].v, version);
check('버전은 주.부.수, 날짜는 있는 날', NOTES.filter((n) => !/^\d+\.\d+\.\d+$/.test(n.v) || !/^\d{4}-\d\d-\d\d$/.test(n.d) || new Date(n.d + 'T00:00:00Z').toISOString().slice(0, 10) !== n.d), []);
check('최신이 위 (버전은 내려가고 날짜는 거꾸로 가지 않음)', NOTES.filter((n, i) => i > 0 && (compareVersions(NOTES[i - 1].v, n.v) <= 0 || NOTES[i - 1].d < n.d)).map((n) => n.v), []);
check('아는 칸만 (오타로 사라지는 글이 없게)', NOTES.flatMap((n) => Object.keys(n)).filter((k) => !['v', 'd', 'add', 'better', 'fix', 'how'].includes(k)), []);
const how = NOTES.flatMap((n) => (n.how || []).map((h) => [n.v, h]));
check('쓰는 법마다 제목과 한 줄 이상', how.filter(([, h]) => Object.keys(h).sort().join() !== 'steps,t' || !h.steps.length), []);
const lines = [...NOTES.flatMap((n) => ['add', 'better', 'fix'].flatMap((g) => (n[g] || []).map((l) => [n.v, l]))), ...how.flatMap(([v, h]) => [h.t, ...h.steps].map((l) => [v, l]))];
check('버전마다 글이 한 줄은 있음', NOTES.filter((n) => !lines.some(([v]) => v === n.v)).map((n) => n.v), []);
const hangul = /[가-힣]/;
check('줄마다 한국어와 영어', lines.filter(([, l]) => !Array.isArray(l) || l.length !== 2 || !hangul.test(l[0]) || !l[1] || hangul.test(l[1])), []);
check('운영자에게만 쓸 말이 없음', lines.filter(([, l]) => /cloud\.properties|update\.sh|worker|접속용 서버|Cloudflare|cloud-\d/i.test(l.join(' '))), []);

// ---- 버전 견주기
check('견주기: 글자가 아니라 수로', [compareVersions('3.10.0', '3.9.9') > 0, compareVersions('3.8.0', '3.8.0'), compareVersions('3.7.2', '3.8.0') < 0], [true, 0, true]);

// ---- 팝업에 띄울 것
const N = [{ v: '3.10.0', d: '2026-12-20' }, { v: '3.9.1', d: '2026-12-15' }, { v: '3.9.0', d: '2026-12-13' }];
const show = (seen, joined) => unseen(N, seen, joined).map((n) => n.v);
const kst = (s) => Date.parse(s + '+09:00');
const old = kst('2026-12-01T12:00:00');
check('본 적이 없으면 맨 위 하나만', show(null, old), ['3.10.0']);
check('마지막으로 본 것 뒤의 것 모두 (최신이 위)', show('3.9.0', old), ['3.10.0', '3.9.1']);
check('맨 위까지 봤으면 없음', show('3.10.0', old), []);
check('글에 없는 버전을 봤어도 그 뒤의 것', show('3.9.5', old), ['3.10.0']);
check('서버를 예전 버전으로 되돌렸으면 없음', show('3.11.0', old), []);
check('그 버전이 나온 날(한국 시각) 가입한 사람에게는 없음', show(null, kst('2026-12-20T00:00:00')), []);
check('그 뒤에 가입한 사람도 없음', show(null, kst('2026-12-25T00:00:00')), []);
check('전날 가입한 사람에게는 뜸', show(null, kst('2026-12-19T23:59:59')), ['3.10.0']);
check('본 적이 있으면 가입한 때와 상관없음', show('3.9.1', kst('2026-12-25T00:00:00')), ['3.10.0']);
check('가입한 때를 모르면 예전부터 쓰던 사람으로', show(null, undefined), ['3.10.0']);
check('글이 하나도 없으면 없음', unseen([], null, old), []);

const ok = results.filter(Boolean).length;
console.log(`RESULT notes ${ok}/${results.length}`);
process.exit(ok === results.length ? 0 : 1);
