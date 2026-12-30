#!/usr/bin/env python3
"""PHASE3-18: apply the QA'd Baostock 5-minute 2026 full-year raw files to market_minute_bar (idempotent upsert)."""
from __future__ import annotations
import csv, gzip, json, sys, time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / '.runtime/phase318/baostock5m'
RAW = OUT / 'raw'

def tstr(t): return f'{t[8:10]}:{t[10:12]}:{t[12:14]}'

def main():
    import pymysql
    qa = json.loads((OUT/'qa_report.json').read_text())
    rawsum = qa['raw_summary']
    if rawsum['files_present'] != qa['candidate_codes']: raise SystemExit('missing raw files: %s/%s' % (rawsum['files_present'], qa['candidate_codes']))
    if rawsum['duplicate_rows']: raise SystemExit('duplicate raw rows: %s' % rawsum['duplicate_rows'])
    if sum(pc.get('badtime_rows',0) for pc in qa['per_code'].values()): raise SystemExit('badtime raw rows')
    if sum(pc.get('empty_or_bad_ohlc_rows',0) for pc in qa['per_code'].values()): raise SystemExit('empty/bad ohlc raw rows')
    codes = sorted(qa['per_code'])
    con = pymysql.connect(host='127.0.0.1', port=3307, user='root', password='root', database='hakira_ledger_dev', charset='utf8mb4', autocommit=False)
    cur=con.cursor()
    cur.execute("SELECT COUNT(*) FROM market_minute_bar WHERE interval_min=5 AND trade_date BETWEEN '2026-01-01' AND '2026-12-29'")
    before=cur.fetchone()[0]
    cur.execute("SELECT COUNT(*) FROM market_minute_bar WHERE interval_min=5 AND trade_date BETWEEN '2026-01-01' AND '2026-12-29' AND code IN (" + ','.join(['%s']*len(codes)) + ')', codes)
    before_cand=cur.fetchone()[0]
    print('before target5m',before,'candidate rows',before_cand, flush=True)
    sql = ('INSERT INTO market_minute_bar (code,trade_date,bar_time,interval_min,open,high,low,close,volume,amount,batch_id) '
           'VALUES (%s,%s,%s,5,%s,%s,%s,%s,%s,%s,%s) '
           'ON DUPLICATE KEY UPDATE open=VALUES(open), high=VALUES(high), low=VALUES(low), close=VALUES(close), volume=VALUES(volume), amount=VALUES(amount), batch_id=VALUES(batch_id)')
    total_insert_rows=0; per={}; t0=time.time()
    for idx,code in enumerate(codes,1):
        path=RAW/f'{code}_5min_2026.csv.gz'; batch=f'BAOSTOCK5M-2026FULL-{code}'
        rows=[]
        with gzip.open(path,'rt',newline='',encoding='utf-8') as f:
            for r in csv.DictReader(f):
                tm=tstr(r['time']); rows.append((code,r['date'],tm,r['open'],r['high'],r['low'],r['close'],int(r['volume']),r['amount'],batch))
        if not rows: raise SystemExit('no rows '+code)
        try:
            for i in range(0,len(rows),1000): cur.executemany(sql, rows[i:i+1000])
            con.commit()
        except Exception:
            con.rollback(); print('ROLLBACK at',code, flush=True); raise
        total_insert_rows+=len(rows); per[code]={'batch':batch,'rows':len(rows)}
        print(f'[{idx}/{len(codes)}] {code} upsert rows={len(rows)} elapsed={time.time()-t0:.1f}s', flush=True)
    cur.execute("SELECT COUNT(*) FROM market_minute_bar WHERE interval_min=5 AND trade_date BETWEEN '2026-01-01' AND '2026-12-29'")
    after=cur.fetchone()[0]
    cur.execute("SELECT COUNT(*),COUNT(DISTINCT code) FROM market_minute_bar WHERE interval_min=5 AND trade_date BETWEEN '2026-01-01' AND '2026-12-29' AND batch_id LIKE 'BAOSTOCK5M-2026FULL-%'")
    afterb=cur.fetchone()
    out={'window':['2026-01-01','2026-12-29'],'source':'baostock','adjustflag':'3 (不复权)','frequency':'5min','interval_min':5,'batch_prefix':'BAOSTOCK5M-2026FULL-',
         'before_target_5m_rows':before,'before_candidate_rows':before_cand,'upserted_raw_rows':total_insert_rows,'after_target_5m_rows':after, 'after_total_target_5m_rows':afterb[0],'after_distinct_codes':afterb[1],
         'existing_000938_policy':'existing 52-day Sina target rows were included in ON DUP KEY UPDATE; values replaced by Baostock after QA/backup (existing_000938_sina_5min_target.csv); 12-30 untouched',
         'per_code':per,'seconds':round(time.time()-t0,1)}
    (OUT/'apply_report.json').write_text(json.dumps(out,ensure_ascii=False,indent=2))
    print('DONE after',after,'baostock rows',afterb, 'seconds',round(time.time()-t0,1), flush=True)
    con.close()

if __name__=='__main__': main()
