package com.hakira.ledger.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.mapper.TradeEventMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 交易记账服务：ORDER_FILLED → 凭证（借 1101 / 贷 1002 / 费用进 6111）
 * <p>
 * 口径：
 * 1. 1101 只记成交金额（不含费用）；
 * 2. 交易费用（佣金/印花税/过户费）借 6111 投资收益；
 * 3. 成本按移动加权平均结转；
 * 4. fill_id 幂等，重复投递返回原凭证。
 *
 * @author hakiraKafka
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TradeBookingService {

    private static final DateTimeFormatter PERIOD_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter VOUCHER_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    private final TradeMapper tradeMapper;
    private final TradeEventMapper tradeEventMapper;
    private final ObjectMapper objectMapper;
    private final PortfolioRiskService portfolioRiskService;

    /** 受理成交（legacy 两参入口，PHASE2-04）：trade_time 沿用 tradeDate 15:00。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> book(FillEventRequest req, String operator) {
        return book(req, operator, null);
    }

    /**
     * 受理成交（PHASE2-04 事件化）：同库事务写成交/持仓/现金 + trade_event_outbox。
     * 凭证由 entry 消费 ORDER_FILLED 事件异步生成；本方法不再直接写 journal_entry。
     * PHASE3-01：允许调用方传 tradeTime（委托链成交 = 执行日 09:30）；为空时沿用 tradeDate 15:00 兼容旧调用。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> book(FillEventRequest req, String operator, LocalDateTime tradeTime) {
        if (req.getFillId() == null || req.getFillId().isBlank()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "fillId 不能为空");
        }
        // 幂等：已生成凭证 → 返回原凭证；已受理但尚未记账 → 返回重复受理（voucherNo 为空）
        Map<String, Object> link = tradeMapper.selectLink(req.getFillId());
        if (link != null) {
            return result(req.getFillId(), (String) link.get("entryId"),
                    (String) link.get("voucherNo"), true);
        }
        if (tradeMapper.countFill(req.getFillId()) > 0) {
            return result(req.getFillId(), null, null, true);
        }
        if (req.getQty() == null || req.getQty() <= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "数量必须为正");
        }
        if (!"BUY".equals(req.getSide()) && !"SELL".equals(req.getSide())) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "方向必须是 BUY/SELL");
        }

        String accountId = req.getAccountId() == null || req.getAccountId().isBlank() ? "SIM-001" : req.getAccountId();
        LocalDate tradeDate = LocalDate.parse(req.getTradeDate());
        checkPeriod(tradeDate);
        LocalDateTime effectiveTradeTime = tradeTime != null ? tradeTime : tradeDate.atTime(15, 0);

        BigDecimal amount = req.getAmount() != null ? req.getAmount()
                : req.getPrice().multiply(BigDecimal.valueOf(req.getQty()));
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal commission = nz(req.getCommission());
        BigDecimal stampDuty = nz(req.getStampDuty());
        BigDecimal transferFee = nz(req.getTransferFee());
        BigDecimal fees = commission.add(stampDuty).add(transferFee);

        Map<String, Object> account = tradeMapper.selectAccount(accountId);
        if (account == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + accountId);
        }
        BigDecimal cash = decimal(account.get("cash_total"));

        Map<String, Object> position = tradeMapper.selectPosition(accountId, req.getCode());
        int posQty = position == null ? 0 : ((Number) position.get("qty_total")).intValue();
        // PHASE2-12：T+1 可卖数量（买入当日不增加，日终 unlock 后 = qty_total）
        int posAvail = position == null ? 0 : ((Number) position.get("qty_available")).intValue();
        BigDecimal posCost = position == null ? ZERO : decimal(position.get("cost_amount"));

        int newQty;
        int newAvail;
        BigDecimal newCost;
        BigDecimal newCash;
        BigDecimal costBasis = null;
        String code = req.getCode();
        String label = code + " " + req.getQty() + "股 @" + req.getPrice();

        if ("BUY".equals(req.getSide())) {
            newQty = posQty + req.getQty();
            newAvail = posAvail;  // T+1：当日买入不增加可卖
            newCost = posCost.add(amount);
            newCash = cash.subtract(amount).subtract(fees);
        } else {
            if (posAvail < req.getQty()) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "可用数量不足（T+1）: 可卖 " + posAvail + ", 卖出 " + req.getQty());
            }
            costBasis = posCost.multiply(BigDecimal.valueOf(req.getQty()))
                    .divide(BigDecimal.valueOf(posQty), 2, RoundingMode.HALF_UP);
            newQty = posQty - req.getQty();
            newAvail = posAvail - req.getQty();
            newCost = posCost.subtract(costBasis);
            newCash = cash.add(amount).subtract(fees);
        }

        tradeMapper.insertOrder(req.getOrderId(), accountId, code, req.getSide(), req.getQty(), tradeDate);
        tradeMapper.insertFill(req.getFillId(), req.getOrderId(), accountId, code, req.getSide(),
                req.getPrice(), req.getQty(), amount, costBasis, commission, stampDuty, transferFee,
                tradeDate, effectiveTradeTime);

        BigDecimal costPrice = newQty == 0 ? ZERO.setScale(6)
                : newCost.divide(BigDecimal.valueOf(newQty), 6, RoundingMode.HALF_UP);
        if (position == null) {
            tradeMapper.insertPosition(accountId, code, newQty, newCost, costPrice);
        } else {
            tradeMapper.updatePosition(accountId, code, newQty, newAvail, newCost, costPrice);
        }
        tradeMapper.updateAccount(accountId, newCash);

        // 同库事务写事件发件箱：后续由 relay 投递 Kafka，entry 消费记账（幂等键 fillId）
        String eventId = "EVT-" + IdGeneratorUtil.getId();
        String description = ("BUY".equals(req.getSide()) ? "买入 " : "卖出 ") + label
                + "，成交号 " + req.getFillId();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("fillId", req.getFillId());
        data.put("orderId", req.getOrderId());
        data.put("accountId", accountId);
        data.put("code", code);
        data.put("side", req.getSide());
        data.put("price", req.getPrice());
        data.put("qty", req.getQty());
        data.put("amount", amount);
        data.put("commission", commission);
        data.put("stampDuty", stampDuty);
        data.put("transferFee", transferFee);
        data.put("fees", fees);
        data.put("costBasis", costBasis);
        data.put("tradeDate", tradeDate.toString());
        data.put("operator", operator == null ? "system" : operator);
        data.put("description", description);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("type", "ORDER_FILLED");
        envelope.put("source", "trade-service");
        String occurredAt = OffsetDateTime.now().toString();
        envelope.put("occurredAt", occurredAt);
        envelope.put("publishedAt", occurredAt);
        envelope.put("schemaVersion", "1.0");
        envelope.put("data", data);
        try {
            tradeEventMapper.insertEvent(eventId, "ORDER_FILLED", objectMapper.writeValueAsString(envelope));
        } catch (Exception e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "事件写入失败: " + e.getMessage());
        }

        // PHASE2-06：成交后触发组合风控评估（限额/止损/止盈 → risk_alert）；失败不影响成交受理
        try {
            int alerts = portfolioRiskService.onFill(accountId);
            if (alerts > 0) {
                log.info("成交后风控生成告警 {} 条: fillId={}", alerts, req.getFillId());
            }
        } catch (Exception e) {
            log.warn("成交后风控评估失败（不影响受理）: fillId={}, error={}", req.getFillId(), e.getMessage());
        }

        log.info("交易受理（待记账）: fillId={}, side={}, code={}, qty={}, eventId={}",
                req.getFillId(), req.getSide(), code, req.getQty(), eventId);
        return result(req.getFillId(), null, null, false);
    }

    public List<Map<String, Object>> positions() {
        return tradeMapper.listPositions();
    }

    public List<Map<String, Object>> positions(String accountId) {
        if (accountId == null || accountId.isBlank()) {
            return tradeMapper.listPositions();
        }
        return tradeMapper.listPositionsByAccount(accountId.trim());
    }

    public Map<String, Object> positionsPage(String accountId, Integer page, Integer size) {
        if (accountId == null || accountId.isBlank()) throw new BizException(BizErrorCode.BIZ_ERROR, "accountId 必填");
        if (!accountId.matches("[A-Za-z0-9_-]{1,32}")) throw new BizException(BizErrorCode.BIZ_ERROR, "accountId 非法");
        int p = page == null || page < 1 ? 1 : page;
        int sz = size == null ? 20 : Math.max(1, Math.min(100, size));
        long total = tradeMapper.countActivePositions(accountId.trim());
        List<Map<String,Object>> rows = tradeMapper.listActivePositionsPage(accountId.trim(), sz, (p-1)*sz);
        Map<String,Object> out = new LinkedHashMap<>(); out.put("items", rows); out.put("page", p); out.put("size", sz); out.put("total", total); out.put("totalPages", (total + sz - 1) / sz); return out;
    }

    /** 账户总览：现金 + 持仓市值 = 总权益 */
    public Map<String, Object> accountSummary(String accountId) {
        Map<String, Object> account = tradeMapper.selectAccountSummary(accountId);
        if (account == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + accountId);
        }
        List<Map<String, Object>> positions = tradeMapper.listPositionsByAccount(accountId);
        BigDecimal marketValue = ZERO;
        BigDecimal positionCost = ZERO;
        BigDecimal unrealized = ZERO;
        for (Map<String, Object> p : positions) {
            marketValue = marketValue.add(decimal(p.get("marketValue")));
            positionCost = positionCost.add(decimal(p.get("costAmount")));
            unrealized = unrealized.add(decimal(p.get("unrealizedPnl")));
        }
        BigDecimal cash = decimal(account.get("cashTotal"));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountId", accountId);
        result.put("initialCash", decimal(account.get("initialCash")));
        result.put("cash", cash);
        result.put("cashAvailable", decimal(account.get("cashAvailable")));
        result.put("positionCost", positionCost);
        result.put("marketValue", marketValue);
        result.put("unrealizedPnl", unrealized);
        result.put("totalEquity", cash.add(marketValue));
        result.put("positionCount", positions.size());
        return result;
    }

    /** 对账明细：按标的对比持仓成本与 1101 账簿余额 */
    public Map<String, Object> reconcileDetail(String accountId) {
        Map<String, Object> summary = reconcile(accountId);
        Map<String, BigDecimal> ledgerByCode = new LinkedHashMap<>();
        for (Map<String, Object> row : tradeMapper.ledgerCostByCodeByAccount(accountId)) {
            ledgerByCode.put(String.valueOf(row.get("code")), decimal(row.get("ledgerCost")));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean allMatch = true;
        for (Map<String, Object> p : tradeMapper.listPositionsByAccount(accountId)) {
            String code = String.valueOf(p.get("code"));
            BigDecimal positionCost = decimal(p.get("costAmount"));
            BigDecimal ledgerCost = ledgerByCode.getOrDefault(code, ZERO);
            BigDecimal diff = positionCost.subtract(ledgerCost);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("code", code);
            row.put("name", p.get("name"));
            row.put("quantity", p.get("quantity"));
            row.put("positionCost", positionCost);
            row.put("ledgerCost", ledgerCost);
            row.put("diff", diff);
            row.put("matched", diff.signum() == 0);
            allMatch = allMatch && diff.signum() == 0;
            rows.add(row);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountId", accountId);
        result.put("cashAccount", summary.get("cashAccount"));
        result.put("cashLedger", summary.get("cashLedger"));
        result.put("diffCash", summary.get("diffCash"));
        result.put("realizedPnl", summary.get("realizedPnl"));
        result.put("pnlLedger", summary.get("pnlLedger"));
        result.put("diffPnl", summary.get("diffPnl"));
        result.put("rows", rows);
        result.put("allMatched", allMatch);
        return result;
    }

    public List<Map<String, Object>> instruments() {
        return tradeMapper.listInstruments();
    }

    public List<Map<String, Object>> accounts() {
        return tradeMapper.listAccounts();
    }

    /** 成交流水（分页） */
    public com.hakira.common.pojo.common.PageResult<Map<String, Object>> fills(
            String code, String side, String fromDate, String toDate, int page, int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        int offset = (p - 1) * s;
        long total = tradeMapper.countFills(code, side, fromDate, toDate);
        List<Map<String, Object>> items = total == 0
                ? List.of()
                : tradeMapper.pageFills(code, side, fromDate, toDate, offset, s);
        return com.hakira.common.pojo.common.PageResult.of(items, total, p, s);
    }

    /** 委托流水（分页） */
    public com.hakira.common.pojo.common.PageResult<Map<String, Object>> orders(int page, int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        int offset = (p - 1) * s;
        long total = tradeMapper.countOrders();
        List<Map<String, Object>> items = total == 0 ? List.of() : tradeMapper.pageOrders(offset, s);
        return com.hakira.common.pojo.common.PageResult.of(items, total, p, s);
    }

    /** 已实现盈亏日序列（含费用） */
    public List<Map<String, Object>> pnlDaily(String fromDate, String toDate) {
        return pnlDaily(fromDate, toDate, null);
    }

    public List<Map<String, Object>> pnlDaily(String fromDate, String toDate, String accountId) {
        List<Map<String, Object>> rows = tradeMapper.pnlDaily(fromDate, toDate, accountId);
        for (Map<String, Object> row : rows) {
            BigDecimal realized = new BigDecimal(String.valueOf(row.get("realizedGross")));
            BigDecimal fees = new BigDecimal(String.valueOf(row.get("fees")));
            row.put("netPnl", realized.subtract(fees));
        }
        return rows;
    }

    /** 账户已实现盈亏汇总：直接聚合 pnlDaily 的 netPnl/fees/realizedGross；空区间返回 0，不改用其它口径。 */
    public Map<String, Object> pnlSummary(String fromDate, String toDate, String accountId) {
        List<Map<String, Object>> rows = pnlDaily(fromDate, toDate, accountId);
        BigDecimal net = BigDecimal.ZERO, fees = BigDecimal.ZERO, gross = BigDecimal.ZERO;
        String actualFrom = null, actualTo = null;
        for (Map<String, Object> row : rows) {
            BigDecimal rn = decOrZero(row.get("netPnl"));
            BigDecimal rf = decOrZero(row.get("fees"));
            BigDecimal rg = decOrZero(row.get("realizedGross"));
            net = net.add(rn); fees = fees.add(rf); gross = gross.add(rg);
            String d = row.get("tradeDate") == null ? null : String.valueOf(row.get("tradeDate"));
            if (d != null && !d.isBlank()) {
                if (actualFrom == null || d.compareTo(actualFrom) < 0) actualFrom = d;
                if (actualTo == null || d.compareTo(actualTo) > 0) actualTo = d;
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", accountId); out.put("fromDate", fromDate); out.put("toDate", toDate);
        out.put("days", rows.size()); out.put("actualFromDate", actualFrom); out.put("actualToDate", actualTo);
        out.put("cumulativeNetPnl", net.setScale(2, RoundingMode.HALF_UP));
        out.put("cumulativeFees", fees.setScale(2, RoundingMode.HALF_UP));
        out.put("realizedGross", gross.setScale(2, RoundingMode.HALF_UP));
        return out;
    }

    private BigDecimal decOrZero(Object v) {
        if (v == null) return BigDecimal.ZERO;
        return v instanceof BigDecimal b ? b : new BigDecimal(String.valueOf(v));
    }

    public Map<String, Object> reconcile(String accountId) {
        LocalDate from = LocalDate.of(2000, 1, 1);
        LocalDate to = LocalDate.of(2100, 1, 1);
        Map<String, Object> account = tradeMapper.selectAccount(accountId);
        if (account == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + accountId);
        }
        BigDecimal cashAccount = decimal(account.get("cash_total"));
        BigDecimal cashLedger = tradeMapper.subjectBalanceByAccount("1002", accountId, from, to);
        BigDecimal costLedger = tradeMapper.subjectBalanceByAccount("1101", accountId, from, to);
        BigDecimal pnlLedger = tradeMapper.subjectBalanceByAccount("6111", accountId, from, to).negate();
        BigDecimal posCost = tradeMapper.totalPositionCostByAccount(accountId);
        BigDecimal realized = tradeMapper.realizedGrossByAccount(accountId).subtract(tradeMapper.totalFeeByAccount(accountId));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("accountId", accountId);
        result.put("cashAccount", cashAccount);
        result.put("cashLedger", cashLedger);
        result.put("diffCash", cashAccount.subtract(cashLedger));
        result.put("positionCost", posCost);
        result.put("costLedger", costLedger);
        result.put("diffCost", posCost.subtract(costLedger));
        result.put("realizedPnl", realized);
        result.put("pnlLedger", pnlLedger);
        result.put("diffPnl", realized.subtract(pnlLedger));
        result.put("positions", tradeMapper.listPositionsByAccount(accountId));
        return result;
    }

    /**
     * T+1 日终解锁：把 qty_available 置为 qty_total（可选按账户）。幂等，不产生凭证。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> unlock(String tradeDateStr, String accountId) {
        LocalDate tradeDate;
        try {
            tradeDate = tradeDateStr == null || tradeDateStr.isBlank()
                    ? LocalDate.now() : LocalDate.parse(tradeDateStr.trim());
        } catch (Exception e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 格式应为 yyyy-MM-dd");
        }
        String acc = accountId == null || accountId.isBlank() ? null : accountId.trim();
        int rows = tradeMapper.unlockPositions(acc);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tradeDate", tradeDate.toString());
        result.put("accountId", acc == null ? "*" : acc);
        result.put("unlockedRows", rows);
        log.info("T+1 日终解锁: tradeDate={}, accountId={}, rows={}", tradeDate, acc, rows);
        return result;
    }

    /** 每交易日 15:05（Asia/Shanghai）自动解锁当日买入（幂等）。 */
    @org.springframework.scheduling.annotation.Scheduled(cron = "0 5 15 * * MON-FRI", zone = "Asia/Shanghai")
    public void autoUnlock() {
        try {
            int rows = tradeMapper.unlockPositions(null);
            if (rows > 0) {
                log.info("T+1 自动解锁: rows={}", rows);
            }
        } catch (Exception e) {
            log.warn("T+1 自动解锁失败: {}", e.getMessage());
        }
    }

    private void checkPeriod(LocalDate date) {
        String period = date.format(PERIOD_FORMATTER);
        String status = tradeMapper.selectPeriodStatus(period);
        if (status == null) {
            tradeMapper.insertPeriodOpen(period);
        } else if ("CLOSED".equals(status)) {
            throw new BizException(BizErrorCode.PERIOD_CLOSED, period);
        }
    }

    private String nextVoucherNo(LocalDate date) {
        String dateStr = date.format(VOUCHER_DATE_FORMATTER);
        tradeMapper.nextVoucherSeq(dateStr);
        int seq = tradeMapper.lastInsertId();
        return String.format("PZ-%s-%03d", dateStr, seq);
    }

    private Map<String, Object> result(String fillId, String entryId, String voucherNo, boolean duplicate) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("fillId", fillId);
        map.put("entryId", entryId);
        map.put("voucherNo", voucherNo);
        map.put("duplicate", duplicate);
        map.put("status", duplicate ? (voucherNo != null ? "BOOKED" : "ACCEPTED") : "ACCEPTED");
        return map;
    }

    private BigDecimal nz(BigDecimal value) {
        return value == null ? ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal decimal(Object value) {
        return value == null ? ZERO : new BigDecimal(value.toString()).setScale(2, RoundingMode.HALF_UP);
    }


}
