"""Score tracked blocks against a hand-checked reference for the Duo test video.

Regression data only. Nothing here is read by the mod. The reference was made by viewing
the wall shot (22.9-33.5 s) with a projected block grid: every foundation cell carries four
stone-brick courses by the end, except the front-left corner, which is still being built.
Those unfinished cells are excluded, so they count neither for nor against a version.
"""
import json
import sys

UNFINISHED = {(x, y, 0) for x in range(1, 3) for y in range(4)}


def replay(path, frame=1006):
    data = json.load(open(path, encoding='utf8'))
    live = {}
    for e in data['tracking']['events']:
        if e['frame'] > frame:
            continue
        key = (e['x'], e['y'], e['z'])
        if e.get('action') == 'remove':
            live.pop(key, None)
        else:
            live[key] = e
    return data, live


def walls(data):
    cells = set()
    for p in data['parts']:
        for i in range(p['width']):
            for j in range(p['depth']):
                if i in (0, p['width'] - 1) or j in (0, p['depth'] - 1):
                    cells |= {(p['x'] + i, y, p['z'] + j) for y in range(4)}
    return cells


for path in sys.argv[1:]:
    data, live = replay(path)
    truth = walls(data)
    got = {k: e for k, e in live.items() if k[1] >= 0}
    counted = truth - UNFINISHED
    right = [k for k, e in got.items() if k in counted and e['block'] == 'stone_bricks']
    wrong_type = [k for k, e in got.items() if k in counted and e['block'] != 'stone_bricks']
    false = sorted(k for k in got if k not in truth)
    print(path)
    print(f'  wall reference {len(counted)}  correct {len(right)}  wrong block {len(wrong_type)}  false {len(false)}')
    print(f'  precision {len(right) / max(1, len(right) + len(wrong_type) + len(false)):.1%}  recall {len(right) / len(counted):.1%}')
    print('  courses', [sum(k[1] == y for k in right) for y in range(4)], ' false cells', false)
    # Placements later undone. Nothing temporary was built in the wall shot, so each one is false.
    undone = [e for e in data['tracking']['events'] if e.get('action') == 'remove' and e['frame'] <= 1006]
    print(f'  false temporary placements {len(undone)}')
    weak = {(e['x'], e['y'], e['z']) for e in data['tracking'].get('uncertain', []) if e['frame'] <= 1006}
    if weak:
        print(f'  uncertain list {len(weak)}, of which {len(weak & truth)} are on the reference wall')
