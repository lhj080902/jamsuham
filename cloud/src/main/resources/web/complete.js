// 채팅 입력의 자동완성 판단 (화면과 상관없는 부분 — node 로 시험: tools/test-server/cloud/complete-test.mjs).

/** 한 번에 보여 주는 추천 버튼 수 */
export const MAX_CHIPS = 20;

/**
 * 마지막 단어(마지막 공백 뒤)를 접속자 닉네임과 맞춘다 — 게임의 Tab 자동완성처럼 대소문자를 가리지 않는 앞부분 일치.
 * 단어가 [minLen] 글자보다 짧거나 맞는 이름이 없으면 null. 단어와 글자까지 같은 이름은 뺀다(적용한 뒤 같은 버튼이 다시 뜨지 않게).
 */
export function playerCompletion(text, names, minLen) {
  const start = text.lastIndexOf(' ') + 1;
  const word = text.slice(start);
  if (word.length < minLen) return null;
  const lower = word.toLowerCase();
  const matches = [...new Set((names || []).filter((n) => typeof n === 'string' && n && n !== word && n.toLowerCase().startsWith(lower)))]
    .sort((a, b) => a.localeCompare(b, undefined, { sensitivity: 'base' }))
    .slice(0, MAX_CHIPS);
  return matches.length ? { start, length: word.length, matches } : null;
}

/** [r] 의 범위(start, length)를 [match] 로 바꾼다 — 엔진 CommandSuggestions.apply 와 같은 규칙(범위는 글 길이 안으로 자름) */
export function applyCompletion(text, r, match) {
  const s = Math.min(Math.max(r.start, 0), text.length);
  const e = Math.min(Math.max(r.start + r.length, s), text.length);
  return text.slice(0, s) + match + text.slice(e);
}
