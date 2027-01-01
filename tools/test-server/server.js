// 테스트용 마인크래프트 서버 (node-minecraft-protocol)
// node server.js <version> <port> [scenario]
// scenario: full (기본) = 1번째 접속: "already connected" 킥 / 2번째: 소켓 강제 끊기 / 3번째: 밴 킥
//           lobby = 접속은 그대로 두고 로비·잠수 자리를 오감 (lobby.js) / door = 문 우클릭 시험 (door.js) / npc = NPC 우클릭 시험 (npc.js) / window = 서버 창 그림 시험 (window.js) / course = 장애물·이동 패킷 세기 (course.js) / showcase = 스토어 스크린샷용 장면 (showcase.js) / stay = 계속 유지(채팅 명령 flood·say·click2·glyph·menu·menuclose·die — 웹 시험) / dupe = 중복 로그인 킥 / authkick = 정품 인증 실패 킥 / vitals = 체력·사망 / click = 클릭 채팅 / pack = 그림 글자 채팅(PACK_URL, 채팅 명령은 stay 와 같음)
const mc = require('minecraft-protocol')
const nbt = require('prismarine-nbt')
const crypto = require('crypto')

const [version, portStr, scenario = 'full'] = process.argv.slice(2)
const server = mc.createServer({
  'online-mode': false,
  encryption: true,
  host: process.env.HOST || '127.0.0.1', // 다른 주소로도 받을 때만 HOST=0.0.0.0 (tools/screenshots/link-host.sh)
  port: Number(portStr),
  version,
  compressionThreshold: 64,
  motd: process.env.MOTD || '§b잠수 테스트 서버',
  maxPlayers: Number(process.env.MAX_PLAYERS || 20),
  // 서버 목록에 보일 접속자 수를 바꾼다 (스크린샷용, ONLINE=37 처럼)
  // 서버 목록에 보일 아이콘 (스크린샷용, FAVICON=64x64 png 경로)
  favicon: process.env.FAVICON ? 'data:image/png;base64,' + require('fs').readFileSync(process.env.FAVICON).toString('base64') : undefined,
  beforePing: (res) => { if (process.env.ONLINE) res.players.online = Number(process.env.ONLINE); return res }
})
const mcData = require('minecraft-data')(server.version)
const nbtChat = mcData.supportFeature('chatPacketsUseNbtComponents')
const log = (...a) => console.log(`[srv ${version}]`, ...a)
const text = (s) => nbtChat ? nbt.comp({ text: nbt.string(s) }) : JSON.stringify({ text: s })
let joins = 0

server.on('listening', () => log('listening', portStr))
server.on('error', (e) => log('server error', e.message))

