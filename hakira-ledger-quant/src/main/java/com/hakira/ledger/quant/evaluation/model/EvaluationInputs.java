package com.hakira.ledger.quant.evaluation.model;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** PHASE3-09 样本构建的只读输入（由 EvaluationRepository 装载；测试可直接构造）。 */
public class EvaluationInputs {
    public List<Map<String, Object>> decisions = new ArrayList<>();
    public Map<String, Map<String, Object>> snapshots = new HashMap<>();
    public List<Map<String, Object>> orders = new ArrayList<>();
    public List<Map<String, Object>> fills = new ArrayList<>();
    public List<Map<String, Object>> reviews = new ArrayList<>();
    public List<Map<String, Object>> audits = new ArrayList<>();
    /** ORDER_EXECUTED 事件按执行日聚合（只含 occurred_at <= asOfEnd）。 */
    public Map<LocalDate, LocalDateTime> executedAtByTradeDate = new HashMap<>();
    /** ORDER_CANCELLED 事件按订单聚合（只含 occurred_at <= asOfEnd）。 */
    public Map<String, LocalDateTime> cancelledAtByOrder = new HashMap<>();
    public List<String> universeCodes = new ArrayList<>();
    public List<Map<String, Object>> decisionItems = new ArrayList<>();
}
