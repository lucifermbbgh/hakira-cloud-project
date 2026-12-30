package com.hakira.ledger.quant.human;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class HumanGlossaryTest {
    @Test
    void glossaryHasVersionAndAllBriefFactorsAreTranslated() {
        Map<String, Object> c = HumanGlossary.catalog();
        assertEquals("HUMAN_VIEW_BOOK_V1", c.get("version"));
        for (String code : new String[]{"TREND_STRENGTH","ROC20","VOL20","AMT20","RSI14",
                "TREND_STRENGTH_HFQ","ROC20_HFQ","VOL20_HFQ","AMT20_HFQ","RSI14_HFQ",
                "FB_WIN_RATE_20D","FB_NET_PNL_20D","FB_LOSS_STREAK"}) {
            HumanGlossary.Term t = HumanGlossary.metric(code);
            assertNotNull(t, code);
            assertNotNull(t.label()); assertFalse(t.label().contains(code));
            assertNotNull(t.description()); assertNotNull(t.unit());
        }
    }

    @Test
    void requiredStatusesAndExitReasonsHaveChineseLabels() {
        assertEquals("草稿", HumanGlossary.statusLabel("DRAFT"));
        assertEquals("已确认", HumanGlossary.statusLabel("CONFIRMED"));
        assertEquals("已复盘", HumanGlossary.statusLabel("REVIEWED"));
        assertEquals("已闭合", HumanGlossary.statusLabel("CLOSED"));
        assertEquals("已取消", HumanGlossary.statusLabel("CANCELLED"));
        assertEquals("触发止损", HumanGlossary.exitReason("STOP_LOSS").label());
        assertEquals("证据不足", HumanGlossary.validationStatus("INSUFFICIENT").label());
        assertEquals("医药行业", HumanGlossary.industryLabel("SW21-MED"));
        assertEquals("半导体行业", HumanGlossary.industryLabel("SW21-SEMI"));
    }

    @Test
    void unknownMetricIsRejectedRatherThanLeaked() {
        assertThrows(IllegalArgumentException.class, () -> HumanGlossary.requireMetric("NO_SUCH_METRIC"));
        assertEquals("未识别状态", HumanGlossary.statusLabel("WHATEVER"));
    }
}
