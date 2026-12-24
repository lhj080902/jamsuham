// 웹의 걷기 판단(web/steer.js·follow.js)을 부른 차례와 답을 그대로 적는다 → 앱이 쓰는 코틀린 판(core 의 cloud/Pilot.kt·Follow.kt)이
// 같은 답을 내는지 harness pilot 이 되풀이해 본다. steer-test.mjs·follow-test.mjs 에 파일 이름을 하나 더 주면 적는다.
import { writeFileSync } from 'node:fs';

/** [file] 이 없으면 아무것도 적지 않는다 */
export function recorder(file) {
  const calls = []; // [물건 번호, 하는 일, 인자들, 답]
  const nears = []; // 발 둘레 지형은 커서 한 번만 적고 번호로 부른다
  let made = 0;
  const plain = (v) => (v === undefined ? null : v === Infinity ? 'Infinity' : v);
  const nearNo = (near) => {
    if (!near) return null;
    const text = JSON.stringify(near);
    const i = nears.indexOf(text);
    return i >= 0 ? i : nears.push(text) - 1;
  };
  return {
    /** [make](…) 가 만든 물건의 모든 일을 적는다 */
    object(kind, make) {
      if (!file) return make;
      return (...args) => {
        const real = make(...args), no = made++;
        const own = new Set(Object.keys(real)); // 시험이 나중에 붙인 것(send·hold)은 적지 않는다
        calls.push([no, kind, args, null]);
        return new Proxy(real, {
          get(target, name) {
            const v = target[name];
            if (!own.has(name)) return v;
            if (typeof v !== 'function') {
              calls.push([no, name, [], plain(v)]);
              return v;
            }
            return (...a) => {
              const given = JSON.parse(JSON.stringify(name === 'region' ? [nearNo(a[0])] : a)); // 부른 순간의 값
              const r = v.apply(target, a);
              calls.push([no, name, given, JSON.parse(JSON.stringify(plain(r)))]);
              return r;
            };
          },
        });
      };
    },
    /** 물건이 아닌 함수 */
    func(name, fn) {
      if (!file) return fn;
      return (...a) => {
        const r = fn(...a);
        calls.push([-1, name, JSON.parse(JSON.stringify(a)), plain(r)]);
        return r;
      };
    },
    save() {
      if (!file) return;
      writeFileSync(file, `{"nears":[${nears.join(',')}],\n"calls":[\n${calls.map((c) => JSON.stringify(c)).join(',\n')}\n]}\n`);
      console.log(`부른 일 ${calls.length}개를 적었습니다: ${file}`);
    },
  };
}
