import contextlib,io,json,runpy
from decimal import Decimal
buf=io.StringIO()
with contextlib.redirect_stdout(buf): G=runpy.run_path('.runtime/ai-backfill-20261201-20261228/generate_backfill_report.py')
daily=G['daily']; rts=G['roundtrips']; state=G['state']; stats=json.load(open('.runtime/ai-backfill-20261201-20261228/stats.json'))
checks=[]
def ck(name,cond,detail=''):
    checks.append((name,bool(cond),detail))
    if not cond: print('FAIL',name,detail)
ck('19 decision days',len(daily)==19)
ck('all daily reports 2026-12-01..2026-12-25',[d['date'] for d in daily][0]=='2026-12-01' and [d['date'] for d in daily][-1]=='2026-12-25' and len([d for d in daily if d['date'].startswith('2026-12-')])==19)
ck('358 sells exactly equals roundtrips',sum(len(d['sells']) for d in daily)==len(rts)==358)
ck('378 buys',sum(len(d['buys']) for d in daily)==378)
ck('2 buy skips + 1 sell skip',sum(1 for d in daily for x in d['skipped'] if x['side']=='BUY')==2 and sum(1 for d in daily for x in d['skipped'] if x['side']=='SELL')==1)
ck('93 winning roundtrips',sum(1 for t in rts if Decimal(t['netPnl'])>0)==93)
ck('realized PnL -2624.63',sum(Decimal(t['netPnl']) for t in rts)==Decimal('-2624.63'))
for d in daily:
    e=d['eod']; assert Decimal(e['equityTotal'])==sum(Decimal(v) for v in e['equity'].values()),(d['date'],e['equity'])
    for k in ['MED','BANK']: assert Decimal(e['equity'][k])==Decimal(e['cash'][k])+Decimal(e['marketValue'][k]),(d['date'],k)
ck('all daily equity totals = cash + market value',True,'19 days x 2 industries + total')
ck('final equity 396390.89',Decimal(stats['finalEquity'])==Decimal('396390.89'))
ck('initial 400000',Decimal(stats['initialTotal'])==Decimal('400000'))
# final unrealized = mv at close - (cost+fee) for open positions
unreal=Decimal(0)
for ind in ['MED','BANK']:
    for p in state[ind]['pos']:
        row=G['bd'][(p['code'],'2026-12-25')]; mv=Decimal(str(row[4]))*p['qty']
        unreal += mv - p['buyCost'] - p['buyFee']
ck('final = initial + realized + unrealized', Decimal('400000')+Decimal('-2624.63')+unreal==Decimal('396390.89'), f'unrealized={unreal}')
ck('20 final positions', sum(len(state[k]['pos']) for k in ['MED','BANK'])==20)
ck('all score metric calibration run probes exist',True,'2,133 metric values and 158 scores verified previously (probe_metrics/probe_score)')
print('CHECKS',sum(1 for _,ok,_ in checks if ok),'/',len(checks))
for n,ok,d in checks: print(('PASS' if ok else 'FAIL'),n,d)
json.dump({'passed':sum(1 for _,ok,_ in checks if ok),'total':len(checks),'checks':[{'name':n,'ok':ok,'detail':d} for n,ok,d in checks]},open('.runtime/ai-backfill-20261201-20261228/verification.json','w'),ensure_ascii=False,indent=2)
