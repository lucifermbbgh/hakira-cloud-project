package com.hakira.ledger.quant.automation.service;

import com.hakira.ledger.quant.automation.mapper.AutomationMapper;
import com.hakira.ledger.quant.automation.support.A3Canonical;
import com.hakira.ledger.quant.automation.support.A3Ids;
import com.hakira.ledger.quant.automation.support.A3Time;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** PHASE3-10 A3 日跑定义：校验/规范化/canonical hash/版本。 */
@Service
public class DailyPipelineDefService {
    private static final Pattern ID_PATTERN = Pattern.compile("^P3_A3_[A-Z0-9_]{2,57}$");
    private static final Pattern LANE_KEY = Pattern.compile("^[A-Za-z0-9_.-]{1,32}$");
    private static final Set<String> DEF_KEYS = Set.of("schemaVersion", "lanes", "dataReadiness");
    private static final Set<String> LANE_KEYS = Set.of("laneKey","ruleId","accountId","portfolioId","totalBudget","maxItems","exitPolicy","experimentId","note","enabled");
    private static final Set<String> READINESS_KEYS = Set.of("minBarRows","requireB0DailyClose","requireB3Daily");
    private final AutomationMapper repo;
    private final Clock clock;
    public DailyPipelineDefService(AutomationMapper repo, Clock clock) { this.repo = repo; this.clock = clock; }

    public Map<String,Object> create(Map<String,Object> body, String operator) {
        if (body == null) throw ResearchSupport.bad("DAILY_PIPELINE_INVALID", "body 不能为空");
        String id = str(body.get("pipelineDefinitionId"));
        if (id == null) id = A3Ids.pipelineId();
        if (id.startsWith("P3_A3_BACKFILL:") || id.contains(":")) throw ResearchSupport.bad("DAILY_PIPELINE_INVALID", "pipelineDefinitionId 不能含冒号");
        if (!ID_PATTERN.matcher(id).matches()) throw ResearchSupport.bad("DAILY_PIPELINE_INVALID", "pipelineDefinitionId 格式非法");
        String name = str(body.get("pipelineName"));
        validateName(name);
        Map<String,Object> definition = asMap(body.get("definition"));
        validateDefinition(definition);
        if (repo.findPipeline(id) != null) throw ResearchSupport.bad("DAILY_PIPELINE_EXISTS", id);
        LocalDateTime now = A3Time.now(clock);
        String hash = A3Canonical.sha256(definition);
        repo.insertPipeline(id, name.trim(), A3Canonical.canonical(definition), hash, operator, now);
        repo.audit("A3_PIPELINE_CREATED", operator, "DAILY_PIPELINE", id, Map.of("versionNo", 1, "definitionHash", hash));
        return detail(id);
    }

    public Map<String,Object> update(String id, Map<String,Object> body, String operator) {
        Map<String,Object> old = repo.findPipeline(id);
        if (old == null) throw ResearchSupport.bad("DAILY_PIPELINE_NOT_FOUND", id);
        if (body == null) body = Map.of();
        boolean hasName = body.containsKey("pipelineName");
        boolean hasDef = body.containsKey("definition");
        boolean hasStatus = body.containsKey("status");
        if (!hasName && !hasDef && !hasStatus) throw ResearchSupport.bad("DAILY_PIPELINE_INVALID", "至少提供 pipelineName/definition/status 之一");
        String name = hasName ? str(body.get("pipelineName")) : str(old.get("pipelineName"));
        validateName(name);
        String status = hasStatus ? str(body.get("status")) : str(old.get("status"));
        if (!"ACTIVE".equals(status) && !"PAUSED".equals(status)) throw ResearchSupport.bad("DAILY_PIPELINE_INVALID", "status 仅支持 ACTIVE/PAUSED");
        Map<String,Object> definition = hasDef ? asMap(body.get("definition")) : repo.map(old.get("definitionJson"));
        validateDefinition(definition);
        String hash = A3Canonical.sha256(definition);
        repo.updatePipeline(id, name.trim(), status, A3Canonical.canonical(definition), hash, operator, A3Time.now(clock));
        repo.audit("A3_PIPELINE_UPDATED", operator, "DAILY_PIPELINE", id, Map.of("versionNo", ((Number) old.get("versionNo")).intValue() + 1, "definitionHash", hash));
        return detail(id);
    }

