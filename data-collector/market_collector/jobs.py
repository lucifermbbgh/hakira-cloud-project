import gzip
import json
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import date, datetime, time as dt_time, timedelta
from pathlib import Path

from .db import MarketDb
from .normalize import (apply_daily_context, normalize_calendar, normalize_daily_rows,
                        normalize_instruments, normalize_minute_rows)
from .quality import check_daily, check_index, check_minute
from .source import AkShareSource

# A 股收盘时间（本地时区 Asia/Shanghai）；15:05 之前视为当日数据尚未结算
MARKET_SETTLE_TIME = dt_time(15, 5)


def settled_trading_day(db, end: str) -> str:
    """数据截止交易日：end 包含今天且尚未到 15:05 时回退到上一交易日，其余取 <= end 的最近交易日。"""
    today = date.today().isoformat()
    cutoff = end
    if end >= today and datetime.now().time() < MARKET_SETTLE_TIME:
        cutoff = (date.fromisoformat(end) - timedelta(days=1)).isoformat()
    _, last = db.calendar_bounds("1990-01-01", cutoff)
    if last:
        return last
    _, last2 = db.calendar_bounds("1990-01-01", end)
    return last2 or end

RAW_DIR = Path(__file__).resolve().parent.parent / "raw"


def _snapshot(name: str, payload, compress: bool = False) -> Path:
    RAW_DIR.mkdir(parents=True, exist_ok=True)
    suffix = ".json.gz" if compress else ".json"
    path = RAW_DIR / f"{name}-{datetime.now():%Y%m%d%H%M%S}{suffix}"
    text = json.dumps(payload, ensure_ascii=False)
    if compress:
        with gzip.open(path, "wt", encoding="utf-8") as fh:
            fh.write(text)
    else:
        path.write_text(text, encoding="utf-8")
    return path


def _retry(fn, retries: int = 3, base_delay: float = 1.0, on_retry=None):
    """执行 fn(attempt) 并在失败时指数退避重试。"""
    last = None
    for attempt in range(1, max(retries, 1) + 1):
        try:
            return fn(attempt)
        except Exception as e:
            last = e
            if attempt < retries:
                if on_retry:
                    on_retry(attempt, e)
                time.sleep(base_delay * (2 ** (attempt - 1)))
    raise last


def sync_calendar(db: MarketDb, source: AkShareSource) -> dict:
    batch = f"CAL-{datetime.now():%Y%m%d%H%M%S}"
    job_id = db.start_job("CALENDAR", batch_id=batch)
    try:
        raw = source.trading_calendar()
        _snapshot("calendar", raw)
        rows = normalize_calendar(raw)
        inserted = db.upsert_calendar(rows)
        db.finish_job(job_id, "SUCCESS", len(raw), inserted)
        return {"batch": batch, "fetched": len(raw), "inserted": inserted}
    except Exception as e:
        db.finish_job(job_id, "FAILED", error=str(e))
        raise


def sync_instruments(db: MarketDb, source: AkShareSource) -> dict:
    batch = f"INS-{datetime.now():%Y%m%d%H%M%S}"
    job_id = db.start_job("INSTRUMENT", batch_id=batch)
    try:
        raw = source.instruments()
        _snapshot("instruments", raw)
        rows = normalize_instruments(raw)
        inserted = db.upsert_instruments(rows)
        db.finish_job(job_id, "SUCCESS", len(raw), inserted)
        return {"batch": batch, "fetched": len(raw), "inserted": inserted}
    except Exception as e:
        db.finish_job(job_id, "FAILED", error=str(e))
        raise


def _factor_rows(code: str, asset_type: str, events: list[dict]) -> list[dict]:
    """新浪 hfq.js 事件 → market_adjust_factor 行。股票保留乘以后复权因子，ETF 保留累计分红。"""
    rows = []
    for e in events:
        f = e.get("factor")
        if f is None:
            if asset_type == "ETF":
                f = 1.0
            else:
                continue
        rows.append({
            "trade_date": e["date"],
            "factor": f,
            "cum_dividend": e.get("cum_dividend"),
            "reason": "DIVIDEND" if asset_type == "ETF" else "EX_RIGHTS",
        })
    return rows


