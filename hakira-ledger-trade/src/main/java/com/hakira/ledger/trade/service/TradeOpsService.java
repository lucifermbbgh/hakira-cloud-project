package com.hakira.ledger.trade.service;

import com.hakira.ledger.trade.mapper.TradeOpsMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE2-14 交易操作可观测性：操作流水写入（best effort，不阻断业务）+ 查询 + 运营概览。 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TradeOpsService {

    private final TradeOpsMapper tradeOpsMapper;

    public void log(String operator, String action, String entityType, String entityId, String detail) {
        try {
            String det = detail != null && detail.length() > 950 ? detail.substring(0, 950) : detail;
            tradeOpsMapper.insertLog(operator == null ? "system" : operator, action, entityType, entityId, det);
        } catch (Exception e) {
            log.warn("ops log 写入失败（不影响业务）: action={}, entityId={}, err={}", action, entityId, e.getMessage());
        }
    }

    public List<Map<String, Object>> logs(String action, Integer limit) {
        int lim = limit == null ? 50 : Math.min(Math.max(limit, 1), 200);
        String a = action == null || action.isBlank() ? null : action.trim();
        return tradeOpsMapper.listLogs(a, lim);
    }

    public Map<String, Object> overview() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generatedAt", OffsetDateTime.now().toString());
        List<Map<String, Object>> sc = tradeOpsMapper.orderStatusCounts();
        Map<String, Object> byStatus = new LinkedHashMap<>();
        long total = 0;
        for (Map<String, Object> row : sc) {
            String st = String.valueOf(row.get("status"));
            long c = ((Number) row.get("cnt")).longValue();
            byStatus.put(st, c);
            total += c;
        }
        out.put("ordersByStatus", byStatus);
        out.put("orderTotal", total);
        out.put("fills", tradeOpsMapper.countFills());
        out.put("lastFillDate", tradeOpsMapper.lastFillDate() == null ? null : tradeOpsMapper.lastFillDate().toString());
        out.put("accounts", tradeOpsMapper.countAccounts());
        out.put("strategyRuns", tradeOpsMapper.countStrategyRuns());
        out.put("openRiskAlerts", tradeOpsMapper.countOpenRiskAlerts());
        out.put("recentOps", tradeOpsMapper.listLogs(null, 5));
        return out;
    }
}
