package com.hakira.ledger.quant.research.mapper;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** 研究底座写审计/血缘镜像（与业务写入同事务）。 */
@Repository
@RequiredArgsConstructor
public class ResearchAuditRepository {
    private final JdbcTemplate jdbcTemplate;

    public void insertAudit(String operation, String operator, String entityType, String entityId, String detail) {
        String d = detail == null ? null : (detail.length() > 500 ? detail.substring(0, 500) : detail);
        jdbcTemplate.update("INSERT INTO audit_log(operation, operator, entity_type, entity_id, detail) VALUES(?,?,?,?,?)",
                operation, operator, entityType, entityId, d);
    }

    public void insertLineage(String targetType, String targetId, String sourceType, String sourceId, String relation,
                              String jobCode, String runId) {
        jdbcTemplate.update("INSERT IGNORE INTO data_lineage(target_type, target_id, source_type, source_id, relation, job_code, run_id) " +
                        "VALUES(?,?,?,?,?,?,?)", targetType, targetId, sourceType, sourceId, relation, jobCode, runId);
    }
}