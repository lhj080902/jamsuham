// 문 우클릭 시험 장면 (server.js 의 door). 설계: docs/superpowers/specs/2026-12-04-door-interaction-design.md
//
// 1.21.4: 평평한 땅(y 63 까지 돌) + 북쪽을 보는 닫힌 문 셋 — 나무 문 A(10, 64~65, -6)·철문 B(16, …)·벽 뒤 나무 문 C(4, …, 벽 4, 64~65, -5).
//   처음 자리 (10.5, 64, -3.5) = 문 A 판(z -5)까지 1.5칸. 인벤토리: 핫바 0 돌·1 흙, 든 칸 0 (주 손에 블록).
//   받은 것을 채팅으로 돌려준다: 회전이 바뀌면 "LOOK yaw pitch n=우클릭 뒤 받은 이동 패킷 수", 우클릭 "USE x y z 면 cx cy cz 손 순번",
//   팔 "SWING 손", 든 칸 "HELD 칸". 나무 문은 실제 게임처럼 여닫고("DOOR open|closed"), 철문은 그냥은 안 열리고("DOOR denied")
//   채팅 lock 뒤에는 열린다(잠금 표지판 플러그인 흉내).
//   채팅 명령: tp home|iron|wall|far, lock, fill(핫바 가득), offhand(왼손에 횃불), reset(인벤토리 처음대로), menu(상자 창),
//   reach N(블록 리치 속성), relogin(로그인 패킷을 다시 보냄 = 프록시가 다른 서버로 옮김), count(1초 동안 받은 이동·우클릭 수),
//   tpnext(다음 든 칸 바꾸기를 받으면 바로 텔레포트), breaknext(다음 회전을 받으면 문 A 를 없앰), doors(문을 처음대로),
//   menugive·menucontent·menuempty(상자 메뉴를 열고 바로 닫음 — 메뉴가 열려 있는 동안 서버는 내 인벤토리 변화도 메뉴 창 번호로 보낸다:
//   칸 하나(set_slot)로 핫바 2 에 조약돌 / 전체(window_items)에 조약돌 / 아래쪽 36칸을 비워서 보냄),
//   fillall(핫바와 가방 가득), lockinv(인벤토리 클릭을 막음 — 바꾸지 않고 전체를 다시 보냄, Paper 가 막을 때처럼),
//   muteinv(인벤토리 클릭에 답하지 않음), inv(서버 쪽 핫바 0·가방 9 를 "INV h0=… b9=…" 로),
//   menuonuse(다음 우클릭을 받으면 상자 메뉴를 염 "MENUOPENED"), tponswap(다음 숫자 키 바꾸기를 적용한 뒤 바로 텔레포트 "TP swap")
//   인벤토리 창 클릭은 "CLICK window=… slot=… button=… mode=…", 창 닫기는 "CLOSE 창" 으로 돌려주고, 숫자 키 바꾸기(SWAP)는
//   실제 서버처럼 적용한 뒤 바뀐 두 칸을 set_slot 으로 다시 보낸다 (클라이언트가 바뀐 칸을 적어 보내지 않으므로)
// 다른 버전: 이 서버가 그 버전의 청크를 못 만들어서 받은 우클릭·팔만 돌려준다 (harness doorvia)
module.exports = ({ mcData, text, sendChat, sendPosition, sendFlatChunks, sendLogin, safe, log }) => (client) => {
  const full = mcData.version.minecraftVersion === '1.21.4'
  const f = (v) => (typeof v === 'number' ? v.toFixed(2) : String(v))
  const ready = () => safe(() => sendChat(client, 'READY'))

  client.on('block_place', (d) => safe(() => {
    const { x, y, z } = d.location
    sendChat(client, `USE ${x} ${y} ${z} ${d.direction} ${f(d.cursorX)} ${f(d.cursorY)} ${f(d.cursorZ)} ${d.hand ?? '-'} ${d.sequence ?? '-'}`)
    if (full) onUse(d, x, y, z)
  }))
  client.on('arm_animation', (d) => safe(() => sendChat(client, `SWING ${d.hand ?? 0}`)))
  if (!full) {
    setTimeout(ready, 800)
    return
  }

  // ---------------------------------------------------------------- 1.21.4 장면
  const PLACES = { home: [10.5, 64, -3.5], iron: [16.5, 64, -3.5], wall: [4.5, 64, -3.5], far: [10.5, 64, 0.5] }
  // 문 상태 번호: 첫 번호 + facing(북 0)×16 + half(윗칸 0)×8 + hinge(왼쪽 0)×4 + open(참 0)×2 + powered(거짓 1)
  const doorState = (name, upper, open) => mcData.blocksByName[name].minStateId + (upper ? 0 : 8) + (open ? 0 : 2) + 1
  const STONE = mcData.blocksByName.stone.minStateId
  const doors = () => [
    { name: 'oak_door', x: 10, z: -6, open: false, hand: true },
    { name: 'iron_door', x: 16, z: -6, open: false, hand: false },
    { name: 'oak_door', x: 4, z: -6, open: false, hand: true }
  ]
  let list = doors()
  let locked = false
  let held = 0
  let stateId = 1
  let lastRot = null
  let movesSinceUse = 0
  let tpOnHeld = false
  let breakOnLook = false
  let counting = null
  let menuOnUse = false
  let tpOnSwap = false

  const block = (x, y, z, type) => client.write('block_change', { location: { x, y, z }, type })
  const put = (d) => {
    block(d.x, 64, d.z, doorState(d.name, false, d.open))
    block(d.x, 65, d.z, doorState(d.name, true, d.open))
  }
  const item = (n) => ({ itemCount: 64, itemId: mcData.itemsByName[n].id, addedComponentCount: 0, removedComponentCount: 0, components: [], removeComponents: [] })
  const nameOf = (s) => (s && s.itemCount > 0 ? mcData.items[s.itemId].name : '-')
  // 서버 쪽 내 인벤토리 (창 0 칸 번호): 핫바 36~44, 가방 9~35, 왼손 45
  let inv = []
  let invMode = 'ok' // ok | lock | mute
  const sendInv = () => client.write('window_items', { windowId: 0, stateId: stateId++, items: inv, carriedItem: { itemCount: 0 } })
  const inventory = (fill, offhand, bag) => {
    inv = Array(46).fill({ itemCount: 0 })
    inv[36] = item('stone')
    inv[37] = item('dirt')
    if (fill) for (let i = 38; i <= 44; i++) inv[i] = item('cobblestone')
    if (bag) for (let i = 9; i <= 35; i++) inv[i] = item('cobblestone')
    if (offhand) inv[45] = item('torch')
    sendInv()
  }

  // 상자 3줄 메뉴(창 7): 0~26 = 상자, 27~53 = 가방(창 0 의 9~35), 54~62 = 핫바(창 0 의 36~44)
  const menuWithInventory = (kind) => {
    client.write('open_window', { windowId: 7, inventoryType: 2, windowTitle: text('상자') })
    const items = Array(27 + 36).fill({ itemCount: 0 })
    if (kind !== 'menuempty') { items[54] = item('stone'); items[55] = item('dirt') }
    if (kind === 'menucontent') items[56] = item('cobblestone')
    client.write('window_items', { windowId: 7, stateId: stateId++, items, carriedItem: { itemCount: 0 } })
    if (kind === 'menugive') client.write('set_slot', { windowId: 7, stateId: stateId++, slot: 56, item: item('cobblestone') })
    client.write('close_window', { windowId: 7 })
  }

  function onUse (d, x, y, z) {
    movesSinceUse = 0
    if (counting) counting.uses++
    client.write('acknowledge_player_digging', { sequenceId: d.sequence })
    const door = list.find((o) => o.x === x && o.z === z && (y === 64 || y === 65))
    if (!door) return
    if (door.hand || locked) {
      door.open = !door.open
      put(door)
      sendChat(client, `DOOR ${door.open ? 'open' : 'closed'}`)
    } else {
      put(door) // 실제 서버처럼 누른 칸을 다시 보내 준다
      sendChat(client, 'DOOR denied')
    }
    if (menuOnUse) {
      menuOnUse = false
      client.write('open_window', { windowId: 7, inventoryType: 2, windowTitle: text('상자') })
      sendChat(client, 'MENUOPENED')
    }
  }

  const moved = (d) => safe(() => {
    movesSinceUse++
    if (counting) counting.moves++
    if (d.yaw === undefined) return
    const rot = `${d.yaw.toFixed(1)} ${d.pitch.toFixed(1)}`
    if (rot === lastRot) return
    lastRot = rot
    sendChat(client, `LOOK ${rot} n=${movesSinceUse}`)
    if (breakOnLook) {
      breakOnLook = false
      block(10, 64, -6, 0)
      block(10, 65, -6, 0)
      sendChat(client, 'BROKE')
    }
  })
  client.on('window_click', (d) => safe(() => {
    sendChat(client, `CLICK window=${d.windowId} slot=${d.slot} button=${d.mouseButton} mode=${d.mode}`)
    if (d.windowId !== 0 || d.mode !== 2 || d.mouseButton < 0 || d.mouseButton > 8 || !(d.slot >= 9 && d.slot <= 44)) return
    if (invMode === 'mute') return
    if (invMode === 'lock') { sendInv(); return }
    const h = 36 + d.mouseButton
    const a = inv[d.slot]
    inv[d.slot] = inv[h]
    inv[h] = a
    client.write('set_slot', { windowId: 0, stateId: stateId++, slot: d.slot, item: inv[d.slot] })
    client.write('set_slot', { windowId: 0, stateId: stateId++, slot: h, item: inv[h] })
    if (tpOnSwap) {
      tpOnSwap = false
      sendPosition(client, ...PLACES.iron)
      sendChat(client, 'TP swap')
    }
  }))
  client.on('close_window', (d) => safe(() => sendChat(client, `CLOSE ${d.windowId}`)))
  client.on('position', moved)
  client.on('position_look', moved)
  client.on('look', moved)
  // 웅크림이 바뀌면 "SNEAK on|off" (클라우드 웹의 웅크리기 시험, server.js 의 sneak 장면과 같은 방식 — 1.21.4 는 엔티티 동작으로 온다)
  let sneaking = false
  const setSneak = (on) => { if (on !== sneaking) { sneaking = on; safe(() => sendChat(client, on ? 'SNEAK on' : 'SNEAK off')) } }
  client.on('entity_action', (d) => {
    if (d.actionId === 0 || d.actionId === 'start_sneaking') setSneak(true)
    if (d.actionId === 1 || d.actionId === 'stop_sneaking') setSneak(false)
  })
  client.on('held_item_slot', (d) => safe(() => {
    held = d.slotId
    sendChat(client, `HELD ${held}`)
    if (tpOnHeld) {
      tpOnHeld = false
      sendPosition(client, ...PLACES.iron)
      sendChat(client, 'TP')
    }
  }))
  client.on('chat_message', (d) => safe(() => {
    const [cmd, arg] = d.message.split(' ')
    if (cmd === 'tp' && PLACES[arg]) { sendPosition(client, ...PLACES[arg]); sendChat(client, `TP ${arg}`) }
    if (cmd === 'lock') { locked = true; sendChat(client, 'LOCKED') }
    if (cmd === 'fill') { inventory(true, false, false); sendChat(client, 'FILLED') }
    if (cmd === 'fillall') { inventory(true, false, true); sendChat(client, 'FILLALL') }
    if (cmd === 'offhand') { inventory(false, true, false); sendChat(client, 'OFFHAND') }
    if (cmd === 'reset') { invMode = 'ok'; inventory(false, false, false); sendChat(client, 'RESET') }
    if (cmd === 'lockinv') { invMode = 'lock'; sendChat(client, 'LOCKINV') }
    if (cmd === 'muteinv') { invMode = 'mute'; sendChat(client, 'MUTEINV') }
    if (cmd === 'inv') sendChat(client, `INV h0=${nameOf(inv[36])} b9=${nameOf(inv[9])}`)
    if (cmd === 'menuonuse') { menuOnUse = true; sendChat(client, 'MENUONUSE') }
    if (cmd === 'tponswap') { tpOnSwap = true; sendChat(client, 'TPONSWAP') }
    if (cmd === 'menu') { client.write('open_window', { windowId: 7, inventoryType: 2, windowTitle: text('상자') }); sendChat(client, 'MENU') }
    if (cmd === 'reach') {
      client.write('entity_update_attributes', { entityId: client.id, properties: [{ key: 'player.block_interaction_range', value: Number(arg), modifiers: [] }] })
      sendChat(client, `REACH ${arg}`)
    }
    if (cmd === 'relogin') { sendLogin(client); sendPosition(client, ...PLACES.home); sendChat(client, 'RELOGIN') }
    if (cmd === 'count') {
      counting = { moves: 0, uses: 0 }
      setTimeout(() => safe(() => { sendChat(client, `COUNT moves=${counting.moves} uses=${counting.uses}`); counting = null }), 1000)
    }
    if (cmd === 'tpnext') { tpOnHeld = true; sendChat(client, 'TPNEXT') }
    if (cmd === 'breaknext') { breakOnLook = true; sendChat(client, 'BREAKNEXT') }
    if (cmd === 'doors') { list = doors(); list.forEach(put); sendChat(client, 'DOORS') }
    if (cmd === 'menugive' || cmd === 'menucontent' || cmd === 'menuempty') { menuWithInventory(cmd); sendChat(client, cmd.toUpperCase()) }
  }))

  safe(() => {
    sendFlatChunks(client)
    list.forEach(put)
    block(4, 64, -5, STONE)
    block(4, 65, -5, STONE)
    inventory(false, false, false)
    client.write('held_item_slot', { slot: 0 })
  })
  void held
  log('door scene ready')
  setTimeout(ready, 800)
}
