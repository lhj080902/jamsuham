// 조종 (3.7.0): 누르는 즉시 화면이 혼자 걷고, 그동안의 입력을 한 틱(50ms)마다 적어 노트북에 보낸다. 노트북은 같은 입력을 같은 계산으로
// 따라 걷고 틱마다의 결과를 알려 온다 → 같은 틱끼리 견주어 다를 때만(밀려남·순간이동·닫힌 문) 화면을 고친다.
// 화면·서버를 모르는 순수 계산 — 시험 tools/test-server/cloud/steer-test.mjs. 시각은 모두 performance.now() 의 ms
// 앱의 같은 계산은 core 의 cloud/Pilot.kt — 고치면 둘 다 (다르면 harness pilot 이 잡는다)
import { region as walkRegion, covers, bodyFrom, step } from './walk.js';
import { SNAP, NEW_CLOCK } from './follow.js';

const TICK_MS = 50;
/** 노트북에 밀린 틱이 이만큼을 넘으면 한 틱을 조금 길게 세어 따라잡게 한다 (노트북은 초당 20틱보다 빨리 재생하지 않는다) */
const BEHIND = 6, SLOW_TICK_MS = 52.5;
/** 화면이 멈췄다 돌아오면 밀린 틱은 이만큼만 하고 나머지 시간은 버린다 */
const CATCH_UP = 4;
/** 조각은 0.1초마다, 답을 기다리는 것은 4개까지. 답이 늦는 인터넷에서는 넷을 몰아 보내고 쉬지 않게 답이 걸린 시간에 나누어 보낸다 */
const SEND_MS = 100, WAITING = 4;
/** 노트북이 받았다는 말이 없는 틱이 이만큼을 넘으면 녹음을 버린다 */
const UNHEARD = 40;
/** 견주어 볼 앞 틱 수 */
const REMEMBER = 60;
/** 첫 확인이 올 때까지 다른 녹음의 소식을 넘기는 시간 */
const FIRST_MS = 2000;
/** 뗀 뒤 몸이 안 멈춰도(떨어지는 중) 닫는 틱 수 = 3초 */
const LINGER = 60;
const SAME = 0.001, FIX_MS = 200;

const pressed = (f) => f[0] !== 0 || f[1] !== 0 || (f[2] & 1) !== 0;
/** 바라보는 방향(도): 0 = 남, 90 = 서, 180 = 북, -90 = 동. 방향을 안 눌렀으면 null (엔진과 같은 식) */
const facing = (f) => (f[0] || f[1] ? Math.atan2(-f[0], f[1]) * 180 / Math.PI : null);

/** 입력들을 [[틱 수, 동, 남, 비트]…] 로 묶는다 */
function pack(frames) {
  const out = [];
  for (const f of frames) {
    const g = out[out.length - 1];
    if (g && g[1] === f[0] && g[2] === f[1] && g[3] === f[2]) g[0]++;
    else out.push([1, ...f]);
  }
  return out;
}