server.on('playerJoin', (client) => {
  joins++
  const n = joins
  log(`JOIN #${n}`, client.username, 'proto', client.protocolVersion)
  const counts = {}
  client.on('packet', (data, meta) => {
    counts[meta.name] = (counts[meta.name] || 0) + 1
    if (['keep_alive', 'tick_end', 'chunk_batch_received'].includes(meta.name)) return
    if (meta.name === 'position' && counts.position > 2) return
    log(`C->S #${n}`, meta.state, meta.name, JSON.stringify(data, (k, v) => typeof v === 'bigint' ? v.toString() : v).slice(0, 160))
  })
  // 명령어 자동완성 테스트: 입력의 첫 단어 자리에 후보를 돌려준다
  client.on('tab_complete', (data) => {
    const cmds = ['spawn', 'server', '잠수', 'warp']
    if (mcData.isNewerOrEqualTo('1.13')) {
      const text = data.text || ''
      const word = text.replace(/^\//, '')
      const matches = cmds.filter(c => c.startsWith(word)).map(c => ({ match: c, tooltip: undefined }))
      client.write('tab_complete', { transactionId: data.transactionId, start: text.startsWith('/') ? 1 : 0, length: word.length, matches })
    } else {
      const word = (data.text || '').replace(/^\//, '')
      client.write('tab_complete', { matches: cmds.filter(c => c.startsWith(word)).map(c => '/' + c) })
    }
  })
  client.on('end', (r) => log(`END #${n}`, r || '', 'counts', JSON.stringify(counts)))
  client.on('error', (e) => log(`ERR #${n}`, e.message))

  if (scenario === 'lobby') {
    // 접속은 그대로인데 서버가 로비로 옮기는 시험 (lobby.js): 로그인 패킷부터 스스로 보낸다
    safe(() => require('./lobby')({ mcData, sendChat, sendPosition, sendFlatChunks, safe, log })(client))
    return
  }
  try {
    sendLogin(client)
    sendPosition(client, 10.5, 64, -3.5)
  } catch (e) {
    log('login write failed', e.stack)
  }
  if (scenario === 'walk') {
    // 접속 걷기 시험: 평평한 땅(y 63 까지 돌)만 보내고 메뉴·텔포 없이 유지 (1.21.4 전용)
    safe(() => sendFlatChunks(client))
    client.on('position', (d) => log('pos', d.x.toFixed(2), d.y.toFixed(2), d.z.toFixed(2)))
    client.on('position_look', (d) => log('pos', d.x.toFixed(2), d.y.toFixed(2), d.z.toFixed(2)))
    return
  }
  if (scenario === 'knock') {
    // 넉백 시험 (1.21.4 전용): 청크보다 먼저 온 속도 → 남의 속도 → 내 속도 → 넉백 없는 폭발 → 넉백 있는 폭발 → 속도가 든 텔레포트.
    // 차례마다 채팅으로 알린다 (앱 하네스 `knock` 이 그때의 위치를 잰다). 받은 위치는 로그로
    const velocity = (id, x, y, z) => client.write('entity_velocity', { entityId: id, velocity: { x, y, z } })
    const at = (ms, fn) => setTimeout(() => safe(fn), ms)
    client.on('position', (d) => log('pos', d.x.toFixed(2), d.y.toFixed(2), d.z.toFixed(2)))
    client.on('position_look', (d) => log('pos', d.x.toFixed(2), d.y.toFixed(2), d.z.toFixed(2)))
    at(500, () => { velocity(client.id, 3200, 2886, 0); sendChat(client, 'KNOCK early') })
    at(1500, () => { sendFlatChunks(client); sendChat(client, 'KNOCK chunks') })
    at(3500, () => { velocity(client.id + 7, 8000, 0, 0); sendChat(client, 'KNOCK other') })
    at(5000, () => { velocity(client.id, 3200, 2886, 0); sendChat(client, 'KNOCK self') }) // 0.4, 0.3608, 0 = 보통의 피격 넉백
    at(8000, () => { sendExplosion(client, null); sendChat(client, 'KNOCK empty') })
    at(9500, () => { sendExplosion(client, [0, 0.3, 0.5]); sendChat(client, 'KNOCK boom') })
    at(12500, () => {
      client.write('position', { teleportId: tp++, x: 10.5, y: 64, z: -3.5, dx: 0.4, dy: 0, dz: 0, yaw: 90, pitch: 0, flags: {} })
      sendChat(client, 'KNOCK tp')
    })
    // 속도를 아주 자주 보내도(10ms 마다 1초) 앱이 초당 20번보다 빨리 움직이면 안 된다 → 그동안 받은 위치 수를 알린다
    at(15000, () => {
      let moves = 0
      const count = () => moves++
      client.on('position', count); client.on('position_look', count)
      let sent = 0
      const burst = setInterval(() => safe(() => { if (++sent > 100) clearInterval(burst); else velocity(client.id, 400, 0, 0) }), 10)
      setTimeout(() => safe(() => { clearInterval(burst); sendChat(client, `KNOCK rate ${moves}`) }), 1200)
    })
    return
  }
  if (scenario === 'sneakroof') {
    // 웅크림이 서버와 어긋나지 않는지 (1.21.4 전용): 머리 위 1.5칸에 천장이 있는 땅 — 서서는 못 있고 웅크려야 들어가는 높이.
    // 채팅 "relogin" = 프록시가 다른 서버로 옮긴 것처럼 로그인 패킷을 다시 보냄 (새 서버는 웅크림을 모른다), "die" = 체력 0
    let sneaking = false
    const set = (on) => { if (on !== sneaking) { sneaking = on; safe(() => sendChat(client, on ? 'SNEAK on' : 'SNEAK off')) } }
    client.on('entity_action', (d) => {
      if (d.actionId === 0 || d.actionId === 'start_sneaking') set(true)
      if (d.actionId === 1 || d.actionId === 'stop_sneaking') set(false)
    })
    client.on('chat_message', (d) => {
      if (d.message === 'relogin') safe(() => { sneaking = false; sendLogin(client); sendPosition(client, 10.5, 64, -3.5); sendChat(client, 'RELOGIN') })
      if (d.message === 'die') safe(() => { client.write('update_health', { health: 0, food: 20, foodSaturation: 5 }); sendChat(client, 'DIED') })
    })
    safe(() => sendFlatChunks(client, true))
    setTimeout(() => safe(() => sendChat(client, 'READY')), 800)
    return
  }
  if (scenario === 'sneak') {
    // 웅크리기 시험 (모든 버전): 웅크림이 바뀌면 채팅으로 돌려준다.
    // 1.21.6(프로토콜 771)부터는 플레이어 입력의 shift 로, 그 전에는 엔티티 동작 0(시작)/1(끝)로 온다
    const byInput = client.protocolVersion >= 771
    let sneaking = false
    const set = (on) => { if (on !== sneaking) { sneaking = on; safe(() => sendChat(client, on ? 'SNEAK on' : 'SNEAK off')) } }
    setTimeout(() => safe(() => sendChat(client, 'READY')), 800)
    client.on('entity_action', (d) => {
      if (byInput) return
      if (d.actionId === 0 || d.actionId === 'start_sneaking') set(true)
      if (d.actionId === 1 || d.actionId === 'stop_sneaking') set(false)
    })
    client.on('player_input', (d) => { if (byInput) set(!!(d.inputs && d.inputs.shift)) })
    return
  }
  if (scenario === 'door') {
    // 문 우클릭 시험 (door.js): 1.21.4 = 문이 있는 평평한 땅, 다른 버전 = 받은 우클릭·팔만 돌려줌
    require('./door')({ mcData, text, sendChat, sendPosition, sendFlatChunks, sendLogin, safe, log })(client)
    return
  }
  if (scenario === 'npc') {
    // NPC 우클릭 시험 (npc.js): 1.21.4 = 시키는 대로 NPC·사람을 세우고 받은 것을 돌려줌, 다른 버전 = 주민 하나를 세우고 받은 우클릭·팔만 돌려줌
    require('./npc')({ mcData, text, sendChat, sendFlatChunks, sendLogin, sendWhisper, die, safe })(client)
    return
  }
  if (scenario === 'window') {
    // 서버 창(1.21.6+ 다이얼로그)을 그림으로 보여 주기 시험 (window.js)
    require('./window')({ mcData, sendChat, sendLogin, sendPosition, sendResourcePack, openPackMenu, safe, log })(client)
    return
  }
  if (scenario === 'course') {
    // 이동 시험 (course.js, 1.21.4 전용): 장애물을 놓고 받은 이동 패킷을 센다
    require('./course')({ mcData, sendChat, sendPosition, sendFlatChunks, safe })(client)
    return
  }
  if (scenario === 'showcase') {
    // 스토어 스크린샷용 장면 (showcase.js, 1.21.4 전용)
    require('./showcase')({ mcData, nbt, text, sendChat, sendPosition, varint, safe, log })(client)
    return
  }
  if (scenario === 'drop') {
    // 아이템 버리기 시험: 인벤토리만 보내고, 받은 창 클릭을 채팅으로 돌려준다 (앱 하네스가 채팅으로 확인)
    setTimeout(() => safe(() => sendInventory(client)), 500)
    setTimeout(() => safe(() => sendChat(client, 'READY')), 800)
    client.on('window_click', (d) => {
      log(`CLICK window=${d.windowId} slot=${d.slot} button=${d.mouseButton} mode=${d.mode}`)
      safe(() => sendChat(client, `CLICK window=${d.windowId} slot=${d.slot} button=${d.mouseButton} mode=${d.mode}`))
    })
    return
  }
  setTimeout(() => safe(() => sendChat(client, '§a어서오세요 §e테스트 서버입니다')), 300)
  setTimeout(() => safe(() => sendPlayerChat(client, 'Steve', '반가워요')), 500)
  setTimeout(() => safe(() => sendResourcePack(client)), 700)
  setTimeout(() => safe(() => sendPosition(client, 100.5, 70, 100.5)), 1200) // 강제 텔포
  setTimeout(() => safe(() => sendPlayers(client)), 900)
  setTimeout(() => safe(() => openPackMenu(client)), 1500)
  setTimeout(() => safe(() => sendInventory(client)), 1000)
  setTimeout(() => safe(() => sendDialog(client)), 1800)
  client.on('window_click', (d) => {
    log(`MENU CLICK #${n} slot=${d.slot} window=${d.windowId}`)
    if (d.slot === 13) safe(() => { client.write('close_window', { windowId: 7 }); sendChat(client, '§a리소스팩이 적용되었습니다') })
  })
  if (scenario === 'stay' || scenario === 'pack') stayChat(client)

  if (scenario === 'full') {
    setTimeout(() => {
      if (n === 1) { log('>> kick already connected'); kick(client, 'You are already connected to this proxy!') }
      if (n === 2) { log('>> destroy socket'); client.socket.destroy() }
      if (n >= 3) { log('>> kick banned'); kick(client, '§cYou are banned from this server.') }
    }, 5000)
  }
  // dupe = 바닐라처럼 번역 키로 "다른 곳에서 같은 계정으로 접속" 킥 (앱은 재접속하지 않고 멈춰야 함)
  if (scenario === 'dupe') {
    setTimeout(() => { log('>> kick duplicate_login'); kickTranslate(client, 'multiplayer.disconnect.duplicate_login') }, 3000)
  }
  // authkick = 매번 "Failed to verify username!" 킥 (앱은 몇 번 다시 시도한 뒤 멈춰야 함)
  if (scenario === 'authkick') {
    setTimeout(() => { log('>> kick failed to verify'); kick(client, 'Failed to verify username!') }, 1000)
  }
  // pack = 리소스팩 그림 글자가 섞인 채팅 (PACK_URL 로 시험용 팩을 가리키고 실행). 기본 글꼴 U+E001, 전용 글꼴 server:rank U+E100, 한자 鱗(U+9C57)
  if (scenario === 'pack') {
    setTimeout(() => safe(() => sendGlyphChat(client)), 2000)
  }
  // click = 클릭할 수 있는 채팅 ([수락] 명령어 버튼 + 설명 글, 링크). 앱에서 누르면 동작해야 함
  if (scenario === 'click') {
    setTimeout(() => safe(() => {
      log('>> clickable chat')
      const json = { text: '', extra: [
        { text: '[수락]', color: 'green', clickEvent: { action: 'run_command', value: '/tpaccept' }, hoverEvent: { action: 'show_text', contents: { text: '눌러서 수락' } } },
        { text: ' 사이트: ' },
        { text: '열기', clickEvent: { action: 'open_url', value: 'https://example.com' } }
      ] }
      if (nbtChat) {
        const content = nbt.comp({ text: nbt.string(''), extra: nbt.list(nbt.comp([
          { text: nbt.string('[수락]'), color: nbt.string('green'), clickEvent: nbt.comp({ action: nbt.string('run_command'), value: nbt.string('/tpaccept') }), hoverEvent: nbt.comp({ action: nbt.string('show_text'), contents: nbt.comp({ text: nbt.string('눌러서 수락') }) }) },
          { text: nbt.string(' 사이트: ') },
          { text: nbt.string('열기'), clickEvent: nbt.comp({ action: nbt.string('open_url'), value: nbt.string('https://example.com') }) }
        ])) })
        client.write('system_chat', { content, isActionBar: false })
      } else if (mcData.isNewerOrEqualTo('1.19')) {
        client.write('system_chat', { content: JSON.stringify(json), isActionBar: false, type: 1, formattedMessage: JSON.stringify(json) })
      } else {
        client.write('chat', { message: JSON.stringify(json), position: 1, sender: '00000000-0000-0000-0000-000000000000' })
      }
    }), 2000)
  }
  // vitals = 체력·허기, 최대 체력 40(하트 20칸, 속성 수정치), 흡수 체력 4, 좀비에게 사망 (1.21.4 전용)
  if (scenario === 'vitals') {
    const eid = (mcData.loginPacket && mcData.loginPacket.entityId) || 0
    setTimeout(() => safe(() => {
      log('>> vitals')
      client.write('update_health', { health: 31.5, food: 17, foodSaturation: 2.5 })
      client.write('entity_update_attributes', {
        entityId: eid,
        properties: [{ key: 'generic.max_health', value: 20, modifiers: [{ uuid: 'test:bonus', amount: 20, operation: 0 }] }]
      })
      client.write('entity_metadata', { entityId: eid, metadata: [{ key: 15, type: 'float', value: 4 }] })
    }), 2000)
    setTimeout(() => safe(() => {
      log('>> death by zombie')
      const msg = nbt.comp({
        translate: nbt.string('death.attack.mob'),
        with: nbt.list(nbt.comp([{ text: nbt.string(client.username) }, { translate: nbt.string('entity.minecraft.zombie') }]))
      })
      client.write('update_health', { health: 0, food: 17, foodSaturation: 2.5 })
      client.write('death_combat_event', { playerId: eid, message: msg })
    }), 3500)
  }
})

function safe (fn) { try { fn() } catch (e) { log('write error', e.message) } }

function sendLogin (client) {
  if (mcData.loginPacket) {
    const lp = mcData.loginPacket
    client.write('login', {
      ...lp,
      entityId: client.id,
      isHardcore: false,
      gameMode: 0,
      previousGameMode: 1,
      worldName: 'minecraft:overworld',
      hashedSeed: [0, 0],
      maxPlayers: 20,
      viewDistance: 10,
      reducedDebugInfo: false,
      enableRespawnScreen: true,
      isDebug: false,
      isFlat: false,
      enforcesSecureChat: false
    })
  } else {
    client.write('login', {
      entityId: client.id, gameMode: 0, dimension: 0, difficulty: 1, maxPlayers: 20, levelType: 'default', reducedDebugInfo: false
    })
  }
}

function varint (v) { const b = []; do { let x = v & 0x7f; v >>>= 7; if (v) x |= 0x80; b.push(x) } while (v); return b }
/** 1.21.4 청크: 구역 24개, 아래 8개(y -64~63)는 돌(1번), 나머지는 공기. 팔레트 한 가지 값 형식 */
function sendFlatChunks (client, ceiling) {
  const sec = (block) => [...(block ? [0x10, 0x00] : [0, 0]), 0, ...varint(block), 0, 0, ...varint(0), 0]
  // 천장: y 65 한 층이 윗 반 블록(아랫면 65.5 → 땅과의 틈 1.5칸). 팔레트 2개(공기, 반 블록)·칸마다 4비트, 한 줄(x 16칸)이 long 하나
  const roof = () => {
    const out = [0x01, 0x00, 4, ...varint(2), ...varint(0), ...varint(mcData.blocksByName.stone_slab.minStateId + 1), ...varint(256)]
    for (let row = 0; row < 256; row++) for (let b = 0; b < 8; b++) out.push(row >= 16 && row < 32 ? 0x11 : 0)
    out.push(0, ...varint(0), 0)
    return out
  }
  const data = []
  for (let i = 0; i < 24; i++) data.push(...(ceiling && i === 8 ? roof() : sec(i < 8 ? 1 : 0)))
  const buf = Buffer.from(data)
  for (let cx = -2; cx <= 2; cx++) for (let cz = -2; cz <= 2; cz++) {
    client.write('map_chunk', { x: cx, z: cz, heightmaps: { type: 'compound', name: '', value: {} }, chunkData: buf, blockEntities: [],
      skyLightMask: [], blockLightMask: [], emptySkyLightMask: [], emptyBlockLightMask: [], skyLight: [], blockLight: [] })
  }
}

// 폭발 (1.21.4): 위치 + 플레이어 넉백(없을 수 있음) + 파티클 + 소리. 파티클을 라이브러리로 쓰기 번거로워 바이트로 만든다
function sendExplosion (client, knock) {
  const f64 = (v) => { const b = Buffer.alloc(8); b.writeDoubleBE(v); return [...b] }
  const bytes = [...varint(0x21), ...f64(10.5), ...f64(64), ...f64(-3.5)]
  if (knock) bytes.push(1, ...knock.flatMap(f64)); else bytes.push(0)
  bytes.push(...varint(mcData.particlesByName.explosion.id), ...varint(1)) // 추가 값이 없는 파티클, 소리 = 등록 번호 0
  client.writeRaw(Buffer.from(bytes))
}

let tp = 1
function sendPosition (client, x, y, z) {
  const ver = mcData.version
  if (mcData.isNewerOrEqualTo('1.21.2')) {
    client.write('position', { teleportId: tp++, x, y, z, dx: 0, dy: 0, dz: 0, yaw: 90, pitch: 0, flags: {} })
  } else if (mcData.isNewerOrEqualTo('1.9')) {
    client.write('position', { x, y, z, yaw: 90, pitch: 0, flags: 0, teleportId: tp++, dismountVehicle: false })
  } else {
    client.write('position', { x, y, z, yaw: 90, pitch: 0, flags: 0 })
  }
  void ver
}

// stay 장면의 채팅 명령 (웹 시험 web-test.js): flood N = "물고기 1" … "물고기 N" (N 은 5000까지, 50ms 에 100줄씩 — 한꺼번에 보내면
// 클라우드의 실시간 연결 대기열(4,000개)이 넘쳐 연결이 끊기고 줄이 빠진다), say 이름 글 = "<이름> 글",
// click2 = 누르는 채팅 [실행](run_command "/tpaccept")·[넣기](슬래시 없는 run_command "hello there"), glyph = 그림 글자 줄(pack 장면의 줄)을 다시 보냄,
// menu [제목] = 리소스팩 적용 메뉴를 다시 띄움(제목을 주면 그 제목으로), menuclose = 서버가 메뉴를 닫음,
// die = 좀비에게 사망 (1.20.3 이상 — 체력은 되살아나기를 누르면 다시 20),
// raw 글 = 그 글 그대로 한 줄, whisper 이름 글·whisperto 이름 글 = 바닐라의 받은·보낸 귓말(채팅 종류로), whisper2 = 서명 없는 것으로 (1.21.4)
function stayChat (client) {
  let gone = false
  client.on('end', () => { gone = true })
  client.on('chat_message', (d) => {
    const msg = String(d.message || '')
    const [cmd, ...rest] = msg.split(' ')
    if (cmd === 'flood') {
      const n = Math.min(5000, Math.max(0, parseInt(rest[0], 10) || 0))
      let i = 0
      const batch = () => safe(() => {
        for (let k = 0; k < 100 && i < n; k++) sendChat(client, '물고기 ' + (++i))
        if (i < n && !gone) setTimeout(batch, 50)
      })
      batch()
    } else if (cmd === 'say' && rest.length >= 2) {
      safe(() => sendChat(client, `<${rest[0]}> ${rest.slice(1).join(' ')}`))
    } else if (cmd === 'raw') {
      safe(() => sendChat(client, rest.join(' ')))
    } else if (['whisper', 'whisperto', 'whisper2'].includes(cmd) && rest.length >= 2) {
      safe(() => sendWhisper(client, cmd, rest[0], rest.slice(1).join(' ')))
    } else if (msg === 'click2') {
      safe(() => sendClick2(client))
    } else if (msg === 'glyph') {
      safe(() => sendGlyphChat(client))
    } else if (cmd === 'menu') {
      safe(() => openPackMenu(client, rest.length ? rest.join(' ') : undefined))
    } else if (msg === 'menuclose') {
      safe(() => client.write('close_window', { windowId: 7 }))
    } else if (msg === 'die' && nbtChat) {
      die(client)
    }
  })
}

/** 좀비에게 사망 (1.20.3 이상). 2초 뒤 체력이 돌아온다 */
function die (client) {
  safe(() => {
    client.write('update_health', { health: 0, food: 20, foodSaturation: 5 })
    client.write('death_combat_event', { playerId: (mcData.loginPacket && mcData.loginPacket.entityId) || 0, message: nbt.comp({
      translate: nbt.string('death.attack.mob'),
      with: nbt.list(nbt.comp([{ text: nbt.string(client.username) }, { translate: nbt.string('entity.minecraft.zombie') }]))
    }) })
  })
  setTimeout(() => { if (!client.ended) safe(() => client.write('update_health', { health: 20, food: 20, foodSaturation: 5 })) }, 2000)
}

/** JSON 채팅 → 1.20.3+ 의 NBT 채팅: 글자 = string, 참거짓 = byte, 정수 = int, 목록(extra·with) = compound 목록 */
function chatNbt (v) {
  if (typeof v === 'string') return nbt.string(v)
  if (typeof v === 'boolean') return nbt.byte(v ? 1 : 0)
  if (typeof v === 'number') return Number.isInteger(v) ? nbt.int(v) : nbt.float(v)
  if (Array.isArray(v)) return nbt.list(nbt.comp(v.map((e) => (typeof e === 'string' ? { text: nbt.string(e) } : chatFields(e)))))
  return nbt.comp(chatFields(v))
}
function chatFields (o) {
  const out = {}
  for (const [k, val] of Object.entries(o)) out[k] = chatNbt(val)
  return out
}

/**
 * 리소스팩 그림 글자가 섞인 채팅 한 줄: 기본 글꼴 U+E001, 한자 鱗(U+9C57 — 팩이 그림으로 바꿈), 전용 글꼴 server:rank 의 금색 U+E100.
 * GLYPH_JSON=<파일> 이면 그 파일의 JSON 채팅을 그대로 보낸다 (다른 서버의 줄을 그 서버의 팩(PACK_URL)과 함께 다시 보기 — 3.9.2)
 */
function sendGlyphChat (client) {
  log('>> glyph chat')
  if (process.env.GLYPH_JSON) {
    const custom = JSON.parse(require('fs').readFileSync(process.env.GLYPH_JSON, 'utf8'))
    if (nbtChat) client.write('system_chat', { content: chatNbt(custom), isActionBar: false })
    else if (mcData.isNewerOrEqualTo('1.19')) client.write('system_chat', { content: JSON.stringify(custom), isActionBar: false, type: 1, formattedMessage: JSON.stringify(custom) })
    else client.write('chat', { message: JSON.stringify(custom), position: 1, sender: '00000000-0000-0000-0000-000000000000' })
    return
  }
  const json = { text: '\ue001[VIP] 철수 \u9c57', extra: [{ text: '\ue100', font: 'server:rank', color: 'gold' }, { text: ' 안녕' }] }
  if (nbtChat) {
    const content = nbt.comp({ text: nbt.string('\ue001[VIP] 철수 \u9c57'), extra: nbt.list(nbt.comp([
      { text: nbt.string('\ue100'), font: nbt.string('server:rank'), color: nbt.string('gold') }, { text: nbt.string(' 안녕') }])) })
    client.write('system_chat', { content, isActionBar: false })
  } else if (mcData.isNewerOrEqualTo('1.19')) {
    client.write('system_chat', { content: JSON.stringify(json), isActionBar: false, type: 1, formattedMessage: JSON.stringify(json) })
  } else {
    client.write('chat', { message: JSON.stringify(json), position: 1, sender: '00000000-0000-0000-0000-000000000000' })
  }
}

function sendClick2 (client) {
  const part = (label, cmd) => ({ text: label, color: 'aqua', clickEvent: { action: 'run_command', value: cmd } })
  const json = { text: '', extra: [part('[실행]', '/tpaccept'), { text: ' ' }, part('[넣기]', 'hello there')] }
  if (nbtChat) {
    const p = (label, cmd) => ({ text: nbt.string(label), color: nbt.string('aqua'), clickEvent: nbt.comp({ action: nbt.string('run_command'), value: nbt.string(cmd) }) })
    const content = nbt.comp({ text: nbt.string(''), extra: nbt.list(nbt.comp([p('[실행]', '/tpaccept'), { text: nbt.string(' ') }, p('[넣기]', 'hello there')])) })
    client.write('system_chat', { content, isActionBar: false })
  } else if (mcData.isNewerOrEqualTo('1.19')) {
    client.write('system_chat', { content: JSON.stringify(json), isActionBar: false, type: 1, formattedMessage: JSON.stringify(json) })
  } else {
    client.write('chat', { message: JSON.stringify(json), position: 1, sender: '00000000-0000-0000-0000-000000000000' })
  }
}

function sendChat (client, s) {
  if (mcData.isNewerOrEqualTo('1.19')) {
    client.write('system_chat', { content: text(s), isActionBar: false, type: 1, formattedMessage: JSON.stringify({ text: s }) })
  } else {
    client.write('chat', { message: JSON.stringify({ text: s }), position: 1, sender: '00000000-0000-0000-0000-000000000000' })
  }
}

/** 바닐라 /msg 가 보내는 것: 채팅 종류 = minecraft:chat_type 레지스트리의 msg_command_incoming / _outgoing */
function sendWhisper (client, cmd, name, msg) {
  const types = mcData.loginPacket.dimensionCodec['minecraft:chat_type'].entries.map((e) => e.key)
  const type = { chatType: types.indexOf(cmd === 'whisperto' ? 'minecraft:msg_command_outgoing' : 'minecraft:msg_command_incoming') }
  if (cmd === 'whisper2') return client.write('profileless_chat', { message: text(msg), type, name: text(name), target: undefined })
  client.write('player_chat', {
    globalIndex: 0,
    senderUuid: '11111111-2222-3333-4444-555555555555',
    index: 0,
    signature: undefined,
    plainMessage: msg,
    timestamp: BigInt(Date.now()),
    salt: 0n,
    previousMessages: [],
    unsignedChatContent: undefined,
    filterType: 0,
    type,
    networkName: text(cmd === 'whisperto' ? client.username : name),
    networkTargetName: cmd === 'whisperto' ? text(name) : undefined
  })
}

function sendPlayerChat (client, name, msg) {
  if (!mcData.isNewerOrEqualTo('1.21.2')) return
  client.write('player_chat', {
    globalIndex: 0,
    senderUuid: '11111111-2222-3333-4444-555555555555',
    index: 0,
    signature: undefined,
    plainMessage: msg,
    timestamp: BigInt(Date.now()),
    salt: 0n,
    previousMessages: [],
    unsignedChatContent: undefined,
    filterType: 0,
    type: { chatType: 1 },
    networkName: text(name),
    networkTargetName: undefined
  })
}

// 탭 목록 테스트: 스킨 있는 정품 플레이어 1명 + 색 이름 1명 + 목록 위/아래 문구
function sendPlayers (client) {
  const skin = Buffer.from(JSON.stringify({ textures: { SKIN: { url: 'http://textures.minecraft.net/texture/1a4af718455d4aab528e7a61f86fa25e6a369d1768dcb13f7df319a713eb810b' } } })).toString('base64')
  const people = [
    { uuid: '069a79f4-44e9-4726-a5be-fca90e38aaf5', name: 'Notch', props: [{ name: 'textures', value: skin, signature: undefined }], ping: 42, display: null },
    { uuid: '22222222-3333-4444-5555-666666666666', name: 'Jamsu_Kim', props: [], ping: 120, display: '§6[VIP] §fJamsu_Kim' }
  ]
  if (mcData.isNewerOrEqualTo('1.21.4')) {
    client.write('player_info', {
      action: { add_player: true, update_listed: true, update_latency: true, update_display_name: true },
      data: people.map(p => ({ uuid: p.uuid, player: { name: p.name, properties: p.props }, listed: 1, latency: p.ping, displayName: p.display ? text(p.display) : undefined }))
    })
    client.write('playerlist_header', { header: text('§b§l잠수 테스트 서버'), footer: text('§7접속자 2명') })
  } else if (!mcData.isNewerOrEqualTo('1.19.3')) {
    client.write('player_info', {
      action: 0,
      data: people.map(p => ({ uuid: p.uuid, name: p.name, properties: p.props, gamemode: 0, ping: p.ping, displayName: p.display ? JSON.stringify({ text: p.display }) : undefined }))
    })
    client.write('playerlist_header', { header: JSON.stringify({ text: '§b§l잠수 테스트 서버' }), footer: JSON.stringify({ text: '§7접속자 2명' }) })
  }
}

// 1.21.6+ 대화창(dialog): 최신 서버가 리소스팩 안내 등에 쓰는 창
// 주의: node-minecraft-protocol 이 직접 넣은 대화창의 첫 바이트를 가끔 쓰레기 값으로 보내서 가끔 실패한다 (테스트 서버 쪽 문제)
function sendDialog (client) {
  if (!mcData.isNewerOrEqualTo('1.21.6')) return
  const t = (s) => nbt.comp({ text: nbt.string(s) })
  client.write('show_dialog', { dialog: { data: nbt.comp({
    type: nbt.string('minecraft:notice'),
    title: t('리소스팩 적용 안내'),
    body: nbt.list(nbt.comp([{ type: nbt.string('minecraft:plain_message'), contents: t('리소스팩을 적용해야 움직일 수 있습니다') }])),
    action: nbt.comp({ label: t('적용하기'), action: nbt.comp({ type: nbt.string('minecraft:run_command'), command: nbt.string('rp apply') }) })
  }) } })
}

// 인벤토리 보기 테스트: 핫바에 다이아 검, 머리에 철 투구, 가방에 리소스팩 글꼴 이름 아이템
function sendInventory (client) {
  if (mcData.isNewerOrEqualTo('1.21.4')) {
    const it = n => mcData.itemsByName[n].id
    const items = Array(46).fill({ itemCount: 0 })
    items[36] = { itemCount: 1, itemId: it('diamond_sword'), addedComponentCount: 0, removedComponentCount: 0, components: [], removeComponents: [] }
    items[5] = { itemCount: 1, itemId: it('iron_helmet'), addedComponentCount: 0, removedComponentCount: 0, components: [], removeComponents: [] }
    items[9] = { itemCount: 3, itemId: it('paper'), addedComponentCount: 1, removedComponentCount: 0,
      components: [{ type: 'custom_name', data: nbt.comp({ text: nbt.string('\ue001'), font: nbt.string('dos:icons') }) }], removeComponents: [] }
    client.write('window_items', { windowId: 0, stateId: 1, items, carriedItem: { itemCount: 0 } })
    client.write('set_player_inventory', { slotId: 1, contents: { itemCount: 64, itemId: it('cobblestone'), addedComponentCount: 0, removedComponentCount: 0, components: [], removeComponents: [] } })
    client.write('held_item_slot', { slot: 1 })
  } else if (!mcData.isNewerOrEqualTo('1.13')) {
    const items = Array(46).fill({ blockId: -1 })
    items[36] = { blockId: 276, itemCount: 1, itemDamage: 0 }
    items[5] = { blockId: 306, itemCount: 1, itemDamage: 0 }
    items[37] = { blockId: 4, itemCount: 64, itemDamage: 0 }
    client.write('window_items', { windowId: 0, items })
    client.write('held_item_slot', { slot: 1 })
  }
}

// 도스온라인처럼 접속하면 리소스팩 적용 메뉴(상자 GUI)를 띄운다. 13번 칸을 누르면 적용
function openPackMenu (client, title = '§2리소스팩 적용') {
  if (mcData.isNewerOrEqualTo('1.21.4')) {
    client.write('open_window', { windowId: 7, inventoryType: 2, windowTitle: text(title) })
    const lime = mcData.itemsByName.lime_concrete.id
    const red = mcData.itemsByName.red_concrete.id
    const mk = (id, name, lore) => ({ itemCount: 1, itemId: id, addedComponentCount: 2, removedComponentCount: 0,
      components: [{ type: 'custom_name', data: text(name) }, { type: 'lore', data: lore.map(l => text(l)) }], removeComponents: [] })
    const items = Array(27 + 36).fill({ itemCount: 0 })
    items[11] = mk(red, '§c취소', ['§7접속을 끊습니다'])
    items[13] = mk(lime, '§a리소스팩 적용하기', ['§7클릭하면 리소스팩이 적용됩니다'])
    client.write('window_items', { windowId: 7, stateId: 1, items, carriedItem: { itemCount: 0 } })
  } else if (!mcData.isNewerOrEqualTo('1.13')) {
    client.write('open_window', { windowId: 7, inventoryType: 'minecraft:chest', windowTitle: JSON.stringify({ text: title }), slotCount: 27 })
    const mk = (dmg, name, lore) => ({ blockId: 251, itemCount: 1, itemDamage: dmg, nbtData: { type: 'compound', name: '', value: { display: { type: 'compound', value: {
      Name: { type: 'string', value: name }, Lore: { type: 'list', value: { type: 'string', value: lore } } } } } } })
    const items = Array(27 + 36).fill({ blockId: -1 })
    items[11] = mk(14, '§c취소', ['§7접속을 끊습니다'])
    items[13] = mk(5, '§a리소스팩 적용하기', ['§7클릭하면 리소스팩이 적용됩니다'])
    client.write('window_items', { windowId: 7, items })
  }
}

// 리소스팩 주소 (PACK_URL 환경변수로 바꿀 수 있음 — pack 시나리오에서 시험용 팩 서버를 가리킴).
// 기본은 받을 수 없는 내 컴퓨터의 9번 포트: 클라우드(3.5.0~)가 그림 글자를 받으러 바깥 주소(example.com)로 나가지 않게
const PACK_URL = process.env.PACK_URL || 'http://127.0.0.1:9/pack.zip'
const PACK_HASH = process.env.PACK_HASH || 'a'.repeat(40)

function sendResourcePack (client) {
  if (mcData.isNewerOrEqualTo('1.20.3')) {
    client.write('add_resource_pack', {
      uuid: crypto.randomUUID(), url: PACK_URL, hash: PACK_HASH, forced: true, promptMessage: undefined
    })
  } else {
    client.write('resource_pack_send', { url: PACK_URL, hash: PACK_HASH })
  }
}

function kickTranslate (client, key) {
  const reason = nbtChat ? nbt.comp({ translate: nbt.string(key) }) : JSON.stringify({ translate: key })
  client.write('kick_disconnect', { reason })
  setTimeout(() => client.end(), 100)
}

function kick (client, s) {
  const reason = nbtChat ? text(s) : JSON.stringify({ text: s })
  client.write('kick_disconnect', { reason })
  setTimeout(() => client.end(), 100)
}
