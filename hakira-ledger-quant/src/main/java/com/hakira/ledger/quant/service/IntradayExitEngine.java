package com.hakira.ledger.quant.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/** 1-minute exit evaluator. PURE simulation; never creates trade orders/fills. */
public final class IntradayExitEngine {
    private IntradayExitEngine() {}

    public static final class Bar {
        public String barTime; public double open, high, low, close; public long volume;
        public Bar(String barTime, double open, double high, double low, double close, long volume) {
            this.barTime=barTime; this.open=open; this.high=high; this.low=low; this.close=close; this.volume=volume;
        }
    }
    public static final class Input {
        public int heldQty; public double costBasis; public double takeProfitNetPct=0.005, stopLossPct=0.03;
        public double participationRate=0.10; public int lotSize=100; public double preClose, priceLimitPct=10;
        public List<Bar> bars;
    }
    public static final class Result {
        public String outcome; public String triggerReason; public String triggerBarTime;
        public Double triggerHigh, triggerLow, simFillPrice, netReturn; public String simFillTime;
        public int simFillQty=0, simRemainingQty=0; public String detail;
    }

    public static Result evaluate(Input in) {
        Result out = new Result();
        if (in == null || in.heldQty <= 0) { out.outcome="SKIPPED_ZERO_QTY"; out.detail="持仓数量为0"; return out; }
        if (in.bars == null || in.bars.isEmpty()) { out.outcome="NO_BARS"; out.detail="无1分钟行情，不能评估"; return out; }
        if (in.costBasis <= 0) { out.outcome="SKIPPED_NO_COST"; out.detail="缺成本，不能评估"; return out; }
        double tpPrice=netPrice(in.costBasis,in.heldQty,in.takeProfitNetPct);
        double slPrice=netPrice(in.costBasis,in.heldQty,-in.stopLossPct);
        if (tpPrice<=0) tpPrice=Double.MAX_VALUE;
        if (slPrice<=0) slPrice=0;
        for (int i=0;i<in.bars.size();i++) {
            Bar b=in.bars.get(i);
            boolean hitTp=b.high>=tpPrice-0.0001, hitSl=b.low<=slPrice+0.0001;
            if (!hitTp && !hitSl) continue;
            out.triggerBarTime=b.barTime; out.triggerHigh=b.high; out.triggerLow=b.low;
            if (hitTp && hitSl) { out.outcome="AMBIGUOUS_BAR"; out.triggerReason="TP_AND_SL_IN_SAME_BAR"; out.detail="同一分钟同时触及止盈与止损，1分钟bar无法判定先后；不模拟成交"; return out; }
            out.triggerReason = hitTp ? "TAKE_PROFIT_NET" : "STOP_LOSS";
            if (i+1>=in.bars.size()) { out.outcome="UNFILLED_NO_NEXT_BAR"; out.detail="触发后没有下一根可观察bar；不模拟成交"; return out; }
            Bar n=in.bars.get(i+1);
            if (n.open<=0 || n.high<=0) { out.outcome="UNFILLED_NO_PRICE"; out.detail="下一根bar无有效价格"; return out; }
            double ld=limitDown(in.preClose,in.priceLimitPct);
            if (ld>0 && n.high<=ld+0.0001) { out.outcome="UNFILLED_LIMIT_DOWN"; out.detail="下一根bar全段在跌停价，无法证明卖单可成交；不模拟成交"; return out; }
            long cap=volumeCap(n.volume,in.participationRate,in.lotSize);
            if (cap<=0) { out.outcome="UNFILLED_VOLUME"; out.detail="下一根bar参与率可成交量为0；不模拟成交"; return out; }
            int fillQty=(int)Math.min((long)in.heldQty,cap);
            out.outcome = fillQty<in.heldQty ? "SIMULATED_PARTIAL_VOLUME_CAP" : (hitTp ? "SIMULATED_FILLED_TAKE_PROFIT" : "SIMULATED_FILLED_STOP_LOSS");
            out.simFillTime=n.barTime; out.simFillPrice=n.open; out.simFillQty=fillQty; out.simRemainingQty=in.heldQty-fillQty;
            out.netReturn=netReturn(in.costBasis,in.heldQty,fillQty,n.open);
            out.detail="触发bar="+b.barTime+"; 下一可观察bar="+n.barTime+"; 以下一bar开盘价模拟成交; 参与率="+in.participationRate;
            return out;
        }
        Bar last=in.bars.get(in.bars.size()-1);
        out.triggerReason="TIME_EXIT"; out.triggerBarTime=last.barTime;
        double ld=limitDown(in.preClose,in.priceLimitPct);
        if (ld>0 && last.high<=ld+0.0001) { out.outcome="UNFILLED_LIMIT_DOWN"; out.detail="收盘bar全段在跌停价，时间退出不能假设成交"; return out; }
        long cap=volumeCap(last.volume,in.participationRate,in.lotSize);
        if (cap<=0) { out.outcome="UNFILLED_VOLUME"; out.detail="收盘bar参与率可成交量为0; 时间退出不能假设成交"; return out; }
        int fillQty=(int)Math.min((long)in.heldQty,cap);
        out.outcome = fillQty<in.heldQty ? "SIMULATED_PARTIAL_VOLUME_CAP" : "SIMULATED_TIME_EXIT";
        out.simFillTime=last.barTime; out.simFillPrice=last.close; out.simFillQty=fillQty; out.simRemainingQty=in.heldQty-fillQty;
        out.netReturn=netReturn(in.costBasis,in.heldQty,fillQty,last.close);
        out.detail="未触达止盈/止损，按T+1_CLOSE在最后一根bar收盘价模拟时间退出";
        return out;
    }

    public static double netPrice(double costBasis,int qty,double targetReturn) {
        double target=costBasis*(1+targetReturn);
        if (target<=0) return -1;
        double s=target;
        for(int i=0;i<12;i++) s=target+sellFee(s);
        return BigDecimal.valueOf(s/qty).setScale(4,RoundingMode.HALF_UP).doubleValue();
    }
    public static double netReturn(double costBasis,int heldQty,int fillQty,double price) {
        if(fillQty<=0||heldQty<=0) return 0;
        double subCost=costBasis*fillQty/heldQty;
        double amt=price*fillQty;
        return BigDecimal.valueOf((amt-sellFee(amt)-subCost)/subCost).setScale(6,RoundingMode.HALF_UP).doubleValue();
    }
    public static double sellFee(double amount) {
        if(amount<=0) return 0;
        return Math.max(5, amount*0.00025)+amount*0.0005+amount*0.00001;
    }
    public static double limitDown(double preClose,double pct) {
        if(preClose<=0||pct<=0) return -1;
        return BigDecimal.valueOf(preClose*(1-pct/100.0)).setScale(2,RoundingMode.HALF_UP).doubleValue();
    }
    public static long volumeCap(long volume,double rate,int lot) {
        if(volume<=0||rate<=0||lot<=0) return 0;
        return (long)Math.floor(volume*rate/lot)*lot;
    }
}
