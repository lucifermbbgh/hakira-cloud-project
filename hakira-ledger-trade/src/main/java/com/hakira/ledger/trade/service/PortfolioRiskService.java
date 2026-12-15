package com.hakira.ledger.trade.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.trade.dto.portfolio.PortfolioDetail;
import com.hakira.ledger.trade.dto.portfolio.PortfolioItemView;
import com.hakira.ledger.trade.dto.portfolio.RiskAlertView;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckResponse;
import com.hakira.ledger.trade.dto.portfolio.RiskEvaluation;
import com.hakira.ledger.trade.dto.portfolio.RiskLimitView;
import com.hakira.ledger.trade.dto.portfolio.RiskScanResult;
import com.hakira.ledger.trade.dto.portfolio.Violation;
import com.hakira.ledger.trade.mapper.PortfolioMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * PHASE2-06 风控：组合限额评估、委托前试算、止损/止盈告警（扫描/成交后触发）、告警查询与确认。
 * <p>
 * 规则：MAX_SINGLE_WEIGHT（HIGH）、MAX_TOTAL_POSITION（MEDIUM）、STOP_LOSS（HIGH）、
 * TAKE_PROFIT（LOW）、MAX_ORDER_AMOUNT（MEDIUM，仅委托前试算）、INSUFFICIENT_CASH /
 * INSUFFICIENT_POSITION（HIGH，仅委托前试算）。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PortfolioRiskService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal ZERO4 = new BigDecimal("0.0000");
    private static final String NOTE = "权重=持仓市值/总权益；止损/止盈按 (最新收盘价-成本价)/成本价 与生效阈值比较；"
            + "当前价优先取最新日线收盘价，其次持仓最后价；告警按 组合+标的+规则 去重（已存在 OPEN 告警不再创建）";

    private final PortfolioService portfolioService;
    private final PortfolioMapper portfolioMapper;

    /** 组合当前风控评估（只读，不落库）。 */
    public RiskEvaluation risk(String portfolioId) {
        PortfolioDetail d = portfolioService.detail(portfolioId);
        RiskEvaluation e = new RiskEvaluation();
        e.setPortfolioId(portfolioId);
        e.setEquity(d.getEquity());
        e.setPositionValue(d.getPositionValue());
        e.setTotalPositionRatio(d.getTotalPositionRatio());
        RiskLimitView limit = d.getRiskLimit();
        if (limit != null) {
            e.setMaxTotalPosition(limit.getMaxTotalPosition());
            e.setMaxSingleWeight(limit.getMaxSingleWeight());
        }
        List<Violation> violations = d.getViolations() == null ? new ArrayList<>() : d.getViolations();
        e.setViolations(violations.isEmpty() ? null : violations);
        e.setStatus(violations.isEmpty() ? "OK" : "WARN");
        e.setValuationNote(NOTE);
        return e;
    }

    /** 委托前风控试算（不落库）：限额/单笔金额/现金/持仓检查。 */
    public RiskCheckResponse check(String portfolioId, RiskCheckRequest req) {
        PortfolioDetail d = portfolioService.detail(portfolioId);
        if (req == null || req.getCode() == null || req.getCode().isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "code 不能为空");
        }
        String code = req.getCode().trim();
        String side = req.getSide() == null ? "" : req.getSide().trim().toUpperCase();
        if (!"BUY".equals(side) && !"SELL".equals(side)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "side 只支持 BUY/SELL");
        }
        if (req.getQty() == null || req.getQty() <= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "qty 必须为正");
        }
        if (portfolioMapper.marketName(code) == null && portfolioMapper.tradeName(code) == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "标的不存在: " + code);
        }
        PortfolioItemView view = findView(d, code);
        BigDecimal price = req.getPrice();
        if (price == null && view != null) {
            price = view.getPrice();
        }
        if (price == null) {
            price = portfolioMapper.latestPrice(code);
        }
        if (price == null || price.signum() <= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "缺少价格：请传 price 或确保该标的有最新行情");
        }
        int lot = lotSize(code);
        if (req.getQty() % lot != 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "数量必须是 " + lot + " 的整数倍");
        }
        BigDecimal amount = money(price.multiply(BigDecimal.valueOf(req.getQty())));
        RiskLimitView limit = d.getRiskLimit() == null ? new RiskLimitView() : d.getRiskLimit();
        BigDecimal equity = nz(d.getEquity());
        BigDecimal positionValue = nz(d.getPositionValue());
        BigDecimal currentValue = view == null ? ZERO : nz(view.getMarketValue());
        List<Violation> violations = new ArrayList<>();
        BigDecimal singleAfter = null;
        BigDecimal totalAfter = null;
        if ("BUY".equals(side)) {
            if (limit.getMaxOrderAmount() != null && amount.compareTo(limit.getMaxOrderAmount()) > 0) {
                violations.add(violation("MAX_ORDER_AMOUNT", "MEDIUM", code,
                        "单笔委托金额 " + amount + " 超过上限 " + limit.getMaxOrderAmount(),
                        amount, limit.getMaxOrderAmount()));
            }
            if (equity.signum() > 0) {
                singleAfter = currentValue.add(amount).divide(equity, 4, RoundingMode.HALF_UP);
                totalAfter = positionValue.add(amount).divide(equity, 4, RoundingMode.HALF_UP);
                if (limit.getMaxSingleWeight() != null && singleAfter.compareTo(limit.getMaxSingleWeight()) > 0) {
                    violations.add(violation("MAX_SINGLE_WEIGHT", "HIGH", code,
                            "委托后单标的权重 " + pct(singleAfter) + " 超过上限 " + pct(limit.getMaxSingleWeight()),
                            singleAfter, limit.getMaxSingleWeight()));
                }
                if (limit.getMaxTotalPosition() != null && totalAfter.compareTo(limit.getMaxTotalPosition()) > 0) {
                    violations.add(violation("MAX_TOTAL_POSITION", "MEDIUM", code,
                            "委托后总仓位 " + pct(totalAfter) + " 超过上限 " + pct(limit.getMaxTotalPosition()),
                            totalAfter, limit.getMaxTotalPosition()));
                }
            }
            BigDecimal cashAvailable = nz(d.getCashAvailable());
            if (amount.compareTo(cashAvailable) > 0) {
                violations.add(violation("INSUFFICIENT_CASH", "HIGH", code,
                        "可用现金 " + cashAvailable + " 不足委托金额 " + amount, amount, cashAvailable));
            }
        } else {
            int available = view == null || view.getQtyAvailable() == null ? 0 : view.getQtyAvailable();
            if (req.getQty() > available) {
                violations.add(violation("INSUFFICIENT_POSITION", "HIGH", code,
                        "T+1 可卖数量 " + available + " 不足卖出 " + req.getQty(),
                        BigDecimal.valueOf(req.getQty()), BigDecimal.valueOf(available)));
            }
            if (equity.signum() > 0) {
                singleAfter = currentValue.subtract(amount).max(ZERO).divide(equity, 4, RoundingMode.HALF_UP);
                totalAfter = positionValue.subtract(amount).max(ZERO).divide(equity, 4, RoundingMode.HALF_UP);
            }
        }
        RiskCheckResponse r = new RiskCheckResponse();
        r.setAllowed(violations.isEmpty());
        r.setCode(code);
        r.setSide(side);
        r.setQty(req.getQty());
        r.setPrice(price);
        r.setOrderAmount(amount);
        r.setSingleWeightAfter(singleAfter);
        r.setTotalPositionAfter(totalAfter);
        r.setViolations(violations.isEmpty() ? null : violations);
        return r;
    }

    /** 扫描组合（不传 portfolioId 则扫描全部）：按当前持仓与行情生成告警，同一规则去重。 */
    public RiskScanResult scan(String portfolioId) {
        List<String> ids;
        if (portfolioId != null && !portfolioId.isBlank()) {
            portfolioMapper.selectPortfolio(portfolioId.trim());
            ids = List.of(portfolioId.trim());
        } else {
            ids = portfolioMapper.allPortfolioIds();
        }
        int scanned = 0;
        int created = 0;
        List<RiskAlertView> newAlerts = new ArrayList<>();
        for (String id : ids) {
            try {
                PortfolioDetail d = portfolioService.detail(id);
                scanned++;
                created += persistViolations(id, d.getAccountId(), d.getViolations(), LocalDate.now(), newAlerts);
            } catch (Exception e) {
                log.warn("组合风控扫描失败: portfolioId={}, error={}", id, e.getMessage());
            }
        }
        RiskScanResult r = new RiskScanResult();
        r.setScanned(scanned);
        r.setCreated(created);
        r.setAlerts(newAlerts.isEmpty() ? null : newAlerts);
        return r;
    }

    /** 成交后触发：对账户下所有组合做风控评估并落告警；任何失败只记日志，不影响成交受理。 */
    public int onFill(String accountId) {
        int created = 0;
        List<String> ids = portfolioMapper.portfolioIdsByAccount(accountId);
        if (ids == null || ids.isEmpty()) {
            return 0;
        }
        for (String id : ids) {
            try {
                PortfolioDetail d = portfolioService.detail(id);
                created += persistViolations(id, accountId, d.getViolations(), LocalDate.now(), null);
            } catch (Exception e) {
                log.warn("成交后组合风控评估失败: portfolioId={}, error={}", id, e.getMessage());
            }
        }
        return created;
    }

    public List<RiskAlertView> alerts(String portfolioId, String status, String ruleType, int limit) {
        String st = status == null || status.isBlank() ? null : status.trim().toUpperCase();
        if (st != null && !"OPEN".equals(st) && !"ACKED".equals(st)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "status 只支持 OPEN/ACKED（省略查询全部）");
        }
        String rt = ruleType == null || ruleType.isBlank() ? null : ruleType.trim().toUpperCase();
        int size = Math.min(Math.max(limit, 1), 200);
        return portfolioMapper.listAlerts(portfolioId == null || portfolioId.isBlank() ? null : portfolioId.trim(),
                st, rt, size);
    }

    public RiskAlertView ack(String alertId, String operator) {
        if (alertId == null || alertId.isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "alertId 不能为空");
        }
        var row = portfolioMapper.selectAlert(alertId.trim());
        if (row == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "告警不存在: " + alertId);
        }
        if (!"OPEN".equals(String.valueOf(row.get("status")))) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "告警已处理: " + alertId);
        }
        String who = operator == null || operator.isBlank() ? "system" : operator.trim();
        portfolioMapper.ackAlert(alertId.trim(), who);
        log.info("风控告警确认: alertId={}, operator={}", alertId, who);
        return portfolioMapper.alertView(alertId.trim());
    }

    // ==================== 内部方法 ====================

    private int persistViolations(String portfolioId, String accountId, List<Violation> violations,
                                  LocalDate tradeDate, List<RiskAlertView> collected) {
        if (violations == null || violations.isEmpty()) {
            return 0;
        }
        int created = 0;
        for (Violation v : violations) {
            if (v.getRuleType() == null || v.getRuleType().isBlank()) {
                continue;
            }
            if (portfolioMapper.countOpenAlert(portfolioId, v.getCode(), v.getRuleType()) > 0) {
                continue;
            }
            String alertId = "RA-" + IdGeneratorUtil.getId();
            portfolioMapper.insertAlert(alertId, portfolioId, accountId, v.getCode(), v.getRuleType(),
                    v.getSeverity() == null ? "MEDIUM" : v.getSeverity(),
                    v.getMessage(), v.getMetricValue(), v.getLimitValue(), tradeDate);
            created++;
            if (collected != null) {
                RiskAlertView av = portfolioMapper.alertView(alertId);
                if (av != null) {
                    collected.add(av);
                }
            }
        }
        return created;
    }

    private PortfolioItemView findView(PortfolioDetail d, String code) {
        if (d.getItems() != null) {
            for (PortfolioItemView v : d.getItems()) {
                if (code.equals(v.getCode())) {
                    return v;
                }
            }
        }
        if (d.getOtherPositions() != null) {
            for (PortfolioItemView v : d.getOtherPositions()) {
                if (code.equals(v.getCode())) {
                    return v;
                }
            }
        }
        return null;
    }

    private int lotSize(String code) {
        Integer lot = portfolioMapper.marketLotSize(code);
        if (lot == null) {
            lot = portfolioMapper.tradeLotSize(code);
        }
        return lot == null || lot <= 0 ? 100 : lot;
    }

    private Violation violation(String ruleType, String severity, String code, String message,
                                BigDecimal metricValue, BigDecimal limitValue) {
        Violation v = new Violation();
        v.setRuleType(ruleType);
        v.setSeverity(severity);
        v.setCode(code);
        v.setMessage(message);
        v.setMetricValue(metricValue);
        v.setLimitValue(limitValue);
        return v;
    }

    private static String pct(BigDecimal ratio) {
        if (ratio == null) {
            return "-";
        }
        return ratio.multiply(BigDecimal.valueOf(100)).setScale(2, RoundingMode.HALF_UP).toPlainString() + "%";
    }

    private static BigDecimal money(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v;
    }
}
