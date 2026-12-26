package com.hakira.ledger.flink.contract;

import com.hakira.ledger.flink.model.DlqRecord;
import com.hakira.ledger.flink.model.NormalizedEvent;

/** 规范化结果：成功事件或 DLQ 记录。 */
public class NormalizationResult {
    public final NormalizedEvent event;
    public final DlqRecord dlq;

    private NormalizationResult(NormalizedEvent event, DlqRecord dlq) {
        this.event = event;
        this.dlq = dlq;
    }

    public boolean isOk() { return event != null; }

    public static NormalizationResult ok(NormalizedEvent e) { return new NormalizationResult(e, null); }

    public static NormalizationResult dlq(DlqRecord d) { return new NormalizationResult(null, d); }
}
