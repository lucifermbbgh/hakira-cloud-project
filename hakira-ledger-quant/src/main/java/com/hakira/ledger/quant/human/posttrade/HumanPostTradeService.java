package com.hakira.ledger.quant.human.posttrade;

import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.attribution.brinson.BrinsonAttributionService;
import com.hakira.ledger.quant.evaluation.v2.EvaluationV2Service;
import com.hakira.ledger.quant.human.HumanGlossary;
import com.hakira.ledger.quant.human.HumanTextFormatter;
import com.hakira.ledger.quant.tca.TcaService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** PHASE3-15: convert existing machine evaluation outputs into a question-oriented Chinese post-trade view.
 * Read-only; never creates calculations that are not already in the PHASE3-12 services. */
@Service
@RequiredArgsConstructor
public class HumanPostTradeService {
    private static final List<String> FEEDBACK_METRICS = List.of("FB_WIN_RATE_20D", "FB_NET_PNL_20D", "FB_LOSS_STREAK");
    private final EvaluationV2Service evaluationV2Service;
    private final BrinsonAttributionService brinsonAttributionService;
    private final TcaService tcaService;
    private final JdbcTemplate jdbcTemplate;

    public Map<String, Object> view(String accountId, String fromDate, String toDate) {
        return view(accountId, fromDate, toDate, null);
    }

    public Map<String, Object> view(String accountId, String fromDate, String toDate, String benchmark) {
        String acc = accountId == null ? null : accountId.trim();
        if (acc == null || acc.isBlank()) throw new BizException(BizErrorCode.BIZ_ERROR, "交易账户编号必填");

        Map<String, Object> eval = evaluationV2Service.evaluate(acc, fromDate, toDate, "IDX-000300", BigDecimal.ZERO);
        String effectiveFrom = text(eval.get("fromDate"));
        String effectiveTo = text(eval.get("toDate"));
        // Human post-trade defaults: SIM-QTEST-03 uses the 100% IT服务 policy benchmark (PHASE3-18);
        // other accounts keep the med+semi default; raw Brinson still defaults to the old med/bank benchmark.
        String effectiveBenchmark = benchmark == null || benchmark.isBlank()
                ? ("SIM-QTEST-03".equals(acc)
                    ? BrinsonAttributionService.BENCHMARK_INTERNAL_EW_IT_SERV_100
                    : BrinsonAttributionService.BENCHMARK_INTERNAL_EW_MED_SEMI_50_50)
                : benchmark.trim();
        Map<String, Object> brinson = brinsonAttributionService.evaluate(acc, effectiveFrom, effectiveTo, effectiveBenchmark);
        Map<String, Object> tca = tcaService.summary(acc, effectiveFrom, effectiveTo, effectiveTo);
        ExperienceData experience = loadExperience();

        Set<String> seenWarnings = new LinkedHashSet<>();
        List<Map<String, Object>> allWarnings = new ArrayList<>();
        Map<String, Object> performance = performanceBlock(eval, allWarnings, seenWarnings);
        Map<String, Object> attribution = attributionBlock(brinson, allWarnings, seenWarnings);
        Map<String, Object> execution = executionBlock(tca, allWarnings, seenWarnings);
        Map<String, Object> expBlock = experienceBlock(experience, allWarnings, seenWarnings);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemaVersion", "human-posttrade-v1");
        out.put("stage", "post");
        out.put("accountId", acc);
        out.put("fromDate", effectiveFrom);
        out.put("toDate", effectiveTo);
        out.put("asOfDate", effectiveTo);
        out.put("title", "这段时间的交易评价");
        out.put("headline", performance.get("headline"));
        out.put("performance", performance);
        out.put("attribution", attribution);
        out.put("execution", execution);
        out.put("experience", expBlock);
        out.put("warnings", allWarnings);
        out.put("evidenceRefs", evidenceRefs(effectiveFrom, effectiveTo));
        out.put("technicalDetails", technical(eval, brinson, tca, experience));
        return out;
    }

