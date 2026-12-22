"""技术指标（纯标准库，Decimal 计算，避免浮点误差）。"""
from __future__ import annotations

from decimal import Decimal

D = Decimal


def sma(values, n: int):
    """简单移动平均；样本不足返回 None。"""
    if n <= 0 or len(values) < n:
        return None
    return sum(values[-n:], D("0")) / D(n)


def momentum(values, n: int):
    """最近 n 个周期收益率 = 最新值 / n 个周期前值 - 1；样本不足返回 None。"""
    if n <= 0 or len(values) <= n:
        return None
    base = values[-1 - n]
    if base is None or base <= 0:
        return None
    return values[-1] / base - D("1")


def rsi(values, n: int = 14):
    """RSI（Wilder 思路的简化：n 期平均涨跌幅）；样本不足返回 None。"""
    if n <= 0 or len(values) <= n:
        return None
    gains = D("0")
    losses = D("0")
    for i in range(len(values) - n, len(values)):
        diff = values[i] - values[i - 1]
        if diff > 0:
            gains += diff
        elif diff < 0:
            losses += -diff
    if losses == 0:
        return D("100") if gains > 0 else D("50")
    rs = gains / losses
    return D("100") - D("100") / (D("1") + rs)


def highest(values, n: int):
    """最近 n 个周期（不含最新，用于突破判定）的最高值。"""
    if n <= 0 or len(values) < n + 1:
        return None
    return max(values[-1 - n:-1])


def lowest(values, n: int):
    if n <= 0 or len(values) < n + 1:
        return None
    return min(values[-1 - n:-1])
