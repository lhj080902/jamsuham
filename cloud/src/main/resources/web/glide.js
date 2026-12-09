// 지도 이어 그리기 (3.6.2): 위치 소식(움직이는 동안 0.25초마다) 사이를 곧게 이어 그려서 지도가 툭툭 끊기지 않게 한다.
// 화면·서버를 모르는 순수 계산 — 시험 tools/test-server/cloud/glide-test.mjs

/** 새 위치까지 옮겨 그리는 시간 — 소식 간격(0.25초)보다 조금 길게: 소식이 조금 늦게 와도 그림이 멈추지 않는다 (그만큼 늦게 따라감) */
export const GLIDE_MS = 300;
/** 이만큼(가로 거리, 칸) 넘게 떨어진 새 위치는 순간이동으로 보고 이어 그리지 않고 바로 옮긴다 */
export const SNAP = 16;
/** 지형 격자를 화면 밖으로 이만큼(칸) 더 받는다 — 걸어도 가장자리가 비지 않게 */
export const GRID_MARGIN = 10;

/**
 * 이어 그리기 하나. to(새 위치, 시각) → at(시각) 이 그때 보일 자리.
 * 새 위치가 오면 그때 보이던 자리에서 새 위치까지 [ms] 동안 곧게 간다 (도중에 또 오면 지금 보이는 자리에서 다시 — 튀지 않음).
 * 처음 위치·월드가 바뀜·SNAP 넘게 떨어짐은 바로 옮긴다. 위치는 { x, y, z, world }, 시각은 ms.
 */
export function glider(ms = GLIDE_MS) {
  let from = null, to = null, t0 = 0;
  const at = (now) => {
    if (!to) return null;
    const k = from ? (now - t0) / ms : 1;
    if (k >= 1) return { ...to };
    const f = Math.max(0, k);
    return { x: from.x + (to.x - from.x) * f, y: from.y + (to.y - from.y) * f, z: from.z + (to.z - from.z) * f, world: to.world };
  };
  return {
    to(p, now) {
      if (to && p.x === to.x && p.y === to.y && p.z === to.z && p.world === to.world) return;
      const cur = at(now);
      const jump = !cur || cur.world !== p.world || Math.hypot(p.x - cur.x, p.z - cur.z) > SNAP;
      from = jump ? null : cur;
      to = { x: p.x, y: p.y, z: p.z, world: p.world };
      t0 = now;
    },
    at,
    /** 아직 옮겨 그리는 중인가 (그동안만 그림 주기마다 다시 그린다) */
    busy: (now) => !!from && now - t0 < ms,
    clear() { from = to = null; },
  };
}

/** 지형 격자 { x0, z0, size, world } 의 가운데에서 p 가 몇 칸 떨어졌나 (가로·세로 중 큰 쪽). 월드가 둘 다 있고 다르면 Infinity */
export function gridDrift(p, g) {
  if (p.world && g.world && p.world !== g.world) return Infinity;
  return Math.max(Math.abs(p.x - (g.x0 + g.size / 2)), Math.abs(p.z - (g.z0 + g.size / 2)));
}
