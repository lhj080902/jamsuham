# 서버 창의 글꼴 자료 만들기 (3.16.0). 결과 둘은 core/src/main/resources/jamsuham/ 에 커밋돼 있다 — 글꼴 버전이 바뀔 때만 다시 돌린다.
#   python -I make.py <26.4.1.jar> <게임의 include/unifont.json> <unifont_all-17.0.01.hex.gz> <나갈 폴더>
# - windowfont.json: 게임의 기본 글꼴 그림에 든 글자의 이동 폭(그림은 넣지 않고 잰 숫자만), 직접 찍은 영문·숫자·기호(ascii.txt), Unifont 의 폭을 정해 둔 범위
# - unifont.bin.gz: GNU Unifont(SIL OFL 1.1)의 글자 모양. 한자와 드문 옛 글자는 뺀다
#   "JWF1" 뒤로 [첫 글자 4바이트, 개수 2바이트, 폭 1바이트(8·16)] + 글자마다 16줄의 비트 (작은 자리부터)
import collections, gzip, io, json, os, struct, sys, zipfile
import numpy as np
from PIL import Image

jar, overrides, hexgz, out = sys.argv[1:5]
here = os.path.dirname(os.path.abspath(__file__))

# ---- 게임 글꼴 그림에 든 글자의 이동 폭
z = zipfile.ZipFile(jar)
adv = {}
for p in json.loads(z.read('assets/minecraft/font/include/default.json'))['providers']:
    a = np.asarray(Image.open(io.BytesIO(z.read('assets/minecraft/textures/' + p['file'].split(':')[1]))).convert('RGBA'))[..., 3]
    rows = p['chars']
    h, w = a.shape[0] // len(rows), a.shape[1] // len(rows[0])
    for r, row in enumerate(rows):
        for c, ch in enumerate(row):
            if ch == '\0' or ord(ch) in adv:
                continue
            cols = np.where(a[r * h:(r + 1) * h, c * w:(c + 1) * w].any(axis=0))[0]
            adv[ord(ch)] = int(0.5 + (int(cols[-1]) + 1 if len(cols) else 0) * (p.get('height', 8) / h)) + 1
space = {ord(k): v for p in json.loads(z.read('assets/minecraft/font/include/space.json'))['providers'] for k, v in p['advances'].items()}
for cp in space:
    adv.pop(cp, None)
by = collections.defaultdict(list)
for cp, a in adv.items():
    by[a].append(cp)

# ---- 직접 찍은 글자: "글자 줄/줄/…" (여덟 줄, # = 칠함)
pixel = {}
for line in open(os.path.join(here, 'ascii.txt'), encoding='utf-8'):
    ch, rows = line.rstrip('\n').split(' ', 1)
    rows = rows.split('/')
    w = adv[ord(ch)] - 1
    assert len(rows) == 8 and all(len(r) in (0, w) for r in rows), (ch, w, rows)
    pixel[ch] = [int(''.join('1' if x == '#' else '0' for x in r) or '0', 2) for r in rows]
assert set(pixel) == {chr(c) for c in range(33, 127)}

ranges = [p for p in json.load(open(overrides, encoding='utf-8'))['providers'] if not (p.get('filter') or {}).get('jp')][0]['size_overrides']
json.dump({
    'space': {chr(k): v for k, v in sorted(space.items())},
    'widths': {str(a): ''.join(map(chr, sorted(by[a]))) for a in sorted(by)},
    'pixel': pixel,
    'ranges': [[ord(o['from']), ord(o['to']), o['left'], o['right']] for o in ranges],
}, open(os.path.join(out, 'windowfont.json'), 'w', encoding='utf-8', newline='\n'), ensure_ascii=False, separators=(',', ':'))

# ---- Unifont: 기본 평면에서 한자·개인 영역을 빼고, 꾸민 수학 글자와 그림 문자를 더한다
def keep(c):
    if 0x3400 <= c <= 0x4DBF or 0x4E00 <= c <= 0x9FFF or 0xE000 <= c <= 0xFAFF:
        return False
    return c <= 0xFFFF or 0x1D400 <= c <= 0x1D7FF or 0x1F000 <= c <= 0x1FBFF
font = {}
with gzip.open(hexgz, 'rt', encoding='ascii') as f:
    for line in f:
        a, _, b = line.strip().partition(':')
        if b and keep(int(a, 16)):
            font[int(a, 16)] = b
cps = sorted(font)
data, i = b'JWF1', 0
while i < len(cps):
    j = i
    while j + 1 < len(cps) and cps[j + 1] == cps[j] + 1 and len(font[cps[j + 1]]) == len(font[cps[i]]) and j - i < 60000:
        j += 1
    data += struct.pack('<IHB', cps[i], j - i + 1, len(font[cps[i]]) // 4) + b''.join(bytes.fromhex(font[c]) for c in cps[i:j + 1])
    i = j + 1
with open(os.path.join(out, 'unifont.bin.gz'), 'wb') as f:
    with gzip.GzipFile(filename='', mode='wb', fileobj=f, compresslevel=9, mtime=0) as g:
        g.write(data)
print('글자 폭', len(adv), '직접 찍은 글자', len(pixel), 'Unifont', len(cps), os.path.getsize(os.path.join(out, 'unifont.bin.gz')), '바이트')
