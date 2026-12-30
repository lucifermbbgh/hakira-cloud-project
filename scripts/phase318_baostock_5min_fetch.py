#!/usr/bin/env python3
"""PHASE3-18 second-round: fetch 2026 full-year 5-minute unadjusted bars for 801103 IT服务 members from Baostock."""
from __future__ import annotations
import csv, gzip, json, os, sys, time
from collections import Counter, defaultdict
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / '.runtime/phase318/baostock5m'
RAW = OUT / 'raw'
MEMBERS = ROOT / '.runtime/phase318/it_service_members.json'
START = '2026-01-01'
END = '2026-12-29'
FIELDS = ['date', 'time', 'code', 'open', 'high', 'low', 'close', 'volume', 'amount', 'adjustflag']

def bssymbol(item):
    code = str(item['股票代码']).strip()
    if '.' in code:
        c, ex = code.split('.', 1)
        return ('sh.' if ex.upper() == 'SH' else 'sz.' if ex.upper() == 'SZ' else ex.lower() + '.') + c
    c = code
    return ('sh.' if c.startswith('6') else 'sz.') + c

def main():
    RAW.mkdir(parents=True, exist_ok=True)
    members = json.load(MEMBERS.open())
    items = sorted({str(m['股票代码']).split('.')[0]: m for m in members}.values(), key=lambda m: str(m['股票代码']))
    shard = os.environ.get('PHASE318_SHARD', '')
    shard_suffix = ''
    if shard:
        si, sn = [int(x) for x in shard.split('/')]
        items = [x for j, x in enumerate(items) if j % sn == si]
        shard_suffix = f'.{si}of{sn}'
        print(f'shard {si}/{sn}: {len(items)} items', flush=True)
    import baostock as bs
    lg = bs.login()
    print('baostock login', lg.error_code, lg.error_msg, flush=True)
    if str(lg.error_code) != '0': raise SystemExit('baostock login failed')
    manifest = {}
    failures = []
    t0 = time.time()
    for i, it in enumerate(items, 1):
        code = str(it['股票代码']).split('.')[0]; sym = bssymbol(it)
        path = RAW / f'{code}_5min_2026.csv.gz'
        if path.exists() and path.stat().st_size > 100:
            with gzip.open(path, 'rt', newline='') as f:
                n = sum(1 for _ in f) - 1
            manifest[code] = {'symbol': sym, 'rows': n, 'file': str(path.relative_to(ROOT)), 'resumed': True}
            print(f'[{i}/{len(items)}] {code} resume rows={n}', flush=True)
            continue
        t = time.time(); rows=[]; errs=[]
        try:
            rs = bs.query_history_k_data_plus(sym, ','.join(FIELDS), start_date=START, end_date=END, frequency='5', adjustflag='3')
            if str(rs.error_code) != '0': errs.append(f'query error {rs.error_code} {rs.error_msg}')
            while str(rs.error_code) == '0' and rs.next():
                rows.append(rs.get_row_data())
            if str(rs.error_code) != '0' and not errs: errs.append(f'next error {rs.error_code} {rs.error_msg}')
        except Exception as e:
            errs.append(f'{type(e).__name__}: {e}')
        if errs or not rows:
            failures.append({'code': code, 'symbol': sym, 'errors': errs, 'rows': len(rows)})
            print(f'[{i}/{len(items)}] {code} FAILED rows={len(rows)} {errs[:2]}', flush=True)
            continue
        tmp = path.with_suffix('.csv.gz.tmp')
        with gzip.open(tmp, 'wt', encoding='utf-8', newline='') as gz:
            w = csv.writer(gz); w.writerow(FIELDS); w.writerows(rows)
        os.replace(tmp, path)
        byday = defaultdict(list); seen=set(); dup=0
        for r in rows:
            d = r[0]; tm = r[1]; key=(d,tm)
            if key in seen: dup += 1
            seen.add(key); byday[d].append(r)
        days=len(byday); counts=Counter(len(v) for v in byday.values());
        manifest[code] = {'symbol': sym, 'rows': len(rows), 'days': days, 'bars_per_day': dict(sorted(counts.items())), 'duplicates': dup,
                          'first': rows[0][0], 'last': rows[-1][0], 'first_time': rows[0][1], 'last_time': rows[-1][1],
                          'adjustflag': sorted(set(r[-1] for r in rows)), 'file': str(path.relative_to(ROOT)), 'query_seconds': round(time.time()-t,2)}
        print(f'[{i}/{len(items)}] {code} rows={len(rows)} days={days} dup={dup} qs={time.time()-t:.1f}s', flush=True)
    bs.logout()
    out={'start': START, 'end': END, 'frequency': '5', 'adjustflag': '3', 'source': 'baostock',
         'fetched_at': datetime.now().isoformat(timespec='seconds'), 'members': len(items), 'raw_manifest': manifest, 'failures': failures, 'seconds': round(time.time()-t0,1)}
    (OUT/f'fetch_manifest{shard_suffix}.json').write_text(json.dumps(out, ensure_ascii=False, indent=2))
    print('DONE', len(manifest), 'failures', len(failures), 'seconds', round(time.time()-t0,1), flush=True)
    if failures: print('FAILURES', json.dumps(failures, ensure_ascii=False)[:2000], flush=True)

if __name__ == '__main__': main()
