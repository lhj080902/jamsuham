// 웹 채팅 자동완성 판단(web/complete.js) 시험 — 서버·브라우저 없이 node 로 돈다.
// 실행: node tools/test-server/cloud/complete-test.mjs   (마지막 줄 RESULT complete n/n, 하나라도 실패면 종료 코드 1)
import { playerCompletion, applyCompletion } from '../../../cloud/src/main/resources/web/complete.js';

const results = [];
const same = (a, b) => JSON.stringify(a) === JSON.stringify(b);
function check(name, actual, expected) {
  const pass = same(actual, expected);
  results.push(pass);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass ? '' : `\n        기대: ${JSON.stringify(expected)}\n        실제: ${JSON.stringify(actual)}`));
}

// 일반 채팅: 마지막 단어의 앞부분이 맞는 닉네임 (대소문자 무시, 이름순)
check('chat prefix', playerCompletion('안녕 ste', ['Steve', 'Alex', 'stella'], 2), { start: 3, length: 3, matches: ['stella', 'Steve'] });
check('last word after several spaces', playerCompletion('a b ste', ['Steve'], 2), { start: 4, length: 3, matches: ['Steve'] });
check('case-insensitive', playerCompletion('STE', ['Steve'], 2)?.matches, ['Steve']);
check('no match', playerCompletion('안녕 zz', ['Steve'], 2), null);

// 최소 글자 수 (저절로 = 2, Tab = 0)
check('min length: shorter → null', playerCompletion('안녕 s', ['Steve'], 2), null);
check('min length: exactly minLen matches', playerCompletion('안녕 st', ['Steve'], 2)?.matches, ['Steve']);
check('min length 0: one letter', playerCompletion('안녕 s', ['Steve'], 0)?.matches, ['Steve']);
check('empty word with minLen 0: every name', playerCompletion('안녕 ', ['b', 'A'], 0), { start: 3, length: 0, matches: ['A', 'b'] });
check('empty word with minLen 2: null', playerCompletion('안녕 ', ['A'], 2), null);

// 적용 직후 같은 버튼이 다시 뜨지 않게: 글자까지 같은 이름은 뺀다 (대소문자만 다르면 고쳐 주는 추천으로 남김)
check('exact name excluded', playerCompletion('hi Steve', ['Steve', 'Steven'], 2)?.matches, ['Steven']);
check('only the exact name → null', playerCompletion('hi Steve', ['Steve'], 2), null);
check('case differs → still offered', playerCompletion('hi steve', ['Steve'], 2)?.matches, ['Steve']);

// 접속자 목록이 비었거나 이상한 값
check('empty names', playerCompletion('ste', [], 0), null);
check('blank, null and duplicate names', playerCompletion('ste', ['', null, 'Steve', 'Steve'], 0)?.matches, ['Steve']);

// 버튼은 20개까지 (이름순 앞에서부터)
const thirty = Array.from({ length: 30 }, (_, i) => 'p' + String(i).padStart(2, '0'));
const limited = playerCompletion('p', thirty, 0)?.matches ?? [];
check('limit 20', [limited.length, limited[0], limited[19]], [20, 'p00', 'p19']);

// 명령어 인자 자리
check('command arg', playerCompletion('/msg no', ['Notch'], 1), { start: 5, length: 2, matches: ['Notch'] });

// 바꿔 넣기 = 엔진 CommandSuggestions.apply 규칙 (범위를 글 길이 안으로 자름, 뒤에 공백 없음)
check('apply: last word', applyCompletion('안녕 ste', { start: 3, length: 3 }, 'Steve'), '안녕 Steve');
check('apply: server suggestion', applyCompletion('/s', { start: 1, length: 1 }, 'spawn'), '/spawn');
check('apply: middle keeps the rest', applyCompletion('/tell no hi', { start: 6, length: 2 }, 'Notch'), '/tell Notch hi');
check('apply: range past the end', applyCompletion('ab', { start: 9, length: 5 }, 'X'), 'abX');
check('apply: negative start', applyCompletion('ab', { start: -3, length: 1 }, 'X'), 'Xab');

const passed = results.filter(Boolean).length;
console.log(`RESULT complete ${passed}/${results.length}`);
if (passed !== results.length) process.exit(1);
