package com.hakira.ledger.quant.research.r2.support;

import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class R2CanonicalJsonTest {
    @Test
    void canonicalSortsKeysEscapesAndNormalizesNumbers() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("b", List.of(true, "x\"y"));
        m.put("a", 1);
        m.put("c", new BigDecimal("0.100"));
        m.put("d", null);
        assertEquals("{\"a\":1,\"b\":[true,\"x\\\"y\"],\"c\":0.1,\"d\":null}", R2CanonicalJson.canonical(m));
        Map<String, Object> nested = new TreeMap<>();
        Map<String, Object> z = new LinkedHashMap<>(); z.put("b", 2); z.put("a", 1);
        nested.put("z", z); nested.put("中", "文\n\t\u0001");
        assertEquals("{\"z\":{\"a\":1,\"b\":2},\"中\":\"文\\n\\t\\u0001\"}", R2CanonicalJson.canonical(nested));
    }

    @Test
    void decimalRules() {
        assertEquals("0.1", R2CanonicalJson.decimal(new BigDecimal("0.100")));
        assertEquals("1000", R2CanonicalJson.decimal(new BigDecimal("1000.00")));
        assertEquals("0", R2CanonicalJson.decimal(new BigDecimal("0.000")));
        assertEquals("1000", R2CanonicalJson.decimal(new BigDecimal("1E+3")));
        assertEquals("-2.5", R2CanonicalJson.decimal(new BigDecimal("-2.500")));
    }

    @Test
    void shaMatchesCanonicalText() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("x", "y"); m.put("n", 12);
        assertEquals(ResearchSupport.sha256Hex(R2CanonicalJson.canonical(m)), R2CanonicalJson.sha256(m));
    }
}
