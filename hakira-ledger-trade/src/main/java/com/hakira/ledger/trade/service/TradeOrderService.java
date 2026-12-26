package com.hakira.ledger.trade.service;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.pojo.common.PageResult;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.trade.dto.FillEventRequest;
import com.hakira.ledger.trade.dto.order.OrderCreateRequest;
import com.hakira.ledger.trade.dto.order.OrderAmendRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckRequest;
import com.hakira.ledger.trade.dto.portfolio.RiskCheckResponse;
import com.hakira.ledger.trade.dto.portfolio.Violation;
import com.hakira.ledger.trade.mapper.PortfolioMapper;
import com.hakira.ledger.trade.mapper.DecisionLinkMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
import com.hakira.ledger.trade.mapper.TradeOrderMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE2-10 委托管理：下单（可选风控试算）/ 撤单 / 查询 / 按日撮合执行。
 * <p>
 * 成交仍走 {@link TradeBookingService#book}（成交 → outbox → Kafka → entry 凭证）；
 * 本服务只维护委托状态机：NEW → FILLED / CANCELLED / REJECTED / EXPIRED。
 * 撮合口径：市价单按执行日开盘价；限价买 low≤限价（成交价=min(开盘,限价)）、
 * 限价卖 high≥限价（成交价=max(开盘,限价)）；无行情/涨跌停不成交；DAY 当日未成交→EXPIRED。
 * PHASE3-01（NEXT_OPEN）：signalDate=T → 后端按 market_calendar 计算下一交易日为执行日；只许 tif=DAY、
 * 必须 portfolioId 且归属 account、创建/改单/执行三处风控；execute 只在 trade_date=执行日 当日撮合，
 * 当日末剩余（含部分成交剩余）→ EXPIRED；同日额度按 trade_fill 当日累计扣减（重复 execute 幂等）。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TradeOrderService {

    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final String NEXT_OPEN_EXPIRED_REASON = "NEXT_OPEN 当日未成交（剩余未成交）";

    private final TradeOrderMapper orderMapper;
    private final TradeMapper tradeMapper;
    private final TradeBookingService tradeBookingService;
    private final PortfolioRiskService portfolioRiskService;
    private final TradeOpsService tradeOpsService;
    private final PortfolioMapper portfolioMapper;
    private final DecisionLinkMapper decisionLinkMapper;

    public PageResult<Map<String, Object>> list(String accountId, String status, String code, String side,
                                                String source, String fromDate, String toDate,
                                                int page, int size) {
        return list(accountId, status, code, side, source, null, fromDate, toDate, page, size);
    }

    public PageResult<Map<String, Object>> list(String accountId, String status, String code, String side,
                                                String source, String decisionId, String fromDate, String toDate,
                                                int page, int size) {
        int p = Math.max(page, 1);
        int s = Math.min(Math.max(size, 1), 200);
        String acc = trim(accountId);
        String st = upperOrNull(status);
        String cd = trim(code);
        String sd = upperOrNull(side);
        String src = upperOrNull(source);
        String did = trim(decisionId);
        String from = trim(fromDate);
        String to = trim(toDate);
        long total = orderMapper.countOrders(acc, st, cd, sd, src, did, from, to);
        List<Map<String, Object>> items = total == 0 ? List.of()
                : orderMapper.pageOrders(acc, st, cd, sd, src, did, from, to, (p - 1) * s, s);
        return PageResult.of(items, total, p, s);
    }

    /** 下单：校验 → 可选委托前风控试算 → 写 NEW 委托（后续由 /execute 撮合）。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> create(OrderCreateRequest req, String operator) {
        if (req == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "委托请求不能为空");
        }
        String accountId = trim(req.getAccountId());
        if (accountId == null) {
            accountId = "SIM-001";
        }
        if (tradeMapper.selectAccount(accountId) == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "账户不存在: " + accountId);
        }
        String code = trim(req.getCode());
        if (code == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "code 不能为空");
        }
        Map<String, Object> inst = orderMapper.selectInstrument(code);
        if (inst == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "标的不存在: " + code);
        }
        if (inst.get("tradable") != null && ((Number) inst.get("tradable")).intValue() != 1) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "标的不可交易: " + code);
        }
        String side = upper(req.getSide());
        if (!"BUY".equals(side) && !"SELL".equals(side)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "方向必须是 BUY/SELL");
        }
        if (req.getQty() == null || req.getQty() <= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "数量必须为正");
        }
        String decisionId = trim(req.getDecisionId());
        if (decisionId != null && decisionId.length() > 40) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "decisionId 不能超过 40 字");
        }
        int lot = number(inst.get("lotSize"), 100);
        if (req.getQty() % lot != 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "数量必须是 " + lot + " 的整数倍");
        }
        String orderType = req.getOrderType() == null || req.getOrderType().isBlank() ? "MARKET" : req.getOrderType().trim().toUpperCase();
        if (!"MARKET".equals(orderType) && !"LIMIT".equals(orderType)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "orderType 只支持 MARKET/LIMIT");
        }
        BigDecimal price = null;
        if ("LIMIT".equals(orderType)) {
            price = req.getPrice();
            if (price == null || price.signum() <= 0) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "限价单必须提供正数 price");
            }
            price = price.setScale(4, RoundingMode.HALF_UP);
        }
        String executionPolicy = upperOrNull(req.getExecutionPolicy());
        if (executionPolicy != null && !"NEXT_OPEN".equals(executionPolicy)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "executionPolicy 只支持 NEXT_OPEN");
        }
        boolean nextOpen = "NEXT_OPEN".equals(executionPolicy);
        String tif;
        LocalDate tradeDate;
        LocalDate signalDate = null;
        String portfolioId = trim(req.getPortfolioId());
        if (nextOpen) {
            String signalDateText = trim(req.getSignalDate());
            if (signalDateText == null) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "executionPolicy=NEXT_OPEN 时 signalDate 必填");
            }
            try {
                signalDate = LocalDate.parse(signalDateText);
            } catch (DateTimeParseException e) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "signalDate 格式应为 yyyy-MM-dd");
            }
            Integer signalOpen = orderMapper.selectCalendarIsOpen(signalDate);
            if (signalOpen == null || signalOpen != 1) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "signalDate 不是交易日: " + signalDate);
            }
            LocalDate nextDate = orderMapper.selectNextTradingDate(signalDate);
            if (nextDate == null) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "signalDate 之后没有下一交易日");
            }
            String tradeDateText = trim(req.getTradeDate());
            if (tradeDateText != null) {
                LocalDate requested;
                try {
                    requested = LocalDate.parse(tradeDateText);
                } catch (DateTimeParseException e) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 格式应为 yyyy-MM-dd");
                }
                if (!nextDate.equals(requested)) {
                    throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 必须等于信号日下一交易日: " + nextDate);
                }
            }
            tradeDate = nextDate;
            tif = req.getTif() == null || req.getTif().isBlank() ? "DAY" : req.getTif().trim().toUpperCase();
            if (!"DAY".equals(tif)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "executionPolicy=NEXT_OPEN 仅支持 tif=DAY");
            }
            if (portfolioId == null) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "executionPolicy=NEXT_OPEN 必须提供 portfolioId");
            }
            assertPortfolioBelongsTo(portfolioId, accountId);
        } else {
            if (trim(req.getSignalDate()) != null) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "signalDate 只能用于 executionPolicy=NEXT_OPEN");
            }
            tif = req.getTif() == null || req.getTif().isBlank() ? "GTC" : req.getTif().trim().toUpperCase();
            if (!"GTC".equals(tif) && !"DAY".equals(tif)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "tif 只支持 GTC/DAY");
            }
            try {
                tradeDate = trim(req.getTradeDate()) == null ? LocalDate.now() : LocalDate.parse(req.getTradeDate().trim());
            } catch (DateTimeParseException e) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 格式应为 yyyy-MM-dd");
            }
            Integer calOpen = orderMapper.selectCalendarIsOpen(tradeDate);
            if (calOpen == null || calOpen == 0) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "非交易日（或不在交易日历内）: " + tradeDate);
            }
        }
        if (decisionId != null) {
            if (!nextOpen) throw new BizException(BizErrorCode.BIZ_ERROR, "关联决策的委托必须使用 executionPolicy=NEXT_OPEN");
            validateDecisionLink(decisionId, accountId, code, side, req.getQty(), executionPolicy, signalDate, null);
        }
        if (portfolioId != null) {
            RiskCheckRequest checkReq = new RiskCheckRequest();
            checkReq.setCode(code);
            checkReq.setSide(side);
            checkReq.setQty(req.getQty());
            checkReq.setPrice(price);
            RiskCheckResponse check = portfolioRiskService.check(portfolioId, checkReq);
            if (!Boolean.TRUE.equals(check.getAllowed())) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "风控试算未通过: " + violations(check.getViolations()));
            }
        }
        String strategy = trim(req.getStrategy());
        String source = strategy == null ? "MANUAL" : "STRATEGY";
        String orderId = "ORD-" + IdGeneratorUtil.getId();
        String op = operator == null ? "system" : operator;
        if (decisionId == null) {
            orderMapper.insertNewOrder(orderId, accountId, code, side, orderType, price, req.getQty(), tradeDate, source,
                    strategy, tif, portfolioId, op, executionPolicy, signalDate);
        } else {
            orderMapper.insertNewOrderWithDecision(orderId, accountId, code, side, orderType, price, req.getQty(), tradeDate, source,
                    strategy, tif, portfolioId, op, executionPolicy, signalDate, decisionId);
        }
        log.info("委托已创建: orderId={}, {} {} {} {} {} policy={} signalDate={} decisionId={}",
                orderId, side, code, req.getQty(), orderType, tradeDate, executionPolicy, signalDate, decisionId);
        String opsDetail = side + " " + code + " qty=" + req.getQty() + " type=" + orderType + " price=" + price
                + " tif=" + tif + " strategy=" + strategy + " portfolio=" + portfolioId
                + " executionPolicy=" + executionPolicy + " signalDate=" + signalDate
                + (decisionId == null ? "" : " decisionId=" + decisionId);
        tradeOpsService.log(op, "ORDER_CREATED", "TRADE_ORDER", orderId, opsDetail);
        if (decisionId != null) {
            tradeMapper.insertAudit("DECISION_ORDER_BOUND", op, "TRADE_ORDER", orderId,
                    "decisionId=" + decisionId + " accountId=" + accountId + " code=" + code + " side=" + side
                            + " qty=" + req.getQty() + " signalDate=" + signalDate);
        }
        return detail(orderId);
    }

    /** 委托详情（含成交与凭证号）。 */
    public Map<String, Object> detail(String orderId) {
        Map<String, Object> row = orderMapper.selectOrder(orderId);
        if (row == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "委托不存在: " + orderId);
        }
        row.put("fills", orderMapper.selectOrderFills(orderId));
        return row;
    }

    /** 撤单：NEW / PARTIALLY_FILLED 可撤剩余 → CANCELLED（保留已成交部分，PHASE2-12）。 */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> cancel(String orderId, String operator) {
        Map<String, Object> row = orderMapper.selectOrder(orderId);
        if (row == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "委托不存在: " + orderId);
        }
        String status = String.valueOf(row.get("status"));
        if (!"NEW".equals(status) && !"PARTIALLY_FILLED".equals(status)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "仅待成交或部分成交（NEW/PARTIALLY_FILLED）委托可撤单，当前状态: " + status);
        }
        int filledQty = row.get("filledQty") == null ? 0 : ((Number) row.get("filledQty")).intValue();
        orderMapper.updateOrderState(orderId, filledQty, "CANCELLED", "已撤单（" + (operator == null ? "system" : operator) + "）");
        log.info("委托已撤单: orderId={}, operator={}, filledQty={}", orderId, operator, filledQty);
        tradeOpsService.log(operator == null ? "system" : operator, "ORDER_CANCELLED", "TRADE_ORDER", orderId,
                "prevStatus=" + status + " filledQty=" + filledQty);
        return detail(orderId);
    }

    /**
     * 改单（PHASE2-12 / PHASE3-01）：仅 NEW / PARTIALLY_FILLED，可改 LIMIT price 与 qty（qty 必须 > filled_qty）。
     * 有 portfolioId 的委托（含全部 NEXT_OPEN）改单前按「生效价量」重新风控试算，不通过不改单；
     * 改单不接受 executionPolicy/signalDate/tradeDate（由后端写入/不由本接口修改）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> amend(String orderId, OrderAmendRequest req, String operator) {
        Map<String, Object> row = orderMapper.selectOrder(orderId);
        if (row == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "委托不存在: " + orderId);
        }
        String status = String.valueOf(row.get("status"));
        if (!"NEW".equals(status) && !"PARTIALLY_FILLED".equals(status)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "仅 NEW/PARTIALLY_FILLED 委托可改单，当前状态: " + status);
        }
        if (req != null && trim(req.getDecisionId()) != null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "decisionId 只能在创建委托时设置，不能改绑");
        }
        boolean changePrice = req != null && req.getPrice() != null;
        boolean changeQty = req != null && req.getQty() != null;
        if (!changePrice && !changeQty) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "改单需至少提供 price 或 qty 之一");
        }
        String orderType = String.valueOf(row.get("orderType"));
        String code = String.valueOf(row.get("code"));
        String side = String.valueOf(row.get("side"));
        BigDecimal newPrice = null;
        if (changePrice) {
            if (!"LIMIT".equals(orderType)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "仅限价委托可改价（MARKET 市价单不支持）");
            }
            if (req.getPrice().signum() <= 0) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "改单价格必须为正");
            }
            newPrice = req.getPrice().setScale(4, RoundingMode.HALF_UP);
        }
        int filledQty = row.get("filledQty") == null ? 0 : ((Number) row.get("filledQty")).intValue();
        Integer newQty = null;
        if (changeQty) {
            Map<String, Object> inst = orderMapper.selectInstrument(code);
            int lot = number(inst == null ? null : inst.get("lotSize"), 100);
            if (req.getQty() <= filledQty) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "改单数量必须大于已成交数量: " + filledQty);
            }
            if (req.getQty() % lot != 0) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "数量必须是 " + lot + " 的整数倍");
            }
            newQty = req.getQty();
        }
        String linkedDecisionId = trim(str(row.get("decisionId")));
        if (changeQty && linkedDecisionId != null) {
            LocalDate linkedSignal = asDate(row.get("signalDate"));
            validateDecisionLink(linkedDecisionId, trim(str(row.get("accountId"))), code, side, newQty,
                    str(row.get("executionPolicy")), linkedSignal, orderId);
        }
        String portfolioId = row.get("portfolioId") == null ? null : trim(String.valueOf(row.get("portfolioId")));
        if (portfolioId != null) {
            int oldQty = row.get("qty") == null ? 0 : ((Number) row.get("qty")).intValue();
            RiskCheckRequest checkReq = new RiskCheckRequest();
            checkReq.setCode(code);
            checkReq.setSide(side);
            checkReq.setQty(newQty != null ? newQty : oldQty);
            if ("LIMIT".equals(orderType)) {
                checkReq.setPrice(newPrice != null ? newPrice
                        : (row.get("price") == null ? null : decimal(row.get("price"))));
            }
            RiskCheckResponse check = portfolioRiskService.check(portfolioId, checkReq);
            if (!Boolean.TRUE.equals(check.getAllowed())) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "风控试算未通过: " + violations(check.getViolations()));
            }
        }
        if (newPrice != null) {
            orderMapper.updateOrderPrice(orderId, newPrice);
        }
        if (newQty != null) {
            orderMapper.updateOrderQty(orderId, newQty);
        }
        log.info("委托已改单: orderId={}, operator={}, price={}, qty={}", orderId, operator, req.getPrice(), req.getQty());
        tradeOpsService.log(operator == null ? "system" : operator, "ORDER_AMENDED", "TRADE_ORDER", orderId,
                "price=" + req.getPrice() + " qty=" + req.getQty());
        return detail(orderId);
    }

    /**
     * 按交易日撮合（PHASE2-12）：支持部分成交。
     * 市价单按当日开盘价；限价单按触达（买 low≤限价，卖 high≥限价）。
     * 单日成交量上限 = floor(volume × participationRate / lot) × lot，再扣除该委托当日已成交量（PHASE3-01）。
     * NEXT_OPEN 仅当 trade_date=执行日 才被扫描，当日末未成完（含部分成交剩余）→ EXPIRED；
     * legacy（execution_policy IS NULL）：trade_date≤执行日，GTC 保持 NEW/PARTIALLY_FILLED 后续再撮，DAY → EXPIRED。
     * 委托链成交 trade_time = 执行日 09:30，并逐笔写 ORDER_FILLED ops。
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> execute(String tradeDateStr, String accountId, String operator, BigDecimal participationRate) {
        LocalDate date;
        try {
            date = tradeDateStr == null || tradeDateStr.isBlank() ? LocalDate.now() : LocalDate.parse(tradeDateStr.trim());
        } catch (DateTimeParseException e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 格式应为 yyyy-MM-dd");
        }
        Integer calOpen = orderMapper.selectCalendarIsOpen(date);
        if (calOpen == null || calOpen == 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "非交易日（或不在交易日历内）: " + date);
        }
        BigDecimal rate = participationRate == null ? new BigDecimal("0.10") : participationRate;
        if (rate.signum() <= 0 || rate.compareTo(BigDecimal.ONE) > 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "participationRate 需在 (0,1] 之间");
        }
        String acc = trim(accountId);
        List<Map<String, Object>> open = orderMapper.selectOpenOrders(date, acc);
        List<Map<String, Object>> filled = new ArrayList<>();
        List<Map<String, Object>> rejected = new ArrayList<>();
        List<Map<String, Object>> skipped = new ArrayList<>();
        String op = operator == null ? "system" : operator;
        for (Map<String, Object> o : open) {
            String orderId = String.valueOf(o.get("orderId"));
            String code = String.valueOf(o.get("code"));
            String side = String.valueOf(o.get("side"));
            int qty = ((Number) o.get("qty")).intValue();
            int filledQty = o.get("filledQty") == null ? 0 : ((Number) o.get("filledQty")).intValue();
            int remaining = qty - filledQty;
            if (remaining <= 0) {
                continue;
            }
            String accountId2 = String.valueOf(o.get("accountId"));
            String orderType = String.valueOf(o.get("orderType"));
            BigDecimal limit = o.get("price") == null ? null : decimal(o.get("price"));
            Map<String, Object> bar = orderMapper.selectDailyBar(code, date);
            if (bar == null) {
                skipped.add(skip(o, "无行情（停牌或未采集）"));
                continue;
            }
            String tradeStatus = String.valueOf(bar.get("tradeStatus"));
            if (!"NORMAL".equals(tradeStatus)) {
                skipped.add(skip(o, "非正常交易状态: " + tradeStatus));
                continue;
            }
            BigDecimal openPx = decimal(bar.get("open"));
            BigDecimal highPx = decimal(bar.get("high"));
            BigDecimal lowPx = decimal(bar.get("low"));
            BigDecimal fillPrice = null;
            if ("MARKET".equals(orderType)) {
                fillPrice = openPx;
            } else if ("LIMIT".equals(orderType) && limit != null) {
                if ("BUY".equals(side) && lowPx.compareTo(limit) <= 0) {
                    fillPrice = openPx.min(limit);
                } else if ("SELL".equals(side) && highPx.compareTo(limit) >= 0) {
                    fillPrice = openPx.max(limit);
                }
            }
            if (fillPrice == null) {
                skipped.add(skip(o, "限价未触达（low=" + lowPx + ", high=" + highPx + ", limit=" + limit + "）"));
                continue;
            }
            Map<String, Object> inst = orderMapper.selectInstrument(code);
            int lot = number(inst == null ? null : inst.get("lotSize"), 100);
            long vol = bar.get("volume") == null ? 0L : ((Number) bar.get("volume")).longValue();
            BigDecimal capBd = BigDecimal.valueOf(vol).multiply(rate)
                    .divide(BigDecimal.valueOf(lot), 0, RoundingMode.DOWN)
                    .multiply(BigDecimal.valueOf(lot));
            // PHASE3-01 同日成交额度幂等：cap − 该委托当日已成交数量（trade_fill 当日 SUM(qty)）
            long cap = capBd.longValue();
            int usedQty = orderMapper.sumFillQtyOnDate(orderId, date);
            long remainingCap = cap - usedQty;
            if (remainingCap <= 0) {
                skipped.add(skip(o, cap <= 0
                        ? "成交量参与率限额为 0（volume=" + vol + ", rate=" + rate + "）"
                        : "当日参与率额度已用尽（volume=" + vol + ", rate=" + rate + ", used=" + usedQty + "）"));
                continue;
            }
            int fillQty = (int) Math.min((long) remaining, remainingCap);
            BigDecimal amount = fillPrice.multiply(BigDecimal.valueOf(fillQty)).setScale(2, RoundingMode.HALF_UP);
            BigDecimal commission = amount.multiply(decimal(inst.get("commissionRate"))).setScale(2, RoundingMode.HALF_UP);
            BigDecimal minComm = decimal(inst.get("commissionMin"));
            if (commission.compareTo(minComm) < 0) {
                commission = minComm;
            }
            BigDecimal stampDuty = "SELL".equals(side)
                    ? amount.multiply(decimal(inst.get("stampDutyRate"))).setScale(2, RoundingMode.HALF_UP) : ZERO;
            BigDecimal transferFee = amount.multiply(decimal(inst.get("transferFeeRate"))).setScale(2, RoundingMode.HALF_UP);
            BigDecimal fees = commission.add(stampDuty).add(transferFee);

            Map<String, Object> acct = tradeMapper.selectAccount(accountId2);
            if (acct == null) {
                markRejected(orderId, o, filledQty, "账户不存在: " + accountId2, rejected);
                continue;
            }
            if ("BUY".equals(side)) {
                BigDecimal cash = decimal(acct.get("cash_total"));
                if (cash.compareTo(amount.add(fees)) < 0) {
                    markRejected(orderId, o, filledQty,
                            "可用资金不足: 需 " + amount.add(fees) + "，可用 " + cash, rejected);
                    continue;
                }
            } else {
                Map<String, Object> pos = tradeMapper.selectPosition(accountId2, code);
                int posAvail = pos == null ? 0 : ((Number) pos.get("qty_available")).intValue();
                if (posAvail < fillQty) {
                    markRejected(orderId, o, filledQty,
                            "可用数量不足（T+1）: 可卖 " + posAvail + "，卖出 " + fillQty, rejected);
                    continue;
                }
            }
            String portfolioId = o.get("portfolioId") == null ? null : String.valueOf(o.get("portfolioId"));
            if (portfolioId != null && !portfolioId.isBlank()) {
                RiskCheckRequest checkReq = new RiskCheckRequest();
                checkReq.setCode(code);
                checkReq.setSide(side);
                checkReq.setQty(fillQty);
                checkReq.setPrice(fillPrice);
                RiskCheckResponse check = portfolioRiskService.check(portfolioId, checkReq);
                if (!Boolean.TRUE.equals(check.getAllowed())) {
                    markRejected(orderId, o, filledQty, "执行前风控未通过: " + violations(check.getViolations()), rejected);
                    continue;
                }
            }
            int seq = orderMapper.countOrderFills(orderId) + 1;
            FillEventRequest fill = new FillEventRequest();
            fill.setFillId("FILL-" + orderId + "-" + seq);
            fill.setOrderId(orderId);
            fill.setAccountId(accountId2);
            fill.setCode(code);
            fill.setSide(side);
            fill.setPrice(fillPrice);
            fill.setQty(fillQty);
            fill.setAmount(amount);
            fill.setCommission(commission);
            fill.setStampDuty(stampDuty);
            fill.setTransferFee(transferFee);
            fill.setTradeDate(date.toString());
            // PHASE3-01：委托链成交 trade_time = 执行日 09:30（legacy 15:00 由两参重载兼容）
            Map<String, Object> bookResult = tradeBookingService.book(fill, op, date.atTime(9, 30));
            int newFilledQty = filledQty + fillQty;
            BigDecimal prevFilledAmount = o.get("filledAmount") == null ? ZERO : decimal(o.get("filledAmount"));
            BigDecimal newFilledAmount = prevFilledAmount.add(amount);
            BigDecimal avg = newFilledAmount.divide(BigDecimal.valueOf(newFilledQty), 6, RoundingMode.HALF_UP);
            String newStatus = newFilledQty >= qty ? "FILLED" : "PARTIALLY_FILLED";
            orderMapper.updateOrderFill(orderId, newFilledQty, newFilledAmount, avg, newStatus, null);
            tradeOpsService.log(op, "ORDER_FILLED", "TRADE_ORDER", orderId,
                    "fillId=" + fill.getFillId() + " qty=" + fillQty + " price=" + fillPrice
                            + " amount=" + amount + " fees=" + fees + " newStatus=" + newStatus);
            Map<String, Object> rec = new LinkedHashMap<>(o);
            rec.put("filledQty", newFilledQty);
            rec.put("filledAmount", newFilledAmount);
            rec.put("avgFillPrice", avg);
            rec.put("status", newStatus);
            rec.put("fillQty", fillQty);
            rec.put("fillPrice", fillPrice);
            rec.put("amount", amount);
            rec.put("commission", commission);
            rec.put("stampDuty", stampDuty);
            rec.put("transferFee", transferFee);
            rec.put("fillId", fill.getFillId());
            rec.put("entryId", bookResult.get("entryId"));
            rec.put("voucherNo", bookResult.get("voucherNo"));
            filled.add(rec);
            log.info("委托成交: orderId={}, fillId={}, {} {} @{} → filledQty={}/{} status={}",
                    orderId, fill.getFillId(), side, fillQty, fillPrice, newFilledQty, qty, newStatus);
        }
        // PHASE3-01：NEXT_OPEN 只当日有效，未成交/部分成交剩余当日末 EXPIRED（不许延期补吃）；legacy 的 DAY 过期只处理 execution_policy IS NULL
        List<Map<String, Object>> expired = new ArrayList<>();
        List<Map<String, Object>> nextOpenExpired = orderMapper.selectNextOpenOrdersToExpire(date, acc);
        if (nextOpenExpired != null) {
            for (Map<String, Object> row : nextOpenExpired) {
                Map<String, Object> m = new LinkedHashMap<>(row);
                m.put("reason", NEXT_OPEN_EXPIRED_REASON);
                expired.add(m);
            }
        }
        orderMapper.expireNextOpenOrders(date, NEXT_OPEN_EXPIRED_REASON, acc);
        List<Map<String, Object>> dayExpired = orderMapper.selectDayOrdersToExpire(date, acc);
        if (dayExpired != null) {
            expired.addAll(dayExpired);
        }
        orderMapper.expireDayOrders(date, "当日有效未成交（DAY）", acc);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tradeDate", date.toString());
        result.put("accountId", acc);
        result.put("participationRate", rate);
        result.put("scanned", open.size());
        result.put("filled", filled);
        result.put("rejected", rejected);
        result.put("skipped", skipped);
        result.put("expired", expired);
        result.put("filledCount", filled.size());
        result.put("rejectedCount", rejected.size());
        result.put("skippedCount", skipped.size());
        result.put("expiredCount", expired.size());
        tradeOpsService.log(op, "ORDER_EXECUTED", "TRADE_ORDER", date.toString(),
                "accountId=" + acc + " scanned=" + open.size() + " filled=" + filled.size()
                        + " rejected=" + rejected.size() + " skipped=" + skipped.size() + " expired=" + expired.size()
                        + " rate=" + rate);
        return result;
    }

    /** 拒绝一笔：已有部分成交则保留 PARTIALLY_FILLED 并记录原因，否则整笔 REJECTED。 */
    private void markRejected(String orderId, Map<String, Object> o, int filledQty, String msg,
                              List<Map<String, Object>> rejected) {
        orderMapper.updateOrderState(orderId, filledQty,
                filledQty == 0 ? "REJECTED" : "PARTIALLY_FILLED", truncate(msg));
        reject(rejected, o, msg);
    }

    private Map<String, Object> skip(Map<String, Object> o, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderId", o.get("orderId"));
        m.put("code", o.get("code"));
        m.put("side", o.get("side"));
        m.put("qty", o.get("qty"));
        m.put("reason", reason);
        return m;
    }

    private void reject(List<Map<String, Object>> rejected, Map<String, Object> o, String reason) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("orderId", o.get("orderId"));
        m.put("code", o.get("code"));
        m.put("side", o.get("side"));
        m.put("qty", o.get("qty"));
        m.put("reason", reason);
        rejected.add(m);
    }

    /** PHASE3-01 NEXT_OPEN 强制：portfolio 必须存在且 portfolio.account_id == 订单 accountId。 */
    private void assertPortfolioBelongsTo(String portfolioId, String accountId) {
        Map<String, Object> portfolio = portfolioMapper.selectPortfolio(portfolioId);
        if (portfolio == null || portfolio.get("accountId") == null
                || !accountId.equals(String.valueOf(portfolio.get("accountId")))) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "portfolioId 不属于该 account: " + portfolioId);
        }
    }

    private String violations(List<Violation> list) {
        if (list == null || list.isEmpty()) {
            return "-";
        }
        StringBuilder sb = new StringBuilder();
        for (Violation v : list) {
            if (sb.length() > 0) {
                sb.append("; ");
            }
            sb.append(v.getRuleType());
            if (v.getMessage() != null) {
                sb.append("(").append(v.getMessage()).append(")");
            }
        }
        return sb.toString();
    }

    /** PHASE3-06 A2：decisionId 显式绑定校验（决策行 FOR UPDATE 串行；create/amend 共用；占用 CASE）。 */
    private void validateDecisionLink(String decisionId, String accountId, String code, String side, int newQty,
                                      String executionPolicy, LocalDate signalDate, String excludeOrderId) {
        Map<String, Object> d = decisionLinkMapper.selectDecisionForUpdate(decisionId);
        if (d == null) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + decisionId);
        if (!"CONFIRMED".equals(String.valueOf(d.get("status")))) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "决策不是 CONFIRMED（当前 " + d.get("status") + "），不能关联委托");
        }
        String source = d.get("source") == null ? null : String.valueOf(d.get("source"));
        if (!"RULE".equals(source) && !"MANUAL".equals(source)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "决策 source 非法，不能关联委托");
        }
        if (!String.valueOf(d.get("accountId")).equals(accountId)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "账户与决策不一致（决策 " + d.get("accountId") + "，委托 " + accountId + "）");
        }
        if (!"NEXT_OPEN".equals(executionPolicy)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "关联决策的委托必须使用 executionPolicy=NEXT_OPEN");
        }
        LocalDate decisionDate = asDate(d.get("decisionDate"));
        if ("BUY".equals(side)) {
            if (signalDate == null || !signalDate.equals(decisionDate)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "BUY 委托的 signalDate 必须等于决策日 " + decisionDate);
            }
        } else if ("SELL".equals(side)) {
            if (signalDate == null || signalDate.isBefore(decisionDate)) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "SELL 委托的 signalDate 不能早于决策日 " + decisionDate);
            }
        }
        Map<String, Object> item = decisionLinkMapper.selectItem(decisionId, code);
        if (item == null) throw new BizException(BizErrorCode.BIZ_ERROR, "标的不属于该决策: " + code);
        List<Map<String, Object>> linked = decisionLinkMapper.lockLinkedOrders(decisionId);
        long used = 0;
        for (Map<String, Object> o : linked) {
            if (excludeOrderId != null && excludeOrderId.equals(String.valueOf(o.get("orderId")))) continue;
            if (code.equals(String.valueOf(o.get("code"))) && side.equals(String.valueOf(o.get("side")))) {
                used += occupiedQty(o);
            }
        }
        if ("BUY".equals(side)) {
            long planned = item.get("plannedQty") == null ? 0 : ((Number) item.get("plannedQty")).longValue();
            if (used + newQty > planned) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "超出决策计划数量：已用 " + used + "，本次 " + newQty + "，计划 " + planned);
            }
        } else if ("SELL".equals(side)) {
            long bought = 0;
            for (Map<String, Object> fr : decisionLinkMapper.lockLinkedBuyFillRows(decisionId, code)) {
                bought += fr.get("qty") == null ? 0 : ((Number) fr.get("qty")).longValue();
            }
            if (used + newQty > bought) {
                throw new BizException(BizErrorCode.BIZ_ERROR, "SELL 数量超过该决策已买入成交数量：可卖 " + (bought - used) + "，本次 " + newQty);
            }
        }
    }

    /** PHASE3-06 A2 占用数量：active 计 qty；CANCELLED/REJECTED/EXPIRED 只计 filled_qty（未成交部分释放）。 */
    private long occupiedQty(Map<String, Object> o) {
        long qty = o.get("qty") == null ? 0 : ((Number) o.get("qty")).longValue();
        long filled = o.get("filledQty") == null ? 0 : ((Number) o.get("filledQty")).longValue();
        if (filled > qty) throw new BizException(BizErrorCode.BIZ_ERROR, "关联委托数据不一致：filled_qty > qty: " + o.get("orderId"));
        String st = String.valueOf(o.get("status"));
        if ("NEW".equals(st) || "PARTIALLY_FILLED".equals(st) || "FILLED".equals(st)) return qty;
        if ("CANCELLED".equals(st) || "REJECTED".equals(st) || "EXPIRED".equals(st)) return Math.max(filled, 0L);
        return qty;
    }

    private LocalDate asDate(Object v) {
        if (v == null) return null;
        if (v instanceof LocalDate) return (LocalDate) v;
        String s = String.valueOf(v);
        if (s.length() < 10) return null;
        try { return LocalDate.parse(s.substring(0, 10)); } catch (Exception e) { return null; }
    }

    private String str(Object o) { return o == null ? null : String.valueOf(o); }

    private String truncate(String s) {
        return s != null && s.length() > 120 ? s.substring(0, 120) : s;
    }

    private String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private String upper(String s) {
        return s == null ? "" : s.trim().toUpperCase();
    }

    private String upperOrNull(String s) {
        return s == null || s.isBlank() ? null : s.trim().toUpperCase();
    }

    private BigDecimal decimal(Object v) {
        if (v == null) {
            return new BigDecimal("0");
        }
        return new BigDecimal(String.valueOf(v));
    }

    private int number(Object v, int dft) {
        return v == null ? dft : ((Number) v).intValue();
    }
}
