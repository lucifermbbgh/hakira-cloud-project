package com.hakira.ledger.spark.dataset;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 详设 v1.2 §4.2 行协议/固定向量；期望值由独立 Python hashlib 复算。 */
class ResearchDatasetChecksumTest {
    private static final LocalDate FROM = LocalDate.parse("2026-12-24");
    private static final LocalDate TO = LocalDate.parse("2026-12-25");

    private static ResearchDatasetRows.DailyBarRow daily600000() {
        return new ResearchDatasetRows.DailyBarRow("600000", TO,
                new BigDecimal("9.1000"), new BigDecimal("9.5000"), new BigDecimal("9.0000"),
                new BigDecimal("9.3000"), new BigDecimal("9.0500"), 123456L,
                new BigDecimal("1234567.89"), new BigDecimal("1.230000"), "NORMAL");
    }

    private static ResearchDatasetRows.DailyBarRow dailyNulls() {
        return new ResearchDatasetRows.DailyBarRow("600001", TO,
                null, null, null, null, null, null, null, null, null);
    }

    private static ResearchDatasetRows.CalendarRow cal(String d, String prev, String next, int open) {
        return new ResearchDatasetRows.CalendarRow(LocalDate.parse(d),
                prev == null ? null : LocalDate.parse(prev), next == null ? null : LocalDate.parse(next), open);
    }

    @Test
    void nullTokenIsBackslashN() {
        assertEquals("\\N", ResearchDatasetChecksum.NULL_TOKEN);
        assertEquals(2, ResearchDatasetChecksum.NULL_TOKEN.length());
        assertEquals("\\N", ResearchDatasetChecksum.decimal(null));
        assertEquals("\\N", ResearchDatasetChecksum.date(null));
        assertEquals("\\N", ResearchDatasetChecksum.number((Long) null));
    }

    @Test
    void dailyBarLineProtocolOrderScaleAndNull() {
        assertEquals("600000|2026-12-25|9.1000|9.5000|9.0000|9.3000|9.0500|123456|1234567.89|1.230000|NORMAL",
                ResearchDatasetChecksum.dailyBarLine(daily600000()));
        assertEquals("600001|2026-12-25|\\N|\\N|\\N|\\N|\\N|\\N|\\N|\\N|\\N",
                ResearchDatasetChecksum.dailyBarLine(dailyNulls()));
        // 数据库标度保留：scale 不能被静默压缩
        ResearchDatasetRows.DailyBarRow scale = new ResearchDatasetRows.DailyBarRow("000001", TO,
                new BigDecimal("1.1"), new BigDecimal("1.1000"), new BigDecimal("1.1000"),
                new BigDecimal("1.1000"), null, 0L, new BigDecimal("0.00"), null, "SUSPENDED");
        assertEquals("000001|2026-12-25|1.1|1.1000|1.1000|1.1000|\\N|0|0.00|\\N|SUSPENDED",
                ResearchDatasetChecksum.dailyBarLine(scale));
    }

    @Test
    void calendarAndIndexBarLines() {
        assertEquals("2026-12-24|2026-12-23|2026-12-25|1",
                ResearchDatasetChecksum.calendarLine(cal("2026-12-24", "2026-12-23", "2026-12-25", 1)));
        assertEquals("2026-12-25|\\N|\\N|0",
                ResearchDatasetChecksum.calendarLine(cal("2026-12-25", null, null, 0)));
        ResearchDatasetRows.IndexBarRow idx = new ResearchDatasetRows.IndexBarRow("000300", TO,
                new BigDecimal("3.8000"), new BigDecimal("3.9000"), new BigDecimal("3.7900"),
                new BigDecimal("3.8500"), 1000000L, new BigDecimal("3850000.00"));
        assertEquals("000300|2026-12-25|3.8000|3.9000|3.7900|3.8500|1000000|3850000.00",
                ResearchDatasetChecksum.indexBarLine(idx));
    }

