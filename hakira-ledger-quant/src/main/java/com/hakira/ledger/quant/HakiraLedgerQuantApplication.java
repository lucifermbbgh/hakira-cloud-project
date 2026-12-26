package com.hakira.ledger.quant;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** PHASE2-18 量化研究域：行业分类 / 指标字典 / 触发式与评分式规则 / 运行结果（不改交易、审计域语义）。 */
@SpringBootApplication
@EnableScheduling
public class HakiraLedgerQuantApplication {
    public static void main(String[] args) {
        SpringApplication.run(HakiraLedgerQuantApplication.class, args);
    }
}