    // ---------- performance ----------
    private Map<String, Object> performanceBlock(Map<String, Object> eval, List<Map<String,Object>> warnings, Set<String> seen) {
        Map<String, Object> metrics = map(eval.get("metrics"));
        int sampleDays = intOf(metrics.get("sampleDays"));
        if (sampleDays == 0) sampleDays = intOf(eval.get("sampleDays"));
        String sample = sampleDays > 0 ? sampleDays + " 个交易日" : "未提供交易日数";
        List<Map<String,Object>> metricList = new ArrayList<>();
        metricList.add(metric("timeWeightedReturn", "时间加权收益", pct(metrics.get("twr"), 4), "剔除资金进出时点影响后的期间收益", true, sample, "EV-1"));
        metricList.add(metric("maxDrawdown", "最大回撤", pct(metrics.get("maxDrawdown"), 4), "期间从高点到低点的最大跌幅", true, sample, "EV-1"));
        metricList.add(metric("excessReturn", "相对基准超额", pp(metrics.get("excessReturn"), 2), "组合收益减同期基准收益", true, sample, "EV-1"));
        metricList.add(metric("annualizedReturn", "年化收益率", pct(metrics.get("annualizedReturn"), 4), "按252个交易日折算的年化收益；短样本只作信息性展示", false, sample, "EV-1"));
        metricList.add(metric("annualizedVolatility", "年化波动率", pct(metrics.get("annualizedVolatility"), 4), "组合收益的波动程度", false, sample, "EV-1"));
        metricList.add(metric("sharpeRatio", "夏普比率", fixed(metrics.get("sharpeRatio"), 4), "每承担一单位波动获得的超额回报，越高越好", false, sample, "EV-1"));
        metricList.add(metric("sortinoRatio", "索提诺比率", fixed(metrics.get("sortinoRatio"), 4), "只考虑下行波动后的风险回报", false, sample, "EV-1"));
        metricList.add(metric("calmarRatio", "卡尔玛比率", fixed(metrics.get("calmarRatio"), 4), "年化收益与最大回撤的比值", false, sample, "EV-1"));
        metricList.add(metric("maxDrawdownDurationDays", "最大回撤持续", intText(metrics.get("maxDrawdownDurationDays"), "个交易日"), "从高点到恢复或结束持续的交易日数", false, sample, "EV-1"));
        metricList.add(metric("benchmarkTwr", "同期基准收益", pct(metrics.get("benchmarkTwr"), 4), "同期沪深300的收益", false, sample, "EV-1"));
        metricList.add(metric("annualizedExcessReturn", "年化超额收益", pct(metrics.get("annualizedExcessReturn"), 4), "年化后的相对基准超额收益；短样本只作信息性展示", false, sample, "EV-1"));
        metricList.add(metric("trackingErrorAnnualized", "年化跟踪误差", pct(metrics.get("trackingErrorAnnualized"), 4), "组合相对基准差异的波动程度", false, sample, "EV-1"));
        metricList.add(metric("informationRatio", "信息比率", fixed(metrics.get("informationRatio"), 4), "每单位跟踪误差获得的超额回报", false, sample, "EV-1"));

        Map<String,Object> dq = map(eval.get("dataQuality"));
        boolean cashOk = Boolean.TRUE.equals(dq.get("cashReconciles"));
        String dqText = "现金重建" + (cashOk ? "与账户一致" : "存在差异，请先核对") + "；价格缺失 " + intOf(dq.get("priceMissingCount")) + " 条；停牌沿用上一可得收盘 " + intOf(dq.get("carriedForwardCloseCount")) + " 条；基准缺失 " + intOf(dq.get("benchmarkMissingCount")) + " 条；成交 " + intOf(dq.get("fillCount")) + " 笔。";
        List<Map<String,Object>> w = translatedWarnings(eval.get("warnings"), "组合表现", warnings, seen);
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("title", "一、这段时间表现");
        out.put("headline", performanceHeadline(eval, metrics, sampleDays));
        out.put("primaryMetrics", metricList.stream().filter(x -> Boolean.TRUE.equals(x.get("primary"))).toList());
        out.put("metrics", metricList);
        out.put("sampleText", sample);
        out.put("dataQualityText", dqText);
        out.put("warnings", w);
        return out;
    }

    private String performanceHeadline(Map<String,Object> eval, Map<String,Object> metrics, int days) {
        String f = text(eval.get("fromDate")); String t = text(eval.get("toDate"));
        BigDecimal excess = num(metrics.get("excessReturn"));
        String compare = excess == null ? "无法比较基准" : (excess.signum() >= 0 ? "跑赢基准 " : "落后基准 ") + pp(excess == null ? null : excess.abs(), 2);
        return (f == null || t == null ? "" : f + " 至 " + t + "：") +
                "时间加权收益 " + pct(metrics.get("twr"), 2) + "，最大回撤 " + pct(metrics.get("maxDrawdown"), 2) +
                "；同期沪深300 " + pct(metrics.get("benchmarkTwr"), 2) + "，" + compare +
                "。仅 " + days + " 个交易日，短样本只作参考。";
    }

