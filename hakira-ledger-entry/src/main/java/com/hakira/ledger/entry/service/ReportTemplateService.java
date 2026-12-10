package com.hakira.ledger.entry.service;

import com.hakira.ledger.entry.mapper.ReportTemplateMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

/**
 * 报表模板配置（PHASE-10）
 */
@Service
@RequiredArgsConstructor
public class ReportTemplateService {

    private final ReportTemplateMapper reportTemplateMapper;

    public List<Map<String, Object>> list(String reportCode) {
        return reportTemplateMapper.selectAll(reportCode);
    }

    @Transactional(rollbackFor = Exception.class)
    public int save(String reportCode, List<Map<String, Object>> rows) {
        reportTemplateMapper.deleteByReport(reportCode);
        int count = 0;
        int sort = 1;
        for (Map<String, Object> row : rows) {
            reportTemplateMapper.insert(
                    reportCode,
                    String.valueOf(row.get("lineCode")),
                    String.valueOf(row.get("lineName")),
                    String.valueOf(row.get("subjectCodes")),
                    row.get("sort") == null ? sort : ((Number) row.get("sort")).intValue(),
                    row.get("status") == null ? 1 : ((Number) row.get("status")).intValue());
            sort++;
            count++;
        }
        return count;
    }
}
