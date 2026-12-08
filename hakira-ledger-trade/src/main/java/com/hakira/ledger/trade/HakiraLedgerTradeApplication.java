package com.hakira.ledger.trade;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * 交易域服务：成交事件 → 会计凭证（PHASE-18）
 *
 * @author hakiraKafka
 */
@SpringBootApplication
public class HakiraLedgerTradeApplication {
    public static void main(String[] args) {
        SpringApplication.run(HakiraLedgerTradeApplication.class, args);
    }
}
