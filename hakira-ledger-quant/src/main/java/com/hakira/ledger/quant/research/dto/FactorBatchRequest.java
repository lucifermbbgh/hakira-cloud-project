package com.hakira.ledger.quant.research.dto;

import lombok.Data;

import java.util.List;

/** PHASE3-07 POST /quant/research/factor-batches 请求体。 */
@Data
public class FactorBatchRequest {
    private String universeSnapshotId;
    private List<String> metricCodes;
    private String tradeDate; // 可选；若传必须等于 universe.as_of_date
}
