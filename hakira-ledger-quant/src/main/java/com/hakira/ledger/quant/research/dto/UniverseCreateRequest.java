package com.hakira.ledger.quant.research.dto;

import lombok.Data;

import java.util.Map;

/** PHASE3-07 POST /quant/research/universe-snapshots 请求体。 */
@Data
public class UniverseCreateRequest {
    private String universeKind;
    private String asOfDate;
    private String datasetVersionId;
    private String standardCode;
    private String industryCode;
    private String industrySnapshotId;
    private Boolean includeDescendants;
    private Map<String, Object> filters;
}
