// 걷기 계산 (3.7.0): 누르는 즉시 화면이 혼자 걷기 위해 엔진의 한 틱을 그대로 옮긴 것.
// 원본은 core 의 world/Body.kt(움직임)·Terrain.kt(충돌) — 이름·순서·식을 바꾸지 말 것. 한 자리라도 다르면 노트북과 자리가 어긋난다.
// 같은 계산인지는 릴리스 때마다 본다: harness walktrace <파일> → node tools/test-server/cloud/walk-test.mjs <파일>

// Body.kt
const GROUND_ACCEL = 0.098, AIR_ACCEL = 0.0196;
const GROUND_FRICTION = 0.546, AIR_FRICTION = 0.91;
const GRAVITY = 0.08, JUMP = 0.42;
const MIN_SPEED = 0.003;
const STEP = 0.6;
const SNEAK_HEIGHT = 1.5, SNEAK_SPEED = 0.3;
const MAX_SLIDE = 0.25, MAX_RISE = 0.5;
// World.kt·Terrain.kt
const HALF = 0.3, HEIGHT = 1.8, EPS = 1e-4;
const ABOVE_CELL = 0.5, BELOW_CELL = 0.25;
// NearShapes.kt: 꽉 찬 칸 = 안 받은 청크 (stateAt 이 음수인 곳)
const UNKNOWN = 1;

/** 서버가 준 발 둘레 충돌 모양 {k, x0, y0, z0, sx, sy, sz, minY, shapes, cells(base64)} → 계산용 자료. 모양이 틀리면 null */
export function region(near) {
  try {
    const { k, x0, y0, z0, sx, sy, sz, minY } = near;
    if (![x0, y0, z0, sx, sy, sz, minY].every(Number.isInteger)) return null;
    const raw = atob(near.cells);
    if (raw.length !== sx * sy * sz) return null;
    const shapes = near.shapes.map((s) => Float64Array.from(s, (v) => v / 32));
    if (shapes.some((s) => s.length % 6 !== 0 || !s.every(Number.isFinite))) return null;
    const cells = new Uint8Array(raw.length);
    for (let i = 0; i < raw.length; i++) {
      cells[i] = raw.charCodeAt(i);
      if (cells[i] >= shapes.length) return null;
    }
    return { k, x0, y0, z0, sx, sy, sz, minY, shapes, cells };
  } catch {
    return null;
  }
}

/** 이 자리에서 한 틱을 계산해도 되는지: 옆 5칸·아래 6칸·위 4칸까지 구역 안 */
export function covers(r, b) {
  const x = Math.floor(b.x) - r.x0, y = Math.floor(b.y) - r.y0, z = Math.floor(b.z) - r.z0;
  return x >= 5 && x + 5 < r.sx && z >= 5 && z + 5 < r.sz && y >= 6 && y + 4 < r.sy;
}

/** 걷기 계산에 쓰는 몸 (새 객체) */
export function bodyFrom(me) {
  return { x: me.x, y: me.y, z: me.z, vx: me.vx, vy: me.vy, vz: me.vz, ground: me.ground, sneak: me.sneak };
}

/** 한 틱. f = [동, 남, 비트(1 점프, 2 웅크리기)] 는 -100~100 정수. b 를 고친다 (Body.wantSneak → Body.advance) */
export function step(b, f, r) {
  const ax = f[0] / 100, az = f[1] / 100;
  const jump = (f[2] & 1) !== 0, sneak = (f[2] & 2) !== 0;
  const loaded = cellAt(r, Math.floor(b.x), Math.floor(b.y), Math.floor(b.z)) !== UNKNOWN;
  if (sneak !== b.sneak && (sneak || !loaded || !collides(r, b.x, b.y, b.z, HEIGHT))) b.sneak = sneak;
  const active = !b.ground || b.vx !== 0 || b.vz !== 0 || b.vy > 0;
  if (!loaded || (ax === 0 && az === 0 && !jump && !active)) {
    b.vx = b.vy = b.vz = 0;
    return;
  }
  tick(b, ax, az, jump, r);
}

/** Body.tick */
function tick(b, ax, az, jump, r) {
  const height = b.sneak ? SNEAK_HEIGHT : HEIGHT;
  const grounded = b.ground;
  const len = Math.sqrt(ax * ax + az * az);
  if (len > 0) {
    const accel = (grounded ? GROUND_ACCEL : AIR_ACCEL) * (b.sneak ? SNEAK_SPEED : 1);
    b.vx += ax / len * accel;
    b.vz += az / len * accel;
  }
  if (jump && b.ground) {
    b.vy = JUMP;
    b.ground = false;
  }

  const once = { stepped: false };
  if (!slide(b, r, b.vx, true, grounded, height, once)) b.vx = 0;
  if (!slide(b, r, b.vz, false, grounded, height, once)) b.vz = 0;

  if (b.vy > 0) {
    const steps = Math.ceil(b.vy / MAX_RISE);
    const part = b.vy / steps;
    for (let i = 0; i < steps; i++) {
      if (collides(r, b.x, b.y + part, b.z, height)) {
        let lo = 0, hi = part;
        for (let n = 0; n < 10; n++) {
          const mid = (lo + hi) / 2;
          if (collides(r, b.x, b.y + mid, b.z, height)) hi = mid; else lo = mid;
        }
        b.y += lo;
        b.vy = 0;
        break;
      }
      b.y += part;
    }
    b.ground = false;
  } else {
    const fall = -b.vy;
    const probe = Math.max(fall, 0.001);
    const d = dropDistance(r, b.x, b.y, b.z, probe, height);
    if (d < probe - 1e-6) {
      b.y -= d;
      b.ground = true;
      b.vy = 0;
    } else {
      b.y -= fall;
      b.ground = false;
    }
  }

  const friction = grounded ? GROUND_FRICTION : AIR_FRICTION;
  b.vx *= friction;
  b.vz *= friction;
  if (Math.abs(b.vx) < MIN_SPEED) b.vx = 0;
  if (Math.abs(b.vz) < MIN_SPEED) b.vz = 0;
  if (!b.ground) b.vy = (b.vy - GRAVITY) * 0.98;
  if (b.y < r.minY - 64) b.y = r.minY - 64;
}

