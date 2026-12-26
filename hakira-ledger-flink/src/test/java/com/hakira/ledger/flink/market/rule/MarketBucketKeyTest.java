package com.hakira.ledger.flink.market.rule;

import com.hakira.ledger.flink.job.FlinkTime;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** B2 §5.7 桶：上海自然日对齐 + 240m/60m/1440m；occurrenceKey = rule@ver|QB:subject:startEpochSec。 */
class MarketBucketKeyTest {
    private static final ZoneId SH = ZoneId.of("Asia/Shanghai");
    private static long ms(int h, int m, int s) {
        return LocalDateTime.of(2026, 12, 28, h, m, s).atZone(SH).toInstant().toEpochMilli();
    }

    @Test
    void bucket240mAt1030Is0800To1200() {
        MarketBucketKey.Bucket b = MarketBucketKey.bucket(ms(10, 30, 0), 240);
        assertEquals(FlinkTime.formatEpochMs(ms(8, 0, 0)), b.startDb);
        assertEquals(FlinkTime.formatEpochMs(ms(12, 0, 0)), b.endDb);
        assertEquals(ms(8, 0, 0) / 1000L, b.startEpochSec);
        assertEquals(ms(12, 0, 0) / 1000L, b.endEpochSec);
        assertEquals(240, b.minutes);
    }

    @Test
    void bucket60mAndBoundary() {
        MarketBucketKey.Bucket b = MarketBucketKey.bucket(ms(10, 59, 59), 60);
        assertEquals(FlinkTime.formatEpochMs(ms(10, 0, 0)), b.startDb);
        assertEquals(FlinkTime.formatEpochMs(ms(11, 0, 0)), b.endDb);
        MarketBucketKey.Bucket b2 = MarketBucketKey.bucket(ms(11, 0, 0), 60);
        assertEquals(FlinkTime.formatEpochMs(ms(11, 0, 0)), b2.startDb);
        MarketBucketKey.Bucket b3 = MarketBucketKey.bucket(ms(23, 59, 59), 240);
        assertEquals(FlinkTime.formatEpochMs(ms(20, 0, 0)), b3.startDb);
        assertEquals(FlinkTime.formatEpochMs(ms(0, 0, 0) + 86_400_000L), b3.endDb, "bucket ends at next Shanghai midnight");
    }

    @Test
    void dailyBucketCoversShanghaiNaturalDay() {
        MarketBucketKey.Bucket b = MarketBucketKey.bucket(ms(0, 0, 0), 1440);
        assertEquals(FlinkTime.formatEpochMs(ms(0, 0, 0)), b.startDb);
        assertEquals(FlinkTime.formatEpochMs(ms(0, 0, 0) + 86_400_000L), b.endDb);
    }

    @Test
    void occurrenceKeyFormat() {
        assertEquals("QUOTE_DAILY_MOVE@1.0|QB:600000:1700000000",
                MarketBucketKey.occurrenceKey("QUOTE_DAILY_MOVE", "1.0", "600000", 1700000000L));
    }
}
