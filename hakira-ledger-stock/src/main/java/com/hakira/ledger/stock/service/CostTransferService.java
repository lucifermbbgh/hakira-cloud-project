package com.hakira.ledger.stock.service;

import com.hakira.common.context.UserContext;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.common.util.IdGeneratorUtil;
import com.hakira.ledger.stock.mapper.CostTransferMapper;
import com.hakira.ledger.stock.mapper.PeriodStatusMapper;
import com.hakira.ledger.stock.mapper.StockAuditLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * 出库成本结转服务：出库时生成结转凭证（借 6401 主营业务成本 / 贷 1405 库存商品）
 * <p>
 * S1 加固：写入前校验会计期间（已结账拒绝）、写审计日志、凭证号改用并发安全发号。
 *
 * @author hakiraKafka
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class CostTransferService {

    private static final DateTimeFormatter VOUCHER_DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter PERIOD_FORMATTER = DateTimeFormatter.ofPattern("yyyyMM");
    private static final String STATUS_CLOSED = "CLOSED";

    private final CostTransferMapper costTransferMapper;
    private final PeriodStatusMapper periodStatusMapper;
    private final StockAuditLogMapper stockAuditLogMapper;

    /** 出库成本结转，返回凭证号 */
    @Transactional(rollbackFor = Exception.class)
    public String transferOutboundCost(String itemCode, String itemName, BigDecimal cost, LocalDate date) {
        // 1. 期间校验：已结账期间禁止写入（复用 entry 服务的 accounting_period）
        String period = date.format(PERIOD_FORMATTER);
        String status = periodStatusMapper.selectStatus(period);
        if (status == null) {
            periodStatusMapper.insertOpen(period);
        } else if (STATUS_CLOSED.equals(status)) {
            throw new BizException(BizErrorCode.PERIOD_CLOSED, period);
        }

        // 2. 生成结转凭证（借 6401 / 贷 1405）
        String entryId = IdGeneratorUtil.getId();
        String voucherNo = generateVoucherNo(date);
        costTransferMapper.insertEntry(entryId, date, voucherNo, "出库成本结转-" + itemName, cost);
        costTransferMapper.insertLine(entryId, date, 1, "6401", "主营业务成本",
                "出库成本结转", cost, BigDecimal.ZERO);
        costTransferMapper.insertLine(entryId, date, 2, "1405", "库存商品",
                "出库成本结转", BigDecimal.ZERO, cost);

        // 3. 审计留痕（与业务同一事务，回滚则日志不残留）
        String operator = UserContext.getOrDefault("system");
        stockAuditLogMapper.insert("STOCK_COST_TRANSFER", operator, "JOURNAL_ENTRY", entryId,
                "出库成本结转: itemCode=" + itemCode + ", 金额=" + cost + ", 凭证号=" + voucherNo);

        log.info("出库成本结转: itemCode={}, 成本={}, 凭证={}, 操作人={}", itemCode, cost, voucherNo, operator);
        return voucherNo;
    }

    private String generateVoucherNo(LocalDate entryDate) {
        String dateStr = entryDate.format(VOUCHER_DATE_FORMATTER);
        costTransferMapper.nextVoucherSeq(dateStr);
        int seq = costTransferMapper.lastInsertId();
        return String.format("PZ-%s-%03d", dateStr, seq);
    }
}
