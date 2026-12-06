# GitHub releases API 처럼 줄바꿈이 많은(pretty) 큰 쪽을 만든다 (각 300KB 이상). 1쪽 = build-N 만, 2쪽 = build-N + cloud-12·cloud-3
import sys
def page(tags):
    out = ['[']
    for i, t in enumerate(tags):
        out += ['  {', '    "tag_name": "%s",' % t, '    "body": "%s",' % ('x' * 60)]
        out += ['    "url%d": "https://api.github.com/repos/lhj080902/jamsuham/releases/assets/%d",' % (k, i * 1000 + k) for k in range(40)]
        out.append('  },')
    out.append(']')
    return '\n'.join(out) + '\n'
u = sys.argv[1]
open(u + '/page1.json', 'w').write(page(['build-%d' % i for i in range(200, 100, -1)]))
open(u + '/page2.json', 'w').write(page(['build-%d' % i for i in range(100, 2, -1)] + ['cloud-12', 'cloud-3']))
open(u + '/page2none.json', 'w').write(page(['build-%d' % i for i in range(100, 0, -1)]))
