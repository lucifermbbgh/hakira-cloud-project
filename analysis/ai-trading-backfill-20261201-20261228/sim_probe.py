import subprocess,math,json
from decimal import Decimal, ROUND_HALF_UP
from collections import defaultdict
MYSQL=['docker','exec','hakira_ledger_mysql','mysql','-uroot','-proot','--batch','--raw','--skip-column-names','hakira_ledger_dev','-e']
def sql(s):
 p=subprocess.run(MYSQL+[s],capture_output=True,text=True,timeout=60); assert p.returncode==0,p.stderr[:500]; return [l.split('\t') for l in p.stdout.splitlines() if l]
snap=sql("SELECT code,industry_code FROM quant_industry_snapshot_member WHERE snapshot_id='IND-SW2021-20261226-10c0202d'")
med=[c for c,i in snap if i.startswith('SW21-MED')]
allbank=[x[0] for x in sql("SELECT code FROM market_instrument WHERE name LIKE '%银行%' AND asset_type='STOCK' ORDER BY code")]
names=dict(sql("SELECT code,name FROM market_instrument"))
codes=sorted(set(med)|set(allbank)); ql=','.join("'"+c+"'" for c in codes)
rows=sql(f"SELECT code,trade_date,open,high,low,close,amount,trade_status FROM market_daily_bar WHERE code IN ({ql}) AND trade_date BETWEEN '2025-10-01' AND '2026-12-25' ORDER BY code,trade_date")
by=defaultdict(list); bd={}
for c,d,o,h,l,cl,amt,ts in rows:
 r=(d,float(o) if o else None,float(h) if h else None,float(l) if l else None,float(cl) if cl else None,float(amt) if amt else 0.0,ts); bd[(c,d)]=r
 if cl is not None and float(cl)>0: by[c].append(r)
days=[x[0] for x in sql("SELECT trade_date FROM market_calendar WHERE trade_date BETWEEN '2026-11-20' AND '2026-12-31' AND is_open=1 ORDER BY trade_date")]
index={d:i for i,d in enumerate(days)}

def calc(bs):
 c=[x[4] for x in bs]; amt=[x[5] for x in bs]; n=len(c); m={}
 if n>=20:
  ma20=sum(c[-20:])/20; m['MA20']=ma20; m['CLOSE_MA20_DIST']=c[-1]/ma20-1; m['AMT20']=sum(amt[-20:])/20
 if n>=60:
  ma60=sum(c[-60:])/60; m['MA60']=ma60; m['TREND_STRENGTH']=c[-1]/ma60-1
 if n>=21:
  m['ROC20']=c[-1]/c[-21]-1
  rs=[c[i]/c[i-1]-1 for i in range(n-20,n)]; mean=sum(rs)/20; sq=sum((x-mean)**2 for x in rs); m['VOL20']=math.sqrt(sq/19)*math.sqrt(252)
 if n>=15:
  gain=loss=0
  for i in range(n-14,n):
   d=c[i]-c[i-1]
   if d>0: gain+=d
   else: loss-=d
  m['RSI14']=50 if gain==0 and loss==0 else (100 if loss==0 else 100-100/(1+gain/loss))
 if n>=25: m['MA20_SLOPE']=(sum(c[-20:])/20)/(sum(c[-25:-5])/20)-1
 return m

def r6(v): return Decimal(str(v)).quantize(Decimal('0.000001'),rounding=ROUND_HALF_UP)
met={}
for d in days:
 for c in codes:
  bs=[x for x in by[c] if x[0]<=d][-250:]
  if bs: met[(d,c)]={k:float(r6(v)) for k,v in calc(bs).items()}
dirs={'AMT20':'HIGHER','CLOSE_MA20_DIST':'HIGHER','MA20':'HIGHER','MA20_SLOPE':'HIGHER','MA60':'HIGHER','ROC20':'HIGHER','RSI14':'NEUTRAL','TREND_STRENGTH':'HIGHER','VOL20':'LOWER'}
weights={'TREND_STRENGTH':30,'ROC20':25,'VOL20':20,'AMT20':15,'RSI14':10}
def percentile(sv,v):
 less=sum(1 for x in sv if x<v); eq=sum(1 for x in sv if x==v); return (less+0.5*eq)/len(sv)
