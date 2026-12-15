package com.hakira.ledger.trade.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.trade.dto.portfolio.PortfolioCreateRequest;
import com.hakira.ledger.trade.dto.portfolio.PortfolioDetail;
import com.hakira.ledger.trade.dto.portfolio.PortfolioItemRequest;
import com.hakira.ledger.trade.dto.portfolio.PortfolioItemView;
import com.hakira.ledger.trade.dto.portfolio.PortfolioSummary;
import com.hakira.ledger.trade.dto.portfolio.RebalanceResponse;
import com.hakira.ledger.trade.dto.portfolio.RiskLimitRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskLimitView;
import com.hakira.ledger.trade.dto.portfolio.Violation;
import com.hakira.ledger.trade.mapper.PortfolioMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * PHASE2-06 投资组合：成分目标权重、当前持仓对照、再平衡建议、风控限额。
 * <p>
 * 口径：权重用 0~1 小数；当前价优先取最新日线收盘价，其次 trade_position.last_price，再次 cost_price；
 * 总权益 = 账户现金（cash_total）+ 持仓市值。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class PortfolioService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final BigDecimal ZERO4 = new BigDecimal("0.0000");
    private static final int MAX_ITEMS = 200;

    private final PortfolioMapper portfolioMapper;

    public List<PortfolioSummary> list() {
        return portfolioMapper.listPortfolios();
    }

    @Transactional(rollbackFor = Exception.class)
    public PortfolioDetail create(PortfolioCreateRequest req) {
        if (req == null || req.getName() == null || req.getName().isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "组合名称不能为空");
        }
        String name = req.getName().trim();
        if (name.length() > 64) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "组合名称过长（最多 64 字符）");
        }
        String accountId = req.getAccountId() == null || req.getAccountId().isBlank() ? "SIM-001" : req.getAccountId().trim();
        if (portfolioMapper.selectAccount(accountId) == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + accountId);
        }
        if (portfolioMapper.countByName(accountId, name) > 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "同一账户下同名组合已存在: " + name);
        }
        RiskLimitView limit = normalizeLimit(req.getRiskLimit(), true);
        List<PortfolioItemRequest> items = req.getItems() == null ? new ArrayList<>() : req.getItems();
        validateItems(items, limit);
        String portfolioId = "PF-" + IdGeneratorUtil.getId();
        portfolioMapper.insertPortfolio(portfolioId, name, accountId, req.getDescription());
        replaceItems(portfolioId, items);
        portfolioMapper.upsertLimit(portfolioId, limit.getMaxSingleWeight(), limit.getMaxTotalPosition(),
                limit.getMaxOrderAmount(), limit.getDefaultStopLossPct(), limit.getDefaultTakeProfitPct());
        log.info("创建组合: portfolioId={}, accountId={}, items={}", portfolioId, accountId, items.size());
        return detail(portfolioId);
    }

    public PortfolioDetail detail(String portfolioId) {
        Map<String, Object> p = requirePortfolio(portfolioId);
        String accountId = str(p.get("accountId"));
        Map<String, Object> account = portfolioMapper.selectAccount(accountId);
        if (account == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + accountId);
        }
        RiskLimitView limit = getLimitInternal(portfolioId);
        List<Map<String, Object>> itemRows = portfolioMapper.listItems(portfolioId);
        Map<String, Map<String, Object>> positions = new LinkedHashMap<>();
        for (Map<String, Object> pos : portfolioMapper.listPositions(accountId)) {
            positions.put(str(pos.get("code")), pos);
        }
        Map<String, BigDecimal> priceCache = new HashMap<>();
        BigDecimal positionValue = ZERO;
        for (Map.Entry<String, Map<String, Object>> e : positions.entrySet()) {
            int qty = intOf(e.getValue().get("qtyTotal"));
            if (qty <= 0) {
                continue;
            }
            BigDecimal price = resolvePrice(e.getKey(), e.getValue(), priceCache);
            if (price != null) {
                positionValue = positionValue.add(money(price.multiply(BigDecimal.valueOf(qty))));
            }
        }
        BigDecimal cash = nz(decimalOrNull(account.get("cashTotal")));
        BigDecimal cashAvailable = nz(decimalOrNull(account.get("cashAvailable")));
        BigDecimal equity = cash.add(positionValue);
        List<PortfolioItemView> items = new ArrayList<>();
        Set<String> targetCodes = new LinkedHashSet<>();
        BigDecimal totalTarget = ZERO4;
        for (Map<String, Object> row : itemRows) {
            String code = str(row.get("code"));
            BigDecimal targetWeight = nz4(decimalOrNull(row.get("targetWeight")));
            BigDecimal stop = decimalOrNull(row.get("stopLossPct"));
            BigDecimal take = decimalOrNull(row.get("takeProfitPct"));
            BigDecimal effStop = stop != null ? stop : limit.getDefaultStopLossPct();
            BigDecimal effTake = take != null ? take : limit.getDefaultTakeProfitPct();
            items.add(buildView(code, targetWeight, effStop, effTake, positions.get(code), priceCache, equity));
            targetCodes.add(code);
            totalTarget = totalTarget.add(targetWeight);
        }
        List<PortfolioItemView> others = new ArrayList<>();
        for (Map.Entry<String, Map<String, Object>> e : positions.entrySet()) {
            if (targetCodes.contains(e.getKey()) || intOf(e.getValue().get("qtyTotal")) <= 0) {
                continue;
            }
            others.add(buildView(e.getKey(), null, limit.getDefaultStopLossPct(), limit.getDefaultTakeProfitPct(),
                    e.getValue(), priceCache, equity));
        }
        BigDecimal totalRatio = equity.signum() > 0
                ? positionValue.divide(equity, 4, RoundingMode.HALF_UP) : ZERO4;
        List<Violation> violations = new ArrayList<>();
        if (limit.getMaxTotalPosition() != null && totalRatio.compareTo(limit.getMaxTotalPosition()) > 0) {
            violations.add(violation("MAX_TOTAL_POSITION", "MEDIUM", null,
                    "总仓位 " + pct(totalRatio) + " 超过上限 " + pct(limit.getMaxTotalPosition()),
                    totalRatio, limit.getMaxTotalPosition()));
        }
        List<PortfolioItemView> all = new ArrayList<>(items);
        all.addAll(others);
        for (PortfolioItemView v : all) {
            if (v.getQuantity() == null || v.getQuantity() <= 0) {
                continue;
            }
            if (limit.getMaxSingleWeight() != null && v.getCurrentWeight() != null
                    && v.getCurrentWeight().compareTo(limit.getMaxSingleWeight()) > 0) {
                violations.add(violation("MAX_SINGLE_WEIGHT", "HIGH", v.getCode(),
                        v.getName() + "(" + v.getCode() + ") 权重 " + pct(v.getCurrentWeight())
                                + " 超过单标的上限 " + pct(limit.getMaxSingleWeight()),
                        v.getCurrentWeight(), limit.getMaxSingleWeight()));
            }
            if (Boolean.TRUE.equals(v.getStopLossTriggered())) {
                violations.add(violation("STOP_LOSS", "HIGH", v.getCode(),
                        v.getName() + "(" + v.getCode() + ") 浮动盈亏 " + pct(v.getPnlPct())
                                + " 触及止损阈值 " + pct(v.getStopLossPct()),
                        v.getPnlPct(), v.getStopLossPct()));
            }
            if (Boolean.TRUE.equals(v.getTakeProfitTriggered())) {
                violations.add(violation("TAKE_PROFIT", "LOW", v.getCode(),
                        v.getName() + "(" + v.getCode() + ") 浮动盈亏 " + pct(v.getPnlPct())
                                + " 达到止盈阈值 " + pct(v.getTakeProfitPct()),
                        v.getPnlPct(), v.getTakeProfitPct()));
            }
        }
        PortfolioDetail d = new PortfolioDetail();
        d.setPortfolioId(portfolioId);
        d.setName(str(p.get("name")));
        d.setAccountId(accountId);
        d.setStatus(str(p.get("status")));
        d.setDescription(str(p.get("description")));
        d.setCash(money(cash));
        d.setCashAvailable(money(cashAvailable));
        d.setPositionValue(money(positionValue));
        d.setEquity(money(equity));
        d.setTotalPositionRatio(totalRatio);
        d.setTotalTargetWeight(totalTarget);
        d.setItems(items);
        d.setOtherPositions(others.isEmpty() ? null : others);
        d.setRiskLimit(limit);
        d.setViolations(violations.isEmpty() ? null : violations);
        return d;
    }

    @Transactional(rollbackFor = Exception.class)
    public PortfolioDetail updateItems(String portfolioId, List<PortfolioItemRequest> items) {
        requirePortfolio(portfolioId);
        RiskLimitView limit = getLimitInternal(portfolioId);
        List<PortfolioItemRequest> list = items == null ? new ArrayList<>() : items;
        validateItems(list, limit);
        replaceItems(portfolioId, list);
        return detail(portfolioId);
    }

    public RiskLimitView getLimit(String portfolioId) {
        requirePortfolio(portfolioId);
        return getLimitInternal(portfolioId);
    }

    @Transactional(rollbackFor = Exception.class)
    public PortfolioDetail updateLimit(String portfolioId, RiskLimitRequest req) {
        requirePortfolio(portfolioId);
        RiskLimitView limit = normalizeLimit(req, false);
        List<Map<String, Object>> itemRows = portfolioMapper.listItems(portfolioId);
        BigDecimal sum = ZERO4;
        for (Map<String, Object> row : itemRows) {
            BigDecimal w = nz4(decimalOrNull(row.get("targetWeight")));
            if (limit.getMaxSingleWeight() != null && w.compareTo(limit.getMaxSingleWeight()) > 0) {
                throw new BizException(BizErrorCode.BIZ_ERROR,
                        "成分 " + row.get("code") + " 的目标权重 " + w + " 超过单标的上限 " + limit.getMaxSingleWeight());
            }
            sum = sum.add(w);
        }
        if (limit.getMaxTotalPosition() != null && sum.compareTo(limit.getMaxTotalPosition()) > 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR,
                    "成分目标权重合计 " + sum + " 超过总仓位上限 " + limit.getMaxTotalPosition());
        }
        portfolioMapper.upsertLimit(portfolioId, limit.getMaxSingleWeight(), limit.getMaxTotalPosition(),
                limit.getMaxOrderAmount(), limit.getDefaultStopLossPct(), limit.getDefaultTakeProfitPct());
        log.info("更新组合风控限额: portfolioId={}, maxSingle={}, maxTotal={}",
                portfolioId, limit.getMaxSingleWeight(), limit.getMaxTotalPosition());
        return detail(portfolioId);
    }

    /** 再平衡建议：目标数量 = floor(权益×目标权重/价格/每手) × 每手；差额为买卖建议（未计费用）。 */
    public RebalanceResponse rebalance(String portfolioId) {
        PortfolioDetail d = detail(portfolioId);
        BigDecimal equity = nz(d.getEquity());
        BigDecimal buyAmount = ZERO;
        BigDecimal sellAmount = ZERO;
        List<RebalanceResponse.Suggestion> suggestions = new ArrayList<>();
        for (PortfolioItemView item : d.getItems()) {
            BigDecimal price = item.getPrice();
            BigDecimal targetWeight = item.getTargetWeight();
            if (price == null || price.signum() <= 0 || targetWeight == null || targetWeight.signum() <= 0) {
                continue;
            }
            int lot = lotSize(item.getCode());
            int rawQty = equity.multiply(targetWeight).divide(price, 0, RoundingMode.DOWN).intValue();
            int targetQty = (rawQty / lot) * lot;
            int currentQty = item.getQuantity() == null ? 0 : item.getQuantity();
            int delta = targetQty - currentQty;
            if (delta == 0) {
                continue;
            }
            BigDecimal amount = money(price.multiply(BigDecimal.valueOf(Math.abs((long) delta))));
            RebalanceResponse.Suggestion s = new RebalanceResponse.Suggestion();
            s.setCode(item.getCode());
            s.setName(item.getName());
            s.setPrice(price);
            s.setCurrentQty(currentQty);
            s.setTargetWeight(targetWeight);
            s.setTargetQty(targetQty);
            s.setDeltaQty(delta);
            s.setSide(delta > 0 ? "BUY" : "SELL");
            s.setAmount(amount);
            if (delta > 0) {
                buyAmount = buyAmount.add(amount);
            } else {
                sellAmount = sellAmount.add(amount);
            }
            suggestions.add(s);
        }
        RebalanceResponse r = new RebalanceResponse();
        r.setPortfolioId(portfolioId);
        r.setEquity(money(equity));
        r.setCash(money(nz(d.getCash())));
        r.setTotalTargetWeight(d.getTotalTargetWeight());
        r.setBuyAmount(buyAmount);
        r.setSellAmount(sellAmount);
        r.setRemainingCash(money(nz(d.getCash()).subtract(buyAmount)));
        r.setSuggestions(suggestions);
        return r;
    }

    // ==================== 内部方法 ====================

    private Map<String, Object> requirePortfolio(String portfolioId) {
        if (portfolioId == null || portfolioId.isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "portfolioId 不能为空");
        }
        Map<String, Object> p = portfolioMapper.selectPortfolio(portfolioId.trim());
        if (p == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "组合不存在: " + portfolioId);
        }
        return p;
    }

    private RiskLimitView getLimitInternal(String portfolioId) {
        Map<String, Object> row = portfolioMapper.selectLimit(portfolioId);
        RiskLimitView v = new RiskLimitView();
        if (row == null) {
            v.setMaxSingleWeight(new BigDecimal("0.5000"));
            v.setMaxTotalPosition(new BigDecimal("1.0000"));
            return v;
        }
        v.setMaxSingleWeight(decimalOrNull(row.get("maxSingleWeight")));
        v.setMaxTotalPosition(decimalOrNull(row.get("maxTotalPosition")));
        v.setMaxOrderAmount(decimalOrNull(row.get("maxOrderAmount")));
        v.setDefaultStopLossPct(decimalOrNull(row.get("defaultStopLossPct")));
        v.setDefaultTakeProfitPct(decimalOrNull(row.get("defaultTakeProfitPct")));
        v.setUpdatedAt(str(row.get("updatedAt")));
        return v;
    }

    private RiskLimitView normalizeLimit(RiskLimitRequest req, boolean defaultsForBase) {
        RiskLimitRequest r = req == null ? new RiskLimitRequest() : req;
        BigDecimal maxSingle = r.getMaxSingleWeight();
        BigDecimal maxTotal = r.getMaxTotalPosition();
        if (maxSingle == null) {
            if (defaultsForBase) {
                maxSingle = new BigDecimal("0.5000");
            } else {
                throw new BizException(BizErrorCode.BIZ_ERROR, "maxSingleWeight 必填（0~1）");
            }
        }
        if (maxTotal == null) {
            if (defaultsForBase) {
                maxTotal = new BigDecimal("1.0000");
            } else {
                throw new BizException(BizErrorCode.BIZ_ERROR, "maxTotalPosition 必填（0~1）");
            }
        }
        if (maxSingle.signum() <= 0 || maxSingle.compareTo(BigDecimal.ONE) > 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "maxSingleWeight 必须在 (0,1] 之间");
        }
        if (maxTotal.signum() <= 0 || maxTotal.compareTo(BigDecimal.ONE) > 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "maxTotalPosition 必须在 (0,1] 之间");
        }
        if (maxSingle.compareTo(maxTotal) > 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "maxSingleWeight 不能大于 maxTotalPosition");
        }
        if (r.getMaxOrderAmount() != null && r.getMaxOrderAmount().signum() < 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "maxOrderAmount 不能为负");
        }
        if (r.getDefaultStopLossPct() != null
                && (r.getDefaultStopLossPct().signum() >= 0 || r.getDefaultStopLossPct().compareTo(BigDecimal.ONE.negate()) <= 0)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "defaultStopLossPct 须为 (-1,0) 之间的负值");
        }
        if (r.getDefaultTakeProfitPct() != null && r.getDefaultTakeProfitPct().signum() <= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "defaultTakeProfitPct 须为正数");
        }
        RiskLimitView v = new RiskLimitView();
        v.setMaxSingleWeight(maxSingle.setScale(4, RoundingMode.HALF_UP));
        v.setMaxTotalPosition(maxTotal.setScale(4, RoundingMode.HALF_UP));
        v.setMaxOrderAmount(r.getMaxOrderAmount() == null ? null : r.getMaxOrderAmount().setScale(2, RoundingMode.HALF_UP));
        v.setDefaultStopLossPct(r.getDefaultStopLossPct() == null ? null : r.getDefaultStopLossPct().setScale(4, RoundingMode.HALF_UP));
        v.setDefaultTakeProfitPct(r.getDefaultTakeProfitPct() == null ? null : r.getDefaultTakeProfitPct().setScale(4, RoundingMode.HALF_UP));
        return v;
    }

    private void validateItems(List<PortfolioItemRequest> items, RiskLimitView limit) {
        if (items.size() > MAX_ITEMS) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "成分数量过多（最多 " + MAX_ITEMS + " 个）");
        }
        Set<String> seen = new LinkedHashSet<>();
        BigDecimal sum = ZERO4;
        for (PortfolioItemRequest it : items) {
            if (it == null || it.getCode() == null || it.getCode().isBlank()) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "成分代码不能为空");
            }
            String code = it.getCode().trim();
            if (!seen.add(code)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "成分代码重复: " + code);
            }
            if (!codeExists(code)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "标的不存在: " + code);
            }
            BigDecimal w = it.getTargetWeight();
            if (w == null) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "目标权重不能为空: " + code);
            }
            if (w.signum() < 0 || w.compareTo(BigDecimal.ONE) > 0) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "目标权重必须在 0~1 之间: " + code);
            }
            if (limit.getMaxSingleWeight() != null && w.compareTo(limit.getMaxSingleWeight()) > 0) {
                throw new BizException(BizErrorCode.BIZ_ERROR,
                        "成分 " + code + " 目标权重 " + w + " 超过单标的上限 " + limit.getMaxSingleWeight());
            }
            BigDecimal stop = it.getStopLossPct();
            if (stop != null && (stop.signum() >= 0 || stop.compareTo(BigDecimal.ONE.negate()) <= 0)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "止损阈值须为 (-1,0) 之间的负值: " + code);
            }
            BigDecimal take = it.getTakeProfitPct();
            if (take != null && take.signum() <= 0) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "止盈阈值须为正数: " + code);
            }
            sum = sum.add(w);
        }
        if (sum.compareTo(BigDecimal.ONE) > 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "目标权重合计 " + sum + " 超过 1");
        }
        if (limit.getMaxTotalPosition() != null && sum.compareTo(limit.getMaxTotalPosition()) > 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR,
                    "目标权重合计 " + sum + " 超过总仓位上限 " + limit.getMaxTotalPosition());
        }
    }

    private void replaceItems(String portfolioId, List<PortfolioItemRequest> items) {
        portfolioMapper.deleteItems(portfolioId);
        for (PortfolioItemRequest it : items) {
            portfolioMapper.insertItem(portfolioId, it.getCode().trim(), nz4(it.getTargetWeight()),
                    it.getStopLossPct(), it.getTakeProfitPct());
        }
    }

    private boolean codeExists(String code) {
        return portfolioMapper.marketName(code) != null || portfolioMapper.tradeName(code) != null;
    }

    private int lotSize(String code) {
        Integer lot = portfolioMapper.marketLotSize(code);
        if (lot == null) {
            lot = portfolioMapper.tradeLotSize(code);
        }
        return lot == null || lot <= 0 ? 100 : lot;
    }

    private BigDecimal resolvePrice(String code, Map<String, Object> pos, Map<String, BigDecimal> cache) {
        if (cache.containsKey(code)) {
            return cache.get(code);
        }
        BigDecimal price = portfolioMapper.latestPrice(code);
        if (price == null && pos != null) {
            price = decimalOrNull(pos.get("lastPrice"));
        }
        if (price == null && pos != null) {
            price = decimalOrNull(pos.get("costPrice"));
        }
        cache.put(code, price);
        return price;
    }

    private String resolveName(String code) {
        String n = portfolioMapper.marketName(code);
        if (n == null || n.isBlank()) {
            n = portfolioMapper.tradeName(code);
        }
        return n == null || n.isBlank() ? code : n;
    }

    private PortfolioItemView buildView(String code, BigDecimal targetWeight, BigDecimal effStop, BigDecimal effTake,
                                        Map<String, Object> pos, Map<String, BigDecimal> priceCache, BigDecimal equity) {
        PortfolioItemView v = new PortfolioItemView();
        v.setCode(code);
        v.setName(resolveName(code));
        v.setTargetWeight(targetWeight);
        int qty = pos == null ? 0 : intOf(pos.get("qtyTotal"));
        v.setQuantity(qty);
        v.setQtyAvailable(pos == null ? 0 : intOf(pos.get("qtyAvailable")));
        BigDecimal costPrice = pos == null ? null : decimalOrNull(pos.get("costPrice"));
        v.setCostPrice(costPrice);
        BigDecimal price = resolvePrice(code, pos, priceCache);
        v.setPrice(price);
        BigDecimal value = (price != null && qty > 0) ? money(price.multiply(BigDecimal.valueOf(qty))) : ZERO;
        v.setMarketValue(value);
        v.setCurrentWeight(equity.signum() > 0 ? value.divide(equity, 4, RoundingMode.HALF_UP) : ZERO4);
        BigDecimal pnlPct = null;
        if (qty > 0 && price != null && costPrice != null && costPrice.signum() > 0) {
            pnlPct = price.subtract(costPrice).divide(costPrice, 4, RoundingMode.HALF_UP);
        }
        v.setPnlPct(pnlPct);
        v.setStopLossPct(effStop);
        v.setTakeProfitPct(effTake);
        v.setStopLossTriggered(pnlPct != null && effStop != null && pnlPct.compareTo(effStop) <= 0);
        v.setTakeProfitTriggered(pnlPct != null && effTake != null && pnlPct.compareTo(effTake) >= 0);
        return v;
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

    private static BigDecimal nz4(BigDecimal v) {
        return v == null ? ZERO4 : v.setScale(4, RoundingMode.HALF_UP);
    }

    private static BigDecimal decimalOrNull(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof BigDecimal bd) {
            return bd;
        }
        try {
            return new BigDecimal(String.valueOf(o));
        } catch (Exception e) {
            return null;
        }
    }

    private static int intOf(Object o) {
        if (o == null) {
            return 0;
        }
        if (o instanceof Number n) {
            return n.intValue();
        }
        try {
            return Integer.parseInt(String.valueOf(o));
        } catch (Exception e) {
            return 0;
        }
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
