package com.hakira.ledger.flink.risk.ledger;

import com.hakira.ledger.flink.job.FlinkTime;
import com.hakira.ledger.flink.model.NormalizedEvent;
import com.hakira.ledger.flink.risk.util.RiskJson;
import com.hakira.ledger.flink.testsupport.RecordingJdbc;

import java.lang.reflect.Constructor;
import java.time.LocalDateTime;
import java.util.Map;

/** B1 单测公共构造（假 JDBC 账本 / NormalizedEvent）。 */
public final class RiskTestSupport {
    private RiskTestSupport() {}

    public static RiskRunLedger ledger(RecordingJdbc.State db, String runId, String runMode) throws Exception {
        Constructor<RiskRunLedger> ctor = RiskRunLedger.class.getDeclaredConstructor(
                String.class, String.class, String.class, String.class, String.class);
        ctor.setAccessible(true);
        return ctor.newInstance(db.url, "tester", "secret", runId, runMode);
    }

    public static RiskRunLedger ledger(RecordingJdbc.State db) throws Exception {
        return ledger(db, "SJR-20261226-120000-TEST", "LIVE");
    }

    public static NormalizedEvent event(String eventId, String type, Map<String, Object> data) {
        return event(eventId, type, data, LocalDateTime.of(2026, 12, 26, 14, 30, 0), false);
    }

    public static NormalizedEvent event(String eventId, String type, Map<String, Object> data,
                                        LocalDateTime occurredAtShanghai, boolean replay) {
        NormalizedEvent e = new NormalizedEvent();
        e.eventId = eventId;
        e.eventType = type;
        e.occurredAtEpochMs = occurredAtShanghai.atZone(FlinkTime.SHANGHAI).toInstant().toEpochMilli();
        e.occurredAt = FlinkTime.DB_FMT.format(occurredAtShanghai);
        e.publishedAt = e.occurredAt;
        e.receivedAt = e.occurredAt;
        e.tradeDate = e.occurredAt.substring(0, 10);
        e.dataJson = RiskJson.toJson(data);
        e.replay = replay;
        return e;
    }
}
