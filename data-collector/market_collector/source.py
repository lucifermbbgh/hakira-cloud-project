from dataclasses import dataclass
from datetime import date
from typing import Any


class AkShareSource:
    """AkShare 适配层；导入失败不伪造数据。"""

    def trading_calendar(self) -> list[str]:
        import akshare as ak
        if hasattr(ak, "calendar_trade_date_hist_sina"):
            df = ak.calendar_trade_date_hist_sina()
        else:
            df = ak.tool_trade_date_hist_sina()
        column = "trade_date" if "trade_date" in df.columns else df.columns[0]
        return [str(v) for v in df[column].tolist()]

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
