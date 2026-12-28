import subprocess,math,json,csv,os
from decimal import Decimal, ROUND_HALF_UP
from collections import defaultdict

ROOT='.runtime/ai-backfill-20261201-20261228'
MYSQL=['docker','exec','hakira_ledger_mysql','mysql','-uroot','-proot','--batch','--raw','--skip-column-names','hakira_ledger_dev','-e']
def sql(s):
    p=subprocess.run(MYSQL+[s],capture_output=True,text=True,timeout=90)
    if p.returncode: raise RuntimeError(p.stderr[:1000])
    return [l.split('\t') for l in p.stdout.splitlines() if l]

snap=sql("SELECT code,industry_code FROM quant_industry_snapshot_member WHERE snapshot_id='IND-SW2021-20261226-10c0202d'")
med=sorted(c for c,i in snap if i.startswith('SW21-MED'))
bank=sorted(x[0] for x in sql("SELECT code FROM market_instrument WHERE name LIKE '%银行%' AND asset_type='STOCK' ORDER BY code"))
names=dict(sql("SELECT code,name FROM market_instrument"))
univ={'MED':med,'BANK':bank}
labels={'MED':'医药生物','BANK':'银行'}
assert len(med)==79 and len(bank)==38
codes=sorted(set(med)|set(bank)); ql=','.join("'"+c+"'" for c in codes)
rows=sql(f"SELECT code,trade_date,open,high,low,close,amount,trade_status FROM market_daily_bar WHERE code IN ({ql}) AND trade_date BETWEEN '2025-10-01' AND '2026-12-25' ORDER BY code,trade_date")
by=defaultdict(list); bd={}
for c,d,o,h,l,cl,amt,ts in rows:
    r=(d,float(o) if o else None,float(h) if h else None,float(l) if l else None,float(cl) if cl else None,float(amt) if amt else 0.0,ts)
    bd[(c,d)]=r
    if cl is not None and float(cl)>0: by[c].append(r)
days=[x[0] for x in sql("SELECT trade_date FROM market_calendar WHERE trade_date BETWEEN '2026-11-20' AND '2026-12-31' AND is_open=1 ORDER BY trade_date")]
idx={x[0]:(float(x[1]),float(x[2])) for x in sql("SELECT trade_date,open,close FROM market_index_bar WHERE index_code='000300' AND trade_date BETWEEN '2026-11-20' AND '2026-12-25'")}

# --- indicators (exact FactorCalculator double math) ---
def calc(bs):
    c=[x[4] for x in bs]; amt=[x[5] for x in bs]; n=len(c); m={}
    if n>=20:
        ma20=sum(c[-20:])/20; m['MA20']=ma20; m['CLOSE_MA20_DIST']=c[-1]/ma20-1; m['AMT20']=sum(amt[-20:])/20
    if n>=60:
        ma60=sum(c[-60:])/60; m['MA60']=ma60; m['TREND_STRENGTH']=c[-1]/ma60-1
    if n>=21:
        m['ROC20']=c[-1]/c[-21]-1
        rs=[c[i]/c[i-1]-1 for i in range(n-20,n)]; mean=sum(rs)/20; sq=sum((x-mean)**2 for x in rs)
        m['VOL20']=math.sqrt(sq/19)*math.sqrt(252)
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

DIRS={'AMT20':'HIGHER','CLOSE_MA20_DIST':'HIGHER','MA20':'HIGHER','MA20_SLOPE':'HIGHER','MA60':'HIGHER','ROC20':'HIGHER','RSI14':'NEUTRAL','TREND_STRENGTH':'HIGHER','VOL20':'LOWER'}
W={'TREND_STRENGTH':30,'ROC20':25,'VOL20':20,'AMT20':15,'RSI14':10}
def percentile(sv,v):
    less=sum(1 for x in sv if x<v); eq=sum(1 for x in sv if x==v); return (less+0.5*eq)/len(sv)
def scores(d,univkey):
    un=univ[univkey]; vm={c:met.get((d,c),{}) for c in un}
    sv={m:sorted(v[m] for v in vm.values() if m in v) for m in W}
    out=[]
    for c in un:
        sw=0; det=[]
        for m,w in W.items():
            v=vm[c].get(m); p=0 if v is None else (max(0,1-abs(v-50)/50) if DIRS[m]=='NEUTRAL' else (1-percentile(sv[m],v) if DIRS[m]=='LOWER' else percentile(sv[m],v)))
            sw+=w*p; det.append({'metric':m,'value':v,'weight':w,'pct':round(p,4),'direction':DIRS[m]})
        sc=Decimal(str(100*sw/100)).quantize(Decimal('0.01'),rounding=ROUND_HALF_UP)
        trig = vm[c].get('RSI14') is not None and vm[c]['RSI14']<70 and vm[c].get('TREND_STRENGTH') is not None and vm[c]['TREND_STRENGTH']>0 and vm[c].get('VOL20') is not None and vm[c]['VOL20']<0.60 and vm[c].get('AMT20') is not None and vm[c]['AMT20']>=50000000
        out.append({'code':c,'name':names.get(c,c),'score':sc,'detail':det,'trigger':trig})
    out.sort(key=lambda x:(-x['score'],x['code']))
    for i,x in enumerate(out): x['rank']=i+1; x['hit']=i<10
    return out

