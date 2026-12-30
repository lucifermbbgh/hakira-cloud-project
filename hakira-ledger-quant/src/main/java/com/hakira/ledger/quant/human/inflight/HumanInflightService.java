package com.hakira.ledger.quant.human.inflight;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hakira.common.exception.BizErrorCode;
import com.hakira.common.exception.BizException;
import com.hakira.ledger.quant.human.HumanGlossary;
import com.hakira.ledger.quant.human.HumanTextFormatter;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-14: read-only, human-readable in-flight (T+1 disposition/review) view. */
@Service
@RequiredArgsConstructor
public class HumanInflightService {
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    public Map<String, Object> list(String accountId, String asOfDate, Integer page, Integer size) {
        String acc = norm(accountId);
        if (acc == null) throw new BizException(BizErrorCode.BIZ_ERROR, "accountId 必填");
        int p = page == null || page < 1 ? 1 : page;
        int sz = size == null ? 20 : Math.max(1, Math.min(100, size));
        LocalDate requested = parseOptional(asOfDate);
        LocalDate asOf = requested != null ? requested : latestExitDate(acc);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemaVersion", "human-inflight-v1");
        out.put("stage", "in");
        out.put("accountId", acc);
        out.put("requestedAsOfDate", requested == null ? null : requested.toString());
        out.put("asOfDate", asOf == null ? null : asOf.toString());
        out.put("title", (asOf == null ? "" : asOf + " · ") + "持仓处置");

        List<Map<String, Object>> exits = asOf == null ? List.of() : jdbcTemplate.queryForList(
                "SELECT exit_decision_id, parent_decision_id, decision_date, status, note, created_at " +
                "FROM quant_exit_decision WHERE account_id = ? AND decision_date = ? " +
                "ORDER BY created_at DESC, exit_decision_id DESC", acc, Date.valueOf(asOf));
        LinkedHashMap<String, Map<String, Object>> latestByParent = new LinkedHashMap<>();
        for (Map<String, Object> e : exits) {
            String parent = text(e, "parent_decision_id");
            if (parent != null) latestByParent.putIfAbsent(parent, e);
        }
        List<DetailResult> all = new ArrayList<>();
        for (Map<String, Object> e : latestByParent.values()) {
            all.add(buildGroup(e, acc, asOf));
        }
        all.sort(Comparator.comparingInt(DetailResult::bucket)
                .thenComparing(r -> String.valueOf(r.body().get("title"))));
        int total = all.size();
        int from = Math.min(total, (p - 1) * sz);
        int to = Math.min(total, from + sz);
        List<Map<String, Object>> cards = new ArrayList<>();
        for (int i = from; i < to; i++) {
            cards.add(card(all.get(i).body()));
        }
        int need = 0, watch = 0, done = 0;
        long heldQty = 0, availQty = 0;
        int itemCount = 0, sellCount = 0;
        for (DetailResult r : all) {
            Map<String, Object> sm = smap(r.body().get("summary"));
            need += intOf(sm.get("needActionCount"));
            watch += intOf(sm.get("watchCount"));
            done += intOf(sm.get("doneCount"));
            heldQty += longOf(sm.get("heldQty"));
            availQty += longOf(sm.get("availableQty"));
            itemCount += intOf(sm.get("itemCount"));
            sellCount += intOf(sm.get("sellItemCount"));
        }
        Map<String, Object> sum = new LinkedHashMap<>();
        sum.put("groupCount", total); sum.put("itemCount", itemCount); sum.put("heldQty", heldQty);
        sum.put("availableQty", availQty); sum.put("sellItemCount", sellCount);
        sum.put("needActionCount", need); sum.put("watchCount", watch); sum.put("doneCount", done);
        out.put("summary", sum);
        out.put("page", p); out.put("size", sz); out.put("total", total);
        out.put("totalPages", total == 0 ? 0 : (total + sz - 1) / sz);
        out.put("items", cards);
        out.put("conclusionText", listConclusion(asOf, total, need, watch, done, itemCount, sellCount));
        if (asOf == null) out.put("statusText", "暂无持仓处置数据");
        out.put("warnings", baseWarnings(asOf));
        out.put("evidence", new ArrayList<>());
        return out;
    }

