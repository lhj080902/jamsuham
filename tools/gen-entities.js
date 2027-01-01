// NPC 를 알아보는 데 쓰는 엔티티 종류를 minecraft-data 에서 뽑는다 (core/world/Npcs.kt).
//
//   node tools/gen-entities.js
//
// 입력: tools/test-server/node_modules/minecraft-data/minecraft-data/data/pc/<VERSION>/entities.json
// 출력: core/src/main/resources/jamsuham/entities-1.21.4.txt — 줄마다 "번호 이름 너비 높이 역할"
//   역할: player | interaction | trader(주민·떠돌이 상인) | animal(탈것이 아닌 온순한 생물) | text(떠 있는 글자) | stand(갑옷 거치대)
//   그 밖의 종류(몬스터·말 같은 탈것·액자·보트…)는 적지 않는다 = 엔진이 오는 대로 버린다.
//
// 앱이 말하는 프로토콜(지금 1.21.4)을 올리면 VERSION 을 바꿔 다시 만들고, McConnection 의 엔티티 정보 칸 번호도 볼 것.
const fs = require('fs')
const path = require('path')

const VERSION = '1.21.4'
const root = path.join(__dirname, '..')
const data = path.join(root, 'tools/test-server/node_modules/minecraft-data/minecraft-data/data/pc', VERSION)
const RIDES = new Set(['camel', 'donkey', 'horse', 'llama', 'mule', 'trader_llama'])
const ROLES = { player: 'player', interaction: 'interaction', villager: 'trader', wandering_trader: 'trader', text_display: 'text', armor_stand: 'stand' }

const lines = JSON.parse(fs.readFileSync(path.join(data, 'entities.json'), 'utf8'))
  .map((e) => ({ ...e, role: ROLES[e.name] || (e.category === 'Passive mobs' && !RIDES.has(e.name) ? 'animal' : null) }))
  .filter((e) => e.role)
  .sort((a, b) => a.id - b.id)
  .map((e) => `${e.id} ${e.name} ${e.width} ${e.height} ${e.role}`)
fs.writeFileSync(path.join(root, 'core/src/main/resources/jamsuham/entities-1.21.4.txt'), lines.join('\n') + '\n')
console.log(`엔티티 ${lines.length}종`)
