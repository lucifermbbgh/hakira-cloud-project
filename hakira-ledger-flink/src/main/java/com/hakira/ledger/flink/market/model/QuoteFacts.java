package com.hakira.ledger.flink.market.model;

import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.market.rule.MarketBucketKey;
import com.hakira.ledger.flink.market.rule.PositionThresholdResolver;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 六条 MARKET_QUOTE 规则评估的完整只读输入（纯函数 MarketRuleEvaluator 入参）。 */
public class QuoteFacts implements Serializable {
    private static final long serialVersionUID = 1L;

    public static class AccountThresholds implements Serializable {
        private static final long serialVersionUID = 1L;
        public PositionThresholdResolver.Resolution stopLoss;
        public PositionThresholdResolver.Resolution takeProfit;
        /** 本账户阈值候选查询失败：只屏蔽 POSITION_STOP_LOSS / POSITION_TAKE_PROFIT，不影响 POSITION_COST_BREAK。 */
        public boolean thresholdsFailed;
    }

    public NormalizedEvent event;
    public QuoteData quote;
    public long detectedAtMs;
    public String evaluatedAtDb;
    public MarketBucketKey.Bucket bucket;
    public ScopeFacts scope;
    public List<PositionFact> positions = new ArrayList<>();
    public Map<String, AccountThresholds> thresholdsByAccount = new LinkedHashMap<>();
    public boolean isReplay;
    /** 本事件查询失败的规则（不进 evaluator，不产生 hit；skip 已由调用方写入）。 */
    public java.util.Set<String> failedRules = new java.util.LinkedHashSet<>();
    public boolean isFailed(String ruleCode) { return failedRules != null && failedRules.contains(ruleCode); }
}