    public Map<String,Object> detail(String id) {
        Map<String,Object> row = repo.findPipeline(id);
        if (row == null) throw ResearchSupport.bad("DAILY_PIPELINE_NOT_FOUND", id);
        return view(row);
    }

    public Map<String,Object> list(String status, Integer limit, Integer offset) {
        int lim = normalizeLimit(limit); int off = normalizeOffset(offset);
        List<Map<String,Object>> items = new ArrayList<>();
        for (Map<String,Object> row : repo.listPipelines(status, lim, off)) items.add(view(row));
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("items", items); out.put("total", repo.countPipelines(status)); out.put("limit", lim); out.put("offset", off);
        return out;
    }

    public List<Map<String,Object>> activeDefinitions() {
        List<Map<String,Object>> out = new ArrayList<>();
        for (Map<String,Object> row : repo.listActivePipelines()) {
            Map<String,Object> x = new LinkedHashMap<>(row);
            x.put("definition", repo.map(row.get("definitionJson")));
            out.add(x);
        }
        return out;
    }

    public Map<String,Object> view(Map<String,Object> row) {
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("pipelineDefinitionId", row.get("pipelineDefinitionId"));
        out.put("pipelineName", row.get("pipelineName"));
        out.put("versionNo", row.get("versionNo"));
        out.put("status", row.get("status"));
        out.put("definitionHash", row.get("definitionHash"));
        out.put("definition", repo.map(row.get("definitionJson")));
        out.put("createdBy", row.get("createdBy"));
        out.put("createdAt", A3Time.iso(repo.ldtOf(row.get("createdAt"))));
        out.put("updatedBy", row.get("updatedBy"));
        out.put("updatedAt", A3Time.iso(repo.ldtOf(row.get("updatedAt"))));
        return out;
    }

