package com.hakira.ledger.api.dto.entry;

import lombok.Data;

@Data
public class EntrySearchRequest {
    private String fromDate;
    private String toDate;
    private String accountCode;
    private String status;

    /** 页码（1 起，默认 1） */
    private Integer page = 1;

    /** 每页条数（默认 20，最大 200） */
    private Integer size = 20;
}