/** 조종 하나 (창마다 하나). [id] = 창마다 다른 글자 — 녹음 번호의 앞부분 */
export function pilot(id) {
  let seq = 0, alive = false, waiting = 0, fixes = 0;
  let keys = [0, 0, 0];
  /** 마지막 답이 걸린 시간 */
  let answer = 0;
  /** 다른 창에 졌다: 모두 뗄 때까지 새로 열지 않는다 */
  let lost = false;
  /** 누르고 있는데 녹음이 없어졌고 노트북의 새 자리를 받았다: 다음 틱에 다시 연다 */
  let again = false;
  let reg = null;
  /** 마지막으로 받은 노트북의 내 상태와 그 시각 */
  let last = null, lastT = 0;
  /**
   * 열린 녹음. log = [{f 입력, b 그 틱이 끝난 몸(모르면 null)}] — log[0] 이 first 번째 틱, 0번째 틱은 시작 자리.
   * prev·cur = 앞 틱과 지금 틱의 몸 (cur 가 null 이면 계산하지 않고 기록만), at·len = 지금 틱을 한 때와 길이
   */
  let tape = null;

  const count = () => tape.first + tape.log.length - 1;

  /** 한 틱 뒤의 몸. 구역이 없거나 벗어났으면 null */
  function walk(b, f) {
    if (!b || !reg || !covers(reg, b)) return null;
    const next = { ...b };
    step(next, f, reg);
    return next;
  }

  function open(now) {
    again = false;
    const start = last && bodyFrom(last);
    tape = {
      run: `${id}-${++seq}`, first: 0, log: [{ f: null, b: start }], prev: start, cur: start,
      at: now, len: TICK_MS, openedAt: now, sentAt: -Infinity, heard: 0, confirmed: false, lastPressed: 0, still: false, dir: null, off: null, offAt: 0,
    };
    advance();
  }

  /** 지금 누르고 있는 것으로 한 틱 */
  function advance() {
    const f = keys;
    const b = walk(tape.cur, f);
    tape.log.push({ f, b });
    if (tape.log.length > REMEMBER + 1) { tape.log.shift(); tape.first++; }
    tape.prev = tape.cur;
    tape.cur = b;
    if (pressed(f)) { tape.lastPressed = count(); tape.still = false; }
    tape.dir = facing(f) ?? tape.dir;
    tape.len = last && last.run === tape.run && last.next - last.tick > BEHIND ? SLOW_TICK_MS : TICK_MS;
    if (count() - tape.heard > UNHEARD) tape = null;
  }

  function tick(now) {
    if (!tape) {
      if (again && alive) open(now);
      return;
    }
    for (let n = 0; tape && now - tape.at >= tape.len; n++) {
      if (n === CATCH_UP) { tape.at = now; return; }
      tape.at += tape.len;
      advance();
    }
  }

  /** 지금 화면에 보일 내 자리: 앞 틱과 지금 틱 사이 + 고치는 중인 차이. 계산하지 않는 동안은 null (따라가기) */
  function view(now) {
    if (!tape || !tape.cur) return null;
    const { prev, cur, off } = tape;
    const k = Math.min(1, Math.max(0, (now - tape.at) / tape.len));
    const left = off ? Math.max(0, 1 - (now - tape.offAt) / FIX_MS) : 0;
    const mid = (v) => prev[v] + (cur[v] - prev[v]) * k + (left ? off[v] * left : 0);
    return { x: mid('x'), y: mid('y'), z: mid('z') };
  }

  /** 노트북이 재생한 틱의 결과를 내 결과와 견준다. 다르면(또는 계산을 쉬고 있었으면) 그 자리에서 남은 입력을 다시 걷는다 */
  function compare(me, now) {
    const i = me.tick - tape.first;
    const mine = tape.log[i];
    if (!mine) return;
    if (tape.cur && mine.b && Math.abs(mine.b.x - me.x) <= SAME && Math.abs(mine.b.y - me.y) <= SAME && Math.abs(mine.b.z - me.z) <= SAME) return;
    const shown = view(now);
    let prev = null, cur = reg && covers(reg, me) ? bodyFrom(me) : null;
    mine.b = cur;
    for (let j = i + 1; j < tape.log.length; j++) {
      prev = cur;
      cur = tape.log[j].b = walk(cur, tape.log[j].f);
    }
    tape.prev = prev ?? cur;
    tape.cur = cur;
    tape.off = null;
    if (!shown) return;
    fixes++;
    const to = view(now);
    if (!to) return;
    const off = { x: shown.x - to.x, y: shown.y - to.y, z: shown.z - to.z };
    if (Math.hypot(off.x, off.y, off.z) <= SNAP) { tape.off = off; tape.offAt = now; }
  }

  /** 확인받지 못한 틱 전부 (+ [extra]) */
  const piece = (end, extra = []) => ({
    run: tape.run, from: tape.heard, f: pack(tape.log.slice(tape.heard - tape.first + 1).map((l) => l.f).concat(extra)), end,
  });

  return {
    /** 실시간 연결이 살아 있는지 — 끊긴 동안은 새로 열지 않는다 */
    live(on) { alive = on; },
    /** 지도 답의 발 둘레 지형 (near). 화면에는 절대 그리지 않는다 */
    region(near) { reg = near && walkRegion(near); },
    /** 가진 지형의 열쇠 (없으면 null) */
    regionKey: () => (reg ? reg.k : null),
    /** 노트북이 알린 내 상태 (motion·지도 답). [t] = 노트북의 시계 */
    me(me, t, now) {
      if (last && t < lastT && t > lastT - NEW_CLOCK) return; // 늦게 온 옛 소식
      last = me;
      lastT = t;
      if (tape && me.run === tape.run) {
        tape.confirmed = true;
        tape.heard = Math.max(tape.heard, me.next);
        tape.still = me.tick > tape.lastPressed && me.ground && me.vx === 0 && me.vz === 0 && me.vy === 0;
        compare(me, now);
        return;
      }
      if (tape && !tape.confirmed && now - tape.openedAt < FIRST_MS) return;
      if (tape && me.run) lost = true;
      tape = null;
      again = !me.run && !lost && pressed(keys);
    },
    /** 누르고 있는 것이 바뀜: 동·남(-100~100 정수), 비트(1 점프, 2 웅크리기). 그때까지의 틱은 앞의 입력으로 한다 */
    press(e, s, bits, now) {
      tick(now);
      const was = pressed(keys);
      keys = [e, s, bits];
      if (!pressed(keys)) {
        lost = again = false;
      } else if (tape) {
        tape.dir = facing(keys) ?? tape.dir;
      } else if (!was && alive) {
        open(now);
      }
    },
    /** 지난 시간만큼 틱을 한다 (그릴 때마다, 그리고 타이머로) */
    tick,
    /** 지금 보낼 조각. 없으면 null. 몸이 멈춘 것을 확인했으면 end 를 붙이고 닫는다. 보냈으면 답이 온 뒤 done() */
    out(now) {
      if (!tape || waiting >= WAITING) return null;
      const end = !pressed(keys) && (tape.still || count() - tape.lastPressed >= LINGER);
      if (!end && now - tape.sentAt < Math.max(SEND_MS, answer / WAITING)) return null;
      const p = piece(end);
      if (end) tape = null; else tape.sentAt = now;
      waiting++;
      return p;
    },
    /** 보낸 조각의 답이 [ms] 만에 옴 */
    done(ms) { waiting--; answer = ms; },
    /** 지도 답이 [ms] 만에 옴 — 걷기 전부터 인터넷이 얼마나 느린지 안다 */
    took(ms) { answer = ms; },
    /** 창이 가려지거나 닫힘: 모두 뗀 것으로 보고, 바로 보낼 마지막 조각을 준다 (답은 기다리지 않는다 — done() 없음) */
    hide() {
      keys = [0, 0, 0];
      lost = again = false;
      if (!tape) return null;
      const p = piece(true, [keys]);
      tape = null;
      return p;
    },
    view,
    /** 화살표 방향(도): 이 녹음에서 마지막으로 누른 방향. 열린 녹음이 없거나 방향을 안 눌렀으면 null */
    yaw: () => (tape ? tape.dir : null),
    open: () => tape !== null,
    /** 문 누르기에 붙일 차례: 노트북이 이 틱까지 걸은 뒤에 누른다 */
    spot: () => (tape ? { run: tape.run, tick: count() } : null),
    /** 다른 서버를 고름: 다 잊는다 (앞 서버에 보낼 조각은 먼저 hide() 로) */
    reset() {
      tape = last = reg = null;
      keys = [0, 0, 0];
      lost = again = false;
    },
    /** 노트북과 달라서 고친 횟수 */
    get fixes() { return fixes; },
  };
}
