// 화면 전체가 같이 보는 상태 (객체 하나를 모두가 고친다 — 새로 바꿔 끼우지 않는다).
export const state = {
  account: null,
  limits: { sessions: 1, servers: 20 },
  sessions: new Map(), // sid → { entry, status, players, vitals, menu, death, traffic, lines: [], lastSeq, history: [] }
  presence: [],
  selected: null,
  tab: 'chat',
  dev: false,
};

export const ACTIVE = new Set(['PREPARING', 'CONNECTING', 'ONLINE', 'WAITING_RECONNECT']);
export const isActive = (s) => !!s && ACTIVE.has(s.status.state);
export const addressKey = (a) => {
  let k = (a || '').trim().toLowerCase();
  if (k.endsWith(':25565')) k = k.slice(0, -6);
  return k.replace(/\.$/, '');
};
