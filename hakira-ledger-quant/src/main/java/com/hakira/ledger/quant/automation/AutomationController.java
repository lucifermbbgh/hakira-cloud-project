package com.hakira.ledger.quant.automation;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.quant.automation.service.DailyPipelineDefService;
import com.hakira.ledger.quant.automation.service.DailyQueryService;
import com.hakira.ledger.quant.automation.service.DailyRunService;
import com.hakira.ledger.quant.automation.service.DailyTickService;
import com.hakira.ledger.quant.research.support.ResearchSupport;
import com.hakira.ledger.quant.security.QuantPermission;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.Map;

/** PHASE3-10 A3 API：/quant/automation/**（读 QUANT_VIEW；写 QUANT_MANAGE + X-User-Name）。 */
@Tag(name = "PHASE3-10 自动化日跑与全链复现", description = "A3：日跑定义/控制面/回放/lineage/attention")
@RestController
@RequestMapping("/quant/automation")
public class AutomationController {
    private final DailyPipelineDefService pipelineService;
    private final DailyRunService runService;
    private final DailyQueryService queryService;
    private final DailyTickService tickService;
    public AutomationController(DailyPipelineDefService pipelineService, DailyRunService runService, DailyQueryService queryService, DailyTickService tickService) {
        this.pipelineService = pipelineService; this.runService = runService; this.queryService = queryService; this.tickService = tickService;
    }
    private static void view(String roles) { QuantPermission.require(roles, "QUANT_VIEW"); }
    private static String manage(String roles, String operator) { QuantPermission.require(roles, "QUANT_MANAGE"); return ResearchSupport.requireOperator(operator); }
    private static LocalDate dateOrNull(String s) { return s == null || s.isBlank() ? null : ResearchSupport.parseDate(s, "tradeDate"); }

