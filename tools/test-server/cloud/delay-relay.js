// 지연 중계: TCP 를 양쪽 모두 늦춰 넘긴다 — 먼 곳의 서버를 흉내 낸다 (web-walk-test.js 가 띄운다).
// 실행: node delay-relay.js <듣는 포트> <대상 포트> <편도 ms> <흔들림 ms>
// 조각마다 편도 + 0~흔들림 ms. 한 연결 안의 순서는 지킨다 (앞 조각이 늦으면 뒤 조각도 그 뒤에 — TCP 와 같다)
const net = require('net');
const [port, target, delay, jitter] = process.argv.slice(2).map(Number);

/** [from] 에서 온 것을 늦춰서 [to] 로 */
function pipe(from, to) {
  const line = []; // [보낼 때, 할 일]
  let timer = null;
  const run = () => {
    timer = null;
    while (line.length && line[0][0] <= performance.now()) line.shift()[1]();
    if (line.length) timer = setTimeout(run, line[0][0] - performance.now());
  };
  const later = (job) => {
    const at = performance.now() + delay + Math.random() * jitter;
    line.push([Math.max(at, line.length ? line[line.length - 1][0] : 0), job]);
    timer ||= setTimeout(run, line[0][0] - performance.now());
  };
  from.on('data', (d) => later(() => to.write(d)));
  from.on('end', () => later(() => to.end()));
  from.on('close', () => later(() => to.destroy()));
  from.on('error', () => { /* close 가 이어서 온다 */ });
}

net.createServer((client) => {
  const server = net.connect(target, '127.0.0.1');
  client.setNoDelay(true);
  server.setNoDelay(true);
  pipe(client, server);
  pipe(server, client);
}).listen(port, '127.0.0.1', () => console.log(`중계 ${port} → ${target} (편도 ${delay}ms + 흔들림 ${jitter}ms)`));
