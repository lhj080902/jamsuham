// 누르면 그 자리에서 펼쳐지는 줄 (3.9.0 — 인벤토리·접속자). 한 번에 하나만 펼치고, 소식이 와서 다시 그려도 같은 줄이면 펼친 채로 둔다.
import { el } from './ui.js';

export function folds() {
  let open = null; // 펼친 줄의 열쇠
  let drawn = false; // 마지막 그림에 그 줄이 있었나
  let shut = null; // 그 줄을 접는 함수
  return {
    /** 다시 그리기 전에. 펼친 줄이 앞의 그림에 없었으면(그 칸의 아이템이 바뀌었거나 다른 서버) 접은 것으로 친다 */
    fresh() {
      if (!drawn) open = null;
      drawn = false;
      shut = null;
    },
    /** 줄 하나. [head] = 줄에 보이는 것들, [body] = 펼쳤을 때의 내용을 만드는 함수 (null 이면 누를 수 없는 줄) */
    row(key, cls, head, body) {
      const row = el('div', 'fold ' + cls);
      const h = el(body ? 'button' : 'div', 'ghost fold-head');
      h.append(...head);
      row.append(h);
      if (!body) return row;
      h.type = 'button';
      const chev = el('span', 'chev');
      h.append(chev);
      let box = null;
      const show = (on) => {
        row.classList.toggle('open', on);
        h.setAttribute('aria-expanded', String(on));
        chev.textContent = on ? '▲' : '▼';
        if (box) { box.remove(); box = null; }
        if (on) { box = el('div', 'fold-body'); box.append(...body()); row.append(box); }
      };
      const close = () => { open = null; shut = null; show(false); };
      h.onclick = () => {
        const mine = open === key;
        if (shut) shut();
        if (mine) return;
        open = key;
        drawn = true;
        shut = close;
        show(true);
        box.classList.add('in'); // 사람이 펼쳤을 때만 움직인다 (다시 그릴 때는 바로)
        row.scrollIntoView({ block: 'nearest' }); // 맨 아래 줄을 펼쳐도 내용이 보이게
      };
      if (open === key) { drawn = true; shut = close; show(true); } else show(false);
      return row;
    },
  };
}
