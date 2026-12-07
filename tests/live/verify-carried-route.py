"""Check actual journal legs for advancing without reaching the prior stop or confirming work."""
from pathlib import Path
import argparse,json,math,re

parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('journal',type=Path)
parser.add_argument('--expect-stall',action='store_true',help='Verify the captured failing run is detected')
args=parser.parse_args()
route=[]
previous=None
violations=[]
legs=0
confirmed=0
for line in args.journal.read_text().splitlines():
    event=json.loads(line)
    kind=event['type']
    if kind=='blocks_confirmed':
        confirmed=event['total']
    if kind=='route_planned':
        route=[(p['x'],p['z']) for p in event['stops']]
        previous=None
    elif kind=='route_carried_material_priority':
        a,b=event['stop'],event['preferred']
        route[a],route[b]=route[b],route[a]
    elif kind=='phase':
        if event['phase'] in {'choose','arm','scan','recover_flight','projection'}:
            previous=None
        match=re.search(r'沿本层路线连续打印 · (\d+)/(\d+)',event.get('detail',''))
        if not match:
            continue
        index=int(match.group(1))-1
        if index>=len(route):
            raise RuntimeError('Route log does not match leg '+str(event['sequence']))
        position=(event['position'][0],event['position'][2])
        if previous and index!=previous['index']:
            # Phase positions are player positions; the driver seat is offset from the mount.
            gap=math.dist(position,previous['goal'])
            if gap>1 and confirmed==previous['confirmed']:
                violations.append({'sequence':event['sequence'],'at':event['at'],'layer':event['layer'],
                    'previousStop':previous['index']+1,'nextStop':index+1,'gap':round(gap,3)})
        legs+=1
        previous={'index':index,'goal':route[index],'confirmed':confirmed}
result={'legs':legs,'prematureTransitions':len(violations),'examples':violations[:5]}
print(json.dumps(result,ensure_ascii=False))
if (bool(violations))!=args.expect_stall:
    raise SystemExit(1)
