package com.hakira.ledger.quant.research.r2.support;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** PHASE3-08 R2 只读配置。 */
@Component
public class R2Config {
    @Value("${quant.research.factor-panel.max-universe-size:6000}")
    private int maxPanelUniverseSize = 6000;

    @Value("${quant.research.r2.enabled:true}")
    private boolean enabled = true;

    public int getMaxPanelUniverseSize() { return maxPanelUniverseSize; }
    public boolean isEnabled() { return enabled; }
}