def sync_daily(db: MarketDb, source: AkShareSource, *, start: str = "2018-01-01",
               end: str | None = None, codes: list[str] | None = None,
               asset_type: str | None = None, limit: int | None = None,
               sleep_seconds: float = 0.2, retries: int = 3, resume: bool = True,
               workers: int = 1, incremental: bool = False, log=print) -> dict:
    """采集日线 + 复权因子（股票/ETF），幂等 upsert，成功一个标的记一条任务。

    - resume=True 时跳过“指定截止日已成功”的标的（同范围重跑用 --force）；
    - incremental=True 时每个标的只回补最近 30 天窗口（每日增量调度用）；
    - 任一标的出现 HIGH 质量问题则拒绝该标的写入并记 FAILED，其余标的继续；
    - workers>1 时仅并行取数，写库仍在主线程串行（单连接）；
    - 数据集按运行记一条 market_dataset，结束时回写质量状态与总行数。
    """
    started = datetime.now()
    end = end or date.today().isoformat()
    batch = f"DAY-{started:%Y%m%d%H%M%S}"
    instruments = db.list_instruments(asset_type=asset_type, codes=codes)
    if limit:
        instruments = instruments[:limit]
    first_day, last_day = db.calendar_bounds(start, end)
    first_day = first_day or start
    last_day = settled_trading_day(db, end) or last_day or end
    coverage = db.daily_coverage() if (incremental or resume) else {}
    done = set()
    if resume:
        done = {c for c in db.completed_settled_codes("DAILY", last_day)
                if (coverage.get(c) or "") >= last_day}
    todo = [i for i in instruments if i["code"] not in done]
    dataset_id = db.create_dataset("DAILY", first_day, last_day, 0, batch)
    stats = {
        "batch": batch, "dataset_id": dataset_id, "requested": len(instruments),
        "skipped": len(instruments) - len(todo), "processed": 0, "failed": 0,
        "rows": 0, "issues": 0, "sources": {}, "failures": [],
    }
    workers = max(1, int(workers or 1))
    log(f"[sync-daily] batch={batch} 请求={len(instruments)} 跳过={stats['skipped']} "
        f"待采={len(todo)} 范围={start}~{end} 截止日={last_day} 并发={workers} 增量={incremental}")

    fetch_start = (date.fromisoformat(start) - timedelta(days=30)).isoformat()

    def fetch_one(inst):
        """仅网络取数（可并行）：返回 (raw_rows, source_name, factor_events)。"""
        code = inst["code"]
        code_start = fetch_start
        cov = coverage.get(code)
        if incremental and cov:
            # 增量：只回补到最近 30 天（保留前收/复权上下文）
            code_start = max((date.fromisoformat(cov) - timedelta(days=30)).isoformat(), fetch_start)

        def fetch(_attempt):
            return source.daily_bars(code, inst["market"], inst["asset_type"], code_start, end)

        raw_rows, source_name = _retry(fetch, retries=retries, base_delay=1.0)
        events = _retry(lambda a: source.factor_events(code, inst["market"]),
                        retries=retries, base_delay=1.0)
        return raw_rows, source_name, events

    def fail(code, symbol_batch, message):
        db.finish_job(db.start_job("DAILY", data_date=last_day, batch_id=symbol_batch,
                                   target_code=code), "FAILED", 0, 0, message)
        stats["failed"] += 1
        stats["failures"].append(code)
        log(f"[FAIL] {code}: {message}")

    def handle(inst, outcome):
        code = inst["code"]
        symbol_batch = f"{batch}-{code}"
        if isinstance(outcome, Exception):
            fail(code, symbol_batch, str(outcome))
            return
        raw_rows, source_name, events = outcome
        job_id = db.start_job("DAILY", data_date=last_day, batch_id=symbol_batch, target_code=code)
        try:
            _snapshot(f"daily-{code}", {"code": code, "source": source_name,
                                        "start": fetch_start, "end": end, "rows": raw_rows},
                      compress=True)
            _snapshot(f"factor-{code}", {"code": code, "events": events})

            norm = normalize_daily_rows(raw_rows)
            event_rows = [{"trade_date": e["date"], "factor": e.get("factor"),
                           "cum_dividend": e.get("cum_dividend")} for e in events]
            enriched_all = apply_daily_context(
                norm["rows"], event_rows, inst["asset_type"],
                inst.get("price_limit_pct"), inst.get("tick_size"))
            rows = [r for r in enriched_all if start <= r["trade_date"] <= last_day]

            issues = check_daily(
                rows, invalid_rows=norm["invalid_rows"], duplicate_dates=norm["duplicate_dates"],
                suspended_rows=norm.get("suspended_rows", 0),
                asset_type=inst["asset_type"],
                price_limit_pct=float(inst.get("price_limit_pct") or 10),
                factor_event_count=len(events), raw_count=len(raw_rows))
            if issues:
                db.insert_quality_reports(symbol_batch, issues)
                stats["issues"] += len(issues)

            high = [i for i in issues if i["severity"] == "HIGH"]
            if high:
                db.finish_job(job_id, "FAILED", len(raw_rows), 0,
                              "质量规则拒绝: " + ",".join(i["rule_code"] for i in high))
                stats["failed"] += 1
                stats["failures"].append(code)
                log(f"[FAIL] {code} 质量规则拒绝: {[i['rule_code'] for i in high]}")
            else:
                inserted = db.replace_symbol_daily(
                    code, rows, _factor_rows(code, inst["asset_type"], events), symbol_batch)
                db.finish_job(job_id, "SUCCESS", len(raw_rows), inserted)
                stats["processed"] += 1
                stats["rows"] += inserted
                stats["sources"][source_name] = stats["sources"].get(source_name, 0) + 1
        except Exception as e:
            db.finish_job(job_id, "FAILED", len(raw_rows), 0, str(e))
            stats["failed"] += 1
            stats["failures"].append(code)
            log(f"[FAIL] {code}: {e}")

    executor = ThreadPoolExecutor(max_workers=workers) if workers > 1 else None
    idx = 0
    try:
        for chunk_start in range(0, len(todo), workers):
            chunk = todo[chunk_start:chunk_start + workers]
            if executor is not None:
                futures = [executor.submit(fetch_one, inst) for inst in chunk]
                outcomes = []
                for fut in futures:
                    try:
                        outcomes.append(fut.result())
                    except Exception as e:  # 单标的取数失败，不影响后续
                        outcomes.append(e)
            else:
                outcomes = []
                for inst in chunk:
                    try:
                        outcomes.append(fetch_one(inst))
                    except Exception as e:
                        outcomes.append(e)
            for inst, outcome in zip(chunk, outcomes):
                handle(inst, outcome)
                idx += 1
            if idx % 100 < workers or idx == len(todo):
                log(f"[sync-daily] 进度 {idx}/{len(todo)} 成功={stats['processed']} "
                    f"失败={stats['failed']} 行数={stats['rows']} 耗时={(datetime.now()-started)}")
            if sleep_seconds:
                time.sleep(sleep_seconds)
    finally:
        if executor is not None:
            executor.shutdown(wait=False)

    quality = "FAIL" if stats["failed"] else ("WARN" if stats["issues"] else "PASS")
    db.finish_dataset(dataset_id, quality, stats["rows"])
    stats["quality_status"] = quality
    stats["elapsed_seconds"] = round((datetime.now() - started).total_seconds(), 1)
    return stats

