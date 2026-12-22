package com.hakira.ledger.trade.dto.strategy;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** PHASE2-13 策略运行结果发布请求（由 trade-sim/publish_strategy.py 调用）。 */
@Schema(description = "PHASE2-13 策略运行结果发布：汇总 + equity/fills/decisions/latestSignal")
@Data
public class StrategyRunPublishRequest {
    @Schema(description = "运行 ID（可空；空则生成 SR-...）", example = "BT-etf_momentum-120-20261214")
    private String runId;
    @Schema(description = "策略名", example = "etf_momentum")
    private String strategy;
    @Schema(description = "显示名", example = "ETF 动量轮动")
    private String label;
    @Schema(description = "模式：BACKTEST（默认）/ PAPER")
    private String mode;
    @Schema(description = "窗口 {start,end,trading_days}")
    private Map<String, Object> window;
    @Schema(description = "基准指数代码", example = "000300")
    private String benchmarkCode;
    @Schema(description = "初始资金")
    private BigDecimal initialCash;
    @Schema(description = "策略参数（原样存 params_json）")
    private Map<String, Object> params;
    @Schema(description = "summary.json 原样内容（汇总指标）")
    private Map<String, Object> summary;
    @Schema(description = "净值序列：[{date,equity,cash,strategyNav,benchmarkNav,benchmarkClose,exposure}]")
    private List<Map<String, Object>> equity;
    @Schema(description = "成交列表")
    private List<Map<String, Object>> fills;
    @Schema(description = "决策列表（含 rebalance_signal/buy/sell 等）")
    private List<Map<String, Object>> decisions;
    @Schema(description = "最新信号")
    private Map<String, Object> latestSignal;
}
