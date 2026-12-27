package com.hakira.ledger.quant.research.service;

import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchFactorRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** FactorBatch 写事务：锁 universe 行、二次查重、batch+values+lineage+audit 单事务；失败批另行记录。 */
@Service
@RequiredArgsConstructor
public class FactorBatchWriter {
    private final ResearchFactorRepository factorRepo;
    private final ResearchUniverseRepository universeRepo;
    private final ResearchAuditRepository auditRepo;

    @Transactional
    public Map<String, Object> writeSuccessIfAbsent(Map<String, Object> batchRow, List<Map<String, Object>> values, String operator) {
        String universeId = ResearchSupport.str(batchRow.get("universe_snapshot_id"));
        universeRepo.lockUniverse(universeId);
        LocalDate tradeDate = ResearchSupport.toLocalDate(batchRow.get("trade_date"));
        Map<String, Object> existing = factorRepo.findReusableBatch(
                ResearchSupport.str(batchRow.get("metric_code")), ResearchSupport.str(batchRow.get("metric_version")),
                ResearchSupport.str(batchRow.get("definition_hash")), tradeDate,
                ResearchSupport.str(batchRow.get("dataset_version_id")), universeId,
                ResearchSupport.str(batchRow.get("engine_version")), ResearchSupport.str(batchRow.get("input_checksum")));
        if (existing != null) {
            Map<String, Object> out = new LinkedHashMap<>(); out.put("row", existing); out.put("reused", true); return out;
        }
        factorRepo.insertBatch(batchRow);
        String batchId = ResearchSupport.str(batchRow.get("batch_id"));
        factorRepo.insertValues(batchId, values);
        auditRepo.insertLineage("FACTOR_BATCH", batchId, "UNIVERSE_SNAPSHOT", universeId, "DERIVED_FROM", "RESEARCH_FACTOR_BATCH", null);
        auditRepo.insertLineage("FACTOR_BATCH", batchId, "DATASET_VERSION", ResearchSupport.str(batchRow.get("dataset_version_id")), "DERIVED_FROM", "RESEARCH_FACTOR_BATCH", null);
        auditRepo.insertLineage("FACTOR_BATCH", batchId, "METRIC_VERSION",
                ResearchSupport.str(batchRow.get("metric_code")) + "@" + ResearchSupport.str(batchRow.get("metric_version")),
                "DEPENDS_ON", "RESEARCH_FACTOR_BATCH", null);
        String detail = "metric=" + batchRow.get("metric_code") + ";tradeDate=" + tradeDate + ";universe=" + universeId
                + ";valueCount=" + batchRow.get("value_count") + ";missingCount=" + batchRow.get("missing_count")
                + ";coverage=" + batchRow.get("coverage_ratio");
        auditRepo.insertAudit("QUANT_FACTOR_BATCH_CREATE", operator, "FACTOR_BATCH", batchId, detail);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("row", batchRow); out.put("reused", false); return out;
    }

    @Transactional
    public Map<String, Object> writeFailed(Map<String, Object> batchRow) {
        factorRepo.insertBatch(batchRow);
        Map<String, Object> out = new LinkedHashMap<>(); out.put("row", batchRow); out.put("reused", false); return out;
    }
}
