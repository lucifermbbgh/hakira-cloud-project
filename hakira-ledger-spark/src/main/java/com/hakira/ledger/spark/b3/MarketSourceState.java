package com.hakira.ledger.spark.b3;

/** market_data_source_state 的当前态（无历史版本）。 */
public record MarketSourceState(boolean degraded, String degradedSince, String lastErrorCode) {}