# --- accounting helpers ---
def D2(v): return Decimal(str(v)).quantize(Decimal('0.01'),rounding=ROUND_HALF_UP)
def buy_fees(amt):
    amt=D2(amt); return max(Decimal('5'),D2(amt*Decimal('0.00025'))), D2(amt*Decimal('0.00001'))
def sell_fees(amt):
    amt=D2(amt); return max(Decimal('5'),D2(amt*Decimal('0.00025'))), D2(amt*Decimal('0.00001')), D2(amt*Decimal('0.0005'))
INIT=Decimal('200000.00')
state={'MED':{'cash':INIT,'pos':[]},'BANK':{'cash':INIT,'pos':[]}}
roundtrips=[]; daily=[]; equity_series=[]; cum_fees=Decimal(0); cum_turnover=Decimal(0)
decision_days=[d for d in days if '2026-12-01'<=d<='2026-12-25']
for i,D in enumerate(decision_days):
    S=days[days.index(D)-1]
    day={'date':D,'signalDate':S,'industries':{},'sells':[],'buys':[],'skipped':[],'events':[]}
    # scores computed on S
    for ind in ['MED','BANK']:
        sc=scores(S,ind)
        day['industries'][ind]={'universeSize':len(univ[ind]),'top10':[{'rank':x['rank'],'code':x['code'],'name':x['name'],'score':str(x['score']),'trigger':x['trigger'],'detail':x['detail']} for x in sc[:10]],'top5': [x['code'] for x in sc[:5]], 'triggerPassCount':sum(1 for x in sc if x['trigger'])}
    # sell yesterday positions at today's open
    for ind in ['MED','BANK']:
        st=state[ind]; rem=[]
        for p in st['pos']:
            row=bd.get((p['code'],D)); px=row[1] if row else None; ts=row[6] if row else None
            if row and ts=='NORMAL' and px:
                q=Decimal(p['qty']); amt=D2(Decimal(str(px))*q); cf,tf,sf=sell_fees(amt); net=amt-cf-tf-sf
                st['cash']+=net; cum_fees+=cf+tf+sf
                rec={'date':D,'industry':ind,'code':p['code'],'name':names.get(p['code'],p['code']),'qty':p['qty'],'buyDate':p['buyDate'],'buyPrice':p['buyPrice'],'sellPrice':px,'amount':str(amt),'buyFee':str(p['buyFee']),'sellFee':str(cf+tf+sf),'netPnl':str(net-p['buyCost']-p['buyFee']),'netReturnPct':str(((net-(p['buyCost']+p['buyFee']))/(p['buyCost']+p['buyFee'])*100).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)),'buyScore':p['buyScore'],'entrySignal':p['signalDate']}
                roundtrips.append(rec); day['sells'].append(rec)
            else: rem.append(p); day['skipped'].append({'industry':ind,'code':p['code'],'side':'SELL','reason':ts or 'NO_BAR'})
        st['pos']=rem
    # buy today's top10 at open (each 100 shares)
    for ind in ['MED','BANK']:
        sc=scores(S,ind); st=state[ind]
        for x in sc[:10]:
            row=bd.get((x['code'],D)); px=row[1] if row else None; ts=row[6] if row else None
            if not row or ts!='NORMAL' or not px:
                day['skipped'].append({'industry':ind,'code':x['code'],'name':x['name'],'side':'BUY','reason':ts or 'NO_BAR','rank':x['rank'],'score':str(x['score'])}); continue
            qty=100; amt=D2(Decimal(str(px))*qty); cf,tf=buy_fees(amt)
            if st['cash'] < amt+cf+tf:
                day['skipped'].append({'industry':ind,'code':x['code'],'name':x['name'],'side':'BUY','reason':'NO_CASH','rank':x['rank'],'score':str(x['score'])}); continue
            st['cash']-=amt+cf+tf; cum_fees+=cf+tf; cum_turnover+=amt
            p={'code':x['code'],'qty':qty,'buyDate':D,'buyPrice':px,'buyCost':amt,'buyFee':cf+tf,'buyScore':str(x['score']),'signalDate':S}
            st['pos'].append(p)
            day['buys'].append({'date':D,'industry':ind,'code':x['code'],'name':x['name'],'qty':qty,'price':px,'amount':str(amt),'fee':str(cf+tf),'rank':x['rank'],'score':str(x['score'])})
    # EOD mark
    eod={'date':D,'cash':{},'marketValue':{},'equity':{},'cumulative':{}}
    total_eq=Decimal(0)
    for ind in ['MED','BANK']:
        st=state[ind]; mv=Decimal(0)
        for p in st['pos']:
            row=bd.get((p['code'],D)); cl=row[4] if row and row[4] else p['buyPrice']; mv+=D2(Decimal(str(cl))*p['qty'])
        eq=st['cash']+mv; eod['cash'][ind]=str(st['cash']); eod['marketValue'][ind]=str(mv); eod['equity'][ind]=str(eq); total_eq+=eq
    prev_eq=Decimal(equity_series[-1]['equityTotal']) if equity_series else INIT*2
    daily_ret=(total_eq/prev_eq-1)*100
    eod['equityTotal']=str(total_eq); eod['dayReturnPct']=str(daily_ret.quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)); eod['cumReturnPct']=str(((total_eq/(INIT*2)-1)*100).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP))
    eod['cumFees']=str(cum_fees); eod['cumTurnover']=str(cum_turnover)
    # benchmark close-to-close return for D
    prev_idx=idx.get(S); cur_idx=idx.get(D); eod['benchmarkReturnPct']=str((Decimal(str((cur_idx[1]/prev_idx[1]-1)*100))).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)) if prev_idx and cur_idx else None
    equity_series.append({'date':D,'equityTotal':str(total_eq),'dayReturnPct':eod['dayReturnPct'],'benchmarkReturnPct':eod['benchmarkReturnPct'],'cash':sum(Decimal(eod['cash'][x]) for x in ['MED','BANK']),'marketValue':sum(Decimal(eod['marketValue'][x]) for x in ['MED','BANK'])})
    day['eod']=eod; daily.append(day)

