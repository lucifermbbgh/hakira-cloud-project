package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.Map;

/** PHASE3-08 决策 experimentId 守卫：新建 RULE/MANUAL 决策时校验 experiment 存在、REGISTERED、决策日 ≥ 登记日。 */
@Component
@RequiredArgsConstructor
public class ExperimentGuard {
    private final R2Repository repo;

    public void check(String experimentId, LocalDate decisionDate) {
        if (experimentId == null || experimentId.isBlank()) return;
        String id = experimentId.trim();
        Map<String, Object> e = repo.findExperiment(id);
        if (e == null) throw ResearchSupport.bad("EXPERIMENT_NOT_FOUND", id);
        if (!"REGISTERED".equals(ResearchSupport.str(e.get("status")))) throw ResearchSupport.bad("EXPERIMENT_NOT_REGISTERED", id);
        LocalDate reg = ResearchSupport.toLocalDate(e.get("registered_at"));
        if (decisionDate != null && reg != null && decisionDate.isBefore(reg)) {
            throw ResearchSupport.bad("EXPERIMENT_NOT_YET_REGISTERED", "decisionDate=" + decisionDate + " registered=" + reg);
        }
    }
}
