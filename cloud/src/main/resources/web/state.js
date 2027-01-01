// 화면 전체가 같이 보는 상태 (객체 하나를 모두가 고친다 — 새로 바꿔 끼우지 않는다).
export const state = {
  account: null,
  license: null, // 이용 가능 여부 { active, source, until, forever, sessions, reason } (me.license · 실시간 license 소식)
  admin: false, // 운영 화면을 쓸 수 있는가 (me.member.admin — 주인이거나 관리자)
  owner: false, // 주인인가 (me.member.owner — 판매 설정과 관리자 탭)
  adminOpen: false, // 운영 화면이 열려 있는가
  needsLicense: false, // 이용 기간이 없어 이용권 화면이 서버 화면을 가리는가 (운영자는 아님)
  memberId: null, // 이 회원의 번호 (me.member.id)
  feedbackOpen: false, // 건의·문의 화면이 열려 있는가
  feedbackUnread: 0, // 건의·문의의 새 답 수 (hello · 실시간 feedback 소식)
  site: null, // 서버의 판매 설정 { plans, business, notice, servers } (GET site, 로그인 없이)
  accounts: [], // 회원의 마인크래프트 계정들 { uuid, name, dev, needsLogin }
  limits: { sessions: 1, servers: 20 },
  sessions: new Map(), // sid → { entry, account, status, players, vitals, menu, death, traffic, lines: [], lastSeq, history: [] }
  presence: [],
  blocks: [], // 차단한 사용자 [{ name, uuid }] — 회원 단위 (hello · 실시간 blocks 소식 · 차단/해제의 답)
  selected: null,
  fresh: false, // 로그인하고 첫 서버 목록을 기다리는 중 (받으면 session.js 가 보던 서버를 연다)
  version: null, // 이 화면을 받은 서버 버전 (GET info)
  clockAhead: 0, // 서버 시계가 이 컴퓨터의 시계보다 앞선 ms (hello 의 serverTime) — 연결 코드의 남은 시간
  tab: 'chat', // 좁은 화면의 위 탭 (chat·players·inv·move·status)
  sideTab: 'players', // 4칸의 접속자·인벤토리 칸 탭 (players·inv)
  lowTab: 'status', // 3단의 지도 아래 탭 (status·players·inv)
  dev: false,
  loginMode: null, // 서버 info 의 loginMode ('redirect' = 돌아오는 방식: 로그인 버튼과 계정 창의 [계정 추가] / 'device' = 기기 코드 / 'none')
};

/** 클라우드에서 들어갈 수 있는 서버들 ("dose.kr" — 다른 서버를 켜면 서버가 거절한다). 모두 되면 '' (3.11.1) */
export const onlyServers = () => ((state.site && state.site.servers) || []).join(', ');
export const ACTIVE = new Set(['PREPARING', 'CONNECTING', 'ONLINE', 'WAITING_RECONNECT']);
export const isActive = (s) => !!s && ACTIVE.has(s.status.state);
/** 이 회원의 계정 하나 (없거나 이 회원 것이 아니면 null = "계정 연결 필요") */
export const accountOf = (uuid) => (uuid && state.accounts.find((a) => a.uuid === uuid)) || null;
export const addressKey = (a) => {
  let k = (a || '').trim().toLowerCase();
  if (k.endsWith(':25565')) k = k.slice(0, -6);
  return k.replace(/\.$/, '');
};
