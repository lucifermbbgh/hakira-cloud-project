package com.hakira.ledger.spark.r2;

import com.hakira.ledger.spark.r2.support.R2CanonicalJson;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** R2CanonicalJson 与 quant 对齐：key compareTo 升序、无空白、数组保序、数字/字符串转义规则。 */
class R2CanonicalJsonTest {
    @Test
    void sortsKeysRecursivelyAndPreservesArrayOrder() {
        assertEquals("{\"a\":{\"y\":[true,\"x\"],\"z\":null},\"b\":1}",
                R2CanonicalJson.canonicalJson("{\"b\":1,\"a\":{\"z\":null,\"y\":[true,\"x\"]}}"));
        assertEquals("[3,1,2]", R2CanonicalJson.canonicalJson("[3,1,2]"));
        assertEquals("{\"Z\":1,\"a\":2}", R2CanonicalJson.canonicalJson("{\"a\":2,\"Z\":1}"));
        assertEquals("null", R2CanonicalJson.canonicalJson(null));
        assertEquals("null", R2CanonicalJson.canonical(null));
    }

    @Test
    void normalizesJsonNumbersWithoutScientificNotation() {
        assertEquals("{\"a\":100,\"b\":1.5,\"c\":0}",
                R2CanonicalJson.canonicalJson("{\"b\":1.500,\"a\":1e2,\"c\":-0.0}"));
        assertEquals("{\"x\":0.00025}", R2CanonicalJson.canonicalJson("{\"x\":0.000250}"));
        assertEquals("-0.5", R2CanonicalJson.canonicalJson("-0.50"));
    }

    @Test
    void escapesOnlyRequiredCharactersAndKeepsNonAscii() {
        String json = "{\"s\":\"a\\\"b\\\\c\\n\\t\\u0001中/\"}";
        String expected = "{\"s\":\"a\\\"b\\\\c\\n\\t\\u0001中/\"}";
        assertEquals(expected, R2CanonicalJson.canonicalJson(json));
    }

    @Test
    void canonicalObjectUsesBigDecimalDoubleRuleAndSortedMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("w", new BigDecimal("1.500"));
        m.put("i", 1000);
        m.put("s", "中");
        m.put("n", null);
        m.put("arr", List.of(2, 1));
        assertEquals("{\"arr\":[2,1],\"i\":1000,\"n\":null,\"s\":\"中\",\"w\":1.5}",
                R2CanonicalJson.canonical(m));
    }

    @Test
    void invalidJsonAndNonFiniteNumbersRejected() {
        assertThrows(IllegalArgumentException.class, () -> R2CanonicalJson.canonicalJson("{bad"));
        assertThrows(IllegalArgumentException.class, () -> R2CanonicalJson.canonical(Double.NaN));
    }
}
