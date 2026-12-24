// 따라가기 (3.7.0): 노트북이 0.1~0.2초마다 알려 오는 자리를 조금 뒤에서 이어 그려 걷는 것처럼 보이게 한다.
// 다른 플레이어는 늘, 나는 이 화면이 걷고 있지 않을 때(steer.js 의 view 가 null) 쓴다.
// 화면·서버를 모르는 순수 계산 — 시험 tools/test-server/cloud/follow-test.mjs. 시각은 모두 ms
// 앱의 같은 계산은 core 의 cloud/Follow.kt — 고치면 둘 다 (다르면 harness pilot 이 잡는다)

/** 지형 격자를 화면 밖으로 이만큼(칸) 더 받는다 — 걸어도 가장자리가 비지 않게 */
export const GRID_MARGIN = 10;
/** 이만큼(칸) 넘게 떨어진 새 자리는 순간이동으로 보고 바로 옮긴다 */
export const SNAP = 8;
/** 노트북의 시계가 이만큼 넘게 어긋나면 다른 컴퓨터가 맡은 것이다 (시계가 처음부터 다시 센다) */
export const NEW_CLOCK = 5000;

/** 지형 격자 { x0, z0, size, world } 의 가운데에서 p 가 몇 칸 떨어졌나 (가로·세로 중 큰 쪽). 월드가 둘 다 있고 다르면 Infinity */
export function gridDrift(p, g) {
  if (p.world && g.world && p.world !== g.world) return Infinity;
  return Math.max(Math.abs(p.x - (g.x0 + g.size / 2)), Math.abs(p.z - (g.z0 + g.size / 2)));
}

/** 노트북 시계의 지금 값. 소식마다 걸린 시간이 달라서, 최근 30개 가운데 가장 빨리 온 것을 기준으로 한다 */
export function serverClock() {
  let late = []; // 받은 때 − 노트북이 적은 때
  return {
    seen(t, now) {
      const d = now - t;
      if (late.length && d > Math.min(...late) + NEW_CLOCK) late = [];
      late.push(d);
      if (late.length > 30) late.shift();
    },
    at: (now) => (late.length ? now - Math.min(...late) : null),
  };
}

/**
 * 한 명의 자리를 [delay] ms 뒤에서 이어 그린다. 소식은 달라졌을 때만 오므로, 한참 만에 온 자리는
 * 그 [hold] ms 전까지 앞 자리에 있던 것으로 본다 (안 그러면 가만히 있던 시간 내내 천천히 미끄러진다).
 * 노트북의 차례 하나(0.1초)쯤 늦은 것은 걷던 중으로 본다 (서 있던 것으로 보면 걷는 사람이 멈췄다 뛴다).
 */
export function track(delay, hold) {
  let pts = [];
  const last = () => pts[pts.length - 1];
  return {
    push(t, p) {
      const prev = last();
      if (prev && t < prev.t - NEW_CLOCK) pts = [];
      else if (prev && (t <= prev.t || (p.x === prev.x && p.z === prev.z && p.y === prev.y))) return; // 옛 소식, 서 있는 동안 되풀이되는 자리
      const q = { t, x: p.x, z: p.z };
      if (p.y !== undefined) q.y = p.y;
      if (pts.length && Math.hypot(q.x - prev.x, q.z - prev.z) > SNAP) pts = [];
      else if (pts.length && t - prev.t > hold + 150) pts.push({ ...prev, t: t - hold });
      pts.push(q);
      // 이어 그리는 데 쓰지 않는 앞 자리는 버린다
      while (pts.length > 2 && pts[1].t < t - delay - 1000) pts.shift();
    },
    at(serverNow) {
      if (!pts.length) return null;
      const want = serverNow - delay;
      let i = pts.length - 1;
      while (i > 0 && pts[i].t > want) i--;
      const a = pts[i], b = pts[i + 1];
      const k = b && want > a.t ? (want - a.t) / (b.t - a.t) : 0;
      const mid = (v) => (k ? a[v] + (b[v] - a[v]) * k : a[v]);
      const out = { x: mid('x'), z: mid('z') };
      if (a.y !== undefined) out.y = mid('y');
      return out;
    },
    /** 아직 옮겨 그리는 중인가 */
    busy: (serverNow) => pts.length > 1 && serverNow - delay < last().t,
    clear() { pts = []; },
  };
}

/** 화살표를 [cur] 에서 [to] 로(도) [dt] ms 만큼 돌린다: 가까운 쪽으로, 약 0.1초. 0~360 밖의 값도 그대로 쓴다 (한 바퀴 도는 것을 막으려고) */
export function turn(cur, to, dt) {
  const d = (((to - cur) % 360) + 540) % 360 - 180;
  return Math.abs(d) < 0.5 ? cur + d : cur + d * (1 - Math.exp(-dt / 30));
}
