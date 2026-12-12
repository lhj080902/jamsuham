// 로비·잠수 자리를 오가는 장면 (server.js 의 lobby, 1.21.4 와 예전 버전): 접속은 그대로 두고 서버가 월드나 서버만 바꾼다.
// 곳: auth(로그인 서버)·lobby·queue·afk·farm. 1.16 이상은 월드 이름과 시드가 다르고, 1.12.2 는 둘 다 알려 주지 않아 좌표만 다르다.
// 받은 명령어는 "CMD /명령어 @곳" 으로 채팅에 돌려준다. 닉네임의 앞부분이 이 접속에서 일어날 일을 정한다 (숫자는 세지 않음):
//   Hand    채팅 명령으로 움직임 (엔진만 보는 시험): go 곳 [respawn|double|login|config] · die 곳 · skin
//   World   /잠수 이동 → afk(RESPAWN). 들어간 지 5초 뒤 한 번 lobby 로 내보냄. 그 뒤로는 그대로
//   Proxy   World 와 같은데 서버가 바뀜 (1.21.4 = 설정 단계를 거쳐 LOGIN, 1.16~1.20.1 = LOGIN 과 RESPAWN, 1.12.2 = RESPAWN 두 번)
//   Down    World 와 같은데 내보낸 뒤 25초 동안 잠수 서버가 꺼져 있음 (명령어를 받으면 "DOWN")
//   Kick    들어갈 때마다 3초 뒤 lobby 로 내보냄
//   Quick   처음 들어간 지 1초 뒤 한 번 lobby 로 튕김
//   Back    World 와 같은데 내보낸 지 3.5초 뒤 서버가 스스로 afk 로 되돌려 줌
//   Skin    잠수 자리에서 3초 뒤 같은 자리로 RESPAWN, 3초 뒤 죽어서 같은 월드의 다른 곳에서 되살아남
//   Own     /로비 → lobby
//   Login   auth 에서 시작. /login → lobby, /잠수 이동 → afk, 5초 뒤 한 번 lobby 로
//   Again   첫 접속은 들어간 지 3초 뒤 소켓을 끊음. 다음 접속은 25초 동안 잠수 서버가 꺼져 있음
//   Relog   Again 과 같은데 접속할 때마다 auth 에서 시작 (/login → lobby)
const joins = new Map() // 닉네임마다 접속한 횟수
module.exports = ({ mcData, sendChat, sendPosition, sendFlatChunks, safe, log }) => {
  const PLACES = { auth: [5, 300.5], lobby: [1, 0.5], queue: [3, 200.5], afk: [2, 100.5], farm: [4, 400.5] }
  const named = mcData.isNewerOrEqualTo('1.16')
  const lp = mcData.loginPacket

  return (client) => {
    const role = client.username.replace(/[0-9_]+$/, '')
    const again = role === 'Again' || role === 'Relog'
    const n = (joins.get(client.username) || 0) + 1
    joins.set(client.username, n)
    let at = null
    let dead = null
    let gone = false
    let downUntil = 0
    client.on('end', () => { gone = true })
    const later = (sec, fn) => setTimeout(() => { if (!gone) safe(fn) }, sec * 1000)
    const say = (s) => sendChat(client, s)

    const world = (place) => {
      const name = 'minecraft:' + place
      const hashedSeed = [0, PLACES[place][0]]
      return lp && lp.worldState ? { worldState: { ...lp.worldState, name, hashedSeed } } : named ? { worldName: name, hashedSeed } : {}
    }
    const login = (place) => client.write('login', lp ? { ...lp, entityId: client.id, ...world(place) }
      : { entityId: client.id, gameMode: 0, dimension: 0, difficulty: 1, maxPlayers: 20, levelType: 'default', reducedDebugInfo: false })
    const respawn = (place) => client.write('respawn', lp && lp.worldState ? { ...world(place), copyMetadata: 3 }
      : { dimension: named ? lp.dimension || lp.worldType : 0, difficulty: 1, gamemode: 0, previousGamemode: 0, isDebug: false, isFlat: false, levelType: 'default', copyMetadata: true, ...world(place) })
    const spot = (place, dx = 0) => {
      at = place
      log('GO', client.username, place)
      if (place === 'lobby' && lp && lp.worldState) sendFlatChunks(client) // 걸을 수 있는 땅 (1.21.4 의 로비만)
      sendPosition(client, PLACES[place][1] + dx, 64, 0.5)
    }
    const go = (place, how = 'respawn') => {
      if (how === 'config') { // 1.20.2 이상의 프록시: 설정 단계로 되돌렸다가 새 서버의 LOGIN
        client.write('start_configuration', {})
        client.once('configuration_acknowledged', () => safe(() => {
          client.state = 'configuration'
          client.write('finish_configuration', {})
          client.once('finish_configuration', () => safe(() => { client.state = 'play'; login(place); spot(place) }))
        }))
        return
      }
      if (how === 'login') { // Velocity (1.20.1 이하의 클라이언트): LOGIN 을 또 보내고 이어서 RESPAWN
        login(place)
        if (named) respawn(place)
      } else {
        if (how === 'double') respawn('queue') // 번지코드: 다른 차원을 한 번 거친다
        respawn(place)
      }
      spot(place)
    }
    const swap = (place) => go(place, role !== 'Proxy' ? 'respawn' : lp && lp.worldState ? 'config' : named ? 'login' : 'double')
    const die = (place, dx = 0) => { dead = [place, dx]; client.write('update_health', { health: 0, food: 20, foodSaturation: 5 }) }
    client.on('client_command', (d) => safe(() => {
      const action = d.actionId ?? d.payload // 1.8 은 payload
      if (!dead || (action !== 0 && action !== 'perform_respawn')) return
      const [place, dx] = dead
      dead = null
      respawn(place)
      spot(place, dx)
      client.write('update_health', { health: 20, food: 20, foodSaturation: 5 })
    }))

    let entered = 0
    const enter = () => {
      swap('afk')
      if (role === 'Kick') later(3, () => swap('lobby'))
      if (++entered > 1) return
      if (role === 'Quick') later(1, () => swap('lobby'))
      if (['World', 'Proxy', 'Down', 'Login', 'Back'].includes(role)) later(5, () => { if (role === 'Down') downUntil = Date.now() + 25000; swap('lobby') })
      if (role === 'Back') later(8.5, () => swap('afk'))
      if (role === 'Skin') { later(3, () => go('afk')); later(6, () => die('afk', 40)) }
      if (again && n === 1) later(3, () => client.socket.destroy())
    }
    const command = (text) => safe(() => {
      log('CMD', client.username, text.split(' ')[0] === '/login' ? '/login ****' : text, '@' + at)
      say(`CMD ${text} @${at}`)
      if (text === '/잠수 이동') {
        if (Date.now() < downUntil) say('DOWN')
        else if (at !== 'afk') enter()
      }
      if (text === '/로비') swap('lobby')
      if (text.startsWith('/login ')) swap('lobby')
    })
    const chat = (text) => safe(() => {
      const [cmd, place, how] = text.split(' ')
      if (cmd === 'go') go(place, how)
      if (cmd === 'die') die(place)
      if (cmd === 'skin') go(at)
    })
    client.on('chat_command', (d) => command('/' + d.command))
    client.on('chat_command_signed', (d) => command('/' + d.command))
    client.on('chat_message', (d) => chat(d.message))
    client.on('chat', (d) => (d.message.startsWith('/') ? command : chat)(d.message))

    if (again && n > 1) downUntil = Date.now() + 25000
    const start = role === 'Login' || role === 'Relog' ? 'auth' : 'lobby'
    login(start)
    spot(start)
    later(0.3, () => say('READY'))
  }
}
