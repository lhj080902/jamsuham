// 서버 창(1.21.6+ 다이얼로그) 장면 (server.js 의 window): node server.js 1.21.8 <포트> window  (26.1.2 도 됨). 설계 docs/superpowers/specs/2026-12-29-ingame-windows-design.md
// 도스온라인처럼 창 전체를 그림 글자로 그리고(그림은 PACK_URL 의 window.zip — pack/make.py) 누르는 곳은 글자의 click_event 로만 두며,
// 열어 두는 동안 창을 다시 보내면서(처음 값 450ms) 누르는 값 앞의 차례 번호를 올리고 그림 하나를 다음 장으로 바꾼다.
// 그림의 자리: 본문 폭 256·줄 14, 모든 줄의 폭이 240 이라 왼쪽 끝이 본문의 8칸. 상품 셋은 줄 3·5·7(높이 18), 수량 [−][+] 는 줄 9(12×9), [교환하기]·[취소] 는 줄 11(60×18).
// 받은 것을 채팅으로: 누르기 "CLICK 무엇 새것|옛것 N"(새것 = 마지막으로 보낸 번호), 명령 "CMD /명령어", 상자 "CHEST 칸", 상자 닫기 "CLOSE 창"
// 채팅 명령: main [ms]·shop [ms] (메인 메뉴·상점을 띄움, ms 0 = 한 번만), freeze·thaw (시계를 멈춤), drop 이름 (상품을 뺌), price 이름 값, slide (상품을 한 줄씩 밂), more (real 의 글도 눌리게 — 진짜 단추의 번호가 밀린다), stop (다시 보내기를 멈춤),
//   clear (서버가 창을 닫음), chest (창이 열린 채 진짜 상자를 띄움), real (진짜 단추 넷), bare (본문 없이 단추만), ask (예·아니요), ask2 (이어지는 다른 물음), input (입력칸), wait (답 기다리기), stuck (ESC 로 안 닫힘), broken (누르면 깨진 창을 여는 단추),
//   hole (표에 없는 글꼴 글자가 든 창), many (한도를 넘는 창), file N [M] (환경 변수 WINDOW_DIR 폴더의 N 번째 창을 한 번 그대로, M 까지면 받은 간격대로 이어서 — 실제 서버에서 `-Djamsuham.viaDump` 로 받아 둔 것을 눈으로 볼 때. 그 폴더는 커밋하지 말 것), hop·move (창을 닫으라는 말 없이 다른 월드·다른 서버로 옮김)
const fs = require('fs')
const path = require('path')
const nbt = require('prismarine-nbt')
const widths = {}
for (const [a, chars] of Object.entries(require('../../core/src/main/resources/jamsuham/windowfont.json').widths)) for (const ch of chars) widths[ch] = Number(a)
const FONT = 'test:ui'

/** 평범한 JS 값 → NBT. 종류가 섞인 목록은 진짜 1.21.5+ 서버처럼 {"": 값} 으로 싼다 */
function tag (v) {
  if (typeof v === 'string') return nbt.string(v)
  if (typeof v === 'boolean') return nbt.byte(v ? 1 : 0)
  if (typeof v === 'number') return Number.isInteger(v) ? nbt.int(v) : nbt.float(v)
  if (Array.isArray(v)) {
    const t = v.map(tag)
    const same = t.every((x) => x.type === t[0].type) ? t : t.map((x) => (x.type === 'compound' ? x : nbt.comp({ '': x })))
    return { type: 'list', value: same.length ? { type: same[0].type, value: same.map((x) => x.value) } : { type: 'end', value: [] } }
  }
  return nbt.comp(Object.fromEntries(Object.entries(v).filter(([, x]) => x !== undefined).map(([k, x]) => [k, tag(x)])))
}