    public void validateDefinition(Map<String,Object> definition) {
        if (definition == null) throw invalid("definition 必填且为对象");
        for (String k : definition.keySet()) if (!DEF_KEYS.contains(k)) throw invalid("未知 definition 键: " + k);
        if (!"a3-daily-def-v1".equals(str(definition.get("schemaVersion")))) throw invalid("schemaVersion 必须为 a3-daily-def-v1");
        Object lanesRaw = definition.get("lanes");
        if (!(lanesRaw instanceof List<?> lanes) || lanes.isEmpty() || lanes.size() > 20) throw invalid("lanes 须为 1..20 的数组");
        Set<String> laneKeys = new HashSet<>();
        boolean anyEnabled = false;
        for (Object lo : lanes) {
            Map<String,Object> lane = asMap(lo);
            if (lane == null) throw invalid("lane 必须为对象");
            for (String k : lane.keySet()) if (!LANE_KEYS.contains(k)) throw invalid("未知 lane 键: " + k);
            String laneKey = str(lane.get("laneKey"));
            if (laneKey == null || !LANE_KEY.matcher(laneKey).matches()) throw invalid("laneKey 格式非法");
            if (!laneKeys.add(laneKey)) throw invalid("laneKey 重复: " + laneKey);
            String ruleId = str(lane.get("ruleId"));
            if (ruleId == null || ruleId.isBlank()) throw invalid("lane.ruleId 必填");
            if (!repo.ruleExists(ruleId)) throw ResearchSupport.bad("RULE_NOT_FOUND", ruleId);
            String accountId = str(lane.get("accountId"));
            if (accountId == null || accountId.isBlank()) throw invalid("lane.accountId 必填");
            if (!repo.accountExists(accountId)) throw invalid("账户不存在: " + accountId);
            String portfolioId = str(lane.get("portfolioId"));
            if (portfolioId == null || portfolioId.isBlank()) throw invalid("lane.portfolioId 必填");
            if (!repo.portfolioValid(portfolioId, accountId)) throw invalid("组合不存在或不属于账户: " + portfolioId);
            Object tb = lane.get("totalBudget");
            if (tb == null || String.valueOf(tb).isBlank()) throw invalid("lane.totalBudget 必填");
            BigDecimal budget;
            try { budget = new BigDecimal(String.valueOf(tb)); } catch (Exception e) { throw invalid("lane.totalBudget 非法"); }
            if (budget.signum() <= 0) throw invalid("lane.totalBudget 必须 > 0");
            if (budget.compareTo(new BigDecimal("999999999999.99")) > 0) throw invalid("lane.totalBudget 超出列范围");
            if (lane.containsKey("maxItems") && lane.get("maxItems") != null) {
                int mi = toInt(lane.get("maxItems")); if (mi < 1 || mi > 100) throw invalid("lane.maxItems 须在 1..100");
            }
            if (lane.get("experimentId") != null && str(lane.get("experimentId")).length() > 40) throw invalid("lane.experimentId 不能超过 40 字");
            if (lane.get("note") != null && str(lane.get("note")).length() > 1000) throw invalid("lane.note 不能超过 1000 字");
            Object enabled = lane.getOrDefault("enabled", true);
            if (!(enabled instanceof Boolean)) throw invalid("lane.enabled 必须布尔");
            if ((Boolean) enabled) anyEnabled = true;
            if (lane.get("exitPolicy") != null && !(lane.get("exitPolicy") instanceof Map)) throw invalid("lane.exitPolicy 必须对象或 null");
        }
        if (!anyEnabled) throw ResearchSupport.bad("NO_ACTIVE_LANES", "至少 1 条 enabled=true 的 lane");
        Object drRaw = definition.get("dataReadiness");
        if (drRaw != null) {
            Map<String,Object> dr = asMap(drRaw);
            if (dr == null) throw invalid("dataReadiness 必须对象");
            for (String k : dr.keySet()) if (!READINESS_KEYS.contains(k)) throw invalid("未知 dataReadiness 键: " + k);
            if (dr.get("minBarRows") != null) { int n = toInt(dr.get("minBarRows")); if (n < 1) throw invalid("dataReadiness.minBarRows 须 >= 1"); }
            if (dr.get("requireB0DailyClose") != null && !(dr.get("requireB0DailyClose") instanceof Boolean)) throw invalid("dataReadiness.requireB0DailyClose 必须布尔");
            if (dr.get("requireB3Daily") != null && !(dr.get("requireB3Daily") instanceof Boolean)) throw invalid("dataReadiness.requireB3Daily 必须布尔");
        }
    }

    private void validateName(String name) {
        if (name == null || name.isBlank() || name.trim().length() > 128) throw invalid("pipelineName 须为 1..128");
    }
    private static RuntimeException invalid(String s) { return ResearchSupport.bad("DAILY_PIPELINE_INVALID", s); }
    public static int normalizeLimit(Integer limit) { return limit == null ? 20 : Math.min(Math.max(limit, 1), 100); }
    public static int normalizeOffset(Integer offset) { return offset == null ? 0 : Math.max(offset, 0); }
    public static String str(Object v) { return v == null ? null : String.valueOf(v).trim(); }
    public static Map<String,Object> asMap(Object o) {
        if (o == null) return null;
        if (o instanceof Map<?,?> m) { Map<String,Object> out = new LinkedHashMap<>(); for (var e : m.entrySet()) out.put(String.valueOf(e.getKey()), e.getValue()); return out; }
        return null;
    }
    private static int toInt(Object v) {
        if (v instanceof Number n) return n.intValue();
        try { return Integer.parseInt(String.valueOf(v)); } catch (Exception e) { throw invalid("应为整数"); }
    }
}
