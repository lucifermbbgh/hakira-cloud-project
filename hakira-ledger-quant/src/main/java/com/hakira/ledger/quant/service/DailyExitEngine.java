package com.hakira.ledger.quant.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * PHASE3-17 daily-resolution exit evaluator. PURE simulation; never creates orders/fills.
 *
 * Input prices must already be HFQ research prices (same series as the PHASE3-17 metrics).
 * It deliberately does not use minute-bar paths: a daily high/low cannot prove what happened first.
 */
public final class DailyExitEngine {
    private DailyExitEngine() {}

    public static final class Bar {
        public String tradeDate;
        public double open, high, low, close;
        public long volume;
        public Bar(String tradeDate, double open, double high, double low, double close, long volume) {
            this.tradeDate = tradeDate; this.open = open; this.high = high; this.low = low; this.close = close; this.volume = volume;
        }
    }

    public static final class Input {
        public int heldQty;
        public int availableQty = -1; // -1 means caller did not supply a T+1 split; use heldQty
        public double costBasis;
        public double takeProfitNetPct = 0.005;
        public double stopLossPct = 0.03;
        public double participationRate = 0.10;
        public int lotSize = 100;
        public String tradeStatus;
        public String timeExit = "T+1_CLOSE";
        public Bar bar;
    }

    public static final class Result {
        public String outcome;
        public String triggerReason;
        public Double triggerHigh, triggerLow;
        public Double takeProfitPrice, stopLossPrice;
        public Double simFillPrice;
        public String simFillTime;
        public int simFillQty;
        public int simRemainingQty;
        public Double netReturn;
        public String fillPhase;
        public String fillTimePrecision;
        public String detail;
    }

    public static Result evaluate(Input in) {
        Result out = new Result();
        if (in == null || in.heldQty <= 0) {
            out.outcome = "SKIPPED_ZERO_QTY"; out.detail = "持仓数量为0"; return out;
        }
        if (in.bar == null || invalidBar(in.bar)) {
            out.outcome = "NO_DAILY_BAR"; out.detail = "缺少有效日线OHLC，不能评估"; return out;
        }
        int available = in.availableQty < 0 ? in.heldQty : in.availableQty;
        if (available <= 0) {
            out.outcome = "SKIPPED_NOT_T1_AVAILABLE"; out.detail = "T+1可卖数量为0，不能卖出"; return out;
        }
        if (in.costBasis <= 0) {
            out.outcome = "SKIPPED_NO_COST"; out.detail = "缺成本，不能评估"; return out;
        }
        String te = in.timeExit == null || in.timeExit.isBlank() ? "T+1_CLOSE" : in.timeExit;
        if (!"T+1_CLOSE".equals(te)) {
            out.outcome = "UNSUPPORTED_TIME_EXIT_POLICY"; out.detail = "PHASE3-17 daily exit只支持 T+1_CLOSE，当前=" + te;
            return out;
        }
        int sellable = Math.min(in.heldQty, available);
        if (sellable <= 0) {
            out.outcome = "SKIPPED_NOT_T1_AVAILABLE"; out.detail = "T+1可卖数量为0，不能卖出"; return out;
        }
        double costForSellable = in.costBasis * sellable / in.heldQty;
        double tp = IntradayExitEngine.netPrice(costForSellable, sellable, in.takeProfitNetPct);
        double sl = IntradayExitEngine.netPrice(costForSellable, sellable, -in.stopLossPct);
        if (tp <= 0) tp = Double.MAX_VALUE;
        if (sl <= 0) sl = 0;
        out.takeProfitPrice = tp;
        out.stopLossPrice = sl;
        out.triggerHigh = in.bar.high;
        out.triggerLow = in.bar.low;

        String status = in.tradeStatus == null ? "" : in.tradeStatus.trim();
        if ("LIMIT_DOWN".equals(status)) {
            out.outcome = "UNFILLED_DAILY_LIMIT_DOWN"; out.triggerReason = "LIMIT_DOWN";
            out.detail = "日线跌停，无法证明卖单可成交；不模拟成交"; return out;
        }
        if (!status.isEmpty() && !"NORMAL".equals(status) && !"LIMIT_UP".equals(status)) {
            out.outcome = "NO_DAILY_TRADE"; out.triggerReason = "TRADE_STATUS_" + status;
            out.detail = "非正常交易状态（" + status + "），不模拟成交"; return out;
        }

        final double eps = 0.0001;
        if (in.bar.open >= tp - eps) {
            out.triggerReason = "OPEN_GAP_TAKE_PROFIT";
            return fill(out, in, sellable, costForSellable, in.bar.open, "DAILY_OPEN_TAKE_PROFIT",
                    "OPEN", "SESSION_OPEN", "09:30:00", "开盘价已触及止盈阈值，按开盘价回放");
        }
        if (in.bar.open <= sl + eps) {
            out.triggerReason = "OPEN_GAP_STOP_LOSS";
            return fill(out, in, sellable, costForSellable, in.bar.open, "DAILY_OPEN_STOP_LOSS",
                    "OPEN", "SESSION_OPEN", "09:30:00", "开盘价已触及止损阈值，按开盘价回放");
        }
        boolean hitTp = in.bar.high >= tp - eps;
        boolean hitSl = in.bar.low <= sl + eps;
        if (hitTp && hitSl) {
            out.triggerReason = "AMBIGUOUS_TP_SL";
            return fill(out, in, sellable, costForSellable, in.bar.close, "AMBIGUOUS_DAILY_BAR_CLOSE_TIME_EXIT",
                    "CLOSE", "DAY_APPROXIMATE", "15:00:00",
                    "high与low同时触及止盈和止损，无法判定先后；不声称止盈或止损，按T+1_CLOSE收盘价回放");
        }
        if (hitTp) {
            out.triggerReason = "INTRADAY_TAKE_PROFIT";
            return fill(out, in, sellable, costForSellable, tp, "DAILY_TAKE_PROFIT",
                    "INTRADAY", "DAY_APPROXIMATE", "15:00:00", "盘中high仅触及止盈阈值；按止盈限价回放");
        }
        if (hitSl) {
            out.triggerReason = "INTRADAY_STOP_LOSS";
            return fill(out, in, sellable, costForSellable, sl, "DAILY_STOP_LOSS",
                    "INTRADAY", "DAY_APPROXIMATE", "15:00:00", "盘中low仅触及止损阈值；按止损价回放");
        }
        out.triggerReason = "TIME_EXIT";
        return fill(out, in, sellable, costForSellable, in.bar.close, "DAILY_CLOSE_TIME_EXIT",
                "CLOSE", "DAY_APPROXIMATE", "15:00:00", "未触达止盈/止损，按T+1_CLOSE在收盘价回放");
    }

