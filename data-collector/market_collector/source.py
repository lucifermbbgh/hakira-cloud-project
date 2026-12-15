"""AkShare 数据源适配层：单一入口，内部按资产类型回退多个行情源。

原则：
- 只做“取数 + 源字段标准化”，不做业务判断、不写库；
- 任一源失败抛异常，由上层决定重试/回退；不生成假数据；
- 原始快照由 jobs 层在写入前落盘。
"""

from typing import Any


def _prefix(market: str, code: str) -> str:
    market = (market or "").upper()
    if market == "SSE":
        return "sh" + code
    if market == "SZSE":
        return "sz" + code
    raise ValueError(f"未知市场: {market}（code={code}）")


def _float_or_none(value: Any):
    try:
        if value is None:
            return None
        f = float(value)
        if f != f:  # NaN
            return None
        return f
    except (TypeError, ValueError):
        return None


# 各资产类型的日线源优先级。
# 说明：东财 push2 接口在做批量采集时会限流（实测连续数次即触发 5 分钟内拒绝），
# 因此默认把新浪/腾讯放前面，东财作为兜底；ETF 价格精度为 3 位小数（新浪只有 2 位），
# 所以 ETF 优先腾讯。
DAILY_SOURCE_ORDER = {
    "STOCK": ("sina", "tencent", "eastmoney"),
    "ETF": ("tencent", "eastmoney", "sina"),
}


