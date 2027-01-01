// NPC 우클릭 시험 장면 (server.js 의 npc). 설계: docs/superpowers/specs/2027-01-01-npc-interaction-design.md
//
// 1.21.4: 평평한 땅(y 63 까지 돌), 처음 자리 (8.5, 64, 8.5) 에서 북쪽(yaw 180)을 본다. 처음에는 아무도 없다.
//   받은 것을 채팅으로 돌려준다: 우클릭 "AT 번호 x y z 손 웅크림 n=마지막 회전 뒤에 또 받은 이동 패킷 수 본것"·"USE 번호 손 웅크림", 때리기 "HIT 번호",
//     팔 "SWING 손", 회전이 바뀌면 "LOOK yaw pitch after=앞의 우클릭 뒤에 받은 이동 패킷 수", 든 칸 "HELD 칸", 창 닫기 "CLOSE 창", 블록 우클릭 "PLACE", 아이템 사용 "ITEM"
//     '본것' = 서버가 아는 내 눈과 고개에서 곧게 본 것이 그 엔티티이고 3칸 안이며 누른 점도 거기면 "ok", 아니면 까닭
//     (움직이는 것은 핵 방지 플러그인처럼 0.1초 전까지의 자리도 본다)
//   채팅 명령 (답은 명령 이름의 대문자로 시작하는 한 줄. 번호는 100 부터 — 작은 번호는 접속한 사람 자신의 것이다):
//   put 종류 번호 x y z [이름]  엔티티를 세움. 종류 = 1.21.4 이름(villager·interaction…, 이름을 주면 늘 보이는 이름표) 또는 person(접속자 목록의 진짜 사람)·
//                               citizen(Citizens: UUID 버전 2, 곧 목록에서 빠짐)·fancy(FancyNpcs: 계정 이름이 색 코드, 이름은 목록 이름으로 나중에, 곧 목록에서 빠짐)
//   meta 번호 json              엔티티 정보 [[칸, 형식, 값], …] (글 형식의 값은 그냥 글자)
//   scale 번호 배율 · ride 탈것(번호 또는 me) [번호,번호…] · gone 번호
//   walk 번호 dx dz 틱          50ms 마다 (dx, dz) 만큼, 끝나면 "WALKED 번호" · jump 번호 x y z (텔레포트) · sync 번호 x y z (위치 맞추기) · hop 번호 dx dy dz (상대 텔레포트)
//   dodge 번호                  내가 고개를 돌릴 때마다 옆으로 0.8칸 비킴
//   reach N (내 엔티티 리치) · tp x y z [yaw] · block x y z 상태번호[;…] · relogin · world 이름 (RESPAWN) · menu · trade (주민의 거래 창) · kick
//   onlook 명령… · onuse 명령…   다음 회전 · 다음 우클릭(USE)을 받으면 그 명령을 함
//   whisper 이름 글 (바닐라의 받은 귓말) · die (좀비에게 사망) · later 초 명령…  그만큼 뒤에 그 명령을 함 (앱이 뒤로 간 뒤의 알림을 볼 때)
//   crowd N                     남쪽에 주민 N명, 그 가운데 50명은 0.1초마다 움직임
//   clear                       모두 치우고 세던 것을 처음부터
//   stat                        "STAT n=이동 패킷 수 max=어느 1초에든 가장 많았던 수 span=첫 패킷부터 마지막까지(ms)"
// 다른 버전: 이 서버가 청크를 못 만들어서, 이름표가 보이는 주민 하나(번호 900, (10.5, 64, -5.5), "상점 주인")를 세우고 받은 우클릭·팔만 돌려준다 (harness npcvia)
module.exports = ({ mcData, text, sendChat, sendFlatChunks, sendLogin, sendWhisper, die, safe }) => (client) => {
  const full = mcData.version.minecraftVersion === '1.21.4'
  const say = (s) => sendChat(client, s)
  const f = (v) => (typeof v === 'number' ? v.toFixed(2) : String(v))
  client.on('arm_animation', (d) => safe(() => say(`SWING ${d.hand ?? 0}`)))

  if (!full) {
    client.on('use_entity', (d) => safe(() => {
      // 26.1 부터는 우클릭이 하나다 (손·누른 점·웅크림)
      if (d.mouse === undefined) return say(`RIGHT ${d.target} ${f(d.location.x)} ${f(d.location.y)} ${f(d.location.z)} ${d.hand} ${d.sneaking}`)
      if (d.mouse === 2) return say(`AT ${d.target} ${f(d.x)} ${f(d.y)} ${f(d.z)}`)
      say(`${d.mouse === 1 ? 'HIT' : 'USE'} ${d.target}`)
    }))
    const at = { x: 10.5, y: 64, z: -5.5 }
    const type = mcData.entitiesByName.villager?.id ?? mcData.entitiesByName.Villager.id
    setTimeout(() => safe(() => {
      if (!mcData.isNewerOrEqualTo('1.9')) { // 좌표는 1/32칸 정수, 칸 2 = 글자(형식 4)·3 = 늘 보임(byte)
        client.write('spawn_entity_living', { entityId: 900, type, x: at.x * 32, y: at.y * 32, z: at.z * 32, yaw: 0, pitch: 0, headPitch: 0, velocity: { x: 0, y: 0, z: 0 },
          metadata: [{ key: 2, type: 4, value: '상점 주인' }, { key: 3, type: 0, value: 1 }] })
      } else if (!mcData.isNewerOrEqualTo('1.13')) { // 칸 2 = 글자(형식 3)·3 = 늘 보임(형식 6)
        client.write('spawn_entity_living', { entityId: 900, entityUUID: '0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0f1', type, ...at, yaw: 0, pitch: 0, headPitch: 0, velocity: { x: 0, y: 0, z: 0 },
          metadata: [{ key: 2, type: 3, value: '상점 주인' }, { key: 3, type: 6, value: true }] })
      } else {
        client.write('spawn_entity', { entityId: 900, objectUUID: '0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0f1', type, ...at, pitch: 0, yaw: 0, headPitch: 0, objectData: 0, velocity: { x: 0, y: 0, z: 0 } })
        client.write('entity_metadata', { entityId: 900, metadata: [{ key: 2, type: 'optional_component', value: text('상점 주인') }, { key: 3, type: 'boolean', value: true }] })
      }
      say('READY')
    }), 800)
    return
  }

  // ---------------------------------------------------------------- 1.21.4 장면
  const ents = new Map() // 번호 → { type, x, y, z, w, h, past }
  let me = { x: 8.5, y: 64, z: 8.5, yaw: 180, pitch: 0 }
  let sneaking = false
  let moves = 0 // 마지막 회전 뒤에 또 받은 이동 패킷 수
  let sinceUse = 0 // 마지막 우클릭 뒤에 받은 이동 패킷 수
  let times = []
  let confirming = false
  let teleports = 500
  let onLook = null
  let onUse = null
  let dodger = null
  let crowd = null
  let blocks = []

  // ---- 서버가 보는 것: 눈에서 고개 방향으로 곧게 가서 맨 먼저 닿는 엔티티
  const box = (e, at) => [at.x - e.w / 2, at.y, at.z - e.w / 2, at.x + e.w / 2, at.y + e.h, at.z + e.w / 2]
  const ray = (b, o, d) => {
    let near = 0, far = Infinity
    for (let k = 0; k < 3; k++) {
      if (Math.abs(d[k]) < 1e-12) { if (o[k] < b[k] || o[k] > b[k + 3]) return Infinity; continue }
      const t1 = (b[k] - o[k]) / d[k], t2 = (b[k + 3] - o[k]) / d[k]
      near = Math.max(near, Math.min(t1, t2)); far = Math.min(far, Math.max(t1, t2))
    }
    return near <= far ? near : Infinity
  }
  const judge = (d) => {
    const e = ents.get(d.target)
    if (!e) return 'gone'
    const a = me.yaw * Math.PI / 180, p = me.pitch * Math.PI / 180
    const eye = [me.x, me.y + (sneaking ? 1.27 : 1.62), me.z]
    const dir = [-Math.sin(a) * Math.cos(p), -Math.sin(p), Math.cos(a) * Math.cos(p)]
    let why = 'missed'
    for (const at of [e, ...e.past]) {
      const t = ray(box(e, at), eye, dir)
      if (t === Infinity) continue
      if (t > 3) { why = 'far'; continue }
      const off = [d.x, d.y, d.z].map((v, k) => Math.abs(eye[k] + dir[k] * t - [at.x, at.y, at.z][k] - v))
      if (Math.max(...off) > 0.01) { why = `elsewhere(${off.map(f)})`; continue }
      const front = [...ents].find(([id, o]) => id !== d.target && o.w > 0 && ray(box(o, o), eye, dir) < t - 1e-6)
      return front ? `behind(${front[0]})` : 'ok'
    }
    return why
  }

  client.on('use_entity', (d) => safe(() => {
    if (d.mouse === 2) return say(`AT ${d.target} ${f(d.x)} ${f(d.y)} ${f(d.z)} ${d.hand} ${d.sneaking} n=${moves} ${judge(d)}`)
    if (d.mouse === 1) return say(`HIT ${d.target}`)
    say(`USE ${d.target} ${d.hand} ${d.sneaking}`)
    sinceUse = 0
    const todo = onUse
    onUse = null
    if (todo) run(todo)
  }))
  client.on('held_item_slot', (d) => safe(() => say(`HELD ${d.slotId}`)))
  client.on('close_window', (d) => safe(() => say(`CLOSE ${d.windowId}`)))
  client.on('block_place', () => safe(() => say('PLACE')))
  client.on('use_item', () => safe(() => say('ITEM')))
  client.on('entity_action', (d) => {
    if (d.actionId === 0 || d.actionId === 'start_sneaking') sneaking = true
    if (d.actionId === 1 || d.actionId === 'stop_sneaking') sneaking = false
  })
  client.on('teleport_confirm', () => { confirming = true })
  const moved = (d) => safe(() => {
    const turned = d.yaw !== undefined && (d.yaw !== me.yaw || d.pitch !== me.pitch)
    me = { ...me, ...Object.fromEntries(Object.entries(d).filter(([k, v]) => k in me && v !== undefined)) }
    if (confirming) { confirming = false; moves = 0; return } // 텔레포트를 확인한 것 (걸은 것이 아니다)
    times.push(performance.now())
    sinceUse++
    if (!turned) { moves++; return }
    moves = 0
    say(`LOOK ${me.yaw.toFixed(1)} ${me.pitch.toFixed(1)} after=${sinceUse}`)
    if (dodger) { dodger.side = -dodger.side; step(dodger.id, 0.8 * dodger.side, 0) }
    const todo = onLook
    onLook = null
    if (todo) run(todo)
  })
  client.on('position', moved)
  client.on('position_look', moved)
  client.on('look', moved)

  // ---- 엔티티
  const PEOPLE = { person: ['4', '0.6 1.8'], citizen: ['2', '0.6 1.8'], fancy: ['4', '0.6 1.8'] }
  const uuidOf = (id, version) => `069a79f4-44e9-${version}726-a5be-${String(id).padStart(12, '0')}`
  const info = (uuid, action, rest) => client.write('player_info', { action, data: [{ uuid, ...rest }] })
  const put = (kind, id, x, y, z, name) => {
    const human = PEOPLE[kind]
    const e = mcData.entitiesByName[human ? 'player' : kind]
    const uuid = uuidOf(id, human ? human[0] : '4')
    ents.set(id, { uuid, x, y, z, w: kind.endsWith('_display') ? 0 : kind === 'interaction' ? 1 : e.width, h: kind === 'interaction' ? 1 : e.height, past: [] })
    if (human) info(uuid, { add_player: true, update_listed: true }, { player: { name: kind === 'fancy' ? '§a§b§c§d§e§f§1§2' : name, properties: [] }, listed: 1 })
    client.write('spawn_entity', { entityId: id, objectUUID: uuid, type: e.id, x, y, z, pitch: 0, yaw: 0, headPitch: 0, objectData: 0, velocity: { x: 0, y: 0, z: 0 } })
    if (kind === 'fancy') setTimeout(() => safe(() => info(uuid, { update_display_name: true }, { displayName: text(name) })), 100)
    if (kind === 'fancy' || kind === 'citizen') setTimeout(() => safe(() => client.write('player_remove', { players: [uuid] })), 200)
    if (!human && name) meta(id, [[2, 'optional_component', name], [3, 'boolean', true]])
  }
  const meta = (id, list) => {
    const e = ents.get(id)
    for (const [key, type, value] of list) if (type === 'float') { if (key === 8) e.w = value; if (key === 9 && e.w !== 0) e.h = value }
    client.write('entity_metadata', { entityId: id, metadata: list.map(([key, type, value]) => ({ key, type, value: type.endsWith('component') && value != null ? text(value) : value ?? undefined })) })
  }
  /** 1/4096칸 정수로 옮김 (실제 서버처럼) */
  const step = (id, dx, dz) => {
    const e = ents.get(id)
    if (!e) return
    const dX = Math.round(dx * 4096), dZ = Math.round(dz * 4096)
    e.past = [{ x: e.x, y: e.y, z: e.z }, ...e.past].slice(0, 2)
    e.x += dX / 4096; e.z += dZ / 4096
    client.write('rel_entity_move', { entityId: id, dX, dY: 0, dZ, onGround: true })
  }
  const place = (id, x, y, z) => { const e = ents.get(id); Object.assign(e, { x, y, z, past: [] }); return { entityId: id, dx: 0, dy: 0, dz: 0, yaw: 0, pitch: 0, onGround: true } }
  const gone = (ids) => { for (const id of ids) ents.delete(id); if (ids.length) client.write('entity_destroy', { entityIds: ids }) }

  const at = (x, y, z, yaw = 180) => {
    me = { x, y, z, yaw, pitch: 0 }
    client.write('position', { teleportId: teleports++, x, y, z, dx: 0, dy: 0, dz: 0, yaw, pitch: 0, flags: {} })
  }
  const busiest = () => {
    let max = 0
    for (let i = 0, j = 0; i < times.length; i++) {
      while (times[i] - times[j] >= 1000) j++
      max = Math.max(max, i - j + 1)
    }
    return max
  }

  function run (line) {
    const [cmd, ...a] = line.split(' ')
    const n = a.map(Number)
    const rest = (k) => line.split(' ').slice(k).join(' ')
    const did = {
      put: () => put(a[0], n[1], n[2], n[3], n[4], rest(6)),
      meta: () => meta(n[0], JSON.parse(rest(2))),
      scale: () => { const e = ents.get(n[0]); e.w *= n[1]; e.h *= n[1]; client.write('entity_update_attributes', { entityId: n[0], properties: [{ key: 'generic.scale', value: n[1], modifiers: [] }] }) },
      ride: () => client.write('set_passengers', { entityId: a[0] === 'me' ? client.id : n[0], passengers: (a[1] || '').split(',').filter(Boolean).map(Number) }),
      gone: () => gone([n[0]]),
      walk: () => {
        const t0 = performance.now()
        let k = 0
        const go = () => safe(() => {
          step(n[0], n[1], n[2])
          if (++k < n[3]) return setTimeout(go, Math.max(0, t0 + (k + 1) * 50 - performance.now()))
          say(`WALKED ${n[0]}`)
        })
        setTimeout(go, 50)
      },
      jump: () => client.write('entity_teleport', { ...place(n[0], n[1], n[2], n[3]), x: n[1], y: n[2], z: n[3], flags: {} }),
      sync: () => client.write('sync_entity_position', { ...place(n[0], n[1], n[2], n[3]), x: n[1], y: n[2], z: n[3] }),
      hop: () => {
        const e = ents.get(n[0])
        client.write('entity_teleport', { ...place(n[0], e.x + n[1], e.y + n[2], e.z + n[3]), x: n[1], y: n[2], z: n[3], flags: { x: true, y: true, z: true } })
      },
      dodge: () => { dodger = { id: n[0], side: 1 } },
      reach: () => client.write('entity_update_attributes', { entityId: client.id, properties: [{ key: 'player.entity_interaction_range', value: n[0], modifiers: [] }] }),
      tp: () => at(n[0], n[1], n[2], n[3]),
      block: () => {
        for (const one of rest(1).split(';')) {
          const [x, y, z, type] = one.split(' ').map(Number)
          blocks.push([x, y, z])
          client.write('block_change', { location: { x, y, z }, type })
        }
      },
      relogin: () => { ents.clear(); sendLogin(client); at(8.5, 64, 8.5) },
      world: () => {
        ents.clear()
        client.write('respawn', { worldState: { ...mcData.loginPacket.worldState, name: 'minecraft:' + a[0], hashedSeed: [0, 7] }, copyMetadata: 3 })
        sendFlatChunks(client)
        at(8.5, 64, 8.5)
      },
      menu: () => {
        client.write('open_window', { windowId: 7, inventoryType: 2, windowTitle: text('상점') })
        client.write('window_items', { windowId: 7, stateId: 1, items: Array(63).fill({ itemCount: 0 }), carriedItem: { itemCount: 0 } })
      },
      trade: () => {
        client.write('open_window', { windowId: 9, inventoryType: 19, windowTitle: text('주민') })
        client.write('trade_list', { windowId: 9, trades: [], villagerLevel: 1, experience: 0, isRegularVillager: true, canRestock: true })
      },
      kick: () => client.end('bye'),
      onlook: () => { onLook = rest(1) },
      onuse: () => { onUse = rest(1) },
      whisper: () => sendWhisper(client, cmd, a[0], rest(2)),
      die: () => die(client),
      later: () => setTimeout(() => safe(() => run(rest(2))), n[0] * 1000),
      crowd: () => {
        for (let i = 0; i < n[0]; i++) put('villager', 2000 + i, 0.5 + (i % 25) * 0.6, 64, 12 + Math.floor(i / 25) * 0.6)
        let k = 0
        crowd = setInterval(() => safe(() => { k++; for (let i = 0; i < 50; i++) step(2000 + i, k % 2 ? 0.1 : -0.1, 0) }), 100)
      },
      clear: () => {
        clearInterval(crowd)
        gone([...ents.keys()])
        for (const [x, y, z] of blocks) client.write('block_change', { location: { x, y, z }, type: 0 })
        blocks = []
        onLook = onUse = dodger = null
        times = []
      }
    }[cmd]
    if (cmd === 'stat') return say(`STAT n=${times.length} max=${busiest()} span=${times.length ? Math.round(times.at(-1) - times[0]) : 0}`)
    if (!did) return
    did()
    say(cmd.toUpperCase())
  }
  client.on('chat_message', (d) => safe(() => run(d.message)))
  client.on('end', () => clearInterval(crowd))

  safe(() => { sendFlatChunks(client); at(8.5, 64, 8.5) })
  setTimeout(() => safe(() => say('READY')), 800)
}
