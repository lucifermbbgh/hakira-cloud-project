package com.hakira.ledger.spark.b3;

import java.util.List;
import java.util.Map;

/** 全量审计计算结果：findings + 不含 durationMs 的 metrics 主体（由 job 补 durationMs）。 */
public record FullAuditResult(List<AuditFinding> findings, Map<String, Object> metrics) {}