    public Map<String, Object> detail(String parentDecisionId, String accountId, String asOfDate) {
        String parent = norm(parentDecisionId);
        if (parent == null) throw new BizException(BizErrorCode.BIZ_ERROR, "parentDecisionId 必填");
        String acc = norm(accountId);
        LocalDate requested = parseOptional(asOfDate);
        StringBuilder sql = new StringBuilder(
                "SELECT exit_decision_id, parent_decision_id, account_id, decision_date, status, note, created_at " +
                "FROM quant_exit_decision WHERE parent_decision_id = ?");
        List<Object> args = new ArrayList<>(); args.add(parent);
        if (acc != null) { sql.append(" AND account_id = ?"); args.add(acc); }
        if (requested != null) { sql.append(" AND decision_date <= ?"); args.add(Date.valueOf(requested)); }
        sql.append(" ORDER BY decision_date DESC, created_at DESC, exit_decision_id DESC LIMIT 1");
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(sql.toString(), args.toArray());
        if (rows.isEmpty()) {
            List<Map<String, Object>> d = jdbcTemplate.queryForList(
                    "SELECT decision_id FROM quant_decision WHERE decision_id = ?", parent);
            if (d.isEmpty()) throw new BizException(BizErrorCode.BIZ_ERROR, "量化决策不存在: " + parent);
            throw new BizException(BizErrorCode.BIZ_ERROR, "该决策在该日期前还没有持仓处置记录");
        }
        Map<String, Object> e = rows.get(0);
        LocalDate exitDate = localDate(e.get("decision_date"));
        LocalDate asOf = requested != null ? requested : exitDate;
        if (asOf == null) asOf = exitDate;
        return buildGroup(e, text(e, "account_id"), asOf).body();
    }