    // ---------- attribution ----------
    private Map<String,Object> attributionBlock(Map<String,Object> br, List<Map<String,Object>> warnings, Set<String> seen) {
        Map<String,Object> summary = map(br.get("summary"));
        Map<String,Object> bench = map(br.get("benchmark"));
        List<Map<String,Object>> sectors = listOfMaps(br.get("sectors"));
        List<Map<String,Object>> sm = new ArrayList<>();
        String cashDrag = null;
        BigDecimal cashWeight = null;
        for (Map<String,Object> sec : sectors) {
            String nm = text(sec.get("industryName")); if (nm == null) nm = text(sec.get("industryCode"));
            if ("CASH".equals(text(sec.get("industryCode"))) || "现金".equals(nm)) {
                cashDrag = pct(sec.get("totalEffect"), 2); cashWeight = num(sec.get("averagePortfolioWeight"));
            }
            Map<String,Object> row = new LinkedHashMap<>();
            row.put("name", nm == null ? "未分类" : nm);
            row.put("weightContribution", pct(sec.get("allocationEffect"), 2));
            row.put("selectionContribution", pct(sec.get("selectionEffect"), 2));
            row.put("interactionContribution", pct(sec.get("interactionEffect"), 2));
            row.put("totalContribution", pct(sec.get("totalEffect"), 2));
            row.put("averagePortfolioWeight", pct(sec.get("averagePortfolioWeight"), 2));
            row.put("averageBenchmarkWeight", pct(sec.get("averageBenchmarkWeight"), 2));
            sm.add(row);
        }
        List<Map<String,Object>> metricList = new ArrayList<>();
        metricList.add(metric("industryWeightContribution", "行业配置贡献", pct(summary.get("allocationEffect"), 2), "超配或低配行业相对基准带来的贡献", true, "", "EV-2"));
        metricList.add(metric("stockSelectionContribution", "选股贡献", pct(summary.get("selectionEffect"), 2), "在行业内选出强于基准的股票带来的贡献", true, "", "EV-2"));
        metricList.add(metric("interactionContribution", "交互贡献", pct(summary.get("interactionEffect"), 2), "行业配置与选股同时作用的部分", true, "", "EV-2"));
        metricList.add(metric("dailyTotalContribution", "日度效应合计", pct(summary.get("totalEffect"), 2), "三项效应相加的结果；不等于复利累计超额", false, "", "EV-2"));
        metricList.add(metric("cumulativeExcess", "累计超额", pct(summary.get("excessReturnCompounded"), 2), "按复利口径的组合收益与基准收益之差", false, "", "EV-2"));
        metricList.add(metric("linkingGap", "累计与日度合计差额", pct(summary.get("linkingGap"), 2), "复利累计超额与日度效应合计的差异", false, "", "EV-2"));
        metricList.add(metric("cashDrag", "现金拖累", cashDrag == null ? "未提供" : cashDrag, "未投入资金对相对基准表现的拖累", false, "", "EV-2"));
        List<Map<String,Object>> w = translatedWarnings(br.get("warnings"), "行业归因", warnings, seen);
        String used = br.get("usedFromDate") + " 至 " + br.get("usedToDate");
        Map<String,Object> dq = map(br.get("dataQuality"));
        String coverage = "实际归因 " + intOf(dq.get("daysUsed")) + " 个交易日（" + used + "）";
        if (intOf(dq.get("daysRequested")) > intOf(dq.get("daysUsed"))) coverage += "；第一天因没有上一日持仓未纳入";
        BigDecimal weight = cashWeight == null ? null : cashWeight;
        String benchName = text(bench.get("benchmarkName"));
        String head = "按" + (benchName == null ? "内部参考基准" : benchName) + "，行业配置贡献 " + pct(summary.get("allocationEffect"), 2) +
                "，选股贡献 " + pct(summary.get("selectionEffect"), 2) + "，交互贡献 " + pct(summary.get("interactionEffect"), 2) +
                "；平均现金仓位 " + pct(weight, 1) + "，现金拖累 " + (cashDrag == null ? "未提供" : cashDrag) + "。";
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("title", "二、钱从哪里来");
        out.put("headline", head);
        out.put("primaryMetrics", metricList.stream().filter(x -> Boolean.TRUE.equals(x.get("primary"))).toList());
        out.put("metrics", metricList);
        out.put("sectors", sm);
        out.put("coverageText", coverage);
        out.put("benchmarkText", text(bench.get("benchmarkName")));
        out.put("methodText", "归因按行业配置、选股、交互三项拆分；使用前一日收盘持仓与现金权重，归因收益为毛收益，未扣交易费用，行业名单为静态研究池。");
        out.put("warnings", w);
        return out;
    }