    @Test
    void componentHasherFixedVectorsIncludingEmptyRange() {
        ResearchDatasetChecksum.ComponentHasher calHasher =
                ResearchDatasetChecksum.hasher(ResearchDatasetConstants.TYPE_CALENDAR, FROM, TO);
        calHasher.addCalendar(cal("2026-12-24", "2026-12-23", "2026-12-25", 1));
        calHasher.addCalendar(cal("2026-12-25", "2026-12-24", "2026-12-28", 1));
        assertEquals("53867aebb1f3f7d3ac49fbb51555364b9b6ddf3c19a38d554a3ebcfef390f263", calHasher.hex());

        ResearchDatasetChecksum.ComponentHasher dailyHasher =
                ResearchDatasetChecksum.hasher(ResearchDatasetConstants.TYPE_DAILY_BAR, FROM, TO);
        dailyHasher.addDailyBar(daily600000());
        dailyHasher.addDailyBar(dailyNulls());
        assertEquals("e1ff5d3a1b576918ead8a93c4fbefe31361119637b9f92b5abfbf01c1a42edc7", dailyHasher.hex());

        ResearchDatasetChecksum.ComponentHasher idxHasher =
                ResearchDatasetChecksum.hasher(ResearchDatasetConstants.TYPE_INDEX_BAR, FROM, TO);
        idxHasher.addIndexBar(new ResearchDatasetRows.IndexBarRow("000300", TO,
                new BigDecimal("3.8000"), new BigDecimal("3.9000"), new BigDecimal("3.7900"),
                new BigDecimal("3.8500"), 1000000L, new BigDecimal("3850000.00")));
        assertEquals("0b2abea96f7342b130b5113a67f848268f40442b6dc575075b6da50b80d6d343", idxHasher.hex());

        ResearchDatasetChecksum.ComponentHasher empty =
                ResearchDatasetChecksum.hasher(ResearchDatasetConstants.TYPE_CALENDAR, FROM, TO);
        assertEquals("69fd2a74a16aefad535ec81ddbd57967ec5b65062a22fd9c522f5db59f6c6b4e", empty.hex());
        assertEquals("RESEARCH_DS_COMPONENT_V1|MARKET_CALENDAR|2026-12-24|2026-12-25",
                ResearchDatasetChecksum.componentHeader("MARKET_CALENDAR", FROM, TO));
    }

    @Test
    void overallChecksumFixedVectorAndSortsComponentTypes() {
        String cal = "53867aebb1f3f7d3ac49fbb51555364b9b6ddf3c19a38d554a3ebcfef390f263";
        String daily = "e1ff5d3a1b576918ead8a93c4fbefe31361119637b9f92b5abfbf01c1a42edc7";
        String idx = "0b2abea96f7342b130b5113a67f848268f40442b6dc575075b6da50b80d6d343";
        List<ResearchDatasetChecksum.ComponentHash> unordered = List.of(
                new ResearchDatasetChecksum.ComponentHash("MARKET_INDEX_BAR", 1, idx),
                new ResearchDatasetChecksum.ComponentHash("MARKET_DAILY_BAR", 2, daily),
                new ResearchDatasetChecksum.ComponentHash("MARKET_CALENDAR", 2, cal));
        String expectedText = "RESEARCH_DATASET_V1\n" +
                "datasetCode=MARKET_DAILY_STOCK\n" +
                "scope=CN_A_SHARE_STOCK\n" +
                "asOfDate=2026-12-25\n" +
                "dateFrom=2026-12-24\n" +
                "dateTo=2026-12-25\n" +
                "component|MARKET_CALENDAR|2|" + cal + "\n" +
                "component|MARKET_DAILY_BAR|2|" + daily + "\n" +
                "component|MARKET_INDEX_BAR|1|" + idx + "\n";
        assertEquals(expectedText, ResearchDatasetChecksum.overallText(TO, FROM, TO, unordered));
        assertEquals("e6ff251f6d02d68bddcb1e618d2bfbe2c493b26e5176d8f8fd3f2ddd8527c0df",
                ResearchDatasetChecksum.overallChecksum(TO, FROM, TO, unordered));
        // 相同内容重复计算稳定，component 输入顺序无关。
        assertEquals(ResearchDatasetChecksum.overallChecksum(TO, FROM, TO, List.copyOf(unordered)),
                ResearchDatasetChecksum.overallChecksum(TO, FROM, TO, unordered));
        assertTrue(expectedText.endsWith("\n"));
    }

    @Test
    void sha256HelperMatchesKnownDigest() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                ResearchDatasetChecksum.sha256Hex("abc"));
    }
}
