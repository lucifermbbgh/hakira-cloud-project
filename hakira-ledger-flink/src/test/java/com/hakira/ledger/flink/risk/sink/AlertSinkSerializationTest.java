package com.hakira.ledger.flink.risk.sink;

import com.hakira.ledger.flink.market.rule.MarketRuleCatalog;
import com.hakira.ledger.flink.risk.ledger.RiskRunLedger;
import com.hakira.ledger.flink.risk.ledger.RiskTestSupport;
import com.hakira.ledger.flink.risk.metrics.RiskMetrics;
import com.hakira.ledger.flink.risk.model.AlertHit;
import com.hakira.ledger.flink.risk.rule.RiskRuleCatalog;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment;
import org.apache.flink.util.InstantiationUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * C3 序列化回归：RuleLookup 必须可序列化；B1 默认构造（RiskRuleCatalog::get）与 B2
 * （MarketRuleCatalog::get）都要过 InstantiationUtil 往返 + getStreamGraph().getJobGraph() 真实 job graph 构建。
 */
class AlertSinkSerializationTest {
    private RecordingJdbc.State db;
    private RiskRunLedger ledger;

    @BeforeEach
    void setUp() throws Exception {
        db = RecordingJdbc.install();
        ledger = RiskTestSupport.ledger(db, "SJR-SERIALIZE", "LIVE");
    }

    @AfterEach
    void tearDown() { if (db != null) db.close(); }

    private static RuleLookup lookupOf(AlertJdbcSink sink) throws Exception {
        Field f = AlertJdbcSink.class.getDeclaredField("ruleLookup");
        f.setAccessible(true);
        return (RuleLookup) f.get(sink);
    }

    @Test
    void b1DefaultConstructorLookupSurvivesInstantiationUtilRoundTrip() throws Exception {
        AlertJdbcSink sink = new AlertJdbcSink(ledger, new RiskMetrics());
        byte[] bytes = InstantiationUtil.serializeObject(sink);
        AlertJdbcSink back = InstantiationUtil.deserializeObject(bytes, getClass().getClassLoader());
        RuleLookup lookup = lookupOf(back);
        assertNotNull(lookup);
        assertEquals("BIG_AMOUNT", lookup.get("BIG_AMOUNT").ruleCode);
        assertNotNull(lookup.get("STREAM-001"));
        assertNull(lookup.get("WATCH_PRICE_THRESHOLD"), "B1 default lookup must be RiskRuleCatalog::get");
    }

    @Test
    void b2InjectedLookupSurvivesInstantiationUtilRoundTrip() throws Exception {
        AlertJdbcSink sink = new AlertJdbcSink(ledger, new RiskMetrics(), MarketRuleCatalog::get);
        byte[] bytes = InstantiationUtil.serializeObject(sink);
        AlertJdbcSink back = InstantiationUtil.deserializeObject(bytes, getClass().getClassLoader());
        RuleLookup lookup = lookupOf(back);
        assertEquals("WATCH_PRICE_THRESHOLD", lookup.get("WATCH_PRICE_THRESHOLD").ruleCode);
        assertEquals("POSITION_STOP_LOSS", lookup.get("POSITION_STOP_LOSS").ruleCode);
        assertNull(lookup.get("BIG_AMOUNT"), "B2 lookup must be MarketRuleCatalog::get");
    }

    @Test
    void b1AndB2SinksBuildRealJobGraphs() throws Exception {
        buildGraph(new AlertJdbcSink(ledger, new RiskMetrics()));
        buildGraph(new AlertJdbcSink(ledger, new RiskMetrics(), MarketRuleCatalog::get));
    }

    private static void buildGraph(AlertJdbcSink sink) throws Exception {
        StreamExecutionEnvironment env = StreamExecutionEnvironment.getExecutionEnvironment();
        env.setParallelism(1);
        AlertHit hit = new AlertHit();
        hit.ruleCode = "BIG_AMOUNT";
        env.fromElements(hit).addSink(sink).name("b2-test-alert-sink").uid("b2-test-alert-sink");
        env.getStreamGraph().getJobGraph();
    }
}