    // ---------- execution ----------
    private Map<String,Object> executionBlock(Map<String,Object> tca, List<Map<String,Object>> warnings, Set<String> seen) {
        Map<String,Object> ov = map(tca.get("overview"));
        Map<String,Object> slip = map(tca.get("slippage"));
        List<Map<String,Object>> policies = listOfMaps(tca.get("byPolicy"));
        List<Map<String,Object>> pOut = new ArrayList<>();
        for (Map<String,Object> p : policies) {
            String pol = text(p.get("policy"));
            String label = policyLabel(pol);
            String slipText;
            if ("NEXT_OPEN".equals(pol)) {
                slipText = fixed(p.get("qtyWeightedAverageSlippageBps"), 2) + " 个基点（对比当日开盘价）";
            } else if ("INTRADAY_BF".equals(pol)) {
                slipText = "无法判断（没有独立成交基准）";
            } else {
                slipText = "无法判断（不属于常规执行方式，未纳入滑点统计）";
            }
            Map<String,Object> x = new LinkedHashMap<>();
            x.put("label", label);
            x.put("orderCount", p.get("orderCount"));
            x.put("filledOrderCount", p.get("filledOrderCount"));
            x.put("cancelledOrderCount", p.get("cancelledOrderCount"));
            x.put("orderFillRate", pct(p.get("orderFillRate"), 2));
            x.put("quantityFillRate", pct(p.get("quantityFillRate"), 2));
            x.put("feeAmount", fmtMoney(p.get("feeAmount")));
            x.put("slippageText", slipText);
            pOut.add(x);
        }
        String slipText = "下一交易日开盘成交 " + intText(slip.get("comparableOrderCount"), "笔") + "，对比当日开盘价的数量加权平均滑点 " + fixed(slip.get("qtyWeightedAverageSlippageBps"), 2) + " 个基点；历史盘中回补成交没有独立成交基准，无法判断滑点。";
        String over = "策略订单 " + intOf(ov.get("orderCount")) + " 笔，其中成交 " + intOf(ov.get("filledOrderCount")) + " 笔、撤单 " + intOf(ov.get("cancelledOrderCount")) +
                " 笔；成单率 " + pct(ov.get("orderFillRate"), 2) + "，数量成交率 " + pct(ov.get("quantityFillRate"), 2) +
                "；费用 " + fmtMoney(ov.get("feeAmount")) + "，换手 " + fixed(ov.get("turnoverRate"), 2) + " 倍。";
        List<Map<String,Object>> metricList = new ArrayList<>();
        metricList.add(metric("orderFillRate", "成单率", pct(ov.get("orderFillRate"), 2), "已成交委托笔数占全部策略委托的比例", true, "", "EV-3"));
        metricList.add(metric("quantityFillRate", "数量成交率", pct(ov.get("quantityFillRate"), 2), "实际成交数量占委托数量的比例", true, "", "EV-3"));
        metricList.add(metric("turnoverRate", "换手率", fixed(ov.get("turnoverRate"), 2) + " 倍", "买卖成交总额相对平均日权益的倍数；未年化", true, "", "EV-3"));
        metricList.add(metric("feeAmount", "交易费用", fmtMoney(ov.get("feeAmount")), "本次区间的佣金、印花税和过户费合计", false, "", "EV-3"));
        metricList.add(metric("buyPlanFillRate", "买入计划达成率", pct(ov.get("buyPlanFillRate"), 2), "实际买入数量占计划买入数量的比例", false, "", "EV-3"));
        metricList.add(metric("qtyWeightedAverageSlippageBps", "平均滑点", fixed(ov.get("qtyWeightedAverageSlippageBps"), 2) + " 个基点", "按成交量加权的成交价相对基准价的偏差", false, "", "EV-3"));
        List<Map<String,Object>> w = translatedWarnings(tca.get("warnings"), "执行质量", warnings, seen);
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("title", "三、执行质量");
        out.put("headline", over + " " + slipText);
        out.put("primaryMetrics", metricList.stream().filter(x -> Boolean.TRUE.equals(x.get("primary"))).toList());
        out.put("metrics", metricList);
        out.put("policySummaries", pOut);
        out.put("note", "决策参考价到开盘价的变动含信号产生后的价格变化，不是执行滑点；委托状态为当前快照，不是历史时点状态。");
        out.put("warnings", w);
        return out;
    }

