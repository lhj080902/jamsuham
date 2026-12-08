// 채팅 줄을 쓴 사람 짐작(web/author.js) 시험 — 서버·브라우저 없이 node 로 돈다. 엔진 ChatAuthor 와 같은 규칙이라
// harness blockmatch 의 예시를 그대로 옮겼다 (규칙을 바꾸면 Kotlin·JS 를 같이 고치고 두 시험을 같이 돌린다).
// 실행: node tools/test-server/cloud/author-test.mjs   (마지막 줄 RESULT author n/n, 하나라도 실패면 종료 코드 1)
import { area, isFrom, namesIn } from '../../../cloud/src/main/resources/web/author.js';

const results = [];
function check(name, pass, detail) {
  results.push(!!pass);
  console.log((pass ? '  통과  ' : '  실패  ') + name + (pass || !detail ? '' : '\n        ' + detail));
}

const cases = [
  ['<Steve> 안녕', 'Steve', true],
  ['[VIP] Steve: 안녕', 'steve', true], // 대소문자 무시
  ['Steve -> 나: 안녕', 'Steve', true], // 귓속말
  ['Steve 님이 접속했습니다', 'Steve', true], // 구분 글자가 없는 줄
  ['[공지] 관리자: Steve 는 정지되었습니다', 'Steve', false], // 남이 그 이름을 말한 줄
  ['<Steve_2> 안녕', 'Steve', false], // 다른 이름의 일부
  ['<Coral_Min> 오늘 저녁 낚시 대회 몇 시예요?', 'Min', false],
  ['<철수> 안녕', '철수', true], // 한글 닉네임
  ['[안내] 잠수 보상은 30분마다 지급됩니다.', '잠수', true], // 닉네임이 흔한 낱말이면 그 낱말이 앞쪽에 든 줄도 숨는다 (알고 둔 한계)
  ['', 'Steve', false],
  ['<Steve> 안녕', '', false], // 빈 이름은 아무 줄도 가리지 않는다
  ['<Steve> 안녕', ' ', false],
  ['Alex » Steve 어디야', 'Steve', false], // » 뒤는 내용
  ['[길드] Steve ▶ 모여라', 'Steve', true],
  ['a'.repeat(70) + ' Steve', 'Steve', false], // 구분 글자가 없으면 앞 64자까지만 본다
  ['[Lv: 12] Steve: hi', 'Steve', true], // 괄호 안의 구분 글자는 세지 않는다
  ['(Lv: 3) [VIP] Steve: hi', 'Steve', true],
  ['[공지: 필독] 관리자: Steve 는 정지되었습니다', 'Steve', false], // 괄호를 건너뛰어도 남이 말한 줄은 그대로
  ['Alex ➤ Steve 어디야?', 'Steve', false], // 다른 화살표 구분 글자
  ['Alex» Steve 어디야', 'Steve', false], // 앞에 빈칸이 없는 »
  ['» Steve: hi', 'Steve', true], // 줄 맨 앞의 꾸밈 글자는 구분 글자로 치지 않는다
  ['<김철수> 안녕', '철수', false], // 한글 닉네임도 다른 이름의 뒷부분이면 아니다
  ['철수님의 귓속말: 안녕', '철수', true], // 한글 닉네임 뒤에 붙는 말(님·의)은 괜찮다
  ['Guild > Steve: hi', 'Steve', false], // 알고 둔 한계: 채널 이름 뒤에 구분 글자가 또 오는 모양은 쓴 사람을 못 찾는다
];
for (const [line, name, expected] of cases) {
  const got = isFrom(line, name);
  check(`'${line.length > 40 ? line.slice(0, 40) + '…' : line}' / '${name}' → ${expected}`, got === expected, `실제 ${got}, 자리='${area(line)}'`);
}
const names = namesIn('[텔레포트] Coral_Min 님이 같이 가자고 요청했습니다', ['Coral_Min', 'Sea_Otter']);
check('namesIn: 쓴 사람만', JSON.stringify(names) === JSON.stringify(['Coral_Min']), JSON.stringify(names));
const none = namesIn('<Haneul_Fish> 다들 안녕하세요', ['Coral_Min', '', 'Sea_Otter']);
check('namesIn: 없으면 빈 목록 (빈 이름 포함)', Array.isArray(none) && none.length === 0, JSON.stringify(none));

// 검토 C1 (3.3.0): 서버와 같이 앞 256자만 본다 — 아주 긴 줄도 빨리, 쓴 사람 자리가 256자 밖이면 아님
check('쓴 사람 자리가 앞 256자 밖이면 아님', isFrom('x'.repeat(300) + ' Steve: hi', 'Steve') === false);
check('본문이 아주 길어도 앞의 쓴 사람은 찾음', isFrom('<Steve> ' + '가'.repeat(59000), 'Steve') === true);
{
  const t0 = performance.now();
  for (let i = 0; i < 5; i++) isFrom('['.repeat(59990) + ': x', 'Steve');
  const ms = Math.round(performance.now() - t0);
  check(`짝이 안 맞는 '[' 6만 자 줄 5번이 50ms 안에 (${ms}ms)`, ms < 50);
}

const passed = results.filter(Boolean).length;
console.log(`RESULT author ${passed}/${results.length}`);
if (passed !== results.length) process.exit(1);
