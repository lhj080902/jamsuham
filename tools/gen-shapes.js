// 블록 충돌 상자 자료 만들기: node tools/gen-shapes.js
//
// 입력: tools/test-server/node_modules/minecraft-data 의 1.21.4 blocks.json · blockCollisionShapes.json
//       (먼저 tools/test-server 에서 npm install)
// 출력: core/src/main/resources/jamsuham/shapes-1.21.4.bin  (앱이 읽는 자료, World.kt 의 Collision)
//       tools/corebuild/harness/src/main/resources/shape-states.properties  (harness shapes·physics 가 쓰는 블록 상태 번호)
//
// 자료 형식 (gzip, 큰 끝 먼저): int 상태 수 · int 모양 수 · 모양마다 [byte 상자 수 + 상자마다 byte×6 (1/32칸, 부호 있음:
// minX minY minZ maxX maxY maxZ)] · 상태마다 short 모양 번호. 모양 0 = 빈 모양(통과).
// 앱이 말하는 프로토콜(지금 769 = 1.21.4)을 올리면 VERSION 을 바꿔 다시 만든다.
const fs = require('fs')
const path = require('path')
const zlib = require('zlib')

const VERSION = '1.21.4'
const root = path.join(__dirname, '..')
const dir = path.join(root, 'tools/test-server/node_modules/minecraft-data/minecraft-data/data/pc', VERSION)
const blocks = JSON.parse(fs.readFileSync(path.join(dir, 'blocks.json'), 'utf8'))
const data = JSON.parse(fs.readFileSync(path.join(dir, 'blockCollisionShapes.json'), 'utf8'))

/** 실제 게임에서는 위에 올라섰을 때만 막는 블록 → 앱은 통과로 둔다 */
const PASS = new Set(['scaffolding'])

function encode (boxes) {
  const out = []
  for (const b of boxes) {
    const v = b.map((c) => {
      const n = Math.round(c * 32)
      if (Math.abs(c * 32 - n) > 1e-9 || c < -0.25 || c > 1.5) throw new Error('좌표가 형식에 안 맞음: ' + JSON.stringify(b))
      return n
    })
    if (v[0] >= v[3] || v[1] >= v[4] || v[2] >= v[5]) continue // 부피가 없는 상자
    out.push(v)
  }
  return out
}

const stateCount = Math.max(...blocks.map((b) => b.maxStateId)) + 1
const shapeIndex = new Map([['[]', 0]])
const shapeList = [[]]
const states = new Uint16Array(stateCount)
for (const block of blocks) {
  const ref = data.blocks[block.name]
  if (ref === undefined) throw new Error('모양이 없는 블록: ' + block.name)
  for (let s = block.minStateId; s <= block.maxStateId; s++) {
    const id = Array.isArray(ref) ? ref[s - block.minStateId] : ref
    const boxes = PASS.has(block.name) ? [] : encode(data.shapes[id])
    const key = JSON.stringify(boxes)
    if (!shapeIndex.has(key)) { shapeIndex.set(key, shapeList.length); shapeList.push(boxes) }
    states[s] = shapeIndex.get(key)
  }
}
if (shapeList.length > 0xFFFF) throw new Error('모양이 너무 많음')

const bytes = []
const int = (v) => bytes.push((v >>> 24) & 255, (v >>> 16) & 255, (v >>> 8) & 255, v & 255)
int(stateCount)
int(shapeList.length)
for (const boxes of shapeList) {
  bytes.push(boxes.length)
  for (const b of boxes) for (const c of b) bytes.push(c & 255)
}
for (const s of states) bytes.push(s >>> 8, s & 255)
const gz = zlib.gzipSync(Buffer.from(bytes), { level: 9 })
const outFile = path.join(root, `core/src/main/resources/jamsuham/shapes-${VERSION}.bin`)
fs.writeFileSync(outFile, gz)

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

const FIXTURES = {
  stone: 'stone',
  sign: 'oak_sign[rotation=0,waterlogged=false]',
  wall_sign: 'oak_wall_sign[facing=north,waterlogged=false]',
  torch: 'torch',
  wall_torch: 'wall_torch[facing=north]',
  door_closed_lower: 'oak_door[facing=north,half=lower,hinge=left,open=false,powered=false]',
  door_closed_upper: 'oak_door[facing=north,half=upper,hinge=left,open=false,powered=false]',
  door_open_lower: 'oak_door[facing=north,half=lower,hinge=left,open=true,powered=false]',
  door_open_upper: 'oak_door[facing=north,half=upper,hinge=left,open=true,powered=false]',
  // 서쪽을 보는 문: 닫히면 판이 칸의 동쪽 끝(x 13/16~1)에 있다 (동서로 걷는 시험용)
  door_west_closed_lower: 'oak_door[facing=west,half=lower,hinge=left,open=false,powered=false]',
  door_west_closed_upper: 'oak_door[facing=west,half=upper,hinge=left,open=false,powered=false]',
  trapdoor_closed: 'oak_trapdoor[facing=north,half=bottom,open=false,powered=false,waterlogged=false]',
  trapdoor_open: 'oak_trapdoor[facing=north,half=bottom,open=true,powered=false,waterlogged=false]',
  slab: 'oak_slab[type=bottom,waterlogged=false]',
  slab_top: 'oak_slab[type=top,waterlogged=false]',
  stairs_north: 'oak_stairs[facing=north,half=bottom,shape=straight,waterlogged=false]',
  fence: 'oak_fence[east=false,north=false,south=false,waterlogged=false,west=false]',
  lantern: 'lantern[hanging=false,waterlogged=false]',
  ladder: 'ladder[facing=north,waterlogged=false]',
  pane: 'glass_pane[east=false,north=false,south=false,waterlogged=false,west=false]',
  // 남북으로 이어진 유리판: 칸을 동서로 가로막는 얇은 판 (x 7/16~9/16)
  pane_ns: 'glass_pane[east=false,north=true,south=true,waterlogged=false,west=false]',
  scaffolding: 'scaffolding[bottom=false,distance=0,waterlogged=false]',
  // 팔이 서쪽 옆 칸으로 0.25칸 나온다
  piston_head_east: 'piston_head[facing=east,short=false,type=normal]',
}
const lines = [`# tools/gen-shapes.js 가 만든 파일 (${VERSION} 블록 상태 번호). 손으로 고치지 말 것`]
for (const [name, spec] of Object.entries(FIXTURES)) lines.push(`${name}=${stateOf(spec)}`)
const fixtureFile = path.join(root, 'tools/corebuild/harness/src/main/resources/shape-states.properties')
fs.mkdirSync(path.dirname(fixtureFile), { recursive: true })
fs.writeFileSync(fixtureFile, lines.join('\n') + '\n')

console.log(`상태 ${stateCount}개, 모양 ${shapeList.length}개, ${gz.length}바이트 → ${path.relative(root, outFile)}`)
console.log(`시험용 상태 ${Object.keys(FIXTURES).length}개 → ${path.relative(root, fixtureFile)}`)