    // ---------- experience ----------
    private Map<String,Object> experienceBlock(ExperienceData data, List<Map<String,Object>> warnings, Set<String> seen) {
        List<Map<String,Object>> details = new ArrayList<>();
        int coverageOk = 0; Long coverageTotal = null; BigDecimal coverageRatio = null;
        for (String code : FEEDBACK_METRICS) {
            HumanGlossary.Term term = HumanGlossary.requireMetric(code);
            ValidationView v = data.validations().get(code);
            HorizonView h5 = v == null ? null : v.horizon(5);
            HorizonView h20 = v == null ? null : v.horizon(20);
            PanelView p = data.panels().get(code);
            Map<String,Object> d = new LinkedHashMap<>();
            d.put("label", term.label());
            d.put("description", term.description());
            if (v == null) {
                d.put("statusText", "尚未验证");
                d.put("summaryText", "没有找到该反馈指标的验证结果。");
                d.put("usableForDecision", false);
            } else {
                boolean ok = "ADEQUATE".equals(v.sampleStatus());
                d.put("statusText", ok ? "样本达标" : "证据不足");
                d.put("summaryText", v.dateFrom() + " 至 " + v.dateTo() + " 的反馈记录；总体验证仍为" + (ok ? "样本达标，尚需按规则晋级" : "证据不足，只作研究观察，不用于下一步买入") + "。");
                d.put("usableForDecision", false);
                if (h5 != null) d.put("h5SignalText", "未来5日排序相关 " + fixed(h5.meanRankIC(), 4) + "，有效样本 " + h5.nDates() + " 日 / " + h5.nObs() + " 条");
                if (h20 != null) d.put("h20Text", h20.nDates() == 0 ? "20日观察尚无结果（还没有足够的后续行情）" : "20日排序相关 " + fixed(h20.meanRankIC(), 4) + "，有效样本 " + h20.nDates() + " 日 / " + h20.nObs() + " 条");
            }
            if (p != null) {
                d.put("coverageText", "有反馈值的股票占全部样本的 " + pct(p.coverageRatio(), 2) + "（" + p.okCount() + " / " + p.rowCount() + "）");
                coverageRatio = p.coverageRatio(); coverageOk = (int) p.okCount(); coverageTotal = p.rowCount();
            } else d.put("coverageText", "未找到该反馈指标的样本覆盖统计。");
            d.put("evidenceRef", "EV-4");
            details.add(d);
        }
        boolean allInsuff = !data.validations().isEmpty() && data.validations().values().stream().allMatch(v -> "INSUFFICIENT".equals(v.sampleStatus()));
        String h5Sentence = "5 日观察";
        for (Map<String,Object> detail : details) { Object h = detail.get("h5SignalText"); if (h != null) { h5Sentence = String.valueOf(h); break; } }
        String headline = allInsuff ? "反馈经验目前证据不足：有反馈值的股票仅占 " + pct(coverageRatio, 2) + "，" + h5Sentence + "，20 日观察尚无结果；本轮不用于下一笔买入。" : (data.validations().isEmpty() ? "暂时没有可用的反馈因子验证结果。" : "已找到反馈因子验证结果；是否用于下一笔买入按验证与规则晋级审批为准。");
        List<Map<String,Object>> w = new ArrayList<>();
        if (allInsuff) addWarning(w, "反馈经验", "info", "反馈因子证据不足，本次不用于买入判断。", "等更多前瞻样本并完成独立验证后再评审。", warnings, seen);
        addWarning(w, "反馈经验", "info", "因子验证里“计算完成”只表示任务成功，不等于“因子有效”。", "看结论状态和样本量，不要只看任务是否完成。", warnings, seen);
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("title", "四、哪些交易经验可用");
        out.put("headline", headline);
        out.put("statusText", allInsuff ? "证据不足" : "有待复核");
        out.put("usableForDecision", false);
        out.put("details", details);
        out.put("warnings", w);
        return out;
    }

