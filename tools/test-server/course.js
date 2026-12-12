// 이동 시험 장면 (server.js 의 course, 1.21.4 전용): 평평한 땅(y 63 까지 돌)에 장애물을 놓고, 받은 이동 패킷을 센다.
// 처음 자리 (10.5, 64, -3.5). 준비되면 "READY". 채팅 명령 (답은 채팅 한 줄):
//   set x y z 블록      블록을 놓음 → "SET". 블록 = 이름(stone)·이름:순번(그 블록의 첫 상태에서 몇 번째)·상태 번호. 여럿은 ; 로 이어서
//   farm x y z          (x~x+9, y, z) 에 0.1초마다 돌을 놓고 치움 — 늘 다른 모양으로, 자동 농장처럼 clear 까지 → "FARM"
//   tp x y z            텔레포트 → "TP"
//   vel vx vy vz        내 속도(칸/틱) → "VEL"
//   walker x z 칸       다른 사람 하나가 (x, 64, z) 에서 동쪽으로 걸어감 → "WALKER", 다 걸으면 사라짐 → "WALKED"
//   die                 체력 0 → "DIE". 앱이 리스폰을 청하면 처음 자리에서 되살림 → "RESPAWN"
//   clear               놓은 블록을 치우고(farm 도 멈춤) 세던 것을 처음부터 → "CLEAR"
//   stat                "STAT n=받은 이동 패킷 수 max=어느 1초 구간에서든 가장 많았던 수 span=첫 패킷부터 마지막 패킷까지(ms) x=… y=… z=…"
//                       (좌표는 반올림 없이)
// 텔레포트를 확인한 바로 뒤의 위치 패킷은 세지 않는다 (걸은 것이 아니라 확인이라서).
module.exports = ({ mcData, sendChat, sendPosition, sendFlatChunks, safe }) => (client) => {
  const HOME = [10.5, 64, -3.5]
  const say = (s) => sendChat(client, s)
  const block = (x, y, z, type) => client.write('block_change', { location: { x, y, z }, type })
  let placed = new Map()
  let farm = null
  let times = []
  let at = { x: NaN, y: NaN, z: NaN }
  let confirming = false

  const stateOf = (name) => {
    if (/^\d+$/.test(name)) return Number(name)
    const [base, nth = '0'] = name.split(':')
    const b = mcData.blocksByName[base]
    return (name.includes(':') ? b.minStateId : b.defaultState) + Number(nth)
  }
  const moved = (d) => {
    if (d.x !== undefined) at = { x: d.x, y: d.y, z: d.z }
    if (confirming) { confirming = false; return }
    times.push(performance.now())
  }
  client.on('end', () => clearInterval(farm))
  client.on('teleport_confirm', () => { confirming = true })
  client.on('position', moved)
  client.on('position_look', moved)
  client.on('look', moved)

  /** 어느 1초 구간에서든 가장 많이 받은 수 */
  const busiest = () => {
    let max = 0
    for (let i = 0, j = 0; i < times.length; i++) {
      while (times[i] - times[j] >= 1000) j++
      max = Math.max(max, i - j + 1)
    }
    return max
  }

  let dead = false
  client.on('client_command', (d) => safe(() => {
    if (!dead || d.actionId !== 'perform_respawn') return
    dead = false
    client.write('respawn', { worldState: mcData.loginPacket.worldState, copyMetadata: 0 })
    sendFlatChunks(client)
    for (const [k, type] of placed) block(...k.split(' ').map(Number), type)
    sendPosition(client, ...HOME)
    client.write('update_health', { health: 20, food: 20, foodSaturation: 5 })
    say('RESPAWN')
  }))

  client.on('chat_message', (d) => safe(() => {
    const [cmd, ...a] = d.message.split(' ')
    const n = a.map(Number)
    if (cmd === 'set') {
      for (const one of d.message.slice(4).split(';')) {
        const [x, y, z, name] = one.split(' ')
        placed.set(`${x} ${y} ${z}`, stateOf(name))
        block(Number(x), Number(y), Number(z), stateOf(name))
      }
      say('SET')
    }
    if (cmd === 'farm') {
      for (let i = 0; i < 10; i++) placed.set(`${n[0] + i} ${n[1]} ${n[2]}`, 1)
      let k = 0 // 2진수로 세며 바뀐 자리만
      clearInterval(farm)
      farm = setInterval(() => safe(() => {
        const was = k++
        for (let i = 0; i < 10; i++) if (((was ^ k) >> i) & 1) block(n[0] + i, n[1], n[2], (k >> i) & 1)
      }), 100)
      say('FARM')
    }
    if (cmd === 'tp') { sendPosition(client, n[0], n[1], n[2]); say('TP') }
    if (cmd === 'vel') {
      const v = (c) => Math.round(c * 8000)
      client.write('entity_velocity', { entityId: client.id, velocity: { x: v(n[0]), y: v(n[1]), z: v(n[2]) } })
      say('VEL')
    }
    if (cmd === 'walker') {
      const walker = { entityId: 777 }
      client.write('spawn_entity', { ...walker, objectUUID: '069a79f4-44e9-4726-a5be-fca90e38aaf5', type: mcData.entitiesByName.player.id,
        x: n[0], y: 64, z: n[1], pitch: 0, yaw: -90, headPitch: 0, objectData: 0, velocity: { x: 0, y: 0, z: 0 } })
      // 실제 서버처럼 2틱(0.1초)마다 움직인 만큼을 보낸다 (1/4096칸 정수, 초당 4.317칸)
      const t0 = performance.now(), end = Math.round(n[2] * 4096)
      let k = 0, sent = 0
      const step = () => safe(() => {
        const at = Math.min(end, Math.round(++k * 0.4317 * 4096))
        client.write('rel_entity_move', { ...walker, dX: at - sent, dY: 0, dZ: 0, onGround: true })
        sent = at
        if (sent < end) return setTimeout(step, Math.max(0, t0 + (k + 1) * 100 - performance.now()))
        setTimeout(() => safe(() => { client.write('entity_destroy', { entityIds: [777] }); say('WALKED') }), 1000)
      })
      setTimeout(step, 100)
      say('WALKER')
    }
    if (cmd === 'die') { dead = true; client.write('update_health', { health: 0, food: 20, foodSaturation: 5 }); say('DIE') }
    if (cmd === 'clear') {
      clearInterval(farm)
      for (const k of placed.keys()) { const [x, y, z] = k.split(' ').map(Number); block(x, y, z, y < 64 ? 1 : 0) }
      placed = new Map()
      times = []
      say('CLEAR')
    }
    if (cmd === 'stat') say(`STAT n=${times.length} max=${busiest()} span=${times.length ? Math.round(times.at(-1) - times[0]) : 0} x=${at.x} y=${at.y} z=${at.z}`)
  }))

  safe(() => sendFlatChunks(client))
  setTimeout(() => safe(() => say('READY')), 800)
}
