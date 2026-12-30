#!/usr/bin/env python3
"""PHASE3-18: QA the Baostock 2026 5-minute backfill against the 240-day calendar, daily bars and old 000938 Sina 5m."""
from __future__ import annotations
import csv, gzip, json, sys, os
from collections import defaultdict, Counter
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / '.runtime/phase318/baostock5m'
RAW = OUT / 'raw'

def connect():
    import pymysql
    return pymysql.connect(host='127.0.0.1', port=3307, user='root', password='root', database='hakira_ledger_dev', charset='utf8mb4')

def tstr(r):
    t = r['time']
    if len(t) != 17 or not t.isdigit(): return None
    return f'{t[8:10]}:{t[10:12]}:{t[12:14]}'

def compare_daily(agg, d):
    # returns list of field diffs (open,high,low,close,volume,amount)
    return [agg[i]-d[i] for i in range(6)]

def main():
    members = json.load((ROOT/'.runtime/phase318/it_service_members.json').open())
    codes = sorted({str(m['股票代码']).split('.')[0] for m in members})
    expected_times = ['09:35:00','09:40:00','09:45:00','09:50:00','09:55:00','10:00:00','10:05:00','10:10:00','10:15:00','10:20:00','10:25:00','10:30:00','10:35:00','10:40:00','10:45:00','10:50:00','10:55:00','11:00:00','11:05:00','11:10:00','11:15:00','11:20:00','11:25:00','11:30:00','13:05:00','13:10:00','13:15:00','13:20:00','13:25:00','13:30:00','13:35:00','13:40:00','13:45:00','13:50:00','13:55:00','14:00:00','14:05:00','14:10:00','14:15:00','14:20:00','14:25:00','14:30:00','14:35:00','14:40:00','14:45:00','14:50:00','14:55:00','15:00:00']
    c = connect(); cur = c.cursor()
    cur.execute("SELECT trade_date FROM market_calendar WHERE is_open=1 AND trade_date BETWEEN '2026-01-01' AND '2026-12-29' ORDER BY trade_date")
    cal = [str(r[0]) for r in cur.fetchall()]
    cur.execute("SELECT code,trade_date,open,high,low,close,volume,amount FROM market_daily_bar WHERE trade_date BETWEEN '2026-01-01' AND '2026-12-29'")
    daily = {}; daily_dates = defaultdict(set)
    for r in cur.fetchall():
        code = str(r[0]); dd=str(r[1]); daily[(code,dd)] = tuple(float(x) if x is not None else None for x in r[2:8]); daily_dates[code].add(dd)
    cur.execute("SELECT code,trade_date,bar_time,open,high,low,close,volume,amount FROM market_minute_bar WHERE interval_min=5 AND trade_date BETWEEN '2026-01-01' AND '2026-12-29'")
    existing = defaultdict(dict); existing_byday = defaultdict(list)
    for r in cur.fetchall():
        code=str(r[0]); dd=str(r[1]); existing[code][(dd,str(r[2]))] = tuple(float(x) for x in r[3:9]); existing_byday[(code,dd)].append(tuple(float(x) for x in r[3:9]))
    c.close()
    report = {'source':'baostock', 'window':['2026-01-01','2026-12-29'], 'calendar_days':len(cal), 'candidate_codes':len(codes),
              'expected_times':expected_times, 'expected_bars_per_full_day':48, 'per_code':{}, 'daily_compare':{}, 'existing_000938':{}}
    all_rows=0; total_expected=0; total_raw_days=0; raw_missing_cal=defaultdict(list); no_daily=defaultdict(list); raw_without_daily=defaultdict(list); partial=[]; invalids=[]; dups=[]; missing_compare=defaultdict(list)
    field_diff = Counter(); field_max = {'open':0,'high':0,'low':0,'close':0,'volume':0,'amount':0}; days_compared=0; days_diff=0; exact_days=0; ohlcv_exact_days=0; ohlcv_any_diff_days=0; occv_exact_days=0
    for code in codes:
        path = RAW / f'{code}_5min_2026.csv.gz'
        per = {'file':str(path.relative_to(ROOT)), 'exists':path.exists()}
        byday=defaultdict(list); times_seen=set(); row_n=0; empty=0; badtime=0; adj=Counter(); dup_count=0
        if path.exists():
            with gzip.open(path,'rt',newline='',encoding='utf-8') as f:
                rd=csv.DictReader(f); hdr=rd.fieldnames; per['header']=hdr
                for r in rd:
                    row_n+=1; d=r['date']; tm=tstr(r); tkey=(d,tm)
                    if tkey in times_seen: dup_count+=1; dups.append(f'{code} {d} {tm}')
                    times_seen.add(tkey); adj[r.get('adjustflag','')]+=1
                    if tm is None or tm not in expected_times: badtime+=1
                    vals=[]; ok=True
                    for k in ['open','high','low','close','volume','amount']:
                        try: vals.append(float(r[k]))
                        except Exception: ok=False; vals.append(0.0)
                    if not ok or any(vals[i]<=0 for i in range(4)) or vals[4]<0: empty+=1
                    byday[d].append((tm, vals))
        else:
            row_n=0
        all_rows += row_n; total_expected += row_n
        ds=set(byday); total_raw_days += len(ds)
        missing=sorted(set(cal)-ds); missd=sorted(daily_dates[code]-ds); extra=sorted(ds-daily_dates[code])
        if missing: raw_missing_cal[code]=missing
        if missd: no_daily[code]=missd
        if extra: raw_without_daily[code]=extra
        per.update({'rows':row_n,'days':len(ds),'missing_calendar_days':missing,'missing_daily_days':missd,'raw_dates_without_daily':extra,'adjustflags':dict(adj),'badtime_rows':badtime,'empty_or_bad_ohlc_rows':empty,'duplicates':dup_count})
        # per day counts
        bpd=Counter(len(v) for v in byday.values()); per['bars_per_day']=dict(sorted(bpd.items()))
        for d, rows in byday.items():
            if len(rows)!=48: partial.append({'code':code,'date':d,'bars':len(rows)})
        # compare daily aggregates for all feasible days
        for d in sorted(ds & daily_dates[code]):
            rows=byday[d]
            # sort by time ensures first/last
            rows=sorted(rows)
            o=rows[0][1][0]; cl=rows[-1][1][3]; hi=max(x[1][1] for x in rows); lo=min(x[1][2] for x in rows); vol=sum(x[1][4] for x in rows); amt=sum(x[1][5] for x in rows)
            agg=(o,hi,lo,cl,vol,amt); dd=daily[(code,d)]
            diffs=compare_daily(agg,dd); days_compared+=1
            for i,n in enumerate(['open','high','low','close','volume','amount']):
                field_max[n]=max(field_max[n],abs(diffs[i]))
                if (abs(diffs[i])>1e-4 if n!='volume' and n!='amount' else abs(diffs[i])>0.01): field_diff[n]+=1
            if any(abs(diffs[i]) > (1e-4 if i<4 else 0.01) for i in range(5)): ohlcv_any_diff_days+=1
            else: ohlcv_exact_days+=1
            if abs(diffs[0])<=1e-4 and abs(diffs[3])<=1e-4 and abs(diffs[4])<=0.01: occv_exact_days+=1
            if all(abs(diffs[i])<= (1e-4 if i<4 else 0.01) for i in range(5)) and abs(diffs[5])<=0.01: exact_days+=1
            else: days_diff+=1
        report['per_code'][code]=per
    report['raw_summary']={'rows':all_rows,'raw_code_days':total_raw_days,'codes_with_any_missing_calendar':len(raw_missing_cal),'missing_days_count':sum(len(v) for v in raw_missing_cal.values()),'missing_calendar_by_code':raw_missing_cal,'daily_missing_days_by_code':no_daily,'raw_without_daily':raw_without_daily,'partial_days':partial[:100],'partial_day_count':len(partial),'duplicate_rows':len(dups),'invalid_rows':invalids[:20],'invalid_count':len(invalids),'files_present':sum(1 for c in codes if (RAW/f'{c}_5min_2026.csv.gz').exists())}
    report['daily_compare']={'days_compared':days_compared,'all_fields_within_tol_days':exact_days,'ohlcv_exact_days':ohlcv_exact_days,'ohlcv_any_diff_days':ohlcv_any_diff_days,'open_close_volume_exact_days':occv_exact_days,'days_with_any_diff_including_amount':days_diff,'field_diff_date_counts':dict(field_diff),'max_abs_diff':field_max}
    # existing 000938 vs baostock
    ex = csv.DictReader((OUT/'existing_000938_sina_5min_target.csv').open(), delimiter='\t')
    exrows={}; exby=defaultdict(list)
    for r in ex:
        key=(str(r['trade_date']),str(r['bar_time'])); vals=tuple(float(r[x]) for x in ['open','high','low','close','volume','amount']); exrows[key]=vals; exby[key[0]].append(vals)
    bsraw = {}; bsby = defaultdict(list)
    with gzip.open(RAW/'000938_5min_2026.csv.gz','rt',newline='') as f:
        for r in csv.DictReader(f):
            tm=tstr(r); key=(r['date'],tm); vals=tuple(float(r[x]) for x in ['open','high','low','close','volume','amount']); bsraw[key]=vals; bsby[r['date']].append(vals)
    common=set(exrows)&set(bsraw); exonly=set(exrows)-set(bsraw); bsonly=set(bsraw)-set(exrows)
    diffs=Counter(); maxd={'open':0,'high':0,'low':0,'close':0,'volume':0,'amount':0}; an=0
    for k in common:
        if any(abs(exrows[k][i]-bsraw[k][i])> (0.01 if i<4 else 1e-4) for i in range(6)): an+=1
        for i,n in enumerate(['open','high','low','close','volume','amount']):
            dd=abs(exrows[k][i]-bsraw[k][i]); maxd[n]=max(maxd[n],dd)
            if dd>1e-4: diffs[n]+=1
    report['existing_000938']={'existing_rows':len(exrows),'existing_days':len(exby),'baostock_rows':len(bsraw),'overlap_keys':len(common),'existing_only_keys':len(exonly),'bs_only_keys':len(bsonly),'common_rows_with_diff_gt_0.01_price_or_gt_1e-4_other':an,'field_diff_counts':dict(diffs),'max_abs_diff':maxd}
    (OUT/'qa_report.json').write_text(json.dumps(report,ensure_ascii=False,indent=2))
    print(json.dumps({'raw_summary':report['raw_summary'],'daily_compare':report['daily_compare'],'existing_000938':report['existing_000938']},ensure_ascii=False,indent=2)[:6000])

if __name__=='__main__': main()