    // ---------- validation data ----------
    private ExperienceData loadExperience() {
        List<Map<String,Object>> validations = jdbcTemplate.queryForList(
                "SELECT validation_id,metric_code,date_from,date_to,sample_status,status,warnings_json,limitations_json,created_at " +
                "FROM quant_factor_validation WHERE metric_code IN ('FB_WIN_RATE_20D','FB_NET_PNL_20D','FB_LOSS_STREAK') AND status='SUCCESS' " +
                "ORDER BY created_at DESC, validation_id DESC");
        Map<String, ValidationView> vm = new LinkedHashMap<>();
        for (Map<String,Object> r : validations) {
            String code = text(r.get("metric_code")); if (code == null || vm.containsKey(code)) continue;
            vm.put(code, new ValidationView(text(r.get("validation_id")), code, text(r.get("sample_status")), text(r.get("date_from")), text(r.get("date_to")), new LinkedHashMap<>()));
        }
        if (!vm.isEmpty()) {
            List<String> ids = new ArrayList<>(vm.keySet().stream().map(c -> vm.get(c).validationId()).toList());
            StringBuilder in = new StringBuilder();
            for (int i=0;i<ids.size();i++) { if (i>0) in.append(','); in.append('?'); }
            List<Map<String,Object>> hs = jdbcTemplate.queryForList(
                    "SELECT validation_id,horizon_days,n_dates,n_obs,mean_rank_ic,rank_icir,sample_status FROM quant_factor_validation_horizon WHERE validation_id IN (" + in + ")",
                    ids.toArray());
            Map<String,ValidationView> byId = new LinkedHashMap<>(); vm.values().forEach(v->byId.put(v.validationId(),v));
            for (Map<String,Object> h : hs) {
                ValidationView v = byId.get(text(h.get("validation_id"))); if (v == null) continue;
                int hd = intOf(h.get("horizon_days"));
                v.horizons().put(hd, new HorizonView(hd, intOf(h.get("n_dates")), longOf(h.get("n_obs")), num(h.get("mean_rank_ic")), num(h.get("rank_icir")), text(h.get("sample_status"))));
            }
        }
        List<Map<String,Object>> panels = jdbcTemplate.queryForList(
                "SELECT metric_code,trade_day_count,universe_size,row_count,ok_count,missing_count,coverage_ratio,created_at " +
                "FROM quant_factor_panel WHERE metric_code IN ('FB_WIN_RATE_20D','FB_NET_PNL_20D','FB_LOSS_STREAK') ORDER BY created_at DESC, panel_id DESC");
        Map<String, PanelView> pm = new LinkedHashMap<>();
        for (Map<String,Object> p : panels) {
            String code = text(p.get("metric_code")); if (code == null || pm.containsKey(code)) continue;
            pm.put(code, new PanelView(code, longOf(p.get("ok_count")), longOf(p.get("row_count")), num(p.get("coverage_ratio")), intOf(p.get("trade_day_count")), intOf(p.get("universe_size"))));
        }
        return new ExperienceData(vm, pm);
    }