/** n 칸 옮기는 빈칸 글자들 (음수 = 뒤로): U+F801~ 이 -1·-2·-4…, U+F821~ 이 +1·+2·+4… */
function move (n) {
  let s = ''
  for (let i = 8; i >= 0; i--) while (Math.abs(n) >= 1 << i) { s += String.fromCharCode((n < 0 ? 0xF801 : 0xF821) + i); n -= Math.sign(n) * (1 << i) }
  return { text: s, font: FONT }
}
const width = (s) => [...s].reduce((a, ch) => a + (ch === ' ' ? 4 : ch >= '가' && ch <= '힣' ? 8 : widths[ch]), 0)
/** 한 줄: [자리, 조각, 이동 폭(글이면 잼)] 들. 끝이 늘 240 이 되게 옮긴다 */
function line (...items) {
  let x = 0
  const out = []
  for (const [at, piece, w] of items) {
    if (at !== x) out.push(move(at - x))
    out.push(piece)
    x = at + (w ?? width(piece.text))
  }
  if (x !== 240) out.push(move(240 - x))
  return out
}
const pic = (ch, more) => ({ text: ch, font: FONT, shadow_color: 0, ...more })
const BG = '\uE000', ICONS = '\uE001\uE002\uE003', STRIP = '\uE010', BUY = '\uE011', CANCEL = '\uE012', SMALL = '\uE013', PICKED = '\uE014', TILE = '\uE015'