    private DetailResult buildGroup(Map<String, Object> e, String acc, LocalDate asOf) {
        String eid = text(e, "exit_decision_id");
        String parent = text(e, "parent_decision_id");
        String exitAccount = acc == null ? text(e, "account_id") : acc;
        LocalDate exitDate = localDate(e.get("decision_date"));
        String exitDateStr = exitDate == null ? null : exitDate.toString();
        String exitStatus = text(e, "status");

        List<Map<String, Object>> decRows = jdbcTemplate.queryForList(
                "SELECT decision_id, account_id, decision_date, rule_id, rule_version, status FROM quant_decision WHERE decision_id = ?", parent);
        Map<String, Object> dec = first(decRows);
        String ruleId = dec == null ? null : text(dec, "rule_id");
        String ruleName = null;
        String industryCode = null;
        if (ruleId != null) {
            Map<String, Object> rule = first(jdbcTemplate.queryForList(
                    "SELECT rule_name, industry_code FROM quant_rule WHERE rule_id = ?", ruleId));
            if (rule != null) { ruleName = stripSuffix(text(rule, "rule_name")); industryCode = text(rule, "industry_code"); }
            if (ruleName == null) {
                HumanGlossary.Term t = HumanGlossary.rule(ruleId);
                if (t != null) ruleName = t.label();
            }
        }
        if (ruleName == null || ruleName.isBlank()) ruleName = "买入决策";
        String industry = HumanGlossary.industryLabel(industryCode);

        List<Map<String, Object>> items = jdbcTemplate.queryForList(
                "SELECT code, name, held_qty, available_qty, avg_cost, action, exit_reason, detail_json " +
                "FROM quant_exit_decision_item WHERE exit_decision_id = ? ORDER BY code", eid);

        String runId = null;
        if (asOf != null) {
            List<Map<String, Object>> rs = jdbcTemplate.queryForList(
                    "SELECT run_id FROM quant_intraday_exit_run WHERE exit_decision_id = ? AND trade_date <= ? AND status = 'DONE' " +
                    "ORDER BY created_at DESC, run_id DESC LIMIT 1", eid, Date.valueOf(asOf));
            runId = rs.isEmpty() ? null : text(rs.get(0), "run_id");
        }
        Map<String, Map<String, Object>> outcomes = new HashMap<>();
        if (runId != null) {
            for (Map<String, Object> o : jdbcTemplate.queryForList(
                    "SELECT code, outcome, sim_fill_qty, sim_fill_price, sim_fill_time, sim_remaining_qty, sim_net_return, " +
                    "trigger_reason, trigger_bar_time, trigger_low, trigger_high, take_profit_price, stop_loss_price " +
                    "FROM quant_intraday_exit_item WHERE run_id = ?", runId)) {
                outcomes.put(text(o, "code"), o);
            }
        }

        Map<String, List<Map<String, Object>>> ordersByCode = new HashMap<>();
        if (exitDate != null) {
            for (Map<String, Object> o : jdbcTemplate.queryForList(
                    "SELECT order_id, code, status, qty, filled_qty, filled_amount, avg_fill_price " +
                    "FROM trade_order WHERE account_id = ? AND decision_id = ? AND side = 'SELL' AND trade_date = ? " +
                    "ORDER BY create_time, order_id", exitAccount, parent, Date.valueOf(exitDate))) {
                ordersByCode.computeIfAbsent(text(o, "code"), k -> new ArrayList<>()).add(o);
            }
        }
        Map<String, Map<String, Object>> filledByCode = new HashMap<>();
        if (exitDate != null) {
            for (Map<String, Object> f : jdbcTemplate.queryForList(
                    "SELECT o.code, SUM(f.qty) AS filled_qty, SUM(f.amount) AS filled_amount, " +
                    "DATE_FORMAT(MIN(f.trade_time), '%H:%i') AS first_fill_time, DATE_FORMAT(MAX(f.trade_time), '%H:%i') AS last_fill_time " +
                    "FROM trade_fill f JOIN trade_order o ON o.order_id = f.order_id " +
                    "WHERE o.account_id = ? AND o.decision_id = ? AND o.side = 'SELL' AND o.trade_date = ? " +
                    "GROUP BY o.code", exitAccount, parent, Date.valueOf(exitDate))) {
                filledByCode.put(text(f, "code"), f);
            }
        }

        Map<String, Object> review = null;
        if (asOf != null) {
            List<Map<String, Object>> rr = jdbcTemplate.queryForList(
                    "SELECT review_id, review_date, net_pnl, net_return, win, exit_reason, follow_up_note, mae, mfe " +
                    "FROM quant_decision_review WHERE decision_id = ? AND review_date <= ? " +
                    "ORDER BY review_date DESC, created_at DESC LIMIT 1", parent, Date.valueOf(asOf));
            review = first(rr);
        }

        int need = 0, watch = 0, done = 0, sellCount = 0, holdCount = 0;
        long heldQty = 0, availQty = 0;
        List<Map<String, Object>> itemViews = new ArrayList<>();
        boolean anyOutcome = !outcomes.isEmpty();
        for (Map<String, Object> it : items) {
            String code = text(it, "code");
            String name = text(it, "name");
            int held = intOf(it.get("held_qty"));
            int avail = intOf(it.get("available_qty"));
            String action = text(it, "action");
            String reasonCode = text(it, "exit_reason");
            Map<String, Object> outcome = outcomes.get(code);
            Map<String, Object> fill = filledByCode.get(code);
            List<Map<String, Object>> orders = ordersByCode.getOrDefault(code, new ArrayList<>());
            long fullFilled = fill == null ? 0L : longOf(fill.get("filled_qty"));
            String outCode = outcome == null ? null : text(outcome, "outcome");
            String exitLabel = label(reasonCode, HumanGlossary.exitReason(reasonCode), "退出原因未说明");
            String outcomeLabel = outCode == null ? null : label(outCode, HumanGlossary.outcome(outCode), "其他处置结果");
            String actionLabel = label(action, HumanGlossary.action(action), "等待系统判断");

            String state;
            String statusText;
            String actionText;
            String reasonText;
            String resultText;
            String reviewText;

            if ("SELL".equals(action)) {
                sellCount++;
                boolean full = held > 0 && fullFilled >= held;
                boolean partial = fullFilled > 0 && fullFilled < held;
                boolean cancelled = orders.stream().anyMatch(o -> "CANCELLED".equals(text(o, "status")));
                state = full ? "DONE" : "NEED_ACTION";
                statusText = full ? "已成交" : (partial ? "部分成交" : (canceled(orders) && fullFilled == 0 ? "已撤单" : "还未成交"));
                actionText = "开盘触发退出：" + exitLabel;
                if (full) actionText = "开盘触发退出：" + exitLabel + "，已成交";
                reasonText = sellReason(it, exitLabel);
                if (full) {
                    resultText = "成交 " + fullFilled + " 股，均价 " + avgPrice(fill) + " 元" + fillTimeSuffix(fill) + "。";
                } else if (partial) {
                    resultText = "已成交 " + fullFilled + " 股，尚有 " + Math.max(0, held - (int) fullFilled) + " 股未成交。";
                } else if (cancelled) {
                    resultText = "触发卖出，但相关委托已撤单，没有任何成交。";
                } else if (!orders.isEmpty()) {
                    resultText = "触发卖出，委托尚未成交；委托状态：" + orderStatusText(orders) + "。";
                } else {
                    resultText = "触发卖出，但尚未找到委托/成交记录。";
                }
            } else if ("HOLD".equals(action)) {
                holdCount++;
                state = outCode == null ? "WATCH" : (isDoneOutcome(outCode, outcome) ? "DONE" : "NEED_ACTION");
                if (outCode == null) {
                    statusText = "继续观察";
                    actionText = "开盘未触发止盈止损，继续观察";
                    reasonText = "开盘价 " + price(openPriceOf(it)) + " 元，未达到止盈或止损条件。";
                    resultText = "尚无盘中或收盘回放结果；等待后续判断。";
                } else {
                    statusText = outcomeLabel;
                    actionText = outcomeLabel;
                    reasonText = holdOutcomeReason(outcome, outCode);
                    resultText = holdOutcomeResult(outcome, outCode);
                }
            } else {
                state = "NEED_ACTION";
                statusText = "无法判断";
                actionText = "未能识别的处置动作";
                reasonText = "处置动作未在术语表中登记，请查看证据。";
                resultText = "尚未形成清晰结果。";
            }
            if ("WATCH".equals(state)) watch++;
            else if ("DONE".equals(state)) done++;
            else need++;
            long qtyAvail = Math.max(0, avail);
            heldQty += held; availQty += qtyAvail;

            StringBuilder holding = new StringBuilder("持有 ").append(held).append(" 股，可卖 ").append(avail).append(" 股");
            if (avail < held) holding.append("；另有 ").append(held - avail).append(" 股当日不可卖（T+1）");
            if (it.get("avg_cost") != null) holding.append("；平均成本约 ").append(price(decimal(it.get("avg_cost")))).append(" 元");

            reviewText = review == null ? "尚未复盘" : "已复盘：" + reviewText(review);
            StringBuilder textAll = new StringBuilder(actionText).append("。").append(reasonText).append(" ").append(resultText);
            if (review != null) textAll.append(" ").append(reviewText).append("。");

            Map<String, Object> iv = new LinkedHashMap<>();
            iv.put("name", name); iv.put("stockCode", code);
            iv.put("holdingText", holding.toString());
            iv.put("actionText", actionText);
            iv.put("statusText", statusText);
            iv.put("reasonText", reasonText);
            iv.put("resultText", resultText);
            iv.put("reviewText", reviewText);
            iv.put("reviewed", review != null);
            iv.put("evidenceRef", "EV-1");
            Map<String, Object> tech = new LinkedHashMap<>();
            tech.put("rawAction", action); tech.put("rawExitReason", reasonCode);
            tech.put("rawOutcome", outCode); tech.put("runId", runId);
            tech.put("heldQty", held); tech.put("availableQty", avail);
            tech.put("filledQty", fullFilled);
            tech.put("rawDetail", parseJsonOrText(text(it, "detail_json")));
            if (outcome != null) tech.put("rawIntraday", outcome);
            if (review != null) tech.put("review", review);
            iv.put("technicalDetails", tech);
            iv.put("evidence", List.of(evidence("EV-1", "退出决策与成交", textAll.toString())));
            itemViews.add(iv);
        }

        int bucket = need > 0 || "DRAFT".equals(exitStatus) ? 0 : (watch > 0 ? 1 : 2);
        String bucketText = bucket == 0 ? "需要处理" : (bucket == 1 ? "继续观察" : "已完成");
        String title = exitDateStr + " · " + industry + " · 持仓处置";
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("itemCount", items.size()); summary.put("heldQty", heldQty); summary.put("availableQty", availQty);
        summary.put("sellItemCount", sellCount); summary.put("holdItemCount", holdCount);
        summary.put("needActionCount", need); summary.put("watchCount", watch); summary.put("doneCount", done);

        String conclusion = "本次买入决策（" + (dec == null ? "日期未知" : dateOf(dec.get("decision_date"))) + " · " + industry + "）共 " + items.size() +
                " 只持仓：其中 " + sellCount + " 只触发卖出、" + holdCount + " 只继续观察。当前 " + need + " 只需关注，" + watch + " 只等待继续观察，" + done + " 只已有结果。";
        if ("DRAFT".equals(exitStatus)) conclusion += " 该持仓处置决策还是草稿，尚未确认，不能执行。";
        if (review != null) conclusion += " 该决策已复盘：" + reviewText(review) + "。";
        else conclusion += " 截至该日期尚未复盘。";

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemaVersion", "human-inflight-v1");
        body.put("stage", "in");
        body.put("accountId", exitAccount);
        body.put("asOfDate", asOf == null ? null : asOf.toString());
        body.put("exitDecisionDate", exitDateStr);
        body.put("title", title);
        body.put("statusText", bucketText);
        body.put("conclusionText", conclusion);
        body.put("summary", summary);
        body.put("items", itemViews);
        Map<String, Object> rv = new LinkedHashMap<>();
        rv.put("reviewed", review != null);
        rv.put("reviewDate", review == null ? null : dateOf(review.get("review_date")));
        rv.put("text", review == null ? "尚未复盘" : reviewText(review));
        body.put("review", rv);
        body.put("warnings", groupWarnings(exitStatus, runId, review, anyOutcome));
        body.put("evidence", List.of(
                evidence("EV-1", "持仓与退出决策", "展示的是 " + exitDateStr + " 退出决策时的持仓快照；当日成交后剩余持仓可能已变化。"),
                evidence("EV-2", "1分钟/收盘回放", runId == null ? "该退出决策暂无已完成的盘中回放。" : "已找到该日的盘中/收盘回放结果。"),
                evidence("EV-3", "复盘", review == null ? "截至该日期未形成复盘。" : "已找到该日及之前的复盘。")));
        Map<String, Object> tech = new LinkedHashMap<>();
        tech.put("parentDecisionId", parent); tech.put("exitDecisionId", eid);
        tech.put("exitDecisionStatus", exitStatus); tech.put("runId", runId);
        tech.put("ruleId", ruleId); tech.put("ruleName", ruleName); tech.put("ruleVersion", dec == null ? null : dec.get("rule_version"));
        tech.put("rawItems", items); tech.put("rawReview", review);
        tech.put("glossaryVersion", HumanGlossary.VERSION);
        body.put("technicalDetails", tech);
        return new DetailResult(body, bucket);
    }

