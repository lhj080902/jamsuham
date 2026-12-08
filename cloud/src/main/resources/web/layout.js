// 큰 화면(3단)과 좁은 화면(한 칸 + 위 탭)의 경계. style.css 의 @media (max-width: 760px) 와 같은 조건이어야 한다
const NARROW = '(max-width: 760px)';

/** 넓은 화면(3단)인가 */
export const isWide = () => !window.matchMedia(NARROW).matches;

/** 화면이 그 경계를 넘나들 때마다 [onModeChange] 를 부른다 (창 크기 바꾸기·태블릿 돌리기) */
export function wireLayout(onModeChange) {
  window.matchMedia(NARROW).addEventListener('change', () => onModeChange());
}
