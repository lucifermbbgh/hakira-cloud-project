package com.hakira.ledger.flink.market.job;

import java.util.List;

/** B2 订阅的 Kafka topics（不订阅 trade/audit）。 */
public final class MarketTopics {
    private MarketTopics() {}
    public static final List<String> TOPICS = List.of("market-quote", "announcement-events");
    public static final String QUOTE = "MARKET.QUOTE_SNAPSHOT";
    public static final String ANNOUNCEMENT = "ANNOUNCEMENT.PUBLISHED";
}
