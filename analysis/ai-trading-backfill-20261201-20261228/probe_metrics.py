import subprocess,csv,io,json,math
from decimal import Decimal, ROUND_HALF_UP
from collections import defaultdict
MYSQL=['docker','exec','hakira_ledger_mysql','mysql','-uroot','-proot','--batch','--raw','--skip-column-names','hakira_ledger_dev','-e']
def sql(s):
    p=subprocess.run(MYSQL+[s],capture_output=True,text=True,timeout=60)
    if p.returncode: raise RuntimeError(p.stderr[:500])
    return [l.split('\t') for l in p.stdout.splitlines() if l]
# universe
snap=sql("SELECT code,industry_code FROM quant_industry_snapshot_member WHERE snapshot_id='IND-SW2021-20261226-10c0202d'")
med=[c for c,i in snap if i.startswith('SW21-MED')]
bank=[c for c,i in snap if i.startswith('SW21-BANK')]
print('snap med',len(med),'bank',len(bank))
allbank=[x[0] for x in sql("SELECT code FROM market_instrument WHERE name LIKE '%银行%' AND asset_type='STOCK' ORDER BY code")]
print('allbank',len(allbank))
codes=sorted(set(med)|set(allbank))
ql=','.join("'"+c+"'" for c in codes)
rows=sql(f"SELECT code,trade_date,close,amount FROM market_daily_bar WHERE code IN ({ql}) AND trade_date BETWEEN '2025-10-01' AND '2026-12-25' ORDER BY code,trade_date")
by=defaultdict(list)
for c,d,cl,amt in rows:
    if cl is not None and float(cl)>0: by[c].append((d,float(cl),float(amt) if amt else 0.0))
print('bars',len(rows),'codes with bars',len(by))

def calc(bs):
    c=[x[1] for x in bs]; amt=[x[2] for x in bs]; n=len(c); m={}
    if n>=20:
        ma20=sum(c[-20:])/20; m['MA20']=ma20; m['CLOSE_MA20_DIST']=c[-1]/ma20-1; m['AMT20']=sum(amt[-20:])/20
    if n>=60:
        ma60=sum(c[-60:])/60; m['MA60']=ma60; m['TREND_STRENGTH']=c[-1]/ma60-1
    if n>=21:
        m['ROC20']=c[-1]/c[-21]-1
        rs=[c[i]/c[i-1]-1 for i in range(n-20,n)]
        mean=sum(rs)/20; sq=sum((x-mean)**2 for x in rs); st=math.sqrt(sq/19) if 20>1 else 0
        m['VOL20']=st*math.sqrt(252)
    if n>=15:
        gain=loss=0
        for i in range(n-14,n):
            d=c[i]-c[i-1]
            if d>0: gain+=d
            else: loss-=d
        m['RSI14']=50 if gain==0 and loss==0 else (100 if loss==0 else 100-100/(1+gain/loss))
    if n>=25:
        now=sum(c[-20:])/20; prev=sum(c[-25:-5])/20; m['MA20_SLOPE']=now/prev-1
    return m

def r6(v): return str(Decimal(str(v)).quantize(Decimal('0.000001'),rounding=ROUND_HALF_UP))
for dt in ['2026-12-18','2026-12-22','2026-12-25']:
    mism=[]; cnt=0
    for c in med:
        bs=[x for x in by[c] if x[0]<=dt]
        if not bs: continue
        m=calc(bs); cnt+=1
        got={k:r6(v) for k,v in m.items()}
        db={k:v for k,v in sql(f"SELECT metric_code,value FROM quant_metric_value WHERE trade_date='{dt}' AND code='{c}'")}
        if not db: mism.append((c,'no_db')); continue
        for k,v in got.items():
            if str(Decimal(str(db.get(k))).normalize()) if db.get(k) else None:
                pass
            if Decimal(db.get(k,'0')) != Decimal(v): mism.append((c,k,v,db.get(k)))
    print(dt,'computed',cnt,'mismatch',len(mism),mism[:5])
