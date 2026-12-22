package com.hakira.ledger.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.trade.dto.strategy.StrategyRunPublishRequest;
import com.hakira.ledger.trade.mapper.StrategyRunMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE2-13 策略运行结果服务：publish（upsert）/ list / detail / equity / fills / decisions。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class StrategyRunService {

    private final StrategyRunMapper strategyRunMapper;
    private final ObjectMapper objectMapper;
    private final TradeOpsService tradeOpsService;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> publish(StrategyRunPublishRequest req) {
        if (req == null || req.getStrategy() == null || req.getStrategy().isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "strategy 不能为空");
        }
        String strategy = req.getStrategy().trim();
        String mode = req.getMode() == null || req.getMode().isBlank() ? "BACKTEST" : req.getMode().trim().toUpperCase();
        if (!"BACKTEST".equals(mode) && !"PAPER".equals(mode)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "mode 只支持 BACKTEST / PAPER");
        }
        String runId = req.getRunId() == null || req.getRunId().isBlank()
                ? "SR-" + IdGeneratorUtil.getId() : req.getRunId().trim();
        if (!runId.matches("[A-Za-z0-9_.:-]{1,64}")) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "runId 只允许字母/数字/_ . : -，最长 64");
        }
        req.setRunId(runId);
        req.setStrategy(strategy);
        req.setMode(mode);

        Map<String, Object> win = req.getWindow();
        LocalDate ws = parseDate(win == null ? null : win.get("start"));
        LocalDate we = parseDate(win == null ? null : win.get("end"));
        Integer td = win == null || win.get("trading_days") == null ? null : ((Number) win.get("trading_days")).intValue();
        Map<String, Object> summary = req.getSummary() == null ? new LinkedHashMap<>() : req.getSummary();

        Map<String, Object> latest = req.getLatestSignal();
        if (latest == null && req.getDecisions() != null) {
            for (int i = req.getDecisions().size() - 1; i >= 0; i--) {
                Map<String, Object> d = req.getDecisions().get(i);
                if ("rebalance_signal".equals(String.valueOf(d.get("event")))) {
                    latest = d;
                    break;
                }
            }
        }
        if (latest == null && req.getDecisions() != null && !req.getDecisions().isEmpty()) {
            latest = req.getDecisions().get(req.getDecisions().size() - 1);
        }

        Map<String, Object> row = new LinkedHashMap<>();
        row.put("runId", runId);
        row.put("strategy", strategy);
        row.put("label", req.getLabel());
        row.put("mode", mode);
        row.put("windowStart", ws == null ? null : java.sql.Date.valueOf(ws));
        row.put("windowEnd", we == null ? null : java.sql.Date.valueOf(we));
        row.put("tradingDays", td);
        row.put("initialCash", req.getInitialCash() != null ? req.getInitialCash() : num(summary.get("initial_cash")));
        row.put("finalEquity", num(summary.get("final_equity")));
        row.put("totalReturn", num(summary.get("total_return")));
        row.put("benchmarkCode", req.getBenchmarkCode() == null ? str(summary.get("benchmark_code")) : req.getBenchmarkCode());
        row.put("benchmarkReturn", num(summary.get("benchmark_total_return")));
        row.put("excessReturn", num(summary.get("excess_return")));
        row.put("annualizedReturn", num(summary.get("annualized_return")));
        row.put("maxDrawdown", num(summary.get("max_drawdown")));
        row.put("sharpe", num(summary.get("sharpe")));
        row.put("calmar", num(summary.get("calmar")));
        row.put("exposure", num(summary.get("exposure")));
        row.put("turnover", num(summary.get("turnover")));
        row.put("feesTotal", num(summary.get("fees_total")));
        row.put("fills", intOf(summary.get("fills")));
        row.put("closedTrades", intOf(summary.get("closed_trades")));
        row.put("winRate", num(summary.get("win_rate")));
        row.put("profitFactor", num(summary.get("profit_factor")));
        row.put("paramsJson", toJson(req.getParams()));
        row.put("summaryJson", toJson(req.getSummary() == null ? summary : req.getSummary()));
        row.put("latestSignalJson", toJson(latest));
        row.put("payloadJson", toJson(req));

        if (strategyRunMapper.selectRunPayload(runId) != null) {
            strategyRunMapper.deleteRun(runId);
        }
        strategyRunMapper.insertRun(row);
        log.info("策略运行结果已发布: runId={}, strategy={}, mode={}, equity={}, fills={}, decisions={}",
                runId, strategy, mode,
                req.getEquity() == null ? 0 : req.getEquity().size(),
                req.getFills() == null ? 0 : req.getFills().size(),
                req.getDecisions() == null ? 0 : req.getDecisions().size());
        tradeOpsService.log("strategy-publisher", "STRATEGY_PUBLISHED", "STRATEGY_RUN", runId,
                "strategy=" + strategy + " mode=" + mode + " window=" + ws + "~" + we
                        + " equity=" + (req.getEquity() == null ? 0 : req.getEquity().size()));
        return detail(runId);
    }

    public List<Map<String, Object>> list(String strategy, String mode, Integer limit) {
        int lim = limit == null ? 20 : Math.min(Math.max(limit, 1), 100);
        String m = mode == null || mode.isBlank() ? null : mode.trim().toUpperCase();
        String s = strategy == null || strategy.isBlank() ? null : strategy.trim();
        List<Map<String, Object>> rows = strategyRunMapper.listRuns(s, m, lim);
        for (Map<String, Object> r : rows) {
            Object ls = r.get("latestSignalJson");
            if (ls != null) {
                r.put("latestSignal", parseJson(String.valueOf(ls)));
            }
        }
        return rows;
    }

    public Map<String, Object> detail(String runId) {
        Map<String, Object> p = strategyRunMapper.selectRunPayload(runId);
        if (p == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "策略运行不存在: " + runId);
        }
        Object parsed = parseJson(String.valueOf(p.get("payloadJson")));
        if (!(parsed instanceof Map)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "策略运行 payload 损坏: " + runId);
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> out = (Map<String, Object>) parsed;
        out.put("createdAt", p.get("createdAt"));
        out.put("updatedAt", p.get("updatedAt"));
        return out;
    }

    @SuppressWarnings("unchecked")
    public List<Map<String, Object>> part(String runId, String key) {
        Map<String, Object> d = detail(runId);
        Object v = d.get(key);
        if (v instanceof List) {
            return (List<Map<String, Object>>) v;
        }
        return new ArrayList<>();
    }

    private Object parseJson(String s) {
        try {
            return objectMapper.readValue(s, Object.class);
        } catch (Exception e) {
            return null;
        }
    }

    private String toJson(Object v) {
        try {
            return objectMapper.writeValueAsString(v);
        } catch (Exception e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "JSON 序列化失败: " + e.getMessage());
        }
    }

    private LocalDate parseDate(Object v) {
        if (v == null) {
            return null;
        }
        try {
            String s = String.valueOf(v);
            return s.isBlank() ? null : LocalDate.parse(s);
        } catch (Exception e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "窗口日期格式须为 yyyy-MM-dd: " + v);
        }
    }

    private String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    private BigDecimal num(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof BigDecimal) {
            return (BigDecimal) v;
        }
        try {
            String s = String.valueOf(v).trim();
            return s.isEmpty() ? null : new BigDecimal(s);
        } catch (Exception e) {
            return null;
        }
    }

    private Integer intOf(Object v) {
        if (v == null) {
            return null;
        }
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(v).trim());
        } catch (Exception e) {
            return null;
        }
    }
}
