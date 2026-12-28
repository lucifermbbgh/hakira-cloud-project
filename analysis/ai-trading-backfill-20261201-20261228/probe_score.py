import subprocess,decimal,math,json
from decimal import Decimal, ROUND_HALF_UP
MYSQL=['docker','exec','hakira_ledger_mysql','mysql','-uroot','-proot','--batch','--raw','--skip-column-names','hakira_ledger_dev','-e']
def sql(s):
 p=subprocess.run(MYSQL+[s],capture_output=True,text=True,timeout=60); assert p.returncode==0,p.stderr[:500]; return [l.split('\t') for l in p.stdout.splitlines() if l]
weights={'TREND_STRENGTH':30,'ROC20':25,'VOL20':20,'AMT20':15,'RSI14':10}
dirs={'AMT20':'HIGHER','CLOSE_MA20_DIST':'HIGHER','MA20':'HIGHER','MA20_SLOPE':'HIGHER','MA60':'HIGHER','ROC20':'HIGHER','RSI14':'NEUTRAL','TREND_STRENGTH':'HIGHER','VOL20':'LOWER'}
snap=sql("SELECT code,industry_code FROM quant_industry_snapshot_member WHERE snapshot_id='IND-SW2021-20261226-10c0202d'")
med=[c for c,i in snap if i.startswith('SW21-MED')]

def pct(sortedv,v):
 less=sum(1 for x in sortedv if x<v); eq=sum(1 for x in sortedv if x==v); return (less+0.5*eq)/len(sortedv)
def scores(codes,date):
 ql=','.join("'"+c+"'" for c in codes)
 rows=sql(f"SELECT code,metric_code,value FROM quant_metric_value WHERE trade_date='{date}' AND code IN ({ql})")
 vm={}
 for c,m,v in rows: vm.setdefault(c,{})[m]=float(v)
 sortedv={m:sorted(float(v) for cc in codes for mm,v in vm.get(cc,{}).items() if mm==m) for m in weights}
 out=[]
 for c in codes:
  sw=0
  for m,w in weights.items():
   v=vm.get(c,{}).get(m); p=0 if v is None else (max(0,1-abs(v-50)/50) if dirs[m]=='NEUTRAL' else (1-pct(sortedv[m],v) if dirs[m]=='LOWER' else pct(sortedv[m],v)))
   sw+=w*p
  sc=(Decimal(100*sw/100)).quantize(Decimal('0.01'),rounding=ROUND_HALF_UP)
  out.append((c,sc))
 out.sort(key=lambda x:(-x[1],x[0]))
 return out
for d in ['2026-12-18','2026-12-22']:
 run=sql(f"SELECT run_id FROM quant_rule_run WHERE trade_date='{d}' AND rule_id='QR-MED-SCORE-V1' ORDER BY created_at DESC LIMIT 1")
 if not run: print(d,'no run'); continue
 rid=run[0][0]
 db=sql(f"SELECT code,score,rank_no,triggered FROM quant_rule_result WHERE run_id='{rid}'")
 dbmap={c:(Decimal(s),int(r),int(t)) for c,s,r,t in db}
 sc=scores(med,d)
 mism=0
 for i,(c,s) in enumerate(sc):
  ds,dr,dt=dbmap.get(c,(None,None,None))
  if ds != s or dr != i+1: mism+=1
 print(d,rid,'scores',len(sc),'db',len(dbmap),'mism',mism,'top5',[(c,str(s)) for c,s in sc[:5]])
