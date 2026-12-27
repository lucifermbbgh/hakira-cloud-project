package com.hakira.ledger.quant.research.service;

import com.hakira.ledger.quant.research.mapper.ResearchAuditRepository;
import com.hakira.ledger.quant.research.mapper.ResearchUniverseRepository;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/** Universe 写入事务：header + items + lineage + audit 同事务；duplicate key 抛出由 UniverseService 捕获重读。 */
@Service
@RequiredArgsConstructor
public class UniverseWriter {
    private final ResearchUniverseRepository repo;
    private final ResearchAuditRepository auditRepo;

    @Transactional
    public void writeNew(Map<String, Object> header, List<Map<String, Object>> items, String operator, String auditDetail) {
        String id = ResearchSupport.str(header.get("universe_snapshot_id"));
        repo.insertHeader(header);
        repo.insertItems(id, items);
        auditRepo.insertLineage("UNIVERSE_SNAPSHOT", id, "DATASET_VERSION",
                ResearchSupport.str(header.get("dataset_version_id")), "DERIVED_FROM", "RESEARCH_UNIVERSE_BUILD", null);
        String industrySnapshotId = ResearchSupport.str(header.get("industry_snapshot_id"));
        if (industrySnapshotId != null) {
            auditRepo.insertLineage("UNIVERSE_SNAPSHOT", id, "INDUSTRY_SNAPSHOT", industrySnapshotId,
                    "DERIVED_FROM", "RESEARCH_UNIVERSE_BUILD", null);
        }
        auditRepo.insertAudit("QUANT_UNIVERSE_CREATE", operator, "UNIVERSE_SNAPSHOT", id, auditDetail);
    }
}