module.exports = ({ mcData, sendChat, sendLogin, sendPosition, sendResourcePack, openPackMenu, safe, log }) => (client) => {
  const say = (s) => sendChat(client, s)
  let gone = false
  client.on('end', () => { gone = true; clearInterval(timer) })
  const show = (d, raw) => {
    const buf = client.serializer.createPacketBuffer({ name: 'show_dialog', params: { dialog: { data: tag(d) } } })
    buf[buf[0] & 0x80 ? 2 : 1] = 0 // 라이브러리가 "번호가 아니라 내용" 이라는 0 을 쓰지 않고 건너뛴다 (그 자리에 쓰레기 값이 남는다)
    client.writeRaw(raw ? Buffer.concat([buf.subarray(0, buf[0] & 0x80 ? 3 : 2), raw]) : buf)
  }

  let timer = null
  let kind = null // 지금 띄운 창
  let seq = 0
  let started = Date.now()
  let frozen = null // 멈춘 시계의 글
  let more = false
  const shop = { picked: null, count: 1, goods: [['럭키박스', 960], ['다이버 인형', 20000], ['항공권', 360]] }

  const act = (what, more) => ({ click_event: { action: 'custom', id: 'test:window', payload: { a: `${seq}|${what}` } }, ...more })
  const tip = (s) => ({ hover_event: { action: 'show_text', value: s } })
  const clock = () => frozen ?? new Date(Date.now() - started).toISOString().slice(14, 19)
  /** 도스온라인 메인 메뉴의 배경처럼 창을 보낼 때마다 다음 장으로 바뀌는 그림 (시계를 멈추면 함께 멈춘다) */
  const moving = () => [150, pic(ICONS[frozen ? 0 : seq % 3]), 17]
  const base = (lines, exit) => ({
    type: 'minecraft:dialog_list', title: '', dialogs: [], after_action: 'none', pause: false,
    exit_action: { label: '', width: 1, action: { type: 'minecraft:dynamic/custom', id: 'test:window', additions: { a: `${seq}|${exit}` } } },
    body: { type: 'minecraft:plain_message', width: 256, contents: { text: '', extra: lines.flatMap((l, i) => (i ? ['\n', ...l] : l)) } },
  })
  const windows = {
    shop: () => {
      const rows = Array.from({ length: 14 }, () => line())
      rows[0] = line([0, pic(BG), 241])
      rows[1] = line([12, { text: '시험 상점', bold: true }, width('시험 상점') + 4.5], moving(), [200, { text: clock(), color: 'gray' }])
      shop.goods.forEach(([name, price], i) => {
        const press = act(`pick:${name}`, { hover_event: { action: 'show_item', id: 'minecraft:paper', components: { 'minecraft:custom_name': { text: name, color: 'gold', italic: false }, 'minecraft:lore': [{ text: `${price}P`, color: 'yellow' }, '눌러서 고르기'] } } })
        rows[3 + i * 2] = line(...(shop.picked === name ? [[10, pic(PICKED), 121]] : []), [10, pic(STRIP, press), 121], [14, pic(ICONS[i], press), 17], [36, { text: name, ...press }], [100, { text: String(price), color: '#FFD24A', ...press }])
      })
      const price = (shop.goods.find((g) => g[0] === shop.picked) || [0, 0])[1] * shop.count
      rows[9] = line([150, pic(SMALL, act('minus', tip('하나 빼기'))), 13], [168, { text: `${shop.count}개` }], [196, pic(SMALL, act('plus', tip('하나 더'))), 13])
      rows[11] = line([110, pic(BUY, act('buy', tip(`교환하기\n${price}P 로 바꿉니다`))), 61], [176, pic(CANCEL, act('cancel', tip('취소'))), 61])
      return base(rows, 'back')
    },
    main: () => {
      const rows = Array.from({ length: 14 }, () => line())
      rows[0] = line([0, pic(BG), 241])
      rows[1] = line([12, { text: '메인 메뉴', bold: true }, width('메인 메뉴') + 4.5], moving())
      const tile = (x, what, name) => [x, pic(TILE, act(what, tip(name))), 65]
      rows[3] = line(tile(12, 'open:shop', '상점'), tile(88, 'go', '다른 월드로'), [164, pic(TILE, { click_event: { action: 'open_url', url: 'https://example.com/shop' }, ...tip('홈페이지') }), 65])
      rows[8] = line(tile(12, 'nothing', '아무 일 없음'), [88, pic(TILE, { click_event: { action: 'run_command', command: '/warp farm' }, ...tip('명령어') }), 65])
      rows[13] = line([60, { text: '2027 시험 서버', color: 'dark_gray' }])
      return base(rows, 'esc')
    },
    hole: () => base([line([20, { text: '\uE001', font: 'test:hole' }, 17], [60, { text: '모르는 글꼴', ...act('x') }])], 'esc'),
    many: () => base(Array.from({ length: 201 }, () => [{ text: 'a', ...act('x') }]), 'esc'),
    real: () => ({ ...base([line([0, pic(BG), 241]), line([20, { text: '진짜 단추가 있는 창', ...(more ? act('real:글') : {}) }]), ...Array.from({ length: 12 }, () => line())], 'esc'), type: 'minecraft:multi_action', title: '단추 창', columns: 2,
      actions: [['하나', 'a'], ['둘', 'b'], ['셋', 'c']].map(([label, a]) => ({ label: { text: label, color: 'aqua' }, width: 100, tooltip: label + ' 단추', action: { type: 'minecraft:custom', id: 'test:window', payload: { a: `${seq}|real:${a}` } } })) }),
    bare: () => ({ type: 'minecraft:multi_action', title: '단추만 있는 창', after_action: 'none', columns: 1, actions: ['첫째', '둘째'].map((label) => ({ label, action: { type: 'minecraft:custom', id: 'test:window', payload: { a: `${seq}|bare:${label}` } } })) }),
    ask: (n = '') => ({ type: 'minecraft:confirmation', title: '묻는 창', after_action: 'close', body: { type: 'minecraft:plain_message', contents: n ? '다른 것도 할까요?' : '정말 할까요?' },
      yes: { label: '예', action: { type: 'minecraft:custom', id: 'test:window', payload: { a: `${seq}|yes${n}` } } }, no: { label: '아니요', action: { type: 'minecraft:custom', id: 'test:window', payload: { a: `${seq}|no${n}` } } } }),
    ask2: () => windows.ask(2),
    input: () => ({ type: 'minecraft:notice', title: '쓰는 창', body: { type: 'minecraft:plain_message', contents: '이름을 쓰세요' }, inputs: [{ type: 'minecraft:text', key: 'name', label: '이름' }],
      action: { label: '보내기', action: { type: 'minecraft:dynamic/custom', id: 'test:window', additions: { a: `${seq}|input` } } } }),
    wait: () => ({ ...base([line([20, { text: '누르면 기다림', ...act('wait') }])], 'esc'), after_action: 'wait_for_response' }),
    stuck: () => ({ ...base([line([20, { text: '닫을 수 없음', ...act('stuck') }])], 'esc'), can_close_with_escape: false }),
    again: () => base([line([20, { text: '닫으면 또 열림', ...act('x') }])], 'again'),
    broken: () => base([line([20, { text: '깨진 창 열기', click_event: { action: 'show_dialog', dialog: { type: 'minecraft:nope', title: '남으면 안 되는 글' } } }])], 'esc'),
  }

  const send = () => {
    if (gone || !kind) return
    seq++
    show(windows[kind]())
  }
  const open = (what, ms = 450) => {
    clearInterval(timer)
    timer = null
    kind = what
    started = Date.now()
    send()
    if (kind && ms > 0) timer = setInterval(() => safe(send), ms)
  }
  const shut = () => { kind = null; clearInterval(timer); timer = null }

  client.on('custom_click_action', (d) => safe(() => {
    const a = d.nbt ? String(nbt.simplify(d.nbt).a) : ''
    const [, n, what] = /^(\d+)\|(.*)$/.exec(a) || [0, 0, a]
    log('>> click', d.id, a)
    say(`CLICK ${what} ${Number(n) === seq ? '새것' : '옛것 ' + (seq - n)}`)
    const pick = /^pick:(.*)$/.exec(what)
    if (pick) { shop.picked = pick[1]; shop.count = 1 }
    if (what === 'plus') shop.count++
    if (what === 'minus') shop.count = Math.max(1, shop.count - 1)
    if (what === 'cancel') shop.picked = null
    if (pick || ['plus', 'minus', 'cancel'].includes(what)) send()
    if (what === 'open:shop') open('shop')
    if (what === 'back') open('main')
    if (what === 'again') open('again')
    if (what === 'esc' || /^(yes|no)2?$/.test(what)) shut()
    if (what === 'go') { shut(); client.write('clear_dialog', {}); hop() }
    if (what === 'wait') { shut(); setTimeout(() => safe(() => open('main')), 1500) }
  }))
  client.on('chat_command', (d) => safe(() => {
    const [cmd, what] = d.command.split(' ')
    if (cmd === 'open') open(what) // 명령어로 연 창 (채팅으로 연 것은 서버가 스스로 띄운 창으로 친다)
    else if (cmd === 'shop') open('shop', 0) // 한 번만 보낸다
    else say('CMD /' + d.command)
  }))
  client.on('window_click', (d) => safe(() => say('CHEST ' + d.slot)))
  client.on('close_window', (d) => safe(() => say('CLOSE ' + d.windowId)))

  let world = 0
  const hop = () => {
    const lp = mcData.loginPacket
    world++
    client.write('respawn', { worldState: { ...lp.worldState, name: 'minecraft:farm' + world, hashedSeed: [0, 40 + world] }, copyMetadata: 3 })
    sendPosition(client, 400.5 + world * 100, 64, 0.5)
  }

  /** 프록시의 서버 이동: 설정 단계로 되돌렸다가 새 서버의 LOGIN (창은 닫으라고 하지 않는다) */
  const move = () => {
    shut()
    client.write('start_configuration', {})
    client.once('configuration_acknowledged', () => safe(() => {
      client.state = 'configuration'
      client.write('finish_configuration', {})
      client.once('finish_configuration', () => safe(() => { client.state = 'play'; sendLogin(client); sendPosition(client, 8.5, 64, 8.5) }))
    }))
  }

  client.on('chat_message', (d) => safe(() => {
    const [cmd, a, b] = String(d.message || '').split(' ')
    if (cmd === 'file') {
      shut()
      const dir = process.env.WINDOW_DIR
      const files = fs.readdirSync(dir).sort().slice(a, Number(b ?? a) + 1)
      const time = (f) => Number(f.split('-')[1])
      for (const f of files) {
        const packet = Buffer.from(/^bytes=(.*)$/m.exec(fs.readFileSync(path.join(dir, f), 'utf8'))[1], 'base64')
        setTimeout(() => { if (!gone) show({}, packet.subarray(packet[0] & 0x80 ? 3 : 2)) }, time(f) - time(files[0])) // 앞은 패킷 번호와 "번호가 아니라 내용"
      }
    }
    if (windows[cmd]) return open(cmd, a === undefined ? undefined : Number(a))
    if (cmd === 'freeze') frozen = clock()
    if (cmd === 'thaw') frozen = null
    if (cmd === 'drop') shop.goods = shop.goods.filter((g) => !g[0].startsWith(a))
    if (cmd === 'price') shop.goods = shop.goods.map((g) => (g[0].startsWith(a) ? [g[0], Number(b)] : g))
    if (cmd === 'slide') { shop.goods.unshift(shop.goods.pop()); send() }
    if (cmd === 'more') { more = true; send() }
    if (cmd === 'stop') { clearInterval(timer); timer = null }
    if (cmd === 'clear') { shut(); client.write('clear_dialog', {}) }
    if (cmd === 'chest') openPackMenu(client, '진짜 상자')
    if (cmd === 'hop') { shut(); hop() }
    if (cmd === 'move') move()
    if (['freeze', 'thaw', 'drop', 'price', 'slide', 'more', 'stop'].includes(cmd)) say('OK ' + cmd)
  }))

  sendLogin(client)
  sendPosition(client, 8.5, 64, 8.5)
  if (process.env.PACK_URL) sendResourcePack(client)
  setTimeout(() => safe(() => say('READY')), 800)
}