    // ---------- warnings/evidence/technical ----------
    private List<Map<String,Object>> translatedWarnings(Object rawObj, String source, List<Map<String,Object>> all, Set<String> seen) {
        List<Map<String,Object>> out = new ArrayList<>();
        if (rawObj instanceof List<?> list) {
            for (Object r : list) {
                String raw = String.valueOf(r); String code = raw.split(":",2)[0].trim();
                String[] t = warningText(code);
                addWarning(out, source, "info", t[0], t[1], all, seen);
            }
        }
        return out;
    }
    private void addWarning(List<Map<String,Object>> out, String source, String level, String text, String whatToDo, List<Map<String,Object>> all, Set<String> seen) {
        String key = source + "|" + text;
        if (!seen.add(key)) return;
        Map<String,Object> w = new LinkedHashMap<>(); w.put("source", source); w.put("level", level); w.put("text", text); w.put("whatToDo", whatToDo);
        out.add(w); all.add(w);
    }
    private String[] warningText(String code) {
        return switch (code) {
            case "RISK_FREE_RATE_ZERO_ASSUMED" -> new String[]{"无风险利率按 0 处理，夏普/索提诺等指标不含无风险收益。", "可在证据里查看原始假设；当前只作短样本参考。"};
            case "FROM_DATE_CLAMPED_TO_FIRST_FILL" -> new String[]{"评价开始日早于首笔成交日，已自动从首笔成交日开始评价。", "实际生效日期以页面显示的起止日为准，未使用未来数据。"};
            case "SUSPENDED_CLOSE_CARRIED_FORWARD" -> new String[]{"持仓股票停牌没有当日收盘时，按最近一个可得收盘延续估值，不补造当日价格。", "停牌期间收益按 0 处理；复牌后再按真实价格更新。"};
            case "PRE_CLOSE_FALLBACK_PRIOR_CLOSE" -> new String[]{"当日有收盘但 pre_close 为空时，用截至前一日最近可得收盘作为前收计算收益。", "不使用未来数据；原始 pre_close 空值保留在行情源。"};
            case "BENCHMARK_INTERNAL_NOT_OFFICIAL" -> new String[]{"归因基准是内部政策参考，不是官方指数或可交易产品。", "只用于诊断，不能当官方业绩基准。"};
            case "BENCHMARK_WEIGHTS_FIXED_50_50" -> new String[]{"归因基准按两个行业各 50% 等权，不代表市场真实权重。", "看归因时把行业权重差异当作配置假设。"};
            case "BENCHMARK_WEIGHTS_FIXED_IT_SERV_100" -> new String[]{"归因基准按 IT服务资格成员100%等权，不代表自由流通市值权重。", "看归因时把行业权重差异当作配置假设。"};
            case "INDUSTRY_MEMBERSHIP_STATIC" -> new String[]{"行业成员使用静态研究名单，早期日期可能存在分类偏差。", "不要把它当逐日时点行业名单。"};
            case "INDUSTRY_MEMBERSHIP_STATIC_IT_SERVICES" -> new String[]{"IT服务基准成员使用已发布的静态研究快照（108只），不是逐日时点行业名单。", "早期日期可能存在前视或分类偏差。"};
            case "BRINSON_RETURNS_GROSS_OF_FEES" -> new String[]{"归因收益没有扣除手续费；费用请看执行质量部分。", "不要把归因收益当账户净收益。"};
            case "RETURN_USES_PRE_CLOSE" -> new String[]{"行业收益按前收盘价计算，未考虑分红复权。", "如需精确比较，等待复权口径完善。"};
            case "ARITHMETIC_DAILY_LINKING" -> new String[]{"三项效应按日相加，与复利累计超额存在少量差异。", "不要将日度效应简单相加当复利超额。"};
            case "SHORT_SAMPLE_DIAGNOSTIC_ONLY" -> new String[]{"观察期较短，只作诊断，不能预测未来。", "积累更多交易样本后再下结论。"};
            case "FIRST_DAY_EXCLUDED_NO_OPENING_HOLDINGS", "NO_OPENING_HOLDINGS_FIRST_DAY_EXCLUDED" -> new String[]{"第一天没有上一日持仓可作期初，因此未纳入归因。", "实际归因使用从有期初持仓的日期开始。"};
            case "INTRADAY_BF_NO_INDEPENDENT_BENCHMARK" -> new String[]{"历史盘中回补成交没有独立成交基准，无法判断滑点。", "把这项滑点当“无法判断”，不要当 0。"};
            case "UNCLASSIFIED_POLICY_EXCLUDED_FROM_SLIPPAGE" -> new String[]{"未分类订单没有纳入滑点统计。", "详情里查看未分类订单列表。"};
            case "CURRENT_ORDER_STATUS_NOT_RECONSTRUCTED_HISTORICALLY" -> new String[]{"委托状态采用当前快照，不是当时的历史状态。", "历史复核时同时查看成交与流水证据。"};
            case "DECISION_REFERENCE_MOVE_IS_NOT_EXECUTION_SLIPPAGE" -> new String[]{"决策参考价到开盘价的变化含信号后行情，不是执行滑点。", "不要把它当成交质量。"};
            case "TO_DATE_CLIPPED_TO_ASOF" -> new String[]{"结束日期已按数据截至日截断。", "查看有效截止日期。"};
            default -> {
                if (code.startsWith("NON_STRATEGY_ORDER_EXCLUDED_")) yield new String[]{"少量非策略订单未纳入执行质量统计。", "只统计策略订单。"};
                yield new String[]{"存在一项数据口径说明，原始说明已放在证据中。", "展开证据查看；不要忽略该限制。"};
            }
        };
    }

