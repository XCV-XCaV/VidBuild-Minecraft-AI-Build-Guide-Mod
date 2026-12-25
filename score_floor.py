"""Score tracked upper-floor blocks against a hand-checked reference for the Duo test video.

Regression data only. Nothing here is read by the mod. The reference was made by viewing the
last frame of the floor shot (80.5-86.2 s) with a projected block grid at wall-top height.
Both side rooms have a three-block stairwell opening at the back. The row at z=2 in the middle
is hidden by the landing and stairs, so tracked blocks there would need a separate check.
"""
import collections
import json
import sys

Y = 3
truth = {(x, Y, z) for z in range(1, 10) for x in range(1, 6) if not (z == 9 and x <= 3)}
truth |= {(x + 15, Y, z) for z in range(1, 10) for x in range(1, 6) if not (z == 9 and x >= 3)}
truth |= {(x, Y, z) for z in range(3, 12) for x in range(7, 15)}
SHOT = (2416, 2586)

for path in sys.argv[1:]:
    data = json.load(open(path, encoding='utf8'))['tracking']
    got = {}
    for e in data['events']:
        if e['view'] == 'deck':
            got[e['x'], e['y'], e['z']] = e
    right = [k for k, e in got.items() if k in truth and e['block'] == 'spruce_planks']
    false = sorted(set(got) - truth)
    weak = {(e['x'], e['y'], e['z']) for e in data['uncertain']}
    print(path)
    print(f'  floor reference {len(truth)}  correct {len(right)}  wrong block {len(got) - len(right) - len(false)}  false {len(false)} {false}')
    print(f'  precision {len(right) / max(1, len(got)):.1%}  recall {len(right) / len(truth):.1%}  missed but listed as uncertain {len((truth - set(got)) & weak)}')
    print('  status', dict(collections.Counter(e['status'] for e in got.values())), ' inside the shot', all(SHOT[0] <= e['frame'] <= SHOT[1] for e in got.values()))
