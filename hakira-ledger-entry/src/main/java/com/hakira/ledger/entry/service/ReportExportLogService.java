package com.hakira.ledger.entry.service;

import com.hakira.ledger.entry.mapper.ReportExportLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * 报表导出审计（失败不影响导出本身）。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class ReportExportLogService {

    private final ReportExportLogMapper reportExportLogMapper;

    public void record(String reportType, String period, String templateId, String format,
                       String operator, String ip, String status, String errorMsg) {
        try {
            reportExportLogMapper.insert(reportType, period, templateId, format,
                    operator, ip, status, truncate(errorMsg));
        } catch (Exception e) {
            log.error("报表导出审计写入失败: type={}, period={}", reportType, period, e);
        }
    }

    public List<Map<String, Object>> page(int page, int size) {
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), 200);
        return reportExportLogMapper.page((safePage - 1) * safeSize, safeSize);
    }

    public long count() {
        return reportExportLogMapper.count();
    }

    private String truncate(String msg) {
        return msg == null || msg.length() <= 480 ? msg : msg.substring(0, 480);
    }
}
