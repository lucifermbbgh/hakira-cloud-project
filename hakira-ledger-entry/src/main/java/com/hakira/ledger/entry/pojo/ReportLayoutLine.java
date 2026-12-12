package com.hakira.ledger.entry.pojo;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * quant-cas-v1 模板行次（lines.json 的一行）。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class ReportLayoutLine {
    private String sheet;
    @JsonProperty("line_code")
    private String lineCode;
    @JsonProperty("line_name")
    private String lineName;
    @JsonProperty("line_no")
    private String lineNo;
    @JsonProperty("is_section")
    private String isSection;
    @JsonProperty("is_detail")
    private String isDetail;
    @JsonProperty("current_cell")
    private String currentCell;
    @JsonProperty("base_cell")
    private String baseCell;
}
