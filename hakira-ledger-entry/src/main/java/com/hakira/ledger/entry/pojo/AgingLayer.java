package com.hakira.ledger.entry.pojo;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 账龄余额层：某往来单位某日发生、尚未被核销/收款冲减的余额
 *
 * @author hakiraKafka
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class AgingLayer {
    private String partnerCode;
    private String partnerName;
    private LocalDate entryDate;
    private BigDecimal amount;
}