    private Map<String, Object> card(Map<String, Object> detail) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("title", detail.get("title"));
        c.put("statusText", detail.get("statusText"));
        c.put("conclusionText", detail.get("conclusionText"));
        c.put("summary", detail.get("summary"));
        c.put("asOfDate", detail.get("asOfDate"));
        String parentId = text(smap(detail.get("technicalDetails")), "parentDecisionId");
        String asOf = detail.get("asOfDate") == null ? null : String.valueOf(detail.get("asOfDate"));
        c.put("detailRef", "/quant/human/in-flight/" + parentId + (asOf == null ? "" : "?asOfDate=" + asOf));
        Map<String, Object> tech = new LinkedHashMap<>(smap(detail.get("technicalDetails")));
        tech.remove("rawItems"); tech.remove("rawReview");
        c.put("technicalDetails", tech);
        c.put("warnings", detail.get("warnings"));
        return c;
    }

    private List<Map<String, Object>> baseWarnings(LocalDate asOf) {
        List<Map<String, Object>> w = new ArrayList<>();
        w.add(warning("info", "本页按所选交易日开盘时的持仓处置快照展示，不代表当天成交后的最终持仓；当天成交结果请看明细或下一交易日。", "查看对应的退出决策详情和成交结果。"));
        w.add(warning("info", "T+1 可卖数量按该日持仓快照显示；当日买入的股份当日不可卖。", "不要用可卖数量以外的方式理解持仓。"));
        w.add(warning("info", "订单状态与成交是当前数据快照，日期按交易日截断；不是逐秒的历史状态。", "如需审计历史，请查看原始证据。"));
        return w;
    }

    private List<Map<String, Object>> groupWarnings(String exitStatus, String runId, Map<String, Object> review, boolean anyOutcome) {
        List<Map<String, Object>> w = new ArrayList<>();
        if ("DRAFT".equals(exitStatus)) w.add(warning("high", "这份持仓处置决策还是草稿，尚未确认，不会执行。", "先由有权人员确认。"));
        if (runId == null) w.add(warning("info", "还没有盘中/收盘回放结果；HOLD 只代表开盘时的判断，不代表全天最终不会卖。", "查看之后的盘中或收盘判断。"));
        if (review == null) w.add(warning("info", "截至所选日期尚未复盘。", "等完整卖出并完成复盘后再看最终结果。"));
        w.add(warning("info", "1分钟/收盘退出为历史回放口径；盘中结果不等于正式前瞻结果。", "在证据中核对原始回放。"));
        if (!anyOutcome) w.add(warning("info", "开盘未触发退出条件的持仓暂无盘中结果，当前只显示继续观察。", "等待下一个检查时点。"));
        return w;
    }

    private String listConclusion(LocalDate asOf, int total, int need, int watch, int done, int itemCount, int sellCount) {
        if (total == 0) return (asOf == null ? "" : asOf + " ") + "没有找到持仓处置记录。";
        return asOf + " 共有 " + total + " 组持仓处置事项，合计 " + itemCount + " 只持仓，其中 " + sellCount + " 只触发卖出；" +
                "需要处理 " + need + " 项，继续观察 " + watch + " 项，已完成 " + done + " 项。";
    }

    private String sellReason(Map<String, Object> it, String exitLabel) {
        JsonNode j = null;
        try { if (it.get("detail_json") != null) j = objectMapper.readTree(String.valueOf(it.get("detail_json"))); } catch (Exception ignored) {}
        StringBuilder b = new StringBuilder();
        if (j != null) {
            BigDecimal open = decField(j, "openPrice");
            BigDecimal nr = decField(j, "netReturn");
            if (open != null) b.append("开盘价 ").append(price(open)).append(" 元，");
            if (nr != null) b.append("按实际成本扣费后净收益率 ").append(pct(nr, 2)).append("，");
        }
        b.append(exitLabel).append("。");
        BigDecimal op = priceOf(it.get("observed_price"));
        if (op != null && b.indexOf("开盘价") < 0) b = new StringBuilder("观察价 ").append(price(op)).append(" 元，").append(exitLabel).append("。");
        return b.toString();
    }

    private String holdOutcomeReason(Map<String, Object> o, String outCode) {
        String label = label(outCode, HumanGlossary.outcome(outCode), "其他处置结果");
        BigDecimal low = decimal(o.get("trigger_low")); BigDecimal high = decimal(o.get("trigger_high"));
        String t = timeOf(o.get("trigger_bar_time"));
        switch (outCode) {
            case "SIMULATED_FILLED_STOP_LOSS":
                return (t == null ? "" : t + " ") + "价格低点 " + price(low) + " 元触及止损价 " + price(decimal(o.get("stop_loss_price"))) + "，下一分钟以 " + price(decimal(o.get("sim_fill_price"))) + " 元回放成交。";
            case "SIMULATED_FILLED_TAKE_PROFIT":
                return (t == null ? "" : t + " ") + "价格高点 " + price(high) + " 元触及止盈价 " + price(decimal(o.get("take_profit_price"))) + "，下一分钟以 " + price(decimal(o.get("sim_fill_price"))) + " 元回放成交。";
            case "SIMULATED_TIME_EXIT":
                return "全天未触及止盈止损，按收盘价 " + price(decimal(o.get("sim_fill_price"))) + " 元回放退出。";
            case "SIMULATED_PARTIAL_VOLUME_CAP":
                return "盘中止盈/止损触发后，受可成交量限制，只成交 " + intOf(o.get("sim_fill_qty")) + " 股，剩余 " + intOf(o.get("sim_remaining_qty")) + " 股未成交。";
            case "UNFILLED_LIMIT_DOWN": return "触发卖出后遇到跌停，未能成交。";
            case "UNFILLED_VOLUME": return "触发卖出后，当时可成交量不足，未成交。";
            case "UNFILLED_NO_NEXT_BAR": return "触发卖出后没有下一根分钟行情，未成交。";
            case "AMBIGUOUS_BAR": return "同一分钟同时触及止盈和止损，无法判定先后，本次不成交。";
            default: return label + "。";
        }
    }

    private String holdOutcomeResult(Map<String, Object> o, String outCode) {
        long q = longOf(o.get("sim_fill_qty"));
        BigDecimal p = decimal(o.get("sim_fill_price"));
        String tm = timeOf(o.get("sim_fill_time"));
        if (q > 0) return "回放成交 " + q + " 股，价格 " + price(p) + " 元" + (tm == null ? "" : "，时间 " + tm) +
                (o.get("sim_net_return") == null ? "" : "，回放净收益率 " + pct(decimal(o.get("sim_net_return")), 2)) + "。";
        return "本次回放没有成交。";
    }

    private boolean isDoneOutcome(String outCode, Map<String, Object> o) {
        if (outCode == null) return false;
        switch (outCode) {
            case "SIMULATED_FILLED_TAKE_PROFIT":
            case "SIMULATED_FILLED_STOP_LOSS":
            case "SIMULATED_TIME_EXIT":
                return intOf(o.get("sim_remaining_qty")) == 0 && longOf(o.get("sim_fill_qty")) > 0;
            case "SIMULATED_PARTIAL_VOLUME_CAP":
                return intOf(o.get("sim_remaining_qty")) == 0;
            case "SKIPPED_OPEN_ACTION_SELL":
                return true;
            default: return false;
        }
    }

    private String reviewText(Map<String, Object> r) {
        String t = "净盈亏 " + amount(decimal(r.get("net_pnl"))) + " 元";
        if (r.get("net_return") != null) t += "，净收益率 " + pct(decimal(r.get("net_return")), 2);
        String er = text(r, "exit_reason");
        if (er != null) t += "，退出原因：" + label(er, HumanGlossary.exitReason(er), "未说明");
        return t;
    }

    private boolean canceled(List<Map<String, Object>> orders) {
        return orders.stream().anyMatch(o -> "CANCELLED".equals(text(o, "status")) || "EXPIRED".equals(text(o, "status")));
    }

    private String orderStatusText(List<Map<String, Object>> orders) {
        for (Map<String, Object> o : orders) {
            String s = text(o, "status");
            if ("PARTIALLY_FILLED".equals(s)) return "部分成交";
            if ("NEW".equals(s)) return "待成交";
            if ("CANCELLED".equals(s)) return "已撤单";
            if ("EXPIRED".equals(s)) return "已过期";
        }
        return "尚未成交";
    }

    private String fillTimeSuffix(Map<String, Object> fill) {
        if (fill == null || fill.get("first_fill_time") == null) return "";
        return "，时间 " + timeOf(fill.get("first_fill_time"));
    }

    private String avgPrice(Map<String, Object> fill) {
        if (fill == null || fill.get("filled_amount") == null) return "未提供";
        long q = longOf(fill.get("filled_qty"));
        if (q == 0) return "未提供";
        return price(decimal(fill.get("filled_amount")).divide(BigDecimal.valueOf(q), 4, java.math.RoundingMode.HALF_UP));
    }

    private BigDecimal openPriceOf(Map<String, Object> it) {
        try {
            if (it.get("detail_json") != null) {
                JsonNode j = objectMapper.readTree(String.valueOf(it.get("detail_json")));
                return decField(j, "openPrice");
            }
        } catch (Exception ignored) {}
        return null;
    }

    private String money(BigDecimal avg, long qty) {
        if (avg == null || qty == 0) return "未提供";
        return price(avg) + " 元";
    }

    private String amount(BigDecimal b) { return b == null ? "未提供" : HumanTextFormatter.money(b).replace(" 元", ""); }
    private String money(BigDecimal b) { return HumanTextFormatter.money(b); }
    private String price(BigDecimal b) { return b == null ? "未提供" : b.setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString(); }
    private String pct(BigDecimal b, int d) { return b == null ? "未提供" : HumanTextFormatter.pct(b, d); }

    private String label(String code, HumanGlossary.Term term, String fallback) { return term == null ? fallback : term.label(); }

    private String stripSuffix(String n) { if (n == null) return null; int p = n.indexOf('（'); return p > 0 ? n.substring(0, p) : n; }

    private Map<String, Object> warning(String level, String text, String whatToDo) {
        Map<String, Object> w = new LinkedHashMap<>(); w.put("level", level); w.put("text", text); w.put("whatToDo", whatToDo); return w;
    }
    private Map<String, Object> evidence(String id, String label, String summary) {
        Map<String, Object> e = new LinkedHashMap<>(); e.put("id", id); e.put("label", label); e.put("summary", summary); return e;
    }
    private Object parseJsonOrText(String s) { if (s == null) return null; try { return objectMapper.readTree(s); } catch (Exception e) { return s; } }
    private BigDecimal decField(JsonNode j, String f) { return j.has(f) && j.get(f).isNumber() ? j.get(f).decimalValue() : null; }

    private LocalDate latestExitDate(String acc) {
        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT MAX(decision_date) AS latest FROM quant_exit_decision WHERE account_id = ?", acc);
        return rows.isEmpty() ? null : localDate(rows.get(0).get("latest"));
    }
    private Map<String, Object> first(List<Map<String, Object>> rows) { return rows == null || rows.isEmpty() ? null : rows.get(0); }
    private Map<String, Object> smap(Object o) { return o instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of(); }
    private Integer intOf(Object o) { return o instanceof Number n ? n.intValue() : (o == null ? 0 : Integer.parseInt(String.valueOf(o))); }
    private long longOf(Object o) { return o instanceof Number n ? n.longValue() : (o == null ? 0 : Long.parseLong(String.valueOf(o))); }
    private BigDecimal decimal(Object o) { if (o == null) return null; if (o instanceof BigDecimal b) return b; try { return new BigDecimal(String.valueOf(o)); } catch (Exception e) { return null; } }
    private BigDecimal priceOf(Object o) { return decimal(o); }
    private String text(Map<String, Object> m, String k) { Object v = m == null ? null : m.get(k); return v == null ? null : String.valueOf(v); }
    private String norm(String s) { return s == null || s.isBlank() ? null : s.trim(); }
    private LocalDate parseOptional(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim()); } catch (DateTimeParseException e) { throw new BizException(BizErrorCode.BIZ_ERROR, "日期格式应为 yyyy-MM-dd: " + s); }
    }
    private LocalDate localDate(Object o) {
        if (o == null) return null;
        if (o instanceof LocalDate l) return l;
        if (o instanceof Date d) return d.toLocalDate();
        String s = String.valueOf(o); return s.length() >= 10 ? LocalDate.parse(s.substring(0, 10)) : null;
    }
    private String dateOf(Object o) { LocalDate d = localDate(o); return d == null ? null : d.toString(); }
    private String timeOf(Object o) { if (o == null) return null; String s = String.valueOf(o); int p = s.indexOf('.'); if (p > 0) s = s.substring(0, p); if (s.length() >= 19) return s.substring(11, 16); if (s.length() >= 8) return s.substring(0, 5); return s; }

    private record DetailResult(Map<String, Object> body, int bucket) {}
}