DEFAULT_INDEXES = [
    {"code": "000001", "name": "上证指数", "market": "SSE", "category": "综合指数"},
    {"code": "399001", "name": "深证成指", "market": "SZSE", "category": "综合指数"},
    {"code": "399006", "name": "创业板指", "market": "SZSE", "category": "综合指数"},
    {"code": "000300", "name": "沪深300", "market": "CSI", "category": "规模指数"},
    {"code": "000905", "name": "中证500", "market": "CSI", "category": "规模指数"},
    {"code": "000852", "name": "中证1000", "market": "CSI", "category": "规模指数"},
    {"code": "000688", "name": "科创50", "market": "SSE", "category": "规模指数"},
    {"code": "000016", "name": "上证50", "market": "SSE", "category": "规模指数"},
]
DEFAULT_INDEX_CODES = [x["code"] for x in DEFAULT_INDEXES]
DEFAULT_MINUTE_ETFS = ["510300", "510050", "510500", "159915", "159919", "588000", "512880",
                       "512690", "159949", "512100"]


def sync_index(db: MarketDb, source: AkShareSource, *, codes: list[str] | None = None,
               start: str = "2018-01-01", end: str | None = None,
               sleep_seconds: float = 0.1, retries: int = 3, resume: bool = True,
               log=print) -> dict:
    """采集指数日线（默认 8 个常用指数），幂等 upsert，每个指数记一条 INDEX 任务。"""
    started = datetime.now()
    end = end or date.today().isoformat()
    batch = f"IDX-{started:%Y%m%d%H%M%S}"
    index_codes = list(codes) if codes else list(DEFAULT_INDEX_CODES)
    first_day, _ = db.calendar_bounds(start, end)
    first_day = first_day or start
    last_day = settled_trading_day(db, end)
    # 指数名称字典（market_index）随采集同步，供查询接口返回中文名称
    db.upsert_index_meta([{"index_code": x["code"], "index_name": x["name"],
                          "market": x["market"], "category": x["category"]} for x in DEFAULT_INDEXES])
    coverage = db.index_coverage() if resume else {}
    done = set()
    if resume:
        done = {c for c in db.completed_settled_codes("INDEX", last_day)
                if (coverage.get(c) or "") >= last_day}
    todo = [c for c in index_codes if c not in done]
    dataset_id = db.create_dataset("INDEX", first_day, last_day, 0, batch)
    stats = {"batch": batch, "dataset_id": dataset_id, "requested": len(index_codes),
             "skipped": len(index_codes) - len(todo), "processed": 0, "failed": 0,
             "rows": 0, "issues": 0, "failures": []}
    log(f"[sync-index] batch={batch} 请求={len(index_codes)} 跳过={stats['skipped']} "
        f"待采={len(todo)} 范围={start}~{end} 截止日={last_day}")
    for code in todo:
        symbol_batch = f"{batch}-{code}"
        job_id = db.start_job("INDEX", data_date=last_day, batch_id=symbol_batch, target_code=code)
        try:
            raw = _retry(lambda a: source.index_daily(code, start, end),
                         retries=retries, base_delay=1.0)
            _snapshot(f"index-{code}", {"code": code, "start": start, "end": end, "rows": raw},
                      compress=True)
            norm = normalize_daily_rows(raw)
            rows = [r for r in norm["rows"] if start <= r["trade_date"] <= last_day]
            issues = check_index(rows, invalid_rows=norm["invalid_rows"],
                                 duplicate_dates=norm["duplicate_dates"])
            if issues:
                db.insert_quality_reports(symbol_batch, issues)
                stats["issues"] += len(issues)
            high = [i for i in issues if i["severity"] == "HIGH"]
            if high:
                db.finish_job(job_id, "FAILED", len(raw), 0,
                              "质量规则拒绝: " + ",".join(i["rule_code"] for i in high))
                stats["failed"] += 1
                stats["failures"].append(code)
                log(f"[FAIL] {code} 质量规则拒绝: {[i['rule_code'] for i in high]}")
            else:
                index_rows = [{"index_code": code, "trade_date": r["trade_date"],
                               "open": r["open"], "high": r["high"], "low": r["low"],
                               "close": r["close"], "volume": r["volume"], "amount": r["amount"]}
                              for r in rows]
                n = db.upsert_index_bars(index_rows, symbol_batch)
                db.finish_job(job_id, "SUCCESS", len(raw), n)
                stats["processed"] += 1
                stats["rows"] += n
        except Exception as e:
            db.finish_job(job_id, "FAILED", 0, 0, str(e))
            stats["failed"] += 1
            stats["failures"].append(code)
            log(f"[FAIL] {code}: {e}")
        if sleep_seconds:
            time.sleep(sleep_seconds)
    quality = "FAIL" if stats["failed"] else ("WARN" if stats["issues"] else "PASS")
    db.finish_dataset(dataset_id, quality, stats["rows"])
    stats["quality_status"] = quality
    stats["elapsed_seconds"] = round((datetime.now() - started).total_seconds(), 1)
    return stats


