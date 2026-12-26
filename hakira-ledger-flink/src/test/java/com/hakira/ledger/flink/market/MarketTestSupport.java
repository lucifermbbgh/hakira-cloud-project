package com.hakira.ledger.flink.market;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.market.model.PositionFact;
import com.hakira.ledger.flink.market.model.PortfolioThresholdRow;
import com.hakira.ledger.flink.market.model.QuoteData;
import com.hakira.ledger.flink.market.model.QuoteFacts;
import com.hakira.ledger.flink.market.model.ScopeFacts;
import com.hakira.ledger.flink.market.rule.MarketBucketKey;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** B2 测试公共构造。 */
public final class MarketTestSupport {
    private MarketTestSupport() {}

    public static final LocalDateTime QUOTE_TIME = LocalDateTime.of(2026, 12, 28, 10, 30, 0);

    public static long epoch() { return QUOTE_TIME.atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli(); }

    public static NormalizedEvent event(String eventId, String type) {
        return RiskTestSupport.event(eventId, type, new LinkedHashMap<>(), QUOTE_TIME, false);
    }

    public static QuoteData quote(String price, String changePct, String limitUp, String limitDown) {
        QuoteData q = new QuoteData();
        q.code = "600000"; q.market = "SSE"; q.source = "EASTMONEY_PUSH2";
        q.price = dec(price); q.prevClose = new BigDecimal("10.0000");
        q.changePct = dec(changePct);
        q.high = new BigDecimal("10.5000"); q.low = new BigDecimal("9.5000");
        q.limitUp = dec(limitUp); q.limitDown = dec(limitDown);
        q.amount = new BigDecimal("1000000.00"); q.volume = 1000L; q.halted = false;
        q.isPoc = true; q.stale = false;
        q.quoteTimeDb = "2026-12-28 10:30:00.000";
        q.fetchedAtDb = "2026-12-28 10:30:00.100";
        q.quoteTimeEpochMs = epoch();
        q.fetchedAtEpochMs = epoch() + 100L;
        q.tradeDate = "2026-12-28";
        return q;
    }

    public static BigDecimal dec(String s) { return s == null ? null : new BigDecimal(s); }

    public static ScopeFacts scope() {
        ScopeFacts s = new ScopeFacts();
        s.inScope = true; s.holding = true; s.manual = false;
        return s;
    }

    public static PositionFact position(String account, String code, String qty, String cost) {
        return new PositionFact(account, code, dec(qty), dec(qty), dec(cost));
    }

    public static PortfolioThresholdRow row(String pid, String defStop, String defTake, String itemStop, String itemTake, boolean enabled) {
        return new PortfolioThresholdRow(pid, dec(defStop), dec(defTake), dec(itemStop), dec(itemTake), enabled);
    }

    public static QuoteFacts facts(QuoteData q, ScopeFacts scope, List<PositionFact> positions,
                                   Map<String, QuoteFacts.AccountThresholds> thresholds) {
        QuoteFacts f = new QuoteFacts();
        f.event = event("EVT-Q-1", "MARKET.QUOTE_SNAPSHOT");
        f.quote = q;
        f.detectedAtMs = 1700000000000L;
        f.evaluatedAtDb = "2026-12-28 10:30:01.000";
        f.bucket = MarketBucketKey.bucket(q.quoteTimeEpochMs, 240);
        f.scope = scope;
        f.positions = positions == null ? new ArrayList<>() : positions;
        f.thresholdsByAccount = thresholds == null ? new LinkedHashMap<>() : thresholds;
        f.isReplay = false;
        return f;
    }
}
