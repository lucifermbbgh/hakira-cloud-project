"""策略净值曲线渲染（可选工具，依赖 Pillow；回测引擎本身纯标准库）。

用法：用带 Pillow 的 Python 运行：
    python3 render_chart.py --dir out-strategy --out out-strategy/equity_curve.png
"""
import argparse
import csv
import json
import os

from PIL import Image, ImageDraw, ImageFont

W, H = 1440, 820
COLORS = {
    "etf_momentum": (37, 99, 235),
    "ma_cross": (22, 163, 74),
    "rsi_reversal": (217, 119, 6),
    "benchmark": (107, 114, 128),
}
LABELS = {
    "etf_momentum": "ETF 动量轮动",
    "ma_cross": "双均线趋势",
    "rsi_reversal": "RSI 反转",
    "benchmark": "沪深300 基准",
}
FONT_PATHS = [
    "/System/Library/Fonts/STHeiti Medium.ttc",
    "/System/Library/Fonts/STHeiti Light.ttc",
    "/System/Library/Fonts/Hiragino Sans GB.ttc",
    "/System/Library/Fonts/Supplemental/Arial Unicode.ttf",
]


def font(size):
    for p in FONT_PATHS:
        if os.path.exists(p):
            try:
                return ImageFont.truetype(p, size)
            except Exception:
                pass
    return ImageFont.load_default()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", default="out-strategy")
    ap.add_argument("--out", default=None)
    args = ap.parse_args()
    base = args.dir if os.path.isabs(args.dir) else os.path.join(os.path.dirname(os.path.abspath(__file__)), args.dir)
    out = args.out or os.path.join(base, "equity_curve.png")
    with open(os.path.join(base, "equity_compare.csv"), encoding="utf-8") as fh:
        rows = list(csv.DictReader(fh))
    if not rows:
        print("no equity rows")
        return 1
    dates = [r["date"] for r in rows]
    names = [k for k in rows[0].keys() if k != "date"]
    series = {n: [float(r[n]) for r in rows] for n in names}
    meta = {}
    if os.path.exists(os.path.join(base, "comparison.json")):
        meta = json.load(open(os.path.join(base, "comparison.json"), encoding="utf-8"))
    window = (meta.get("window") or {})
    summaries = {s["strategy"]: s for s in meta.get("summaries", [])}

    all_v = [v for s in series.values() for v in s if v is not None]
    lo, hi = min(all_v), max(all_v)
    pad = max((hi - lo) * 0.08, 1.0)
    lo, hi = lo - pad, hi + pad
    img = Image.new("RGB", (W, H), (255, 255, 255))
    d = ImageDraw.Draw(img)
    f_title, f_sub, f_small, f_axis = font(30), font(17), font(15), font(14)
    L, R, T, B = 86, 46, 150, 76
    pw, ph = W - L - R, H - T - B

    def xp(i):
        return L + (pw * i / (len(dates) - 1) if len(dates) > 1 else 0)

    def yp(v):
        return T + ph - (v - lo) / (hi - lo) * ph

    title = "策略净值曲线 vs 沪深300（归一化 100）"
    d.text((L, 28), title, font=f_title, fill=(31, 41, 55))
    sub = ""
    if window:
        sub = f"{window.get('start', '')} ~ {window.get('end', '')}（{window.get('trading_days', '')} 个交易日） · 真实日线行情 · 收盘决策 / 次日开盘成交 · T+1 · 整手 · 费用 · 成交量参与率 10%"
    d.text((L, 72), sub, font=f_sub, fill=(75, 85, 99))

    # legend
    lx, ly = L, 106
    for n in names:
        color = COLORS.get(n, (0, 0, 0))
        d.line((lx, ly + 9, lx + 34, ly + 9), fill=color, width=4)
        txt = LABELS.get(n, n)
        s = summaries.get(n)
        if s:
            txt += f"  {s['total_return']*100:+.2f}%（回撤 {s['max_drawdown']*100:.2f}%）"
        d.text((lx + 42, ly), txt, font=f_small, fill=(31, 41, 55))
        lx += 42 + int(d.textlength(txt, font=f_small)) + 34

    # grid + y labels
    for k in range(6):
        v = lo + (hi - lo) * k / 5
        y = yp(v)
        d.line((L, y, W - R, y), fill=(229, 231, 235), width=1)
        label = f"{v:.0f}"
        d.text((L - 12 - d.textlength(label, font=f_axis), y - 8), label, font=f_axis, fill=(107, 114, 128))
    # x labels
    step = max(1, len(dates) // 8)
    for i in range(0, len(dates), step):
        x = xp(i)
        d.line((x, T + ph, x, T + ph + 5), fill=(156, 163, 175), width=1)
        lab = dates[i][5:]
        d.text((x - d.textlength(lab, font=f_axis) / 2, T + ph + 10), lab, font=f_axis, fill=(107, 114, 128))
    # lines
    for n in names:
        pts = [(xp(i), yp(v)) for i, v in enumerate(series[n]) if v is not None]
        if len(pts) > 1:
            d.line(pts, fill=COLORS.get(n, (0, 0, 0)), width=3 if n != "benchmark" else 2)
    d.text((L, H - 34), "来源：market_daily_bar / market_index_bar（未复权）；策略结果仅用于研究，不构成投资建议。", font=f_axis, fill=(107, 114, 128))
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    img.save(out)
    print("chart saved:", out)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