def sync_minute(db: MarketDb, source: AkShareSource, *, interval: int = 5,
                codes: list[str] | None = None, limit: int | None = None,
                end: str | None = None, sleep_seconds: float = 0.1, retries: int = 3,
                resume: bool = True, workers: int = 2, log=print) -> dict:
    """采集分钟线（默认范围：沪深300成分股 + 常用 ETF；新浪源，最近约 2000 根）。

    - 成功一个标的记一条 MINUTE 任务（job_type=MINUTE, target_code, data_date=截止交易日）；
    - HIGH 质量问题拒绝该标的写入；--force（resume=False）强制重采。
    """
    started = datetime.now()
    end = end or date.today().isoformat()
    interval = int(interval)
    if interval not in (1, 5, 15, 30, 60):
        raise ValueError("interval 只支持 1/5/15/30/60")
    batch = f"MIN-{started:%Y%m%d%H%M%S}"
    if codes:
        universe = sorted(set(codes))
    else:
        universe = sorted(set(source.hs300_codes()) | set(DEFAULT_MINUTE_ETFS))
    if limit:
        universe = universe[:limit]
    instruments = {i["code"]: i for i in db.list_instruments(codes=universe)}
    targets = [instruments[c] for c in universe if c in instruments]
    missing = [c for c in universe if c not in instruments]
    last_day = settled_trading_day(db, end)
    done = db.completed_settled_codes("MINUTE", last_day) if resume else set()
    if resume and done:
        # 同一 MINUTE 完成记录不区分 interval；只跳过确有本周期数据的标的。
        cov = db.minute_coverage(interval)
        done = {c for c in done if cov.get(c) == str(last_day)}
    todo = [i for i in targets if i["code"] not in done]
    dataset_id = db.create_dataset("MINUTE", None, last_day, 0, batch)
    stats = {"batch": batch, "dataset_id": dataset_id, "interval": interval,
             "requested": len(universe), "skipped": len(targets) - len(todo),
             "missing_instrument": len(missing), "processed": 0, "failed": 0,
             "rows": 0, "issues": 0, "failures": [], "min_date": None, "max_date": None}
    workers = max(1, int(workers or 1))
    log(f"[sync-minute] batch={batch} interval={interval} 请求={len(universe)} "
        f"跳过={stats['skipped']} 待采={len(todo)} 缺失标的={len(missing)} 截止日={last_day} 并发={workers}")

    def fetch_one(inst):
        code = inst["code"]

        def fetch(_attempt):
            return source.minute_bars(code, inst["market"], period=str(interval))

        return _retry(fetch, retries=retries, base_delay=1.0)

    def handle(inst, outcome):
        code = inst["code"]
        symbol_batch = f"{batch}-{code}"
        if isinstance(outcome, Exception):
            job_id = db.start_job("MINUTE", data_date=last_day, batch_id=symbol_batch, target_code=code)
            db.finish_job(job_id, "FAILED", 0, 0, str(outcome))
            stats["failed"] += 1
            stats["failures"].append(code)
            log(f"[FAIL] {code}: {outcome}")
            return
        raw_rows = outcome
        job_id = db.start_job("MINUTE", data_date=last_day, batch_id=symbol_batch, target_code=code)
        try:
            _snapshot(f"minute-{code}-{interval}",
                      {"code": code, "interval": interval, "rows": raw_rows}, compress=True)
            norm = normalize_minute_rows(raw_rows, interval)
            rows = [r for r in norm["rows"] if r["trade_date"] <= last_day]
            issues = check_minute(rows, invalid_rows=norm["invalid_rows"],
                                  duplicate_bars=norm["duplicate_bars"])
            if issues:
                db.insert_quality_reports(symbol_batch, issues)
                stats["issues"] += len(issues)
            high = [i for i in issues if i["severity"] == "HIGH"]
            if high:
                db.finish_job(job_id, "FAILED", len(raw_rows), 0,
                              "质量规则拒绝: " + ",".join(i["rule_code"] for i in high))
                stats["failed"] += 1
                stats["failures"].append(code)
                log(f"[FAIL] {code} 质量规则拒绝: {[i['rule_code'] for i in high]}")
            else:
                n = db.replace_symbol_minute(code, rows, symbol_batch)
                db.finish_job(job_id, "SUCCESS", len(raw_rows), n)
                stats["processed"] += 1
                stats["rows"] += n
                if rows:
                    mn, mx = rows[0]["trade_date"], rows[-1]["trade_date"]
                    if stats["min_date"] is None or mn < stats["min_date"]:
                        stats["min_date"] = mn
                    if stats["max_date"] is None or mx > stats["max_date"]:
                        stats["max_date"] = mx
        except Exception as e:
            db.finish_job(job_id, "FAILED", len(raw_rows), 0, str(e))
            stats["failed"] += 1
            stats["failures"].append(code)
            log(f"[FAIL] {code}: {e}")

    executor = ThreadPoolExecutor(max_workers=workers) if workers > 1 else None
    try:
        for chunk_start in range(0, len(todo), workers):
            chunk = todo[chunk_start:chunk_start + workers]
            if executor is not None:
                futures = [executor.submit(fetch_one, inst) for inst in chunk]
                outcomes = []
                for fut in futures:
                    try:
                        outcomes.append(fut.result())
                    except Exception as e:
                        outcomes.append(e)
            else:
                outcomes = []
                for inst in chunk:
                    try:
                        outcomes.append(fetch_one(inst))
                    except Exception as e:
                        outcomes.append(e)
            for inst, outcome in zip(chunk, outcomes):
                handle(inst, outcome)
            if sleep_seconds:
                time.sleep(sleep_seconds)
    finally:
        if executor is not None:
            executor.shutdown(wait=False)

    quality = "FAIL" if stats["failed"] else ("WARN" if stats["issues"] else "PASS")
    db.finish_dataset(dataset_id, quality, stats["rows"], stats["min_date"], stats["max_date"])
    stats["quality_status"] = quality
    stats["elapsed_seconds"] = round((datetime.now() - started).total_seconds(), 1)
    return stats
