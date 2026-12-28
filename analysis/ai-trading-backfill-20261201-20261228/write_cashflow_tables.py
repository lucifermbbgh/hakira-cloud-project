import csv,contextlib,io,runpy
from decimal import Decimal
with contextlib.redirect_stdout(io.StringIO()): G=runpy.run_path('.runtime/ai-backfill-20261201-20261228/generate_backfill_report.py')
daily=G['daily']; INIT=G['INIT']; audit_info=G['audit_info']
ROOT='.runtime/ai-backfill-20261201-20261228'
rows=[]
for i,d in enumerate(daily):
 prev=daily[i-1]['eod'] if i else None
 e=d['eod']; r={'date':d['date']}
 for ind,key in [('MED','med'),('BANK','bank')]:
  r[f'{key}OpeningCash']=prev['cash'][ind] if prev else str(INIT)
  r[f'{key}SellNet']=str(sum(Decimal(s['amount'])-Decimal(s['sellFee']) for s in d['sells'] if s['industry']==ind))
  r[f'{key}BuyCost']=str(sum(Decimal(b['amount'])+Decimal(b['fee']) for b in d['buys'] if b['industry']==ind))
  r[f'{key}ClosingCash']=e['cash'][ind]; r[f'{key}MarketValue']=e['marketValue'][ind]; r[f'{key}Equity']=e['equity'][ind]
  prevEq=Decimal(prev['equity'][ind]) if prev else INIT
  r[f'{key}DayReturnPct']=str(((Decimal(e['equity'][ind])/prevEq-1)*100).quantize(Decimal('0.0001')))
 r['totalOpeningCash']=str(sum(Decimal((prev['cash'][k] if prev else str(INIT))) for k in ['MED','BANK']))
 r['totalSellNet']=str(sum(Decimal(s['amount'])-Decimal(s['sellFee']) for s in d['sells']))
 r['totalBuyCost']=str(sum(Decimal(b['amount'])+Decimal(b['fee']) for b in d['buys']))
 r['totalClosingCash']=str(sum(Decimal(e['cash'][k]) for k in ['MED','BANK']))
 r['totalMarketValue']=str(sum(Decimal(e['marketValue'][k]) for k in ['MED','BANK']))
 r['totalEquity']=e['equityTotal']; r['totalDayReturnPct']=e['dayReturnPct']; r['totalCumReturnPct']=e['cumReturnPct']; r['cumFees']=e['cumFees']; r['cumTurnover']=e['cumTurnover']
 rows.append(r)
with open(ROOT+'/daily-cashflow.csv','w',newline='',encoding='utf-8') as f:
 w=csv.DictWriter(f,fieldnames=list(rows[0].keys())); w.writeheader(); w.writerows(rows)
# audit/rule cumulative CSV
ar=[]; cumhit=0; cumtrig=0; last_cum=0
for d in daily:
 ai=audit_info(d['date']); cumhit+=len(d['industries']['MED']['top10'])+len(d['industries']['BANK']['top10']); ti=d['industries']['MED']['triggerPassCount']+d['industries']['BANK']['triggerPassCount']; cumtrig+=ti
 ar.append({'date':d['date'],'auditFindingCum':ai['cum'],'auditOpenCum':ai['open'],'auditNewToday':ai['cum']-last_cum,'auditRunToday':ai['runs'],'auditLatestHit':ai['latestHit'] if ai['latestHit'] is not None else '', 'auditLatestRuleCount':ai['latestRules'] if ai['latestRules'] is not None else '', 'scoreTop10HitToday':20,'scoreTop10HitCum':cumhit,'triggerPassToday':ti,'triggerPassCum':cumtrig,'b3AuditAttempt': 'SUCCESS 12-25 (ruleCount=8, totalHits=2)' if d['date']=='2026-12-25' else ''}); last_cum=ai['cum']
with open(ROOT+'/daily-audit-rule-cumulative.csv','w',newline='',encoding='utf-8') as f:
 w=csv.DictWriter(f,fieldnames=list(ar[0].keys())); w.writeheader(); w.writerows(ar)
print('cashflow rows',len(rows),'audit rows',len(ar)); print('captured columns',len(rows[0]))
