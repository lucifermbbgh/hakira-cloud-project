package com.hakira.ledger.quant.research.r2.service;

import com.hakira.ledger.quant.research.r2.mapper.R2Repository;
import com.hakira.ledger.quant.research.r2.support.R2Views;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-08 R2 只读概览（并入 GET /quant/research/overview 的 r2 块；healthcheck 消费）。 */
@Service
@RequiredArgsConstructor
public class R2OverviewService {
    private final R2Repository repo;

    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> counts = new LinkedHashMap<>();
        counts.put("factorPanels", repo.countAll("quant_factor_panel"));
        counts.put("factorValidations", repo.countAll("quant_factor_validation"));
        counts.put("factorCorrelations", repo.countAll("quant_factor_correlation"));
        counts.put("strategies", repo.countAll("quant_strategy_version"));
        counts.put("backtests", repo.countAll("quant_backtest_run"));
        counts.put("experiments", repo.countAll("quant_experiment"));
        counts.put("researchReports", repo.countAll("quant_research_report"));
        out.put("counts", counts);

        List<Map<String, Object>> panels = new ArrayList<>();
        for (Map<String, Object> r : repo.listPanels(null, null, null, null, null, null, 5, 0)) panels.add(R2Views.panel(r));
        out.put("latestPanels", panels);
        List<Map<String, Object>> vals = new ArrayList<>();
        for (Map<String, Object> r : repo.listValidations(null, null, null, null, 5, 0)) vals.add(R2Views.validation(r));
        out.put("latestValidations", vals);
        List<Map<String, Object>> cors = new ArrayList<>();
        for (Map<String, Object> r : repo.listCorrelations(null, null, null, 5, 0)) cors.add(R2Views.correlation(r));
        out.put("latestCorrelations", cors);
        List<Map<String, Object>> bts = new ArrayList<>();
        for (Map<String, Object> r : repo.listBacktests(null, null, null, null, null, null, 5, 0)) bts.add(R2Views.backtest(r));
        out.put("latestBacktests", bts);
        List<Map<String, Object>> exps = new ArrayList<>();
        for (Map<String, Object> r : repo.listExperiments(null, null, null, null, 5, 0)) {
            exps.add(R2Views.experiment(r, (int) repo.countExperimentDecisions(String.valueOf(r.get("experiment_id")))));
        }
        out.put("latestExperiments", exps);
        return out;
    }
}
