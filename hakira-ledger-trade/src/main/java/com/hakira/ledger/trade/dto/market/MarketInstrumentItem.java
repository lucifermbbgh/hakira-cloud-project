package com.hakira.ledger.trade.dto.market;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 行情标的元数据（PHASE2-05）。
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "行情标的（A 股/ETF）元数据")
public class MarketInstrumentItem {

    @Schema(description = "标的代码（6 位数字）", example = "600000")
    private String code;

    @Schema(description = "标的简称", example = "浦发银行")
    private String name;

    @Schema(description = "市场：SSE=上交所 / SZSE=深交所", example = "SSE")
    private String market;

    @Schema(description = "板块：主板 / 创业板 / 科创板 / ETF", example = "主板")
    private String board;

    @Schema(description = "资产类型：STOCK=股票 / ETF=交易型基金", example = "STOCK")
    private String assetType;

    @Schema(description = "上市日期（数据源未提供时为空）", example = "1999-11-10")
    private LocalDate listDate;

    @Schema(description = "退市日期（未退市为空）")
    private LocalDate delistDate;

    @Schema(description = "每手数量（股）", example = "100")
    private Integer lotSize;

    @Schema(description = "最小价格变动单位（元）：股票 0.01，ETF 0.001", example = "0.01")
    private BigDecimal tickSize;

    @Schema(description = "涨跌幅限制（百分比）：主板 10、创业板/科创板 20、主板 ST 5、ETF 10", example = "10.00")
    private BigDecimal priceLimitPct;

    @Schema(description = "交收制度 T+N（A 股为 T+1）", example = "1", name = "tPlus")
    @JsonProperty("tPlus")
    private Integer tPlus;

    @Schema(description = "状态：ACTIVE=在市", example = "ACTIVE")
    private String status;
}