    @Operation(summary = "自动化日跑概览")
    @GetMapping("/overview")
    public Result<Map<String,Object>> overview(@RequestParam(value="tradeDate", required=false) String tradeDate,
            @RequestParam(value="pipelineDefinitionId", required=false) String pipelineDefinitionId,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(queryService.overview(tradeDate, pipelineDefinitionId));
    }
    @Operation(summary = "日跑定义列表")
    @GetMapping("/pipelines")
    public Result<Map<String,Object>> pipelines(@RequestParam(value="status", required=false) String status,
            @RequestParam(value="limit", required=false) Integer limit, @RequestParam(value="offset", required=false) Integer offset,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(pipelineService.list(status, limit, offset));
    }
    @Operation(summary = "日跑定义详情")
    @GetMapping("/pipelines/{pipelineDefinitionId}")
    public Result<Map<String,Object>> pipeline(@PathVariable("pipelineDefinitionId") String id,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(pipelineService.detail(id));
    }
    @Operation(summary = "创建日跑定义")
    @PostMapping("/pipelines")
    public Result<Map<String,Object>> createPipeline(@RequestBody Map<String,Object> body,
            @RequestHeader(value="X-User-Roles", required=false) String roles,
            @RequestHeader(value="X-User-Name", required=false) String operator) {
        return Result.returnSuccess(pipelineService.create(body, manage(roles, operator)));
    }
    @Operation(summary = "更新日跑定义（version+1）")
    @PutMapping("/pipelines/{pipelineDefinitionId}")
    public Result<Map<String,Object>> updatePipeline(@PathVariable("pipelineDefinitionId") String id, @RequestBody Map<String,Object> body,
            @RequestHeader(value="X-User-Roles", required=false) String roles,
            @RequestHeader(value="X-User-Name", required=false) String operator) {
        return Result.returnSuccess(pipelineService.update(id, body, manage(roles, operator)));
    }
    @Operation(summary = "日跑列表")
    @GetMapping("/daily-runs")
    public Result<Map<String,Object>> runs(@RequestParam(value="tradeDate", required=false) String tradeDate,
            @RequestParam(value="pipelineDefinitionId", required=false) String pipelineDefinitionId,
            @RequestParam(value="status", required=false) String status, @RequestParam(value="runMode", required=false) String runMode,
            @RequestParam(value="experimentId", required=false) String experimentId,
            @RequestParam(value="limit", required=false) Integer limit, @RequestParam(value="offset", required=false) Integer offset,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(queryService.listRuns(dateOrNull(tradeDate), pipelineDefinitionId, status, runMode, experimentId, limit, offset));
    }
    @Operation(summary = "日跑详情")
    @GetMapping("/daily-runs/{dailyRunId}")
    public Result<Map<String,Object>> run(@PathVariable("dailyRunId") String id,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(queryService.detail(id));
    }
    @Operation(summary = "ensure & advance（幂等）")
    @PostMapping("/daily-runs")
    public Result<Map<String,Object>> start(@RequestBody Map<String,Object> body,
            @RequestHeader(value="X-User-Roles", required=false) String roles,
            @RequestHeader(value="X-User-Name", required=false) String operator) {
        return Result.returnSuccess(runService.ensureAndAdvance(body, manage(roles, operator), "MANUAL"));
    }
    @Operation(summary = "重试 FAILED 日跑")
    @PostMapping("/daily-runs/{dailyRunId}/retry")
    public Result<Map<String,Object>> retry(@PathVariable("dailyRunId") String id, @RequestBody(required=false) Map<String,Object> body,
            @RequestHeader(value="X-User-Roles", required=false) String roles,
            @RequestHeader(value="X-User-Name", required=false) String operator) {
        return Result.returnSuccess(runService.retry(id, body, manage(roles, operator)));
    }
    @Operation(summary = "取消日跑（不撤单）")
    @PostMapping("/daily-runs/{dailyRunId}/cancel")
    public Result<Map<String,Object>> cancel(@PathVariable("dailyRunId") String id, @RequestBody(required=false) Map<String,Object> body,
            @RequestHeader(value="X-User-Roles", required=false) String roles,
            @RequestHeader(value="X-User-Name", required=false) String operator) {
        return Result.returnSuccess(runService.cancel(id, body, manage(roles, operator)));
    }
    @Operation(summary = "校验/生成全链回放 manifest")
    @PostMapping("/daily-runs/{dailyRunId}/verify")
    public Result<Map<String,Object>> verify(@PathVariable("dailyRunId") String id,
            @RequestHeader(value="X-User-Roles", required=false) String roles,
            @RequestHeader(value="X-User-Name", required=false) String operator) {
        return Result.returnSuccess(runService.verify(id, manage(roles, operator)));
    }
    @Operation(summary = "回放列表")
    @GetMapping("/daily-runs/{dailyRunId}/replays")
    public Result<Map<String,Object>> replays(@PathVariable("dailyRunId") String id,
            @RequestParam(value="limit", required=false) Integer limit, @RequestParam(value="offset", required=false) Integer offset,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(queryService.listReplays(id, limit, offset));
    }
    @Operation(summary = "回放详情")
    @GetMapping("/replays/{replayId}")
    public Result<Map<String,Object>> replay(@PathVariable("replayId") String id,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(queryService.replay(id));
    }
    @Operation(summary = "全链 lineage 只读图")
    @GetMapping("/daily-runs/{dailyRunId}/lineage")
    public Result<Map<String,Object>> lineage(@PathVariable("dailyRunId") String id,
            @RequestParam(value="limit", required=false) Integer limit,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(queryService.lineage(id, limit));
    }
    @Operation(summary = "今日注意力卡片")
    @GetMapping("/attention")
    public Result<Map<String,Object>> attention(@RequestParam(value="tradeDate", required=false) String tradeDate,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(queryService.attention(tradeDate));
    }
    @Operation(summary = "实验日跑/停止状态")
    @GetMapping("/experiments/{experimentId}/status")
    public Result<Map<String,Object>> experimentStatus(@PathVariable("experimentId") String id,
            @RequestHeader(value="X-User-Roles", required=false) String roles) {
        view(roles); return Result.returnSuccess(queryService.experimentStatus(id));
    }
    @Operation(summary = "tick（过期/续跑/就绪时建今日 run）")
    @PostMapping("/tick")
    public Result<Map<String,Object>> tick(@RequestBody(required=false) Map<String,Object> body,
            @RequestHeader(value="X-User-Roles", required=false) String roles,
            @RequestHeader(value="X-User-Name", required=false) String operator) {
        String defId = body == null || body.get("pipelineDefinitionId") == null ? null : String.valueOf(body.get("pipelineDefinitionId"));
        return Result.returnSuccess(tickService.tick(defId, manage(roles, operator)));
    }
}