    private List<Map<String,Object>> evidenceRefs(String from, String to) {
        List<Map<String,Object>> e = new ArrayList<>();
        e.add(ev("EV-1", "组合风险评价底表", "由成交和日线重建的每日权益、时间加权收益、回撤和基准比较；区间 " + from + " 至 " + to));
        e.add(ev("EV-2", "行业配置与选股归因底表", "行业配置、选股、交互三项效应及行业贡献"));
        e.add(ev("EV-3", "交易执行质量底表", "策略委托、成交、费用、滑点与换手"));
        e.add(ev("EV-4", "反馈因子验证与样本覆盖底表", "反馈因子的验证状态、5日/20日观察和样本覆盖率"));
        return e;
    }
    private Map<String,Object> ev(String id,String label,String summary){ Map<String,Object> m=new LinkedHashMap<>(); m.put("id",id); m.put("label",label); m.put("summary",summary); return m; }
    private Map<String,Object> technical(Map<String,Object> eval, Map<String,Object> br, Map<String,Object> tc, ExperienceData exp) {
        Map<String,Object> t = new LinkedHashMap<>();
        t.put("sourceStandards", Map.of("evaluation", "EVAL_STD_V2", "attribution", "BRINSON_ATTRIBUTION_V1", "execution", "TCA_V1"));
        t.put("sourcePaths", Map.of("evaluation", "/quant/research/evaluations/v2/portfolio", "attribution", "/quant/research/attributions/brinson", "execution", "/quant/research/tca/summary", "experience", "/quant/research/factor-validations"));
        Map<String,Object> rw = new LinkedHashMap<>(); rw.put("evaluation", eval.get("warnings")); rw.put("attribution", br.get("warnings")); rw.put("execution", tc.get("warnings")); t.put("rawWarnings", rw);
        t.put("validationIds", exp.validations().values().stream().map(ValidationView::validationId).toList());
        t.put("validationMetricCodes", exp.validations().keySet());
        t.put("performanceInternal", eval.get("metrics"));
        t.put("attributionInternal", br.get("summary"));
        t.put("executionInternal", tc.get("overview"));
        return t;
    }

    // ---------- utility ----------
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object o){ return o instanceof Map<?,?> m ? (Map<String,Object>) m : new LinkedHashMap<>(); }
    @SuppressWarnings("unchecked") private static List<Map<String,Object>> listOfMaps(Object o){ return o instanceof List<?> l ? (List<Map<String,Object>>) l : List.of(); }
    private static String text(Object o){ return o==null ? null : String.valueOf(o); }
    private static BigDecimal num(Object o){ if(o==null) return null; if(o instanceof BigDecimal b) return b; try { return new BigDecimal(String.valueOf(o)); } catch(Exception e){ return null; } }
    private static int intOf(Object o){ BigDecimal b=num(o); return b==null?0:b.intValue(); }
    private static long longOf(Object o){ BigDecimal b=num(o); return b==null?0:b.longValue(); }
    private static String pct(Object o,int d){ BigDecimal b=num(o); return b==null?"暂无数据":HumanTextFormatter.pct(b,d); }
    private static String pp(Object o,int d){ BigDecimal b=num(o); if(b==null)return "暂无数据"; String s=HumanTextFormatter.pct(b,d); return s.replace("%"," 个百分点"); }
    private static String fixed(Object o,int d){ BigDecimal b=num(o); return b==null?"暂无数据":b.setScale(d,RoundingMode.HALF_UP).toPlainString(); }
    private static String intText(Object o,String suffix){ return o==null?"暂无数据":intOf(o)+" "+suffix; }
    private static String fmtMoney(Object o){ BigDecimal b=num(o); return b==null?"暂无数据":HumanTextFormatter.money(b); }
    private static String policyLabel(String p){ if("NEXT_OPEN".equals(p)) return "下一交易日开盘执行"; if("INTRADAY_BF".equals(p)) return "历史盘中回补成交"; if("UNCLASSIFIED_POLICY".equals(p)) return "未分类执行方式"; return "其他执行方式"; }
    private static Map<String,Object> metric(String key,String label,String value,String description,boolean primary,String sample,String evidenceRef){ Map<String,Object> m=new LinkedHashMap<>(); m.put("key",key); m.put("label",label); m.put("value",value); m.put("description",description); m.put("primary",primary); if(sample!=null&&!sample.isBlank())m.put("sampleText",sample); m.put("evidenceRef",evidenceRef); return m; }

    private record HorizonView(int horizon, int nDates, long nObs, BigDecimal meanRankIC, BigDecimal rankICIR, String sampleStatus) {}
    private record ValidationView(String validationId, String metricCode, String sampleStatus, String dateFrom, String dateTo, Map<Integer,HorizonView> horizons) { HorizonView horizon(int h){ return horizons.get(h); } }
    private record PanelView(String metricCode, long okCount, long rowCount, BigDecimal coverageRatio, int days, int universe) {}
    private record ExperienceData(Map<String,ValidationView> validations, Map<String,PanelView> panels) {}
}