/** Body.slide: 한 축으로 d 칸. 끝까지 갔으면 true */
function slide(b, r, d, alongX, grounded, height, once) {
  if (d === 0) return true;
  const steps = Math.ceil(Math.abs(d) / MAX_SLIDE);
  const part = d / steps;
  for (let i = 0; i < steps; i++) {
    const nx = alongX ? b.x + part : b.x;
    const nz = alongX ? b.z : b.z + part;
    if (!hits(r, nx, b.y, nz, height, b.x, b.z)) {
      if (b.sneak && grounded && b.vy <= 0 && dropDistance(r, nx, b.y, nz, STEP, height) >= STEP) return false;
      b.x = nx;
      b.z = nz;
    } else if (grounded && !once.stepped && !collides(r, b.x, b.y + STEP, b.z, height) && !collides(r, nx, b.y + STEP, nz, height)) {
      once.stepped = true;
      const drop = dropDistance(r, nx, b.y + STEP, nz, STEP, height);
      b.x = nx;
      b.z = nz;
      b.y = b.y + STEP - drop;
    } else {
      return false;
    }
  }
  return true;
}

/** 그 칸의 모양 번호. 구역 밖은 안 받은 청크처럼 막는다 */
function cellAt(r, bx, by, bz) {
  const x = bx - r.x0, y = by - r.y0, z = bz - r.z0;
  if (x < 0 || y < 0 || z < 0 || x >= r.sx || y >= r.sy || z >= r.sz) return UNKNOWN;
  return r.cells[(y * r.sz + z) * r.sx + x];
}

/** World.collides */
const collides = (r, x, y, z, height) => hits(r, x, y, z, height, NaN, NaN);

/** World.hits: fromX 가 숫자면 옮기기 전에 이미 겹쳐 있던 상자는 세지 않는다 (안 받은 청크는 센다) */
function hits(r, x, y, z, height, fromX, fromZ) {
  const moved = !Number.isNaN(fromX);
  const fx0 = fromX - HALF + EPS, fx1 = fromX + HALF - EPS;
  const fz0 = fromZ - HALF + EPS, fz1 = fromZ + HALF - EPS;
  const ax0 = x - HALF + EPS, ax1 = x + HALF - EPS;
  const ay0 = y + EPS, ay1 = y + height - EPS;
  const az0 = z - HALF + EPS, az1 = z + HALF - EPS;
  const bx1 = Math.floor(ax1 + BELOW_CELL), bz1 = Math.floor(az1 + BELOW_CELL), by1 = Math.floor(ay1 + BELOW_CELL);
  for (let bx = Math.floor(ax0 - ABOVE_CELL); bx <= bx1; bx++) {
    for (let bz = Math.floor(az0 - ABOVE_CELL); bz <= bz1; bz++) {
      for (let by = Math.floor(ay0 - ABOVE_CELL); by <= by1; by++) {
        const cell = cellAt(r, bx, by, bz);
        const s = r.shapes[cell];
        for (let i = 0; i < s.length; i += 6) {
          if (bx + s[i] < ax1 && bx + s[i + 3] > ax0 && by + s[i + 1] < ay1 && by + s[i + 4] > ay0 &&
            bz + s[i + 2] < az1 && bz + s[i + 5] > az0) {
            if (!moved || cell === UNKNOWN ||
              !(bx + s[i] < fx1 && bx + s[i + 3] > fx0 && bz + s[i + 2] < fz1 && bz + s[i + 5] > fz0)) return true;
          }
        }
      }
    }
  }
  return false;
}

/** World.dropDistance */
function dropDistance(r, x, y, z, maxDrop, height) {
  const ax0 = x - HALF + EPS, ax1 = x + HALF - EPS;
  const az0 = z - HALF + EPS, az1 = z + HALF - EPS;
  let top = -Infinity;
  const bx1 = Math.floor(ax1 + BELOW_CELL), bz1 = Math.floor(az1 + BELOW_CELL), by1 = Math.floor(y + height + BELOW_CELL);
  for (let bx = Math.floor(ax0 - ABOVE_CELL); bx <= bx1; bx++) {
    for (let bz = Math.floor(az0 - ABOVE_CELL); bz <= bz1; bz++) {
      for (let by = Math.floor(y - maxDrop - ABOVE_CELL); by <= by1; by++) {
        const s = r.shapes[cellAt(r, bx, by, bz)];
        for (let i = 0; i < s.length; i += 6) {
          if (bx + s[i] < ax1 && bx + s[i + 3] > ax0 && bz + s[i + 2] < az1 && bz + s[i + 5] > az0) {
            const boxTop = by + s[i + 4];
            if (boxTop <= y + EPS) {
              if (boxTop > top) top = boxTop;
            } else if (by + s[i + 1] < y + height - EPS) {
              return 0;
            }
          }
        }
      }
    }
  }
  return y - top < maxDrop ? Math.max(y - top, 0) : maxDrop;
}
