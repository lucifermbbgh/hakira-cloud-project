package com.hakira.ledger.quant.market.dto;

import lombok.Data;

/** PUT /quant/market/watchlist/{code} 请求体（整体替换阈值与 note；字段可省略/null=清空）。 */
@Data
public class WatchlistUpsertRequest {
    private String alertBelowPrice;
    private String alertAbovePrice;
    private String changePctAbs;
    private String note;
}
