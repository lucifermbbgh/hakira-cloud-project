import unittest
from decimal import Decimal

from market_collector.watch.scope import (
    HOLDING,
    HOLDING_AND_WATCHLIST,
    WATCHLIST,
    effective_codes,
    load_instruments,
    load_portfolios,
    load_scope,
    load_watch_item,
    merge_effective_codes,
    scope_role,
)
from tests.watch_fakes import ScriptedConnection


class ScopeTest(unittest.TestCase):
    def setUp(self):
        self.holdings = [
            {"account_id": "SIM-001", "code": "600000", "qty_total": 100, "qty_available": 100,
             "cost_price": Decimal("10.50"), "last_price": Decimal("10.90")},
            {"account_id": "SIM-002", "code": "600000", "qty_total": 200, "qty_available": 200,
             "cost_price": Decimal("10.60"), "last_price": Decimal("10.90")},
            {"account_id": "SIM-001", "code": "000002", "qty_total": 0, "qty_available": 0,
             "cost_price": Decimal("9.00"), "last_price": None},
        ]
        self.watch_items = [
            {"code": "600000", "enabled": 1, "alert_below_price": Decimal("10.00"),
             "alert_above_price": Decimal("12.00"), "change_pct_abs": Decimal("3.5"), "note": "x"},
            {"code": "000001", "enabled": 1, "alert_below_price": None,
             "alert_above_price": None, "change_pct_abs": None, "note": None},
            {"code": "510300", "enabled": 0, "alert_below_price": None,
             "alert_above_price": None, "change_pct_abs": None, "note": None},
        ]
        self.instruments = {
            "000001": {"code": "000001", "name": "平安银行", "market": "SZSE",
                        "asset_type": "STOCK", "status": "ACTIVE"},
            "600000": {"code": "600000", "name": "浦发银行", "market": "SSE",
                        "asset_type": "STOCK", "status": "ACTIVE"},
        }

    def _conn(self):
        def handler(sql, params):
            if "FROM trade_position" in sql:
                return list(self.holdings)
            if "FROM market_watch_item" in sql:
                return list(self.watch_items)
            if "FROM market_instrument" in sql:
                return list(self.instruments.values())
            if "FROM portfolio p" in sql:
                return [{"portfolio_id": "PF-001", "account_id": "SIM-001", "status": "ACTIVE"}]
            raise AssertionError("unexpected SQL: " + sql)
        return ScriptedConnection(handler=handler)

    def test_effective_scope_is_holdings_qty_gt_0_union_enabled_watchitems(self):
        conn = self._conn()
        self.assertEqual(effective_codes(conn), ["000001", "600000"])
        # qty=0 (000002) and disabled watch item (510300) are excluded; duplicates collapsed
        self.assertEqual(merge_effective_codes(self.holdings, self.watch_items), ["000001", "600000"])

    def test_scope_roles(self):
        self.assertEqual(scope_role("600000", self.holdings, self.watch_items),
                         HOLDING_AND_WATCHLIST)
        self.assertEqual(scope_role("000001", self.holdings, self.watch_items), WATCHLIST)
        self.assertEqual(scope_role("000002", self.holdings, self.watch_items), None)
        self.assertEqual(scope_role("510300", self.holdings, self.watch_items), None)
        holdings = [{"code": "600000", "qty_total": 1}]
        self.assertEqual(scope_role("600000", holdings, []), HOLDING)

    def test_scope_queries_are_read_only_and_skip_missing_codes(self):
        conn = self._conn()
        snapshot = load_scope(conn)
        self.assertEqual(snapshot.codes, ["000001", "600000"])
        self.assertEqual(sorted(snapshot.instruments), ["000001", "600000"])
        self.assertEqual(snapshot.role("600000"), HOLDING_AND_WATCHLIST)
        self.assertTrue(conn.executed)
        for sql, _ in conn.executed:
            self.assertTrue(sql.lstrip().upper().startswith("SELECT"), sql)
        self.assertNotIn("INSERT", "".join(sql for sql, _ in conn.executed).upper())
        self.assertNotIn("UPDATE", "".join(sql for sql, _ in conn.executed).upper())
        self.assertNotIn("DELETE", "".join(sql for sql, _ in conn.executed).upper())
        self.assertEqual(conn.committed, 0)

    def test_load_instruments_empty_codes_makes_no_query(self):
        conn = ScriptedConnection(handler=lambda sql, params: (_ for _ in ()).throw(
            AssertionError("no query expected")))
        self.assertEqual(load_instruments(conn, []), {})
        self.assertEqual(conn.executed, [])

    def test_load_watch_item_only_returns_enabled(self):
        for enabled, expected in ((1, "600000"), (0, None)):
            conn = ScriptedConnection(results=[[{"code": "600000", "enabled": enabled}]] )
            row = load_watch_item(conn, "600000")
            if expected is None:
                self.assertIsNone(row)
            else:
                self.assertEqual(row["code"], expected)

    def test_load_portfolios_is_read_only_active_query(self):
        conn = self._conn()
        rows = load_portfolios(conn)
        self.assertEqual(rows[0]["portfolio_id"], "PF-001")
        self.assertIn("SELECT", conn.executed[0][0].upper())
        self.assertIn("ACTIVE", conn.executed[0][0])
        self.assertEqual(conn.committed, 0)


if __name__ == "__main__":
    unittest.main()
