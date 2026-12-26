package com.hakira.ledger.flink.market.model;

import java.io.Serializable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 评估范围：holding（trade_position qty_total>0）或 manual（market_watch_item enabled=1）。 */
public class ScopeFacts implements Serializable {
    private static final long serialVersionUID = 1L;
    public boolean inScope;
    public boolean holding;
    public boolean manual;
    public List<String> holdingAccounts = new ArrayList<>();
    public BigDecimal manualBelowPrice;
    public BigDecimal manualAbovePrice;
    public BigDecimal manualChangePctAbs;

    public boolean manualEnabled() { return manual; }

    public boolean hasManualThreshold() { return manualBelowPrice != null || manualAbovePrice != null; }
}
