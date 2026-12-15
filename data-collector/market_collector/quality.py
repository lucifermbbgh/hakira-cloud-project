"""日线数据质量规则（第一版）。

规则按严重级别：
- HIGH：拒绝该标的本次写入（批次失败）；
- MEDIUM / LOW：写入但上传质量报告，数据集标记 WARN。
"""

from typing import Any


def check_daily(rows: list[dict], *, invalid_rows: int = 0, duplicate_dates: int = 0,
                suspended_rows: int = 0,
                asset_type: str = "STOCK", price_limit_pct: float = 10.0,
                factor_event_count: int = 0, raw_count: int = 0) -> list[dict]:
    issues: list[dict] = []

    def add(rule: str, level: str, n: int, detail: str):
        if n > 0:
            issues.append({"rule_code": rule, "severity": level,
                           "affected_rows": int(n), "detail": detail[:900]})

    if not rows:
        add("EMPTY_DATA", "MEDIUM", 1, "数据源未返回任何有效日线")

    if invalid_rows > 0:
        add("BAD_ROW", "HIGH", invalid_rows, "日期或OHLC字段缺失/非数值，已丢弃")
    if duplicate_dates > 0:
        add("DUP_DATE", "HIGH", duplicate_dates, "同一code同一交易日出现重复行，仅保留最后一条")
    if suspended_rows > 0:
        add("SUSPENDED_ROW", "LOW", suspended_rows, "OHLC全0且成交量为0的停牌占位行，已剔除")

    bad_ohlc = [r["trade_date"] for r in rows
                if not (r["low"] <= r["high"]
                        and r["high"] >= max(r["open"], r["close"])
                        and r["low"] <= min(r["open"], r["close"])
                        and min(r["open"], r["high"], r["low"], r["close"]) > 0)]
    add("OHLC_INVALID", "HIGH", len(bad_ohlc),
        "low>high 或 high/low 与 open/close 矛盾或价格非正: " + ",".join(bad_ohlc[:8]))

    neg = [r["trade_date"] for r in rows
           if (r.get("volume") or 0) < 0 or (r.get("amount") is not None and r["amount"] < 0)]
    add("VOLUME_NEGATIVE", "HIGH", len(neg), "成交量/成交额为负: " + ",".join(neg[:8]))

    if asset_type == "STOCK" and price_limit_pct:
        threshold = float(price_limit_pct) + 5.0
        jumps = [r for r in rows if r.get("pct_change") is not None
                 and abs(float(r["pct_change"])) > threshold]
        add("PRICE_JUMP", "MEDIUM", len(jumps),
            f"单日涨跌幅超过 {threshold}%: " +
            ",".join(f'{r["trade_date"]}({r["pct_change"]}%)' for r in jumps[:8]))

    return issues


def summarize(issues: list[dict]) -> str:
    """取最高级别用于作业/数据集状态：FAIL / WARN / PASS。"""
    if any(i["severity"] == "HIGH" for i in issues):
        return "FAIL"
    if issues:
        return "WARN"
    return "PASS"
