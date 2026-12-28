import subprocess,math,json
from decimal import Decimal, ROUND_HALF_UP
from collections import defaultdict
from datetime import date, timedelta
MYSQL=['docker','exec','hakira_ledger_mysql','mysql','-uroot','-proot','--batch','--raw','--skip-column-names','hakira_ledger_dev','-e']
def sql(s):
 p=subprocess.run(MYSQL+[s],capture_output=True,text=True,timeout=60); assert p.returncode==0,p.stderr[:500]; return [l.split('\t') for l in p.stdout.splitlines() if l]
snap=sql("SELECT code,industry_code FROM quant_industry_snapshot_member WHERE snapshot_id='IND-SW2021-20261226-10c0202d'")
med=[c for c,i in snap if i.startswith('SW21-MED')]
allbank=[x[0] for x in sql("SELECT code FROM market_instrument WHERE name LIKE '%银行%' AND asset_type='STOCK' ORDER BY code")]
namedict={c:n for c,n in sql("SELECT code,name FROM market_instrument")}
codes=sorted(set(med)|set(allbank))
ql=','.join("'"+c+"'" for c in codes)
rows=sql(f"SELECT code,trade_date,open,high,low,close,amount,trade_status FROM market_daily_bar WHERE code IN ({ql}) AND trade_date BETWEEN '2025-10-01' AND '2026-12-25' ORDER BY code,trade_date")
by=defaultdict(list); bd={}
for c,d,o,h,l,cl,amt,ts in rows:
 r=(d,float(o) if o else None,float(h) if h else None,float(l) if l else None,float(cl) if cl else None,float(amt) if amt else 0.0,ts)
 bd[(c,d)]=r
 if cl is not None and float(cl)>0: by[c].append(r)
cal=sql("SELECT trade_date FROM market_calendar WHERE trade_date BETWEEN '2026-11-20' AND '2026-12-31' AND is_open=1 ORDER BY trade_date")
days=[x[0] for x in cal]; print('days',days)

def calc(bs):
 c=[x[4] for x in bs]; amt=[x[5] for x in bs]; n=len(c); m={}
 if n>=20:
  ma20=sum(c[-20:])/20; m['MA20']=ma20; m['CLOSE_MA20_DIST']=c[-1]/ma20-1; m['AMT20']=sum(amt[-20:])/20
 if n>=60:
  ma60=sum(c[-60:])/60; m['MA60']=ma60; m['TREND_STRENGTH']=c[-1]/ma60-1
 if n>=21:
  m['ROC20']=c[-1]/c[-21]-1
  rs=[c[i]/c[i-1]-1 for i in range(n-20,n)]; mean=sum(rs)/20; sq=sum((x-mean)**2 for x in rs); m['VOL20']=(math.sqrt(sq/19) if 20>1 else 0)*math.sqrt(252)
 if n>=15:
  gain=loss=0
  for i in range(n-14,n):
   d=c[i]-c[i-1]
   if d>0: gain+=d
   else: loss-=d
  m['RSI14']=50 if gain==0 and loss==0 else (100 if loss==0 else 100-100/(1+gain/loss))
 if n>=25:
  m['MA20_SLOPE']=(sum(c[-20:])/20)/(sum(c[-25:-5])/20)-1
 return m

def r6(v): return Decimal(str(v)).quantize(Decimal('0.000001'),rounding=ROUND_HALF_UP)
metric_cache={}
for i in range(len(days)):
 d=days[i]
 for c in codes:
  bs=[x for x in by[c] if x[0]<=d][-250:]
  if bs: metric_cache[(d,c)]={k:float(r6(v)) for k,v in calc(bs).items()}

dirs={'AMT20':'HIGHER','CLOSE_MA20_DIST':'HIGHER','MA20':'HIGHER','MA20_SLOPE':'HIGHER','MA60':'HIGHER','ROC20':'HIGHER','RSI14':'NEUTRAL','TREND_STRENGTH':'HIGHER','VOL20':'LOWER'}
weights={'TREND_STRENGTH':30,'ROC20':25,'VOL20':20,'AMT20':15,'RSI14':10}
def scores(d,codes):
 vm={c:metric_cache.get((d,c),{}) for c in codes}
 sortedv={m:sorted(v[m] for v in vm.values() if m in v) for m in weights}
 out=[]
 for c in codes:
  sw=0
  for m,w in weights.items():
   v=vm[c].get(m); p=0 if v is None else (max(0,1-abs(v-50)/50) if dirs[m]=='NEUTRAL' else (1-percentile(sortedv[m],v) if dirs[m]=='LOWER' else percentile(sortedv[m],v)))
   sw+=w*p
  out.append((c,Decimal(str(100*sw/100)).quantize(Decimal('0.01'),rounding=ROUND_HALF_UP),vm[c]))
 out.sort(key=lambda x:(-x[1],x[0]))
 return out
def percentile(sv,v):
 less=sum(1 for x in sv if x<v); eq=sum(1 for x in sv if x==v); return (less+0.5*eq)/len(sv)
for S in ['2026-11-30','2026-12-01','2026-12-24','2026-12-25']:
 for nm,univ in [('MED',med),('BANK',allbank)]:
  sc=scores(S,univ); top=sc[:10]
  cost=sum((bd[(c,S)].open or 0)*100 for c,_,_ in top) if False else None
  # use next day's open cost
  x=days.index(S); N=days[x+1] if x+1<len(days) else None
  cost=sum((bd[(c,N)][1] or 0)*100 for c,_,_ in top) if N in days else None
  print(S,nm,'top5',[(c,namedict.get(c),str(s)) for c,s,_ in sc[:5]],'costNextOpen',round(cost,2) if cost else None,'statuses_next',sorted(set(bd.get((c,N),('',''))[6] if N else '' for c,_,_ in top))[:5] if N else None)
