// 패치노트 창 (3.8.0). 위 줄의 📜 = 지금까지의 모든 버전. 새 버전이 되고 처음 열면 그동안 바뀐 것만 한 번 저절로 띄운다.
import { el, t, dialog, actions } from './ui.js';
import { NOTES, unseen } from './patchnotes.js';
import { current, change } from './settings.js';

const GROUPS = [['add', '새로 생김', 'New'], ['better', '좋아짐', 'Improved'], ['fix', '고침', 'Fixed']];

/** 📜: 모든 버전 */
export const notesDialog = () => open(NOTES);

/**
 * 본 화면을 열 때 부른다: 못 본 버전이 있으면 팝업으로. 띄우는 순간 본 것으로 적는다 — 어떻게 닫아도(단추·바깥·Esc·창을 꺼도) 다시 뜨지 않게.
 * 처음 온 사람은 띄우지 않고 적기만 한다 (다음 버전부터는 그 뒤에 나온 것이 모두 뜨게). [joinedAt] = 가입한 때
 */
export function showNewNotes(joinedAt) {
  const seen = current().seenNotes;
  const fresh = unseen(NOTES, seen, joinedAt);
  if (seen && !fresh.length) return;
  change({ seenNotes: NOTES[0].v });
  if (fresh.length) open(fresh, t(`v${NOTES[0].v} 으로 업데이트됐습니다`, `Updated to v${NOTES[0].v}`));
}

/** [updated] = 팝업일 때 제목 아래의 말 */
function open(notes, updated) {
  dialog((d, close) => {
    const box = el('div', 'notes-box');
    box.append(el('h2', null, t('패치노트', 'Patch notes')));
    if (updated) box.append(el('p', 'notes-sub', updated));
    const list = el('div', 'notes');
    for (const n of notes) {
      const head = el('h3', null, 'v' + n.v);
      head.append(el('span', null, ' · ' + n.d));
      list.append(head);
      for (const [key, ko, en] of GROUPS) {
        if (!n[key]) continue;
        const ul = el('ul');
        for (const line of n[key]) ul.append(el('li', null, t(...line)));
        list.append(el('div', 'notes-group ' + key, t(ko, en)), ul);
      }
      for (const h of n.how || []) {
        const ol = el('ol');
        for (const step of h.steps) ol.append(el('li', null, t(...step)));
        list.append(el('div', 'notes-group how', t(...h.t)), ol);
      }
    }
    box.append(list);
    actions(box, ...(updated ? [[t('지난 패치노트', 'Earlier notes'), 'ghost', notesDialog]] : []), [t('닫기', 'Close'), 'primary', close]);
    d.append(box);
  });
}
