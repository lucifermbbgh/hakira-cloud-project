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

    def start_job(self, job_type: str, data_date=None, batch_id: str = "") -> int:
        with self.conn.cursor() as cur:
            cur.execute(
                "INSERT INTO market_collect_job(job_type, data_date, status, batch_id, started_at) "
                "VALUES(%s, %s, 'RUNNING', %s, %s)",
                (job_type, data_date, batch_id, datetime.now()),
            )
            job_id = cur.lastrowid
        self.conn.commit()
        return job_id

    def finish_job(self, job_id: int, status: str, fetched: int = 0, inserted: int = 0, error: str | None = None):
        with self.conn.cursor() as cur:
            cur.execute(
                "UPDATE market_collect_job SET status=%s, fetched_rows=%s, inserted_rows=%s, "
                "finished_at=%s, error_msg=%s WHERE job_id=%s",
                (status, fetched, inserted, datetime.now(), (error or "")[:500], job_id),
            )
        self.conn.commit()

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
