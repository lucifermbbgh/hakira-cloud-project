package com.hakira.ledger.trade.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.trade.dto.account.AccountCreateRequest;
import com.hakira.ledger.trade.mapper.TradeEventMapper;
import com.hakira.ledger.trade.mapper.TradeMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * PHASE2-12 多账户：开户（trade_account + TRADE_ACCOUNT 辅助值 + ACCOUNT_OPENED outbox 事件 → entry 开户凭证）。
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class TradeAccountService {

    private final TradeMapper tradeMapper;
    private final TradeEventMapper tradeEventMapper;
    private final ObjectMapper objectMapper;
    private final TradeOpsService tradeOpsService;

    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> createAccount(AccountCreateRequest req, String operator) {
        if (req == null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "开户请求不能为空");
        }
        String accountId = req.getAccountId() == null ? "" : req.getAccountId().trim();
        if (!accountId.matches("[A-Za-z0-9_-]{3,32}")) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "accountId 需为 3-32 位字母/数字/下划线/连字符");
        }
        String name = req.getName() == null ? "" : req.getName().trim();
        if (name.isEmpty()) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "name 不能为空");
        }
        BigDecimal initialCash = req.getInitialCash();
        if (initialCash == null || initialCash.signum() <= 0) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "initialCash 必须为正");
        }
        initialCash = initialCash.setScale(2, RoundingMode.HALF_UP);
        if (tradeMapper.selectAccount(accountId) != null) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "账户已存在: " + accountId);
        }
        tradeMapper.insertAccount(accountId, name, initialCash);
        tradeMapper.insertTradeAccountAuxValue(accountId, name);

        String op = operator == null || operator.isBlank() ? "system" : operator;
        String eventId = "EVT-" + IdGeneratorUtil.getId();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("accountId", accountId);
        data.put("name", name);
        data.put("initialCash", initialCash);
        data.put("tradeDate", LocalDate.now().toString());
        data.put("operator", op);
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("eventId", eventId);
        envelope.put("type", "ACCOUNT_OPENED");
        envelope.put("source", "trade-service");
        String occurredAt = OffsetDateTime.now().toString();
        envelope.put("occurredAt", occurredAt);
        envelope.put("publishedAt", occurredAt);
        envelope.put("schemaVersion", "1.0");
        envelope.put("data", data);
        try {
            tradeEventMapper.insertEvent(eventId, "ACCOUNT_OPENED", objectMapper.writeValueAsString(envelope));
        } catch (Exception e) {
            throw new BizException(BizErrorCode.BIZ_ERROR, "开户事件写入失败: " + e.getMessage());
        }
        log.info("交易账户已开户（待 entry 出开户凭证）: accountId={}, name={}, initialCash={}, eventId={}",
                accountId, name, initialCash, eventId);
        tradeOpsService.log(op, "ACCOUNT_OPENED", "TRADE_ACCOUNT", accountId,
                "name=" + name + " initialCash=" + initialCash + " eventId=" + eventId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("accountId", accountId);
        out.put("name", name);
        out.put("initialCash", initialCash);
        out.put("cash", initialCash);
        out.put("eventId", eventId);
        out.put("status", "PENDING");
        out.put("message", "开户成功，开户凭证由 ACCOUNT_OPENED 事件异步生成；可用 /trade/reconcile?accountId=... 核对");
        return out;
    }
}
