package com.hakira.ledger.quant.service;

import com.hakira.ledger.quant.mapper.QuantIndustryMapper;
import com.hakira.ledger.quant.mapper.QuantMetricMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class QuantMetricSeriesTest {
    @Test
    void seriesReturnsChronologicalValuesAndRunningSumWhenRequested() {
        QuantMetricMapper mapper = mock(QuantMetricMapper.class);
        QuantIndustryMapper ind = mock(QuantIndustryMapper.class);
        QuantMetricService svc = new QuantMetricService(mapper, ind);
        LocalDate from = LocalDate.parse("2026-11-28");
        LocalDate to = LocalDate.parse("2026-11-30");
        List<Map<String,Object>> rows = new ArrayList<>();
        for (BigDecimal v : List.of(new BigDecimal("1.50"), new BigDecimal("2.25"))) {
            Map<String,Object> row = new LinkedHashMap<>(); row.put("value", v); rows.add(row);
        }
        when(mapper.listSeries("RSI14", "600566", from, to)).thenReturn(rows);
        List<Map<String,Object>> out = svc.series("RSI14", "600566", "2026-11-28", "2026-11-30", true);
        assertEquals(new BigDecimal("3.75"), out.get(1).get("cumulativeValue"));
        assertEquals(2, out.size());
    }
}
