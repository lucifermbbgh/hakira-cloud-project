package com.hakira.ledger.workflow.controller;

import com.hakira.common.pojo.common.Result;
import com.hakira.ledger.workflow.service.WorkflowCallbackService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.flowable.engine.RuntimeService;
import org.flowable.engine.TaskService;
import org.flowable.task.api.Task;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/workflow/approval")
@Slf4j
@RequiredArgsConstructor
public class ApprovalController {

    private final RuntimeService runtimeService;
    private final TaskService taskService;
    private final WorkflowCallbackService callbackService;

    /** 启动审批流程 */
    @PostMapping("/start")
    public Result<Map<String, Object>> startApproval(@RequestBody Map<String, Object> params) {
        Object entryIdValue = params.get("entryId");
        if (entryIdValue == null || String.valueOf(entryIdValue).isBlank()) {
            return Result.returnFail("ENTRY_ID_REQUIRED", "启动审批必须提供 entryId");
        }
        String entryId = String.valueOf(entryIdValue);
        String voucherNo = String.valueOf(params.getOrDefault("voucherNo", ""));
        Map<String, Object> variables = new HashMap<>();
        variables.put("entryId", entryId);
        variables.put("voucherNo", voucherNo);
        variables.put("initiator", params.getOrDefault("initiator", "system"));

        var processInstance = runtimeService.startProcessInstanceByKey(
                "ledger-entry-approval", variables);

        Map<String, Object> result = new HashMap<>();
        result.put("processInstanceId", processInstance.getId());
        result.put("entryId", entryId);
        result.put("voucherNo", voucherNo);
        result.put("message", "审批流程已启动");
        return Result.returnSuccess(result);
    }

    /** 查询待审批任务 */
    @GetMapping("/tasks")
    public Result<List<Map<String, Object>>> getPendingTasks(
            @RequestParam(value = "group", defaultValue = "manager") String group) {
        List<Task> tasks = taskService.createTaskQuery()
                .taskCandidateGroup(group).list();

        List<Map<String, Object>> result = new ArrayList<>();
        for (Task task : tasks) {
            Map<String, Object> item = new HashMap<>();
            item.put("taskId", task.getId());
            item.put("taskName", task.getName());
            item.put("processInstanceId", task.getProcessInstanceId());
            item.put("variables", taskService.getVariables(task.getId()));
            result.add(item);
        }
        return Result.returnSuccess(result);
    }

    /** 按 taskId 完成任务（兼容旧前端） */
    @PostMapping("/complete/{taskId}")
    public Result<String> completeTask(@PathVariable("taskId") String taskId,
                                       @RequestBody Map<String, Object> vars) {
        Task task = taskService.createTaskQuery().taskId(taskId).singleResult();
        if (task == null) {
            return Result.returnFail("TASK_NOT_FOUND", "审批任务不存在或已处理: " + taskId);
        }
        String entryId = String.valueOf(taskService.getVariable(taskId, "entryId"));
        boolean approved = Boolean.parseBoolean(String.valueOf(vars.get("approved")));
        taskService.complete(taskId, vars);
        callbackService.callback(entryId, approved, task.getProcessInstanceId());
        return Result.returnSuccess("任务已完成");
    }

    /** 按 entryId 完成审批（entry 的 approve/reject 接口使用） */
    @PostMapping("/complete-by-entry/{entryId}")
    public Result<Map<String, Object>> completeByEntry(@PathVariable("entryId") String entryId,
                                                       @RequestParam("approved") boolean approved) {
        Task task = taskService.createTaskQuery()
                .processVariableValueEquals("entryId", entryId)
                .singleResult();
        if (task == null) {
            return Result.returnFail("TASK_NOT_FOUND", "凭证没有待审批任务: " + entryId);
        }
        Map<String, Object> vars = new HashMap<>();
        vars.put("approved", approved);
        taskService.complete(task.getId(), vars);
        callbackService.callback(entryId, approved, task.getProcessInstanceId());

        Map<String, Object> result = new HashMap<>();
        result.put("taskId", task.getId());
        result.put("processInstanceId", task.getProcessInstanceId());
        result.put("entryId", entryId);
        result.put("approved", approved);
        return Result.returnSuccess(result);
    }
}
