from datetime import datetime
from typing import Iterable, Sequence

import pymysql

from .config import DbConfig


class MarketDb:
    """MySQL 写入；所有 upsert 幂等。"""

    def __init__(self, cfg: DbConfig | None = None):
        self.cfg = cfg or DbConfig()
        self.conn = pymysql.connect(
            host=self.cfg.host, port=self.cfg.port, user=self.cfg.user,
            password=self.cfg.password, database=self.cfg.database,
            charset="utf8mb4", autocommit=False,
        )

    def close(self):
        self.conn.close()

    # ---------- 任务 ----------

    def start_job(self, job_type: str, data_date=None, batch_id: str = "",
                  target_code: str | None = None) -> int:
        with self.conn.cursor() as cur:
            cur.execute(
                "INSERT INTO market_collect_job(job_type, data_date, status, batch_id, started_at, target_code) "
                "VALUES(%s, %s, 'RUNNING', %s, %s, %s)",
                (job_type, data_date, batch_id, datetime.now(), target_code),
            )
            job_id = cur.lastrowid
        self.conn.commit()
        return job_id

    def completed_codes(self, job_type: str, data_date) -> set[str]:
        """已成功完成指定类型、数据截止日的标的（断点续采取用）。"""
        with self.conn.cursor() as cur:
            cur.execute(
                "SELECT DISTINCT target_code FROM market_collect_job "
                "WHERE job_type=%s AND status='SUCCESS' AND data_date=%s AND target_code IS NOT NULL",
                (job_type, data_date))
            return {r[0] for r in cur.fetchall()}

    def completed_daily_codes(self, data_date) -> set[str]:
        return self.completed_codes("DAILY", data_date)

    def completed_settled_codes(self, job_type: str, data_date) -> set[str]:
        """已收盘（≥15:05，或之后日期）成功完成且截止日匹配的标的（定时调度断点续采取用）。"""
        with self.conn.cursor() as cur:
            cur.execute(
                "SELECT DISTINCT target_code FROM market_collect_job "
                "WHERE job_type=%s AND status='SUCCESS' AND data_date=%s AND target_code IS NOT NULL "
                "AND (DATE(finished_at) > data_date OR TIME(finished_at) >= '15:05:00')",
                (job_type, data_date))
            return {r[0] for r in cur.fetchall()}

    def index_coverage(self) -> dict[str, str]:
        with self.conn.cursor() as cur:
            cur.execute("SELECT index_code, MAX(trade_date) FROM market_index_bar GROUP BY index_code")
            return {r[0]: str(r[1]) for r in cur.fetchall()}

    def minute_coverage(self, interval: int) -> dict[str, str]:
        with self.conn.cursor() as cur:
            cur.execute(
                "SELECT code, MAX(trade_date) FROM market_minute_bar WHERE interval_min=%s GROUP BY code",
                (int(interval),))
            return {r[0]: str(r[1]) for r in cur.fetchall()}

    def finish_job(self, job_id: int, status: str, fetched: int = 0, inserted: int = 0, error: str | None = None):
        with self.conn.cursor() as cur:
            cur.execute(
                "UPDATE market_collect_job SET status=%s, fetched_rows=%s, inserted_rows=%s, "
                "finished_at=%s, error_msg=%s WHERE job_id=%s",
                (status, fetched, inserted, datetime.now(), (error or "")[:500], job_id),
            )
        self.conn.commit()

    # ---------- 日历 / 标的 ----------

    def upsert_calendar(self, rows: Sequence[dict]) -> int:
        sql = ("INSERT INTO market_calendar(trade_date, prev_trade_date, next_trade_date, is_open) "
               "VALUES(%s, %s, %s, 1) ON DUPLICATE KEY UPDATE "
               "prev_trade_date=VALUES(prev_trade_date), next_trade_date=VALUES(next_trade_date), is_open=1")
        values = [(r["trade_date"], r.get("prev_trade_date"), r.get("next_trade_date")) for r in rows]
        with self.conn.cursor() as cur:
            cur.executemany(sql, values)
        self.conn.commit()
        return len(values)

    def upsert_instruments(self, rows: Sequence[dict]) -> int:
        sql = ("INSERT INTO market_instrument(code, name, market, board, asset_type, lot_size, "
               "tick_size, price_limit_pct, t_plus, status) VALUES(%s,%s,%s,%s,%s,%s,%s,%s,%s,%s) "
               "ON DUPLICATE KEY UPDATE name=VALUES(name), market=VALUES(market), board=VALUES(board), "
               "asset_type=VALUES(asset_type), lot_size=VALUES(lot_size), tick_size=VALUES(tick_size), "
               "price_limit_pct=VALUES(price_limit_pct), t_plus=VALUES(t_plus), status=VALUES(status)")
        values = [(r["code"], r["name"], r["market"], r.get("board"), r.get("asset_type", "STOCK"),
                   r.get("lot_size", 100), r.get("tick_size", 0.01), r.get("price_limit_pct"),
                   r.get("t_plus", 1), r.get("status", "ACTIVE")) for r in rows]
        with self.conn.cursor() as cur:
            cur.executemany(sql, values)
        self.conn.commit()
        return len(values)

    def list_instruments(self, asset_type: str | None = None, codes: Sequence[str] | None = None) -> list[dict]:
        sql = ("SELECT code, name, market, asset_type, tick_size, price_limit_pct, status "
               "FROM market_instrument WHERE 1=1")
        params: list = []
        if asset_type:
            sql += " AND asset_type=%s"
            params.append(asset_type)
        if codes:
            sql += " AND code IN (" + ",".join(["%s"] * len(codes)) + ")"
            params.extend(list(codes))
        sql += " ORDER BY code"
        with self.conn.cursor(pymysql.cursors.DictCursor) as cur:
            cur.execute(sql, params)
            return list(cur.fetchall())

    def calendar_bounds(self, start: str, end: str) -> tuple[str | None, str | None]:
        with self.conn.cursor() as cur:
            cur.execute(
                "SELECT MIN(trade_date), MAX(trade_date) FROM market_calendar "
                "WHERE trade_date BETWEEN %s AND %s", (start, end))
            row = cur.fetchone()
        return (str(row[0]) if row and row[0] else None, str(row[1]) if row and row[1] else None)

    # ---------- 日线 / 复权因子 ----------

    def daily_coverage(self) -> dict[str, str]:
        """每个标的已入库日线的最大交易日（用于断点续采）。"""
        with self.conn.cursor() as cur:
            cur.execute("SELECT code, MAX(trade_date) FROM market_daily_bar GROUP BY code")
            return {r[0]: str(r[1]) for r in cur.fetchall()}

    def replace_symbol_daily(self, code: str, bars: Sequence[dict],
                             factors: Sequence[dict], batch_id: str) -> int:
        """同一事务内写入某标的的日线 + 复权因子（幂等 upsert）。返回写入的日线条数。"""
        bar_sql = (
            "INSERT INTO market_daily_bar(code, trade_date, open, high, low, close, pre_close, "
            "volume, amount, turnover_rate, trade_status, batch_id) "
            "VALUES(%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s) ON DUPLICATE KEY UPDATE "
            "open=VALUES(open), high=VALUES(high), low=VALUES(low), close=VALUES(close), "
            "pre_close=VALUES(pre_close), volume=VALUES(volume), amount=VALUES(amount), "
            "turnover_rate=VALUES(turnover_rate), trade_status=VALUES(trade_status), batch_id=VALUES(batch_id)")
        bar_values = [
            (code, b["trade_date"], b["open"], b["high"], b["low"], b["close"], b.get("pre_close"),
             b.get("volume"), b.get("amount"), b.get("turnover_rate"), b.get("trade_status"), batch_id)
            for b in bars
        ]
        factor_sql = (
            "INSERT INTO market_adjust_factor(code, trade_date, factor, reason, batch_id, cum_dividend) "
            "VALUES(%s,%s,%s,%s,%s,%s) ON DUPLICATE KEY UPDATE factor=VALUES(factor), "
            "reason=VALUES(reason), batch_id=VALUES(batch_id), cum_dividend=VALUES(cum_dividend)")
        factor_values = [
            (code, f["trade_date"], f["factor"], f.get("reason"), batch_id, f.get("cum_dividend"))
            for f in factors
        ]
        try:
            with self.conn.cursor() as cur:
                if bar_values:
                    cur.executemany(bar_sql, bar_values)
                if factor_values:
                    cur.executemany(factor_sql, factor_values)
            self.conn.commit()
        except Exception:
            self.conn.rollback()
            raise
        return len(bar_values)

    def insert_quality_reports(self, batch_id: str, issues: Sequence[dict]):
        sql = ("INSERT INTO market_quality_report(batch_id, rule_code, severity, affected_rows, detail) "
               "VALUES(%s,%s,%s,%s,%s)")
        values = [(batch_id, i["rule_code"], i["severity"], i.get("affected_rows", 0),
                   (i.get("detail") or "")[:1000]) for i in issues]
        if not values:
            return
        with self.conn.cursor() as cur:
            cur.executemany(sql, values)
        self.conn.commit()

    # ---------- 数据集 ----------

    def create_dataset(self, data_type: str, date_from, date_to, row_count: int, batch_id: str):
        with self.conn.cursor() as cur:
            cur.execute(
                "INSERT INTO market_dataset(data_type, date_from, date_to, row_count, quality_status, batch_id) "
                "VALUES(%s,%s,%s,%s,'PENDING',%s)",
                (data_type, date_from, date_to, row_count, batch_id),
            )
            dataset_id = cur.lastrowid
        self.conn.commit()
        return dataset_id

    def finish_dataset(self, dataset_id: int, quality_status: str, row_count: int,
                       date_from=None, date_to=None):
        with self.conn.cursor() as cur:
            cur.execute(
                "UPDATE market_dataset SET quality_status=%s, row_count=%s, "
                "date_from=COALESCE(%s, date_from), date_to=COALESCE(%s, date_to) WHERE dataset_id=%s",
                (quality_status, row_count, date_from, date_to, dataset_id))
        self.conn.commit()

    # ---------- 分钟线 / 指数 ----------

    def replace_symbol_minute(self, code: str, bars: Sequence[dict], batch_id: str) -> int:
        """同一事务内写入某标的的分钟线（幂等 upsert）。"""
        if not bars:
            return 0
        sql = (
            "INSERT INTO market_minute_bar(code, trade_date, bar_time, interval_min, "
            "open, high, low, close, volume, amount, batch_id) "
            "VALUES(%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s) ON DUPLICATE KEY UPDATE "
            "open=VALUES(open), high=VALUES(high), low=VALUES(low), close=VALUES(close), "
            "volume=VALUES(volume), amount=VALUES(amount), batch_id=VALUES(batch_id)")
        values = [
            (code, b["trade_date"], b["bar_time"], b["interval_min"], b["open"], b["high"],
             b["low"], b["close"], b.get("volume"), b.get("amount"), batch_id)
            for b in bars
        ]
        try:
            with self.conn.cursor() as cur:
                cur.executemany(sql, values)
            self.conn.commit()
        except Exception:
            self.conn.rollback()
            raise
        return len(values)

    def upsert_index_meta(self, rows: Sequence[dict]) -> int:
        """指数名称字典 upsert（market_index；查询接口返回中文名称用）。"""
        if not rows:
            return 0
        sql = ("INSERT INTO market_index(index_code, index_name, market, category) "
               "VALUES(%s,%s,%s,%s) ON DUPLICATE KEY UPDATE index_name=VALUES(index_name), "
               "market=VALUES(market), category=VALUES(category)")
        values = [(r["index_code"], r["index_name"], r["market"], r.get("category")) for r in rows]
        with self.conn.cursor() as cur:
            cur.executemany(sql, values)
        self.conn.commit()
        return len(values)

    def upsert_index_bars(self, rows: Sequence[dict], batch_id: str) -> int:
        """写入指数日线（幂等 upsert）。rows 含 index_code。"""
        if not rows:
            return 0
        sql = (
            "INSERT INTO market_index_bar(index_code, trade_date, open, high, low, close, "
            "volume, amount, batch_id) VALUES(%s,%s,%s,%s,%s,%s,%s,%s,%s) "
            "ON DUPLICATE KEY UPDATE open=VALUES(open), high=VALUES(high), low=VALUES(low), "
            "close=VALUES(close), volume=VALUES(volume), amount=VALUES(amount), batch_id=VALUES(batch_id)")
        values = [
            (r["index_code"], r["trade_date"], r["open"], r["high"], r["low"], r["close"],
             r.get("volume"), r.get("amount"), batch_id)
            for r in rows
        ]
        try:
            with self.conn.cursor() as cur:
                cur.executemany(sql, values)
            self.conn.commit()
        except Exception:
            self.conn.rollback()
            raise
        return len(values)