    private static boolean invalidBar(Bar b) {
        return b.open <= 0 || b.high <= 0 || b.low <= 0 || b.close <= 0
                || b.high < b.low || b.high < b.open || b.high < b.close || b.low > b.open || b.low > b.close;
    }

    private static Result fill(Result out, Input in, int sellable, double costForSellable, double price,
                               String outcome, String phase, String precision, String time, String detail) {
        long cap = IntradayExitEngine.volumeCap(in.bar.volume, in.participationRate, in.lotSize);
        if (cap <= 0) {
            out.outcome = "UNFILLED_DAILY_VOLUME"; out.triggerReason = out.triggerReason == null ? "VOLUME_CAP" : out.triggerReason;
            out.detail = detail + "；日成交量参与率可成交量为0，不模拟成交"; return out;
        }
        int qty = (int) Math.min((long) sellable, cap);
        if (qty <= 0) {
            out.outcome = "UNFILLED_DAILY_VOLUME"; out.detail = detail + "；可成交量为0，不模拟成交"; return out;
        }
        out.outcome = outcome;
        out.simFillPrice = round4(price);
        out.simFillTime = time;
        out.fillPhase = phase;
        out.fillTimePrecision = precision;
        out.simFillQty = qty;
        out.simRemainingQty = in.heldQty - qty;
        out.netReturn = IntradayExitEngine.netReturn(costForSellable, sellable, qty, price);
        out.detail = detail + (qty < sellable ? "；受" + in.participationRate + "日成交量参与率上限限制，仅部分成交" : "")
                + "；T+1可卖=" + sellable + "，卖出=" + qty + "，剩余持仓=" + out.simRemainingQty;
        return out;
    }

    private static double round4(double v) {
        return BigDecimal.valueOf(v).setScale(4, RoundingMode.HALF_UP).doubleValue();
    }
}
