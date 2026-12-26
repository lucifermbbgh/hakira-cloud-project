package com.hakira.ledger.spark.job;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class EventChecksumTest {
    @Test
    void emptyRowsHashOfEmptyString() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", EventChecksum.compute(new ArrayList<>()));
    }

    @Test
    void orderDoesNotMatterAndNewlineJoins() {
        List<String[]> a = new ArrayList<>();
        a.add(new String[]{"b", "h2"});
        a.add(new String[]{"a", "h1"});
        List<String[]> b = new ArrayList<>();
        b.add(new String[]{"a", "h1"});
        b.add(new String[]{"b", "h2"});
        String expected = EventChecksum.sha256Hex("a|h1\nb|h2".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(expected, EventChecksum.compute(a));
        assertEquals(expected, EventChecksum.compute(b));
    }

    @Test
    void hashChangesWhenPayloadHashChanges() {
        String x = EventChecksum.compute(java.util.Collections.singletonList(new String[]{"a", "h1"}));
        String y = EventChecksum.compute(java.util.Collections.singletonList(new String[]{"a", "h2"}));
        assertNotEquals(x, y);
    }
}