class AkShareSource:
    """AkShare 适配层；导入失败不伪造数据。"""

    def __init__(self, daily_source_order: dict | None = None):
        self.daily_source_order = daily_source_order or DAILY_SOURCE_ORDER

    # ---------- 交易日历 ----------

    def trading_calendar(self) -> list[str]:
        import akshare as ak
        if hasattr(ak, "calendar_trade_date_hist_sina"):
            df = ak.calendar_trade_date_hist_sina()
        else:
            df = ak.tool_trade_date_hist_sina()
        column = "trade_date" if "trade_date" in df.columns else df.columns[0]
        return [str(v) for v in df[column].tolist()]

    # ---------- 标的 ----------

    def instruments(self) -> list[dict[str, Any]]:
        import akshare as ak
        rows: list[dict[str, Any]] = []
        stock = ak.stock_info_a_code_name()
        for _, item in stock.iterrows():
            rows.append({"code": str(item["code"]).zfill(6), "name": str(item["name"]),
                         "asset_type": "STOCK"})
        try:
            etf = ak.fund_etf_spot_em()
            for _, item in etf.iterrows():
                code = str(item.get("代码", "")).zfill(6)
                if code.isdigit():
                    rows.append({"code": code, "name": str(item.get("名称", "")),
                                 "asset_type": "ETF"})
        except Exception:
            # 东财 ETF 被限流时回退新浪基金列表（代码带 sh/sz 前缀）
            etf = ak.fund_etf_category_sina(symbol="ETF基金")
            for _, item in etf.iterrows():
                code = str(item.get("代码", "")).lower().removeprefix("sh").removeprefix("sz")
                if len(code) == 6 and code.isdigit():
                    rows.append({"code": code, "name": str(item.get("名称", "")),
                                 "asset_type": "ETF"})
        return rows

    # ---------- 日线 ----------

    def daily_bars(self, code: str, market: str, asset_type: str,
                   start: str, end: str) -> tuple[list[dict], str]:
        """取未复权日线。

        start/end: yyyy-MM-dd。返回 (rows, source_name)。
        每行已做源字段标准化：
          date(YYYY-MM-DD), open/high/low/close, volume(股), amount(元),
          turnover_rate(百分比，缺失为 None)
        """
        order = self.daily_source_order.get(asset_type, ("sina", "tencent", "eastmoney"))
        last_error: Exception | None = None
        last_name = ""
        for name in order:
            last_name = name
            try:
                rows = getattr(self, f"_daily_{name}")(code, market, asset_type, start, end)
                if rows:
                    return rows, name
            except Exception as e:  # 该源失败，尝试下一个
                last_error = e
        if last_error is not None:
            raise last_error
        return [], last_name

    def _daily_sina(self, code, market, asset_type, start, end):
        import akshare as ak
        df = ak.stock_zh_a_hist_sina(
            symbol=_prefix(market, code),
            start_date=start.replace("-", ""),
            end_date=end.replace("-", ""),
        )
        rows = []
        for item in df.to_dict("records"):
            tr = _float_or_none(item.get("turnover"))
            rows.append({
                "date": str(item.get("date"))[:10],
                "open": item.get("open"), "high": item.get("high"),
                "low": item.get("low"), "close": item.get("close"),
                "volume": item.get("volume"), "amount": item.get("amount"),
                # 新浪 turnover 为比例（0.001588），统一为百分比
                "turnover_rate": tr * 100 if tr is not None else None,
            })
        return rows

    def _daily_tencent(self, code, market, asset_type, start, end):
        import akshare as ak
        df = ak.stock_zh_a_hist_tx(
            symbol=_prefix(market, code),
            start_date=start.replace("-", ""),
            end_date=end.replace("-", ""),
        )
        rows = []
        for item in df.to_dict("records"):
            tr = _float_or_none(item.get("turnover"))
            # 腾讯 ETF 的 turnover 与东财换手率口径不一致，保守置空
            if asset_type == "ETF":
                tr = None
            rows.append({
                "date": str(item.get("date"))[:10],
                "open": item.get("open"), "high": item.get("high"),
                "low": item.get("low"), "close": item.get("close"),
                "volume": item.get("volume"), "amount": item.get("amount"),
                "turnover_rate": tr * 100 if tr is not None else None,
            })
        return rows

    def _daily_eastmoney(self, code, market, asset_type, start, end):
        import akshare as ak
        kwargs = dict(symbol=code, period="daily",
                      start_date=start.replace("-", ""), end_date=end.replace("-", ""),
                      adjust="")
        df = ak.fund_etf_hist_em(**kwargs) if asset_type == "ETF" else ak.stock_zh_a_hist_em(**kwargs)
        rows = []
        for item in df.to_dict("records"):
            volume = _float_or_none(item.get("成交量"))
            rows.append({
                "date": str(item.get("日期"))[:10],
                "open": item.get("开盘"), "high": item.get("最高"),
                "low": item.get("最低"), "close": item.get("收盘"),
                # 东财成交量单位为“手”，统一换算为股
                "volume": volume * 100 if volume is not None else None,
                "amount": item.get("成交额"),
                # 东财换手率已是百分比
                "turnover_rate": item.get("换手率"),
            })
        return rows

    # ---------- 指数日线（新浪，与个股同一接口） ----------

    def index_daily(self, index_code: str, start: str, end: str) -> list[dict]:
        """指数日线；index_code 为 6 位（399xxx→深市，其余→沪市）。返回结构与个股日线一致。"""
        import akshare as ak
        symbol = ("sz" if index_code.startswith("399") else "sh") + index_code
        df = ak.stock_zh_a_hist_sina(symbol=symbol,
                                     start_date=start.replace("-", ""),
                                     end_date=end.replace("-", ""))
        rows = []
        for item in df.to_dict("records"):
            rows.append({
                "date": str(item.get("date"))[:10],
                "open": item.get("open"), "high": item.get("high"),
                "low": item.get("low"), "close": item.get("close"),
                "volume": item.get("volume"), "amount": item.get("amount"),
                "turnover_rate": None,
            })
        return rows

    # ---------- 分钟线（新浪） ----------

    def minute_bars(self, code: str, market: str, period: str = "5") -> list[dict]:
        """分钟线（新浪）；period 取 1/5/15/30/60。返回按时间升序，最近约 2000 根。"""
        import akshare as ak
        df = ak.stock_zh_a_hist_min_sina(symbol=_prefix(market, code), period=str(period))
        rows = []
        for item in df.to_dict("records"):
            rows.append({
                "bar_time": str(item.get("day"))[:19],
                "open": item.get("open"), "high": item.get("high"),
                "low": item.get("low"), "close": item.get("close"),
                "volume": item.get("volume"), "amount": item.get("amount"),
            })
        return rows

    # ---------- 指数成分股（沪深 300） ----------

    def hs300_codes(self) -> list[str]:
        """沪深 300 当前成分股代码（中证官方列表，最近快照）。"""
        import akshare as ak
        df = ak.index_stock_cons_csindex(symbol="000300")
        col = "成分券代码" if "成分券代码" in df.columns else df.columns[1]
        codes = set()
        for v in df[col].tolist():
            c = str(v).strip().zfill(6)
            if len(c) == 6 and c.isdigit():
                codes.add(c)
        return sorted(codes)

    # ---------- 复权因子（新浪 hfq.js） ----------

    def factor_events(self, code: str, market: str) -> list[dict]:
        """读取新浪复权因子文件。

        返回按日期升序的 [{"date": yyyy-MM-dd, "factor": float|None, "cum_dividend": float|None}]：
        - 股票：factor 为乘以后复权因子（分段常数，除权除息日变化）；
        - ETF：factor 恒为 1，cum_dividend 为累计分红（加法复权用）。
        1900-01-01 的基准行会被剔除（等价于 factor=1 / cum_dividend=0）。
        """
        from akshare.utils import http
        url = f"https://finance.sina.com.cn/realstock/company/{_prefix(market, code)}/hfq.js"
        text = http.get(url).text.strip()
        return parse_hfq_js(text)


def parse_hfq_js(text: str) -> list[dict]:
    """解析新浪 hfq.js 文本；格式异常抛 ValueError。"""
    import json
    if not text or "=" not in text:
        raise ValueError("hfq.js 响应格式异常")
    body = text[text.find("=") + 1:]
    end = body.rfind("}")
    if end < 0:
        raise ValueError("hfq.js 响应缺少 JSON 结尾")
    body = body[:end + 1]
    data = json.loads(body)
    events = []
    for item in data.get("data", []):
        d = str(item.get("d", ""))[:10]
        if len(d) != 10 or d == "1900-01-01":
            continue
        factor = _float_or_none(item.get("f"))
        cum_dividend = _float_or_none(item.get("u"))
        events.append({"date": d, "factor": factor, "cum_dividend": cum_dividend})
    events.sort(key=lambda x: x["date"])
    return events
