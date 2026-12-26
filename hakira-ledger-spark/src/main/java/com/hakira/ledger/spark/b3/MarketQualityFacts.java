package com.hakira.ledger.spark.b3;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record MarketQualityFacts(LocalDate tradeDate, LocalDateTime asOf, LocalDateTime nowAt,
                                 int scopeCount, List<MarketQuoteRow> sliceRows,
                                 List<MarketQuoteRow> selected, List<String> missingCodes,
                                 boolean existingPublished, boolean scopeMetadataMatches,
                                 String existingChecksum, String checksum,
                                 MarketSourceState sourceState) {}