# drawdown from equity series
peak=-1.0; maxdd=0.0
for x in equity_series:
    eq=float(x['equityTotal']); peak=max(peak,eq); dd=(eq/peak-1)*100; maxdd=min(maxdd,dd)

wins=sum(1 for t in roundtrips if Decimal(t['netPnl'])>0)
total_pnl=sum(Decimal(t['netPnl']) for t in roundtrips)
print('decision days',len(decision_days),'roundtrips',len(roundtrips),'wins',wins,'winrate',round(100*wins/(len(roundtrips) or 1),2))
print('final equity',equity_series[-1] if equity_series else None)
print('maxdd',maxdd,'total fees',cum_fees,'turnover',cum_turnover)
print('last day eod',daily[-1]['eod'])
print('last day sells',len(daily[-1]['sells']),'buys',len(daily[-1]['buys']),'skipped',daily[-1]['skipped'])
print('all skipped',[(d['date'],d['skipped']) for d in daily if d['skipped']])

# ================= report output =================
import os,csv
os.makedirs(ROOT+'/daily',exist_ok=True)
# audit context
lead_find=sql("SELECT DATE(first_seen),rule_code,severity,status FROM audit_finding ORDER BY first_seen")
runrows=sql("SELECT DATE(start_time),start_time,status,rule_count,hit_count,new_count,run_id FROM audit_run WHERE DATE(start_time) BETWEEN '2026-11-20' AND '2026-12-28' ORDER BY start_time")
from collections import defaultdict as dd
aud_by_day=dd(list)
for d,rule,sev,st in lead_find: aud_by_day[d].append((rule,sev,st))
run_by_day=dd(list)
for d,tm,st,rc,hc,nc,rid in runrows: run_by_day[d].append({'t':tm,'status':st,'rc':int(rc),'hc':int(hc),'nc':int(nc),'id':rid})
all_new=[x for x in lead_find if x[0]<='2026-12-25']
all_new_cnt=len(all_new)
# get sorted list of 'new finding' dates for cumulative

def audit_info(D):
    cum=sum(1 for d,_,_,_ in lead_find if d<=D)
    openc=sum(1 for d,_,_,st in lead_find if d<=D and st=='OPEN')
    by_sev=dd(int)
    for d,r,sev,st in lead_find:
        if d<=D: by_sev[sev]+=1
    runs=run_by_day.get(D,[])
    latest=max(runs,key=lambda x:x['t']) if runs else None
    return {'cum':cum,'open':openc,'bySeverity':dict(by_sev),'runs':len(runs),'latestHit':latest['hc'] if latest else None,'latestRules':latest['rc'] if latest else None,'latestNew':latest['nc'] if latest else None}

def pct(v,d=2):
    try: return f'{float(v)*100:.{d}f}%'
    except: return '—'
def money(v,d=2):
    try: return f'{float(v):,.{d}f}'
    except: return str(v)