def scores(d,univ):
 vm={c:met.get((d,c),{}) for c in univ}; sortedv={m:sorted(v[m] for v in vm.values() if m in v) for m in weights}; out=[]
 for c in univ:
  sw=0
  for m,w in weights.items():
   v=vm[c].get(m); p=0 if v is None else (max(0,1-abs(v-50)/50) if dirs[m]=='NEUTRAL' else (1-percentile(sortedv[m],v) if dirs[m]=='LOWER' else percentile(sortedv[m],v)))
   sw+=w*p
  out.append((c,Decimal(str(100*sw/100)).quantize(Decimal('0.01'),rounding=ROUND_HALF_UP)))
 out.sort(key=lambda x:(-x[1],x[0])); return out

def r2(x): return x.quantize(Decimal('0.01'),rounding=ROUND_HALF_UP)
def buy_fee(amt):
 c=max(Decimal('5'), r2(amt*Decimal('0.00025'))); t=r2(amt*Decimal('0.00001')); return c,t

def sell_fee(amt):
 c=max(Decimal('5'),r2(amt*Decimal('0.00025'))); t=r2(amt*Decimal('0.00001')); s=r2(amt*Decimal('0.0005')); return c,t,s

buy_days=[d for d in days if '2026-12-01'<=d<='2026-12-25']
state={ 'MED': {'cash':Decimal('100000.00'),'pos':[]}, 'BANK': {'cash':Decimal('100000.00'),'pos':[]} }
trades=[]
for i,d in enumerate(buy_days):
 s=days[index[d]-1]
 for ind,univ in [('MED',med),('BANK',allbank)]:
  st=state[ind]
  # sell positions from yesterday at today open
  rem=[]; sold=[]
  for p in st['pos']:
   c,q=p['code'],p['qty']; row=bd.get((c,d));
   if row and row[6]=='NORMAL' and row[1]:
    amt=r2(Decimal(str(row[1]))*q); cf,tf,sf=sell_fee(amt); st['cash'] += amt-cf-tf-sf
    net=(amt-cf-tf-sf)-(p['cost']+p['buyfee']); sold.append((c,q,row[1],str(net),p['buyprice']))
   else: rem.append(p) # cannot sell today
  st['pos']=rem
  # new picks top5
  sc=scores(s,univ)[:10]
  top=sc[:5]
  bought=[]; skipped=[]
  for j,(c,score) in enumerate(top):
   row=bd.get((c,d))
   if not row or row[6]!='NORMAL' or not row[1]: skipped.append((c,score,row[6] if row else 'NO_BAR')); continue
   px=Decimal(str(row[1])); budget=(st['cash']/Decimal(5)).quantize(Decimal('0.01'),rounding=ROUND_HALF_UP) # fixed equal 1/5 of cash
   qty=int(budget/(px*100))*100
   if qty<=0: skipped.append((c,score,'LOT_TOO_EXPENSIVE')); continue
   amt=r2(px*qty); cf,tf=buy_fee(amt)
   while qty>0 and amt+cf+tf>st['cash']:
    qty-=100; amt=r2(px*qty); cf,tf=buy_fee(amt) if qty>0 else (Decimal(0),Decimal(0))
   if qty<=0: skipped.append((c,score,'NO_CASH')); continue
   st['cash']-=amt+cf+tf; st['pos'].append({'code':c,'qty':qty,'buyprice':float(px),'cost':amt,'buyfee':cf+tf,'s':s}); bought.append((c,qty,str(px),str(amt),str(cf+tf),str(score)))
  # report
  print(d,ind,'sold',len(sold),'bought',len(bought),'skipped',len(skipped),'cash',st['cash'],'pos',len(st['pos']),'top',[(c,str(scv)) for c,scv in top], 'skip',skipped)
