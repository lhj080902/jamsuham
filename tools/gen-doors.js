// 문 블록 자료 만들기: node tools/gen-doors.js
//
// 입력: tools/test-server/node_modules/minecraft-data 의 1.21.4 blocks.json (먼저 tools/test-server 에서 npm install)
// 출력: core/src/main/resources/jamsuham/doors-1.21.4.txt  (앱이 읽는 자료, Doors.kt)
//       tools/corebuild/harness/src/main/resources/door-states.properties  (harness doors·door 가 쓰는 블록 상태 번호)
//
// 자료 형식: 줄마다 "첫 상태 번호 이름 hand|iron". hand = 손으로 열림(나무·구리), iron = 손으로 안 열림(서버·플러그인만 엶).
// 문 하나의 상태 64개는 facing(north|south|west|east) × half(upper|lower) × hinge(left|right) × open(true|false) × powered(true|false)
// 순서로 이어진다 (앞 속성이 큰 자리, 참/거짓은 참이 먼저). 순서가 바뀌면 이 스크립트가 멈춘다.
// gen-shapes.js 와 따로 둔 까닭: 그쪽을 다시 돌리면 플랫폼에 따라 gzip 머리가 바뀌어 shapes 자료가 괜히 바뀔 수 있다.
// 앱이 말하는 프로토콜(지금 769 = 1.21.4)을 올리면 VERSION 을 바꿔 다시 만든다.
const fs = require('fs')
const path = require('path')

const VERSION = '1.21.4'
const root = path.join(__dirname, '..')
const dir = path.join(root, 'tools/test-server/node_modules/minecraft-data/minecraft-data/data/pc', VERSION)
const blocks = JSON.parse(fs.readFileSync(path.join(dir, 'blocks.json'), 'utf8'))

const LAYOUT = 'facing:north|south|west|east half:upper|lower hinge:left|right open:true|false powered:true|false'
const layoutOf = (b) => b.states.map((s) => s.name + ':' + (s.type === 'bool' ? ['true', 'false'] : s.values).join('|')).join(' ')

const doors = blocks.filter((b) => /_door$/.test(b.name))
if (doors.length === 0) throw new Error('문이 없음')
const lines = []
for (const d of doors) {
  if (layoutOf(d) !== LAYOUT) throw new Error(`${d.name}: 속성 순서가 다름 (${layoutOf(d)})`)
  if (d.maxStateId - d.minStateId !== 63) throw new Error(`${d.name}: 상태 수가 64 가 아님`)
  lines.push(`${d.minStateId} ${d.name} ${d.name === 'iron_door' ? 'iron' : 'hand'}`)
}
const outFile = path.join(root, `core/src/main/resources/jamsuham/doors-${VERSION}.txt`)
fs.writeFileSync(outFile, lines.join('\n') + '\n')

// ---------------------------------------------------------------- 시험이 쓰는 상태 번호

/** '이름[속성=값,…]' → 상태 번호. 속성은 모두 적어야 한다 (첫 속성이 가장 큰 자리) */
function stateOf (spec) {
  const m = /^([a-z_]+)(?:\[(.*)\])?$/.exec(spec)
  const block = blocks.find((b) => b.name === m[1])
  if (!block) throw new Error('없는 블록: ' + spec)
  const given = Object.fromEntries((m[2] || '').split(',').filter(Boolean).map((p) => p.split('=')))
  let index = 0
  for (const p of block.states || []) {
    const values = p.type === 'bool' ? ['true', 'false'] : p.values.map(String)
    const i = values.indexOf(given[p.name])
    if (i < 0) throw new Error(`${spec}: 속성 ${p.name} 은 ${values.join('|')} 중 하나`)
    index = index * values.length + i
    delete given[p.name]
  }
  if (Object.keys(given).length) throw new Error(`${spec}: 없는 속성 ${Object.keys(given)}`)
  return block.minStateId + index
}

const door = (name, facing, half, open, hinge = 'left') => `${name}[facing=${facing},half=${half},hinge=${hinge},open=${open},powered=false]`
const FIXTURES = {
  stone: 'stone',
  trapdoor: 'oak_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]',
  // 북쪽을 보는 문: 닫히면 판이 칸의 남쪽 끝(z 13/16~1), 열리면(경첩 왼쪽) 서쪽 끝(x 0~3/16)
  oak_lower_closed: door('oak_door', 'north', 'lower', false),
  oak_upper_closed: door('oak_door', 'north', 'upper', false),
  oak_lower_open: door('oak_door', 'north', 'lower', true),
  oak_upper_open: door('oak_door', 'north', 'upper', true),
  // 서쪽을 보는 문: 닫히면 판이 칸의 동쪽 끝(x 13/16~1)
  oak_west_lower_closed: door('oak_door', 'west', 'lower', false),
  oak_west_upper_closed: door('oak_door', 'west', 'upper', false),
  // 남쪽을 보는 문: 닫히면 판이 칸의 북쪽 끝(z 0~3/16)
  oak_south_lower_closed: door('oak_door', 'south', 'lower', false),
  oak_south_upper_closed: door('oak_door', 'south', 'upper', false),
  iron_lower_closed: door('iron_door', 'north', 'lower', false),
  iron_upper_closed: door('iron_door', 'north', 'upper', false),
  iron_lower_open: door('iron_door', 'north', 'lower', true),
  iron_upper_open: door('iron_door', 'north', 'upper', true),
  copper_upper_open: door('waxed_oxidized_copper_door', 'south', 'upper', true, 'right'),
  // 상태 번호가 가장 작은 문·가장 큰 문의 끝 (범위 끝을 잘못 읽는지)
  oak_first: door('oak_door', 'north', 'upper', true, 'left').replace('powered=false', 'powered=true'),
  copper_last: door('waxed_weathered_copper_door', 'east', 'lower', false, 'right'),
}
const fixtureLines = [`# tools/gen-doors.js 가 만든 파일 (${VERSION} 블록 상태 번호). 손으로 고치지 말 것`, `door_kinds=${doors.length}`]
for (const [name, spec] of Object.entries(FIXTURES)) fixtureLines.push(`${name}=${stateOf(spec)}`)
const fixtureFile = path.join(root, 'tools/corebuild/harness/src/main/resources/door-states.properties')
fs.writeFileSync(fixtureFile, fixtureLines.join('\n') + '\n')

console.log(`문 ${doors.length}종 → ${path.relative(root, outFile)}`)
console.log(`시험용 상태 ${Object.keys(FIXTURES).length}개 → ${path.relative(root, fixtureFile)}`)