def write_csv(path, rows, fields):
    with open(path,'w',newline='',encoding='utf-8') as f:
        w=csv.DictWriter(f,fieldnames=fields,extrasaction='ignore'); w.writeheader(); w.writerows(rows)

# daily summary json/csv
summary_rows=[]
for day in daily:
    D=day['date']; e=day['eod']; ai=audit_info(D)
    top10m=day['industries']['MED']['top10']; top10b=day['industries']['BANK']['top10']
    summary_rows.append({'date':D,'signalDate':day['signalDate'],'equity':e['equityTotal'],'cash':str(sum(Decimal(e['cash'][x]) for x in ['MED','BANK'])),'marketValue':str(sum(Decimal(e['marketValue'][x]) for x in ['MED','BANK'])),'dayReturnPct':e['dayReturnPct'],'cumReturnPct':e['cumReturnPct'],'benchmarkReturnPct':e['benchmarkReturnPct'],'cumFees':e['cumFees'],'cumTurnover':e['cumTurnover'],'sellCount':len(day['sells']),'buyCount':len(day['buys']),'skippedCount':len(day['skipped']),'auditCum':ai['cum'],'auditOpenCum':ai['open'],'auditRunsToday':ai['runs'],'auditLatestHit':ai['latestHit'],'medTop5':','.join(x['code'] for x in top10m[:5]),'bankTop5':','.join(x['code'] for x in top10b[:5]),'medTop10':','.join(x['code'] for x in top10m),'bankTop10':','.join(x['code'] for x in top10b)})
with open(ROOT+'/daily-summary.json','w',encoding='utf-8') as f: json.dump(summary_rows,f,ensure_ascii=False,indent=2,default=str)
write_csv(ROOT+'/daily-summary.csv',summary_rows,list(summary_rows[0].keys()))
# all metrics candidates csv (top10 only, for report)
cand=[]
for day in daily:
    D=day['date'];
    for ind in ['MED','BANK']:
        for x in day['industries'][ind]['top10']:
            rec={'date':D,'signalDate':day['signalDate'],'industry':ind,'rank':x['rank'],'code':x['code'],'name':x['name'],'score':x['score'],'trigger':x['trigger']}
            for it in x['detail']: rec[it['metric']]=it['value']; rec[it['metric']+'_pct']=it['pct']
            cand.append(rec)
write_csv(ROOT+'/quant-candidates-top10.csv',cand,list(cand[0].keys()))
write_csv(ROOT+'/roundtrips.csv',roundtrips,list(roundtrips[0].keys()))
# equity series
write_csv(ROOT+'/equity.csv',[{'date':x['date'],'equity':x['equityTotal'],'dayReturnPct':x['dayReturnPct'],'benchmarkReturnPct':x['benchmarkReturnPct']} for x in equity_series],['date','equity','dayReturnPct','benchmarkReturnPct'])

# stats
real_pnl=sum(Decimal(t['netPnl']) for t in roundtrips)
avg_ret=sum(Decimal(t['netReturnPct']) for t in roundtrips)/len(roundtrips)
medlast=Decimal(daily[-1]['eod']['equity']['MED']); banklast=Decimal(daily[-1]['eod']['equity']['BANK'])
idx0=idx.get('2026-11-30'); idxn=idx.get('2026-12-25'); bench=(idxn[1]/idx0[1]-1)*100 if idx0 and idxn else None
initial=INIT*2
final=Decimal(equity_series[-1]['equityTotal'])
stats={'period':'2026-12-01..2026-12-25','initialTotal':str(initial),'finalEquity':str(final),'totalReturnPct':str(((final/initial-1)*100).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)),'realizedNetPnl':str(real_pnl),'winTrips':wins,'roundTrips':len(roundtrips),'winRatePct':str((Decimal(wins)*100/len(roundtrips)).quantize(Decimal('0.01'),rounding=ROUND_HALF_UP)),'avgNetReturnPct':str(avg_ret.quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)),'maxDrawdownPct':str(Decimal(str(maxdd)).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)),'cumFees':str(cum_fees),'cumTurnover':str(cum_turnover),'benchmarkCsi300Pct':str(Decimal(str(bench)).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)) if bench is not None else None,'medFinal':str(medlast),'bankFinal':str(banklast),'medReturnPct':str(((medlast/INIT-1)*100).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)),'bankReturnPct':str(((banklast/INIT-1)*100).quantize(Decimal('0.0001'),rounding=ROUND_HALF_UP)),'auditFindingsAllTime':len(lead_find),'auditFindingsThrough1225':all_new_cnt,'auditRules':8}
with open(ROOT+'/stats.json','w',encoding='utf-8') as f: json.dump(stats,f,ensure_ascii=False,indent=2,default=str)
print('STATS',json.dumps(stats,ensure_ascii=False,default=str))
