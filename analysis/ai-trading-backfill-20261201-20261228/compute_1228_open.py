import json,runpy
from decimal import Decimal,ROUND_HALF_UP
G=runpy.run_path('.runtime/ai-backfill-20261201-20261228/generate_backfill_report.py')
plan=json.load(open('.runtime/ai-backfill-20261201-20261228/open_1228_plan.json'))
quotes=json.load(open('.runtime/ai-backfill-20261201-20261228/open_1228_quotes_tencent.json'))['rows']
qm={x['code']:x for x in quotes}
last=G['daily'][-1]['eod']; names=G['names']
def D2(x): return Decimal(str(x)).quantize(Decimal('0.01'),rounding=ROUND_HALF_UP)
def fee_sell(amt):
 a=D2(amt); return max(Decimal('5'),D2(a*Decimal('0.00025'))),D2(a*Decimal('0.00001')),D2(a*Decimal('0.0005'))
def fee_buy(amt):
 a=D2(amt); return max(Decimal('5'),D2(a*Decimal('0.00025'))),D2(a*Decimal('0.00001'))
sales=[]; buys=[]; cash={k:Decimal(last['cash'][k]) for k in ['MED','BANK']}; pos={k:[] for k in ['MED','BANK']}
for ind in ['MED','BANK']:
 for p in plan['hold'][ind]:
  q=qm[p['code']]; px=Decimal(str(q['open'])); qty=int(p['qty']); amt=D2(px*qty); cf,tf,sf=fee_sell(amt); net=amt-cf-tf-sf; fee=cf+tf+sf
  cash[ind]+=net
  pnl=net-Decimal(p['cost'])-Decimal(p['fee']); ret=(pnl/(Decimal(p['cost'])+Decimal(p['fee']))*100).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)
  sales.append({'industry':ind,'code':p['code'],'name':p['name'],'qty':qty,'buyDate':p['buyDate'],'buyPrice':p['buyPrice'],'sellDate':'2026-12-28','sellPrice':str(px),'amount':str(amt),'sellFee':str(fee),'netPnl':str(pnl),'netReturnPct':str(ret)})
for ind in ['MED','BANK']:
 for x in plan['scores'][ind]:
  q=qm[x['code']]; px=Decimal(str(q['open'])); qty=100; amt=D2(px*qty); cf,tf=fee_buy(amt); total=amt+cf+tf
  if cash[ind] < total: raise SystemExit(f'NO_CASH {ind} {x["code"]} {cash[ind]} {total}')
  cash[ind]-=total; pos[ind].append({'code':x['code'],'name':x['name'],'qty':qty,'buyPrice':str(px),'amount':str(amt),'fee':str(cf+tf),'rank':x['rank'],'score':x['score']}); buys.append({'industry':ind,'rank':x['rank'],'code':x['code'],'name':x['name'],'qty':qty,'price':str(px),'amount':str(amt),'fee':str(cf+tf),'score':x['score']})
# intraday mark at latest quote (11:56 frozen snapshot); NOT EOD
mv={k:sum(D2(Decimal(qm[p['code']]['price'])*p['qty']) for p in pos[k]) for k in ['MED','BANK']}
eq={k:cash[k]+mv[k] for k in ['MED','BANK']}
out={'asOf':'2026-12-28','quoteTime':'2026-12-28T11:56+08:00','quoteSource':'https://qt.gtimg.cn (public POC intraday snapshot)','cashAfterSalesBeforeBuys':{},'sales':sales,'buys':buys,'cashAfterOpen':{k:str(cash[k]) for k in cash},'intradayMarketValue':{k:str(mv[k]) for k in mv},'intradayEquity':{k:str(eq[k]) for k in eq},'intradayEquityTotal':str(sum(eq.values()))}
# calculate total proceeds & fees
out['salesAmount']=str(sum(Decimal(s['amount']) for s in sales)); out['salesFee']=str(sum(Decimal(s['sellFee']) for s in sales)); out['salesNetPnl']=str(sum(Decimal(s['netPnl']) for s in sales)); out['buyAmount']=str(sum(Decimal(b['amount']) for b in buys)); out['buyFee']=str(sum(Decimal(b['fee']) for b in buys))
json.dump(out,open('.runtime/ai-backfill-20261201-20261228/open_1228_result.json','w'),ensure_ascii=False,indent=2)
print('sales',len(sales),out['salesAmount'],out['salesNetPnl'],'buys',len(buys),out['buyAmount']); print('cash after',out['cashAfterOpen']); print('intraday eq',out['intradayEquity'],out['intradayEquityTotal'])
print('top sale losses',sorted(sales,key=lambda x:Decimal(x['netPnl']))[:3]); print('top sale gains',sorted(sales,key=lambda x:Decimal(x['netPnl']),reverse=True)[:3])
