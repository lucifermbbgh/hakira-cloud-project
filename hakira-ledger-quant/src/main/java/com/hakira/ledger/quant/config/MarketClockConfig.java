package com.hakira.ledger.quant.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/** PHASE3-04 B2：quant market 服务统一注入 Asia/Shanghai Clock（测试可 @Primary 固定 Clock）。 */
@Configuration
public class MarketClockConfig {
    @Bean
    public Clock marketClock() {
        return Clock.system(ZoneId.of("Asia/Shanghai"));
    }
}
