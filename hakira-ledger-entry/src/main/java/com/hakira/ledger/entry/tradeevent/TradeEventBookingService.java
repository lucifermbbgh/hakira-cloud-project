package com.hakira.ledger.entry.tradeevent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.context.UserContext;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.api.audit.IAuditService;
import com.hakira.ledger.entry.mapper.AccountSubjectMapper;
import com.hakira.ledger.entry.mapper.AccountingPeriodMapper;
import com.hakira.ledger.entry.mapper.JournalEntryLineMapper;
import com.hakira.ledger.entry.mapper.JournalEntryMapper;
import com.hakira.ledger.entry.pojo.AccountingPeriod;
import com.hakira.ledger.entry.pojo.JournalEntry;
import com.hakira.ledger.entry.pojo.JournalEntryLine;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PHASE2-04 交易事件记账消费者服务。
 * <p>
 * ORDER_FILLED 事件 → 幂等校验（eventId + fillId）→ 生成凭证（借 1101 / 贷 1002 / 费用与损益进 6111）
 * → 回写 trade_voucher_link + 审计留痕。失败写入 event_consume_log（FAILED，可重放重试）。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TradeEventBookingService {

    private static final DateTimeFormatter PERIOD_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter VOUCHER_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final BigDecimal ZERO = new BigDecimal("0.00");
    private static final String EVENT_ORDER_FILLED = "ORDER_FILLED";
    private static final String EVENT_ACCOUNT_OPENED = "ACCOUNT_OPENED";

    private final TradeEventConsumeMapper consumeMapper;
    private final JournalEntryMapper journalEntryMapper;
    private final JournalEntryLineMapper journalEntryLineMapper;
    private final AccountingPeriodMapper accountingPeriodMapper;
    private final AccountSubjectMapper accountSubjectMapper;
    private final IAuditService auditService;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    private record Line(String subject, String name, String description, BigDecimal debit, BigDecimal credit) {
    }

    /** 消费一条事件（可重复调用，幂等）。 */
    public Map<String, Object> process(String payload) {
        JsonNode root;
        try {
            root = objectMapper.readTree(payload);
        } catch (Exception e) {
            throw new IllegalArgumentException("事件不是合法 JSON");
        }
        String eventId = text(root, "eventId");
        String type = text(root, "type");
        JsonNode data = root.path("data");
        String fillId = text(data, "fillId");
        if (eventId == null || eventId.isBlank()) {
            throw new IllegalArgumentException("事件缺少 eventId");
        }
        if (EVENT_ACCOUNT_OPENED.equals(type)) {
            return processAccountOpened(eventId, data);
        }
        if (!EVENT_ORDER_FILLED.equals(type)) {
            log.info("忽略非 ORDER_FILLED 事件: eventId={}, type={}", eventId, type);
            return result("IGNORED", eventId, fillId, null, null, null);
        }
        if (fillId == null || fillId.isBlank()) {
            throw new IllegalArgumentException("事件缺少 data.fillId");
        }

        // 幂等：按 eventId 或 fillId（业务键）命中已成功记录 → 直接返回原凭证
        Map<String, Object> logRow = consumeMapper.selectLog(eventId);
        if (logRow == null) {
            logRow = consumeMapper.selectByBizKey(type, fillId);
        }
        if (logRow != null && "SUCCESS".equals(String.valueOf(logRow.get("status")))) {
            log.info("交易事件重复投递: eventId={}, fillId={}, voucherNo={}",
                    eventId, fillId, logRow.get("voucherNo"));
            return result("DUPLICATE", eventId, fillId, str(logRow.get("entryId")),
                    str(logRow.get("voucherNo")), null);
        }

        String logEventId;
        int retryCount;
        if (logRow == null) {
            consumeMapper.insertLog(eventId, type, fillId);
            logEventId = eventId;
            retryCount = 0;
        } else {
            logEventId = str(logRow.get("eventId"));
            retryCount = logRow.get("retryCount") == null ? 0
                    : ((Number) logRow.get("retryCount")).intValue();
        }
        try {
            Map<String, Object> booked = transactionTemplate.execute(status -> book(data, fillId));
            String entryId = booked == null ? null : str(booked.get("entryId"));
            String voucherNo = booked == null ? null : str(booked.get("voucherNo"));
            consumeMapper.updateLog(logEventId, "SUCCESS", entryId, voucherNo, retryCount, null);
            return result("BOOKED", eventId, fillId, entryId, voucherNo, null);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            String safe = msg.length() > 500 ? msg.substring(0, 500) : msg;
            consumeMapper.updateLog(logEventId, "FAILED", null, null, retryCount + 1, safe);
            log.warn("交易事件记账失败（已记入死信台账，可重放重试）: eventId={}, fillId={}, error={}",
                    eventId, fillId, msg);
            return result("FAILED", eventId, fillId, null, null, safe);
        }
    }

    /** ACCOUNT_OPENED 事件（PHASE2-12）：开户凭证 借 1002 / 贷 4001（全部分录带 TRADE_ACCOUNT=accountId）。 */
    private Map<String, Object> processAccountOpened(String eventId, JsonNode data) {
        String accountId = text(data, "accountId");
        if (accountId == null || accountId.isBlank()) {
            throw new IllegalArgumentException("事件缺少 data.accountId");
        }
        Map<String, Object> logRow = consumeMapper.selectLog(eventId);
        if (logRow == null) {
            logRow = consumeMapper.selectByBizKey(EVENT_ACCOUNT_OPENED, accountId);
        }
        if (logRow != null && "SUCCESS".equals(String.valueOf(logRow.get("status")))) {
            return result("DUPLICATE", eventId, null, str(logRow.get("entryId")), str(logRow.get("voucherNo")), null);
        }
        String logEventId;
        int retryCount;
        if (logRow == null) {
            consumeMapper.insertLog(eventId, EVENT_ACCOUNT_OPENED, accountId);
            logEventId = eventId;
            retryCount = 0;
        } else {
            logEventId = str(logRow.get("eventId"));
            retryCount = logRow.get("retryCount") == null ? 0 : ((Number) logRow.get("retryCount")).intValue();
        }
        try {
            Map<String, Object> booked = transactionTemplate.execute(status -> bookAccountOpened(accountId, data));
            String entryId = booked == null ? null : str(booked.get("entryId"));
            String voucherNo = booked == null ? null : str(booked.get("voucherNo"));
            consumeMapper.updateLog(logEventId, "SUCCESS", entryId, voucherNo, retryCount, null);
            return result("BOOKED", eventId, null, entryId, voucherNo, null);
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            String safe = msg.length() > 500 ? msg.substring(0, 500) : msg;
            consumeMapper.updateLog(logEventId, "FAILED", null, null, retryCount + 1, safe);
            log.warn("开户事件记账失败: eventId={}, accountId={}, error={}", eventId, accountId, msg);
            return result("FAILED", eventId, null, null, null, safe);
        }
    }

    /** 开户凭证：借 1002 银行存款 / 贷 4001 实收资本；全部分录带 TRADE_ACCOUNT 辅助维度。 */
    private Map<String, Object> bookAccountOpened(String accountId, JsonNode data) {
        String name = text(data, "name");
        LocalDate tradeDate;
        try {
            String dateStr = text(data, "tradeDate");
            tradeDate = dateStr == null || dateStr.isBlank() ? LocalDate.now() : LocalDate.parse(dateStr);
        } catch (Exception e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 格式须为 yyyy-MM-dd");
        }
        BigDecimal amount = dec(data, "initialCash");
        if (amount == null || amount.signum() <= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "initialCash 必须为正");
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        String period = tradeDate.format(PERIOD_FORMATTER);
        AccountingPeriod ap = accountingPeriodMapper.selectByPeriod(period);
        if (ap == null) {
            accountingPeriodMapper.insertOpen(period);
        } else if ("CLOSED".equals(ap.getStatus())) {
            throw new BizException(BizErrorCode.PERIOD_CLOSED, period);
        }
        if (accountSubjectMapper.countActiveByCode("1002") == 0 || accountSubjectMapper.countActiveByCode("4001") == 0) {
            throw new BizException(BizErrorCode.ACCOUNT_NOT_FOUND, "1002/4001");
        }
        String operator = text(data, "operator");
        if (operator == null || operator.isBlank()) {
            operator = "system";
        }
        String entryId = IdGeneratorUtil.getId();
        String voucherNo = nextVoucherNo(tradeDate);
        String description = "账户 " + accountId + " 期初资金" + (name == null || name.isBlank() ? "" : "（" + name + "）");
        JournalEntry entry = new JournalEntry();
        entry.setEntryId(entryId);
        entry.setEntryDate(tradeDate);
        entry.setVoucherNo(voucherNo);
        entry.setDescription(description);
        entry.setTotalDebit(amount);
        entry.setTotalCredit(amount);
        entry.setStatus("POSTED");
        entry.setVersion(0);
        journalEntryMapper.insert(entry);
        String[] subjects = {"1002", "4001"};
        String[] names = {"银行存款", "实收资本"};
        BigDecimal[] debits = {amount, ZERO};
        BigDecimal[] credits = {ZERO, amount};
        for (int i = 0; i < 2; i++) {
            JournalEntryLine row = new JournalEntryLine();
            row.setEntryId(entryId);
            row.setEntryDate(tradeDate);
            row.setLineNo(i + 1);
            row.setSubjectCode(subjects[i]);
            row.setSubjectName(names[i]);
            row.setDescription("期初资金 " + accountId);
            row.setDebitAmount(debits[i]);
            row.setCreditAmount(credits[i]);
            journalEntryLineMapper.insert(row);
            consumeMapper.insertTradeAccountAux(row.getLineId(), accountId);
        }
        UserContext.set(operator);
        try {
            auditService.record("TRADE_ACCOUNT_OPENED", "JOURNAL_ENTRY", entryId,
                    description + "，金额 " + amount + "，账户 " + accountId);
        } finally {
            UserContext.clear();
        }
        log.info("开户凭证已生成: accountId={}, entryId={}, voucherNo={}", accountId, entryId, voucherNo);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entryId", entryId);
        out.put("voucherNo", voucherNo);
        return out;
    }

    /** 生成凭证（事务内执行；失败抛出 → 事务回滚）。 */
    private Map<String, Object> book(JsonNode data, String fillId) {
        String side = text(data, "side");
        if (!"BUY".equals(side) && !"SELL".equals(side)) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "方向必须是 BUY/SELL");
        }
        String code = text(data, "code");
        LocalDate tradeDate;
        try {
            tradeDate = LocalDate.parse(text(data, "tradeDate"));
        } catch (Exception e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "tradeDate 格式须为 yyyy-MM-dd");
        }
        BigDecimal amount = dec(data, "amount");
        if (amount == null || amount.signum() <= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "成交金额必须为正");
        }
        amount = amount.setScale(2, RoundingMode.HALF_UP);
        BigDecimal commission = nz(dec(data, "commission"));
        BigDecimal stampDuty = nz(dec(data, "stampDuty"));
        BigDecimal transferFee = nz(dec(data, "transferFee"));
        BigDecimal fees = commission.add(stampDuty).add(transferFee);
        BigDecimal costBasis = dec(data, "costBasis");
        if ("SELL".equals(side) && costBasis == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "卖出事件缺少 costBasis");
        }
        if (costBasis != null) {
            costBasis = costBasis.setScale(2, RoundingMode.HALF_UP);
        }
        String operator = text(data, "operator");
        if (operator == null || operator.isBlank()) {
            operator = "system";
        }
        String accountId = text(data, "accountId");
        if (accountId == null || accountId.isBlank()) {
            accountId = "SIM-001";
        }
        String label = code + " " + text(data, "qty") + "股 @" + text(data, "price");
        String baseDesc = text(data, "description");
        if (baseDesc == null || baseDesc.isBlank()) {
            baseDesc = ("BUY".equals(side) ? "买入 " : "卖出 ") + label + "，成交号 " + fillId;
        }

        // 期间校验：CLOSED 拒绝；无期间记录则自动建 OPEN（与 entry 记账口径一致）
        String period = tradeDate.format(PERIOD_FORMATTER);
        AccountingPeriod ap = accountingPeriodMapper.selectByPeriod(period);
        if (ap == null) {
            accountingPeriodMapper.insertOpen(period);
        } else if ("CLOSED".equals(ap.getStatus())) {
            throw new BizException(BizErrorCode.PERIOD_CLOSED, period);
        }

        List<Line> lines = new ArrayList<>();
        if ("BUY".equals(side)) {
            lines.add(new Line("1101", "交易性金融资产", "买入 " + label, amount, ZERO));
            if (fees.signum() > 0) {
                lines.add(new Line("6111", "投资收益", "买入费用 " + label, fees, ZERO));
            }
            lines.add(new Line("1002", "银行存款", "买入付款 " + label, ZERO, amount.add(fees)));
        } else {
            BigDecimal gain = amount.subtract(costBasis);
            lines.add(new Line("1002", "银行存款", "卖出收款 " + label, amount.subtract(fees), ZERO));
            if (fees.signum() > 0) {
                lines.add(new Line("6111", "投资收益", "卖出费用 " + label, fees, ZERO));
            }
            if (gain.signum() > 0) {
                lines.add(new Line("6111", "投资收益", "卖出收益 " + label, ZERO, gain));
            } else if (gain.signum() < 0) {
                lines.add(new Line("6111", "投资收益", "卖出亏损 " + label, gain.negate(), ZERO));
            }
            lines.add(new Line("1101", "交易性金融资产", "卖出结转成本 " + label, ZERO, costBasis));
        }
        BigDecimal totalDebit = lines.stream().map(Line::debit).reduce(ZERO, BigDecimal::add);
        BigDecimal totalCredit = lines.stream().map(Line::credit).reduce(ZERO, BigDecimal::add);
        if (totalDebit.compareTo(totalCredit) != 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "凭证借贷不平: " + totalDebit + " vs " + totalCredit);
        }
        for (Line line : lines) {
            if (accountSubjectMapper.countActiveByCode(line.subject()) == 0) {
                throw new BizException(BizErrorCode.ACCOUNT_NOT_FOUND, line.subject());
            }
        }

        String entryId = IdGeneratorUtil.getId();
        String voucherNo = nextVoucherNo(tradeDate);
        JournalEntry entry = new JournalEntry();
        entry.setEntryId(entryId);
        entry.setEntryDate(tradeDate);
        entry.setVoucherNo(voucherNo);
        entry.setDescription(baseDesc);
        entry.setTotalDebit(totalDebit);
        entry.setTotalCredit(totalCredit);
        entry.setStatus("POSTED");
        entry.setVersion(0);
        journalEntryMapper.insert(entry);

        int lineNo = 1;
        for (Line line : lines) {
            JournalEntryLine row = new JournalEntryLine();
            row.setEntryId(entryId);
            row.setEntryDate(tradeDate);
            row.setLineNo(lineNo++);
            row.setSubjectCode(line.subject());
            row.setSubjectName(line.name());
            row.setDescription(line.description());
            row.setDebitAmount(line.debit());
            row.setCreditAmount(line.credit());
            journalEntryLineMapper.insert(row);
            consumeMapper.insertTradeAccountAux(row.getLineId(), accountId);
        }
        consumeMapper.tagInvestingCashFlow(entryId);
        consumeMapper.insertVoucherLink(fillId, entryId, voucherNo, operator);

        UserContext.set(operator);
        try {
            auditService.record("TRADE_BOOKED", "JOURNAL_ENTRY", entryId,
                    baseDesc + "，金额 " + amount + "，费用 " + fees + "，成交号 " + fillId);
        } finally {
            UserContext.clear();
        }
        log.info("交易事件记账成功: fillId={}, entryId={}, voucherNo={}, amount={}",
                fillId, entryId, voucherNo, amount);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("entryId", entryId);
        out.put("voucherNo", voucherNo);
        return out;
    }

    private String nextVoucherNo(LocalDate date) {
        String dateStr = date.format(VOUCHER_DATE_FORMATTER);
        String maxVoucherNo = journalEntryMapper.selectMaxVoucherNo(dateStr);
        int seq = 1;
        if (maxVoucherNo != null && !maxVoucherNo.isEmpty()) {
            int idx = maxVoucherNo.lastIndexOf('-');
            if (idx >= 0) {
                try {
                    seq = Integer.parseInt(maxVoucherNo.substring(idx + 1)) + 1;
                } catch (NumberFormatException ignored) {
                    // 非数字后缀，从 1 开始
                }
            }
        }
        return String.format("PZ-%s-%03d", dateStr, seq);
    }

    private Map<String, Object> result(String status, String eventId, String fillId,
                                       String entryId, String voucherNo, String error) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("status", status);
        map.put("eventId", eventId);
        map.put("fillId", fillId);
        map.put("entryId", entryId);
        map.put("voucherNo", voucherNo);
        if (error != null) {
            map.put("error", error);
        }
        return map;
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        return (v == null || v.isNull()) ? null : v.asText();
    }

    private static BigDecimal dec(JsonNode node, String field) {
        JsonNode v = node == null ? null : node.get(field);
        if (v == null || v.isNull()) {
            return null;
        }
        try {
            if (v.isNumber()) {
                return v.decimalValue();
            }
            String s = v.asText();
            return (s == null || s.isBlank()) ? null : new BigDecimal(s);
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? ZERO : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }
}
