"""Spot checks on visible Duo landmarks. Evaluation only. No access from the mod."""
import json,sys
from collections import Counter
def assess(path):
    data=json.load(open(path,encoding='utf8'))['tracking']
    live={}
    for e in data['events']:
        pt=(e['x'],e['y'],e['z'])
        if e['action']=='remove':live.pop(pt,None)
        else:live[pt]=e
    print('Tracked', len(live), 'uncertain',len(data['uncertain']))
    print(Counter(e['view'] for e in live.values()))
    # Front frames visible at 90, 93, and 119 s. No claim about the rear walls.
    frame={(x,y,0):'oak_log' for x in (0,6,15,21) for y in range(4,8)}
    frame.update({(x+i,7,0):'oak_log' for x in (0,15) for i in range(1,6)})
    # Gable at 107 s. Exclude ambiguous center cap and recess.
    rim={(3+d,11-abs(d)-j,-1):'stone_brick_stairs' for d in range(-4,5) if d for j in range(1+int(abs(d)<4))}
    # Inner face at 120.8 s, from front to back post. Ridge and end caps excluded.
    roof={(14+d,7+d,z):('spruce_stairs' if d else 'stone_brick_stairs') for d in range(4) for z in range(11)}
    decor={(x,y,-1):'spruce_trapdoor' for x in (1,5,16,20) for y in (1,2)}
    decor.update({(x,5,2):'lantern' for x in (9,12)})
    for title,expected in [('Front logs',frame),('Left gable trim',rim),('Right roof courses',roof),('Shutters and lights',decor)]:
        good=sum(pt in live and live[pt]['block'].split('[')[0]==b for pt,b in expected.items())
        print(title,good,'/',len(expected),'position and material,',len(live.keys()&expected.keys()),'position')
    views=data['localViews']
    poses=[v['pose'] for v in views if 'pose' in v]
    print(views)
    assert poses[0]['yaw']<0<poses[-1]['yaw']
    assert not any(e['view']=='upper-wall' and e['x']==6 and e['z']>0 and e['frame']<=2706 for e in live.values())
    print(Counter((e['view'],e['status']) for e in live.values() if e['view'] in ('post','beam','shutter','upper-wall','roof','gable','light')))
if __name__=='__main__':
    for path in sys.argv[1:]: assess(path)
