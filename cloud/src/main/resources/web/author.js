// 채팅 줄을 누가 썼는지 글자만 보고 짐작한다 (차단·신고용) — 엔진 core/text/ChatAuthor.kt 를 그대로 옮겼다.
// 규칙을 바꾸면 Kotlin·JS 를 같이 고치고 같은 예시로 시험한다 (harness blockmatch · tools/test-server/cloud/author-test.mjs).
// 엔진과 다른 것 하나: 줄 앞 AUTHOR_SCAN 자만 본다 — 클라우드 서버(Sessions.AUTHOR_SCAN)가 거르는 기준과 같게, 아주 긴 줄도 가볍게.
//
// "쓴 사람 자리" = 처음 나오는 구분 글자 앞까지. 구분 글자가 없으면(접속 알림 등) 앞 64자.
// 대괄호·소괄호 안의 구분 글자(`[Lv: 12]`)와 줄 맨 앞의 꾸밈 글자(`» 이름: 말`)는 구분 글자로 치지 않는다.
// 그 자리에 닉네임이 낱말로 들어 있으면 그 사람의 줄로 본다. 남이 그 이름을 말한 줄(`관리자: Steve 는 …`)은 해당하지 않는다.

const SEPARATORS = ['> ', ': ', '» ', ' -> ', ' ▶ ', ' ➤ ', ' ➜ ', ' ▸ '];
const AREA_WITHOUT_SEPARATOR = 64;
/** 이보다 긴 괄호 묶음은 칭호가 아니라고 보고 건너뛰지 않는다 (짝이 안 맞는 `[` 하나가 줄 전체를 삼키지 않게) */
const MAX_BRACKET = 32;
/** 쓴 사람을 찾는 줄 앞 글자 수 (서버 Sessions.AUTHOR_SCAN 과 같아야 한다) */
const AUTHOR_SCAN = 256;

/** 줄에서 쓴 사람이 적히는 앞부분 */
export function area(line) {
  const plain = line.slice(0, AUTHOR_SCAN);
  const skip = insideBrackets(plain);
  let end = -1;
  for (const s of SEPARATORS) {
    let i = plain.indexOf(s);
    // 괄호 안에 있거나, 앞에 아무 글자도 없는(줄 맨 앞 꾸밈) 것은 넘어간다
    while (i >= 0 && (skip[i] || isBlank(plain.slice(0, i)))) i = plain.indexOf(s, i + 1);
    if (i >= 0 && (end < 0 || i < end)) end = i;
  }
  return end >= 0 ? plain.slice(0, end) : plain.slice(0, AREA_WITHOUT_SEPARATOR);
}

/** 글자마다, 닫힌 대괄호·소괄호 묶음 안에 있는지 */
function insideBrackets(plain) {
  const inside = new Uint8Array(plain.length);
  let i = 0;
  while (i < plain.length) {
    const c = plain[i];
    const close = c === '[' ? ']' : c === '(' ? ')' : null;
    const end = close ? plain.indexOf(close, i + 1) : -1;
    if (end > i && end - i <= MAX_BRACKET) {
      inside.fill(1, i, end + 1);
      i = end + 1;
    } else i++;
  }
  return inside;
}

/** plain 줄이 name 이 쓴 것으로 보이는지 (대소문자 무시, 다른 이름의 일부면 아님) */
export function isFrom(plain, name) {
  const wanted = String(name || '').trim();
  if (!wanted) return false;
  const where = area(String(plain || ''));
  // 한글 같은 글자로 시작하는 닉네임은 앞에 다른 글자가 붙어 있으면 다른 이름으로 본다 (`철수` 와 `김철수`).
  // 뒤에는 `님`·`의` 같은 말이 붙을 수 있어서 영문·숫자·밑줄만 가린다
  const strictBefore = !isNameChar(wanted[0]);
  let from = 0;
  for (;;) {
    const i = indexOfIgnoreCase(where, wanted, from);
    if (i < 0) return false;
    const before = i === 0 ? ' ' : where[i - 1];
    const after = i + wanted.length >= where.length ? ' ' : where[i + wanted.length];
    const joinedBefore = isNameChar(before) || (strictBefore && LETTER_OR_DIGIT.test(before));
    if (!joinedBefore && !isNameChar(after)) return true;
    from = i + 1;
  }
}

/** candidates 가운데 이 줄을 쓴 것으로 보이는 이름들 */
export const namesIn = (plain, candidates) => candidates.filter((n) => isFrom(plain, n));

/** 마인크래프트 닉네임에 쓰는 글자 (영문·숫자·밑줄) */
const isNameChar = (c) => (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c === '_';
/** Kotlin Char.isLetterOrDigit 과 같은 범위 (글자 하나 = UTF-16 단위 하나) */
const LETTER_OR_DIGIT = /^[\p{L}\p{Nd}]$/u;
/** Kotlin String.isBlank: 비었거나 빈칸 글자만 */
const isBlank = (s) => /^\s*$/u.test(s);
const sameChar = (a, b) => a === b || a.toUpperCase() === b.toUpperCase() || a.toLowerCase() === b.toLowerCase();

/** 대소문자 무시 indexOf — 글자마다 비교해서 자리가 원래 글과 같다 (통째로 소문자로 바꾸면 길이가 바뀌는 글자가 있다) */
function indexOfIgnoreCase(hay, needle, from) {
  for (let i = Math.max(0, from); i + needle.length <= hay.length; i++) {
    let k = 0;
    while (k < needle.length && sameChar(hay[i + k], needle[k])) k++;
    if (k === needle.length) return i;
  }
  return -1;
}
